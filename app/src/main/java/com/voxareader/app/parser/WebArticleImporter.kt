package com.voxareader.app.parser

import com.voxareader.app.util.BoundedInputReader
import com.voxareader.app.util.InputSizeLimitExceededException
import com.voxareader.app.util.InputSizeLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class WebImportResult {
    data class Success(val document: ParsedDocument) : WebImportResult()
    data class NeedsWebView(val url: String, val reason: String) : WebImportResult()
    data class Failure(val message: String) : WebImportResult()
}

class WebArticleImporter(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
    private val maxHtmlBytes: Long = InputSizeLimits.HTML_MAX_BYTES,
) {

    suspend fun importUrl(rawUrl: String): WebImportResult = withContext(Dispatchers.IO) {
        val url = normalizeUrl(rawUrl)
            ?: return@withContext WebImportResult.Failure("Некорректная ссылка: $rawUrl")

        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            )
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7")
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val finalUrl = response.request.url.toString()
                if (response.code in listOf(401, 403, 429, 503)) {
                    return@withContext WebImportResult.NeedsWebView(
                        url = finalUrl,
                        reason = "Сайт вернул HTTP ${response.code} — откройте во встроенном WebView",
                    )
                }
                if (!response.isSuccessful) {
                    return@withContext WebImportResult.Failure("Ошибка загрузки: HTTP ${response.code}")
                }
                val body = BoundedInputReader.readResponseBodyText(response, maxHtmlBytes, "HTML-страница")
                if (body.isBlank()) {
                    return@withContext WebImportResult.NeedsWebView(
                        url = finalUrl,
                        reason = "Пустой ответ сервера",
                    )
                }
                val extracted = ArticleExtractor.extractFromHtml(body, finalUrl)
                if (!extracted.needsWebView && extracted.document != null) {
                    WebImportResult.Success(extracted.document)
                } else {
                    WebImportResult.NeedsWebView(
                        url = finalUrl,
                        reason = extracted.reason ?: "Откройте страницу во встроенном WebView",
                    )
                }
            }
        } catch (e: InputSizeLimitExceededException) {
            WebImportResult.Failure(e.message ?: "Страница слишком большая для загрузки")
        } catch (e: IOException) {
            WebImportResult.Failure("Сетевая ошибка: ${e.message ?: "не удалось открыть ссылку"}")
        }
    }

    companion object {
        fun normalizeUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val candidate = if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "https://$trimmed"
            }
            val urlRegex = Regex("^https?://[^\\s/$.?#].[^\\s]*$", RegexOption.IGNORE_CASE)
            return candidate.takeIf { urlRegex.matches(it) }
        }

        fun extractFirstUrl(text: String): String? {
            val matcher = Regex("https?://[^\\s\"'<>]+", RegexOption.IGNORE_CASE).find(text)
            return matcher?.value?.trimEnd('.', ',', ';', ')', ']')
        }
    }
}
