package io.github.kuddev.pebrel.mobile.session

import android.graphics.Rect
import kotlin.math.roundToInt

/** Center in source-image fractions and zoom relative to the largest inscribed square. */
internal data class AvatarCrop(val centerX: Float = .5f, val centerY: Float = .5f, val zoom: Float = 1f) {
    fun sourceRect(width: Int, height: Int): Rect {
        val edge = (minOf(width, height) / zoom).roundToInt().coerceIn(1, minOf(width, height))
        val left = (centerX * width - edge / 2f).roundToInt().coerceIn(0, width - edge)
        val top = (centerY * height - edge / 2f).roundToInt().coerceIn(0, height - edge)
        return Rect(left, top, left + edge, top + edge)
    }

    /** Pan and the previous centroid are given in fractions of the square viewport. */
    fun transform(
        width: Int,
        height: Int,
        focusX: Float,
        focusY: Float,
        panX: Float,
        panY: Float,
        zoomFactor: Float,
    ): AvatarCrop {
        val shortest = minOf(width, height).toFloat()
        val nextZoom = (zoom * zoomFactor).coerceIn(1f, minOf(4f, shortest))
        val oldEdge = shortest / zoom
        val edge = shortest / nextZoom
        val insetX = edge / (2f * width)
        val insetY = edge / (2f * height)
        fun center(current: Float, focus: Float, pan: Float, extent: Int, inset: Float): Float =
            (current + ((focus - .5f) * (oldEdge - edge) - pan * edge) / extent)
                .coerceIn(inset, 1f - inset)
        return AvatarCrop(
            center(centerX, focusX, panX, width, insetX),
            center(centerY, focusY, panY, height, insetY),
            nextZoom,
        )
    }
}
