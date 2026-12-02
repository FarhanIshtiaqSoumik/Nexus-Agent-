package com.example.core.security

/**
 * Redacts API keys, OAuth bearer tokens, authorization headers, and likely OTP codes
 * before any text is persisted to diagnostic logs, exports, or error summaries.
 */
object SecretRedactor {
    private val bearerRegex = Regex("""(?i)(Bearer|Basic)\s+[A-Za-z0-9\-._~+/]+=*""")
    private val googleKeyRegex = Regex("""AIza[0-9A-Za-z\-_]{20,}""")
    private val groqKeyRegex = Regex("""gsk_[0-9A-Za-z]{16,}""")
    private val openRouterKeyRegex = Regex("""sk-or-(?:v1-)?[0-9A-Za-z\-_]{16,}""")
    private val genericSkKeyRegex = Regex("""sk-[0-9A-Za-z\-_]{20,}""")
    private val headerKeyRegex = Regex("""(?i)(x-goog-api-key|authorization|api[-_]?key|client_secret|refresh_token|access_token)\s*[:=]\s*["']?([^\s"',}]+)["']?""")
    private val otpLineRegex = Regex("""(?i)\b(otp|one[- ]time(?: password| code)?|verification code|2fa|security code)\b[^\n\r]{0,40}\b\d{4,8}\b""")

    fun redact(input: String): String {
        if (input.isBlank()) return input
        var out = input
        out = bearerRegex.replace(out) { "${it.groupValues[1]} [REDACTED]" }
        out = googleKeyRegex.replace(out, "[REDACTED_GEMINI_KEY]")
        out = groqKeyRegex.replace(out, "[REDACTED_GROQ_KEY]")
        out = openRouterKeyRegex.replace(out, "[REDACTED_OPENROUTER_KEY]")
        out = genericSkKeyRegex.replace(out, "[REDACTED_API_KEY]")
        out = headerKeyRegex.replace(out) { "${it.groupValues[1]}=[REDACTED]" }
        out = otpLineRegex.replace(out, "[REDACTED_VERIFICATION_CODE]")
        return out
    }

    fun maskKey(key: String?): String {
        if (key.isNullOrBlank()) return "Not set"
        val trimmed = key.trim()
        if (trimmed.length <= 8) return "••••" + trimmed.takeLast(2)
        val prefix = trimmed.take(4)
        val suffix = trimmed.takeLast(4)
        return "$prefix••••$suffix"
    }
}
