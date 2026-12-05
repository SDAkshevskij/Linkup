package io.linkup.workflows

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class WorkflowProgramTest {
    @Test fun combinesLocalToolsAndBoundedControlFlowWithoutInference() = runBlocking {
        val source = """[
            {"type":"tool","params":{"name":"battery_status","save":"battery"}},
            {"type":"if","params":{"variable":"battery","equals":"74"}},
            {"type":"repeat","params":{"count":"2"}},
            {"type":"tool","params":{"name":"device_time","save":"time"}},
            {"type":"end"},{"type":"end"},
            {"type":"assert","params":{"variable":"time","equals":"\"09:15\""}},
            {"type":"output","params":{"variable":"time"}}
        ]"""
        val program = WorkflowProgram.parse(source, localTools)
        val calls = mutableListOf<String>()
        val result = program.execute({ name, _ ->
            calls += name
            if (name == "battery_status") JsonPrimitive(74) else JsonPrimitive("09:15")
        })
        assertEquals(listOf("battery_status", "device_time", "device_time"), calls)
        assertEquals(JsonPrimitive("09:15"), result)
    }

    @Test fun rejectsUnpublishedToolsInvalidShapesAndNestedBudgetsBeforeExecuting() {
        val invalid = listOf(
            """[{"type":"tool","params":{"name":"open_uri","args":"{}"}}]""",
            """[{"type":"tool","params":{"name":"battery_status","args":"[]"}}]""",
            """[{"type":"repeat","params":{"count":"2"}}]""",
            """[{"type":"end"}]""",
            """[{"type":"repeat","params":{"count":"8"}},{"type":"repeat","params":{"count":"8"}},
                {"type":"wait","params":{"ms":"5000"}},{"type":"end"},{"type":"end"}]""",
        )
        invalid.forEach { source ->
            assertThrows(IllegalArgumentException::class.java) { WorkflowProgram.parse(source, localTools) }
        }
    }

    @Test fun stopsWhenTheGrantChangesDuringATool() {
        var current = true
        var calls = 0
        val program = WorkflowProgram.parse("""[
            {"type":"tool","params":{"name":"battery_status","save":"battery"}},
            {"type":"tool","params":{"name":"device_time","save":"time"}},
            {"type":"output","params":{"variable":"time"}}]""", localTools)
        assertThrows(CancellationException::class.java) {
            runBlocking {
                program.execute({ _, _ ->
                    calls++
                    current = false
                    Json.parseToJsonElement("74")
                }, current = { current })
            }
        }
        assertEquals(1, calls)
    }

    @Test fun passesAFieldFromOneObservationIntoAnotherTool() = runBlocking {
        val source = """[
            {"type":"tool","params":{"name":"device_time","save":"clock"}},
            {"type":"pick","params":{"from":"clock","field":"day","variable":"day"}},
            {"type":"tool","params":{"name":"activity_day_summary","bind":"{\"day\":\"day\"}","save":"summary"}},
            {"type":"output","params":{"variable":"summary"}}
        ]"""
        val plan = WorkflowProgram.parse(source, localTools + "activity_day_summary")
        val result = plan.execute({ name, args ->
            if (name == "device_time") Json.parseToJsonElement("""{"day":"2026-12-05"}""") else {
                assertEquals(JsonPrimitive("2026-12-05"), args["day"])
                JsonPrimitive(37)
            }
        })
        assertEquals(JsonPrimitive(37), result)
    }

    @Test fun generatedRepeatsAndConditionsMatchAnIndependentCallCount() = runBlocking {
        val random = Random(3031)
        repeat(64) {
            val outer = random.nextInt(1, 7)
            val inner = random.nextInt(1, 7)
            val runBody = random.nextBoolean()
            val source = """[
                {"type":"set","params":{"variable":"enabled","value":"$runBody"}},
                {"type":"repeat","params":{"count":"$outer"}},
                {"type":"if","params":{"variable":"enabled","equals":"true"}},
                {"type":"repeat","params":{"count":"$inner"}},
                {"type":"tool","params":{"name":"device_time"}},
                {"type":"end"},{"type":"end"},{"type":"end"}]"""
            val program = WorkflowProgram.parse(source, localTools)
            var observed = 0
            program.execute({ _, _ -> JsonPrimitive(++observed) })
            assertEquals(if (runBody) outer * inner else 0, observed)
        }
    }

    private val localTools = setOf("battery_status", "device_time")
}
