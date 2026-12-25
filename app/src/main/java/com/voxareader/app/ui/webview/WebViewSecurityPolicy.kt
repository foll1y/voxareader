package com.voxareader.app.ui.webview

import java.net.URI

object WebViewSecurityPolicy {
    private val ALLOWED_SCHEMES = setOf("http", "https")

    fun isAllowedNavigationUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase() ?: return false
            scheme in ALLOWED_SCHEMES && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun sanitizeUrlForDisplay(rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        return try {
            val uri = URI(trimmed)
            if (uri.rawUserInfo.isNullOrEmpty()) {
                trimmed
            } else {
                URI(
                    uri.scheme,
                    null,
                    uri.host,
                    uri.port,
                    uri.rawPath,
                    uri.rawQuery,
                    uri.rawFragment,
                ).toString()
            }
        } catch (_: Exception) {
            trimmed
        }
    }

    fun extractHost(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return try {
            URI(trimmed).host?.lowercase()?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}
