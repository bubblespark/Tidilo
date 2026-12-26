package me.bubblespark.tidilo.ui.components

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.channels.Channel

/** How fast the background moves [idleSeconds] after the last use: full speed, then easing to a stop. */
internal fun motionSpeed(idleSeconds: Float): Float {
    val rest = ((idleSeconds - FULL_SPEED_SECONDS) / SETTLE_SECONDS).coerceIn(0f, 1f)
    return 1f - rest * rest * (3f - 2f * rest)
}

private const val FULL_SPEED_SECONDS = 27f
private const val SETTLE_SECONDS = 3f

/** Every second frame at 60 Hz and every fourth at 120 Hz, so about 30 updates a second. */
private const val MIN_STEP_NANOS = 32_000_000L

/** A late frame moves the picture no further than this, so it never jumps. */
private const val MAX_STEP_NANOS = 100_000_000L

/**
 * Time for the moving background. It runs while the app is being used and eases to a stop when it is not;
 * a stopped clock asks for no frames. Read [seconds] while drawing only.
 */
@Stable
internal class BackgroundMotionClock {
    private val time = mutableFloatStateOf(0f)
    val seconds: FloatState get() = time

    private val wakes = Channel<Unit>(Channel.CONFLATED)

    /** Reports use of the app: the background moves on from where it stopped. */
    fun wake() {
        val _ = wakes.trySend(Unit)
    }

    /** Advances [seconds] after each [wake] until the background settles. Never returns. */
    suspend fun run(): Nothing {
        while (true) {
            wakes.receive()
            var last = withFrameNanos { it }
            var idleNanos = 0L
            while (motionSpeed(idleNanos / 1e9f) > 0f) {
                val now = withFrameNanos { it }
                val step = now - last
                if (step < MIN_STEP_NANOS) continue
                last = now
                idleNanos = if (wakes.tryReceive().isSuccess) 0L else idleNanos + step
                time.floatValue += step.coerceAtMost(MAX_STEP_NANOS) / 1e9f * motionSpeed(idleNanos / 1e9f)
            }
        }
    }
}

/** Runs [clock] while [enabled] and the app is in front, and wakes it when [wakeKey] changes. */
@Composable
internal fun BackgroundMotionEffect(clock: BackgroundMotionClock, enabled: Boolean, wakeKey: Any?) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(clock, enabled, lifecycle) {
        if (enabled) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            clock.wake()
            clock.run()
        }
    }
    SideEffect(clock, wakeKey) {
        clock.wake()
    }
}

/** Wakes [clock] on every touch without taking the touch from the content. */
internal fun Modifier.wakesBackground(clock: BackgroundMotionClock): Modifier = pointerInput(clock) {
    awaitPointerEventScope {
        while (true) {
            val _ = awaitPointerEvent(PointerEventPass.Initial)
            clock.wake()
        }
    }
}

/** Whether Battery Saver is on. */
@Composable
internal fun rememberPowerSaveMode(): Boolean {
    val context = LocalContext.current.applicationContext
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    var saving by remember(power) { mutableStateOf(power.isPowerSaveMode) }
    DisposableEffect(context, power) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                saving = power.isPowerSaveMode
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        saving = power.isPowerSaveMode
        onDispose { context.unregisterReceiver(receiver) }
    }
    return saving
}
