package com.avoenix.app.core

/**
 * Removes anything that looks secret from a line of text BEFORE it is written to the app log.
 * Pure Kotlin (no Android classes) so it is unit tested.
 *
 * This is a safety net, not the plan: callers must still never pass passwords, tokens or ID tokens in.
 * Rules, in order: JWTs, "Bearer ..." values, key=value / "key": "value" pairs whose key names a secret,
 * URL query values, e-mail addresses, and any long opaque run of letters and digits.
 */
object LogRedactor {
    const val MAX_LINE = 2000

    private val jwt = Regex("""eyJ[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]{5,}\.[A-Za-z0-9_-]*""")
    private val bearer = Regex("""(?i)\bbearer\s+[A-Za-z0-9._~+/=-]+""")
    private val secretKeys =
        "password|passwd|pwd|passphrase|pass|secret|client_secret|token|id_token|access_token|refresh_token|auth_token|" +
            "api[_-]?key|apikey|authorization|cookie|set-cookie|session|sessionid|nonce|credential|private[_-]?key|pin|otp"
    private val keyValue = Regex(
        """(?i)(["']?\b(?:$secretKeys)["']?\s*[:=]\s*)("[^"]*"|'[^']*'|[^\s,;&}\]]+)"""
    )
    private val queryValue = Regex("""([?&][^=\s&#]+=)([^&\s#]+)""")
    private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}""")
    private val longOpaque = Regex("""(?<![A-Za-z0-9])[A-Za-z0-9_-]{32,}(?![A-Za-z0-9])""")

    fun redact(input: String): String {
        var s = if (input.length > MAX_LINE) input.take(MAX_LINE) + "…" else input
        s = jwt.replace(s, "[token]")
        s = bearer.replace(s, "Bearer [redacted]")
        s = keyValue.replace(s) { m -> m.groupValues[1] + "[redacted]" }
        s = queryValue.replace(s) { m -> m.groupValues[1] + "[redacted]" }
        s = email.replace(s, "[email]")
        s = longOpaque.replace(s, "[redacted]")
        return s
    }
}
