package com.watchbridge.health

import android.util.Base64
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A 30-second single-lead recording, like the watch's own ECG app makes: the finger on the
 * top key closes the circuit across the heart. Samples come about 500 a second.
 */
class Ecg {
    private val samples = ArrayList<Float>(20_000)
    private var firstAt = 0L
    private var lastAt = 0L
    private var settling = 0
    private var offSince = 0L

    val started get() = samples.isNotEmpty()
    val count get() = samples.size
    val seconds get() = if (samples.isEmpty()) 0f else (lastAt - firstAt) / 1000f
    val progress get() = (seconds / LENGTH).coerceIn(0f, 0.99f)
    val isDone get() = seconds >= LENGTH

    fun add(at: Long, mv: Float) {
        offSince = 0
        // The first two seconds after the finger lands are the circuit settling
        if (settling < SETTLE) {
            settling++
            return
        }
        if (samples.isEmpty()) firstAt = at
        lastAt = at
        samples += mv
    }

    /** A short lift is fine; a long one starts the recording again. */
    fun touchLost() {
        val now = System.currentTimeMillis()
        if (offSince == 0L) offSince = now
        if (now - offSince > 2000) {
            samples.clear()
            settling = 0
        }
    }

    /** The values, and the trace for the iPhone's PDF: microvolts at about 250 a second. */
    fun result(): Pair<Map<String, Number>, JSONObject>? {
        if (samples.size < 1000) return null
        val hz = samples.size / seconds
        val step = if (hz > 400) 2 else 1
        val trace = samples.chunked(step) { it.average().toFloat() }
        val rate = hz / step
        val bytes = ByteBuffer.allocate(trace.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        trace.forEach { bytes.putShort((it * 1000).roundToInt().coerceIn(-32767, 32767).toShort()) }
        val values = buildMap<String, Number> {
            put("seconds", seconds.roundToInt())
            heartRate(trace, rate)?.let { put("hr", it) }
        }
        val extra = JSONObject()
            .put("hz", (rate * 10).roundToInt() / 10f)
            .put("trace", Base64.encodeToString(bytes.array(), Base64.NO_WRAP))
        return values to extra
    }

    companion object {
        const val LENGTH = 30f
        private const val SETTLE = 1000

        /** The trace minus its slow drift: each value less the average of the 0.6 s around it. */
        fun withoutDrift(trace: List<Float>, hz: Float): List<Float> {
            val half = (hz * 0.3f).toInt().coerceAtLeast(1)
            val sums = DoubleArray(trace.size + 1)
            trace.forEachIndexed { i, v -> sums[i + 1] = sums[i] + v }
            return trace.indices.map { i ->
                val from = maxOf(0, i - half)
                val to = minOf(trace.size, i + half + 1)
                (trace[i] - (sums[to] - sums[from]) / (to - from)).toFloat()
            }
        }

        /** From the R peaks: the tall spikes, at least 0.3 s apart. */
        fun heartRate(trace: List<Float>, hz: Float): Int? {
            if (trace.size < hz * 5) return null
            // The baseline wanders by several millivolts over 30 s, more than the R peaks rise
            val centred = withoutDrift(trace, hz)
            // The peaks point up or down depending on the arm the watch is on. Percentiles, not the
            // extremes, so one spike as the finger lands can't turn the whole trace over
            val sorted = centred.sorted()
            val up = sorted[(sorted.size * 0.99).toInt()]
            val down = -sorted[(sorted.size * 0.01).toInt()]
            val signal = if (down > up * 1.3f) centred.map { -it } else centred
            val high = signal.sortedDescending()[(signal.size * 0.01).toInt()]
            val threshold = high * 0.55f
            val gap = (hz * 0.3f).toInt()
            val peaks = mutableListOf<Int>()
            var i = 1
            while (i < signal.size - 1) {
                if (signal[i] > threshold && signal[i] >= signal[i - 1] && signal[i] >= signal[i + 1]) {
                    // The top of this spike, within the gap
                    val end = minOf(signal.size, i + gap)
                    val top = (i until end).maxBy { signal[it] }
                    if (peaks.isEmpty() || top - peaks.last() >= gap) peaks += top
                    i = top + gap
                } else i++
            }
            if (peaks.size < 4) return null
            val intervals = peaks.zipWithNext { a, b -> (b - a) / hz }.sorted()
            val median = intervals[intervals.size / 2]
            val rate = (60 / median).roundToInt()
            return rate.takeIf { it in 30..220 && intervals.count { abs(it - median) < median * 0.3f } >= intervals.size / 2 }
        }
    }
}
