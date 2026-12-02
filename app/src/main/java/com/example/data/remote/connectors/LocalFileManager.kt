package com.example.data.remote.connectors

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.core.error.AppError
import com.example.core.error.AppErrorCode
import com.example.core.error.AppResult
import com.example.data.local.db.AuthorizedFileDao
import com.example.data.local.db.AuthorizedFileEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.charset.Charset
import java.security.MessageDigest

enum class LineEndingStyle(val sequence: String, val label: String) {
    LF("\n", "LF (Unix)"),
    CRLF("\r\n", "CRLF (Windows)")
}

data class LoadedLocalFile(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val content: String,
    val contentHash: String,
    val charsetName: String,
    val lineEnding: LineEndingStyle,
    val isWritable: Boolean,
    val isPersistable: Boolean,
)

data class FileConflictInfo(
    val diskContent: String,
    val diskHash: String,
    val diskLastModified: Long,
)

class LocalFileManager(
    private val context: Context,
    private val authorizedFileDao: AuthorizedFileDao,
) {
    private val resolver: ContentResolver = context.contentResolver

    fun tryTakePersistablePermission(uri: Uri): Boolean {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        return runCatching {
            resolver.takePersistableUriPermission(uri, flags)
            true
        }.getOrElse {
            runCatching {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                false
            }.getOrDefault(false)
        }
    }

    suspend fun readFile(uri: Uri): AppResult<LoadedLocalFile> = withContext(Dispatchers.IO) {
        val metadata = queryMetadata(uri)
            ?: return@withContext AppResult.Failure(AppError.from(AppErrorCode.FILE_PERMISSION_EXPIRED))

        val (displayName, mimeType, sizeBytes, lastMod, isWritable) = metadata

        if (!isSupportedTextOrMarkdown(displayName, mimeType)) {
            return@withContext AppResult.Failure(
                AppError.from(
                    AppErrorCode.FILE_UNSUPPORTED,
                    overrideMessage = "\"$displayName\" ($mimeType) is not a supported plain-text or Markdown file."
                )
            )
        }
        if (sizeBytes > MAX_FILE_BYTES) {
            return@withContext AppResult.Failure(
                AppError.from(
                    AppErrorCode.FILE_TOO_LARGE,
                    overrideMessage = "\"$displayName\" is ${sizeBytes / 1024} KB, exceeding the ${MAX_FILE_BYTES / 1024} KB safe editing limit."
                )
            )
        }

        val rawBytes = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                val bytes = stream.readBytes()
                if (bytes.size > MAX_FILE_BYTES) {
                    return@withContext AppResult.Failure(AppError.from(AppErrorCode.FILE_TOO_LARGE))
                }
                bytes
            } ?: return@withContext AppResult.Failure(AppError.from(AppErrorCode.FILE_NOT_FOUND))
        }.getOrElse { ex ->
            val code = if (ex is SecurityException) AppErrorCode.FILE_PERMISSION_EXPIRED else AppErrorCode.FILE_NOT_FOUND
            return@withContext AppResult.Failure(AppError.from(code, rawDetails = ex.message))
        }

        val decoded = decodeTextBytes(rawBytes)
            ?: return@withContext AppResult.Failure(
                AppError.from(
                    AppErrorCode.FILE_UNSUPPORTED,
                    overrideMessage = "Unsupported character encoding or binary bytes detected in \"$displayName\"."
                )
            )

        val (text, charset) = decoded
        val lineEnding = if (text.contains("\r\n")) LineEndingStyle.CRLF else LineEndingStyle.LF
        val normalized = text.replace("\r\n", "\n")
        val hash = sha256Hex(rawBytes)
        val isPersistable = resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }

        authorizedFileDao.upsert(
            AuthorizedFileEntity(
                uriString = uri.toString(),
                displayName = displayName,
                mimeType = mimeType,
                sizeBytes = rawBytes.size.toLong(),
                lastKnownModified = lastMod,
                lastKnownHash = hash,
                isPersistableWrite = isPersistable,
                lastOpenedAt = System.currentTimeMillis()
            )
        )

        AppResult.Success(
            LoadedLocalFile(
                uri = uri,
                displayName = displayName,
                mimeType = mimeType,
                sizeBytes = rawBytes.size.toLong(),
                lastModified = lastMod,
                content = normalized,
                contentHash = hash,
                charsetName = charset.name(),
                lineEnding = lineEnding,
                isWritable = isWritable,
                isPersistable = isPersistable
            )
        )
    }

    suspend fun saveFileWithConflictCheck(
        loaded: LoadedLocalFile,
        newContentNormalized: String,
        forceOverwrite: Boolean = false,
    ): AppResult<LoadedLocalFile> = withContext(Dispatchers.IO) {
        if (!loaded.isWritable) {
            return@withContext AppResult.Failure(AppError.from(AppErrorCode.FILE_READ_ONLY))
        }

        // Check concurrent modification on disk before overwriting
        if (!forceOverwrite) {
            when (val currentDisk = readFile(loaded.uri)) {
                is AppResult.Success -> {
                    if (currentDisk.value.contentHash != loaded.contentHash) {
                        return@withContext AppResult.Failure(
                            AppError.from(
                                AppErrorCode.FILE_CONFLICT,
                                overrideMessage = "\"${loaded.displayName}\" changed outside Agenty since you opened it."
                            )
                        )
                    }
                }
                is AppResult.Failure -> return@withContext currentDisk
            }
        }

        val finalString = if (loaded.lineEnding == LineEndingStyle.CRLF) {
            newContentNormalized.replace("\n", "\r\n")
        } else {
            newContentNormalized
        }
        val charset = runCatching { Charset.forName(loaded.charsetName) }.getOrDefault(Charsets.UTF_8)
        val outBytes = finalString.toByteArray(charset)
        val expectedHash = sha256Hex(outBytes)

        val writeResult = runCatching {
            resolver.openOutputStream(loaded.uri, "wt")?.use { out ->
                out.write(outBytes)
                out.flush()
            } ?: return@withContext AppResult.Failure(AppError.from(AppErrorCode.FILE_SAVE_FAILED))
        }
        if (writeResult.isFailure) {
            val ex = writeResult.exceptionOrNull()
            val code = when (ex) {
                is SecurityException -> AppErrorCode.FILE_PERMISSION_EXPIRED
                is UnsupportedOperationException -> AppErrorCode.FILE_READ_ONLY
                else -> AppErrorCode.FILE_SAVE_FAILED
            }
            return@withContext AppResult.Failure(AppError.from(code, rawDetails = ex?.message))
        }

        // Verify storage actually persisted expected bytes
        return@withContext when (val verified = readFile(loaded.uri)) {
            is AppResult.Success -> {
                if (verified.value.contentHash == expectedHash) {
                    verified
                } else {
                    AppResult.Failure(
                        AppError.from(
                            AppErrorCode.FILE_SAVE_FAILED,
                            overrideMessage = "Storage provider did not confirm the saved file contents."
                        )
                    )
                }
            }
            is AppResult.Failure -> AppResult.Failure(
                AppError.from(AppErrorCode.FILE_SAVE_FAILED, rawDetails = verified.error.message)
            )
        }
    }

    suspend fun saveCopyToUri(
        targetUri: Uri,
        contentNormalized: String,
        lineEnding: LineEndingStyle,
        charsetName: String,
    ): AppResult<LoadedLocalFile> = withContext(Dispatchers.IO) {
        val finalString = if (lineEnding == LineEndingStyle.CRLF) {
            contentNormalized.replace("\n", "\r\n")
        } else {
            contentNormalized
        }
        val charset = runCatching { Charset.forName(charsetName) }.getOrDefault(Charsets.UTF_8)
        val bytes = finalString.toByteArray(charset)

        runCatching {
            resolver.openOutputStream(targetUri, "wt")?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: return@withContext AppResult.Failure(AppError.from(AppErrorCode.FILE_SAVE_FAILED))
        }.getOrElse { ex ->
            return@withContext AppResult.Failure(AppError.from(AppErrorCode.FILE_SAVE_FAILED, rawDetails = ex.message))
        }
        readFile(targetUri)
    }

    private data class FileMeta(
        val name: String,
        val mimeType: String,
        val sizeBytes: Long,
        val lastModified: Long,
        val isWritable: Boolean,
    )

    private fun queryMetadata(uri: Uri): FileMeta? {
        val mime = resolver.getType(uri) ?: "text/plain"
        return runCatching {
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val flagsIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_FLAGS)

                val name = if (nameIdx >= 0) cursor.getString(nameIdx) ?: "untitled.txt" else "untitled.txt"
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                val mod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                val flags = if (flagsIdx >= 0 && !cursor.isNull(flagsIdx)) cursor.getInt(flagsIdx) else 0
                val writable = if (flagsIdx >= 0) {
                    (flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE) != 0
                } else {
                    true
                }
                FileMeta(name, mime, size, mod, writable)
            }
        }.getOrNull()
    }

    private fun isSupportedTextOrMarkdown(name: String, mime: String): Boolean {
        val lowerName = name.lowercase()
        val lowerMime = mime.lowercase()
        val extOk = lowerName.endsWith(".txt") || lowerName.endsWith(".md") ||
            lowerName.endsWith(".markdown") || lowerName.endsWith(".csv") ||
            lowerName.endsWith(".json") || lowerName.endsWith(".log")
        val mimeOk = lowerMime.startsWith("text/") || lowerMime == "application/json" || lowerMime == "application/octet-stream"
        return extOk || (lowerMime.startsWith("text/") && mimeOk)
    }

    private fun decodeTextBytes(bytes: ByteArray): Pair<String, Charset>? {
        if (bytes.isEmpty()) return "" to Charsets.UTF_8
        // Reject obvious binary NUL bytes unless UTF-16 BOM
        val hasUtf16LeBom = bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()
        val hasUtf16BeBom = bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()
        if (hasUtf16LeBom) return String(bytes, Charsets.UTF_16LE) to Charsets.UTF_16LE
        if (hasUtf16BeBom) return String(bytes, Charsets.UTF_16BE) to Charsets.UTF_16BE
        if (bytes.any { it == 0.toByte() }) return null
        return String(bytes, Charsets.UTF_8) to Charsets.UTF_8
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MAX_FILE_BYTES = 1_024 * 1024 // 1 MB safety limit
    }
}
