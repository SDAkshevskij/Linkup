package com.openring.domain

import kotlinx.coroutines.CancellationException

/** Step loop extracted from OpenRing ScriptExecutor.execute for a host-provided action broker. */
internal suspend fun <Step> executeSteps(
    steps: List<Step>,
    current: () -> Boolean,
    onStepComplete: (Int, Step) -> Unit,
    executeStep: suspend (Step) -> Unit,
) {
    for ((index, step) in steps.withIndex()) {
        if (!current()) throw CancellationException("Workflow was stopped")
        onStepComplete(index, step)
        executeStep(step)
        if (!current()) throw CancellationException("Workflow was stopped")
    }
}
