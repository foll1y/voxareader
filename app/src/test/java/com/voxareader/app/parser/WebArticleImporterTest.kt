package com.voxareader.app.parser

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WebArticleImporterTest {

    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun articleHtml(extra: String = ""): String = """
        <html>
          <head><title>Тест статьи</title></head>
          <body>
            <article>
              <h1>Заголовок статьи</h1>
              <p>Современные модели синтеза речи позволяют озвучивать длинные статьи и целые книги с естественными интонациями и правильными паузами. Это делает прослушивание в дороге почти таким же удобным, как подкаст.</p>
              <p>Локальное кэширование аудио особенно полезно в метро и самолёте, когда соединение с сервером нестабильно или полностью отсутствует. Каждый абзац сохраняется отдельно, поэтому легко переходить по тексту.</p>
              <p>$extra</p>
            </article>
          </body>
        </html>
    """.trimIndent()

    @Test
    fun acceptsChunkedResponseWithoutContentLengthWhenWithinLimit() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html; charset=utf-8")
                .setChunkedBody(articleHtml(), 64),
        )
        val importer = WebArticleImporter(httpClient = OkHttpClient(), maxHtmlBytes = 10_000L)
        val result = importer.importUrl(server.url("/ok").toString())
        assertTrue(result is WebImportResult.Success)
        assertEquals("Заголовок статьи", (result as WebImportResult.Success).document.title)
    }

    @Test
    fun rejectsChunkedResponseWithoutContentLengthWhenAboveLimit() = runTest {
        val hugeBody = "<html><body><p>${"a".repeat(2_000)}</p></body></html>"
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html; charset=utf-8")
                .setChunkedBody(hugeBody, 128),
        )
        val importer = WebArticleImporter(httpClient = OkHttpClient(), maxHtmlBytes = 500L)
        val result = importer.importUrl(server.url("/chunked-big").toString())
        assertTrue(result is WebImportResult.Failure)
        assertTrue((result as WebImportResult.Failure).message.contains("лимит"))
    }

    @Test
    fun rejectsDeclaredOversizedContentLengthAndInaccurateSmallContentLength() = runTest {
        // Case 1: Declared Content-Length > limit
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html; charset=utf-8")
                .setBody("a".repeat(1_000)),
        )
        val importer = WebArticleImporter(httpClient = OkHttpClient(), maxHtmlBytes = 400L)
        val declaredTooBig = importer.importUrl(server.url("/declared-big").toString())
        assertTrue(declaredTooBig is WebImportResult.Failure)

        // Case 2: Raw socket / lying Content-Length header smaller than actual body
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html; charset=utf-8")
                .setChunkedBody("b".repeat(1_200), 100)
                .setHeader("X-Note", "no-trusted-length"),
        )
        val exceededMidRead = importer.importUrl(server.url("/lying-length").toString())
        assertTrue(exceededMidRead is WebImportResult.Failure)
    }

    @Test
    fun returnsFailureOnReadIoError() = runTest {
        server.enqueue(
            MockResponse()
                .setSocketPolicy(SocketPolicy.DISCONNECT_AT_START),
        )
        val importer = WebArticleImporter(httpClient = OkHttpClient(), maxHtmlBytes = 10_000L)
        val result = importer.importUrl(server.url("/io-err").toString())
        assertTrue(result is WebImportResult.Failure)
    }
}
