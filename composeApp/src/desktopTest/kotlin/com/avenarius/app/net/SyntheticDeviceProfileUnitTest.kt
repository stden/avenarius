package com.avenarius.app.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyntheticDeviceProfileUnitTest {
    @Test
    fun syntheticDeviceProfileIsDeterministicAndWellFormed() {
        val first = syntheticDeviceProfile("device-alpha-1234")
        val second = syntheticDeviceProfile("device-alpha-1234")

        assertEquals(first, second)
        assertTrue(first.deviceName.isNotBlank())
        assertTrue(first.osVersion.startsWith("Android "))
        assertTrue(Regex("""\d+dpi \d+dpi \d+x\d+""").matches(first.screen))
        assertTrue(first.locale.isNotBlank())
        assertEquals(first.locale, first.deviceLocale)
        assertTrue(first.timezone.isNotBlank())
    }

    @Test
    fun syntheticDeviceProfileDistributesAcrossMultipleModelsAndHandlesEdgeIds() {
        val profiles = (0 until 32).map { syntheticDeviceProfile("install-$it") }
        val distinctModels = profiles.map { it.deviceName }.toSet()
        assertTrue(distinctModels.size >= 4, "Expected multiple phone models, got $distinctModels")

        val emptyProfile = syntheticDeviceProfile("")
        val unicodeProfile = syntheticDeviceProfile("устройство-🚀-42")
        assertTrue(emptyProfile.deviceName.isNotBlank())
        assertTrue(unicodeProfile.osVersion.startsWith("Android "))
    }
}
