package cc.skysparkle.sparkledns

import android.content.Context
import android.os.SystemClock
import android.text.format.DateFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Date

// A short break from blocking, for a page or an app that a blocklist has broken. DNS stays
// encrypted and blocked apps stay blocked; only the lists and own domains are skipped.
// Kept in memory, so a restart of the app ends the break rather than prolonging it.
object Pause {
    val Minutes = listOf(5, 15, 60)

    // End of the break on the clock that also runs while the device sleeps, 0 without a break
    private val _until = MutableStateFlow(0L)
    val until: StateFlow<Long> = _until

    fun isActive(now: Long = SystemClock.elapsedRealtime()): Boolean = now < _until.value

    fun start(minutes: Int, now: Long = SystemClock.elapsedRealtime()) {
        _until.value = now + minutes * 60_000L
    }

    fun stop() {
        _until.value = 0L
    }

    // How long the break still lasts, 0 once it is over
    fun remaining(now: Long = SystemClock.elapsedRealtime()): Long = (_until.value - now).coerceAtLeast(0L)

    // "14:35" in the format the user reads clocks in
    fun endTime(context: Context): String =
        DateFormat.getTimeFormat(context).format(Date(System.currentTimeMillis() + remaining()))
}
