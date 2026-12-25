package com.voxareader.app.util

import java.io.File
import java.io.IOException

object AtomicFileWriter {

    /**
     * Writes to a sibling `.tmp` file, validates minimum size, and atomically replaces [targetFile]
     * (falling back to copy + delete if rename fails across filesystems or locked handles).
     */
    inline fun writeAtomically(
        targetFile: File,
        minBytes: Long = 1L,
        block: (tempFile: File) -> Unit,
    ): File {
        targetFile.parentFile?.mkdirs()
        val tempFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        if (tempFile.exists()) {
            tempFile.delete()
        }
        try {
            block(tempFile)
            if (!tempFile.exists() || tempFile.length() < minBytes) {
                throw IOException("Записан пустой или неполный файл: ${targetFile.name}")
            }
            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            return targetFile
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        }
    }
}
