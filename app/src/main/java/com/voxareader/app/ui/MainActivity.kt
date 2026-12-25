package com.voxareader.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.prefs.AppSettings
import com.voxareader.app.parser.WebArticleImporter
import com.voxareader.app.ui.library.LibraryScreen
import com.voxareader.app.ui.reader.ReaderScreen
import com.voxareader.app.ui.settings.SettingsScreen
import com.voxareader.app.ui.theme.VoxaReaderTheme
import com.voxareader.app.ui.webview.WebViewExtractorScreen
import java.net.URLDecoder
import java.net.URLEncoder

class MainActivity : ComponentActivity() {

    private var pendingShareUrl by mutableStateOf<String?>(null)
    private var pendingShareText by mutableStateOf<String?>(null)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* playback still works even if notification is denied */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        val app = application as VoxaReaderApp
        setContent {
            val settings by app.settingsRepository.settingsFlow
                .collectAsStateWithLifecycle(initialValue = AppSettings())
            VoxaReaderTheme(themeMode = settings.themeMode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    VoxaNavGraph(
                        app = app,
                        pendingShareUrl = pendingShareUrl,
                        pendingShareText = pendingShareText,
                        onClearPendingShare = {
                            pendingShareUrl = null
                            pendingShareText = null
                        },
                        onRequestNotificationPermission = ::requestNotificationsIfNeeded,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val shared = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                if (shared.isNotEmpty()) {
                    val url = WebArticleImporter.extractFirstUrl(shared)
                    if (url != null) {
                        pendingShareUrl = url
                    } else {
                        pendingShareText = shared
                    }
                }
            }
            Intent.ACTION_PROCESS_TEXT -> {
                val selected = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
                if (selected.isNotEmpty()) {
                    pendingShareText = selected
                }
            }
        }
    }

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@Composable
private fun VoxaNavGraph(
    app: VoxaReaderApp,
    pendingShareUrl: String?,
    pendingShareText: String?,
    onClearPendingShare: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
) {
    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = "library") {
        composable("library") {
            LibraryScreen(
                app = app,
                pendingShareUrl = pendingShareUrl,
                pendingShareText = pendingShareText,
                onClearPendingShare = onClearPendingShare,
                onOpenDocument = { docId -> navController.navigate("reader/$docId") },
                onOpenWebView = { url ->
                    val encoded = URLEncoder.encode(url, "UTF-8")
                    navController.navigate("webview?url=$encoded")
                },
                onOpenSettings = { navController.navigate("settings") },
                onRequestNotificationPermission = onRequestNotificationPermission,
            )
        }
        composable(
            route = "reader/{docId}",
            arguments = listOf(navArgument("docId") { type = NavType.LongType }),
        ) { entry ->
            val docId = entry.arguments?.getLong("docId") ?: return@composable
            ReaderScreen(
                app = app,
                documentId = docId,
                onBack = { navController.popBackStack() },
                onOpenSettings = { navController.navigate("settings") },
                onRequestNotificationPermission = onRequestNotificationPermission,
            )
        }
        composable(
            route = "webview?url={url}",
            arguments = listOf(
                navArgument("url") {
                    type = NavType.StringType
                    defaultValue = URLEncoder.encode("https://habr.com/ru/articles/", "UTF-8")
                },
            ),
        ) { entry ->
            val raw = entry.arguments?.getString("url").orEmpty()
            val url = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault("https://habr.com/ru/articles/")
            WebViewExtractorScreen(
                app = app,
                initialUrl = url,
                onBack = { navController.popBackStack() },
                onDocumentSaved = { docId ->
                    navController.navigate("reader/$docId") {
                        popUpTo("library")
                    }
                },
            )
        }
        composable("settings") {
            SettingsScreen(
                app = app,
                onBack = { navController.popBackStack() },
                onOpenPronunciation = { navController.navigate("pronunciation") },
            )
        }
        composable("pronunciation") {
            com.voxareader.app.ui.pronunciation.PronunciationScreen(
                app = app,
                onBack = { navController.popBackStack() },
            )
        }
    }
}
