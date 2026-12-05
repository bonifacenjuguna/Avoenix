package com.avoenix.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRedactorTest {
    @Test fun jwtIsRemoved() {
        val jwt = "eyJhbGciOiJSUzI1NiIsImtpZCI6IjEyMyJ9.eyJzdWIiOiIxMjM0NTYifQ.c2lnbmF0dXJlLXZhbHVl"
        val out = LogRedactor.redact("got $jwt from google")
        assertFalse(out.contains("eyJ")); assertTrue(out.contains("[token]"))
    }
    @Test fun passwordAndTokenPairsAreRemoved() {
        assertEquals("login password=[redacted] ok", LogRedactor.redact("login password=hunter2 ok"))
        assertEquals("{\"access_token\": [redacted]}", LogRedactor.redact("{\"access_token\": \"abc123\"}"))
        assertFalse(LogRedactor.redact("Authorization: Bearer abc.def-ghi").contains("abc.def"))
        assertFalse(LogRedactor.redact("pin=1234").contains("1234"))
    }
    @Test fun queryValuesAndEmailsAreRemoved() {
        val out = LogRedactor.redact("GET https://x.test/cb?code=abc&state=zzz for jane.doe@gmail.com")
        assertFalse(out.contains("abc")); assertFalse(out.contains("zzz")); assertFalse(out.contains("jane.doe"))
        assertTrue(out.contains("[email]"))
    }
    @Test fun longOpaqueStringsAreRemoved() {
        assertFalse(LogRedactor.redact("key AbCdEfGhIjKlMnOpQrStUvWxYz0123456789 end").contains("AbCdEf"))
    }
    @Test fun ordinaryDiagnosticsSurvive() {
        val line = "Credential Manager reported cancellation: type=android.credentials.GetCredentialException.TYPE_USER_CANCELED msg=activity is cancelled by the user."
        assertEquals(line, LogRedactor.redact(line))
        assertEquals("Overlay started on com.avoenix.app, window 320 x 480 dp", LogRedactor.redact("Overlay started on com.avoenix.app, window 320 x 480 dp"))
    }
    @Test fun overlongLinesAreCut() {
        assertTrue(LogRedactor.redact("a ".repeat(5000)).length <= LogRedactor.MAX_LINE + 1)
    }
}
