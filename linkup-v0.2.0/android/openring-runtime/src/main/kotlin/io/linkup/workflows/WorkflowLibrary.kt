package io.linkup.workflows

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.openring.data.ScriptStore
import com.openring.data.dao.ScriptDao
import com.openring.data.model.Schedule
import com.openring.data.model.Script
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.security.MessageDigest

@Entity(
    tableName = "workflow_approvals",
    foreignKeys = [ForeignKey(entity = Script::class, parentColumns = ["id"], childColumns = ["scriptId"], onDelete = ForeignKey.CASCADE)],
)
internal data class WorkflowApproval(@PrimaryKey val scriptId: String, val digest: String)

@Entity(
    tableName = "workflow_runs",
    foreignKeys = [ForeignKey(entity = Script::class, parentColumns = ["id"], childColumns = ["scriptId"], onDelete = ForeignKey.CASCADE)],
)
internal data class WorkflowRun(@PrimaryKey val scriptId: String, val version: Int, val finishedMs: Long, val output: String?)

@Dao
internal interface WorkflowApprovals {
    @Query("SELECT digest FROM workflow_approvals WHERE scriptId = :id")
    suspend fun digest(id: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun approve(approval: WorkflowApproval)

    @Query("DELETE FROM workflow_approvals WHERE scriptId = :id")
    suspend fun revoke(id: String)

    @Query("SELECT * FROM workflow_runs WHERE scriptId = :id AND version = :version")
    suspend fun run(id: String, version: Int): WorkflowRun?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun record(run: WorkflowRun)
}

@Database(entities = [Script::class, WorkflowApproval::class, WorkflowRun::class], version = 2, exportSchema = false)
internal abstract class LinkUpScriptDatabase : RoomDatabase() {
    abstract fun scriptDao(): ScriptDao
    abstract fun approvals(): WorkflowApprovals
}

/** Local OpenRing scripts and a LinkUp approval tied to each exact version and capability policy. */
class WorkflowLibrary(context: Context, scope: String) : AutoCloseable {
    private val db = Room.databaseBuilder(context.applicationContext, LinkUpScriptDatabase::class.java,
        File(context.noBackupFilesDir, "linkup-workflows-${profileDigest(scope)}.db").absolutePath)
        .addMigrations(addRunReceipts).build()
    private val scripts = ScriptStore(db.scriptDao())
    private val approvals = db.approvals()

    fun list(): JSONArray = runBlocking {
        db.withTransaction {
            JSONArray().apply {
                db.scriptDao().getAllScriptsOnce().forEach { put(review(it)) }
            }
        }
    }

    fun save(id: String, version: String, name: String, source: String): JSONObject = runBlocking {
        val title = name.trim()
        require(title.length in 1..96 && title.none { it.isISOControl() }) { "Введите название до 96 символов." }
        WorkflowProgram.parse(source, WorkflowTools.names)
        val steps = OpenRingDraft.decode(source)
        db.withTransaction {
            val saved = if (id.isEmpty()) {
                check(db.scriptDao().getAllScriptsOnce().size < 32) { "В библиотеке уже 32 сценария." }
                scripts.insertScript(title, steps, Schedule())
            } else {
                val old = expected(id, version)
                val revised = old.copy(name = title, version = Math.addExact(old.version, 1),
                    stepsJson = Json.encodeToString(steps), scheduleJson = Json.encodeToString(Schedule()))
                approvals.revoke(id)
                scripts.updateScript(revised)
                revised
            }
            review(saved)
        }
    }

    fun approve(id: String, version: String, digest: String): JSONObject = runBlocking {
        db.withTransaction {
            val script = expected(id, version)
            val checked = digestOf(script)
            check(digest == checked) { "Сценарий изменился. Откройте его снова." }
            WorkflowProgram.parse(script.stepsJson, WorkflowTools.names)
            approvals.approve(WorkflowApproval(id, checked))
            review(script)
        }
    }

    fun delete(id: String, version: String) = runBlocking {
        db.withTransaction {
            scripts.deleteScript(expected(id, version).id)
        }
    }

    fun approvedSource(id: String, version: String): String = runBlocking {
        db.withTransaction {
            val script = expected(id, version)
            check(approvals.digest(id) == digestOf(script)) { "Сначала проверьте и одобрите эту версию." }
            script.stepsJson
        }
    }

    fun schedule(id: String, version: String, minutes: Int): JSONObject = runBlocking {
        require(minutes == 0 || minutes in intervals) { "Выберите интервал сценария." }
        db.withTransaction {
            val script = expected(id, version)
            check(approved(script)) { "Сначала одобрите сценарий." }
            val schedule = if (minutes == 0) Schedule() else Schedule(enabled = true, type = "interval", minutes = minutes)
            val revised = script.copy(version = Math.addExact(script.version, 1), scheduleJson = Json.encodeToString(schedule))
            scripts.updateScript(revised)
            approvals.approve(WorkflowApproval(id, digestOf(revised)))
            review(revised)
        }
    }

    fun scheduledSource(id: String, version: String): String? = runBlocking {
        db.withTransaction { scheduled(id, version)?.stepsJson }
    }

    fun recordSchedule(id: String, version: String, output: String?) = runBlocking {
        db.withTransaction {
            val script = scheduled(id, version) ?: return@withTransaction
            record(script, output)
        }
    }

    fun recordManualRun(id: String, version: String, output: String?) = runBlocking {
        db.withTransaction {
            val script = expected(id, version)
            if (approved(script)) record(script, output)
        }
    }

    override fun close() = db.close()

    private suspend fun expected(id: String, version: String): Script = scripts.getScript(id)
        ?.takeIf { it.version.toString() == version } ?: throw IllegalStateException("Сценарий изменился или удалён.")

    private suspend fun scheduled(id: String, version: String): Script? {
        val script = scripts.getScript(id)?.takeIf { it.version.toString() == version } ?: return null
        return script.takeIf { interval(script) > 0 && approved(script) }
    }

    private fun interval(script: Script): Int {
        val schedule = scripts.parseSchedule(script.scheduleJson)
        return schedule.minutes.takeIf { schedule.enabled && schedule.mode == "battery" && schedule.type == "interval" && it in intervals } ?: 0
    }

    private suspend fun approved(script: Script) = approvals.digest(script.id) == digestOf(script)

    private suspend fun record(script: Script, output: String?) {
        require(output == null || output.length <= 12_000) { "Workflow output exceeds its limit" }
        approvals.record(WorkflowRun(script.id, script.version, System.currentTimeMillis(), output))
    }

    private suspend fun review(script: Script): JSONObject {
        val digest = digestOf(script)
        val last = approvals.run(script.id, script.version)
        return JSONObject().put("id", script.id).put("version", script.version.toString())
            .put("name", script.name).put("source", script.stepsJson).put("digest", digest)
            .put("approved", approvals.digest(script.id) == digest).put("interval", interval(script))
            .put("lastRun", last?.let { JSONObject().put("at", it.finishedMs).put("success", it.output != null)
                .put("result", it.output?.let { output -> JSONTokener(output).nextValue() }) })
    }

    private fun digestOf(script: Script) = digest(
        JSONArray().put("linkup-offline-read-v1").put(WorkflowTools.names.sorted().joinToString(","))
            .put(script.id).put(script.version).put(script.name).put(script.stepsJson).put(script.scheduleJson).toString(),
    )

    private companion object {
        val intervals = setOf(15, 30, 60)
        val addRunReceipts = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS workflow_runs (
                    scriptId TEXT NOT NULL PRIMARY KEY, version INTEGER NOT NULL,
                    finishedMs INTEGER NOT NULL, output TEXT,
                    FOREIGN KEY(scriptId) REFERENCES scripts(id) ON UPDATE NO ACTION ON DELETE CASCADE)""")
            }
        }
        fun profileDigest(profile: String): String {
            require(profile.matches(Regex("[a-zA-Z0-9._~-]{1,256}")))
            return digest(profile)
        }

        fun digest(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
