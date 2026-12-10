package io.linkup.engine

import com.phoneuse.model.InputItem
import com.phoneuse.model.ModelClient
import com.phoneuse.model.ModelTurn
import com.phoneuse.model.ToolSpec
import kotlinx.serialization.json.*

/** Converts the donor's model interface to LinkUp's existing official SIWC Responses transport. */
internal class SiwcModel(private val model: String, private val wire: DonorRun.Exchange) : ModelClient {
    private val receivedIds = HashSet<String>()

    override suspend fun next(
        instructions: String,
        input: List<InputItem>,
        tools: List<ToolSpec>,
        onTextDelta: (String) -> Unit,
    ): ModelTurn {
        val request = buildJsonObject {
            put("model", model)
            put("instructions", instructions)
            put("store", false)
            put("stream", true)
            put("input", JsonArray(input.map(::item)))
            if (tools.isNotEmpty()) put("tools", buildJsonArray {
                add(buildJsonObject {
                    put("type", "namespace")
                    put("name", "linkup")
                    put("description", "Tool modules available to LinkUp on this device.")
                    put("tools", JsonArray(tools.map { spec ->
                        buildJsonObject {
                            put("type", "function")
                            put("name", spec.name)
                            put("description", spec.description)
                            put("parameters", spec.parameters)
                            put("strict", false)
                        }
                    }))
                })
            })
        }
        val response = Json.parseToJsonElement(wire.complete(request.toString())).jsonObject
        require(response.text("status") == "completed") { "Response did not complete" }
        val output = response["output"]?.jsonArray ?: error("Missing output")
        require(output.size <= 32) { "Too many output items" }
        val notes = mutableListOf<String>()
        val calls = mutableListOf<InputItem.FunctionCall>()
        for (element in output) {
            val result = element.jsonObject
            when (result.text("type")) {
                "message" -> result["content"]?.jsonArray.orEmpty().forEach { content ->
                    if (content.jsonObject.text("type") == "output_text") {
                        content.jsonObject.text("text")?.let(notes::add)
                    }
                }
                "function_call" -> {
                    require(result.text("status") in listOf(null, "completed")) { "Incomplete tool call" }
                    val name = result.text("name") ?: error("Missing tool name")
                    val id = result.text("call_id") ?: error("Missing tool ID")
                    val args = result.text("arguments") ?: error("Missing tool arguments")
                    require(id.matches(Regex("[a-zA-Z0-9._:-]{1,160}")) && args.length <= 16_384)
                    require(result.text("namespace") in listOf(null, "linkup")) { "Unknown tool namespace" }
                    require(calls.size < 8 && receivedIds.add(id)) { "Repeated tool call" }
                    calls += InputItem.FunctionCall(id, name, args)
                }
            }
        }
        return ModelTurn(notes.joinToString("\n").ifBlank { null }, calls, null)
    }

    private fun item(input: InputItem): JsonObject = buildJsonObject {
        when (input) {
            is InputItem.UserText -> {
                put("role", "user")
                put("content", input.text)
            }
            is InputItem.AssistantText -> {
                put("role", "assistant")
                put("content", input.text)
            }
            is InputItem.DeveloperText -> {
                put("role", "developer")
                put("content", input.text)
            }
            is InputItem.FunctionCall -> {
                put("type", "function_call")
                put("name", input.name)
                put("namespace", "linkup")
                put("call_id", input.callId)
                put("arguments", input.argumentsJson)
            }
            is InputItem.FunctionOutput -> {
                put("type", "function_call_output")
                put("call_id", input.callId)
                put("output", input.output)
            }
            is InputItem.Reasoning -> error("Opaque reasoning replay is disabled")
            is InputItem.UserImage -> error("Image disclosure requires a separate grant")
        }
    }

    private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content
}
