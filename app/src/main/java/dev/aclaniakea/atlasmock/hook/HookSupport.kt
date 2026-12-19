package dev.aclaniakea.atlasmock.hook

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.lang.reflect.Modifier

internal object HookSupport {
    fun isHookableMethod(modifiers: Int, isSynthetic: Boolean, isBridge: Boolean): Boolean =
        !Modifier.isAbstract(modifiers) &&
            !Modifier.isNative(modifiers) &&
            !isSynthetic &&
            !isBridge

    fun hookConcreteMethods(clazz: Class<*>, methodName: String, hook: XC_MethodHook): Int {
        var hooked = 0
        runCatching {
            clazz.declaredMethods
                .filter { method ->
                    method.name == methodName &&
                        isHookableMethod(method.modifiers, method.isSynthetic, method.isBridge)
                }
                .forEach { method ->
                    runCatching {
                        XposedBridge.hookMethod(method, hook)
                        hooked++
                    }
                }
        }
        return hooked
    }
}
