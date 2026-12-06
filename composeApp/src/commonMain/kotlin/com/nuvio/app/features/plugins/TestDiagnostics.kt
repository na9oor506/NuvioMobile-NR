package com.nuvio.app.features.plugins

import co.touchlab.kermit.Logger

private val log = Logger.withTag("TestDiagnostics")

data class TestDiagnostics(
    val steps: MutableList<String> = mutableListOf(),
) {
    fun addStep(step: String) {
        steps.add(step)
        log.d { step }
    }
}
