package com.voxareader.app.parser

import com.voxareader.app.data.db.SourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BookParsersTest {

    @Test
    fun parsesFb2Utf8AndWindows1251AndZip() {
        val fb2Xml = """
            <?xml version="1.0" encoding="windows-1251"?>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
              <description>
                <title-info>
                  <author><first-name>Лев</first-name><last-name>Толстой</last-name></author>
                  <book-title>Рассказ</book-title>
                </title-info>
              </description>
              <body>
                <section>
                  <title><p>Глава первая</p></title>
                  <p>В начале книги был тихий зимний вечер.</p>
                  <p>Снег медленно падал за окном.</p>
                </section>
                <section>
                  <title><p>Глава вторая</p></title>
                  <p>На утро дорога стала светлой и чистой.</p>
                </section>
              </body>
              <binary id="cover.jpg" content-type="image/jpeg">QUJDREVGRw==</binary>
            </FictionBook>
        """.trimIndent()

        val cp1251Bytes = fb2Xml.toByteArray(Charset.forName("windows-1251"))
        val doc1251 = Fb2Parser.parse(ByteArrayInputStream(cp1251Bytes))
        assertEquals(SourceType.BOOK_FB2, doc1251.sourceType)
        assertEquals("Рассказ", doc1251.title)
        assertEquals("Лев Толстой", doc1251.author)
        assertEquals(2, doc1251.chapters.size)
        assertTrue(doc1251.paragraphs.any { it.text.contains("зимний вечер") })

        // Wrap in .fb2.zip
        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut).use { zos ->
            zos.putNextEntry(ZipEntry("story.fb2"))
            zos.write(cp1251Bytes)
            zos.closeEntry()
        }
        val docZip = Fb2Parser.parse(ByteArrayInputStream(zipOut.toByteArray()))
        assertEquals("Рассказ", docZip.title)
        assertEquals(2, docZip.chapters.size)
    }

    @Test
    fun parsesMinimalEpub() {
        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut).use { zos ->
            fun add(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            add("mimetype", "application/epub+zip")
            add(
                "META-INF/container.xml",
                """
                <?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>
                """.trimIndent(),
            )
            add(
                "OEBPS/content.opf",
                """
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Мини-книга</dc:title>
                    <dc:creator>Анна Смирнова</dc:creator>
                  </metadata>
                  <manifest>
                    <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="ch2" href="ch2.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="ch1"/>
                    <itemref idref="ch2"/>
                  </spine>
                </package>
                """.trimIndent(),
            )
            add("OEBPS/ch1.xhtml", "<html><body><h1>Старт</h1><p>Первый абзац первой главы.</p></body></html>")
            add("OEBPS/ch2.xhtml", "<html><body><h1>Финал</h1><p>Первый абзац второй главы.</p></body></html>")
        }

        val doc = EpubParser.parse(ByteArrayInputStream(zipOut.toByteArray()))
        assertEquals(SourceType.BOOK_EPUB, doc.sourceType)
        assertEquals("Мини-книга", doc.title)
        assertEquals("Анна Смирнова", doc.author)
        assertEquals(2, doc.chapters.size)
        assertEquals("Старт", doc.chapters[0].title)
        assertEquals("Финал", doc.chapters[1].title)
    }

    @Test
    fun parsesTxtCp1251AndSplitsLongParagraphs() {
        val txt = "Глава 1. Начало\n\nПривет, мир! Это текст в кодировке CP1251.\n\nГлава 2. Конец\n\nФинальный абзац."
        val bytes = txt.toByteArray(Charset.forName("windows-1251"))
        val doc = TxtParser.parse(ByteArrayInputStream(bytes), "Тест")
        assertEquals(2, doc.chapters.size)
        assertTrue(doc.paragraphs.any { it.text.contains("CP1251") })

        val longParagraph = (1..20).joinToString(" ") {
            "Предложение номер $it содержит достаточно слов для проверки разбиения на фрагменты."
        }
        val chunks = TextChunker.splitForTts(longParagraph, maxChars = 250)
        assertTrue(chunks.size >= 4)
        assertTrue(chunks.all { it.length <= 250 })
    }

    @Test
    fun epubSkipsBinaryAssetsAndParsesChapters() {
        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut).use { zos ->
            fun add(name: String, content: ByteArray) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content)
                zos.closeEntry()
            }
            add("mimetype", "application/epub+zip".toByteArray(Charsets.UTF_8))
            add(
                "META-INF/container.xml",
                """
                <?xml version="1.0"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
                </container>
                """.trimIndent().toByteArray(Charsets.UTF_8),
            )
            add(
                "OEBPS/content.opf",
                """
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>Книга с картинками</dc:title>
                  </metadata>
                  <manifest>
                    <item id="cover" href="images/cover.jpg" media-type="image/jpeg"/>
                    <item id="ch1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine><itemref idref="ch1"/></spine>
                </package>
                """.trimIndent().toByteArray(Charsets.UTF_8),
            )
            add("OEBPS/images/cover.jpg", ByteArray(200_000) { 0x55 })
            add("OEBPS/ch1.xhtml", "<html><body><h1>Глава</h1><p>Текст главы без бинарных данных.</p></body></html>".toByteArray(Charsets.UTF_8))
        }

        val doc = EpubParser.parse(ByteArrayInputStream(zipOut.toByteArray()))
        assertEquals("Книга с картинками", doc.title)
        assertEquals(1, doc.chapters.size)
        assertTrue(doc.paragraphs.any { it.text.contains("Текст главы") })
    }

    @Test
    fun fb2SafelyHandlesDoctypeAndDoesNotExpandBillionLaughs() {
        val fb2WithEntities = """
            <?xml version="1.0" encoding="utf-8"?>
            <!DOCTYPE FictionBook [
              <!ENTITY lol "lol">
              <!ENTITY lol2 "&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;&lol;">
              <!ENTITY lol3 "&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;&lol2;">
              <!ENTITY lol4 "&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;&lol3;">
            ]>
            <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">
              <description>
                <title-info>
                  <book-title>Безопасная книга</book-title>
                </title-info>
              </description>
              <body>
                <section>
                  <title><p>Вступление</p></title>
                  <p>Нормальный абзац и проверка &lol4;.</p>
                </section>
              </body>
            </FictionBook>
        """.trimIndent()

        val doc = Fb2Parser.parse(ByteArrayInputStream(fb2WithEntities.toByteArray(Charsets.UTF_8)))
        assertEquals("Безопасная книга", doc.title)
        val joined = doc.paragraphs.joinToString(" ") { it.text }
        assertTrue(joined.contains("Нормальный абзац"))
        assertTrue(joined.length < 500)
    }

    @Test(expected = IllegalArgumentException::class)
    fun fb2ZipRejectsOversizedUncompressedPayload() {
        val bigPayload = "<FictionBook><body><section><p>${"a".repeat(20_000)}</p></section></body></FictionBook>"
            .toByteArray(Charsets.UTF_8)
        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut).use { zos ->
            zos.putNextEntry(ZipEntry("bomb.fb2"))
            zos.write(bigPayload)
            zos.closeEntry()
        }
        Fb2Parser.parse(
            inputStream = ByteArrayInputStream(zipOut.toByteArray()),
            fallbackTitle = "Bomb",
            maxInputBytes = 100_000L,
            maxUncompressedBytes = 1_024L,
        )
    }

    @Test
    fun txtParsesEmptyAndExactBoundaryInput() {
        val emptyDoc = TxtParser.parse(ByteArrayInputStream(ByteArray(0)), "Empty", maxBytes = 64L)
        assertEquals("Empty", emptyDoc.title)
        assertEquals(1, emptyDoc.paragraphs.size)

        val exactBytes = "a".repeat(64).toByteArray(Charsets.UTF_8)
        val exactDoc = TxtParser.parse(ByteArrayInputStream(exactBytes), "Exact", maxBytes = 64L)
        assertEquals(64, exactDoc.paragraphs.first().text.length)
    }

    @Test(expected = com.voxareader.app.util.InputSizeLimitExceededException::class)
    fun txtRejectsInputAboveLimit() {
        val oversized = "a".repeat(65).toByteArray(Charsets.UTF_8)
        TxtParser.parse(ByteArrayInputStream(oversized), "Oversized", maxBytes = 64L)
    }
}
