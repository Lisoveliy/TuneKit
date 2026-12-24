package org.lisdev.tunekit.features.spectrum

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Platform bitmap backing the waterfall map raster.
 *
 * Common UI code fills the ARGB pixel buffer on the UI thread and draws
 * [image] with Compose `drawImage`, while each platform implementation
 * uploads the pixels into its native bitmap (an ARGB_8888 Android `Bitmap`
 * on Android).
 */
internal expect class SpectrumMapBitmap(width: Int, height: Int) {

    /** Compose image of the platform bitmap. */
    val image: ImageBitmap

    /**
     * Replaces all pixels of the bitmap with the ARGB buffer.
     *
     * @param pixels Row-major ARGB pixels of size `width * height`.
     */
    fun setPixels(pixels: IntArray)
}
