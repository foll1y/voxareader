package com.voxareader.app.tts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeTtsEngineTest {

    private val engine = EdgeTtsEngine()

    @Test
    fun convertsShortVoiceNameToFullMicrosoftVoiceName() {
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (ru-RU, SvetlanaNeural)",
            EdgeTtsEngine.toFullVoiceName("ru-RU-SvetlanaNeural"),
        )
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (ru-RU, DmitryNeural)",
            EdgeTtsEngine.toFullVoiceName("ru-RU-DmitryNeural"),
        )
        assertEquals(
            "Microsoft Server Speech Text to Speech Voice (en-US, AndrewMultilingualNeural)",
            EdgeTtsEngine.toFullVoiceName("en-US-AndrewMultilingualNeural"),
        )
        val alreadyFull = "Microsoft Server Speech Text to Speech Voice (ru-RU, SvetlanaNeural)"
        assertEquals(alreadyFull, EdgeTtsEngine.toFullVoiceName(alreadyFull))
    }

    @Test
    fun buildSsmlUsesFullVoiceNameAndEscapesXml() {
        val ssml = engine.buildSsml("ru-RU-SvetlanaNeural", "Тест <tag> & \"quote\" 'apos'")
        assertTrue(ssml.contains("name='Microsoft Server Speech Text to Speech Voice (ru-RU, SvetlanaNeural)'"))
        assertTrue(ssml.contains("Тест &lt;tag&gt; &amp; &quot;quote&quot; &apos;apos&apos;"))
    }
}
