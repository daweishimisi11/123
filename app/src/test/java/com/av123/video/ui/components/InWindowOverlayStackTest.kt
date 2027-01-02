package com.av123.video.ui.components

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class InWindowOverlayStackTest {

    @Test
    fun `OverlayZIndexAllocator emits strictly increasing finite zIndex values`() {
        val z1 = OverlayZIndexAllocator.nextZIndex(emptyList())
        val z2 = OverlayZIndexAllocator.nextZIndex(listOf(z1))
        val z3 = OverlayZIndexAllocator.nextZIndex(listOf(z1, z2))

        assertTrue(z1.isFinite() && z1 > 0f)
        assertTrue(z2.isFinite() && z2 > z1)
        assertTrue(z3.isFinite() && z3 > z2)
    }

    @Test
    fun `OverlayZIndexAllocator ignores non-finite values safely`() {
        val next = OverlayZIndexAllocator.nextZIndex(listOf(1f, Float.POSITIVE_INFINITY, Float.NaN, 2f))
        assertTrue(next.isFinite())
        assertEquals(3f, next, 0.001f)
    }

    @Test
    fun `resolveTopBackHandlerEntryId enforces LIFO and disables when locked`() {
        val sheet = OverlayStackMeta(
            id = 1L,
            zIndex = 1f,
            type = InWindowOverlayType.SHEET,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
        val dialog = OverlayStackMeta(
            id = 2L,
            zIndex = 2f,
            type = InWindowOverlayType.DIALOG,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
        val nonDismissible = OverlayStackMeta(
            id = 3L,
            zIndex = 3f,
            type = InWindowOverlayType.DIALOG,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )

        assertNull(resolveTopBackHandlerEntryId(emptyList(), isAppLocked = false))
        assertEquals(1L, resolveTopBackHandlerEntryId(listOf(sheet), isAppLocked = false))
        assertEquals(2L, resolveTopBackHandlerEntryId(listOf(sheet, dialog), isAppLocked = false))
        // Non-dismissible top entry blocks back press from falling through to lower entries
        assertNull(resolveTopBackHandlerEntryId(listOf(sheet, nonDismissible), isAppLocked = false))
        // Locked state disables all back handlers
        assertNull(resolveTopBackHandlerEntryId(listOf(sheet, dialog), isAppLocked = true))
    }

    @Test
    fun `isLayerCoveredByOverlay marks only lower layers as covered`() {
        assertFalse(isLayerCoveredByOverlay(layerIndex = 0, totalEntries = 1))
        assertTrue(isLayerCoveredByOverlay(layerIndex = 0, totalEntries = 2))
        assertFalse(isLayerCoveredByOverlay(layerIndex = 1, totalEntries = 2))
    }

    @Test
    fun `translateBoundsToHost adjusts root coordinates by host origin`() {
        val rect = IntRect(left = 100, top = 200, right = 180, bottom = 240)
        val translated = translateBoundsToHost(rect, IntOffset(20, 50))
        assertEquals(IntRect(left = 80, top = 150, right = 160, bottom = 190), translated)
    }

    @Test
    fun `calculateInWindowDropdownPosition aligns bottom and right edges when near bottom right`() {
        val hostSize = IntSize(width = 400, height = 800)
        val contentSize = IntSize(width = 160, height = 220)
        val nearBottomAnchor = IntRect(left = 300, top = 640, right = 360, bottom = 680)

        val (pos, placedAbove) = calculateInWindowDropdownPosition(
            anchorBounds = nearBottomAnchor,
            hostSize = hostSize,
            contentSize = contentSize,
            offsetPx = IntOffset.Zero,
            marginPx = 8,
            topSafePx = 24,
            bottomSafePx = 48,
            layoutDirection = LayoutDirection.Ltr
        )
        assertTrue(placedAbove)
        assertEquals(460, pos.y) // 与锚点底边齐平向上展开：680 - 220
        assertEquals(200, pos.x) // 右侧放不下时右缘对齐锚点右缘：360 - 160
    }

    @Test
    fun `calculateInWindowDropdownPosition aligns top and left edges when space is available`() {
        val hostSize = IntSize(width = 400, height = 800)
        val contentSize = IntSize(width = 160, height = 200)
        val topAnchor = IntRect(left = 40, top = 100, right = 100, bottom = 140)

        val (pos, placedAbove) = calculateInWindowDropdownPosition(
            anchorBounds = topAnchor,
            hostSize = hostSize,
            contentSize = contentSize,
            offsetPx = IntOffset.Zero,
            marginPx = 8,
            topSafePx = 24,
            bottomSafePx = 48,
            layoutDirection = LayoutDirection.Ltr
        )
        assertFalse(placedAbove)
        assertEquals(40, pos.x) // 共享左边缘
        assertEquals(100, pos.y) // 共享顶边缘，就地替换展开
    }

    @Test
    fun `calculateInWindowDropdownPosition keeps top edge aligned for top-bar buttons inside margin`() {
        val hostSize = IntSize(width = 400, height = 800)
        val contentSize = IntSize(width = 100, height = 200)
        // 顶栏按钮位于状态栏下 6px（小于 marginPx=12）
        val topBarAnchor = IntRect(left = 300, top = 30, right = 382, bottom = 68)

        val (pos, placedAbove) = calculateInWindowDropdownPosition(
            anchorBounds = topBarAnchor,
            hostSize = hostSize,
            contentSize = contentSize,
            offsetPx = IntOffset(4, -3),
            marginPx = 12,
            topSafePx = 24,
            bottomSafePx = 48,
            layoutDirection = LayoutDirection.Ltr
        )
        assertFalse(placedAbove)
        assertEquals(286, pos.x) // 382 + 4 - 100 = 286（右缘严格对齐按钮组外框）
        assertEquals(27, pos.y)  // 30 - 3 = 27（顶缘不被 12px margin 下推，严格对齐按钮组外框）
    }

    @Test
    fun `overlaySourceSelectionFor caches selection per layerZIndex`() {
        val z1a = overlaySourceSelectionFor(1f)
        val z1b = overlaySourceSelectionFor(1f)
        val z2 = overlaySourceSelectionFor(2f)

        assertSame(z1a, z1b)
        assertNotSame(z1a, z2)
        // -0.0f 与 0.0f 应归一到同一缓存槽位
        assertSame(overlaySourceSelectionFor(0f), overlaySourceSelectionFor(-0f))
    }

    @Test
    fun `computeMenuDropletStartScale clamps ratios and falls back on zero sizes`() {
        // 零尺寸回退
        val (fallbackX, fallbackY) = computeMenuDropletStartScale(IntSize.Zero, IntSize(200, 300))
        assertEquals(0.72f, fallbackX, 0.001f)
        assertEquals(0.56f, fallbackY, 0.001f)

        val (fallbackX2, fallbackY2) = computeMenuDropletStartScale(IntSize(48, 48), IntSize.Zero)
        assertEquals(0.72f, fallbackX2, 0.001f)
        assertEquals(0.56f, fallbackY2, 0.001f)

        // 正常比例
        val (normalX, normalY) = computeMenuDropletStartScale(IntSize(100, 50), IntSize(200, 200))
        assertEquals(0.5f, normalX, 0.001f)
        assertEquals(0.25f, normalY, 0.001f)

        // 下限夹取（极长/极宽菜单）
        val (minX, minY) = computeMenuDropletStartScale(IntSize(20, 20), IntSize(500, 800))
        assertEquals(0.32f, minX, 0.001f)
        assertEquals(0.16f, minY, 0.001f)

        // 上限夹取（按钮接近或大于菜单）
        val (maxX, maxY) = computeMenuDropletStartScale(IntSize(300, 200), IntSize(200, 150))
        assertEquals(0.96f, maxX, 0.001f)
        assertEquals(0.92f, maxY, 0.001f)
    }

    @Test
    fun `resolveTopBackHandlerEntryId skips exiting entries so lower active entry takes back`() {
        val lower = OverlayStackMeta(
            id = 1L,
            zIndex = 1f,
            type = InWindowOverlayType.SHEET,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
        val exitingTop = OverlayStackMeta(
            id = 2L,
            zIndex = 2f,
            type = InWindowOverlayType.DIALOG,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            isExiting = true
        )

        assertEquals(1L, resolveTopBackHandlerEntryId(listOf(lower, exitingTop), isAppLocked = false))
        assertNull(resolveTopBackHandlerEntryId(listOf(exitingTop), isAppLocked = false))
        assertNull(resolveTopBackHandlerEntryId(listOf(lower, exitingTop), isAppLocked = true))
    }

    @Test
    fun `isEntryCoveredByActiveOverlay ignores exiting overlays above`() {
        val lower = OverlayStackMeta(
            id = 1L,
            zIndex = 1f,
            type = InWindowOverlayType.SHEET,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
        val activeTop = OverlayStackMeta(
            id = 2L,
            zIndex = 2f,
            type = InWindowOverlayType.DIALOG,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
        val exitingTop = activeTop.copy(isExiting = true)

        assertTrue(isEntryCoveredByActiveOverlay(listOf(lower, activeTop), entryIndex = 0))
        assertFalse(isEntryCoveredByActiveOverlay(listOf(lower, activeTop), entryIndex = 1))
        assertFalse(isEntryCoveredByActiveOverlay(listOf(lower, exitingTop), entryIndex = 0))
    }

    @Test
    fun `computeOverlayExitTransform scales dialogs, drops sheets, and keeps menus anchored`() {
        assertTrue(OVERLAY_EXIT_MS in 140..160)

        val dialogStart = computeOverlayExitTransform(InWindowOverlayType.DIALOG, 1f, 36f)
        val dialogEnd = computeOverlayExitTransform(InWindowOverlayType.DIALOG, 0f, 36f)
        assertEquals(1f, dialogStart.alpha, 0.001f)
        assertEquals(1f, dialogStart.scale, 0.001f)
        assertEquals(0f, dialogEnd.alpha, 0.001f)
        assertTrue(dialogEnd.scale in 0.90f..0.98f)
        assertEquals(0f, dialogEnd.translationY, 0.001f)

        val sheetEnd = computeOverlayExitTransform(InWindowOverlayType.SHEET, 0f, 36f)
        assertEquals(0f, sheetEnd.alpha, 0.001f)
        assertEquals(1f, sheetEnd.scale, 0.001f)
        assertEquals(36f, sheetEnd.translationY, 0.001f)

        val menuMid = computeOverlayExitTransform(InWindowOverlayType.MENU, 0.5f, 36f)
        assertEquals(0.5f, menuMid.alpha, 0.001f)
        assertEquals(1f, menuMid.scale, 0.001f)
        assertEquals(0f, menuMid.translationY, 0.001f)

        val popupClamped = computeOverlayExitTransform(InWindowOverlayType.POPUP, -0.5f, 36f)
        assertEquals(0f, popupClamped.alpha, 0.001f)
        assertEquals(1f, popupClamped.scale, 0.001f)
    }

    @Test
    fun `InWindowOverlayController dismiss marks exiting when unlocked and removes immediately when locked`() {
        val controller = InWindowOverlayController()
        val entry1 = controller.allocateEntry(
            type = InWindowOverlayType.DIALOG,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            hasScrim = true,
            scrimColor = { androidx.compose.ui.graphics.Color.Black },
            consumeAllBackgroundInput = true,
            blocksBackgroundAccessibility = true,
            onDismissRequest = null,
            content = {}
        )
        controller.show(entry1)
        assertTrue(controller.hasOverlays)

        controller.dismiss(entry1.id)
        assertEquals(1, controller.entries.size)
        assertTrue(entry1.isExiting)
        assertFalse(controller.hasOverlays)

        controller.removeImmediately(entry1.id)
        assertTrue(controller.entries.isEmpty())

        val entry2 = controller.allocateEntry(
            type = InWindowOverlayType.SHEET,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            hasScrim = true,
            scrimColor = { androidx.compose.ui.graphics.Color.Black },
            consumeAllBackgroundInput = true,
            blocksBackgroundAccessibility = true,
            onDismissRequest = null,
            content = {}
        )
        controller.isAppLocked = true
        controller.show(entry2)
        controller.dismiss(entry2.id)
        assertTrue(controller.entries.isEmpty())
    }

    @Test
    fun `InWindowOverlayController removeExitingImmediately preserves active overlays`() {
        val controller = InWindowOverlayController()
        val active = controller.allocateEntry(
            type = InWindowOverlayType.SHEET,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            hasScrim = true,
            scrimColor = { androidx.compose.ui.graphics.Color.Black },
            consumeAllBackgroundInput = true,
            blocksBackgroundAccessibility = true,
            onDismissRequest = null,
            content = {}
        )
        controller.show(active)
        val exiting = controller.allocateEntry(
            type = InWindowOverlayType.DIALOG,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            hasScrim = true,
            scrimColor = { androidx.compose.ui.graphics.Color.Black },
            consumeAllBackgroundInput = true,
            blocksBackgroundAccessibility = true,
            onDismissRequest = null,
            content = {}
        )
        controller.show(exiting)
        controller.dismiss(exiting.id)

        controller.removeExitingImmediately()
        assertEquals(listOf(active.id), controller.entries.map { it.id })
        assertTrue(controller.hasOverlays)
    }
}
