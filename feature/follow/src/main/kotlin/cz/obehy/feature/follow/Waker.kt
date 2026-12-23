package cz.obehy.feature.follow

import android.app.AlarmManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.time.Duration
import kotlin.coroutines.resume

/**
 * Keeps time while the phone sleeps, for as long as its service runs. Its alarms are handed to a
 * listener in this process, and such need no exact alarm permission. For the main thread alone:
 * the phone is kept awake only until the listener returns, so what's next has to start within it.
 */
internal class Waker(
    context: Context,
) {
    private val alarms = requireNotNull(context.getSystemService<AlarmManager>())
    private val mainThread = ContextCompat.getMainExecutor(context)
    private val lock =
        requireNotNull(context.getSystemService<PowerManager>())
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG)
            .apply { setReferenceCounted(false) }

    /** Waits for [duration], waking the phone at its end. */
    suspend fun sleep(duration: Duration) {
        if (duration.isNegative || duration.isZero) return
        val at = SystemClock.elapsedRealtime() + duration.toMillis()
        suspendCancellableCoroutine { waiting ->
            val listener = AlarmManager.OnAlarmListener { if (waiting.isActive) waiting.resume(Unit) }
            waiting.invokeOnCancellation { alarms.cancel(listener) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
                // Also when the phone lies still for long, as on a table in a train.
                alarms.setExactAndAllowWhileIdle(CLOCK, at, TAG, mainThread, listener)
            } else {
                alarms.setExact(CLOCK, at, TAG, listener, null)
            }
        }
    }

    /** Runs [block] with the phone awake, and leaves it a moment to show what came of it. */
    suspend fun awake(block: suspend () -> Unit) {
        lock.acquire(LONGEST_MS)
        try {
            block()
            delay(SHOWING_MS)
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    private companion object {
        const val TAG = "obehy:follow"
        const val CLOCK = AlarmManager.ELAPSED_REALTIME_WAKEUP

        /** The longest an asking may keep the phone awake. */
        const val LONGEST_MS = 30_000L
        const val SHOWING_MS = 500L
    }
}
