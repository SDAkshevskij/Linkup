package io.linkup.workflows

import com.openring.data.model.Schedule
import com.openring.data.model.ScriptStep
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Imports the upstream data format. Drafts carry no approval and no schedule. */
object OpenRingDraft {
    private val types = setOf("wait", "launch_app", "find_and_click", "click_node", "swipe",
        "long_press", "back", "home", "extract_text", "tool", "set", "pick", "if", "repeat", "end", "assert", "output")

    fun canonical(source: String): String {
        val encoded = Json.encodeToString(decode(source))
        // The schedule is a fresh upstream default. A model draft cannot arm it.
        val schedule = Json.encodeToString(Schedule())
        return """{"steps":$encoded,"schedule":$schedule}"""
    }

    internal fun decode(source: String): List<ScriptStep> {
        require(source.toByteArray(Charsets.UTF_8).size <= 12_288) { "Workflow draft exceeds its limit" }
        limitNesting(source)
        val raw = Json.parseToJsonElement(source).jsonArray
        require(raw.size in 1..32) { "Invalid number of workflow steps" }
        // Verify the exact JSON shape before decoding with the donor serializer.
        raw.forEach { step ->
            val obj = step.jsonObject
            require(obj.keys.all { it == "type" || it == "params" })
            val type = obj["type"]?.jsonPrimitive
            require(type?.isString == true && type.content in types) { "Unsupported workflow action" }
            obj["params"]?.jsonObject?.let { params ->
                require(params.size <= 8 && params.all { (key, value) ->
                    key.length <= 32 && value.jsonPrimitive.isString && value.jsonPrimitive.content.length <= 512
                }) { "Invalid workflow parameters" }
            }
        }
        return Json.decodeFromString<List<ScriptStep>>(source)
    }

    private fun limitNesting(source: String) {
        var depth = 0
        var quoted = false
        var escaped = false
        for (c in source) {
            if (quoted) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') quoted = false
            } else if (c == '"') {
                quoted = true
            } else if (c == '[' || c == '{') {
                require(++depth <= 8) { "Workflow draft nesting is too deep" }
            } else if (c == ']' || c == '}') {
                require(--depth >= 0) { "Invalid workflow draft" }
            }
        }
        require(depth == 0 && !quoted) { "Invalid workflow draft" }
    }
}
