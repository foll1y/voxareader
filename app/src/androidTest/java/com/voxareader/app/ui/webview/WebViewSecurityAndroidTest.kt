package com.voxareader.app.ui.webview

import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WebViewSecurityAndroidTest {

    @Test
    fun applyHardenedWebViewSettings_enforcesSecureDefaultsAndAllowsExplicitCookieToggle() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext

        instrumentation.runOnMainSync {
            val webView = WebView(context)
            try {
                applyHardenedWebViewSettings(webView, allowThirdPartyCookies = false)

                val settings = webView.settings
                assertTrue(settings.javaScriptEnabled)
                assertFalse(settings.allowFileAccess)
                assertFalse(settings.allowContentAccess)
                assertFalse(settings.javaScriptCanOpenWindowsAutomatically)
                assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, settings.mixedContentMode)
                assertTrue(settings.safeBrowsingEnabled)
                assertFalse(CookieManager.getInstance().acceptThirdPartyCookies(webView))

                applyHardenedWebViewSettings(webView, allowThirdPartyCookies = true)
                assertTrue(CookieManager.getInstance().acceptThirdPartyCookies(webView))
            } finally {
                webView.stopLoading()
                webView.removeAllViews()
                webView.destroy()
            }
        }
    }
}
