package com.w3ir.notepad

import com.w3ir.notepad.security.PinHasher
import com.w3ir.notepad.util.PrefsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinHasherTest {

    @Test
    fun verify_acceptsCorrectPin_rejectsWrongPin() {
        val stored = PinHasher.hash("4821", iterations = 1_000)
        assertTrue(PinHasher.verify("4821", stored))
        assertFalse(PinHasher.verify("4822", stored))
        assertFalse(PinHasher.verify("", stored))
    }

    @Test
    fun hash_isSalted() {
        // Same PIN must not produce the same stored value (defeats precomputed tables)
        assertNotEquals(PinHasher.hash("0000", 1_000), PinHasher.hash("0000", 1_000))
    }

    @Test
    fun verify_rejectsMalformedOrLegacyValues() {
        assertFalse(PinHasher.verify("1234", null))
        assertFalse(PinHasher.verify("1234", ""))
        // Old unsalted SHA-256 hex format is not accepted
        assertFalse(PinHasher.verify("1234", "03ac674216f3e15c761ee1a5e255f067953623c8b388b4459e13f978d7c846f4"))
        assertFalse(PinHasher.verify("1234", "pbkdf2\$abc\$zz\$zz"))
    }

    @Test
    fun lockout_startsAfterFreeAttempts_andGrowsWithCap() {
        assertEquals(0L, PrefsManager.lockoutDurationMs(PrefsManager.FREE_ATTEMPTS - 1))
        assertEquals(30_000L, PrefsManager.lockoutDurationMs(PrefsManager.FREE_ATTEMPTS))
        assertEquals(60_000L, PrefsManager.lockoutDurationMs(PrefsManager.FREE_ATTEMPTS + 1))
        assertEquals(30 * 60_000L, PrefsManager.lockoutDurationMs(PrefsManager.FREE_ATTEMPTS + 50))
    }
}
