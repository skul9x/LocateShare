package com.skul9x.locateshare.bus

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Result of a pointer move event on the floating overlay.
 */
data class DragMoveResult(
    val x: Int,
    val y: Int,
    val isDragging: Boolean
)

/**
 * Pure-JVM helper for disambiguating tap vs. drag gestures using [touchSlopPx]
 * and clamping floating window coordinates within screen bounds.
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
        /**
         * Clamps window coordinates ([x], [y]) so the overlay of size ([viewWidth], [viewHeight])
         * remains fully inside the screen bounds ([screenWidth], [screenHeight]).
         */
        fun clampPosition(
            x: Int,
            y: Int,
            viewWidth: Int,
            viewHeight: Int,
            screenWidth: Int,
            screenHeight: Int
        ): Pair<Int, Int> {
            val maxX = (screenWidth - viewWidth.coerceAtLeast(0)).coerceAtLeast(0)
            val maxY = (screenHeight - viewHeight.coerceAtLeast(0)).coerceAtLeast(0)
            return x.coerceIn(0, maxX) to y.coerceIn(0, maxY)
        }

        /**
         * Computes the default top-right initial position for the floating overlay.
         */
        fun defaultInitialPosition(
            screenWidth: Int,
            overlayWidthPx: Int,
            marginPx: Int
        ): Pair<Int, Int> {
            val safeMargin = marginPx.coerceAtLeast(0)
            val x = (screenWidth - overlayWidthPx.coerceAtLeast(0) - safeMargin).coerceAtLeast(0)
            return x to safeMargin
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
        screenHeight: Int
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
            screenHeight = screenHeight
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
