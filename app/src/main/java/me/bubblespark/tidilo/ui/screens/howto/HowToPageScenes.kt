package me.bubblespark.tidilo.ui.screens.howto

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.util.lerp
import me.bubblespark.tidilo.ui.screens.howto.SceneShapes.rounded
import me.bubblespark.tidilo.ui.screens.howto.SceneShapes.svg
import me.bubblespark.tidilo.ui.theme.OnTidiloOrange
import me.bubblespark.tidilo.ui.theme.TidiloOrange

// The large scenes of the explanation pages. Each row of a page gets the same share of the loop: thirds, or
// quarters for the Library tabs.

private val PageScene = Size(380f, 320f)
private val PartScene = Size(380f, 280f)
private const val PAGE_SCENE_MS = 8000

private val bigScreen = rounded(83f, 30f, 214f, 384f, 25f)

/** A phone, 230 by 400 units, that reaches below the picture. [content] stays on its screen; its margins are 95 and 285. */
private inline fun DrawScope.bigPhone(c: SceneColors, content: DrawScope.() -> Unit) {
    box(c.phone, 75f, 22f, 230f, 400f, 32f)
    clipPath(bigScreen) {
        drawRect(c.screen, Offset(83f, 30f), Size(214f, 384f))
        content()
    }
}

/** Blends [content] as one layer, without moving it. */
private inline fun DrawScope.fading(alpha: Float, content: DrawScope.() -> Unit) {
    if (alpha <= 0f) return
    val canvas = drawContext.canvas
    if (alpha < 1f) canvas.saveLayer(Rect(0f, 0f, 380f, 430f), SceneShapes.fade.apply { this.alpha = alpha })
    content()
    if (alpha < 1f) canvas.restore()
}

/** A finger that presses [x], [y] at the moment [at]. */
private fun DrawScope.tap(t: Float, at: Float, x: Float, y: Float) =
    part(x, y, 1 - 0.22f * bump(t, at - 0.025f, at + 0.025f),
        ramp(t, at - 0.1f, at - 0.06f) * (1 - ramp(t, at + 0.03f, at + 0.07f)), reach = 18f) { touch() }

/** 1 while the loop has not started to fade into its first frame. */
private fun staying(t: Float) = 1 - ease(t, 0.95f, 1f)

/** [ease] for a state of the first page of a scene, reset while the page is hidden, before the loop fades back to it. */
private fun chosen(t: Float, from: Float, to: Float) = if (t < 0.9f) ease(t, from, to) else 0f

/** An empty or checked box around [x], [y]. */
private fun DrawScope.checkbox(x: Float, y: Float, checked: Float, c: SceneColors) {
    outline(c.mute, x - 9, y - 9, 18f, 18f, 5f)
    part(x, y, lerp(0.5f, 1f, checked), checked, reach = 14f) {
        box(TidiloOrange, -10.5f, -10.5f, 21f, 21f, 6f)
        check(OnTidiloOrange)
    }
}

private val wideRowPhoto = Photo(-87f, -16f, 44f, 32f, 5f)

/** A saved page as a wide row around 0, 0. */
private fun DrawScope.pageRow(c: SceneColors, tint: Tint) {
    box(c.bar, -95f, -23f, 190f, 46f, 10f)
    wideRowPhoto.draw(this, c, tint)
    words(c.mute, -33f, -10f, 112f, 6f)
    words(c.mute, -33f, 5f, 74f, 6f)
}

private val magnifier = svg("M4.5 0A5.5 5.5 0 1 1-6.5 0A5.5 5.5 0 1 1 4.5 0ZM3 4L8 9")
private val plus = svg("M-6 0H6M0-6V6")
private val globe = svg("M-9 0A9 9 0 1 1 9 0A9 9 0 1 1-9 0ZM-9 0H9M0-9Q8 0 0 9Q-8 0 0-9Z")
private val folderTab = svg("M-26-20a6 6 0 0 1 6-6h12l6 6h22a6 6 0 0 1 6 6V14a6 6 0 0 1-6 6H-20a6 6 0 0 1-6-6Z")
private val folderAdd = svg("M-9-6H-3L-0.5-3.5H9V7H-9ZM0 0V5M-2.5 2.5H2.5")
private val heart = svg("M0 7C-11-1-7-8-3.5-8C-1.5-8 0-6 0-5C0-6 1.5-8 3.5-8C7-8 11-1 0 7Z")

/** A folder, 52 by 46 units around 0, 0. [inside] is drawn between its back and its front. */
private inline fun DrawScope.folder(c: SceneColors, tint: Tint, inside: DrawScope.() -> Unit) {
    drawPath(folderTab, tint.deep)
    inside()
    box(tint.light, -27f, -9f, 54f, 30f, 6f)
    words(c.light, -19f, 9f, 22f, 4f, alpha = 0.8f)
}

private val gridCard = PageCard(90f, 96f)

private val meetPhoto = Photo(95f, 44f, 190f, 104f, 12f)
private val platePhoto = Photo(-95f, -50f, 190f, 100f, 12f)
private val collectionStar = svg("M0-10L3-3.4L10.2-2.6L4.8 2.2L6.4 9.2L0 5.5L-6.4 9.2L-4.8 2.2L-10.2-2.6L-3-3.4Z")

/** A like and a collection on the page of a bookmark, then Discover fills with pages like it. */
internal val MeetPageScene = Scene(PageScene, PAGE_SCENE_MS, 0.92f) { t, c ->
    val discover = ease(t, 0.64f, 0.7f) * staying(t)
    bigPhone(c) {
        fading(1 - discover) {
            meetPhoto.draw(this, c, c.blue)
            words(c.ink, 97f, 164f, 150f, 8f)
            words(c.mute, 97f, 181f, 96f, 6f)
            action(142f, chosen(t, 0.18f, 0.22f), c) { color, style -> drawPath(heart, color, style = style) }
            action(238f, chosen(t, 0.46f, 0.5f), c) { color, style -> part(0f, 0f, 0.85f) { drawPath(collectionStar, color, style = style) } }
            for (i in 0..3) words(c.mute, 97f, 272f + i * 15, if (i == 3) 110f else 186f, 6f)
        }
        fading(discover) {
            words(c.ink, 97f, 46f, 84f, 9f)
            taking(190f, 122f, ease(t, 0.73f, 0.79f)) { liked -> platePhoto.draw(this, c, if (liked) c.blue else c.green) }
            part(190f, 122f, alpha = ease(t, 0.77f, 0.82f), reach = 104f) { outline(TidiloOrange, -98f, -53f, 196f, 106f, 14f) }
            taking(141f, 236f, ease(t, 0.78f, 0.84f)) { liked -> gridCard.draw(this, c, if (liked) c.blue else c.violet) }
            taking(239f, 236f, ease(t, 0.83f, 0.89f)) { liked -> gridCard.draw(this, c, if (liked) c.blue else c.green) }
        }
    }
    tap(t, 0.18f, 142f, 226f)
    tap(t, 0.46f, 238f, 226f)
    val put = ease(t, 0.5f, 0.6f)
    part(341f, 190f, 0.95f + 0.06f * bump(t, 0.58f, 0.64f), ease(t, 0.36f, 0.41f) * (1 - ease(t, 0.64f, 0.68f)), reach = 60f) {
        folder(c, c.violet) {
            part(0f, lerp(-66f, -6f, put), 0.42f, ramp(t, 0.49f, 0.53f), reach = 52f) { gridCard.draw(this, c, c.blue) }
        }
    }
}

/** A round button of the page at [x]. Its [glyph] fills with orange once it is [pressed]. */
private inline fun DrawScope.action(x: Float, pressed: Float, c: SceneColors, glyph: DrawScope.(Color, DrawStyle) -> Unit) {
    words(c.bar, x - 40, 204f, 80f, 44f)
    part(x, 226f, 1.25f) {
        glyph(c.mute, SceneShapes.line)
        if (pressed > 0f) part(0f, 0f, lerp(0.5f, 1.1f, pressed), pressed, reach = 14f) { glyph(TidiloOrange, Fill) }
    }
}

/** A shelf place where one page gives way to another, for which [page] gets true. */
private inline fun DrawScope.taking(x: Float, y: Float, taken: Float, page: DrawScope.(Boolean) -> Unit) {
    if (taken < 1f) part(x, y, alpha = 1 - taken, reach = 100f) { page(false) }
    if (taken > 0f) part(x, y + 14 * (1 - taken), alpha = taken, reach = 100f) { page(true) }
}

/** A search page: open it from the bottom bar, type a word, narrow it with a tag. */
internal val FindPageScene = Scene(PageScene, PAGE_SCENE_MS, 0.9f) { t, c ->
    val open = ease(t, 0.24f, 0.33f) * staying(t)
    val first = ease(t, 0.52f, 0.6f) * staying(t)
    val second = ease(t, 0.83f, 0.89f) * staying(t)
    // The view moves from the bottom bar of the phone up to the search field.
    translate(top = lerp(-112f, 0f, open)) {
        bigPhone(c) {
            fading(open) {
                words(c.bar, 95f, 44f, 190f, 36f)
                part(114f, 61f) { drawPath(magnifier, c.accent, style = SceneShapes.line) }
                val typed = 44 * ease(t, 0.38f, 0.5f)
                if (typed > 0f) box(c.mute, 130f, 58f, typed, 8f, minOf(4f, typed / 2))
                part(190f, 62f) { drawPath(hash, TidiloOrange, ramp(t, 0.7f, 0.72f), SceneShapes.line) }
                val tag = 58 * ease(t, 0.73f, 0.82f)
                if (tag > 0f) box(TidiloOrange, 201f, 58f, tag, 8f, minOf(4f, tag / 2))
            }
            for (i in 0..5) {
                val matches = i == 1 || i == 2
                val alpha = if (i == 1) 1f else if (matches) 1 - 0.8f * second else 1 - 0.8f * first
                part(if (i % 2 == 0) 141f else 239f, 142f + i / 2 * 106, alpha = alpha, reach = 52f) {
                    gridCard.draw(this, c, if (matches) c.blue else if (i % 3 == 0) c.green else c.violet)
                }
            }
            part(239f, 142f, alpha = second, reach = 58f) { outline(TidiloOrange, -48.5f, -51.5f, 97f, 103f, 12f) }
            fading(1 - open) {
                words(c.sheet, 106f, 350f, 118f, 44f)
                outline(c.line, 106f, 350f, 118f, 44f, 22f)
                drawCircle(c.ink, 8f, Offset(130f, 372f), style = SceneShapes.line)
                for (i in 0..2) words(c.ink, 157f, 364f + i * 7, if (i == 2) 10f else 16f, 3f)
                part(200f, 371f) { drawPath(magnifier, c.ink, style = SceneShapes.line) }
                drawCircle(c.accent, 22f, Offset(256f, 372f))
                part(256f, 372f) { drawPath(plus, c.onAccent, style = SceneShapes.thickLine) }
            }
        }
        tap(t, 0.2f, 200f, 372f)
    }
}

/** The four tabs of Library and what each of them shows. */
internal val LibraryTabsScene = Scene(PartScene, PAGE_SCENE_MS, 0.36f) { t, c ->
    val tab = (t * 4).toInt().coerceAtMost(3)
    bigPhone(c) {
        for (i in 0..3) {
            val x = 95f + i * 48
            box(if (i == tab) c.accent else c.bar, x, 44f, 46f, 28f, if (i == tab) 14f else 7f)
            words(if (i == tab) c.onAccent else c.mute, x + 11, 55f, 24f, 6f)
        }
        for (i in 0..3) fading(ease(t, i * 0.25f, i * 0.25f + 0.04f) * (1 - ease(t, i * 0.25f + 0.23f, i * 0.25f + 0.25f))) {
            when (i) {
                0 -> for (n in 0..3) part(if (n % 2 == 0) 141f else 239f, 134f + n / 2 * 106) {
                    gridCard.draw(this, c, if (n == 0) c.blue else if (n == 3) c.violet else c.green)
                }
                1 -> for (n in 0..3) part(if (n % 2 == 0) 141f else 239f, 134f + n / 2 * 106) {
                    pageStack(c, if (n == 0) c.blue else if (n == 1) c.violet else c.green) {
                        part(0f, 0f, 0.75f) { drawPath(globe, c.light, style = SceneShapes.line) }
                    }
                }
                2 -> for (n in 0..3) part(if (n % 2 == 0) 141f else 239f, 134f + n / 2 * 106) {
                    pageStack(c, if (n == 0) c.green else if (n == 3) c.violet else c.blue) { feedMark(c.light) }
                }
                else -> for (n in 0..2) part(190f, 124f + n * 86) {
                    collection(c, if (n == 0) c.violet else if (n == 1) c.blue else c.green)
                }
            }
        }
    }
    // The first tab is pressed across the end of the loop.
    for (i in 0..4) tap(t, i * 0.25f - 0.01f, 118f + i % 4 * 48, 58f)
}

/** The pages of one site or feed, stacked, with its [mark]. */
private inline fun DrawScope.pageStack(c: SceneColors, tint: Tint, mark: DrawScope.() -> Unit) {
    box(tint.deep, -35f, -48f, 70f, 24f, 8f, alpha = 0.6f)
    box(tint.light, -40f, -41f, 80f, 24f, 8f)
    box(c.bar, -45f, -34f, 90f, 80f, 10f)
    drawCircle(tint.deep, 12f, Offset(-26f, -14f))
    part(-26f, -14f) { mark() }
    words(c.mute, -38f, 10f, 66f, 6f)
    words(c.mute, -38f, 24f, 40f, 6f)
}

private fun DrawScope.feedMark(color: Color) = part(1.6f, -3.7f, 0.36f) {
    drawCircle(color, 4.5f, Offset(-7f, 18f))
    drawPath(feedWaves, color, style = feedStroke)
}

private fun DrawScope.collection(c: SceneColors, tint: Tint) {
    box(tint.deep, -83f, -41f, 166f, 24f, 9f, alpha = 0.6f)
    box(tint.light, -95f, -33f, 190f, 70f, 14f)
    words(c.light, -80f, -17f, 84f, 8f)
    words(c.light, -80f, 0f, 54f, 6f, alpha = 0.8f)
    part(60f, 4f, 1.1f) { drawPath(folderTab, c.light, alpha = 0.45f) }
}

private val sheetPhoto = Photo(99f, 24f, 44f, 30f, 6f)

/** A long press opens a sheet, and a check puts the page into a collection. */
internal val LibraryGroupScene = Scene(PartScene, PAGE_SCENE_MS, 0.86f) { t, c ->
    bigPhone(c) {
        for (i in 0..3) {
            val held = if (i == 0) bump(t, 0.1f, 0.3f) else 0f
            part(if (i % 2 == 0) 141f else 239f, 94f + i / 2 * 106, 1 - 0.05f * held) {
                gridCard.draw(this, c, if (i == 0) c.blue else if (i == 3) c.violet else c.green)
            }
        }
        val open = ease(t, 0.28f, 0.36f) * staying(t)
        if (open > 0f) {
            drawRect(c.scrim, Offset(83f, 30f), Size(214f, 330f), alpha = 0.42f * open)
            translate(top = lerp(290f, 104f, open)) { groupSheet(t, c) }
        }
    }
    part(141f, 94f, lerp(0.5f, 1.2f, ramp(t, 0.12f, 0.26f)), ramp(t, 0.11f, 0.14f) * (1 - ramp(t, 0.26f, 0.3f)), reach = 34f) {
        drawCircle(TidiloOrange, 27f, Offset.Zero, style = SceneShapes.thickLine)
    }
    part(141f, 94f, 1 - 0.18f * ramp(t, 0.1f, 0.13f), ramp(t, 0.04f, 0.08f) * (1 - ramp(t, 0.27f, 0.31f)), reach = 18f) { touch() }
    tap(t, 0.55f, 200f, 226f)
    tap(t, 0.78f, 268f, 148f)
}

private fun DrawScope.groupSheet(t: Float, c: SceneColors) {
    box(c.sheet, 83f, 0f, 214f, 260f, 24f)
    words(c.mute, 176f, 9f, 28f, 4f)
    fading(1 - ease(t, 0.62f, 0.66f)) {
        sheetPhoto.draw(this, c, c.blue)
        words(c.mute, 153f, 30f, 112f, 6f)
        words(c.mute, 153f, 43f, 76f, 6f)
        drawLine(c.line, Offset(99f, 66f), Offset(281f, 66f), 1.5f)
        part(115f, 87f) { drawPath(heart, c.mute, style = SceneShapes.line) }
        words(c.mute, 137f, 84f, 60f, 7f)
        box(TidiloOrange, 93f, 104f, 194f, 36f, 12f, alpha = 0.2f * ease(t, 0.42f, 0.5f))
        part(115f, 122f) { drawPath(folderAdd, c.ink, style = SceneShapes.line) }
        words(c.ink, 137f, 118.5f, 118f, 7f)
    }
    fading(ease(t, 0.66f, 0.7f)) {
        val put = ease(t, 0.8f, 0.9f)
        for (i in 0..2) {
            val y = 44f + i * 52
            part(120f, y + 4, 0.72f + if (i == 0) 0.06f * bump(t, 0.87f, 0.94f) else 0f) {
                folder(c, if (i == 0) c.violet else if (i == 1) c.blue else c.green) {
                    if (i == 0) part(0f, lerp(-70f, -4f, put), 0.42f, ramp(t, 0.8f, 0.83f), reach = 52f) { gridCard.draw(this, c, c.blue) }
                }
            }
            words(c.mute, 152f, y - 4, if (i == 1) 64f else 82f, 7f)
            checkbox(268f, y, if (i == 0) ease(t, 0.78f, 0.82f) else 0f, c)
        }
    }
}

private val smallScreen = rounded(199f, 29f, 150f, 330f, 20f)

/** A site's feed is registered, and with the interval new articles arrive by themselves. */
internal val RssPageScene = Scene(PageScene, PAGE_SCENE_MS, 0.93f) { t, c ->
    val stay = staying(t)
    val linked = ease(t, 0.56f, 0.64f) * stay
    if (linked > 0f) drawLine(TidiloOrange, Offset(134f, 176f), Offset(lerp(134f, 188f, linked), 176f), 3f,
        pathEffect = SceneShapes.dots.pathEffect, cap = SceneShapes.dots.cap)
    part(82f, 176f, 1.45f) { site(68f, 82f, c) }
    part(82f, 172f) {
        sitePhoto.draw(this, c, c.blue)
        words(c.mute, -36f, 24f, 72f, 6f)
        words(c.mute, -36f, 37f, 48f, 6f)
    }
    part(126f, 120f, 1 + 0.12f * bump(t, 0.5f, 0.62f)) {
        badge(c, 19f) {
            part(2.8f, -6.5f, 0.62f) {
                drawCircle(OnTidiloOrange, 4f, Offset(-7f, 18f))
                drawPath(feedWaves, OnTidiloOrange, style = feedStroke)
            }
        }
    }

    box(c.phone, 192f, 22f, 164f, 360f, 26f)
    clipPath(smallScreen) {
        drawRect(c.screen, Offset(199f, 29f), Size(150f, 330f))
        val list = ease(t, 0.63f, 0.68f) * stay
        fading(1 - list) {
            words(c.ink, 211f, 46f, 60f, 8f)
            for (i in 0..2) {
                box(c.bar, 209f, 118f + i * 46, 130f, 38f, 10f)
                drawCircle((if (i == 0) c.green else if (i == 1) c.violet else c.blue).deep, 8f, Offset(226f, 137f + i * 46))
                words(c.mute, 242f, 134f + i * 46, if (i == 1) 50f else 72f, 6f)
            }
            words(c.accent, 209f, 68f, 130f, 36f)
            part(232f, 86f) { drawPath(plus, c.onAccent, style = SceneShapes.thickLine) }
            words(c.onAccent, 250f, 82.5f, 62f, 7f)
            val dialog = ease(t, 0.27f, 0.34f) * (1 - ease(t, 0.6f, 0.64f))
            if (dialog > 0f) {
                drawRect(c.scrim, Offset(199f, 29f), Size(150f, 330f), alpha = 0.42f * dialog)
                part(274f, 160f, lerp(0.85f, 1f, dialog), dialog, reach = 70f) { feedDialog(t, c) }
            }
        }
        fading(list) {
            words(c.ink, 211f, 46f, 60f, 8f)
            val down = 60 * ease(t, 0.84f, 0.91f)
            for (i in 0..3) part(274f, 92f + down + i * 60, 2.3f) {
                article(c, if (i == 0) c.green else if (i == 1) c.violet else c.blue)
            }
        }
    }
    tap(t, 0.21f, 274f, 86f)
    tap(t, 0.56f, 312f, 190f)

    // The clock of the interval, and the article it brings.
    part(126f, 260f, lerp(0.6f, 1f, ease(t, 0.67f, 0.72f)), ease(t, 0.67f, 0.71f) * stay, reach = 34f) {
        drawCircle(c.screen, 26f, Offset.Zero)
        drawCircle(TidiloOrange, 26f, Offset.Zero, style = SceneShapes.thickLine)
        rotate(720 * ease(t, 0.71f, 0.84f), Offset.Zero) { drawLine(c.ink, Offset.Zero, Offset(0f, -17f), 3f, SceneShapes.line.cap) }
        rotate(60 * ease(t, 0.71f, 0.84f), Offset.Zero) { drawLine(c.ink, Offset.Zero, Offset(10f, 0f), 3f, SceneShapes.line.cap) }
    }
    val sent = ease(t, 0.8f, 0.91f)
    part(lerp(82f, 274f, sent), lerp(172f, 92f, sent) - 30 * arc(sent), lerp(0.8f, 2.3f, sent), ramp(t, 0.8f, 0.83f) * stay, reach = 36f) {
        article(c, c.blue)
        drawCircle(TidiloOrange, 4f, Offset(27f, -10f))
    }
}

private val sitePhoto = Photo(-38f, -28f, 76f, 44f, 6f)

private fun DrawScope.feedDialog(t: Float, c: SceneColors) {
    box(c.sheet, -67f, -58f, 134f, 110f, 18f)
    words(c.ink, -54f, -44f, 48f, 7f)
    outline(c.accent, -54f, -26f, 108f, 34f, 9f)
    val typed = 82 * ease(t, 0.38f, 0.5f)
    if (typed > 0f) box(c.mute, -42f, -12.5f, typed, 7f, minOf(3.5f, typed / 2))
    words(c.accent, 14f, 18f, 44f, 24f)
    words(c.onAccent, 26f, 27.5f, 20f, 5f)
}

/** A checked site leaves the list once Private content is switched off. */
internal val HidePageScene = Scene(PageScene, PAGE_SCENE_MS, 0.845f) { t, c ->
    val stay = staying(t)
    val list = ease(t, 0.62f, 0.68f) * stay
    bigPhone(c) {
        fading(1 - list) {
            box(c.bar, 95f, 46f, 190f, 50f, 14f)
            words(c.ink, 109f, 61f, 92f, 7f)
            words(c.mute, 109f, 76f, 66f, 6f)
            val off = chosen(t, 0.5f, 0.55f)
            words(c.line, 233f, 58f, 42f, 26f)
            words(c.accent, 233f, 58f, 42f, 26f, alpha = 1 - off)
            drawCircle(c.onAccent, 9f, Offset(262f, 71f), alpha = 1 - off)
            drawCircle(c.mute, 8f, Offset(lerp(262f, 246f, off), 71f), alpha = off)
            for (i in 0..3) {
                val y = 128f + i * 52
                if (i == 1) box(TidiloOrange, 95f, y - 22, 190f, 44f, 12f, alpha = 0.16f * chosen(t, 0.2f, 0.25f))
                part(116f, y) {
                    drawCircle((if (i == 1) c.violet else if (i == 2) c.green else c.blue).deep, 14f, Offset.Zero)
                    part(0f, 0f, 0.85f) { drawPath(globe, c.light, style = SceneShapes.line) }
                }
                words(c.mute, 142f, y - 4, if (i % 2 == 0) 86f else 68f, 8f)
                checkbox(268f, y, if (i == 1) chosen(t, 0.2f, 0.24f) else 0f, c)
            }
        }
        fading(list) {
            words(c.ink, 97f, 48f, 74f, 9f)
            val gone = ease(t, 0.77f, 0.84f)
            val up = 54 * ease(t, 0.86f, 0.93f)
            part(190f, 150f, alpha = ease(t, 0.78f, 0.83f) * (1 - ease(t, 0.86f, 0.91f)), reach = 100f) {
                outline(c.mute, -94f, -22f, 188f, 44f, 10f, SceneShapes.dashes)
            }
            for (i in 0..5) {
                if (i == 1) part(190f, 150f, lerp(1f, 0.94f, gone), 1 - gone, reach = 98f) { pageRow(c, c.violet) }
                else part(190f, 96f + i * 54 - if (i > 1) up else 0f) { pageRow(c, if (i % 2 == 0) c.blue else c.green) }
            }
        }
    }
    tap(t, 0.2f, 268f, 180f)
    tap(t, 0.5f, 254f, 71f)
    part(190f, 150f, lerp(0.5f, 1f, ease(t, 0.7f, 0.76f)), ease(t, 0.7f, 0.74f) * (1 - ease(t, 0.85f, 0.9f)), reach = 26f) {
        badge(c, 21f) { drawPath(eyeOff, OnTidiloOrange, style = SceneShapes.line) }
    }
}

private val phonePhoto = Photo(-38f, -21f, 76f, 42f, 7f)

/** A page of the library on a [phone] of 100 units. */
private fun DrawScope.phonePage(c: SceneColors, tint: Tint) {
    phonePhoto.draw(this, c, tint)
    words(c.mute, -36f, 28f, 60f, 5f)
}

/** A pill button around 0, 0. */
private fun DrawScope.pill(c: SceneColors, w: Float) {
    words(c.accent, -w / 2, -14f, w, 28f)
    words(c.onAccent, -w / 4, -3f, w / 2, 6f)
}

private val angleBrackets = svg("M-4-5L-9 0L-4 5M4-5L9 0L4 5M1.5-7L-1.5 7")

/** A file around 0, 0, with the Tidilo ribbon or as [html]. */
private fun DrawScope.file(c: SceneColors, html: Boolean = false) = part(0f, 0f, 1.5f) {
    drawPath(filePage, c.screen)
    drawPath(filePage, c.mute, style = SceneShapes.line)
    if (html) {
        part(-0.5f, 3f, 0.95f) { drawPath(angleBrackets, TidiloOrange, style = SceneShapes.thickLine) }
    } else {
        ribbon(-10f, -18f, 0.5f)
        words(c.mute, -9f, 8f, 18f, 4f)
    }
}

/** The library becomes a file, waits in a folder, and fills the new phone. */
internal val BackupPageScene = Scene(PageScene, PAGE_SCENE_MS, 0.92f) { t, c ->
    val stay = staying(t)
    part(74f, 160f) {
        phone(112f, 226f, c.mute, c)
        part(0f, -68f) { phonePage(c, c.blue) }
        part(0f, 6f) { phonePage(c, c.green) }
        part(0f, 82f, 1 - 0.06f * bump(t, 0.17f, 0.22f)) { pill(c, 84f) }
    }
    part(306f, 160f) {
        phone(120f, 240f, c.phone, c)
        part(0f, 88f, 1 - 0.06f * bump(t, 0.72f, 0.77f)) { pill(c, 90f) }
        part(0f, -72f, lerp(0.6f, 1f, ease(t, 0.83f, 0.88f)), ease(t, 0.83f, 0.87f) * stay, reach = 48f) { phonePage(c, c.blue) }
        part(0f, 6f, lerp(0.6f, 1f, ease(t, 0.86f, 0.91f)), ease(t, 0.86f, 0.9f) * stay, reach = 48f) { phonePage(c, c.green) }
    }

    val placed = ease(t, 0.42f, 0.58f)
    val taken = ease(t, 0.76f, 0.84f)
    part(190f, 128f, 1.35f + 0.06f * bump(t, 0.56f, 0.64f)) {
        folder(c, c.blue) {
            if (t in 0.5f..0.76f) part(0f, lerp(-28f, -13f, ramp(t, 0.5f, 0.58f)), 0.74f) { file(c) }
        }
    }
    if (t < 0.5f) {
        part(lerp(74f, 190f, ease(t, 0.36f, 0.5f)), lerp(120f, 90f, ease(t, 0.36f, 0.5f)) - 34 * arc(ease(t, 0.36f, 0.5f)),
            lerp(0.4f, 1f, ease(t, 0.22f, 0.32f)), ramp(t, 0.21f, 0.25f), reach = 36f) { file(c) }
    } else if (t > 0.76f) {
        part(lerp(190f, 306f, taken), lerp(110f, 130f, taken) - 44 * arc(taken), lerp(1f, 0.6f, taken),
            1 - ramp(t, 0.82f, 0.85f), reach = 36f) { file(c) }
    }
    part(190f, 134f, alpha = ease(placed, 0.8f, 1f) * (1 - ease(t, 0.64f, 0.7f)), reach = 60f) {
        outline(TidiloOrange, -44f, -44f, 88f, 82f, 16f)
    }
    tap(t, 0.19f, 74f, 242f)
    tap(t, 0.5f, 190f, 150f)
    tap(t, 0.74f, 306f, 248f)
    part(350f, 52f, lerp(0.5f, 1.4f, ease(t, 0.89f, 0.93f)), ease(t, 0.89f, 0.92f) * stay, reach = 16f) {
        badge(c, 12f) { check(OnTidiloOrange) }
    }
}

/** The bookmarks of a browser leave as a file and become pages and a collection in Tidilo. */
internal val BrowserPageScene = Scene(PageScene, PAGE_SCENE_MS, 0.92f) { t, c ->
    val stay = staying(t)
    part(94f, 150f) {
        part(0f, 0f, 2.2f) { site(68f, 98f, c) }
        for (i in 0..3) {
            val listed = 1 + 0.25f * bump(t, 0.04f + i * 0.03f, 0.12f + i * 0.03f)
            part(-52f, -54f + i * 38, 2f * listed) { drawPath(SceneShapes.star, TidiloOrange) }
            words(c.line, -32f, -58f + i * 38, if (i % 2 == 0) 90f else 66f, 9f)
        }
    }
    part(292f, 164f) { phone(136f, 262f, c.phone, c) }
    val added = ease(t, 0.8f, 0.86f) * stay
    part(292f, 72f, 1 + 0.08f * bump(t, 0.56f, 0.64f)) { tidiloIcon(48f) }
    fading(1 - added) {
        outline(c.mute, 240f, 112f, 104f, 100f, 14f, SceneShapes.dashes)
        part(292f, 262f, 1 - 0.06f * bump(t, 0.75f, 0.8f), 0.4f + 0.6f * ease(t, 0.58f, 0.66f), reach = 60f) { pill(c, 100f) }
    }
    part(292f, 136f, lerp(0.6f, 1f, ease(t, 0.81f, 0.86f)), added, reach = 60f) {
        box(c.bar, -54f, -26f, 108f, 58f, 12f)
        part(-22f, 5f, 0.8f) { folder(c, c.violet) {} }
        words(c.mute, 8f, -4f, 36f, 6f)
        words(c.mute, 8f, 9f, 24f, 6f)
    }
    for (i in 0..1) part(292f, 192f + i * 50, lerp(0.6f, 1f, ease(t, 0.84f + i * 0.03f, 0.89f + i * 0.03f)),
        ease(t, 0.84f + i * 0.03f, 0.88f + i * 0.03f) * stay, reach = 60f) {
        part(0f, 0f, 1.93f) { article(c, if (i == 0) c.blue else c.green) }
    }

    val moved = ease(t, 0.38f, 0.56f)
    part(lerp(160f, 292f, moved), lerp(222f, 162f, moved) - 40 * arc(moved),
        lerp(0.4f, 1.15f, ease(t, 0.18f, 0.28f)), ramp(t, 0.17f, 0.21f) * (1 - ramp(t, 0.79f, 0.82f)), reach = 36f) { file(c, html = true) }
    tap(t, 0.5f, 292f, 172f)
    tap(t, 0.775f, 292f, 262f)
    part(346f, 48f, lerp(0.5f, 1.4f, ease(t, 0.89f, 0.93f)), ease(t, 0.89f, 0.92f) * stay, reach = 16f) {
        badge(c, 12f) { check(OnTidiloOrange) }
    }
}

private val taggedPhoto = Photo(-88f, -23f, 46f, 46f, 7f)

/** A saved page as a row around 0, 0. Its tags appear with [first] and [second]. */
private fun DrawScope.taggedPage(c: SceneColors, tint: Tint, first: Float = 0f, second: Float = 0f) {
    box(c.bar, -95f, -30f, 190f, 60f, 11f)
    taggedPhoto.draw(this, c, tint)
    words(c.mute, -33f, -19f, 114f, 6f)
    words(c.mute, -33f, -7f, 76f, 6f)
    part(-6f, 14f, 0.62f * lerp(0.5f, 1f, first), first) { tag(88f, c, c.green) }
    part(55f, 14f, 0.62f * lerp(0.5f, 1f, second), second) { tag(100f, c, c.violet) }
}

/** The model is downloaded, a new page gets its tags by itself, and after a tap on Start the saved ones get theirs. */
internal val KeywordsPageScene = Scene(PageScene, PAGE_SCENE_MS, 0.93f) { t, c ->
    val pages = ease(t, 0.31f, 0.36f)
    val start = ease(t, 0.64f, 0.69f)
    val stay = staying(t)
    bigPhone(c) {
        fading(1 - pages * stay) {
            words(c.ink, 97f, 50f, 96f, 9f)
            box(c.bar, 95f, 76f, 190f, 112f, 16f)
            drawCircle(c.accent, 17f, Offset(124f, 106f))
            part(124f, 106f, 1.25f) { drawPath(hash, c.onAccent, style = SceneShapes.line) }
            words(c.ink, 152f, 97f, 92f, 8f)
            words(c.mute, 152f, 112f, 116f, 6f)
            val loading = chosen(t, 0.11f, 0.14f)
            part(190f, 158f, 1 - 0.05f * bump(t, 0.08f, 0.12f), 1 - loading, reach = 90f) { pill(c, 162f) }
            words(c.line, 109f, 144f, 162f, 9f, loading)
            val loaded = 162 * chosen(t, 0.13f, 0.25f)
            if (loaded > 0f) box(TidiloOrange, 109f, 144f, loaded, 9f, minOf(4.5f, loaded / 2))
            words(c.mute, 109f, 166f, 70f, 7f, loading)
            box(c.bar, 95f, 200f, 190f, 50f, 14f)
            words(c.mute, 109f, 214f, 90f, 7f)
            words(c.mute, 109f, 229f, 60f, 6f)
        }
        fading(pages * (1 - start)) {
            words(c.ink, 97f, 50f, 84f, 9f)
            val down = ease(t, 0.38f, 0.45f)
            for (i in 0..2) part(190f, lerp(106f, 178f, down) + i * 66) { taggedPage(c, if (i == 1) c.violet else c.green) }
            part(190f, lerp(70f, 106f, down), alpha = down, reach = 100f) { taggedPage(c, c.blue, ease(t, 0.51f, 0.55f), ease(t, 0.55f, 0.59f)) }
            outline(TidiloOrange, 91.5f, 72.5f, 197f, 67f, 14f, ease(t, 0.45f, 0.49f))
        }
        fading(start * stay) {
            box(c.panel, 95f, 44f, 190f, 70f, 16f)
            words(c.ink, 109f, 58f, 120f, 8f)
            words(c.mute, 109f, 73f, 84f, 6f)
            part(239f, 94f, 0.85f * (1 - 0.08f * bump(t, 0.74f, 0.78f))) { pill(c, 80f) }
            for (i in 0..2) {
                val at = 0.79f + i * 0.045f
                part(190f, 156f + i * 66) {
                    taggedPage(c, if (i == 0) c.green else if (i == 1) c.violet else c.blue, ease(t, at, at + 0.03f), ease(t, at + 0.02f, at + 0.05f))
                }
            }
        }
    }
    tap(t, 0.1f, 190f, 158f)
    part(284f, 84f, lerp(0.5f, 1.2f, ease(t, 0.25f, 0.29f)), ease(t, 0.25f, 0.28f) * (1 - pages), reach = 16f) { badge(c, 12f) { check(OnTidiloOrange) } }
    tap(t, 0.76f, 239f, 94f)
}

private val articlePhoto = Photo(95f, 44f, 190f, 82f, 12f)
private val articleText = floatArrayOf(190f, 172f, 190f, 150f, 184f, 190f, 120f)

/** AICore is chosen, a long page is read, and its summary and tags are applied. */
internal val AiPageScene = Scene(PageScene, PAGE_SCENE_MS, 0.86f) { t, c ->
    val stay = staying(t)
    val detail = ease(t, 0.29f, 0.35f) * stay
    val result = ease(t, 0.64f, 0.7f) * stay
    bigPhone(c) {
        fading(1 - detail) {
            words(c.ink, 97f, 50f, 84f, 9f)
            for (i in 0..1) {
                val y = 98f + i * 64
                box(c.bar, 95f, y - 26, 190f, 54f, 14f)
                drawCircle(c.mute, 9f, Offset(118f, y + 1), style = SceneShapes.line)
                words(c.mute, 140f, y - 3, if (i == 0) 74f else 52f, 8f)
            }
            part(262f, 99f, 0.7f) { drawPath(sparkles, c.accent) }
            part(118f, 99f, lerp(0.4f, 1f, chosen(t, 0.2f, 0.25f)), chosen(t, 0.2f, 0.23f), reach = 14f) {
                drawCircle(TidiloOrange, 9f, Offset.Zero, style = SceneShapes.thickLine)
                drawCircle(TidiloOrange, 5f, Offset.Zero)
            }
            outline(TidiloOrange, 95f, 72f, 190f, 54f, 14f, chosen(t, 0.2f, 0.25f))
        }
        fading(detail) {
            articlePhoto.draw(this, c, c.blue)
            fading(1 - result) {
                for (i in articleText.indices) words(c.mute, 95f, 142f + i * 19, articleText[i], 8f)
                part(190f, lerp(146f, 262f, ease(t, 0.5f, 0.63f)), alpha = ramp(t, 0.5f, 0.53f) * (1 - ramp(t, 0.62f, 0.65f)), reach = 104f) {
                    box(TidiloOrange, -101f, -14f, 202f, 28f, 7f, alpha = 0.18f)
                    drawLine(TidiloOrange, Offset(-101f, 14f), Offset(101f, 14f), 3f)
                }
                part(262f, 278f, 1 - 0.1f * bump(t, 0.44f, 0.49f)) {
                    drawCircle(TidiloOrange, 24f, Offset.Zero)
                    part(-1f, 1f, 0.8f) { drawPath(sparkles, OnTidiloOrange) }
                }
            }
            fading(result) {
                box(c.bar, 95f, 138f, 190f, 58f, 14f)
                words(c.blue.deep, 109f, 153f, 126f, 8f)
                words(c.blue.deep, 109f, 172f, 92f, 8f)
                checkbox(262f, 167f, ease(t, 0.72f, 0.76f), c)
                chip(95f, 72f, c.green, ease(t, 0.76f, 0.8f), c)
                chip(177f, 82f, c.violet, ease(t, 0.79f, 0.83f), c)
                part(190f, 266f, 1 - 0.05f * bump(t, 0.86f, 0.91f)) { pill(c, 190f) }
            }
        }
    }
    tap(t, 0.21f, 118f, 99f)
    tap(t, 0.46f, 262f, 278f)
    tap(t, 0.88f, 190f, 266f)
}

/** A keyword that turns orange once it is chosen. */
private fun DrawScope.chip(x: Float, w: Float, tint: Tint, picked: Float, c: SceneColors) {
    words(tint.light, x, 208f, w, 28f)
    part(x + 16, 222f, lerp(0.4f, 0.8f, picked), picked, reach = 12f) { check(c.ink) }
    words(c.ink, x + 28, 219f, w - 42, 6f, alpha = 0.7f)
    outline(TidiloOrange, x, 208f, w, 28f, 14f, picked)
}

private fun DrawScope.outline(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float, alpha: Float) {
    if (alpha > 0f) outline(color.copy(alpha = alpha), x, y, w, h, r)
}
