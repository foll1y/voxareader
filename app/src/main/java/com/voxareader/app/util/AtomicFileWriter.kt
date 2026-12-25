package com.voxareader.app.util

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.io.SyncFailedException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

object AtomicFileWriter {

    internal interface FileReplacer {
        fun replace(tempFile: File, targetFile: File)
    }

    private const val LOCK_STRIPES = 64
    private val commitLocks = Array(LOCK_STRIPES) { ReentrantLock() }

    private val defaultReplacer = object : FileReplacer {
        override fun replace(tempFile: File, targetFile: File) {
            try {
                Files.move(
                    tempFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
                return
            } catch (_: AtomicMoveNotSupportedException) {
                // Fall through to standard replace move
            } catch (_: UnsupportedOperationException) {
                // Fall through to standard replace move
            }

            try {
                Files.move(
                    tempFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
                return
            } catch (_: IOException) {
                // Fall through to backup-and-restore swap without destroying targetFile first
            }

            replaceWithBackup(tempFile, targetFile)
        }
    }

    /**
     * Writes to a unique sibling `.tmp` file, validates minimum size, syncs it to disk, and
     * atomically replaces [targetFile] under a per-target commit lock without deleting the
     * previous version before replacement succeeds.
     *
     * Must stay `inline` because callers (e.g. TTS engines) invoke suspending functions inside [block].
     */
    inline fun writeAtomically(
        targetFile: File,
        minBytes: Long = 1L,
        block: (tempFile: File) -> Unit,
    ): File {
        val tempFile = prepareTempFile(targetFile)
        try {
            block(tempFile)
            return commitTempFile(
                tempFile = tempFile,
                targetFile = targetFile,
                minBytes = minBytes,
            )
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        }
    }

    internal inline fun writeAtomicallyWithReplacer(
        targetFile: File,
        minBytes: Long = 1L,
        replacer: FileReplacer,
        block: (tempFile: File) -> Unit,
    ): File {
        val tempFile = prepareTempFile(targetFile)
        try {
            block(tempFile)
            return commitTempFile(
                tempFile = tempFile,
                targetFile = targetFile,
                minBytes = minBytes,
                replacer = replacer,
            )
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        }
    }

    @PublishedApi
    internal fun prepareTempFile(targetFile: File): File {
        val parentDir = targetFile.parentFile ?: File(".")
        if (!parentDir.exists() && !parentDir.mkdirs() && !parentDir.exists()) {
            throw IOException("Не удалось создать директорию для файла: ${targetFile.name}")
        }
        return File(parentDir, "${targetFile.name}.${UUID.randomUUID()}.tmp")
    }

    @PublishedApi
    internal fun commitTempFile(
        tempFile: File,
        targetFile: File,
        minBytes: Long,
        replacer: FileReplacer = defaultReplacer,
    ): File {
        if (!tempFile.exists() || !tempFile.isFile || tempFile.length() < minBytes) {
            throw IOException("Записан пустой или неполный файл: ${targetFile.name}")
        }
        syncFile(tempFile)
        val lock = lockFor(targetFile)
        lock.withLock {
            replacer.replace(tempFile, targetFile)
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
        return targetFile
    }

    private fun replaceWithBackup(tempFile: File, targetFile: File) {
        val parentDir = targetFile.parentFile ?: File(".")
        val backupFile = File(parentDir, "${targetFile.name}.${UUID.randomUUID()}.bak.tmp")
        var hadOriginal = false
        if (targetFile.exists()) {
            if (!targetFile.renameTo(backupFile)) {
                throw IOException("Не удалось подготовить замену файла: ${targetFile.name}")
            }
            hadOriginal = true
        }

        try {
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                syncFile(targetFile)
                tempFile.delete()
            }
            if (hadOriginal && backupFile.exists()) {
                backupFile.delete()
            }
        } catch (e: Throwable) {
            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (hadOriginal && backupFile.exists()) {
                val restored = backupFile.renameTo(targetFile) || try {
                    backupFile.copyTo(targetFile, overwrite = true)
                    syncFile(targetFile)
                    backupFile.delete()
                    true
                } catch (_: IOException) {
                    false
                }
                if (!restored) {
                    throw IOException("Ошибка замены и восстановления файла: ${targetFile.name}", e)
                }
            }
            throw if (e is IOException) e else IOException("Ошибка замены файла: ${targetFile.name}", e)
        }
    }

    private fun syncFile(file: File) {
        try {
            RandomAccessFile(file, "rw").use { it.fd.sync() }
        } catch (_: SyncFailedException) {
            // Best-effort sync on virtual/test filesystems that reject fsync on regular files
        }
    }

    private fun lockFor(targetFile: File): ReentrantLock {
        val key = try {
            targetFile.canonicalPath
        } catch (_: IOException) {
            targetFile.absolutePath
        }
        val index = (key.hashCode() and Int.MAX_VALUE) % LOCK_STRIPES
        return commitLocks[index]
    }
}
