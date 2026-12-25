package com.voxareader.app.parser

object TextChunker {

    const val DEFAULT_MAX_CHARS = 550

    private val SENTENCE_SPLIT_REGEX = Regex("(?<=[.!?…;])\\s+")

    fun splitForTts(text: String, maxChars: Int = DEFAULT_MAX_CHARS): List<String> {
        val cleaned = ArticleExtractor.normalizeWhitespace(text)
        if (cleaned.isEmpty()) return emptyList()
        if (cleaned.length <= maxChars) return listOf(cleaned)

        val chunks = mutableListOf<String>()
        val sentences = cleaned.split(SENTENCE_SPLIT_REGEX)
        val buffer = StringBuilder()

        for (sentence in sentences) {
            if (sentence.length > maxChars) {
                if (buffer.isNotEmpty()) {
                    chunks.add(buffer.toString().trim())
                    buffer.setLength(0)
                }
                chunks.addAll(splitLongSentence(sentence, maxChars))
                continue
            }
            if (buffer.isEmpty()) {
                buffer.append(sentence)
            } else if (buffer.length + 1 + sentence.length <= maxChars) {
                buffer.append(' ').append(sentence)
            } else {
                chunks.add(buffer.toString().trim())
                buffer.setLength(0)
                buffer.append(sentence)
            }
        }
        if (buffer.isNotEmpty()) {
            chunks.add(buffer.toString().trim())
        }
        return chunks.filter { it.isNotEmpty() }
    }

    private fun splitLongSentence(sentence: String, maxChars: Int): List<String> {
        val result = mutableListOf<String>()
        val words = sentence.split(Regex("\\s+"))
        val buffer = StringBuilder()
        for (word in words) {
            if (buffer.isEmpty()) {
                buffer.append(word)
            } else if (buffer.length + 1 + word.length <= maxChars) {
                buffer.append(' ').append(word)
            } else {
                result.add(buffer.toString())
                buffer.setLength(0)
                buffer.append(word)
            }
        }
        if (buffer.isNotEmpty()) {
            result.add(buffer.toString())
        }
        return result
    }
}
