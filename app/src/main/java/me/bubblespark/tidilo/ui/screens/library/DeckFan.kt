package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.GraphicsLayerScope
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.min
import me.bubblespark.tidilo.ui.components.CardPress
import me.bubblespark.tidilo.ui.components.pressLayer

private const val FRONT_LIFT = 1.036f
private const val BACK_RIGHT_DP = 8f
private const val BACK_UP_DP = 5.3f
private const val BACK_TURN = 4.7f
/** How far the turn may swing a corner of the back sheet up and sideways, so that it stays in the gap between decks. */
private const val SWING_UP_DP = 5f
private const val SWING_SIDE_DP = 4f
/** `largeIncreased`, the corners of every deck. */
private const val CORNER_DP = 20f

internal class SheetPose(val x: Float, val y: Float, val degrees: Float)

/** Where a pressed deck moves the middle ([depth] 1) or back ([depth] 2) sheet of size [sheet]; a large one turns less. */
internal fun deckSheetPose(depth: Int, sheet: Size, density: Float): SheetPose {
    fun turnFor(swingDp: Float, side: Float): Float {
        val arm = side / 2 - CORNER_DP * density
        return if (arm <= swingDp * density) BACK_TURN else asin(swingDp * density / arm) * 180f / PI.toFloat()
    }
    val turn = min(BACK_TURN, min(turnFor(SWING_UP_DP, sheet.width), turnFor(SWING_SIDE_DP, sheet.height)))
    val share = depth / 2f
    return SheetPose(BACK_RIGHT_DP * density * share, -BACK_UP_DP * density * share, turn * share)
}

/** Fans out the sheets of a pressed deck; the front ([depth] 0) rises instead. Goes before the sheet's clip. */
internal fun Modifier.deckSheet(depth: Int, press: CardPress): Modifier = pressLayer(press, SheetMoves[depth])

private val SheetMoves = List<GraphicsLayerScope.(Float) -> Unit>(3) { depth ->
    { pressed ->
        if (depth == 0) {
            val scale = 1f + (FRONT_LIFT - 1f) * pressed
            scaleX = scale
            scaleY = scale
        } else {
            val pose = deckSheetPose(depth, size, density)
            translationX = pose.x * pressed
            translationY = pose.y * pressed
            rotationZ = pose.degrees * pressed
        }
    }
}
