package dev.aclaniakea.atlasmock.service

import dev.aclaniakea.atlasmock.model.AppRuntimeSnapshot
import dev.aclaniakea.atlasmock.model.SimulationMode
import kotlinx.coroutines.flow.MutableStateFlow

object SimulationRuntime {
    val mode = MutableStateFlow(SimulationMode.STOPPED)
    val routePaused = MutableStateFlow(false)
    val activeAppStates = MutableStateFlow<Map<String, AppRuntimeSnapshot>>(emptyMap())
    val overlayTargetKey = MutableStateFlow<String?>(null)
}
