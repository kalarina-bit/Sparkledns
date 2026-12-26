package cc.skysparkle.sparkledns

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class FailoverTest {

    private val executor = Executors.newCachedThreadPool()
    private val question = byteArrayOf(1)
    private val fromMain = byteArrayOf(10)
    private val fromBackup = byteArrayOf(20)
    private var now = 0L
    private val mainCalls = AtomicInteger()
    private val backupCalls = AtomicInteger()
    private var standsIn = false

    @After
    fun stop() {
        executor.shutdownNow()
    }

    private fun failover(main: () -> ByteArray, backup: () -> ByteArray = { fromBackup }) = Failover(
        main = { mainCalls.incrementAndGet(); main() },
        backup = { backupCalls.incrementAndGet(); backup() },
        executor = executor,
        patienceMs = 100,
        restMs = 1_000,
        clock = { now },
        onSwitch = { standsIn = it },
    )

    @Test
    fun theBackupSeesNothingWhileTheMainServerAnswers() {
        val failover = failover(main = { fromMain })

        repeat(5) { assertArrayEquals(fromMain, failover.query(question)) }
        assertEquals(0, backupCalls.get())
        assertEquals(false, standsIn)
    }

    @Test
    fun theBackupAnswersWhenTheMainServerFails() {
        val failover = failover(main = { throw IOException("down") })

        assertArrayEquals(fromBackup, failover.query(question))
        assertEquals(true, standsIn)
    }

    @Test
    fun theBackupAnswersWhenTheMainServerIsSilent() {
        val never = CountDownLatch(1)
        val failover = failover(main = { never.await(); fromMain })

        assertArrayEquals(fromBackup, failover.query(question))
        never.countDown()
    }

    @Test
    fun theMainServerRestsAfterThreeMissesAndIsTriedAgainLater() {
        var down = true
        val failover = failover(main = { if (down) throw IOException("down") else fromMain })

        repeat(3) { failover.query(question) }
        assertEquals(3, mainCalls.get())
        repeat(4) { assertArrayEquals(fromBackup, failover.query(question)) }
        assertEquals(3, mainCalls.get())

        now = 1_500
        down = false
        assertArrayEquals(fromMain, failover.query(question))
        assertEquals(false, standsIn)
    }

    @Test
    fun withoutANetworkTheMainServerIsNotBlamed() {
        val failover = failover(main = { throw IOException("no network") }, backup = { throw IOException("no network") })

        repeat(5) { assertThrows(IOException::class.java) { failover.query(question) } }
        assertEquals(5, mainCalls.get())
    }
}
