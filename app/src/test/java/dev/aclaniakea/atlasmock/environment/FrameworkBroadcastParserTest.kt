package dev.aclaniakea.atlasmock.environment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameworkBroadcastParserTest {
    private val action = "8f0688f1-f962-48fc-9b56-bff8622cc8ae"
    private val manager = """
        * ReceiverList{ac906bc 6122 system/1000/u0 local:receiver}
          Filter #0: BroadcastFilter{one}
            Action: "$action"
            requiredPermission=android.permission.BRICK
          Filter #1: BroadcastFilter{two}
            Action: "$action"
            Scheme: "module"
            requiredPermission=android.permission.BRICK
    """.trimIndent()

    @Test fun findsManagerAmongScopeCallbacks() {
        val callback = """
            * ReceiverList{a8d08fd 6122 system/1000/u0 local:callback}
              Filter #0: BroadcastFilter{scope}
                Action: "a0b43780-a823-4601-a823-e6850bb43fdf"
                Scheme: "module"
                requiredPermission=android.permission.BRICK
        """.trimIndent()
        assertEquals(action, FrameworkBroadcastParser.openManagerAction("$callback\n--\n$manager\n$callback"))
    }

    @Test fun ignoresNonSystemAndUnprotectedReceivers() {
        assertNull(FrameworkBroadcastParser.openManagerAction(manager.replace("system/1000/u0", "app/10470/u0")))
        assertNull(FrameworkBroadcastParser.openManagerAction(manager.replace("android.permission.BRICK", "other.permission")))
    }

    @Test fun requiresMatchingPlainAndModuleFilters() {
        assertNull(FrameworkBroadcastParser.openManagerAction(manager.replace("Filter #1", "Filter #2")))
        assertNull(FrameworkBroadcastParser.openManagerAction(manager.replace("Scheme: \"module\"", "Scheme: \"other\"")))
        assertNull(FrameworkBroadcastParser.openManagerAction(manager.replace("Filter #1:", "Scheme: \"module\"\nFilter #1:")))
    }

    @Test fun actionChangesAfterFrameworkRestart() {
        val nextBoot = "cbc26fbe-e918-4929-a64b-9825fd9f22f0"
        assertEquals(nextBoot, FrameworkBroadcastParser.openManagerAction(manager.replace(action, nextBoot)))
        assertNull(FrameworkBroadcastParser.openManagerAction(""))
    }
}
