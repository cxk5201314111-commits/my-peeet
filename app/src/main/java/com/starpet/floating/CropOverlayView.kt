package com.starpet.floating

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Full-screen draggable crop rectangle overlay constrained to the displayed screenshot bounds.
 */
class CropOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private enum class DragMode {
        NONE, MOVE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT,
        LEFT, RIGHT, TOP, BOTTOM, NEW_RECT
    }

    private val density = resources.displayMetrics.density
    private val handleTouchRadius = 26f * density
    private val minCropSize = 64f * density

    private val imageBounds = RectF()
    private val cropRect = RectF()
    private var initialized = false
    private var hasSelection = false

    private var dragMode = DragMode.NONE
    private var lastX = 0f
    private var lastY = 0f
    private var anchorX = 0f
    private var anchorY = 0f

    private val scrimPaint = Paint().apply {
        color = Color.argb(145, 0, 0, 0)
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF6B93")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(110, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }

    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 4.5f * density
        strokeCap = Paint.Cap.ROUND
    }

    fun setImageBounds(bounds: RectF) {
        if (bounds.width() <= 1f || bounds.height() <= 1f) return
        imageBounds.set(bounds)
        if (!initialized) {
            val padX = bounds.width() * 0.12f
            val padY = bounds.height() * 0.22f
            cropRect.set(
                bounds.left + padX,
                bounds.top + padY,
                bounds.right - padX,
                bounds.bottom - padY
            )
            initialized = true
            hasSelection = true
        } else if (hasSelection) {
            clampCropRect()
        }
        invalidate()
    }

    fun clearSelection() {
        hasSelection = false
        dragMode = DragMode.NONE
        cropRect.setEmpty()
        invalidate()
    }

    fun hasValidSelection(): Boolean {
        return initialized && hasSelection && cropRect.width() >= 12f && cropRect.height() >= 12f
    }

    /**
     * Returns normalized [0..1] crop coordinates relative to [imageBounds].
     */
    fun getNormalizedCropRect(): RectF {
        if (imageBounds.width() <= 1f || imageBounds.height() <= 1f) {
            return RectF(0f, 0f, 1f, 1f)
        }
        val left = ((cropRect.left - imageBounds.left) / imageBounds.width()).coerceIn(0f, 1f)
        val top = ((cropRect.top - imageBounds.top) / imageBounds.height()).coerceIn(0f, 1f)
        val right = ((cropRect.right - imageBounds.left) / imageBounds.width()).coerceIn(0f, 1f)
        val bottom = ((cropRect.bottom - imageBounds.top) / imageBounds.height()).coerceIn(0f, 1f)
        return RectF(left, top, right, bottom)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!initialized) return
        if (!hasSelection || cropRect.isEmpty) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
            return
        }

        // Draw 4 outer scrim rectangles around the crop area
        canvas.drawRect(0f, 0f, width.toFloat(), cropRect.top, scrimPaint)
        canvas.drawRect(0f, cropRect.bottom, width.toFloat(), height.toFloat(), scrimPaint)
        canvas.drawRect(0f, cropRect.top, cropRect.left, cropRect.bottom, scrimPaint)
        canvas.drawRect(cropRect.right, cropRect.top, width.toFloat(), cropRect.bottom, scrimPaint)

        // Draw subtle 3x3 rule-of-thirds grid inside crop area
        val thirdW = cropRect.width() / 3f
        val thirdH = cropRect.height() / 3f
        for (i in 1..2) {
            val gx = cropRect.left + thirdW * i
            canvas.drawLine(gx, cropRect.top, gx, cropRect.bottom, gridPaint)
            val gy = cropRect.top + thirdH * i
            canvas.drawLine(cropRect.left, gy, cropRect.right, gy, gridPaint)
        }

        // Draw border
        canvas.drawRect(cropRect, borderPaint)

        // Draw corner handles
        val len = min(22f * density, min(cropRect.width(), cropRect.height()) * 0.35f)
        // Top-left
        canvas.drawLine(cropRect.left, cropRect.top, cropRect.left + len, cropRect.top, cornerPaint)
        canvas.drawLine(cropRect.left, cropRect.top, cropRect.left, cropRect.top + len, cornerPaint)
        // Top-right
        canvas.drawLine(cropRect.right - len, cropRect.top, cropRect.right, cropRect.top, cornerPaint)
        canvas.drawLine(cropRect.right, cropRect.top, cropRect.right, cropRect.top + len, cornerPaint)
        // Bottom-left
        canvas.drawLine(cropRect.left, cropRect.bottom, cropRect.left + len, cropRect.bottom, cornerPaint)
        canvas.drawLine(cropRect.left, cropRect.bottom - len, cropRect.left, cropRect.bottom, cornerPaint)
        // Bottom-right
        canvas.drawLine(cropRect.right - len, cropRect.bottom, cropRect.right, cropRect.bottom, cornerPaint)
        canvas.drawLine(cropRect.right, cropRect.bottom - len, cropRect.right, cropRect.bottom, cornerPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!initialized) return false
        val x = event.x.coerceIn(imageBounds.left, imageBounds.right)
        val y = event.y.coerceIn(imageBounds.top, imageBounds.bottom)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragMode = if (!hasSelection) DragMode.NEW_RECT else detectDragMode(event.x, event.y)
                lastX = x
                lastY = y
                if (dragMode == DragMode.NEW_RECT) {
                    anchorX = x
                    anchorY = y
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = x - lastX
                val dy = y - lastY
                when (dragMode) {
                    DragMode.MOVE -> {
                        val w = cropRect.width()
                        val h = cropRect.height()
                        val newLeft = (cropRect.left + dx).coerceIn(imageBounds.left, imageBounds.right - w)
                        val newTop = (cropRect.top + dy).coerceIn(imageBounds.top, imageBounds.bottom - h)
                        cropRect.set(newLeft, newTop, newLeft + w, newTop + h)
                    }
                    DragMode.TOP_LEFT -> {
                        cropRect.left = min(x, cropRect.right - minCropSize).coerceAtLeast(imageBounds.left)
                        cropRect.top = min(y, cropRect.bottom - minCropSize).coerceAtLeast(imageBounds.top)
                    }
                    DragMode.TOP_RIGHT -> {
                        cropRect.right = max(x, cropRect.left + minCropSize).coerceAtMost(imageBounds.right)
                        cropRect.top = min(y, cropRect.bottom - minCropSize).coerceAtLeast(imageBounds.top)
                    }
                    DragMode.BOTTOM_LEFT -> {
                        cropRect.left = min(x, cropRect.right - minCropSize).coerceAtLeast(imageBounds.left)
                        cropRect.bottom = max(y, cropRect.top + minCropSize).coerceAtMost(imageBounds.bottom)
                    }
                    DragMode.BOTTOM_RIGHT -> {
                        cropRect.right = max(x, cropRect.left + minCropSize).coerceAtMost(imageBounds.right)
                        cropRect.bottom = max(y, cropRect.top + minCropSize).coerceAtMost(imageBounds.bottom)
                    }
                    DragMode.LEFT -> {
                        cropRect.left = min(x, cropRect.right - minCropSize).coerceAtLeast(imageBounds.left)
                    }
                    DragMode.RIGHT -> {
                        cropRect.right = max(x, cropRect.left + minCropSize).coerceAtMost(imageBounds.right)
                    }
                    DragMode.TOP -> {
                        cropRect.top = min(y, cropRect.bottom - minCropSize).coerceAtLeast(imageBounds.top)
                    }
                    DragMode.BOTTOM -> {
                        cropRect.bottom = max(y, cropRect.top + minCropSize).coerceAtMost(imageBounds.bottom)
                    }
                    DragMode.NEW_RECT -> {
                        val l = min(anchorX, x)
                        val r = max(anchorX, x)
                        val t = min(anchorY, y)
                        val b = max(anchorY, y)
                        if (r - l >= 12f * density && b - t >= 12f * density) {
                            cropRect.set(l, t, r, b)
                            hasSelection = true
                        }
                    }
                    DragMode.NONE -> Unit
                }
                lastX = x
                lastY = y
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragMode == DragMode.NEW_RECT && hasSelection) {
                    clampCropRect()
                    invalidate()
                }
                dragMode = DragMode.NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun detectDragMode(x: Float, y: Float): DragMode {
        val r = handleTouchRadius
        val nearLeft = abs(x - cropRect.left) <= r
        val nearRight = abs(x - cropRect.right) <= r
        val nearTop = abs(y - cropRect.top) <= r
        val nearBottom = abs(y - cropRect.bottom) <= r
        val inX = x in (cropRect.left - r)..(cropRect.right + r)
        val inY = y in (cropRect.top - r)..(cropRect.bottom + r)

        return when {
            nearLeft && nearTop -> DragMode.TOP_LEFT
            nearRight && nearTop -> DragMode.TOP_RIGHT
            nearLeft && nearBottom -> DragMode.BOTTOM_LEFT
            nearRight && nearBottom -> DragMode.BOTTOM_RIGHT
            nearLeft && inY -> DragMode.LEFT
            nearRight && inY -> DragMode.RIGHT
            nearTop && inX -> DragMode.TOP
            nearBottom && inX -> DragMode.BOTTOM
            cropRect.contains(x, y) -> DragMode.MOVE
            else -> DragMode.NEW_RECT
        }
    }

    private fun clampCropRect() {
        val minW = min(minCropSize, imageBounds.width())
        val minH = min(minCropSize, imageBounds.height())
        cropRect.left = cropRect.left.coerceIn(imageBounds.left, imageBounds.right - minW)
        cropRect.top = cropRect.top.coerceIn(imageBounds.top, imageBounds.bottom - minH)
        cropRect.right = cropRect.right.coerceIn(cropRect.left + minW, imageBounds.right)
        cropRect.bottom = cropRect.bottom.coerceIn(cropRect.top + minH, imageBounds.bottom)
    }
}
