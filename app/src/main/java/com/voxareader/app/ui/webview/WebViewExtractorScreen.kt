package com.voxareader.app.ui.webview

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.TextSnippet
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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

private const val DEFAULT_SAFE_URL = "https://habr.com/ru/articles/"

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
    val safeInitialUrl = remember(initialUrl) {
        if (WebViewSecurityPolicy.isAllowedNavigationUrl(initialUrl)) initialUrl else DEFAULT_SAFE_URL
    }

    var urlBarText by remember { mutableStateOf(WebViewSecurityPolicy.sanitizeUrlForDisplay(safeInitialUrl)) }
    var currentUrl by remember { mutableStateOf(safeInitialUrl) }
    var currentTitle by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var thirdPartyCookiesEnabled by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var isExtracting by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }

    BackHandler(enabled = canGoBack) {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
            canGoBack = wv.canGoBack()
        } else {
            canGoBack = false
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                loadUrl("about:blank")
                clearHistory()
                webChromeClient = null
                webViewClient = WebViewClient()
                removeAllViews()
                destroy()
            }
            webViewRef = null
        }
    }

    fun navigateTo(raw: String) {
        val normalized = WebArticleImporter.normalizeUrl(raw)
        if (normalized == null || !WebViewSecurityPolicy.isAllowedNavigationUrl(normalized)) {
            scope.launch {
                snackbarHostState.showSnackbar("Разрешены только http:// и https:// ссылки")
            }
            return
        }
        currentUrl = normalized
        urlBarText = WebViewSecurityPolicy.sanitizeUrlForDisplay(normalized)
        webViewRef?.loadUrl(normalized)
    }

    fun clearBrowsingData() {
        val cm = CookieManager.getInstance()
        cm.removeAllCookies(null)
        cm.flush()
        WebStorage.getInstance().deleteAllData()
        webViewRef?.apply {
            clearCache(true)
            clearFormData()
            clearHistory()
        }
        canGoBack = false
        scope.launch {
            snackbarHostState.showSnackbar("Cookies и данные браузера очищены")
        }
    }

    fun setThirdPartyCookies(enabled: Boolean) {
        thirdPartyCookiesEnabled = enabled
        webViewRef?.let { wv ->
            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, enabled)
        }
    }

    fun extractFullArticle() {
        val wv = webViewRef ?: return
        if (isExtracting) return
        isExtracting = true
        wv.evaluateJavascript(WebViewPageExtractor.EXTRACT_PAGE_JS) { jsResult ->
            val payload = WebViewPageExtractor.decodePayload(jsResult)
            if (payload.html.isBlank() && payload.text.isBlank()) {
                isExtracting = false
                scope.launch { snackbarHostState.showSnackbar("Страница ещё не загрузилась") }
                return@evaluateJavascript
            }
            scope.launch {
                try {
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
                } finally {
                    isExtracting = false
                }
            }
        }
    }

    fun extractSelection() {
        val wv = webViewRef ?: return
        if (isExtracting) return
        isExtracting = true
        wv.evaluateJavascript(WebViewPageExtractor.EXTRACT_SELECTION_JS) { jsSel ->
            val selection = WebViewPageExtractor.decodeSelection(jsSel).trim()
            if (selection.isBlank()) {
                isExtracting = false
                scope.launch {
                    snackbarHostState.showSnackbar("Сначала выделите нужный фрагмент текста на странице")
                }
                return@evaluateJavascript
            }
            scope.launch {
                try {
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
                } finally {
                    isExtracting = false
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = {
                            val wv = webViewRef
                            if (wv != null && wv.canGoBack()) {
                                wv.goBack()
                                canGoBack = wv.canGoBack()
                            } else {
                                canGoBack = false
                                onBack()
                            }
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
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
                    IconButton(
                        onClick = { webViewRef?.reload() },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Обновить")
                    }
                    Box {
                        IconButton(
                            onClick = { showMenu = true },
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "Меню")
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Сторонние cookies") },
                                trailingIcon = {
                                    Checkbox(
                                        checked = thirdPartyCookiesEnabled,
                                        onCheckedChange = null,
                                    )
                                },
                                onClick = {
                                    setThirdPartyCookies(!thirdPartyCookiesEnabled)
                                    showMenu = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Очистить cookies и данные сайта") },
                                onClick = {
                                    showMenu = false
                                    clearBrowsingData()
                                },
                            )
                        }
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
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = ::extractFullArticle,
                        enabled = !isExtracting,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (isExtracting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Извлечение…", maxLines = 1)
                        } else {
                            Icon(Icons.AutoMirrored.Rounded.Article, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Извлечь статью", maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = ::extractSelection,
                        enabled = !isExtracting,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.TextSnippet, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Выделенное", maxLines = 1)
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
                        applyHardenedWebViewSettings(this, allowThirdPartyCookies = false)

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
                            ): Boolean {
                                val target = request?.url?.toString()
                                if (WebViewSecurityPolicy.isAllowedNavigationUrl(target)) {
                                    return false
                                }
                                scope.launch {
                                    snackbarHostState.showSnackbar("Переход по небезопасной или внешней ссылке заблокирован")
                                }
                                return true
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    urlBarText = WebViewSecurityPolicy.sanitizeUrlForDisplay(url)
                                }
                                canGoBack = view?.canGoBack() == true
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    urlBarText = WebViewSecurityPolicy.sanitizeUrlForDisplay(url)
                                }
                                view?.title?.let { if (it.isNotBlank()) currentTitle = it }
                                canGoBack = view?.canGoBack() == true
                                CookieManager.getInstance().flush()
                            }

                            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                super.doUpdateVisitedHistory(view, url, isReload)
                                canGoBack = view?.canGoBack() == true
                            }
                        }
                        loadUrl(safeInitialUrl)
                        webViewRef = this
                    }
                },
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
internal fun applyHardenedWebViewSettings(
    webView: WebView,
    allowThirdPartyCookies: Boolean = false,
) {
    val cm = CookieManager.getInstance()
    cm.setAcceptCookie(true)
    cm.setAcceptThirdPartyCookies(webView, allowThirdPartyCookies)

    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        safeBrowsingEnabled = true
        setGeolocationEnabled(false)
        loadsImagesAutomatically = true
        useWideViewPort = true
        loadWithOverviewMode = true
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
    }
}
