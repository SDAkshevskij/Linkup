package io.linkup.workflows

import com.openring.data.model.ScriptStep
import com.openring.domain.executeSteps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Validates the complete OpenRing script before a trusted host can execute it. */
class WorkflowProgram private constructor(private val operations: List<Operation>) {
    suspend fun execute(
        tool: suspend (String, JsonObject) -> JsonElement,
        current: () -> Boolean = { true },
        onStep: (String) -> Unit = {},
    ): JsonElement = withTimeout(20_000L) {
        val variables = mutableMapOf<String, JsonElement>()
        var result: JsonElement = JsonNull
        fun checkGrant() {
            if (!current()) throw CancellationException("Workflow was stopped")
        }
        fun value(name: String): JsonElement = variables[name] ?: error("Workflow variable is unset: $name")

        suspend fun runSteps(steps: List<Operation>) {
            executeSteps(steps, current, { _, step -> onStep(step.label) }) { step ->
                when (step) {
                    is Operation.Call -> {
                        val output = tool(step.name, JsonObject(step.args + step.bind.mapValues { value(it.value) }))
                        checkGrant()
                        require(output.toString().length <= 12_000) { "Workflow tool output exceeds its limit" }
                        step.save?.let { variables[it] = output }
                    }
                    is Operation.Set -> variables[step.name] = step.value
                    is Operation.Pick -> variables[step.name] = (value(step.source) as? JsonObject)?.get(step.field)
                        ?: error("Workflow observation has no field: ${step.field}")
                    is Operation.If -> if (value(step.name) == step.expected) runSteps(step.body)
                    is Operation.Repeat -> repeat(step.count) { runSteps(step.body) }
                    is Operation.Assert -> check(value(step.name) == step.expected) { "Workflow assertion failed: ${step.name}" }
                    is Operation.Output -> result = value(step.name)
                    is Operation.Wait -> {
                        var remaining = step.millis
                        while (remaining > 0) {
                            val slice = minOf(remaining, 100)
                            delay(slice.toLong())
                            checkGrant()
                            remaining -= slice
                        }
                    }
                }
            }
        }
        runSteps(operations)
        result
    }

    private sealed class Operation(val label: String, val budget: Budget = Budget(1, 0)) {
        class Call(val name: String, val args: JsonObject, val bind: Map<String, String>, val save: String?) : Operation(name)
        class Set(val name: String, val value: JsonPrimitive) : Operation("set")
        class Pick(val source: String, val field: String, val name: String) : Operation("pick")
        class If(val name: String, val expected: JsonPrimitive, val body: List<Operation>) : Operation("if", cost(body, 1))
        class Repeat(val count: Int, val body: List<Operation>) : Operation("repeat", cost(body, count))
        class Assert(val name: String, val expected: JsonPrimitive) : Operation("assert")
        class Output(val name: String) : Operation("output")
        class Wait(val millis: Int) : Operation("wait", Budget(1, millis))
    }

    private data class Budget(val steps: Int, val waitMillis: Int)

    companion object {
        private val variable = Regex("[a-z][a-z0-9_]{0,31}")

        internal fun parse(source: String, allowedTools: Set<String>): WorkflowProgram {
            val parser = Parser(OpenRingDraft.decode(source).iterator(), allowedTools)
            val operations = parser.block(0)
            cost(operations, 1)
            return WorkflowProgram(operations)
        }

        private fun cost(operations: List<Operation>, repeat: Int): Budget {
            val budget = Budget(1 + repeat * operations.sumOf { it.budget.steps }, repeat * operations.sumOf { it.budget.waitMillis })
            require(budget.steps <= 128 && budget.waitMillis <= 15_000) { "Workflow exceeds its execution budget" }
            return budget
        }

        private fun primitive(value: String): JsonPrimitive = Json.parseToJsonElement(value) as? JsonPrimitive
            ?: throw IllegalArgumentException("Expected a JSON scalar")
    }

    private class Parser(private val steps: Iterator<ScriptStep>, private val allowedTools: Set<String>) {
        fun block(depth: Int): List<Operation> {
            require(depth <= 4) { "Workflow blocks are too deeply nested" }
            val result = mutableListOf<Operation>()
            while (steps.hasNext()) {
                val step = steps.next()
                if (step.type == "end") {
                    require(depth > 0 && result.isNotEmpty() && step.params.isEmpty()) { "Unexpected end of workflow block" }
                    return result
                }
                result += operation(step, depth)
            }
            require(depth == 0) { "Workflow block needs an end step" }
            return result
        }

        private fun operation(step: ScriptStep, depth: Int): Operation {
            val params = step.params
            fun requireParams(vararg names: String) {
                require(params.keys == names.toSet()) { "Invalid parameters for ${step.type}" }
            }
            fun variableName(key: String) = params.getValue(key).also {
                require(variable.matches(it)) { "Invalid workflow variable" }
            }
            fun boundedInt(key: String, allowed: IntRange): Int = params.getValue(key).toIntOrNull()
                ?.takeIf { it in allowed } ?: throw IllegalArgumentException("Workflow value is out of bounds: $key")

            return when (step.type) {
                "wait" -> {
                    requireParams("ms")
                    Operation.Wait(boundedInt("ms", 1..5000))
                }
                "set" -> {
                    requireParams("variable", "value")
                    Operation.Set(variableName("variable"), primitive(params.getValue("value")))
                }
                "pick" -> {
                    requireParams("from", "field", "variable")
                    Operation.Pick(variableName("from"), variableName("field"), variableName("variable"))
                }
                "if", "assert" -> {
                    requireParams("variable", "equals")
                    val name = variableName("variable")
                    val expected = primitive(params.getValue("equals"))
                    if (step.type == "if") Operation.If(name, expected, block(depth + 1))
                    else Operation.Assert(name, expected)
                }
                "repeat" -> {
                    requireParams("count")
                    Operation.Repeat(boundedInt("count", 1..8), block(depth + 1))
                }
                "output" -> {
                    requireParams("variable")
                    Operation.Output(variableName("variable"))
                }
                "tool" -> {
                    val name = params["name"]
                    require(name != null && name in allowedTools && params.keys.all { it in setOf("name", "args", "save", "bind") }) {
                        "Tool unavailable for offline workflows"
                    }
                    val args = Json.parseToJsonElement(params["args"] ?: "{}") as? JsonObject
                        ?: throw IllegalArgumentException("Workflow tool arguments must be a JSON object")
                    val bind = Json.parseToJsonElement(params["bind"] ?: "{}") as? JsonObject
                        ?: throw IllegalArgumentException("Workflow bindings must be a JSON object")
                    require(bind.size + args.size <= 8 && args.keys.intersect(bind.keys).isEmpty()) { "Invalid workflow tool arguments" }
                    val variables = bind.mapValues { (key, entry) ->
                        val reference = entry as? JsonPrimitive
                        require(variable.matches(key) && reference?.isString == true && variable.matches(reference.content)) {
                            "Invalid workflow argument binding"
                        }
                        reference.content
                    }
                    Operation.Call(name, args, variables, params["save"]?.let { variableName("save") })
                }
                else -> throw IllegalArgumentException("Action unavailable for offline workflows: ${step.type}")
            }
        }
    }
}
