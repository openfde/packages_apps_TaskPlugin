package com.fde.taskplugin.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Normalizes Dock icons to the shared 192px icon grid.
 *
 * Dock icons come from several sources (AdaptiveIconDrawable, legacy bitmap
 * resources, VectorDrawables, Linux app icons), and each source has a
 * different amount of built-in padding or scaling. Rasterize the drawable to a
 * canonical square, measure its visible content, and fit that content into the
 * central 176x176 area (176 / 192 of the canvas). DockIconView scales the
 * whole canvas into its view bounds, so every icon leaves the same margin as
 * the 192-canvas / 176-tile icons.
 */
object IconNormalizer {
    const val CANONICAL_SIZE = 192
    const val CONTENT_SIZE = 176

    private const val ALPHA_THRESHOLD = 8
    private const val CACHE_BYTES = 32 * 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun normalize(context: Context, source: Drawable?, cacheKey: String? = null): Drawable? {
        if (source == null) return null

        // Callers that do not pass a stable key (e.g. XML android:src or
        // context.getDrawable()) still share the same ConstantState across
        // draws. Caching on that identity avoids re-rasterizing the same
        // placeholder/default icon for every ViewHolder.
        val effectiveKey = cacheKey ?: fallbackCacheKey(source)
        val bitmap = if (effectiveKey != null) {
            cache.get(effectiveKey) ?: render(source)?.also { cache.put(effectiveKey, it) } ?: return source
        } else {
            render(source) ?: return source
        }
        bitmap.density = context.resources.displayMetrics.densityDpi
        return BitmapDrawable(context.resources, bitmap)
    }

    /** Returns the already normalized drawable for [cacheKey] without rasterizing [source]. */
    fun getCachedDrawable(context: Context, cacheKey: String): Drawable? {
        val bitmap = cache.get(cacheKey) ?: return null
        bitmap.density = context.resources.displayMetrics.densityDpi
        return BitmapDrawable(context.resources, bitmap)
    }

    private fun fallbackCacheKey(source: Drawable): String? {
        val state = source.constantState
        return if (state != null) {
            "drawable-state:${System.identityHashCode(state)}"
        } else {
            "drawable-instance:${System.identityHashCode(source)}"
        }
    }

    fun clearCache() {
        cache.evictAll()
    }

    private fun render(source: Drawable): Bitmap? {
        val raster = Bitmap.createBitmap(CANONICAL_SIZE, CANONICAL_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(raster)

        // Preserve the source aspect ratio while rasterizing non-square artwork.
        val intrinsicWidth = source.intrinsicWidth
        val intrinsicHeight = source.intrinsicHeight
        if (intrinsicWidth > 0 && intrinsicHeight > 0 && intrinsicWidth != intrinsicHeight) {
            val scale = min(
                CANONICAL_SIZE.toFloat() / intrinsicWidth,
                CANONICAL_SIZE.toFloat() / intrinsicHeight
            )
            val width = max(1, (intrinsicWidth * scale).roundToInt())
            val height = max(1, (intrinsicHeight * scale).roundToInt())
            val left = (CANONICAL_SIZE - width) / 2
            val top = (CANONICAL_SIZE - height) / 2
            source.setBounds(left, top, left + width, top + height)
        } else {
            source.setBounds(0, 0, CANONICAL_SIZE, CANONICAL_SIZE)
        }
        source.draw(canvas)

        val pixels = IntArray(CANONICAL_SIZE * CANONICAL_SIZE)
        raster.getPixels(pixels, 0, CANONICAL_SIZE, 0, 0, CANONICAL_SIZE, CANONICAL_SIZE)
        var left = CANONICAL_SIZE
        var top = CANONICAL_SIZE
        var right = -1
        var bottom = -1
        var index = 0
        for (y in 0 until CANONICAL_SIZE) {
            for (x in 0 until CANONICAL_SIZE) {
                if ((pixels[index] ushr 24) >= ALPHA_THRESHOLD) {
                    if (x < left) left = x
                    if (y < top) top = y
                    if (x > right) right = x
                    if (y > bottom) bottom = y
                }
                index++
            }
        }
        if (right < left || bottom < top) {
            raster.recycle()
            return null
        }

        val contentWidth = right - left + 1
        val contentHeight = bottom - top + 1
        val scale = min(
            CONTENT_SIZE.toFloat() / contentWidth,
            CONTENT_SIZE.toFloat() / contentHeight
        )
        val dstWidth = max(1, (contentWidth * scale).roundToInt())
        val dstHeight = max(1, (contentHeight * scale).roundToInt())
        val dstLeft = (CANONICAL_SIZE - dstWidth) / 2
        val dstTop = (CANONICAL_SIZE - dstHeight) / 2

        val output = Bitmap.createBitmap(CANONICAL_SIZE, CANONICAL_SIZE, Bitmap.Config.ARGB_8888)
        val outCanvas = Canvas(output)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        outCanvas.drawBitmap(
            raster,
            Rect(left, top, right + 1, bottom + 1),
            Rect(dstLeft, dstTop, dstLeft + dstWidth, dstTop + dstHeight),
            paint
        )
        raster.recycle()
        return output
    }
}
