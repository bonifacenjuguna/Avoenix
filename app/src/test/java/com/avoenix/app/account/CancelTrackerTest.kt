package com.avoenix.app.account

import org.junit.Assert.*
import org.junit.Test

class CancelTrackerTest {
    private var t = 0L
    private fun tracker() = CancelTracker(clock = { t })

    @Test fun firstCancelIsRespectedSilently() { assertFalse(tracker().onCancel()) }
    @Test fun secondCancelInWindowIsSurfaced() { val c = tracker(); c.onCancel(); t += 5_000; assertTrue(c.onCancel()) }
    @Test fun cancelsFarApartAreIndependent() { val c = tracker(); c.onCancel(); t += 10 * 60_000; assertFalse(c.onCancel()) }
    @Test fun successResetsTheStreak() { val c = tracker(); c.onCancel(); c.reset(); assertFalse(c.onCancel()) }

    @Test fun sha1IsColonSeparatedUppercaseHex() {
        // SHA-1 of the empty input is a well-known constant
        assertEquals("DA:39:A3:EE:5E:6B:4B:0D:32:55:BF:EF:95:60:18:90:AF:D8:07:09", GoogleAuth.sha1Hex(ByteArray(0)))
    }
    @Test fun projectNumberComesFromClientId() {
        assertEquals("123456789012", GoogleAuth.projectNumber("123456789012-abcdef.apps.googleusercontent.com"))
        assertEquals("?", GoogleAuth.projectNumber("not-a-client-id"))
    }
}
