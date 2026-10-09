package dev.aclaniakea.atlasmock.environment

/** Distinguishes the manager's plain + module filters from module-scope callback filters. */
internal object FrameworkBroadcastParser {
    private val uuidAction = Regex("Action: \"([0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})\"")

    fun openManagerAction(dump: String): String? {
        var systemReceiver = false
        var filter = -1
        var firstAction: String? = null
        var action: String? = null
        var firstHasScheme = false
        var protectedReceiver = false
        for (rawLine in dump.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("* ReceiverList{")) {
                systemReceiver = line.contains("system/1000/u0")
                filter = -1
                firstAction = null
                action = null
                firstHasScheme = false
                protectedReceiver = false
            } else if (line.startsWith("Filter #")) {
                filter = line.substringAfter("#").substringBefore(":").toIntOrNull() ?: -1
                action = null
            } else if (line.startsWith("Action:")) {
                action = uuidAction.matchEntire(line)?.groupValues?.get(1)
                if (filter == 0) firstAction = action
            } else if (line.startsWith("requiredPermission=")) {
                if (filter == 0) protectedReceiver = line == "requiredPermission=android.permission.BRICK"
            } else if (line.startsWith("Scheme:")) {
                if (filter == 0) firstHasScheme = true
                if (systemReceiver && protectedReceiver && filter == 1 && !firstHasScheme &&
                    line == "Scheme: \"module\"" && action != null && action == firstAction
                ) return action
            }
        }
        return null
    }
}
