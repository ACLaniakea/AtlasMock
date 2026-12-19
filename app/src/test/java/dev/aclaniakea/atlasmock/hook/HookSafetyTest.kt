package dev.aclaniakea.atlasmock.hook

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

class HookSafetyTest {
    @Test
    fun rejectsAbstractNativeSyntheticAndBridgeMethods() {
        assertFalse(HookSupport.isHookableMethod(Modifier.PUBLIC or Modifier.ABSTRACT, isSynthetic = false, isBridge = false))
        assertFalse(HookSupport.isHookableMethod(Modifier.PUBLIC or Modifier.NATIVE, isSynthetic = false, isBridge = false))
        assertFalse(HookSupport.isHookableMethod(Modifier.PUBLIC, isSynthetic = true, isBridge = false))
        assertFalse(HookSupport.isHookableMethod(Modifier.PUBLIC, isSynthetic = false, isBridge = true))
        assertFalse(RadioEnvironmentHook.isHookableMethod(Modifier.PUBLIC or Modifier.ABSTRACT, isSynthetic = false, isBridge = false))
    }

    @Test
    fun acceptsConcreteNormalMethods() {
        assertTrue(HookSupport.isHookableMethod(Modifier.PUBLIC, isSynthetic = false, isBridge = false))
        assertTrue(HookSupport.isHookableMethod(Modifier.PROTECTED, isSynthetic = false, isBridge = false))
        assertTrue(RadioEnvironmentHook.isHookableMethod(Modifier.PUBLIC, isSynthetic = false, isBridge = false))
    }
}
