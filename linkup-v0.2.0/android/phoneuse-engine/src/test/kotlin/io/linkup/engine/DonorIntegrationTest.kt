package io.linkup.engine

import com.phoneuse.agent.BatteryProvider
import com.phoneuse.agent.BatteryStatus
import com.phoneuse.agent.AppInfo
import com.phoneuse.memory.InMemoryMemoryStore
import com.phoneuse.memory.MemoryKind
import com.phoneuse.memory.NewMemory
import com.phoneuse.phone.CalendarEvent
import com.phoneuse.phone.CalendarSource
import com.phoneuse.phone.CalendarTool
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class DonorIntegrationTest {
    @Test fun passesOnlyTypedTextAndAnObservationReferenceToTheNativeInputBroker() {
        val snapshot = "839c9500-dd08-4b79-9f7d-7fb305bf346d"
        var rounds = 0
        var entries = 0
        val answer = DonorRun.runWithBattery(BatteryProvider { null }, "fixture", "Fill the fixture note", { raw ->
            val request = Json.parseToJsonElement(raw).jsonObject
            assertTrue(request["tools"].toString().contains("request_approved_text"))
            when (++rounds) {
                1 -> call("observe_approved_app", "read", "{}")
                2 -> call("request_approved_text", "bad", """{"snapshot":"$snapshot","element":1,"text":12}""")
                3 -> {
                    assertTrue(request["input"].toString().contains("invalid app window request"))
                    call("request_approved_text", "valid", """{"snapshot":"$snapshot","element":1,"text":"Fixture note"}""")
                }
                else -> {
                    assertTrue(request["input"].toString().contains("entered"))
                    """{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"Note filled"}]}]}"""
                }
            }
        }, {}, mayReadPrivateData = { true }, observeApp = DonorRun.AppObserver { "snapshot $snapshot\n[1] Note field" },
            enterAppText = DonorRun.AppText { reference, element, text ->
                assertEquals(snapshot, reference)
                assertEquals(1, element)
                assertEquals("Fixture note", text)
                entries++
                "entered"
            })
        assertEquals(1, entries)
        assertEquals("Note filled", answer)
    }

    @Test fun requiresTheLatestObservationReferenceAndRejectsCoordinateFallback() {
        val snapshot = "839c9500-dd08-4b79-9f7d-7fb305bf346d"
        var rounds = 0
        var clicks = 0
        val answer = DonorRun.runWithBattery(BatteryProvider { null }, "fixture", "Change the fixture option", { raw ->
            val request = Json.parseToJsonElement(raw).jsonObject
            assertTrue(request["tools"].toString().contains("request_approved_click"))
            when (++rounds) {
                1 -> call("observe_approved_app", "read", "{}")
                2 -> {
                    assertTrue(request["input"].toString().contains(snapshot))
                    call("request_approved_click", "bad", """{"snapshot":"$snapshot","element":1,"x":10}""")
                }
                3 -> {
                    assertTrue(request["input"].toString().contains("invalid app window request"))
                    call("request_approved_click", "approved", """{"snapshot":"$snapshot","element":1}""")
                }
                else -> {
                    assertTrue(request["input"].toString().contains("changed"))
                    """{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"The screen changed"}]}]}"""
                }
            }
        }, {}, mayReadPrivateData = { true }, observeApp = DonorRun.AppObserver { "snapshot $snapshot\n[1] Toggle" },
            clickApp = DonorRun.AppClick { reference, element ->
                assertEquals(snapshot, reference)
                assertEquals(1, element)
                clicks++
                "changed"
            })
        assertEquals(1, clicks)
        assertEquals("The screen changed", answer)
    }

    @Test fun refusesUnrecognizedLaunchFieldsAndDeliversTheUsersDecision() {
        var rounds = 0
        var requests = 0
        val answer = DonorRun.runWithBattery(BatteryProvider { null }, "fixture", "Open settings", { raw ->
            val request = Json.parseToJsonElement(raw).jsonObject
            when (++rounds) {
                1 -> call("request_open_app", "bad-launch", """{"package":"com.android.settings","uri":"test:"}""")
                2 -> {
                    assertTrue(request["input"].toString().contains("app launch unavailable"))
                    call("request_open_app", "valid-launch", """{"package":"com.android.settings"}""")
                }
                else -> {
                    assertTrue(request["input"].toString().contains("declined"))
                    """{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"Declined"}]}]}"""
                }
            }
        }, {}, mayReadPrivateData = { true }, launchApp = DonorRun.AppLauncher { id ->
            assertEquals("com.android.settings", id)
            requests++
            "declined"
        })
        assertEquals(1, requests)
        assertEquals("Declined", answer)
    }

    @Test fun searchesApprovedAppLabelsWithoutAdvertisingScreenOrLaunch() {
        var rounds = 0
        var catalogueReads = 0
        val answer = DonorRun.runWithBattery(BatteryProvider { null }, "fixture", "Find a calendar app", { raw ->
            val request = Json.parseToJsonElement(raw).jsonObject
            val tools = request["tools"].toString()
            assertTrue(tools.contains("list_apps"))
            assertFalse(tools.contains("open_app") || tools.contains("get_screen"))
            if (++rounds == 1) call("list_apps", "apps-1", """{"query":"calendar"}""") else {
                assertTrue(request["input"].toString().contains("Calendar fixture"))
                assertFalse(request["input"].toString().contains("Unrelated fixture"))
                """{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"App found"}]}]}"""
            }
        }, {}, apps = DonorRun.AppCatalog {
            catalogueReads++
            listOf(AppInfo("io.linkup.calendar", "Calendar fixture"),AppInfo("io.linkup.unrelated", "Unrelated fixture"))
        }, mayReadPrivateData = { true })
        assertEquals("App found", answer)
        assertEquals(1, catalogueReads)
    }

    @Test fun calendarRequiresTheTaskGrantAndNeverAdvertisesWrite() {
        var permission = true
        var requests = 0
        var reads = 0
        val source = object : CalendarSource {
            override fun canRead() = permission
            override fun canWrite() = error("read-only tool checked write permission")
            override fun events(from: LocalDateTime, to: LocalDateTime): List<CalendarEvent> {
                reads++
                return listOf(CalendarEvent(123456, "Calendar fixture", from, from.plusHours(1), "Fixture location"))
            }
            override fun insert(title: String, start: LocalDateTime, end: LocalDateTime,
                location: String?, reminderMin: Int?, allDay: Boolean): Long? = error("write attempted")
        }
        assertThrows(IllegalStateException::class.java) {
            DonorRun.runWithBattery(BatteryProvider { null }, "fixture", "Check tomorrow's calendar", { raw ->
                val request = Json.parseToJsonElement(raw).jsonObject
                assertTrue(request["tools"].toString().contains("calendar_list"))
                assertFalse(request["tools"].toString().contains("calendar_add"))
                when (++requests) {
                    1 -> call("calendar_list", "calendar-1", """{"from":"2026-03-29","to":"2026-03-29"}""")
                    2 -> {
                        assertTrue(request["input"].toString().contains("Calendar fixture"))
                        assertFalse(request["input"].toString().contains("123456"))
                        assertFalse(request["input"].toString().contains("Fixture location"))
                        permission = false
                        call("calendar_list", "calendar-2", """{"from":"2026-03-29","to":"2026-03-29"}""")
                    }
                    else -> error("A third exchange would replay revoked calendar data")
                }
            }, {}, calendar = CalendarTool(source, forTaskSharing = true) { emptyList() }, mayReadCalendar = { permission })
        }
        assertEquals(1, reads)
        assertEquals(2, requests)
    }

    @Test fun combinesDeviceClockWithAuthorizedActivityAndBattery() {
        var rounds = 0
        val answer = DonorRun.runWithBattery(
            BatteryProvider { BatteryStatus(74, false) }, "fixture", "Review today's usage", { raw ->
                when (++rounds) {
                    1 -> call("device_time", "time-1")
                    2 -> {
                        assertTrue(raw.contains("local_time"))
                        call("activity_day_summary", "activity-1", """{"day":"2026-03-29"}""")
                    }
                    3 -> {
                        assertTrue(raw.contains("recorded_app_ms"))
                        call("battery_status", "battery-1")
                    }
                    else -> {
                        assertTrue(raw.contains("74"))
                        """{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"Done"}]}]}"""
                    }
                }
            }, {}, activity = DonorRun.DayActivity { day ->
                assertEquals("2026-03-29",day)
                """{"recorded_app_ms":1000,"sessions":1}"""
            }, mayReadPrivateData = { true },
        )
        assertEquals("Done", answer)
        assertEquals(4, rounds)
    }

    @Test fun recallsConfirmedMemoryOnlyWhileTaskGrantIsCurrent() {
        val memory = InMemoryMemoryStore()
        runBlocking { memory.add(NewMemory("violet fixture", MemoryKind.ME)) }
        var rounds = 0
        var permitted = true
        assertThrows(IllegalStateException::class.java) { DonorRun.runWithBattery(
            BatteryProvider { null }, "fixture", "Read my preferences", { raw ->
                val request = Json.parseToJsonElement(raw).jsonObject
                assertFalse(request["tools"].toString().contains("\"remember\""))
                assertFalse(request["tools"].toString().contains("\"forget\""))
                when (++rounds) {
                    1 -> {
                        assertFalse(request["input"].toString().contains("violet fixture"))
                        call("recall", "memory-1", """{"query":"violet"}""")
                    }
                    2 -> {
                        assertTrue(request["input"].toString().contains("violet fixture"))
                        permitted = false
                        call("recall", "memory-2", """{"query":"violet"}""")
                    }
                    else -> error("A third request would replay a revoked observation")
                }
            }, {}, memory = memory, mayReadPrivateData = { permitted },
        ) }
        assertEquals(2, rounds)
    }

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
            assertFalse("find_files" in offered || "tap" in offered || "recall" in offered
                || "activity_day_summary" in offered || "calendar_list" in offered || "list_apps" in offered)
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

    @Test fun createsReviewableWorkflowThroughDonorTool() {
        val drafts = mutableListOf<String>()
        var rounds = 0
        val args = buildJsonObject {
            put("source", """[{"type":"wait","params":{"ms":"1200"}},{"type":"back"}]""")
        }
        val answer = DonorRun.runWithBattery(BatteryProvider { error("Unrequested battery read") },
            "fixture", "Prepare a draft", { raw ->
                if (rounds++ == 0) {
                    call("draft_workflow", "fixture-draft", args.toString())
                } else {
                    val transcript = Json.parseToJsonElement(raw).jsonObject["input"].toString()
                    assertTrue(transcript.contains("Draft prepared for user review"))
                    """{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"Draft ready"}]}]}"""
                }
            }, {}, drafts = DonorRun.Draft { drafts += it })
        assertEquals("Draft ready", answer)
        val draft = Json.parseToJsonElement(drafts.single()).jsonObject
        assertEquals(2, draft["steps"]!!.jsonArray.size)
        assertTrue(draft["schedule"]!!.jsonObject.isEmpty())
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
