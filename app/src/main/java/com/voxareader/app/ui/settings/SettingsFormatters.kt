package com.voxareader.app.ui.settings

import java.util.Locale

object SettingsFormatters {

    fun formatMegabytes(bytes: Long): String {
        val mb = bytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f", mb)
    }

    fun formatDownloadProgress(
        percent: Int,
        bytesDownloaded: Long,
        totalBytes: Long,
    ): String {
        val safePercent = percent.coerceIn(0, 100)
        val dl = formatMegabytes(bytesDownloaded)
        val tot = formatMegabytes(totalBytes)
        return "Загрузка: $safePercent% ($dl / $tot МБ)"
    }
}
