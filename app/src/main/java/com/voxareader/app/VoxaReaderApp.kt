package com.voxareader.app

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.voxareader.app.data.db.ChapterEntity
import com.voxareader.app.data.db.DocumentEntity
import com.voxareader.app.data.db.ParagraphEntity
import com.voxareader.app.data.db.VoxaDatabase
import com.voxareader.app.data.prefs.SettingsRepository
import com.voxareader.app.parser.ParsedDocument
import com.voxareader.app.parser.WebArticleImporter
import com.voxareader.app.playback.AudioDownloadManager
import com.voxareader.app.playback.PlaybackController
import com.voxareader.app.tts.AndroidSystemTtsEngine
import com.voxareader.app.tts.AudioCacheManager
import com.voxareader.app.tts.EdgeTtsEngine
import com.voxareader.app.tts.GoogleCloudTtsEngine
import com.voxareader.app.tts.SupertonicModelManager
import com.voxareader.app.tts.SupertonicOfflineTtsEngine
import com.voxareader.app.tts.TtsOrchestrator
import com.voxareader.app.util.CrashLogManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class VoxaReaderApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: VoxaDatabase
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var audioCacheManager: AudioCacheManager
        private set
    lateinit var webArticleImporter: WebArticleImporter
        private set
    lateinit var edgeTtsEngine: EdgeTtsEngine
        private set
    lateinit var googleCloudTtsEngine: GoogleCloudTtsEngine
        private set
    lateinit var systemTtsEngine: AndroidSystemTtsEngine
        private set
    lateinit var supertonicModelManager: SupertonicModelManager
        private set
    lateinit var supertonicOfflineTtsEngine: SupertonicOfflineTtsEngine
        private set
    lateinit var ttsOrchestrator: TtsOrchestrator
        private set
    lateinit var playbackController: PlaybackController
        private set
    lateinit var audioDownloadManager: AudioDownloadManager
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLogManager.install(this)
        database = VoxaDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        audioCacheManager = AudioCacheManager(File(filesDir, "audio_cache"))
        webArticleImporter = WebArticleImporter()

        edgeTtsEngine = EdgeTtsEngine()
        googleCloudTtsEngine = GoogleCloudTtsEngine(
            apiKeyProvider = { settingsRepository.getGoogleApiKey() },
        )
        systemTtsEngine = AndroidSystemTtsEngine(this)
        supertonicModelManager = SupertonicModelManager(File(filesDir, "models/supertonic-3"))
        supertonicOfflineTtsEngine = SupertonicOfflineTtsEngine(
            modelManager = supertonicModelManager,
            numStepsProvider = { settingsRepository.currentSettings().supertonicSteps },
        )

        ttsOrchestrator = TtsOrchestrator(
            cacheManager = audioCacheManager,
            edgeEngine = edgeTtsEngine,
            googleEngine = googleCloudTtsEngine,
            systemEngine = systemTtsEngine,
            supertonicEngine = supertonicOfflineTtsEngine,
            isNetworkAvailable = ::isNetworkConnected,
            isSupertonicReady = { supertonicModelManager.isModelReady() },
            settingsProvider = { settingsRepository.currentSettings() },
            rulesProvider = { database.pronunciationRuleDao().getEnabledRules() },
            onCacheEvicted = { evictedDocIds ->
                val dao = database.documentDao()
                for (evictedId in evictedDocIds) {
                    dao.updateAudioCachedCount(evictedId, audioCacheManager.countCachedParagraphs(evictedId))
                }
            },
        )

        playbackController = PlaybackController(this)
        audioDownloadManager = AudioDownloadManager(
            documentDao = database.documentDao(),
            cacheManager = audioCacheManager,
            ttsOrchestrator = ttsOrchestrator,
        )

        appScope.launch {
            val evicted = audioCacheManager.evictIfNeeded()
            val dao = database.documentDao()
            for (evictedId in evicted) {
                dao.updateAudioCachedCount(evictedId, audioCacheManager.countCachedParagraphs(evictedId))
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!::supertonicOfflineTtsEngine.isInitialized) return
        val shouldUnload = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && !playbackController.state.value.isPlaying)
        if (shouldUnload) {
            appScope.launch {
                supertonicOfflineTtsEngine.releaseIfLowPriority()
            }
        }
    }

    suspend fun saveParsedDocument(parsed: ParsedDocument): Long {
        val doc = DocumentEntity(
            title = parsed.title,
            author = parsed.author,
            sourceType = parsed.sourceType,
            sourceUrl = parsed.sourceUrl,
            language = parsed.language,
            totalParagraphs = parsed.paragraphs.size,
            contentFingerprint = com.voxareader.app.data.backup.DocumentFingerprint.computeFromParsed(
                sourceType = parsed.sourceType,
                paragraphs = parsed.paragraphs,
            ),
        )
        val chapters = parsed.chapters.map {
            ChapterEntity(
                documentId = 0L,
                chapterIndex = it.chapterIndex,
                title = it.title,
                startParagraphIndex = it.startParagraphIndex,
                endParagraphIndex = it.endParagraphIndex,
            )
        }
        val paragraphs = parsed.paragraphs.map {
            ParagraphEntity(
                documentId = 0L,
                paragraphIndex = it.paragraphIndex,
                chapterIndex = it.chapterIndex,
                text = it.text,
                isHeading = it.isHeading,
            )
        }
        return database.documentDao().insertFullDocument(doc, chapters, paragraphs)
    }

    fun isNetworkConnected(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
