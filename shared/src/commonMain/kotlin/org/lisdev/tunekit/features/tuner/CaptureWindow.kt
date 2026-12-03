package org.lisdev.tunekit.features.tuner

/**
 * Sliding PCM window of the measurement pipeline.
 *
 * Chunks of arbitrary length are appended with [appendChunk]; every time
 * the window is full it is handed to the caller and advanced by [hop]
 * samples, so consecutive windows overlap by `windowSize - hop` samples.
 * The buffer is reused between windows and chunks, keeping the streaming
 * pipeline allocation-free after construction.
 *
 * The window is pure Kotlin and owns no audio or coroutine state, so the
 * overlap/hop behaviour is unit-testable with synthetic sample sequences.
 *
 * @param windowSize Number of samples in one analysis window.
 * @param hop Number of samples the window advances after each analysis.
 */
internal class CaptureWindow(
    private val windowSize: Int,
    private val hop: Int,
) {

    init {
        require(windowSize > 0) { "Window size must be positive: $windowSize" }
        require(hop > 0 && hop < windowSize) {
            "Hop must fit into the window: hop=$hop, windowSize=$windowSize"
        }
    }

    /** Reused sample buffer; only the trailing [fill] samples are valid. */
    private val buffer = FloatArray(windowSize)

    /** Number of valid samples at the tail of [buffer]. */
    private var fill = 0

    /**
     * Appends [input] to the window.
     *
     * A full window is passed to [onWindow] and then slid by [hop]; an
     * oversized chunk may produce several windows. The array passed to
     * [onWindow] is the internal buffer and must not be retained after the
     * callback returns.
     *
     * @param input Mono PCM chunk normalized to `-1f..1f`.
     * @param onWindow Callback invoked once per full analysis window.
     */
    fun appendChunk(input: FloatArray, onWindow: (FloatArray) -> Unit) {
        if (input.isEmpty()) return
        var cursor = 0
        while (true) {
            val room = windowSize - fill
            val take = minOf(room, input.size - cursor)
            if (take > 0) {
                input.copyInto(buffer, fill, cursor, cursor + take)
                cursor += take
                fill += take
            }
            if (fill < windowSize) return
            onWindow(buffer)
            buffer.copyInto(buffer, 0, hop, windowSize)
            fill = windowSize - hop
        }
    }
}
