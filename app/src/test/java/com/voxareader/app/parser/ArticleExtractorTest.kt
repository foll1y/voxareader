package com.voxareader.app.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleExtractorTest {

    @Test
    fun extractsMainArticleAndStripsBoilerplate() {
        val html = """
            <html>
              <head><title>Тестовая статья</title><meta name="author" content="Иван Петров"></head>
              <body>
                <nav><a href="/">Главная</a><a href="/about">О сайте</a></nav>
                <article>
                  <h1>Как работает нейронный синтез речи</h1>
                  <p>Современные модели синтеза речи позволяют озвучивать длинные статьи и целые книги с естественными интонациями и правильными паузами. Это делает прослушивание в дороге почти таким же удобным, как подкаст.</p>
                  <p>Локальное кэширование аудио особенно полезно в метро и самолёте, когда соединение с сервером нестабильно или полностью отсутствует. Каждый абзац сохраняется отдельно, поэтому легко переходить по тексту.</p>
                  <p>Если же статья открылась впервые без интернета, всегда можно переключиться на локальную модель прямо на устройстве и продолжить слушать без пауз и ожидания загрузки.</p>
                </article>
                <div class="comments"><p>Этот комментарий не должен попасть в текст статьи.</p></div>
                <footer>© 2026 Пример</footer>
                <script>console.log('noise')</script>
              </body>
            </html>
        """.trimIndent()

        val result = ArticleExtractor.extractFromHtml(html, "https://example.com/post")
        assertFalse(result.needsWebView)
        val doc = result.document
        assertNotNull(doc)
        assertEquals("Как работает нейронный синтез речи", doc!!.title)
        assertEquals("Иван Петров", doc.author)
        assertEquals("ru", doc.language)
        assertTrue(doc.paragraphs.first().isHeading)
        assertTrue(doc.paragraphs.any { it.text.contains("Локальное кэширование") })
        assertFalse(doc.paragraphs.any { it.text.contains("комментарий") })
        assertFalse(doc.paragraphs.any { it.text.contains("console.log") })
    }

    @Test
    fun detectsCloudflareChallengeAndFlagsWebView() {
        val html = """
            <html>
              <head><title>Just a moment...</title></head>
              <body>
                <div>Checking your browser before accessing example.com. Enable JavaScript and cookies to continue.</div>
              </body>
            </html>
        """.trimIndent()

        val result = ArticleExtractor.extractFromHtml(html, "https://example.com/protected")
        assertTrue(result.needsWebView)
    }
}
