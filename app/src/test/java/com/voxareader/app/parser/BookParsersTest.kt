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
}
