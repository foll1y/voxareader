package com.voxareader.app.util

import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream

object InputSizeLimits {
    const val EPUB_MAX_ARCHIVE_BYTES: Long = 150L * 1024L * 1024L
    const val EPUB_MAX_ENTRY_BYTES: Long = 10L * 1024L * 1024L
    const val EPUB_MAX_TOTAL_TEXT_BYTES: Long = 50L * 1024L * 1024L
    const val FB2_MAX_INPUT_BYTES: Long = 80L * 1024L * 1024L
    const val FB2_MAX_UNCOMPRESSED_BYTES: Long = 60L * 1024L * 1024L
    const val TXT_MAX_BYTES: Long = 25L * 1024L * 1024L
    const val HTML_MAX_BYTES: Long = 10L * 1024L * 1024L
    const val BACKUP_JSON_MAX_BYTES: Long = 50L * 1024L * 1024L
    const val WEBVIEW_MAX_HTML_CHARS: Int = 5 * 1024 * 1024
    const val WEBVIEW_MAX_TEXT_CHARS: Int = 2 * 1024 * 1024
    const val TTS_HTTP_RESPONSE_MAX_BYTES: Long = 10L * 1024L * 1024L
}

class InputSizeLimitExceededException(
    val limitBytes: Long,
    message: String,
) : IllegalArgumentException(message)

/**
 * InputStream wrapper that aborts immediately with [InputSizeLimitExceededException]
 * as soon as more than [maxBytes] bytes are read from [delegate].
 */
class BoundedInputStream(
    delegate: InputStream,
    private val maxBytes: Long,
    private val label: String,
) : FilterInputStream(delegate) {
    init {
        require(maxBytes >= 0L) { "maxBytes must be >= 0" }
    }

    var bytesRead: Long = 0L
        private set

    override fun read(): Int {
        val value = super.read()
        if (value != -1) {
            bytesRead++
            if (bytesRead > maxBytes) {
                throw limitExceeded(label, maxBytes)
            }
        }
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len <= 0) return 0
        val remaining = maxBytes - bytesRead
        val toRead = if (remaining < 0L) {
            1
        } else {
            minOf(len.toLong(), remaining + 1L).toInt()
        }
        val read = super.read(b, off, toRead)
        if (read > 0) {
            bytesRead += read
            if (bytesRead > maxBytes) {
                throw limitExceeded(label, maxBytes)
            }
        }
        return read
    }
}

object BoundedInputReader {

    private const val BUFFER_SIZE = 16 * 1024

    fun readBytes(
        inputStream: InputStream,
        maxBytes: Long,
        label: String,
    ): ByteArray {
        require(maxBytes >= 0L) { "maxBytes must be >= 0" }
        val out = ByteArrayOutputStream()
        val buf = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            val remaining = maxBytes - total
            val toRead = minOf(buf.size.toLong(), (remaining + 1L).coerceAtLeast(1L)).toInt()
            val read = inputStream.read(buf, 0, toRead)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw limitExceeded(label, maxBytes)
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    fun readUtf8String(
        inputStream: InputStream,
        maxBytes: Long,
        label: String,
    ): String = readBytes(inputStream, maxBytes, label).toString(Charsets.UTF_8)

    fun copyToFile(
        inputStream: InputStream,
        targetFile: File,
        maxBytes: Long,
        label: String,
    ): Long {
        require(maxBytes >= 0L) { "maxBytes must be >= 0" }
        val buf = ByteArray(BUFFER_SIZE)
        var total = 0L
        FileOutputStream(targetFile).use { fos ->
            while (true) {
                val remaining = maxBytes - total
                val toRead = minOf(buf.size.toLong(), (remaining + 1L).coerceAtLeast(1L)).toInt()
                val read = inputStream.read(buf, 0, toRead)
                if (read == -1) break
                total += read
                if (total > maxBytes) {
                    throw limitExceeded(label, maxBytes)
                }
                fos.write(buf, 0, read)
            }
            fos.flush()
        }
        return total
    }

    /**
     * Reads an OkHttp response body with strict streaming byte limits.
     * Rejects declared Content-Length > [maxBytes] immediately, and still enforces [maxBytes]
     * during streaming when Content-Length is missing, negative, or inaccurate.
     */
    fun readResponseBodyText(
        response: Response,
        maxBytes: Long,
        label: String,
    ): String {
        val body = response.body ?: return ""
        val declaredLength = body.contentLength()
        if (declaredLength > maxBytes) {
            body.close()
            throw limitExceeded(label, maxBytes)
        }
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        val bytes = body.byteStream().use { input ->
            readBytes(input, maxBytes, label)
        }
        return String(bytes, charset)
    }
}

private fun limitExceeded(label: String, maxBytes: Long): InputSizeLimitExceededException {
    val limitDesc = if (maxBytes >= 1024L * 1024L) {
        "${maxBytes / (1024L * 1024L)} МБ"
    } else {
        "$maxBytes байт"
    }
    return InputSizeLimitExceededException(
        limitBytes = maxBytes,
        message = "$label слишком большой (превышен лимит $limitDesc)",
    )
}
