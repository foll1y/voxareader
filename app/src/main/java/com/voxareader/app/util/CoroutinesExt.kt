package com.voxareader.app.util

import kotlinx.coroutines.CancellationException

/**
 * Like [runCatching], except [CancellationException] is always rethrown so structured
 * concurrency and TTS cancellation are never swallowed into fallback failures.
 */
internal inline fun <T> runSuspendCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}
