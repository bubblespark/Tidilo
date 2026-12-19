package me.bubblespark.tidilo.ui.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateNavTransitionsTest {
    private val effects = tween<Float>(150)

    @Test fun detailShrinksOnPopWithNormalMotion() {
        val transitions = PlateNavTransitions(effects, reducedMotion = false)
        assertEquals(scaleOut(targetScale = 0.9f) + fadeOut(effects), transitions.popExit)
        assertEquals(fadeIn(effects), transitions.enter)
        assertEquals(fadeOut(effects), transitions.exit)
    }

    @Test fun reducedMotionPopIsCrossfadeOnly() {
        assertEquals(fadeOut(effects), PlateNavTransitions(effects, reducedMotion = true).popExit)
    }

    @Test fun detailMorphsOnlyWithTheScreenThatOpenedIt() {
        val detail = Screen.BookmarkDetail.route
        assertTrue(isPlatePair(Screen.Discover.route, null, from = null))
        assertTrue(isPlatePair(Screen.Library.route, null, from = null))
        assertTrue(isPlatePair(detail, "a", from = "a"))
        assertFalse("a return over several Details", isPlatePair(detail, "a", from = "b"))
        assertFalse("closing a stack", isPlatePair(Screen.Library.route, null, from = "a"))
        assertFalse(isPlatePair(Screen.Search.route, null, from = null))
        assertFalse(isPlatePair(Screen.Notifications.route, null, from = null))
    }
}
