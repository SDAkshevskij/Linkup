package io.linkup.workflows

import com.openring.data.model.Schedule
import com.openring.data.model.ScriptStep
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class OpenRingDraftTest {
    @Test fun canonicalDraftUsesUpstreamSerializersAndDisabledSchedule() {
        val raw = OpenRingDraft.canonical("""[{"type":"wait","params":{"ms":"100"}}]""")
        val item = Json.parseToJsonElement(raw).jsonObject
        val steps = Json.decodeFromString<List<ScriptStep>>(item["steps"].toString())
        assertEquals(100, steps.single().getParamInt("ms"))
        assertFalse(Json.decodeFromString<Schedule>(item["schedule"].toString()).enabled)
    }

    @Test fun rejectsNetworkBackedActionAndEmbeddedSchedule() {
        assertThrows(IllegalArgumentException::class.java) {
            OpenRingDraft.canonical("""[{"type":"ai_action","params":{"prompt":"network"}}]""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OpenRingDraft.canonical("""[{"type":"wait","schedule":{"enabled":true}}]""")
        }
    }
}
