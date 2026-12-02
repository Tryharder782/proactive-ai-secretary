package ai.lifemanager.escalator.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceTokenPolicyTest {
    @Test
    fun bakedTokenSeedsOrOverridesSavedWhileBlankPreservesSavedToken() {
        assertEquals("baked-1", DeviceTokenPolicy.resolveToken(savedToken = null, bakedToken = "baked-1"))
        assertEquals("baked-2", DeviceTokenPolicy.resolveToken(savedToken = "old-1", bakedToken = " baked-2 "))
        assertEquals("saved-1", DeviceTokenPolicy.resolveToken(savedToken = " saved-1 ", bakedToken = ""))
        assertEquals("saved-1", DeviceTokenPolicy.resolveToken(savedToken = "saved-1", bakedToken = null))
        assertEquals("", DeviceTokenPolicy.resolveToken(savedToken = null, bakedToken = ""))
    }

    @Test
    fun didTokenChangeTriggersOnlyWhenExistingTokenSwitchesToAnother() {
        assertFalse(DeviceTokenPolicy.didTokenChange(savedToken = null, resolvedToken = "tok-a"))
        assertFalse(DeviceTokenPolicy.didTokenChange(savedToken = "", resolvedToken = "tok-a"))
        assertFalse(DeviceTokenPolicy.didTokenChange(savedToken = "tok-a", resolvedToken = " tok-a "))
        assertFalse(DeviceTokenPolicy.didTokenChange(savedToken = "tok-a", resolvedToken = ""))
        assertTrue(DeviceTokenPolicy.didTokenChange(savedToken = "tok-owner", resolvedToken = "tok-friend"))
    }
}
