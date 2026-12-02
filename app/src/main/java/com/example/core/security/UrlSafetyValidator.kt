package com.example.core.security

import com.example.core.error.AppError
import com.example.core.error.AppErrorCode
import com.example.core.error.AppResult
import java.net.InetAddress
import java.net.URI
import java.util.Locale

/**
 * Validates public HTTP/HTTPS URLs and resolved IP addresses to block SSRF
 * against loopback, private networks, link-local metadata endpoints, and unsafe schemes.
 */
object UrlSafetyValidator {

    fun interface DnsResolver {
        fun resolveAll(host: String): Array<InetAddress>
    }

    val systemDnsResolver = DnsResolver { host -> InetAddress.getAllByName(host) }

    fun validateUrlSyntax(rawUrl: String): AppResult<URI> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return AppResult.Failure(AppError.from(AppErrorCode.WEB_UNSAFE_ADDRESS))
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return AppResult.Failure(AppError.from(AppErrorCode.WEB_UNSAFE_ADDRESS))

        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") {
            return AppResult.Failure(
                AppError.from(
                    AppErrorCode.WEB_UNSAFE_ADDRESS,
                    overrideMessage = "Only public http:// and https:// URLs are allowed."
                )
            )
        }
        if (!uri.userInfo.isNullOrBlank()) {
            return AppResult.Failure(
                AppError.from(
                    AppErrorCode.WEB_UNSAFE_ADDRESS,
                    overrideMessage = "URLs containing embedded credentials are blocked."
                )
            )
        }
        val host = uri.host?.lowercase(Locale.US)
            ?: return AppResult.Failure(AppError.from(AppErrorCode.WEB_UNSAFE_ADDRESS))

        if (isBlockedHostname(host) || isBlockedIpLiteral(host)) {
            return AppResult.Failure(AppError.from(AppErrorCode.WEB_UNSAFE_ADDRESS))
        }
        return AppResult.Success(uri)
    }

    fun validateAndResolve(
        rawUrl: String,
        resolver: DnsResolver = systemDnsResolver,
    ): AppResult<URI> {
        val syntaxResult = validateUrlSyntax(rawUrl)
        val uri = when (syntaxResult) {
            is AppResult.Success -> syntaxResult.value
            is AppResult.Failure -> return syntaxResult
        }
        val host = uri.host ?: return AppResult.Failure(AppError.from(AppErrorCode.WEB_UNSAFE_ADDRESS))

        val addresses = runCatching { resolver.resolveAll(host) }.getOrElse { ex ->
            return AppResult.Failure(
                AppError.from(
                    AppErrorCode.WEB_PAGE_BLOCKED,
                    overrideMessage = "Could not resolve host \"$host\".",
                    rawDetails = ex.message
                )
            )
        }
        if (addresses.isEmpty() || addresses.any { isDisallowedAddress(it) }) {
            return AppResult.Failure(AppError.from(AppErrorCode.WEB_UNSAFE_ADDRESS))
        }
        return AppResult.Success(uri)
    }

    fun isBlockedHostname(host: String): Boolean {
        val normalized = host.lowercase(Locale.US).trimEnd('.')
        return normalized == "localhost" ||
            normalized.endsWith(".localhost") ||
            normalized.endsWith(".local") ||
            normalized.endsWith(".internal") ||
            normalized == "metadata.google.internal" ||
            normalized == "0.0.0.0" ||
            normalized == "::1" ||
            normalized == "[::1]"
    }

    fun isBlockedIpLiteral(host: String): Boolean {
        val stripped = host.trim().removePrefix("[").removeSuffix("]")
        // Block decimal/octal/hex single-token IP obfuscation (e.g. 2130706433 or 0x7f000001)
        if (stripped.matches(Regex("""^\d+$""")) || stripped.matches(Regex("""^0x[0-9a-fA-F]+$"""))) {
            return true
        }
        val ipv4Match = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(stripped)
        if (ipv4Match != null) {
            val octets = ipv4Match.groupValues.drop(1).map { it.toIntOrNull() ?: return true }
            if (octets.any { it !in 0..255 }) return true
            val addr = InetAddress.getByAddress(octets.map { it.toByte() }.toByteArray())
            return isDisallowedAddress(addr)
        }
        if (stripped.contains(':')) {
            val addr = runCatching { InetAddress.getByName(stripped) }.getOrNull() ?: return true
            return isDisallowedAddress(addr)
        }
        return false
    }

    fun isDisallowedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        val bytes = addr.address
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // 100.64.0.0/10 CGNAT
            if (b0 == 100 && b1 in 64..127) return true
            // 0.0.0.0/8
            if (b0 == 0) return true
            // 169.254.0.0/16 metadata / link-local
            if (b0 == 169 && b1 == 254) return true
            // 127.0.0.0/8
            if (b0 == 127) return true
            // 10.0.0.0/8
            if (b0 == 10) return true
            // 172.16.0.0/12
            if (b0 == 172 && b1 in 16..31) return true
            // 192.168.0.0/16
            if (b0 == 192 && b1 == 168) return true
            // 192.0.0.0/24, 198.18.0.0/15 benchmark
            if (b0 == 198 && (b1 == 18 || b1 == 19)) return true
        } else if (bytes.size == 16) {
            val first = bytes[0].toInt() and 0xFF
            // Unique Local IPv6 fc00::/7
            if ((first and 0xFE) == 0xFC) return true
            // IPv4-mapped IPv6 ::ffff:0:0/96
            val isV4Mapped = (0..9).all { bytes[it].toInt() == 0 } &&
                (bytes[10].toInt() and 0xFF) == 0xFF &&
                (bytes[11].toInt() and 0xFF) == 0xFF
            if (isV4Mapped) {
                val v4 = InetAddress.getByAddress(bytes.copyOfRange(12, 16))
                return isDisallowedAddress(v4)
            }
        }
        return false
    }
}
