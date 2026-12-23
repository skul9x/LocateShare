package com.skul9x.locateshare.bus

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Pure-JVM rectangle representing a view-local gesture exclusion area without relying
 * on Android `android.graphics.Rect` stubs during JVM unit tests.
 */
data class OverlayExclusionRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int
        get() = (right - left).coerceAtLeast(0)
    val height: Int
        get() = (bottom - top).coerceAtLeast(0)
}

/**
 * Result of a pointer move event on the floating overlay.
 */
data class DragMoveResult(
    val x: Int,
    val y: Int,
    val isDragging: Boolean
)

/**
 * Asymmetric safe-area insets (e.g. status bar, display cutout, gesture navigation bar)
 * expressed in pixels for pure-JVM overlay placement and clamping calculations.
 */
data class OverlaySafeInsets(
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0
) {
    val safeLeft: Int
        get() = left.coerceAtLeast(0)
    val safeTop: Int
        get() = top.coerceAtLeast(0)
    val safeRight: Int
        get() = right.coerceAtLeast(0)
    val safeBottom: Int
        get() = bottom.coerceAtLeast(0)

    companion object {
        val ZERO = OverlaySafeInsets()
    }
}

/**
 * Pure-JVM helper for disambiguating tap vs. drag gestures using [touchSlopPx],
 * clamping floating window coordinates within asymmetric safe insets, snapping to
 * the nearest edge with safe gesture margin, and computing responsive overlay widths.
 */
class OverlayDragClampHelper(
    touchSlopPx: Int
) {
    private val touchSlop: Int = touchSlopPx.coerceAtLeast(0)

    private var initialWindowX: Int = 0
    private var initialWindowY: Int = 0
    private var initialTouchX: Float = 0f
    private var initialTouchY: Float = 0f
    private var isDragging: Boolean = false

    companion object {
        const val DEFAULT_EDGE_MARGIN_DP: Int = 14
        const val MIN_EDGE_MARGIN_DP: Int = 12
        const val MAX_EDGE_MARGIN_DP: Int = 16
        const val PORTRAIT_MAX_WIDTH_DP: Int = 236
        const val PORTRAIT_WIDTH_RATIO: Float = 0.68f
        const val LANDSCAPE_WIDTH_DP: Int = 260
        const val MAX_GESTURE_EXCLUSION_HEIGHT_DP: Int = 200

        /**
         * Computes a bounded view-local system gesture exclusion rectangle strictly capped
         * within Android's `200dp` vertical-per-edge limit. Uses `floor` so `heightPx / density`
         * never exceeds [MAX_GESTURE_EXCLUSION_HEIGHT_DP] due to rounding.
         */
        fun computeGestureExclusionRect(
            viewWidth: Int,
            viewHeight: Int,
            density: Float,
            maxHeightDp: Int = MAX_GESTURE_EXCLUSION_HEIGHT_DP
        ): OverlayExclusionRect? {
            if (viewWidth <= 0 || viewHeight <= 0) {
                return null
            }
            val safeDensity = if (density.isFinite() && density > 0f) density else 1f
            val cappedMaxDp = maxHeightDp.coerceIn(0, MAX_GESTURE_EXCLUSION_HEIGHT_DP)
            val maxHeightPx = floor(cappedMaxDp * safeDensity).toInt()
            if (maxHeightPx <= 0) {
                return null
            }
            return OverlayExclusionRect(
                left = 0,
                top = 0,
                right = viewWidth,
                bottom = viewHeight.coerceAtMost(maxHeightPx)
            )
        }

        /**
         * Clamps window coordinates ([x], [y]) so the overlay of size ([viewWidth], [viewHeight])
         * remains strictly inside the unobstructed region inside ([screenWidth], [screenHeight])
         * respecting asymmetric [safeInsets].
         */
        fun clampPosition(
            x: Int,
            y: Int,
            viewWidth: Int,
            viewHeight: Int,
            screenWidth: Int,
            screenHeight: Int,
            safeInsets: OverlaySafeInsets = OverlaySafeInsets.ZERO
        ): Pair<Int, Int> {
            val safeScreenW = screenWidth.coerceAtLeast(0)
            val safeScreenH = screenHeight.coerceAtLeast(0)
            val safeViewW = viewWidth.coerceAtLeast(0)
            val safeViewH = viewHeight.coerceAtLeast(0)

            val minX = safeInsets.safeLeft.coerceAtMost((safeScreenW - safeViewW).coerceAtLeast(0))
            val minY = safeInsets.safeTop.coerceAtMost((safeScreenH - safeViewH).coerceAtLeast(0))
            val maxX = (safeScreenW - safeInsets.safeRight - safeViewW).coerceAtLeast(minX)
            val maxY = (safeScreenH - safeInsets.safeBottom - safeViewH).coerceAtLeast(minY)

            return x.coerceIn(minX, maxX) to y.coerceIn(minY, maxY)
        }

        /**
         * Computes the default top-right initial position for the floating overlay,
         * honoring optional asymmetric [safeInsets] and screen/overlay height bounds.
         */
        fun defaultInitialPosition(
            screenWidth: Int,
            overlayWidthPx: Int,
            marginPx: Int,
            safeInsets: OverlaySafeInsets = OverlaySafeInsets.ZERO,
            screenHeight: Int? = null,
            overlayHeightPx: Int = 0
        ): Pair<Int, Int> {
            val safeScreenW = screenWidth.coerceAtLeast(0)
            val safeOverlayW = overlayWidthPx.coerceAtLeast(0)
            val safeMargin = marginPx.coerceAtLeast(0)

            val targetX = safeScreenW - safeInsets.safeRight - safeOverlayW - safeMargin
            val targetY = safeInsets.safeTop + safeMargin

            return if (screenHeight != null) {
                clampPosition(
                    x = targetX,
                    y = targetY,
                    viewWidth = safeOverlayW,
                    viewHeight = overlayHeightPx,
                    screenWidth = safeScreenW,
                    screenHeight = screenHeight,
                    safeInsets = safeInsets
                )
            } else {
                val minX = safeInsets.safeLeft.coerceAtMost((safeScreenW - safeOverlayW).coerceAtLeast(0))
                val maxX = (safeScreenW - safeInsets.safeRight - safeOverlayW).coerceAtLeast(minX)
                targetX.coerceIn(minX, maxX) to targetY.coerceAtLeast(safeInsets.safeTop)
            }
        }

        /**
         * Converts a dp edge margin into pixels using a validated display [density].
         */
        fun computeEdgeMarginPx(
            density: Float,
            marginDp: Int = DEFAULT_EDGE_MARGIN_DP
        ): Int {
            val safeDensity = if (density.isFinite() && density > 0f) density else 1f
            return (marginDp.coerceAtLeast(0) * safeDensity).roundToInt()
        }

        /**
         * Computes the magnetic edge-snap target X coordinate, choosing the nearest safe left or
         * right edge based on the overlay's horizontal center relative to the usable screen width.
         */
        fun computeEdgeSnapX(
            currentX: Int,
            viewWidth: Int,
            screenWidth: Int,
            edgeMarginPx: Int,
            safeInsets: OverlaySafeInsets = OverlaySafeInsets.ZERO
        ): Int {
            val safeScreenW = screenWidth.coerceAtLeast(0)
            val safeViewW = viewWidth.coerceAtLeast(0)
            val safeMargin = edgeMarginPx.coerceAtLeast(0)

            val minSafeX = safeInsets.safeLeft.coerceAtMost((safeScreenW - safeViewW).coerceAtLeast(0))
            val maxSafeX = (safeScreenW - safeInsets.safeRight - safeViewW).coerceAtLeast(minSafeX)
            val leftSnapX = (minSafeX + safeMargin).coerceAtMost(maxSafeX)
            val rightSnapX = (maxSafeX - safeMargin).coerceAtLeast(minSafeX)

            if (leftSnapX > rightSnapX) {
                return (minSafeX + maxSafeX) / 2
            }

            val usableLeft = safeInsets.safeLeft.coerceAtMost(safeScreenW)
            val usableRight = (safeScreenW - safeInsets.safeRight).coerceAtLeast(usableLeft)
            val usableMidpoint = (usableLeft + usableRight) / 2.0
            val overlayCenter = currentX + safeViewW / 2.0

            return if (overlayCenter < usableMidpoint) leftSnapX else rightSnapX
        }

        /**
         * Snaps ([x], [y]) horizontally to the nearest safe left/right edge while keeping Y clamped
         * strictly within safe vertical bounds.
         */
        fun snapToNearestEdge(
            x: Int,
            y: Int,
            viewWidth: Int,
            viewHeight: Int,
            screenWidth: Int,
            screenHeight: Int,
            edgeMarginPx: Int,
            safeInsets: OverlaySafeInsets = OverlaySafeInsets.ZERO
        ): Pair<Int, Int> {
            val snappedX = computeEdgeSnapX(
                currentX = x,
                viewWidth = viewWidth,
                screenWidth = screenWidth,
                edgeMarginPx = edgeMarginPx,
                safeInsets = safeInsets
            )
            val (_, clampedY) = clampPosition(
                x = snappedX,
                y = y,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                safeInsets = safeInsets
            )
            return snappedX to clampedY
        }

        /**
         * Computes the responsive expanded overlay width in pixels:
         * narrower portrait width (`<= 236dp` and `<= 68%` of usable width) on tall mobile screens,
         * and full `260dp` in landscape/Car Mode (bounded by usable screen width).
         */
        fun computeResponsiveWidthPx(
            screenWidthPx: Int,
            screenHeightPx: Int,
            density: Float,
            safeInsets: OverlaySafeInsets = OverlaySafeInsets.ZERO,
            isLandscape: Boolean = screenWidthPx > screenHeightPx
        ): Int {
            val safeDensity = if (density.isFinite() && density > 0f) density else 1f
            val safeScreenW = screenWidthPx.coerceAtLeast(0)
            val usableWidthPx = (safeScreenW - safeInsets.safeLeft - safeInsets.safeRight).coerceAtLeast(0)
            if (usableWidthPx == 0) {
                return 0
            }

            return if (isLandscape) {
                (LANDSCAPE_WIDTH_DP * safeDensity).roundToInt().coerceIn(0, usableWidthPx)
            } else {
                val maxPortraitPx = (PORTRAIT_MAX_WIDTH_DP * safeDensity).roundToInt()
                val ratioPortraitPx = (usableWidthPx * PORTRAIT_WIDTH_RATIO).roundToInt()
                minOf(maxPortraitPx, ratioPortraitPx).coerceIn(0, usableWidthPx)
            }
        }
    }

    /**
     * Records anchor coordinates at `ACTION_DOWN` and resets drag state.
     */
    fun onDown(windowX: Int, windowY: Int, rawTouchX: Float, rawTouchY: Float) {
        initialWindowX = windowX
        initialWindowY = windowY
        initialTouchX = rawTouchX
        initialTouchY = rawTouchY
        isDragging = false
    }

    /**
     * Processes an `ACTION_MOVE` event, transitioning [isDragging] once movement exceeds [touchSlop],
     * and returns clamped coordinates for `WindowManager.LayoutParams`.
     */
    fun onMove(
        rawTouchX: Float,
        rawTouchY: Float,
        viewWidth: Int,
        viewHeight: Int,
        screenWidth: Int,
        screenHeight: Int,
        safeInsets: OverlaySafeInsets = OverlaySafeInsets.ZERO
    ): DragMoveResult {
        val deltaX = rawTouchX - initialTouchX
        val deltaY = rawTouchY - initialTouchY

        if (!isDragging && (abs(deltaX) > touchSlop || abs(deltaY) > touchSlop)) {
            isDragging = true
        }

        val targetX = initialWindowX + deltaX.roundToInt()
        val targetY = initialWindowY + deltaY.roundToInt()
        val (clampedX, clampedY) = clampPosition(
            x = targetX,
            y = targetY,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            safeInsets = safeInsets
        )

        return DragMoveResult(
            x = clampedX,
            y = clampedY,
            isDragging = isDragging
        )
    }

    /**
     * Completes the gesture at `ACTION_UP` / `ACTION_CANCEL`.
     * Returns `true` if the gesture was a tap/click (never exceeded touch slop), `false` if a drag occurred.
     */
    fun onUp(): Boolean {
        val wasTap = !isDragging
        isDragging = false
        return wasTap
    }
}
