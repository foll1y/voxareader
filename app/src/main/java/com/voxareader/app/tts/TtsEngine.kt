package com.voxareader.app.tts

import com.voxareader.app.data.prefs.TtsEngineChoice
import java.io.File

data class VoiceOption(
    val id: String,
    val label: String,
    val language: String,
    val engine: TtsEngineChoice,
)

data class SynthesisResult(
    val file: File,
    val engineUsed: TtsEngineChoice,
    val fromCache: Boolean,
    val badgeLabel: String,
    val voiceLabel: String = "",
    val isFallback: Boolean = false,
)

sealed class PlaybackEngineStatus {
    data object Idle : PlaybackEngineStatus()
    data class Active(val label: String, val isFallback: Boolean = false) : PlaybackEngineStatus()
    data class Error(val message: String) : PlaybackEngineStatus()
}

interface TtsEngine {
    val engineType: TtsEngineChoice
    val fileExtension: String
    suspend fun synthesizeToFile(
        text: String,
        language: String,
        voiceId: String,
        outputFile: File,
    ): Result<File>
}

interface PriorityAwareTtsEngine : TtsEngine {
    suspend fun synthesizeToFile(
        text: String,
        language: String,
        voiceId: String,
        outputFile: File,
        priorityToken: PriorityToken,
        onStateChanged: (SynthesisTaskState) -> Unit = {},
    ): Result<File>
}

object VoiceCatalog {
    val edgeVoices = listOf(
        VoiceOption("ru-RU-SvetlanaNeural", "Светлана (жен., RU)", "ru", TtsEngineChoice.EDGE),
        VoiceOption("en-US-BrianMultilingualNeural", "Brian (муж., мульти EN/RU)", "multi", TtsEngineChoice.EDGE),
        VoiceOption("en-US-AndrewMultilingualNeural", "Andrew (муж., мульти EN/RU)", "multi", TtsEngineChoice.EDGE),
        VoiceOption("en-US-AvaMultilingualNeural", "Ava (жен., мульти EN/RU)", "multi", TtsEngineChoice.EDGE),
        VoiceOption("en-US-EmmaMultilingualNeural", "Emma (жен., мульти EN/RU)", "multi", TtsEngineChoice.EDGE),
        VoiceOption("ru-RU-DmitryNeural", "Дмитрий (муж., RU — иногда сбоит у MS)", "ru", TtsEngineChoice.EDGE),
    )

    val googleVoices = listOf(
        VoiceOption("ru-RU-Chirp3-HD-Charon", "Chirp 3 HD — Charon (муж., RU)", "ru", TtsEngineChoice.GOOGLE_CLOUD),
        VoiceOption("ru-RU-Chirp3-HD-Aoede", "Chirp 3 HD — Aoede (жен., RU)", "ru", TtsEngineChoice.GOOGLE_CLOUD),
        VoiceOption("ru-RU-Chirp3-HD-Fenrir", "Chirp 3 HD — Fenrir (муж., RU)", "ru", TtsEngineChoice.GOOGLE_CLOUD),
        VoiceOption("ru-RU-Chirp3-HD-Kore", "Chirp 3 HD — Kore (жен., RU)", "ru", TtsEngineChoice.GOOGLE_CLOUD),
        VoiceOption("ru-RU-Chirp3-HD-Puck", "Chirp 3 HD — Puck (муж., RU)", "ru", TtsEngineChoice.GOOGLE_CLOUD),
        VoiceOption("ru-RU-Wavenet-B", "WaveNet B (муж., RU)", "ru", TtsEngineChoice.GOOGLE_CLOUD),
        VoiceOption("ru-RU-Wavenet-A", "WaveNet A (жен., RU)", "ru", TtsEngineChoice.GOOGLE_CLOUD),
        VoiceOption("ru-RU-Wavenet-D", "WaveNet D (муж., RU)", "ru", TtsEngineChoice.GOOGLE_CLOUD),
        VoiceOption("ru-RU-Wavenet-C", "WaveNet C (жен., RU)", "ru", TtsEngineChoice.GOOGLE_CLOUD),
        VoiceOption("ru-RU-Wavenet-E", "WaveNet E (жен., RU)", "ru", TtsEngineChoice.GOOGLE_CLOUD),
    )

    private val supertonicSpeakerNames = listOf(
        "1 · Анна (мягкий)",
        "2 · Максим (спокойный)",
        "3 · Елена (диктор)",
        "4 · Дмитрий (глубокий)",
        "5 · Ольга (тёплый)",
        "6 · Иван (нейтральный)",
        "7 · София (яркий)",
        "8 · Алексей (ровный)",
        "9 · Артём (низкий)",
        "10 · Дарья (живой)",
    )

    val supertonicSpeakers = supertonicSpeakerNames.mapIndexed { sid, label ->
        VoiceOption(sid.toString(), label, "multi", TtsEngineChoice.SUPERTONIC_OFFLINE)
    }

    fun shortVoiceLabel(engine: TtsEngineChoice, voiceId: String): String = when (engine) {
        TtsEngineChoice.SUPERTONIC_OFFLINE -> {
            val idx = (voiceId.toIntOrNull() ?: 0).coerceIn(0, supertonicSpeakers.lastIndex)
            supertonicSpeakers[idx].label.substringBefore(" (")
        }
        TtsEngineChoice.EDGE -> {
            edgeVoices.firstOrNull { it.id == voiceId }?.label?.substringBefore(" (")
                ?: voiceId.substringAfterLast('-').removeSuffix("Neural").removeSuffix("Multilingual")
        }
        TtsEngineChoice.GOOGLE_CLOUD -> {
            googleVoices.firstOrNull { it.id == voiceId }?.label?.substringBefore(" (")?.replace(" — ", " ")
                ?: voiceId.substringAfter("ru-RU-").substringAfter("en-US-")
        }
        TtsEngineChoice.SYSTEM_ANDROID -> "Системный голос"
    }

    fun resolveEdgeVoice(configuredVoiceId: String, language: String): String {
        return if (language == "en" && configuredVoiceId.startsWith("ru-RU-")) {
            "en-US-AndrewMultilingualNeural"
        } else {
            configuredVoiceId
        }
    }

    fun resolveGoogleVoice(configuredVoiceId: String, language: String): String {
        return if (language == "en" && configuredVoiceId.startsWith("ru-RU-")) {
            if (configuredVoiceId.contains("Chirp3-HD")) {
                "en-US-Chirp3-HD-Charon"
            } else {
                "en-US-Wavenet-D"
            }
        } else {
            configuredVoiceId
        }
    }
}
