package me.bubblespark.tidilo.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlinx.coroutines.delay
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion

/** Whether a loading state was there long enough to be seen, and how far what follows has replaced it. */
@Stable
internal class LoadingWait {
    private val shown = Animatable(0f)

    /** Until the fade ends. */
    var seen by mutableStateOf(false)
        private set

    /** 0 is the loading state and 1 what follows. Read it while drawing. */
    val progress: Float get() = shown.value

    /** Runs anew whenever [loading] changes. Without [spec] nothing fades. */
    suspend fun follow(loading: Boolean, spec: FiniteAnimationSpec<Float>?) {
        if (loading) {
            seen = false
            shown.snapTo(0f)
            if (spec == null) return
            // Counts from the first frame that shows the loading state.
            withFrameNanos { }
            delay(LATE_IMAGE_MS)
            seen = true
        } else if (seen) {
            if (spec != null) shown.animateTo(1f, spec)
            seen = false
        }
    }
}

/**
 * The change from a loading state to what follows: the content, an empty text, or an error. They crossfade if the wait
 * could be seen; a shorter one ends in one frame, because a fade would keep the loading state longer than the load
 * itself. A new load shows the loading state at once. Draw what follows after the loading state, so that it is on top.
 */
internal class LoadingFade(private val loading: Boolean, private val wait: LoadingWait) {
    /** What follows is there, and the loading state fades out under it. */
    val leaving: Boolean = !loading && wait.seen

    val showsLoading: Boolean = loading || leaving

    /** For the loading state; a screen reader no longer finds it once it leaves. */
    val loadingLayer: Modifier =
        if (leaving) Modifier.clearAndSetSemantics { }.graphicsLayer { alpha = 1f - wait.progress } else Modifier

    /** For what follows. Content that is laid out while it loads is hidden. */
    val contentLayer: Modifier = when {
        loading -> Modifier.clearAndSetSemantics { }.alpha(0f)
        leaving -> Modifier.graphicsLayer { alpha = wait.progress }
        else -> Modifier
    }
}

@Composable
internal fun rememberLoadingFade(loading: Boolean): LoadingFade {
    val wait = remember { LoadingWait() }
    val spec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>().takeUnless { rememberReducedMotion() }
    LaunchedEffect(wait, loading) { wait.follow(loading, spec) }
    return LoadingFade(loading, wait)
}

/** The loading state of a page without a shape of its own. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PageLoading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
}
