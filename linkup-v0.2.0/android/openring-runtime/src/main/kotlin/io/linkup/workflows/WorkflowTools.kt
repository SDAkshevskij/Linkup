package io.linkup.workflows

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The low-risk native tool contract approved for local offline execution. */
object WorkflowTools {
    val names = setOf("activity_day_summary", "battery_status", "device_time")

    suspend fun execute(
        source: String,
        tool: suspend (String, JsonObject) -> JsonElement,
        current: () -> Boolean,
        progress: (String) -> Unit,
    ): JsonElement = WorkflowProgram.parse(source, names).execute(tool, current, progress)
}
