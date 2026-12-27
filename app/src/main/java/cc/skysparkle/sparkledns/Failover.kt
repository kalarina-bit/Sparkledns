package cc.skysparkle.sparkledns

import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

private const val MAX_MISSES = 3

// Asks the main server; when it fails or stays silent for [patienceMs], asks the backup server the
// user picked. After a few misses in a row the main server gets a rest, so lookups do not wait for
// it every time. Nothing goes to the backup server while the main one answers in time.
internal class Failover(
    private val main: (ByteArray) -> ByteArray,
    private val backup: (ByteArray) -> ByteArray,
    private val executor: Executor,
    private val patienceMs: Long = 2_500,
    private val restMs: Long = 30_000,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val onSwitch: (Boolean) -> Unit = {},
) {
    private val misses = AtomicInteger()

    @Volatile
    private var restUntil = 0L

    fun query(message: ByteArray): ByteArray {
        if (clock() < restUntil) {
            return try {
                backup(message)
            } catch (_: Exception) {
                main(message)
            }
        }

        val answer = CompletableFuture<ByteArray>()
        executor.execute {
            try {
                answer.complete(main(message))
            } catch (e: Throwable) {
                answer.completeExceptionally(e)
            }
        }
        try {
            val body = answer.get(patienceMs, TimeUnit.MILLISECONDS)
            misses.set(0)
            onSwitch(false)
            return body
        } catch (_: TimeoutException) {
            // Slow or gone: the backup server is asked below
        } catch (_: ExecutionException) {
            // Failed outright
        }

        val body = try {
            backup(message)
        } catch (_: Exception) {
            // Both are out of reach, so most likely there is no network: the main server is not to
            // blame, and its answer may still arrive
            return await(answer)
        }
        if (misses.incrementAndGet() >= MAX_MISSES) {
            misses.set(0)
            restUntil = clock() + restMs
        }
        onSwitch(true)
        return body
    }

    private fun await(answer: CompletableFuture<ByteArray>): ByteArray = try {
        answer.get(patienceMs, TimeUnit.MILLISECONDS)
    } catch (e: ExecutionException) {
        throw e.cause as? IOException ?: IOException(e.cause)
    } catch (_: TimeoutException) {
        throw IOException("Timeout")
    }
}
