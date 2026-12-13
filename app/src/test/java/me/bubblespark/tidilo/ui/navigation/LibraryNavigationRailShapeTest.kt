package me.bubblespark.tidilo.ui.navigation

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LibraryNavigationRailShapeTest {
    private val density = Density(2f)
    private val size = Size(600f, 1600f)

    @Test
    fun startCornersAreZeroAndEndCornersPreserveBaseRadius() {
        val shape = libraryNavigationRailShape(RoundedCornerShape(28.dp)) as CornerBasedShape
        assertEquals(0f, shape.topStart.toPx(size, density), 0f)
        assertEquals(0f, shape.bottomStart.toPx(size, density), 0f)
        assertEquals(56f, shape.topEnd.toPx(size, density), 0f)
        assertEquals(56f, shape.bottomEnd.toPx(size, density), 0f)
    }

    @Test
    fun asymmetricEndCornersArePreservedWhileStartCornersBecomeZero() {
        val shape = libraryNavigationRailShape(
            RoundedCornerShape(topStart = 12.dp, topEnd = 20.dp, bottomEnd = 32.dp, bottomStart = 16.dp)
        ) as CornerBasedShape
        assertEquals(0f, shape.topStart.toPx(size, density), 0f)
        assertEquals(0f, shape.bottomStart.toPx(size, density), 0f)
        assertEquals(40f, shape.topEnd.toPx(size, density), 0f)
        assertEquals(64f, shape.bottomEnd.toPx(size, density), 0f)
    }

    @Test
    fun nonCornerBasedShapeIsReturnedUnchanged() {
        assertSame(RectangleShape, libraryNavigationRailShape(RectangleShape))
    }
}
