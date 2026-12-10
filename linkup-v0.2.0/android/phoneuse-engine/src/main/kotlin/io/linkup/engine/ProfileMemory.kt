package io.linkup.engine

import android.content.Context
import com.phoneuse.chat.ChatDb
import com.phoneuse.memory.MemoryKind
import com.phoneuse.memory.MemoryStore
import com.phoneuse.memory.NewMemory
import com.phoneuse.memory.SqliteMemoryStore
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** Separate app-private SQLite file per verified SIWC registration, using the donor store and schema. */
class ProfileMemory(context: Context, profile: String) : AutoCloseable {
    private val db = ChatDb.openProfileMemory(context, profileDigest(profile))
    internal val store: MemoryStore = SqliteMemoryStore(db)

    fun list(): JSONArray = runBlocking {
        JSONArray().apply {
            store.candidates("", MAX_RECORDS).forEach { memory ->
                put(JSONObject().put("id", memory.id.toString()).put("text", memory.text))
            }
        }
    }

    fun add(text: String): Unit = runBlocking {
        validate(text)
        require(store.candidates("", MAX_RECORDS).size < MAX_RECORDS) { "В памяти уже 100 записей." }
        store.add(NewMemory(text, MemoryKind.ME))
    }

    fun edit(id: Long, text: String): Boolean = runBlocking {
        validate(text)
        store.update(id, text, MemoryKind.ME)
    }

    fun delete(id: Long): Boolean = runBlocking { store.delete(id) }

    override fun close() = db.close()

    private fun validate(text: String) {
        require(text.length <= MemoryStore.MAX_TEXT && text.isNotBlank()) { "Введите от 1 до 300 символов." }
    }

    private companion object {
        const val MAX_RECORDS = 100

        fun profileDigest(profile: String): String {
            require(profile.matches(Regex("[a-zA-Z0-9._~-]{1,256}")))
            return MessageDigest.getInstance("SHA-256").digest(profile.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }
}
