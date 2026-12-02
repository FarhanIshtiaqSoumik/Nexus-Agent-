package com.example.data.remote.research

import com.example.core.error.AppError
import com.example.core.error.AppErrorCode
import com.example.core.error.AppResult
import com.example.core.security.UrlSafetyValidator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.concurrent.TimeUnit

data class ExtractedWebPage(
    val finalUrl: String,
    val title: String,
    val extractedText: String,
    val publishedDate: String?,
    val accessedAtEpochMs: Long,
    val contentTruncated: Boolean,
    val jsWarning: Boolean,
)

class WebPageReader(
    baseClient: OkHttpClient,
    private val dnsResolver: UrlSafetyValidator.DnsResolver = UrlSafetyValidator.systemDnsResolver,
    private val maxBytes: Int = 512 * 1024,
) {
    private val safeClient: OkHttpClient = baseClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val resolved = dnsResolver.resolveAll(hostname)
                if (resolved.isEmpty() || resolved.any { UrlSafetyValidator.isDisallowedAddress(it) }) {
                    throw SecurityException("Blocked unsafe network destination: $hostname")
                }
                return resolved.toList()
            }
        })
        .build()

    suspend fun readPublicPage(rawUrl: String): AppResult<ExtractedWebPage> = withContext(Dispatchers.IO) {
        var currentUrl = rawUrl.trim()
        var hops = 0
        try {
            while (hops <= MAX_REDIRECTS) {
                when (val validation = UrlSafetyValidator.validateAndResolve(currentUrl, dnsResolver)) {
                    is AppResult.Failure -> return@withContext validation
                    is AppResult.Success -> Unit
                }

                val req = Request.Builder()
                    .url(currentUrl)
                    .get()
                    .header("User-Agent", "AgentyAndroidAgent/1.0 (+https://developer.android.com)")
                    .header("Accept", "text/html, text/plain, text/markdown, application/xhtml+xml;q=0.9")
                    .build()

                safeClient.newCall(req).execute().use { resp ->
                    val code = resp.code
                    if (code in 300..399) {
                        val location = resp.header("Location")
                            ?: return@withContext AppResult.Failure(
                                AppError.from(AppErrorCode.WEB_PAGE_BLOCKED, httpStatus = code)
                            )
                        val resolvedNext = resp.request.url.resolve(location)?.toString()
                            ?: return@withContext AppResult.Failure(AppError.from(AppErrorCode.WEB_UNSAFE_ADDRESS))
                        currentUrl = resolvedNext
                        hops++
                        return@use
                    }

                    if (code == 401 || code == 403 || code == 407 || code == 451) {
                        return@withContext AppResult.Failure(
                            AppError.from(
                                AppErrorCode.WEB_PAGE_BLOCKED,
                                httpStatus = code,
                                rawDetails = "HTTP $code for $currentUrl"
                            )
                        )
                    }
                    if (!resp.isSuccessful) {
                        return@withContext AppResult.Failure(
                            AppError.from(
                                AppErrorCode.WEB_PAGE_UNREADABLE,
                                overrideMessage = "Page returned HTTP $code.",
                                httpStatus = code
                            )
                        )
                    }

                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    if (contentType.isNotBlank() &&
                        !contentType.contains("text/") &&
                        !contentType.contains("html") &&
                        !contentType.contains("xml") &&
                        !contentType.contains("json")
                    ) {
                        return@withContext AppResult.Failure(
                            AppError.from(
                                AppErrorCode.WEB_PAGE_UNREADABLE,
                                overrideMessage = "Unsupported page content type ($contentType)."
                            )
                        )
                    }

                    val bodyStream = resp.body?.byteStream()
                        ?: return@withContext AppResult.Failure(AppError.from(AppErrorCode.WEB_PAGE_UNREADABLE))

                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    var total = 0
                    var truncated = false
                    while (true) {
                        val read = bodyStream.read(chunk)
                        if (read <= 0) break
                        val allowed = minOf(read, maxBytes - total)
                        if (allowed > 0) {
                            buffer.write(chunk, 0, allowed)
                            total += allowed
                        }
                        if (total >= maxBytes) {
                            truncated = true
                            break
                        }
                    }

                    val rawHtml = buffer.toString(Charsets.UTF_8.name())
                    val isHtml = contentType.contains("html") || rawHtml.contains("<html", ignoreCase = true)
                    val title = if (isHtml) extractTitle(rawHtml) ?: currentUrl else currentUrl
                    val published = if (isHtml) extractPublishedDate(rawHtml) else null
                    val text = if (isHtml) extractReadableText(rawHtml) else rawHtml.trim()

                    val lower = rawHtml.lowercase()
                    val jsWarning = isHtml && text.length < 220 &&
                        (lower.contains("enable javascript") || lower.contains("__next_data__") || lower.contains("id=\"root\""))

                    if (text.length < 40) {
                        return@withContext AppResult.Failure(
                            AppError.from(
                                AppErrorCode.WEB_PAGE_UNREADABLE,
                                overrideMessage = if (jsWarning) {
                                    "This page appears to require JavaScript or sign-in to render its content."
                                } else {
                                    AppErrorCode.WEB_PAGE_UNREADABLE.defaultMessage
                                }
                            )
                        )
                    }

                    return@withContext AppResult.Success(
                        ExtractedWebPage(
                            finalUrl = currentUrl,
                            title = title,
                            extractedText = text.take(24_000),
                            publishedDate = published,
                            accessedAtEpochMs = System.currentTimeMillis(),
                            contentTruncated = truncated || text.length > 24_000,
                            jsWarning = jsWarning
                        )
                    )
                }
            }
            AppResult.Failure(
                AppError.from(
                    AppErrorCode.WEB_PAGE_BLOCKED,
                    overrideMessage = "Too many redirects while opening this page."
                )
            )
        } catch (se: SecurityException) {
            AppResult.Failure(AppError.from(AppErrorCode.WEB_UNSAFE_ADDRESS, rawDetails = se.message))
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AppResult.Failure(
                AppError.from(
                    AppErrorCode.WEB_PAGE_UNREADABLE,
                    overrideMessage = "Failed to fetch page: ${t.javaClass.simpleName}",
                    rawDetails = t.message
                )
            )
        }
    }

    private fun extractTitle(html: String): String? {
        val m = TITLE_REGEX.find(html) ?: return null
        return decodeHtmlEntities(m.groupValues[1].trim()).take(200).takeIf { it.isNotBlank() }
    }

    private fun extractPublishedDate(html: String): String? {
        val m = META_DATE_REGEX.find(html) ?: return null
        return m.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.trim()?.take(64)
    }

    private fun extractReadableText(html: String): String {
        var cleaned = SCRIPT_STYLE_REGEX.replace(html, " ")
        cleaned = BLOCK_TAG_REGEX.replace(cleaned, "\n")
        cleaned = ALL_TAGS_REGEX.replace(cleaned, " ")
        cleaned = decodeHtmlEntities(cleaned)
        return cleaned.lines()
            .map { it.trim().replace(MULTI_SPACE_REGEX, " ") }
            .filter { it.isNotBlank() }
            .joinToString("\n")
    }

    private fun decodeHtmlEntities(text: String): String {
        return text
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
    }

    companion object {
        private const val MAX_REDIRECTS = 5
        private val TITLE_REGEX = Regex("""(?is)<title[^>]*>(.*?)</title>""")
        private val META_DATE_REGEX = Regex(
            """(?is)<meta[^>]+(?:property|name)=["'](?:article:published_time|datePublished|pubdate|date)["'][^>]+content=["']([^"']+)["']"""
        )
        private val SCRIPT_STYLE_REGEX = Regex("""(?is)<(script|style|noscript|svg|head)[^>]*>.*?</\1>""")
        private val BLOCK_TAG_REGEX = Regex("""(?i)</?(p|div|section|article|li|h[1-6]|tr|br|blockquote)[^>]*>""")
        private val ALL_TAGS_REGEX = Regex("""<[^>]+>""")
        private val MULTI_SPACE_REGEX = Regex("""[ \t]+""")
    }
}
