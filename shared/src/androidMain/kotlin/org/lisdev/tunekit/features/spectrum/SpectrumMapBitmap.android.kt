package org.lisdev.tunekit.features.spectrum

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Android implementation of [SpectrumMapBitmap] backed by a mutable
 * ARGB_8888 [Bitmap].
 *
 * @param width Bitmap width in pixels.
 * @param height Bitmap height in pixels.
 */
internal actual class SpectrumMapBitmap actual constructor(
    private val width: Int,
    private val height: Int,
) {

    private val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val imageBitmap: ImageBitmap = bitmap.asImageBitmap()

    actual val image: ImageBitmap
        get() = imageBitmap

    actual fun setPixels(pixels: IntArray) {
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }
}
