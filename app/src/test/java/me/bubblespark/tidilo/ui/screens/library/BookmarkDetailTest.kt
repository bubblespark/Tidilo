package me.bubblespark.tidilo.ui.screens.library

import me.bubblespark.tidilo.data.cache.MediaColorPalette
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import me.bubblespark.tidilo.ui.theme.BackgroundDark
import me.bubblespark.tidilo.ui.theme.BackgroundLight
import me.bubblespark.tidilo.ui.theme.ModernDarkColorScheme
import me.bubblespark.tidilo.ui.theme.ModernLightColorScheme
import me.bubblespark.tidilo.ui.theme.OnSurfaceDark
import me.bubblespark.tidilo.ui.theme.OnSurfaceLight
import me.bubblespark.tidilo.ui.theme.OnSurfaceVariantDark
import me.bubblespark.tidilo.ui.theme.OnSurfaceVariantLight
import me.bubblespark.tidilo.ui.theme.contrastRatio
import me.bubblespark.tidilo.ui.theme.themeCases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkDetailTest {

    @Test
    fun testBookmarkTagDeserializationPreservesTags() {
        val json = """
            [
              {
                "id": "test-tag-preservation",
                "title": "Jetpack Compose Best Practices",
                "url": "https://developer.android.com/compose",
                "description": "Modern declarative UI toolkit",
                "tag": {
                  "category": "Article",
                  "subcategory": "Tech",
                  "entities": ["Compose", "Kotlin", "Android"]
                },
                "note": "Check out layout guides"
              }
            ]
        """.trimIndent()

        val parsedList = me.bubblespark.tidilo.data.BookmarkRepository.parseBookmarks(json)
        assertEquals(1, parsedList.size)
        val parsed = parsedList[0]

        // Verify category and tags are restored correctly without becoming 'None'
        assertEquals("Article", parsed.tag.category)
        assertEquals("Tech", parsed.tag.subcategory)
        assertEquals(listOf("Compose", "Kotlin", "Android"), parsed.tag.entities)
        assertEquals("Check out layout guides", parsed.note)
    }

    @Test
    fun testMissingTagLegacyBookmarkRepairsToDefaultFallback() {
        // Simulate historical bug (JSON missing tag field)
        val corruptedJson = """
            [
              {
                "id": "user-added-1",
                "title": "Zenn Tech Article",
                "url": "https://zenn.dev/sample-user/articles/123",
                "description": "Zenn article...",
                "createdAt": 2000,
                "updatedAt": 2000,
                "note": ""
              }
            ]
        """.trimIndent()

        val repaired = me.bubblespark.tidilo.data.BookmarkRepository.parseBookmarks(corruptedJson)

        assertEquals(1, repaired.size)
        val item = repaired[0]
        assertEquals("Article", item.tag.category)
        assertEquals("Tech", item.tag.subcategory)
        assertEquals(listOf("Web"), item.tag.entities)
    }

    @Test
    fun testCompareEntityNamesSorting() {
        val list = listOf("日本語", "Apple", "zebra", "Banana", "テスト")
        val sorted = list.sortedWith { a, b -> compareEntityNames(a, b) }

        // English / ASCII words should precede Japanese, and be sorted alphabetically ignoring case
        assertEquals(listOf("Apple", "Banana", "zebra", "テスト", "日本語"), sorted)
    }

    @Test
    fun testBookmarkItemOgImageDerivationForDetailScreen() {
        val withOg = BookmarkItem(
            id = "test-detail-og",
            title = "Article with OG Image",
            url = "https://example.com/article",
            description = "Description",
            tag = Tag.create("Article", "Tech", listOf("Android")),
            ogImageUrl = "https://example.com/images/og-preview.png"
        )
        val filename = requireNotNull(withOg.ogImageFilename)
        assertTrue(filename.isNotBlank())

        val withoutOg = BookmarkItem(
            id = "test-detail-no-og",
            title = "Article without OG Image",
            url = "https://example.com/article",
            description = "Description",
            tag = Tag.create("Article", "Tech", listOf("Android")),
            ogImageUrl = null
        )
        org.junit.Assert.assertNull(withoutOg.ogImageFilename)

        val withBlankOg = BookmarkItem(
            id = "test-detail-blank-og",
            title = "Article with Blank OG Image",
            url = "https://example.com/article",
            description = "Description",
            tag = Tag.create("Article", "Tech", listOf("Android")),
            ogImageUrl = "   "
        )
        org.junit.Assert.assertNull(withBlankOg.ogImageFilename)
    }

    @Test
    fun testBookmarkDetailAspectRatioCalculation() {
        // Normal 1200x630 og:image aspect ratio (~1.904)
        val normalRatio = me.bubblespark.tidilo.ui.components.calculateOgAspectRatio(1200, 630)
        assertTrue(normalRatio > 1.9f && normalRatio < 1.91f)

        // Square 1:1 image
        val squareRatio = me.bubblespark.tidilo.ui.components.calculateOgAspectRatio(600, 600)
        assertEquals(1.0f, squareRatio, 0.001f)

        // Tall portrait image
        val portraitRatio = me.bubblespark.tidilo.ui.components.calculateOgAspectRatio(600, 1200)
        assertEquals(0.5f, portraitRatio, 0.001f)

        // Invalid height fallback
        val zeroHeightRatio = me.bubblespark.tidilo.ui.components.calculateOgAspectRatio(100, 0)
        assertEquals(me.bubblespark.tidilo.ui.components.DEFAULT_OG_ASPECT_RATIO, zeroHeightRatio, 0.001f)
    }

    @Test
    fun testOgImageStateFailedLoadShowsDomainWatermarkFallback() {
        // When on-demand fetch fails (returning null), resolved MUST be true so DomainWatermark fallback appears
        val state = me.bubblespark.tidilo.ui.components.resolvedOgImageState(null)

        assertNull("Failed fetch should produce null bitmap", state.bitmap)
        assertTrue("State must be resolved after failure to prevent hiding watermark", state.resolved)
        assertTrue("Watermark fallback must be active after fetch failure", state.shouldShowFallback)
    }

    @Test
    fun testOgImageStateSuccessfulImageSuppressesWatermarkFallback() {
        // When image load succeeds, resolved is true and DomainWatermark fallback must NOT be shown
        val dummy = DummyImageBitmap()
        val state = me.bubblespark.tidilo.ui.components.resolvedOgImageState(dummy)

        assertNotNull("Successful fetch must produce non-null bitmap", state.bitmap)
        assertEquals(dummy, state.bitmap)
        assertTrue("State must be marked resolved", state.resolved)
        assertFalse("Watermark fallback must not be active when image is present", state.shouldShowFallback)
    }

    @Test
    fun testOgImageStatePendingLoadHidesWatermarkDuringFetch() {
        // While fetching an existing OG URL, resolved is false to prevent premature watermark flicker
        val state = me.bubblespark.tidilo.ui.components.initialOgImageState(cached = null, ogFilename = "og_preview.webp")

        assertNull("No bitmap yet while pending", state.bitmap)
        assertFalse("Pending state must not be resolved yet", state.resolved)
        assertFalse("Watermark fallback must not appear while fetch is in progress", state.shouldShowFallback)
    }

    @Test
    fun testOgImageStateNoOgUrlResolvesImmediatelyWithFallback() {
        // Bookmark without an OG image has no file to fetch, so it is resolved immediately with watermark fallback
        val state = me.bubblespark.tidilo.ui.components.initialOgImageState(cached = null, ogFilename = null)

        assertNull("No bitmap available", state.bitmap)
        assertTrue("State must be immediately resolved when no OG file exists", state.resolved)
        assertTrue("DomainWatermark must be shown immediately", state.shouldShowFallback)
    }

    @Test
    fun testOgImageStateCachedHitResolvesImmediatelyWithImage() {
        // When image is already in memory cache, it is immediately resolved without showing fallback
        val dummy = DummyImageBitmap()
        val state = me.bubblespark.tidilo.ui.components.initialOgImageState(cached = dummy, ogFilename = "og_preview.webp")

        assertNotNull("Cached bitmap must be preserved", state.bitmap)
        assertEquals(dummy, state.bitmap)
        assertTrue("State must be immediately resolved when cache hit occurs", state.resolved)
        assertFalse("DomainWatermark must not be shown on cache hit", state.shouldShowFallback)
    }

    @Test
    fun testDetailHeroPaletteExtractsDistinctTopAndBottomEdgeColors() {
        val width = 20
        val height = 20
        val pixels = IntArray(width * height)
        val topAmber = (0xFF shl 24) or (245 shl 16) or (170 shl 8) or 20
        val bottomCyan = (0xFF shl 24) or (20 shl 16) or (190 shl 8) or 240
        for (y in 0 until height) {
            val color = if (y < height / 2) topAmber else bottomCyan
            for (x in 0 until width) {
                pixels[y * width + x] = color
            }
        }

        val palette = MediaColorPalette.extractDetailHeroPaletteFromPixels(pixels, width, height, "example.com")

        assertTrue("Top edge color should be warm amber (red > blue)", palette.topEdgeColor.red > palette.topEdgeColor.blue + 0.3f)
        assertTrue("Bottom edge color should be cool cyan (blue > red)", palette.bottomEdgeColor.blue > palette.bottomEdgeColor.red + 0.3f)
        assertTrue("Accent color should be opaque", palette.accentColor.alpha > 0.9f)
    }

    @Test
    fun testDetailHeroPaletteCalibratesExtremeWhiteAndBlackEdgesForThemeLegibility() {
        val width = 16
        val height = 16
        val pixels = IntArray(width * height)
        val pureWhite = (0xFF shl 24) or 0xFFFFFF
        val pureBlack = (0xFF shl 24) or 0x000000
        for (y in 0 until height) {
            val color = if (y < height / 2) pureWhite else pureBlack
            for (x in 0 until width) {
                pixels[y * width + x] = color
            }
        }

        val rawPalette = MediaColorPalette.extractDetailHeroPaletteFromPixels(pixels, width, height, "example.com")
        val darkTop = calibrateDetailEdgeColor(rawPalette.topEdgeColor, isDark = true, isTopEdge = true)
        val darkBottom = calibrateDetailEdgeColor(rawPalette.bottomEdgeColor, isDark = true, isTopEdge = false)
        val lightBottom = calibrateDetailEdgeColor(rawPalette.bottomEdgeColor, isDark = false, isTopEdge = false)

        // In dark mode, a pure white top edge must be darkened so white status bar icons remain legible
        val darkTopBrightness = (darkTop.red + darkTop.green + darkTop.blue) / 3f
        assertTrue("Dark-mode top edge should cap extreme white brightness: $darkTopBrightness", darkTopBrightness <= 0.45f)

        // In dark mode, a pure black bottom edge remains dark and valid
        val darkBottomBrightness = (darkBottom.red + darkBottom.green + darkBottom.blue) / 3f
        assertTrue("Dark-mode bottom edge stays dark: $darkBottomBrightness", darkBottomBrightness <= 0.35f)

        // In light mode, a pure black bottom edge must be lightened so dark text over the gradient extension remains legible
        val lightBottomBrightness = (lightBottom.red + lightBottom.green + lightBottom.blue) / 3f
        assertTrue("Light-mode bottom edge should lift extreme black brightness: $lightBottomBrightness", lightBottomBrightness >= 0.65f)

        // Saturated and extreme colors: verify calibrated edge luminance and WCAG 4.5:1 contrast ratio
        // across both top-edge (onSurface) and bottom-edge (onSurfaceVariant) paths using the exact
        // Default and Modern theme foreground/canvas pairs supplied by rememberDetailHeroPalette.
        val sampleEdges = listOf(
            Color(0f, 1f, 0f, 1f), // pure green
            Color(1f, 0f, 0f, 1f), // pure red
            Color(1f, 1f, 0f, 1f), // pure yellow
            Color(0f, 0f, 1f, 1f), // pure blue
            Color(1f, 1f, 1f, 1f), // pure white
            Color(0f, 0f, 0f, 1f)  // pure black
        )

        data class ThemeContrastSpec(
            val name: String,
            val isDark: Boolean,
            val isTopEdge: Boolean,
            val foreground: Color,
            val background: Color
        )

        val specs = listOf(
            // Default Dark
            ThemeContrastSpec("DefaultDark-Top", isDark = true, isTopEdge = true, foreground = OnSurfaceDark, background = BackgroundDark),
            ThemeContrastSpec("DefaultDark-Bottom", isDark = true, isTopEdge = false, foreground = OnSurfaceVariantDark, background = BackgroundDark),
            // Modern Dark
            ThemeContrastSpec("ModernDark-Top", isDark = true, isTopEdge = true, foreground = ModernDarkColorScheme.onSurface, background = ModernDarkColorScheme.background),
            ThemeContrastSpec("ModernDark-Bottom", isDark = true, isTopEdge = false, foreground = ModernDarkColorScheme.onSurfaceVariant, background = ModernDarkColorScheme.background),
            // Default Light
            ThemeContrastSpec("DefaultLight-Top", isDark = false, isTopEdge = true, foreground = OnSurfaceLight, background = BackgroundLight),
            ThemeContrastSpec("DefaultLight-Bottom", isDark = false, isTopEdge = false, foreground = OnSurfaceVariantLight, background = BackgroundLight),
            // Modern Light
            ThemeContrastSpec("ModernLight-Top", isDark = false, isTopEdge = true, foreground = ModernLightColorScheme.onSurface, background = ModernLightColorScheme.background),
            ThemeContrastSpec("ModernLight-Bottom", isDark = false, isTopEdge = false, foreground = ModernLightColorScheme.onSurfaceVariant, background = ModernLightColorScheme.background)
        )

        for (edge in sampleEdges) {
            for (spec in specs) {
                val calibrated = calibrateDetailEdgeColor(
                    color = edge,
                    isDark = spec.isDark,
                    isTopEdge = spec.isTopEdge,
                    foregroundColor = spec.foreground,
                    backgroundColor = spec.background
                )
                val directContrast = detailContrastRatio(spec.foreground, calibrated)
                val compositedContrast = detailContrastRatio(
                    spec.foreground,
                    calibrated.copy(alpha = 0.45f).compositeOver(spec.background)
                )
                assertTrue(
                    "${spec.name} direct contrast must be >= 4.5:1 (was $directContrast for edge=$edge, fg=${spec.foreground}, lum=${calibrated.luminance()})",
                    directContrast >= 4.5f
                )
                assertTrue(
                    "${spec.name} composited contrast must be >= 4.5:1 (was $compositedContrast for edge=$edge, fg=${spec.foreground}, bg=${spec.background})",
                    compositedContrast >= 4.5f
                )
            }
        }
    }

    @Test
    fun testFormatClassificationBreadcrumbAllCombinations() {
        // 1. Category + Subcategory + Private
        assertEquals(
            "Article > Entertainment - Private",
            formatClassificationBreadcrumb("Article", "Entertainment", isPrivate = true)
        )

        // 2. Category + Subcategory (not Private)
        assertEquals(
            "Article > Entertainment",
            formatClassificationBreadcrumb("Article", "Entertainment", isPrivate = false)
        )

        // 3. Category only + Private
        assertEquals(
            "Article - Private",
            formatClassificationBreadcrumb("Article", "", isPrivate = true)
        )

        // 4. Category only (not Private)
        assertEquals(
            "Article",
            formatClassificationBreadcrumb("Article", "  ", isPrivate = false)
        )

        // 5. Subcategory only + Private
        assertEquals(
            "Entertainment - Private",
            formatClassificationBreadcrumb("", "Entertainment", isPrivate = true)
        )

        // 6. Subcategory only (not Private)
        assertEquals(
            "Entertainment",
            formatClassificationBreadcrumb("  ", "Entertainment", isPrivate = false)
        )

        // 7. No Category, no Subcategory, Private = true
        assertEquals(
            "Private",
            formatClassificationBreadcrumb("", "", isPrivate = true)
        )

        // 8. No Category, no Subcategory, Private = false -> null (omitted)
        assertNull(
            formatClassificationBreadcrumb("", "   ", isPrivate = false)
        )
    }

    @Test
    fun testAmbientLightCenterCalculationWithBanner() {
        val containerWidth = 1080f
        val statusBarTopPx = 100f
        val maxBannerHeightPx = 600f
        val aspectRatio = 2.0f // bannerHeight = 1080 / 2 = 540f (< 600f)

        // Center X is middle of container, center Y is statusBarTop + bannerHeight / 2
        val center = calculateAmbientLightCenter(
            bannerAspectRatio = aspectRatio,
            statusBarTopPx = statusBarTopPx,
            containerWidth = containerWidth,
            maxBannerHeightPx = maxBannerHeightPx
        )
        assertEquals(540f, center.x, 0.001f)
        assertEquals(370f, center.y, 0.001f)
    }

    @Test
    fun testAmbientLightCenterCalculationWithMaxBannerHeightCap() {
        val containerWidth = 1080f
        val statusBarTopPx = 100f
        val maxBannerHeightPx = 600f
        val aspectRatio = 1.0f // uncapped 1080f capped at 600f

        val center = calculateAmbientLightCenter(
            bannerAspectRatio = aspectRatio,
            statusBarTopPx = statusBarTopPx,
            containerWidth = containerWidth,
            maxBannerHeightPx = maxBannerHeightPx
        )
        // bannerHeight = 600f -> center Y = 100f + 300f = 400f
        assertEquals(540f, center.x, 0.001f)
        assertEquals(400f, center.y, 0.001f)
    }

    @Test
    fun testAmbientLightCenterCalculationFallbackWithoutBanner() {
        val containerWidth = 1080f
        val statusBarTopPx = 100f

        // The fallback light originates at top right (width, 0)
        val center = calculateAmbientLightCenter(
            bannerAspectRatio = null,
            statusBarTopPx = statusBarTopPx,
            containerWidth = containerWidth,
            maxBannerHeightPx = 600f
        )
        assertEquals(1080f, center.x, 0.001f)
        assertEquals(0f, center.y, 0.001f)
    }

    @Test
    fun testDetailCollectionSheetPhaseTransitionsAndRestoration() {
        // Normal transition from OPENING_CREATOR -> CREATING when membership sheet closes
        assertEquals(
            DetailCollectionSheetPhase.CREATING,
            DetailCollectionSheetPhase.OPENING_CREATOR.onMembershipClosed(cancelCreatorTransition = false)
        )
        // Cancelled transition (e.g. Back pressed during OPENING_CREATOR) returns to SELECTING
        assertEquals(
            DetailCollectionSheetPhase.SELECTING,
            DetailCollectionSheetPhase.OPENING_CREATOR.onMembershipClosed(cancelCreatorTransition = true)
        )
        // Normal dismissal from SELECTING closes the workflow
        assertEquals(
            DetailCollectionSheetPhase.CLOSED,
            DetailCollectionSheetPhase.SELECTING.onMembershipClosed(cancelCreatorTransition = false)
        )

        // State restoration settlement for mid-animation phases
        assertEquals(
            DetailCollectionSheetPhase.CREATING,
            DetailCollectionSheetPhase.OPENING_CREATOR.settleRestored(cancelCreatorTransition = false)
        )
        assertEquals(
            DetailCollectionSheetPhase.SELECTING,
            DetailCollectionSheetPhase.OPENING_CREATOR.settleRestored(cancelCreatorTransition = true)
        )
        assertEquals(
            DetailCollectionSheetPhase.SELECTING,
            DetailCollectionSheetPhase.RETURNING_TO_SELECTION.settleRestored(cancelCreatorTransition = false)
        )
        assertEquals(
            DetailCollectionSheetPhase.SELECTING,
            DetailCollectionSheetPhase.SELECTING.settleRestored(cancelCreatorTransition = false)
        )
        assertEquals(
            DetailCollectionSheetPhase.CREATING,
            DetailCollectionSheetPhase.CREATING.settleRestored(cancelCreatorTransition = false)
        )
        assertEquals(
            DetailCollectionSheetPhase.CLOSED,
            DetailCollectionSheetPhase.CLOSED.settleRestored(cancelCreatorTransition = false)
        )
    }

    @Test
    fun testResolveDetailCollectionSheetRestorationFirstFrameAndSaver() {
        // OPENING_CREATOR (cancel = false) must resolve synchronously to CREATING on the first restored frame
        val creating = resolveDetailCollectionSheetRestoration(
            phase = DetailCollectionSheetPhase.OPENING_CREATOR,
            cancelCreatorTransition = false,
            membershipSheetInstanceId = 2,
            restoredPhaseSettled = false
        )
        assertEquals(DetailCollectionSheetPhase.CREATING, creating.activePhase)
        assertEquals(2, creating.activeMembershipSheetInstanceId)
        assertTrue(creating.phaseChanged)

        // OPENING_CREATOR (cancel = true) must resolve synchronously to SELECTING with +1 instance ID on frame 1
        val cancelledSelecting = resolveDetailCollectionSheetRestoration(
            phase = DetailCollectionSheetPhase.OPENING_CREATOR,
            cancelCreatorTransition = true,
            membershipSheetInstanceId = 2,
            restoredPhaseSettled = false
        )
        assertEquals(DetailCollectionSheetPhase.SELECTING, cancelledSelecting.activePhase)
        assertEquals(3, cancelledSelecting.activeMembershipSheetInstanceId)
        assertTrue(cancelledSelecting.phaseChanged)

        // RETURNING_TO_SELECTION must resolve synchronously to SELECTING without bumping instance ID further
        val returning = resolveDetailCollectionSheetRestoration(
            phase = DetailCollectionSheetPhase.RETURNING_TO_SELECTION,
            cancelCreatorTransition = false,
            membershipSheetInstanceId = 4,
            restoredPhaseSettled = false
        )
        assertEquals(DetailCollectionSheetPhase.SELECTING, returning.activePhase)
        assertEquals(4, returning.activeMembershipSheetInstanceId)
        assertTrue(returning.phaseChanged)

        // Once settled, later compositions observe the live state unchanged
        val postSettle = resolveDetailCollectionSheetRestoration(
            phase = DetailCollectionSheetPhase.OPENING_CREATOR,
            cancelCreatorTransition = true,
            membershipSheetInstanceId = 3,
            restoredPhaseSettled = true
        )
        assertEquals(DetailCollectionSheetPhase.OPENING_CREATOR, postSettle.activePhase)
        assertEquals(3, postSettle.activeMembershipSheetInstanceId)
        assertFalse(postSettle.phaseChanged)

        // Saver roundtrip preserves all sequential-sheet fields and resets restoredPhaseSettled to false
        val original = DetailCollectionSheetState(
            phase = DetailCollectionSheetPhase.OPENING_CREATOR,
            membershipSessionId = "mem-1",
            membershipSheetInstanceId = 5,
            creatorSessionId = "cre-1",
            focusedCollectionId = "col-1",
            cancelCreatorTransition = true
        ).apply { restoredPhaseSettled = true }
        val scope = androidx.compose.runtime.saveable.SaverScope { true }
        val saved = with(DetailCollectionSheetState.Saver) { scope.save(original) }
        val restored = DetailCollectionSheetState.Saver.restore(requireNotNull(saved))
        assertNotNull(restored)
        assertEquals(DetailCollectionSheetPhase.OPENING_CREATOR, restored!!.phase)
        assertEquals("mem-1", restored.membershipSessionId)
        assertEquals(5, restored.membershipSheetInstanceId)
        assertEquals("cre-1", restored.creatorSessionId)
        assertEquals("col-1", restored.focusedCollectionId)
        assertTrue(restored.cancelCreatorTransition)
        assertFalse(restored.restoredPhaseSettled)
    }

    @Test
    fun detailLightKeepsTextReadable() {
        val accents = (0 until 360 step 15).flatMap { hue ->
            listOf(0.2f, 0.4f, 0.6f, 0.8f, 1f).flatMap { saturation ->
                listOf(0.2f, 0.5f, 0.75f, 1f).map { value ->
                    MediaColorPalette.ensureDarkThemeLegibility(Color.hsv(hue.toFloat(), saturation, value))
                }
            }
        } + MediaColorPalette.PLATINUM_WHITE + MediaColorPalette.SLATE_GRAY
        for (theme in themeCases) for (showFallback in listOf(false, true)) with(theme) {
            for (accent in accents) {
                val color = style.resolveColor(scheme, accent)
                val behind = color.copy(alpha = detailDownwashAlpha(dark, showFallback))
                    .compositeOver(color.copy(alpha = detailBloomAlpha(dark, showFallback)).compositeOver(canvas))
                val text = contrastRatio(scheme.onSurfaceVariant, behind)
                val largeText = contrastRatio(scheme.primary, behind)
                val errorIcon = contrastRatio(scheme.error, behind)
                assertTrue("$theme noImage=$showFallback $accent: $text, $largeText, $errorIcon",
                    text >= 4.5f && largeText >= 3f && errorIcon >= 3f)
            }
        }
    }

    /**
     * Black and white bound every image and every page that scrolls under the buttons. The blur of the shadow does not
     * run here: 0.18 is what one shadow covers right next to the icon, measured on screenshots.
     */
    @Test
    fun floatingButtonIconIsReadableOverAnyImage() {
        for (dark in listOf(true, false)) for (behind in listOf(Color.Black, Color.White)) {
            val look = detailButtonLook(dark)
            var edge = look.tint.compositeOver(behind)
            repeat(look.shadows) { edge = look.tint.copy(alpha = 0.18f).compositeOver(edge) }
            val contrast = contrastRatio(look.icon, edge)
            assertTrue("dark=$dark over $behind has contrast $contrast", contrast >= 3f)
        }
    }
}

private class DummyImageBitmap : androidx.compose.ui.graphics.ImageBitmap {
    override val width: Int get() = 1200
    override val height: Int get() = 630
    override val hasAlpha: Boolean get() = false
    override val config: androidx.compose.ui.graphics.ImageBitmapConfig
        get() = androidx.compose.ui.graphics.ImageBitmapConfig.Argb8888
    override val colorSpace: androidx.compose.ui.graphics.colorspace.ColorSpace
        get() = throw UnsupportedOperationException("Not needed in state unit test")
    override fun readPixels(
        buffer: IntArray,
        startX: Int,
        startY: Int,
        width: Int,
        height: Int,
        bufferOffset: Int,
        stride: Int
    ) = Unit
    override fun prepareToDraw() = Unit
}
