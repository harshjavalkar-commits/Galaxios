package com.watchbridge.health

import android.util.Base64
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * On-watch single-lead ECG rhythm screening category (open-source signal analysis for fitness
 * and wellness reference only — not a medical device or clinical diagnosis).
 */
enum class EcgRhythm(val code: Int) {
    INCONCLUSIVE(0),
    SINUS(1),
    LOW_HR(2),
    HIGH_HR(3),
    IRREGULAR(4),
    BORDERLINE(5);

    companion object {
        fun fromCode(code: Int?): EcgRhythm = entries.firstOrNull { it.code == code } ?: INCONCLUSIVE
    }
}

/** Summary produced by [Ecg.analyze] from a single-lead recording. */
data class EcgAnalysis(
    val hr: Int?,
    val minHr: Int?,
    val maxHr: Int?,
    val rhythm: EcgRhythm,
    val regularity: Int,
    val beats: Int
)

/** Real-time UI snapshot emitted at ~20 FPS while an ECG is recording. */
data class EcgLiveSnapshot(
    val wave: FloatArray,
    val leadOn: Boolean,
    val settling: Boolean,
    val liveHr: Int?,
    val remainingSeconds: Int
)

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

    // Real-time causal bandpass + 50/60 Hz notch + 5x decimator (~500 Hz -> ~100 Hz) for live Watch waveform
    private val liveRing = FloatArray(LIVE_WINDOW)
    private var liveHead = 0
    private var liveFilled = 0
    private var hpInit = false
    private var hpPrevX = 0f
    private var hpPrevY = 0f
    // Causal biquad notch states at ~500 Hz to eliminate 50 Hz / 60 Hz hum BEFORE 100 Hz decimation
    private val notch50 = BiquadNotch(sampleHz = 500.0, freqHz = 50.0, q = 8.0)
    private val notch60 = BiquadNotch(sampleHz = 500.0, freqHz = 60.0, q = 8.0)
    private var decSum = 0f
    private var decCount = 0
    private var liveGain = 0f
    private var lockedFlip = 0f // 0 = undecided, +1 or -1 once locked
    private var cachedLiveHr: Int? = null
    private var lastHrSampleCount = 0

    @get:Synchronized val started get() = samples.isNotEmpty()
    @get:Synchronized val isSettling get() = settling in 1 until SETTLE
    @get:Synchronized val count get() = samples.size
    @get:Synchronized val seconds get() = if (samples.isEmpty()) 0f else (lastAt - firstAt) / 1000f
    @get:Synchronized val progress get() = (seconds / LENGTH).coerceIn(0f, 0.99f)
    @get:Synchronized val isDone get() = seconds >= LENGTH

    @Synchronized
    fun add(at: Long, mv: Float) {
        offSince = 0
        pushLiveSample(mv)
        // The first two seconds after the finger lands are the circuit settling
        if (settling < SETTLE) {
            settling++
            return
        }
        if (samples.isEmpty()) firstAt = at
        lastAt = at
        samples += mv
        maybeUpdateLiveHr()
    }

    /** A short lift is fine; a long one starts the recording again. */
    @Synchronized
    fun touchLost() {
        val now = System.currentTimeMillis()
        if (offSince == 0L) offSince = now
        // Feed flat baseline into the live scroll so the trace visually flattens when finger lifts
        pushFlatPoint()
        if (now - offSince > 2000) {
            samples.clear()
            settling = 0
            cachedLiveHr = null
            lastHrSampleCount = 0
            hpInit = false
            notch50.reset()
            notch60.reset()
            liveGain = 0f
            lockedFlip = 0f
        }
    }

    /** Returns a normalized [-1f..1f] ~2.8-second live scrolling trace for the Watch Canvas. */
    @Synchronized
    fun liveSnapshot(leadOn: Boolean): EcgLiveSnapshot {
        val raw = FloatArray(LIVE_WINDOW)
        if (liveFilled > 0) {
            val count = minOf(liveFilled, LIVE_WINDOW)
            val startOffset = LIVE_WINDOW - count
            val oldest = (liveHead - count + LIVE_WINDOW) % LIVE_WINDOW
            for (i in 0 until count) {
                raw[startOffset + i] = liveRing[(oldest + i) % LIVE_WINDOW]
            }
        }

        // Fast 0.45 s rolling baseline removal locks the trace flat onto the center grid line
        val flat = withoutDrift(raw.asList(), hz = 100f, windowSec = 0.45f)

        // Light 3-tap binomial smooth keeps 100 Hz trace crisp without blunting QRS spikes
        val smoothed = FloatArray(LIVE_WINDOW) { i ->
            val p = flat[maxOf(0, i - 1)]
            val c = flat[i]
            val n = flat[minOf(LIVE_WINDOW - 1, i + 1)]
            0.25f * p + 0.5f * c + 0.25f * n
        }

        // Lock polarity once steady contact is established (never flip back and forth every 50 ms)
        val sorted = smoothed.sortedArray()
        val p98 = sorted[(LIVE_WINDOW * 0.98).toInt().coerceIn(0, LIVE_WINDOW - 1)]
        val p02 = sorted[(LIVE_WINDOW * 0.02).toInt().coerceIn(0, LIVE_WINDOW - 1)]
        if (lockedFlip == 0f && liveFilled >= 140 && maxOf(abs(p98), abs(p02)) > 0.20f) {
            lockedFlip = if (-p02 > p98 * 1.35f) -1f else 1f
        }
        val flip = if (lockedFlip != 0f) lockedFlip else 1f

        // Robust 99th/1st percentile peak (capped to ignore motion spikes) with noise floor + gentle slew
        val targetGain = maxOf(abs(p98), abs(p02), 0.24f).coerceAtMost(2.5f)
        liveGain = if (liveGain <= 0f) targetGain else (liveGain * 0.90f + targetGain * 0.10f)
        val denom = (liveGain * 1.15f).coerceAtLeast(0.28f)

        val norm = FloatArray(LIVE_WINDOW) { i ->
            val v = (smoothed[i] * flip) / denom
            // Soft-limit extreme landing/motion spikes so normal beats stay steady
            when {
                v > 1f -> 1f
                v < -1f -> -1f
                else -> v
            }
        }

        val rem = (LENGTH - seconds).roundToInt().coerceIn(0, LENGTH.toInt())
        return EcgLiveSnapshot(
            wave = norm,
            leadOn = leadOn,
            settling = leadOn && samples.isEmpty(),
            liveHr = cachedLiveHr,
            remainingSeconds = rem
        )
    }

    private fun pushLiveSample(mv: Float) {
        val hp = if (!hpInit) {
            hpInit = true
            hpPrevX = mv
            hpPrevY = 0f
            0f
        } else {
            val y = LIVE_HP_ALPHA * (hpPrevY + mv - hpPrevX)
            hpPrevX = mv
            hpPrevY = y
            y
        }
        // Reject 50 Hz and 60 Hz mains hum BEFORE 5x decimation so it cannot alias into the 100 Hz stream
        val clean = notch60.process(notch50.process(hp.toDouble())).toFloat()
        decSum += clean
        decCount++
        if (decCount >= LIVE_DECIMATE) {
            liveRing[liveHead] = decSum / decCount
            liveHead = (liveHead + 1) % LIVE_WINDOW
            if (liveFilled < LIVE_WINDOW) liveFilled++
            decSum = 0f
            decCount = 0
        }
    }

    private class BiquadNotch(sampleHz: Double, freqHz: Double, q: Double) {
        private val b0: Double
        private val b1: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0
        private var init = false

        init {
            val w0 = 2.0 * PI * freqHz / sampleHz
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = 1.0 / a0
            b1 = (-2.0 * cosW0) / a0
            b2 = 1.0 / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun reset() {
            init = false
            x1 = 0.0; x2 = 0.0; y1 = 0.0; y2 = 0.0
        }

        fun process(x0: Double): Double {
            if (!init) {
                init = true
                x1 = x0; x2 = x0; y1 = x0; y2 = x0
                return x0
            }
            val y0 = b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x0
            y2 = y1; y1 = y0
            return y0
        }
    }

    private fun pushFlatPoint() {
        decSum = 0f
        decCount = 0
        liveRing[liveHead] = 0f
        liveHead = (liveHead + 1) % LIVE_WINDOW
        if (liveFilled < LIVE_WINDOW) liveFilled++
    }

    private fun maybeUpdateLiveHr() {
        val n = samples.size
        if (n < 1800 || n - lastHrSampleCount < 450 || seconds < 3.5f) return
        lastHrSampleCount = n
        val hz = n / seconds
        if (hz < 100f || hz > 1000f) return
        val windowSamples = minOf(n, (hz * 7f).toInt())
        val step = if (hz > 400f) 2 else 1
        val sub = ArrayList<Float>(windowSamples / step + 1)
        var i = n - windowSamples
        while (i + step <= n) {
            var s = 0f
            for (k in 0 until step) s += samples[i + k]
            sub += s / step
            i += step
        }
        val rate = hz / step
        val clean = prepareForPdf(sub, rate)
        val peaks = detectRPeaks(clean, rate)
        if (peaks.size >= 4) {
            val rrs = peaks.zipWithNext { a, b -> (b - a) / rate }.filter { it in 0.30f..2.0f }
            if (rrs.size >= 3) {
                val med = rrs.sorted()[rrs.size / 2]
                val hr = (60f / med).roundToInt()
                if (hr in 30..220) cachedLiveHr = hr
            }
        }
    }

    /** The values, and the trace for the iPhone's PDF: microvolts at about 250 a second. */
    @Synchronized
    fun result(): Pair<Map<String, Number>, JSONObject>? {
        if (samples.size < 1000) return null
        val hz = samples.size / seconds
        val step = if (hz > 400) 2 else 1
        val trace = samples.chunked(step) { it.average().toFloat() }
        val rate = hz / step
        val clean = prepareForPdf(trace, rate)
        val analysis = analyzeClean(clean, rate)
        val bytes = ByteBuffer.allocate(clean.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        clean.forEach { bytes.putShort((it * 1000).roundToInt().coerceIn(-32767, 32767).toShort()) }
        val values = buildMap<String, Number> {
            put("seconds", seconds.roundToInt())
            analysis.hr?.let { put("hr", it) }
            analysis.minHr?.let { put("minHr", it) }
            analysis.maxHr?.let { put("maxHr", it) }
            put("rhythm", analysis.rhythm.code)
            put("regularity", analysis.regularity)
            put("beats", analysis.beats)
        }
        val extra = JSONObject()
            .put("hz", (rate * 10).roundToInt() / 10f)
            .put("trace", Base64.encodeToString(bytes.array(), Base64.NO_WRAP))
        return values to extra
    }

    companion object {
        const val LENGTH = 30f
        private const val SETTLE = 1000
        const val LIVE_WINDOW = 280
        private const val LIVE_DECIMATE = 5
        private const val LIVE_HP_ALPHA = 0.990f

        /**
         * Downsamples a cleaned 16-bit little-endian Base64 ECG trace into a normalized [-1f..1f]
         * waveform suitable for smooth scrolling preview on the watch screen.
         */
        fun decodePreviewStrip(traceBase64: String, targetPoints: Int = 600): FloatArray? {
            val rawBytes = runCatching { Base64.decode(traceBase64, Base64.DEFAULT) }.getOrNull() ?: return null
            val n = rawBytes.size / 2
            if (n < 20) return null
            val buf = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN)
            val mv = FloatArray(n) { buf.short / 1000f }
            return downsamplePeakPreserving(mv, targetPoints)
        }

        /**
         * Peak-preserving downsampler: within each bucket keeps the sample furthest from zero
         * so sharp QRS spikes remain razor-crisp on small watch screens.
         */
        fun downsamplePeakPreserving(mv: FloatArray, targetPoints: Int = 600): FloatArray {
            if (mv.isEmpty()) return FloatArray(0)
            val outLen = minOf(mv.size, targetPoints.coerceAtLeast(32))
            val out = FloatArray(outLen)
            val step = mv.size.toFloat() / outLen
            for (i in 0 until outLen) {
                val from = (i * step).toInt().coerceIn(0, mv.size - 1)
                val to = ((i + 1) * step).toInt().coerceIn(from + 1, mv.size)
                var extreme = mv[from]
                for (j in from + 1 until to) {
                    if (abs(mv[j]) > abs(extreme)) extreme = mv[j]
                }
                out[i] = extreme
            }
            val sorted = out.sortedArray()
            val p99 = abs(sorted[(outLen * 0.99).toInt().coerceIn(0, outLen - 1)])
            val p01 = abs(sorted[(outLen * 0.01).toInt().coerceIn(0, outLen - 1)])
            val scale = (maxOf(p99, p01, 0.35f) * 1.15f)
            return FloatArray(outLen) { (out[it] / scale).coerceIn(-1f, 1f) }
        }

        /** The trace minus its slow drift: each value less the average of the window around it. */
        fun withoutDrift(trace: List<Float>, hz: Float, windowSec: Float = 0.6f): List<Float> {
            val half = (hz * windowSec * 0.5f).toInt().coerceAtLeast(1)
            val sums = DoubleArray(trace.size + 1)
            trace.forEachIndexed { i, v -> sums[i + 1] = sums[i] + v }
            return trace.indices.map { i ->
                val from = maxOf(0, i - half)
                val to = minOf(trace.size, i + half + 1)
                (trace[i] - (sums[to] - sums[from]) / (to - from)).toFloat()
            }
        }

        /**
         * Zero-phase (forward-backward) biquad notch filter at [freqHz] to remove AC mains hum
         * (50 Hz or 60 Hz) without distorting QRS phase or peak amplitude.
         */
        fun notchZeroPhase(trace: List<Float>, hz: Float, freqHz: Float, q: Float = 10f): List<Float> {
            if (trace.size < 16 || hz <= freqHz * 2.1f) return trace
            val w0 = 2.0 * PI * freqHz / hz
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            val b0 = 1.0 / a0
            val b1 = (-2.0 * cosW0) / a0
            val b2 = 1.0 / a0
            val a1 = (-2.0 * cosW0) / a0
            val a2 = (1.0 - alpha) / a0

            fun pass(input: DoubleArray): DoubleArray {
                val out = DoubleArray(input.size)
                var x1 = input[0]
                var x2 = input[0]
                var y1 = input[0]
                var y2 = input[0]
                for (i in input.indices) {
                    val x0 = input[i]
                    val y0 = b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                    out[i] = y0
                    x2 = x1; x1 = x0
                    y2 = y1; y1 = y0
                }
                return out
            }

            val fwd = pass(DoubleArray(trace.size) { trace[it].toDouble() })
            fwd.reverse()
            val bwd = pass(fwd)
            bwd.reverse()
            return bwd.map { it.toFloat() }
        }

        /** Removes both 50 Hz and 60 Hz AC mains interference cleanly. */
        fun notchMains(trace: List<Float>, hz: Float): List<Float> =
            notchZeroPhase(notchZeroPhase(trace, hz, 50f), hz, 60f)

        /**
         * Prepares the trace for the iPhone's 10 mm/mV PDF and rhythm screening:
         * 1. Removes the Watch6 DC offset (>32.7 mV would otherwise saturate Int16 to a flat line)
         *    and slow baseline drift using a 0.8 s moving average that preserves P/QRS/T waves.
         * 2. Auto-flips inverted polarity (other wrist) using 1st/99th percentiles.
         * 3. Removes 50/60 Hz AC mains hum via zero-phase notch filtering.
         * 4. Applies a light 3-point binomial filter to remove ADC fuzz while keeping R-peaks sharp.
         */
        fun prepareForPdf(trace: List<Float>, hz: Float): List<Float> {
            if (trace.size < 10) return trace
            val detrended = withoutDrift(trace, hz, windowSec = 0.8f)
            val sorted = detrended.sorted()
            val up = sorted[(sorted.size * 0.99).toInt()]
            val down = -sorted[(sorted.size * 0.01).toInt()]
            val oriented = if (down > up * 1.3f) detrended.map { -it } else detrended
            val notched = notchMains(oriented, hz)
            return notched.indices.map { i ->
                val prev = notched[maxOf(0, i - 1)]
                val curr = notched[i]
                val next = notched[minOf(notched.size - 1, i + 1)]
                0.25f * prev + 0.5f * curr + 0.25f * next
            }
        }

        /**
         * Pan-Tompkins-style QRS R-peak detector on an already detrended, upright trace:
         * 1. 70 ms moving-average high-pass removes low-frequency T-waves and motion drift.
         * 2. Five-point derivative emphasizes steep QRS slopes over broad rounded T-waves.
         * 3. Squaring + 100 ms moving-window integration builds the QRS energy envelope.
         * 4. Thresholded against the robust 97th percentile (immune to single landing spikes),
         *    then snapped to the local R-peak maximum within ±60 ms.
         */
        internal fun detectRPeaks(signal: List<Float>, hz: Float): List<Int> {
            val n = signal.size
            if (n < (hz * 5).toInt()) return emptyList()

            // 1. Short high-pass (~70 ms window) to suppress T-waves and residual drift
            val halfHp = (hz * 0.035f).toInt().coerceAtLeast(1)
            val sums = DoubleArray(n + 1)
            for (i in 0 until n) sums[i + 1] = sums[i] + signal[i]
            val hp = FloatArray(n) { i ->
                val from = maxOf(0, i - halfHp)
                val to = minOf(n, i + halfHp + 1)
                (signal[i] - (sums[to] - sums[from]) / (to - from)).toFloat()
            }

            // 2. Five-point derivative + squaring
            val sq = DoubleArray(n)
            val scale = hz / 8.0
            for (i in 2 until n - 2) {
                val d = (-hp[i - 2] - 2.0 * hp[i - 1] + 2.0 * hp[i + 1] + hp[i + 2]) * scale
                sq[i] = d * d
            }

            // 3. Moving-window integration (~100 ms)
            val halfWin = (hz * 0.05f).toInt().coerceAtLeast(1)
            val sqSums = DoubleArray(n + 1)
            for (i in 0 until n) sqSums[i + 1] = sqSums[i] + sq[i]
            val mwi = DoubleArray(n) { i ->
                val from = maxOf(0, i - halfWin)
                val to = minOf(n, i + halfWin + 1)
                (sqSums[to] - sqSums[from]) / (to - from)
            }

            // 4. Robust 97th-percentile threshold
            val sortedMwi = mwi.sortedArray()
            val ref = sortedMwi[(n * 0.97).toInt().coerceIn(0, n - 1)]
            if (ref <= 1.0) return emptyList()
            val threshold = ref * 0.22
            val gap = (hz * 0.32f).toInt().coerceAtLeast(1)
            val snapHalf = (hz * 0.06f).toInt().coerceAtLeast(1)

            val peaks = mutableListOf<Int>()
            var i = 1
            while (i < n - 1) {
                if (mwi[i] > threshold && mwi[i] >= mwi[i - 1] && mwi[i] >= mwi[i + 1]) {
                    val end = minOf(n, i + gap)
                    var top = i
                    for (j in i + 1 until end) if (mwi[j] > mwi[top]) top = j
                    // Snap to exact R-peak in the original cleaned signal within ±60 ms
                    val rStart = maxOf(0, top - snapHalf)
                    val rEnd = minOf(n, top + snapHalf + 1)
                    var rIdx = rStart
                    for (j in rStart + 1 until rEnd) if (signal[j] > signal[rIdx]) rIdx = j
                    if (peaks.isEmpty() || rIdx - peaks.last() >= gap) peaks += rIdx
                    i = top + gap
                } else {
                    i++
                }
            }
            return peaks
        }

        /** Full rhythm screening on a raw trace (handles DC offset, drift, polarity, and mains hum). */
        fun analyze(trace: List<Float>, hz: Float): EcgAnalysis {
            if (trace.size < hz * 5) {
                return EcgAnalysis(null, null, null, EcgRhythm.INCONCLUSIVE, 0, 0)
            }
            return analyzeClean(prepareForPdf(trace, hz), hz)
        }

        /** Rhythm screening on a trace already prepared by [prepareForPdf]. */
        internal fun analyzeClean(clean: List<Float>, hz: Float): EcgAnalysis {
            if (clean.size < hz * 5) {
                return EcgAnalysis(null, null, null, EcgRhythm.INCONCLUSIVE, 0, 0)
            }

            val peaks = detectRPeaks(clean, hz)
            if (peaks.size < 6) {
                return EcgAnalysis(null, null, null, EcgRhythm.INCONCLUSIVE, 0, peaks.size)
            }

            // Physiological RR intervals in seconds (300 ms .. 2000 ms -> 30..200 bpm)
            val allRr = peaks.zipWithNext { a, b -> (b - a) / hz }
            val validRr = allRr.filter { it in 0.30f..2.00f }
            if (validRr.size < 6 || validRr.size < allRr.size * 0.65f) {
                return EcgAnalysis(null, null, null, EcgRhythm.INCONCLUSIVE, 0, peaks.size)
            }

            val sortedRr = validRr.sorted()
            val medianRr = sortedRr[sortedRr.size / 2]
            val hr = (60f / medianRr).roundToInt()
            if (hr !in 30..220) {
                return EcgAnalysis(null, null, null, EcgRhythm.INCONCLUSIVE, 0, peaks.size)
            }

            // Drop isolated missed-beat gaps (>1.65x median, i.e. 1 dropped QRS during a brief finger wobble)
            // when evaluating steady-state rhythm, while still counting them if too many beats were lost.
            val steadyRr = validRr.filter { it <= medianRr * 1.65f }
            if (steadyRr.size < 8 || steadyRr.size < validRr.size * 0.75f) {
                return EcgAnalysis(hr, null, null, EcgRhythm.INCONCLUSIVE, 0, peaks.size)
            }

            val sortedSteady = steadyRr.sorted()
            val p10Rr = sortedSteady[(sortedSteady.size * 0.10).toInt()]
            val p90Rr = sortedSteady[((sortedSteady.size - 1) * 0.90).toInt()]
            val minHr = (60f / p90Rr).roundToInt().coerceIn(30, 220)
            val maxHr = (60f / p10Rr).roundToInt().coerceIn(30, 220)

            fun windowMetrics(rr: List<Float>): Triple<Float, Float, Float> {
                val mean = rr.average()
                val med = rr.sorted()[rr.size / 2]
                val sdnn = sqrt(rr.sumOf { (it - mean) * (it - mean) } / (rr.size - 1))
                val cv = (sdnn / mean).toFloat()
                val rmssd = sqrt(rr.zipWithNext { a, b -> ((b - a) * (b - a)).toDouble() }.average())
                val nRmssd = (rmssd / mean).toFloat()
                val jumps = rr.zipWithNext { a, b -> abs(b - a) / med }
                val irreg = jumps.count { it > 0.16f }.toFloat() / jumps.size.coerceAtLeast(1)
                return Triple(cv, nRmssd, irreg)
            }

            // Evaluate the cleanest consecutive 12-beat window (if available) so a brief contact
            // wobble in one strip never falsely flags a regular sinus rhythm as AFib, while true
            // persistent AFib stays irregular across every window.
            val winSize = minOf(12, steadyRr.size)
            var best = windowMetrics(steadyRr)
            if (steadyRr.size > winSize) {
                for (start in 0..(steadyRr.size - winSize)) {
                    val m = windowMetrics(steadyRr.subList(start, start + winSize))
                    if (m.first < best.first) best = m
                }
            }
            val (cv, nRmssd, irregularRatio) = best
            val regularity = (100 - (cv * 260f).roundToInt()).coerceIn(0, 100)

            val rhythm = when {
                (cv >= 0.15f && irregularRatio >= 0.35f) ||
                    (nRmssd >= 0.18f && irregularRatio >= 0.35f) -> EcgRhythm.IRREGULAR
                cv >= 0.12f && irregularRatio >= 0.20f -> EcgRhythm.BORDERLINE
                hr < 50 -> EcgRhythm.LOW_HR
                hr > 100 -> EcgRhythm.HIGH_HR
                else -> EcgRhythm.SINUS
            }

            return EcgAnalysis(
                hr = hr,
                minHr = minHr,
                maxHr = maxHr,
                rhythm = rhythm,
                regularity = regularity,
                beats = peaks.size
            )
        }

        /** From the R peaks: the tall spikes, at least 0.3 s apart. */
        fun heartRate(trace: List<Float>, hz: Float): Int? = analyze(trace, hz).hr
    }
}
