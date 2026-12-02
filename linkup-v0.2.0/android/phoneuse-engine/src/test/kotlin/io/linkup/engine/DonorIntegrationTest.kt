package io.linkup.engine

import com.phoneuse.agent.BatteryProvider
import com.phoneuse.agent.BatteryStatus
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DonorIntegrationTest {
    @Test fun followsUpOnNativeResultsWithoutStorageAndRejectsAnUnpublishedScreenTool() {
        var requests = 0
        var readings = 0
        val battery = BatteryProvider { readings++; BatteryStatus(74, false) }
        val answer = DonorRun.runWithBattery(battery, "fixture", "Inspect device status", { raw ->
            val request = Json.parseToJsonElement(raw).jsonObject
            assertEquals(JsonPrimitive(false), request["store"])
            assertEquals(JsonPrimitive(true), request["stream"])
            val tools = request["tools"]!!.jsonArray.single().jsonObject["tools"]!!.jsonArray
            val offered = tools.map { it.jsonObject["name"]!!.jsonPrimitive.content }
            assertTrue("update_plan" in offered && "battery_status" in offered)
            assertFalse("find_files" in offered || "tap" in offered)
            when (++requests) {
                1 -> call("battery_status", "fixture-1")
                2 -> {
                    assertTrue(request["input"].toString().contains("74"))
                    call("tap", "fixture-2", """{"x":1,"y":1}""")
                }
                else -> {
                    assertTrue(request["input"].toString().contains("capability unavailable"))
                    """{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"Battery checked"}]}]}"""
                }
            }
        }, {})
        assertEquals("Battery checked", answer)
        assertEquals(1, readings)
        assertTrue(requests >= 3)
    }

    private fun call(tool: String, id: String, arguments: String = "{}") = buildJsonObject {
        put("status", "completed")
        put("output", buildJsonArray {
            add(buildJsonObject {
                put("type", "function_call")
                put("status", "completed")
                put("name", tool)
                put("namespace", "linkup")
                put("call_id", id)
                put("arguments", arguments)
            })
        })
    }.toString()
}
