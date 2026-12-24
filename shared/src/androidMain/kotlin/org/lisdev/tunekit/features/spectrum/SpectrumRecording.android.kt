package org.lisdev.tunekit.features.spectrum

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.lisdev.tunekit.AppContextHolder
import org.lisdev.tunekit.core.app.LegacyStoragePermissionBridge
import org.lisdev.tunekit.core.audio.AudioFormatSpec
import org.lisdev.tunekit.core.dsp.FrequencyAxis
import org.lisdev.tunekit.core.dsp.quantizeDbfs
import org.lisdev.tunekit.core.settings.SpectrumRecordFormat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Output PNG image width in pixels. */
private const val PNG_WIDTH = 1280

/** Output PNG image height in pixels. */
private const val PNG_HEIGHT = 800

/** Left margin of the PNG plot area in pixels. */
private const val PNG_LEFT = 84f

/** Right margin of the PNG plot area (colorbar column) in pixels. */
private const val PNG_RIGHT = 120f

/** Top margin of the PNG plot area in pixels. */
private const val PNG_TOP = 64f

/** Bottom margin of the PNG plot area in pixels. */
private const val PNG_BOTTOM = 64f

/**
 * Android [SpectrumRecordingBackend]: creates timestamped recording
 * sessions that publish WAV to `Music/TuneKit` and PNG to `Pictures/TuneKit`
 * through MediaStore (API 29+ without any permission, API 24–28 with
 * `WRITE_EXTERNAL_STORAGE`) and fall back to the app-specific media
 * directory when the legacy permission is denied or publishing fails.
 */
internal actual fun createSpectrumRecordingBackend(): SpectrumRecordingBackend =
    AndroidSpectrumRecordingBackend()

/**
 * Requests `WRITE_EXTERNAL_STORAGE` on Android API 24–28 when it is not
 * granted yet. The entry point wires the request through
 * [LegacyStoragePermissionBridge].
 */
internal actual fun requestLegacyStoragePermissionIfNeeded() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return
    val context = AppContextHolder.context
    val granted = context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
        PackageManager.PERMISSION_GRANTED
    if (!granted) {
        LegacyStoragePermissionBridge.onRequestPermission?.invoke()
    }
}

/** Android backend opening [AndroidSpectrumRecordingSession] instances. */
private class AndroidSpectrumRecordingBackend : SpectrumRecordingBackend {

    override fun openSession(format: SpectrumRecordFormat): SpectrumRecordingSession? =
        try {
            AndroidSpectrumRecordingSession(AppContextHolder.context, format)
        } catch (_: Exception) {
            null
        }

    override fun openMapBuffer(fftSize: Int): RecordingMapBuffer =
        AndroidRecordingMapBuffer(fftSize, AppContextHolder.context.cacheDir)
}

/**
 * Android [RecordingMapBuffer] writing fixed-size records (8-byte double
 * timestamp followed by one quantized byte per bin) to a temp file in the
 * app cache directory. Memory use stays bounded regardless of recording
 * length; the file is deleted on [close].
 */
internal class AndroidRecordingMapBuffer(
    fftSize: Int,
    cacheDir: File,
) : RecordingMapBuffer {

    private val binCount: Int = fftSize / 2 + 1
    private val recordSize: Int = RECORD_TIMESTAMP_BYTES + binCount
    private val file: File = File.createTempFile("spectrum-map-", ".rows", cacheDir)
    private val writer: RandomAccessFile = RandomAccessFile(file, "rw")
    private val scratch = ByteArray(binCount)
    private var closed = false

    override var rowCount: Int = 0
        private set

    override fun addRow(timeSeconds: Double, levelsDb: FloatArray) {
        if (closed || levelsDb.size < binCount) return
        writer.seek(rowCount.toLong() * recordSize)
        writer.writeDouble(timeSeconds)
        for (bin in 0 until binCount) {
            scratch[bin] = quantizeDbfs(levelsDb[bin]).toByte()
        }
        writer.write(scratch)
        rowCount++
    }

    override fun openRows(): SpectrumRecordedRows {
        if (closed) return EmptySpectrumRecordedRows
        return FileSpectrumRecordedRows(
            file = file,
            rowCount = rowCount,
            recordSize = recordSize,
            binCount = binCount,
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { writer.close() }
        runCatching { file.delete() }
    }
}

/**
 * Read-only [SpectrumRecordedRows] over the temp file written by
 * [AndroidRecordingMapBuffer]. Rows are loaded one at a time on demand, so
 * rendering never materializes the whole recording.
 */
private class FileSpectrumRecordedRows(
    file: File,
    override val rowCount: Int,
    private val recordSize: Int,
    private val binCount: Int,
) : SpectrumRecordedRows {

    private val reader = RandomAccessFile(file, "r")
    private var closed = false

    override fun row(index: Int): SpectrumRecordedRow {
        require(index in 0 until rowCount) { "Row index out of range: $index" }
        val levelsQ = ByteArray(binCount)
        reader.seek(index.toLong() * recordSize)
        val timeSeconds = reader.readDouble()
        reader.readFully(levelsQ)
        return SpectrumRecordedRow(timeSeconds, levelsQ)
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { reader.close() }
    }
}

/** Size of the double timestamp prefix of one recorded row in bytes. */
private const val RECORD_TIMESTAMP_BYTES = 8

/**
 * Android implementation of [SpectrumRecordingSession].
 *
 * Raw PCM is streamed into a temporary cache file with a placeholder WAV
 * header; on finalization the header is rewritten with the real payload
 * size and the file is published. PNG rendering happens on the calling
 * background thread.
 */
private class AndroidSpectrumRecordingSession(
    private val context: Context,
    format: SpectrumRecordFormat,
) : SpectrumRecordingSession {

    private val baseName: String
    private val includeWav: Boolean = format == SpectrumRecordFormat.Wav ||
        format == SpectrumRecordFormat.WavAndPng
    private val includePng: Boolean = format == SpectrumRecordFormat.Png ||
        format == SpectrumRecordFormat.WavAndPng

    private var tempWavFile: File? = null
    private var wavFile: RandomAccessFile? = null
    private var wavDataBytes: Long = 0L
    private var wavFinalized = false
    private var closed = false
    private var scratch = ByteArray(0)

    init {
        baseName = "spectrum-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        if (includeWav) {
            try {
                val file = File.createTempFile("spectrum-recording-", ".wav", context.cacheDir)
                val raf = RandomAccessFile(file, "rw")
                raf.setLength(0L)
                raf.write(
                    buildWavHeader(
                        dataBytes = 0L,
                        sampleRate = AudioFormatSpec.SAMPLE_RATE,
                        channels = AudioFormatSpec.CHANNEL_COUNT,
                        bitsPerSample = AudioFormatSpec.BITS_PER_SAMPLE,
                    ),
                )
                tempWavFile = file
                wavFile = raf
            } catch (_: Exception) {
                runCatching { wavFile?.close() }
                wavFile = null
                runCatching { tempWavFile?.delete() }
                tempWavFile = null
            }
        }
    }

    override fun appendWav(samples: FloatArray) {
        if (!includeWav || wavFinalized) return
        val raf = wavFile ?: return
        val needed = samples.size * PCM16_BYTES_PER_SAMPLE
        if (scratch.size < needed) scratch = ByteArray(needed)
        val written = encodePcm16Le(samples, 0, samples.size, scratch, 0)
        raf.write(scratch, 0, written)
        wavDataBytes += written
    }

    override fun finishWav(): String? {
        if (!includeWav || wavFinalized) return null
        wavFinalized = true
        val raf = wavFile ?: return null
        wavFile = null
        val temp = tempWavFile ?: return null
        return try {
            raf.seek(0L)
            raf.write(
                buildWavHeader(
                    dataBytes = wavDataBytes,
                    sampleRate = AudioFormatSpec.SAMPLE_RATE,
                    channels = AudioFormatSpec.CHANNEL_COUNT,
                    bitsPerSample = AudioFormatSpec.BITS_PER_SAMPLE,
                ),
            )
            raf.close()
            val fileName = "$baseName.wav"
            val saved = publishWavFile(temp, fileName)
            tempWavFile = null
            runCatching { temp.delete() }
            saved
        } catch (_: Exception) {
            runCatching { raf.close() }
            runCatching { temp.delete() }
            tempWavFile = null
            null
        }
    }

    override fun savePng(model: SpectrumPngModel): String? {
        if (!includePng) return null
        return try {
            val bitmap = renderSpectrumPngBitmap(model)
            val stream = ByteArrayOutputStream()
            val ok = try {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            } finally {
                bitmap.recycle()
            }
            if (!ok) return null
            publishPngBytes(stream.toByteArray(), "$baseName.png")
        } catch (_: Exception) {
            null
        }
    }

    override fun cancel() {
        if (closed) return
        closed = true
        runCatching { wavFile?.close() }
        wavFile = null
        val temp = tempWavFile
        tempWavFile = null
        if (temp != null) {
            runCatching { temp.delete() }
        }
    }

    /** Publishes the finalized temp WAV file to Music or the fallback. */
    private fun publishWavFile(temp: File, fileName: String): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return publishWavMediaStore(temp, fileName)
                ?: saveAppSpecific(Environment.DIRECTORY_MUSIC, fileName) { target ->
                    temp.copyTo(target, overwrite = true)
                }
        }
        if (hasLegacyStoragePermission()) {
            publishLegacyPublicWav(temp, fileName)?.let { return it }
        }
        return saveAppSpecific(Environment.DIRECTORY_MUSIC, fileName) { target ->
            temp.copyTo(target, overwrite = true)
        }
    }

    /** Publishes the PNG bytes to Pictures or the fallback. */
    private fun publishPngBytes(bytes: ByteArray, fileName: String): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return publishPngMediaStore(bytes, fileName)
                ?: saveAppSpecific(Environment.DIRECTORY_PICTURES, fileName) { target ->
                    target.writeBytes(bytes)
                }
        }
        if (hasLegacyStoragePermission()) {
            publishLegacyPublicPng(bytes, fileName)?.let { return it }
        }
        return saveAppSpecific(Environment.DIRECTORY_PICTURES, fileName) { target ->
            target.writeBytes(bytes)
        }
    }

    /** API 29+ MediaStore publish of the WAV file. */
    private fun publishWavMediaStore(temp: File, fileName: String): String? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/TuneKit")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
        } catch (_: Exception) {
            null
        } ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { output ->
                temp.inputStream().use { input -> input.copyTo(output) }
            } ?: error("No output stream")
            val done = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, done, null, null)
            "Music/TuneKit/$fileName"
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    /** API 29+ MediaStore publish of the PNG file. */
    private fun publishPngMediaStore(bytes: ByteArray, fileName: String): String? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/TuneKit")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        } catch (_: Exception) {
            null
        } ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { output -> output.write(bytes) }
                ?: error("No output stream")
            val done = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, done, null, null)
            "Pictures/TuneKit/$fileName"
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    /** API 24–28 MediaStore publish into the public Music folder. */
    private fun publishLegacyPublicWav(temp: File, fileName: String): String? {
        val resolver = context.contentResolver
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
            "TuneKit",
        )
        if (!publicDir.exists() && !publicDir.mkdirs()) return null
        val target = File(publicDir, fileName)
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
                put(MediaStore.MediaColumns.DATA, target.absolutePath)
            }
            val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { output ->
                    temp.inputStream().use { input -> input.copyTo(output) }
                } ?: error("No output stream")
                return "Music/TuneKit/$fileName"
            }
        } catch (_: Exception) {
            // Fall through to a direct file copy with a media scan.
        }
        return try {
            temp.copyTo(target, overwrite = true)
            MediaScannerConnection.scanFile(
                context,
                arrayOf(target.absolutePath),
                arrayOf("audio/wav"),
                null,
            )
            "Music/TuneKit/$fileName"
        } catch (_: Exception) {
            null
        }
    }

    /** API 24–28 MediaStore publish into the public Pictures folder. */
    private fun publishLegacyPublicPng(bytes: ByteArray, fileName: String): String? {
        val resolver = context.contentResolver
        val publicDir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            "TuneKit",
        )
        if (!publicDir.exists() && !publicDir.mkdirs()) return null
        val target = File(publicDir, fileName)
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.DATA, target.absolutePath)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { output -> output.write(bytes) }
                    ?: error("No output stream")
                return "Pictures/TuneKit/$fileName"
            }
        } catch (_: Exception) {
            // Fall through to a direct file copy with a media scan.
        }
        return try {
            target.writeBytes(bytes)
            MediaScannerConnection.scanFile(
                context,
                arrayOf(target.absolutePath),
                arrayOf("image/png"),
                null,
            )
            "Pictures/TuneKit/$fileName"
        } catch (_: Exception) {
            null
        }
    }

    /** Saves into the app-specific external media directory. */
    private fun saveAppSpecific(
        directoryType: String,
        fileName: String,
        write: (File) -> Unit,
    ): String? = try {
        val base = context.getExternalFilesDir(directoryType) ?: File(context.filesDir, directoryType)
        val dir = File(base, "TuneKit")
        if (!dir.exists() && !dir.mkdirs()) return null
        val target = File(dir, fileName)
        write(target)
        target.absolutePath
    } catch (_: Exception) {
        null
    }

    /** Whether the legacy storage permission is granted. */
    private fun hasLegacyStoragePermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
}

/**
 * Renders the standalone PNG waterfall image with axes, labels, colorbar
 * and duration header. Intended to run on a background thread after the
 * recording stops.
 */
private fun renderSpectrumPngBitmap(model: SpectrumPngModel): Bitmap {
    val width = PNG_WIDTH
    val height = PNG_HEIGHT
    val plotLeft = PNG_LEFT.roundToInt()
    val plotTop = PNG_TOP.roundToInt()
    val plotWidth = (width - PNG_LEFT - PNG_RIGHT).roundToInt().coerceAtLeast(1)
    val plotHeight = (height - PNG_TOP - PNG_BOTTOM).roundToInt().coerceAtLeast(1)
    val plotRight = plotLeft + plotWidth
    val plotBottom = plotTop + plotHeight

    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.BLACK)

    val mapPixels = renderSpectrumPngMapPixels(model, plotWidth, plotHeight)
    val mapBitmap = Bitmap.createBitmap(mapPixels, plotWidth, plotHeight, Bitmap.Config.ARGB_8888)
    canvas.drawBitmap(mapBitmap, plotLeft.toFloat(), plotTop.toFloat(), null)
    mapBitmap.recycle()

    val gridPaint = Paint().apply {
        color = Color.rgb(66, 66, 66)
        strokeWidth = 2f
        style = Paint.Style.STROKE
    }
    val textPaint = Paint().apply {
        color = Color.rgb(158, 158, 158)
        textSize = 20f
        typeface = Typeface.MONOSPACE
        isAntiAlias = true
    }
    val titlePaint = Paint().apply {
        color = Color.WHITE
        textSize = 24f
        typeface = Typeface.MONOSPACE
        isAntiAlias = true
    }

    canvas.drawRect(
        plotLeft.toFloat(),
        plotTop.toFloat(),
        plotRight.toFloat(),
        plotBottom.toFloat(),
        gridPaint,
    )

    // Frequency axis: grid lines and bottom labels.
    val axis = FrequencyAxis(model.scale)
    for (hz in frequencyAxisTicks(model.scale)) {
        val x = plotLeft + axis.fractionOf(hz) * plotWidth
        canvas.drawLine(x, plotTop.toFloat(), x, plotBottom.toFloat(), gridPaint)
        val label = formatFrequencyTick(hz)
        val labelWidth = textPaint.measureText(label)
        canvas.drawText(
            label,
            (x - labelWidth / 2f).coerceIn(0f, (width - labelWidth).coerceAtLeast(0f)),
            plotBottom + 28f,
            textPaint,
        )
    }

    // Time axis: elapsed time from the oldest row at the top to the newest
    // at the bottom, with horizontal grid lines and left-side labels.
    val duration = model.durationSeconds.coerceAtLeast(0.001f)
    for (index in 0..4) {
        val fraction = index / 4f
        val y = plotTop + fraction * plotHeight
        canvas.drawLine(plotLeft.toFloat(), y, plotRight.toFloat(), y, gridPaint)
        val seconds = duration * fraction
        val label = if (duration >= 20f) {
            "${seconds.roundToInt()}s"
        } else {
            String.format(Locale.US, "%.1fs", seconds)
        }
        val labelWidth = textPaint.measureText(label)
        canvas.drawText(
            label,
            (plotLeft - 12f - labelWidth).coerceAtLeast(0f),
            (y + 7f).coerceIn(plotTop + 7f, plotBottom + 7f),
            textPaint,
        )
    }

    // Colorbar: black at the floor (bottom) to white at 0 dBFS (top).
    val barX = plotRight + 10f
    val barWidth = 24f
    val colorPaint = Paint()
    for (row in 0 until plotHeight) {
        val fraction = row.toFloat() / (plotHeight - 1).coerceAtLeast(1)
        val gray = ((1f - fraction) * 255f).roundToInt().coerceIn(0, 255)
        colorPaint.color = Color.rgb(gray, gray, gray)
        canvas.drawRect(barX, plotTop + row.toFloat(), barX + barWidth, plotTop + row + 1f, colorPaint)
    }
    canvas.drawRect(barX, plotTop.toFloat(), barX + barWidth, plotBottom.toFloat(), gridPaint)
    for (level in dbGridLevels(model.floorDb, model.dbfsScale)) {
        val fraction = dbfsPosition(level, model.floorDb, model.dbfsScale)
        val y = plotTop + fraction * plotHeight
        canvas.drawLine(barX - 6f, y, barX, y, gridPaint)
        val label = formatDbfsTick(level)
        canvas.drawText(
            label,
            barX + barWidth + 8f,
            (y + 7f).coerceIn(plotTop + 7f, plotBottom + 7f),
            textPaint,
        )
    }
    canvas.drawText("dBFS", barX, plotTop - 14f, textPaint)

    // Header with the duration timer.
    val timer = formatRecordingTimer(model.durationSeconds.roundToInt().coerceAtLeast(0))
    canvas.drawText("TuneKit  $timer", plotLeft.toFloat(), plotTop - 22f, titlePaint)
    return bitmap
}
