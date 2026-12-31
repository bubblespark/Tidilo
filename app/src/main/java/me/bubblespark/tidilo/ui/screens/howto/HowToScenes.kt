package me.bubblespark.tidilo.ui.screens.howto

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.util.lerp
import kotlin.math.PI
import kotlin.math.sin
import me.bubblespark.tidilo.ui.screens.howto.SceneShapes.rounded
import me.bubblespark.tidilo.ui.screens.howto.SceneShapes.svg
import me.bubblespark.tidilo.ui.theme.OnTidiloOrange
import me.bubblespark.tidilo.ui.theme.TidiloOrange

private val SmallScene = Size(182f, 124f)
private const val SMALL_SCENE_MS = 4600

/** Height of a jump at [progress] of the way. */
internal fun arc(progress: Float) = sin(PI.toFloat() * progress)

private val meetCard = PageCard(62f, 78f)
private val moon = svg("M5-12A13 13 0 1 0 12 5A10.5 10.5 0 0 1 5-12Z")

/** A day and a night pass, the saved pages fade, and one comes back large. */
internal val MeetScene = Scene(Size(380f, 200f), 7000, 0.74f) { t, c ->
    val night = 0.2f * ease(t, 0.24f, 0.3f) * (1 - ease(t, 0.46f, 0.52f))
    if (night > 0f) drawRect(c.scrim, Offset.Zero, Size(380f, 200f), alpha = night)
    val day = ramp(t, 0.04f, 0.26f)
    drawCircle(TidiloOrange, 13f, Offset(lerp(30f, 350f, day), 62 - 38 * arc(day)), alpha = 0.6f * bump(t, 0.03f, 0.27f))
    val dark = ramp(t, 0.26f, 0.48f)
    part(lerp(30f, 350f, dark), 62 - 38 * arc(dark)) { drawPath(moon, c.light, alpha = bump(t, 0.25f, 0.49f)) }

    val forgotten = 0.68f * ease(t, 0.05f, 0.42f)
    val others = 1 - forgotten * (1 - ease(t, 0.93f, 1f))
    meetPage(46f, others, c, c.green)
    meetPage(118f, others, c, c.violet)
    meetPage(262f, others, c, c.green)
    meetPage(334f, others, c, c.blue)

    val back = ease(t, 0.52f, 0.64f) * (1 - ease(t, 0.93f, 1f))
    part(190f, lerp(136f, 102f, back), lerp(1f, 1.55f, back), 1 - forgotten * (1 - ease(t, 0.5f, 0.58f)), reach = 42f) {
        meetCard.draw(this, c, c.blue, ribbon = true)
        part(0f, 0f, alpha = ease(t, 0.6f, 0.68f) * (1 - ramp(t, 0.9f, 0.94f)), reach = 46f) {
            outline(TidiloOrange, -35f, -43f, 70f, 86f, 12f)
        }
    }
}

private fun DrawScope.meetPage(x: Float, alpha: Float, c: SceneColors, tint: Tint) =
    part(x, 136f, alpha = alpha, reach = 42f) { meetCard.draw(this, c, tint) }

private val smallCard = PageCard(46f, 60f)
internal val hash = svg("M-2-6L-4 6M4-6L2 6M-6-2H6M-7 2.5H5")

/** A search leaves only the matching page. */
internal val FindScene = Scene(SmallScene, SMALL_SCENE_MS, 0.62f) { t, c ->
    words(c.screen, 14f, 12f, 154f, 28f)
    drawCircle(c.accent, 5f, Offset(30f, 25f), style = SceneShapes.line)
    drawLine(c.accent, Offset(34f, 29f), Offset(38f, 33f), 2.5f)
    val typedOut = 1 - ramp(t, 0.93f, 0.97f)
    part(54f, 26f) { drawPath(hash, TidiloOrange, ramp(t, 0.1f, 0.13f) * typedOut, SceneShapes.line) }
    val typed = 58 * ease(t, 0.16f, 0.34f)
    if (typed > 0f) box(c.mute, 66f, 22.5f, typed, 7f, minOf(3.5f, typed / 2), alpha = typedOut)

    val found = ease(t, 0.38f, 0.48f) * (1 - ease(t, 0.92f, 0.99f))
    part(36f, 84f, alpha = 1 - 0.65f * found, reach = 34f) { smallCard.draw(this, c, c.green) }
    part(146f, 84f, alpha = 1 - 0.65f * found, reach = 34f) { smallCard.draw(this, c, c.violet) }
    part(91f, 84f, 1 + 0.1f * found) { smallCard.draw(this, c, c.blue) }
    part(91f, 84f, 1.1f, ease(t, 0.42f, 0.5f) * (1 - ramp(t, 0.88f, 0.93f)), reach = 38f) {
        outline(TidiloOrange, -26.5f, -33.5f, 53f, 67f, 11f)
    }
}

private val folderBack = svg("M98 42a7 7 0 0 1 7-7h14l6 7h32a7 7 0 0 1 7 7V94a7 7 0 0 1-7 7H105a7 7 0 0 1-7-7Z")

/** A long press puts a page into a collection. */
internal val GroupScene = Scene(SmallScene, SMALL_SCENE_MS, 0.28f) { t, c ->
    drawPath(folderBack, c.blue.deep)
    if (t < 0.92f) {
        val moved = ease(t, 0.42f, 0.6f)
        part(lerp(46f, 131f, moved), lerp(66f, 56f, moved) - 26 * arc(moved),
            lerp(1 - 0.05f * bump(t, 0.1f, 0.4f), 0.8f, moved), 1 - ramp(t, 0.87f, 0.92f), reach = 34f) {
            smallCard.draw(this, c, c.green)
        }
    } else {
        part(46f, 66f, alpha = ramp(t, 0.92f, 0.99f), reach = 34f) { smallCard.draw(this, c, c.green) }
    }
    part(133f, 103f, 1 + 0.05f * bump(t, 0.58f, 0.7f)) {
        box(c.blue.light, -35f, -46f, 70f, 46f, 8f)
        words(c.light, -24f, -20f, 30f, 6f, alpha = 0.8f)
    }
    part(46f, 72f, lerp(0.5f, 1.15f, ramp(t, 0.14f, 0.36f)), ramp(t, 0.13f, 0.17f) * (1 - ramp(t, 0.36f, 0.42f)), reach = 26f) {
        drawCircle(TidiloOrange, 22f, Offset.Zero, style = SceneShapes.thickLine)
    }
    part(46f, 72f, 1 - 0.18f * ramp(t, 0.12f, 0.16f), ramp(t, 0.06f, 0.11f) * (1 - ramp(t, 0.38f, 0.43f)), reach = 18f) { touch() }
}

internal val feedWaves = svg("M-12 8a15 15 0 0 1 15 15M-12-2a25 25 0 0 1 25 25")
internal val feedStroke = Stroke(4f, cap = StrokeCap.Round)
private val feedScreen = rounded(98f, 18.5f, 66f, 130f, 9f)
private val rowPhoto = Photo(-25f, -8f, 20f, 16f, 3f)

/** A new article of a site arrives at the top of the list. */
internal val RssScene = Scene(SmallScene, SMALL_SCENE_MS, 0.5f) { t, c ->
    part(44f, 62f) {
        site(60f, 70f, c)
        drawCircle(TidiloOrange, 3.5f, Offset(-9f, 20f))
        drawPath(feedWaves, TidiloOrange, style = feedStroke)
    }
    box(c.phone, 94f, 14f, 74f, 130f, 13f)
    val shown = 1 - ramp(t, 0.93f, 1f)
    clipPath(feedScreen) {
        drawRect(c.screen, Offset(98f, 18f), Size(66f, 130f))
        val down = 36 + 26 * ease(t, 0.26f, 0.42f)
        val rows = ramp(t, 0f, 0.05f) * shown
        for (i in 0..3) {
            part(131f, down + i * 26, alpha = rows, reach = 30f) {
                article(c, if (i == 1) c.green else if (i == 2) c.violet else c.blue)
            }
        }
    }
    val sent = ease(t, 0.12f, 0.42f)
    part(lerp(44f, 131f, sent), lerp(62f, 36f, sent), lerp(0.4f, 1f, sent), ramp(t, 0.12f, 0.18f) * shown, reach = 34f) {
        article(c, c.blue)
        drawCircle(TidiloOrange, 5f, Offset(28f, -11f))
    }
}

internal fun DrawScope.article(c: SceneColors, tint: Tint) {
    box(c.bar, -28f, -11f, 56f, 22f, 5f)
    rowPhoto.draw(this, c, tint)
    words(c.mute, 0f, -5f, 23f, 4f)
    words(c.mute, 0f, 3f, 15f, 4f)
}

/** A browser window around 0, 0. */
internal fun DrawScope.site(w: Float, h: Float, c: SceneColors) {
    box(c.blue.deep, -w / 2, -h / 2, w, 28f, 8f)
    box(c.screen, -w / 2, -h / 2 + 14, w, h - 14, 8f)
    // Square upper corners under the title bar.
    drawRect(c.screen, Offset(-w / 2, -h / 2 + 14), Size(w, 14f))
    for (i in 0..2) drawCircle(c.light, 2f, Offset(-w / 2 + 9 + i * 7, -h / 2 + 7))
}

private val hideCard = PageCard(48f, 70f)
/** An eye crossed out: hidden, not locked. */
internal val eyeOff = svg("M-10 0Q0-10 10 0Q0 10-10 0ZM2.5 0A2.5 2.5 0 1 1-2.5 0A2.5 2.5 0 1 1 2.5 0ZM-8-8L8 8")

/** A page to hide leaves the list. */
internal val HideScene = Scene(SmallScene, SMALL_SCENE_MS, 0.36f) { t, c ->
    val again = 1 - ease(t, 0.93f, 1f)
    val closed = 27 * ease(t, 0.66f, 0.78f) * again
    val gone = ease(t, 0.42f, 0.54f)
    part(91f, 62f, alpha = ease(t, 0.44f, 0.54f) * (1 - ease(t, 0.62f, 0.7f)), reach = 36f) {
        outline(c.mute, -23f, -34f, 46f, 68f, 9f, SceneShapes.dashes)
    }
    part(35 + closed, 62f) { hideCard.draw(this, c, c.green) }
    part(147 - closed, 62f) { hideCard.draw(this, c, c.violet) }
    part(91f, 62f, lerp(1f, 0.94f, gone), 1 - gone * (1 - ease(t, 0.94f, 1f)), reach = 36f) { hideCard.draw(this, c, c.blue) }
    part(91f, 62f, lerp(0.5f, 1f, ease(t, 0.16f, 0.25f)), ease(t, 0.16f, 0.22f) * (1 - ease(t, 0.6f, 0.67f)), reach = 18f) {
        badge(c, 15f) {
            part(0f, 0f, 0.8f) { drawPath(eyeOff, OnTidiloOrange, style = SceneShapes.line) }
        }
    }
}

private val backupRoute = svg("M52 44Q91 6 130 44")
internal val filePage = svg("M-14-18H5L14-9V18H-14Z")
private val backupPhoto = Photo(-14f, -11f, 28f, 22f, 4f)
private val oldPhonePhoto = Photo(-13f, -10f, 26f, 20f, 4f)

/** A file carries the library from the old phone to the new one. */
internal val BackupScene = Scene(SmallScene, SMALL_SCENE_MS, 0.46f) { t, c ->
    val shown = 1 - ramp(t, 0.95f, 1f)
    drawPath(backupRoute, c.mute, style = SceneShapes.dots)
    part(32f, 70f) { phone(42f, 76f, c.mute, c) }
    part(32f, 56f) { oldPhonePhoto.draw(this, c, c.blue) }
    part(32f, 84f) { oldPhonePhoto.draw(this, c, c.green) }
    part(150f, 70f) { phone(46f, 84f, c.phone, c) }
    part(150f, 54f, lerp(0.6f, 1f, ease(t, 0.62f, 0.7f)), ease(t, 0.62f, 0.68f) * shown, reach = 16f) { backupPhoto.draw(this, c, c.blue) }
    part(150f, 84f, lerp(0.6f, 1f, ease(t, 0.67f, 0.75f)), ease(t, 0.67f, 0.73f) * shown, reach = 16f) { backupPhoto.draw(this, c, c.green) }

    val sent = ease(t, 0.2f, 0.58f)
    part(lerp(32f, 150f, sent), 70 - 150 * sent * (1 - sent),
        lerp(lerp(0.3f, 1.05f, ease(t, 0.1f, 0.26f)), 0.4f, ease(t, 0.52f, 0.62f)),
        ramp(t, 0.1f, 0.16f) * (1 - ramp(t, 0.58f, 0.63f)), reach = 22f) {
        drawPath(filePage, c.screen)
        drawPath(filePage, c.mute, style = SceneShapes.line)
        ribbon(-10f, -18f, 0.5f)
        words(c.mute, -9f, 8f, 18f, 4f)
    }
    done(168f, 32f, ease(t, 0.75f, 0.82f), ease(t, 0.75f, 0.79f) * shown, c)
}

internal fun DrawScope.phone(w: Float, h: Float, frame: Color, c: SceneColors) {
    box(frame, -w / 2, -h / 2, w, h, 9f)
    box(c.screen, -w / 2 + 3.5f, -h / 2 + 4, w - 7, h - 8, 6f)
}

/** The check that ends a scene. */
private fun DrawScope.done(x: Float, y: Float, grown: Float, alpha: Float, c: SceneColors) =
    part(x, y, lerp(0.5f, 1f, grown), alpha, reach = 16f) { badge(c, 12f) { check(OnTidiloOrange) } }

/** The stars of a browser fly into Tidilo. */
internal val BrowserScene = Scene(SmallScene, SMALL_SCENE_MS, 0.4f) { t, c ->
    part(48f, 62f) {
        site(68f, 82f, c)
        for (i in 0..2) {
            part(-22f, -13f + i * 20) { drawPath(SceneShapes.star, c.mute) }
            words(c.line, -11f, -16f + i * 20, 36f, 6f)
        }
    }
    part(138f, 62f, 1 + 0.07f * (bump(t, 0.24f, 0.34f) + bump(t, 0.37f, 0.47f) + bump(t, 0.5f, 0.6f))) { tidiloIcon(56f) }
    for (i in 0..2) {
        val start = i * 0.13f
        val moved = ease(t, 0.1f + start, 0.26f + start)
        part(lerp(26f, 138f, moved), lerp(49f + i * 20, 62f, moved) - 24 * arc(moved),
            1.35f * lerp(1.1f, 0.6f, ramp(moved, 0.7f, 1f))) {
            drawPath(SceneShapes.star, TidiloOrange, ramp(t, 0.07f + start, 0.1f + start) * (1 - ramp(moved, 0.86f, 0.98f)))
        }
    }
    done(164f, 36f, ease(t, 0.62f, 0.7f), ease(t, 0.62f, 0.67f) * (1 - ramp(t, 0.94f, 0.99f)), c)
}

private val keywordPhoto = Photo(76f, 26f, 78f, 62f, 8f)

/** Words of a saved page light up, and each becomes a tag of it. */
internal val KeywordsScene = Scene(Size(380f, 156f), 5600, 0.72f) { t, c ->
    val shown = 1 - ramp(t, 0.94f, 0.99f)
    box(c.screen, 66f, 16f, 248f, 82f, 12f)
    keywordPhoto.draw(this, c, c.blue)
    words(c.mute, 168f, 34f, 30f, 9f)
    foundWord(206f, 34f, 60f, ease(t, 0.12f, 0.2f) * shown, c)
    words(c.mute, 276f, 34f, 24f, 9f)
    foundWord(168f, 58f, 46f, ease(t, 0.36f, 0.44f) * shown, c)
    words(c.mute, 224f, 58f, 60f, 9f)
    words(c.mute, 168f, 79f, 84f, 6f)
    val first = ease(t, 0.2f, 0.36f)
    val second = ease(t, 0.44f, 0.6f)
    part(lerp(236f, 138f, first), lerp(38f, 126f, first), lerp(0.6f, 1f, first), ramp(t, 0.2f, 0.25f) * shown) { tag(84f, c, c.green) }
    part(lerp(191f, 241f, second), lerp(62f, 126f, second), lerp(0.6f, 1f, second), ramp(t, 0.44f, 0.49f) * shown) { tag(98f, c, c.violet) }
}

/** A word in a line of text that is marked once it is [found]. */
private fun DrawScope.foundWord(x: Float, y: Float, w: Float, found: Float, c: SceneColors) {
    words(c.mute, x, y, w, 9f)
    box(TidiloOrange, x - 5, y - 5, w + 10, 19f, 6f, alpha = 0.22f * found)
    words(TidiloOrange, x, y, w, 9f, found)
}

/** A tag, [w] by 28 units around 0, 0. */
internal fun DrawScope.tag(w: Float, c: SceneColors, tint: Tint) {
    words(c.screen, -w / 2, -14f, w, 28f)
    part(17 - w / 2, 0f, 1.15f) { drawPath(hash, TidiloOrange, style = SceneShapes.line) }
    words(tint.deep, 32 - w / 2, -4f, w - 46, 8f)
}

internal val sparkles = svg("M0-15Q2.5-2.5 15 0Q2.5 2.5 0 15Q-2.5 2.5-15 0Q-2.5-2.5 0-15Z " +
    "M15-17Q16-12 21-11Q16-10 15-5Q14-10 9-11Q14-12 15-17Z")
private val longText = floatArrayOf(68f, 60f, 68f, 52f, 68f, 64f, 40f)

/** A long page becomes a short summary with keywords. */
internal val AiScene = Scene(Size(380f, 156f), 5600, 0.66f) { t, c ->
    val shown = 1 - ramp(t, 0.94f, 0.99f)
    part(98f, 78f) {
        box(c.screen, -46f, -60f, 92f, 120f, 10f)
        for (i in longText.indices) words(c.mute, -34f, -46f + i * 15, longText[i], 6f)
    }
    part(98f, lerp(30f, 126f, ease(t, 0.08f, 0.4f)), alpha = ramp(t, 0.06f, 0.1f) * (1 - ramp(t, 0.4f, 0.45f)), reach = 54f) {
        box(TidiloOrange, -52f, -11f, 104f, 22f, 6f, alpha = 0.18f)
        drawLine(TidiloOrange, Offset(-52f, 11f), Offset(52f, 11f), 2.5f)
    }
    part(188f, 78f, lerp(0.4f, 1f, ease(t, 0.36f, 0.46f)) + 0.12f * bump(t, 0.46f, 0.58f)) {
        drawPath(sparkles, TidiloOrange, ease(t, 0.36f, 0.42f) * shown)
    }
    val out = ease(t, 0.48f, 0.6f)
    part(lerp(262f, 286f, out), 78f, lerp(0.92f, 1f, out), ease(t, 0.48f, 0.58f) * shown, reach = 60f) {
        box(c.screen, -58f, -41f, 116f, 82f, 12f)
        words(c.blue.deep, -44f, -26f, 88f, 7f)
        words(c.blue.deep, -44f, -11f, 62f, 7f)
        words(c.green.light, -44f, 10f, 40f, 18f)
        words(c.violet.light, 2f, 10f, 42f, 18f)
    }
}
