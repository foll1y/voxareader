package com.voxareader.app.ui.webview

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.TextSnippet
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.voxareader.app.VoxaReaderApp
import com.voxareader.app.data.db.SourceType
import com.voxareader.app.parser.ArticleExtractor
import com.voxareader.app.parser.WebArticleImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebViewExtractorScreen(
    app: VoxaReaderApp,
    initialUrl: String,
    onBack: () -> Unit,
    onDocumentSaved: (Long) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var urlBarText by remember { mutableStateOf(initialUrl) }
    var currentUrl by remember { mutableStateOf(initialUrl) }
    var currentTitle by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                destroy()
            }
            webViewRef = null
        }
    }

    fun navigateTo(raw: String) {
        val normalized = WebArticleImporter.normalizeUrl(raw) ?: return
        currentUrl = normalized
        urlBarText = normalized
        webViewRef?.loadUrl(normalized)
    }

    fun decodeJsString(rawJsResult: String?): String {
        if (rawJsResult.isNullOrBlank() || rawJsResult == "null") return ""
        return runCatching { Json.decodeFromString<String>(rawJsResult) }
            .getOrDefault(rawJsResult.trim('"'))
    }

    fun extractFullArticle() {
        val wv = webViewRef ?: return
        wv.evaluateJavascript(WebViewPageExtractor.EXTRACT_PAGE_JS) { jsResult ->
            val payload = WebViewPageExtractor.decodePayload(jsResult)
            if (payload.html.isBlank() && payload.text.isBlank()) {
                scope.launch { snackbarHostState.showSnackbar("Страница ещё не загрузилась") }
                return@evaluateJavascript
            }
            scope.launch {
                val parsed = withContext(Dispatchers.Default) {
                    WebViewPageExtractor.extractDocument(
                        html = payload.html,
                        innerText = payload.text,
                        url = currentUrl,
                        fallbackTitle = currentTitle.takeIf { it.isNotBlank() },
                    )
                }
                if (parsed == null) {
                    snackbarHostState.showSnackbar(
                        "Не удалось извлечь текст статьи. Подождите загрузки или выделите текст вручную и нажмите «Выделенное»",
                    )
                    return@launch
                }
                val id = withContext(Dispatchers.IO) { app.saveParsedDocument(parsed) }
                onDocumentSaved(id)
            }
        }
    }

    fun extractSelection() {
        val wv = webViewRef ?: return
        wv.evaluateJavascript("(function(){return window.getSelection ? window.getSelection().toString() : '';})()") { jsSel ->
            val selection = decodeJsString(jsSel).trim()
            if (selection.isBlank()) {
                scope.launch {
                    snackbarHostState.showSnackbar("Сначала выделите нужный фрагмент текста на странице")
                }
                return@evaluateJavascript
            }
            scope.launch {
                val parsed = withContext(Dispatchers.Default) {
                    ArticleExtractor.extractFromPlainText(
                        rawText = selection,
                        title = currentTitle.takeIf { it.isNotBlank() },
                        sourceUrl = currentUrl,
                        sourceType = SourceType.ARTICLE,
                    )
                }
                val id = withContext(Dispatchers.IO) { app.saveParsedDocument(parsed) }
                onDocumentSaved(id)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад")
                    }
                },
                title = {
                    OutlinedTextField(
                        value = urlBarText,
                        onValueChange = { urlBarText = it },
                        singleLine = true,
                        placeholder = { Text("https://...") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { navigateTo(urlBarText) }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                actions = {
                    IconButton(onClick = { webViewRef?.reload() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Обновить")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Surface(tonalElevation = 4.dp, shadowElevation = 6.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = ::extractFullArticle,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Article, contentDescription = null)
                        Text("  Извлечь статью", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = ::extractSelection,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.TextSnippet, contentDescription = null)
                        Text("  Выделенное", maxLines = 1)
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)

                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.loadsImagesAutomatically = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                if (!title.isNullOrBlank()) currentTitle = title
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean = false

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    urlBarText = url
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    urlBarText = url
                                }
                                view?.title?.let { if (it.isNotBlank()) currentTitle = it }
                                CookieManager.getInstance().flush()
                            }
                        }
                        loadUrl(initialUrl)
                        webViewRef = this
                    }
                },
            )
        }
    }
}
