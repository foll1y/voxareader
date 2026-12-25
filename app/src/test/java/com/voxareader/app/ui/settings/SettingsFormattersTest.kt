package com.voxareader.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsFormattersTest {

    @Test
    fun formatsDownloadProgressWithoutPercentFormatCrash() {
        assertEquals(
            "Загрузка: 0% (0.0 / 122.8 МБ)",
            SettingsFormatters.formatDownloadProgress(0, 0L, 128_774_318L),
        )
        assertEquals(
            "Загрузка: 50% (61.4 / 122.8 МБ)",
            SettingsFormatters.formatDownloadProgress(50, 64_387_159L, 128_774_318L),
        )
        assertEquals(
            "Загрузка: 100% (10.0 / 10.0 МБ)",
            SettingsFormatters.formatDownloadProgress(142, 10L * 1024 * 1024, 10L * 1024 * 1024),
        )
    }

    @Test
    fun formatsMegabytesSafelyForZeroAndNegative() {
        assertEquals("0.0", SettingsFormatters.formatMegabytes(0L))
        assertEquals("0.0", SettingsFormatters.formatMegabytes(-100L))
        assertEquals("1.5", SettingsFormatters.formatMegabytes((1.5 * 1024 * 1024).toLong()))
    }
}
