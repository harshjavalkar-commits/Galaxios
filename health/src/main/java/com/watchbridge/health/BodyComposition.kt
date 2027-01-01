package com.watchbridge.health

import kotlin.math.roundToInt

enum class RangeZone { LOW, NORMAL, HIGH }

enum class BodyType { C_SHAPE, I_SHAPE, D_SHAPE }

enum class ContactStability(val code: Int) {
    SHAKY(0),
    FAIR(1),
    STABLE(2);

    companion object {
        fun fromCode(code: Int?): ContactStability? = entries.firstOrNull { it.code == code }
    }
}

/** One raw steady-state BIA frame emitted by Samsung's BIA_ON_DEMAND tracker. */
data class BiaSample(
    val fatPct: Float,
    val fatMassKg: Float? = null,
    val leanKg: Float? = null,
    val leanPct: Float? = null,
    val muscleKg: Float? = null,
    val musclePct: Float? = null,
    val waterKg: Float? = null,
    val bmrKcal: Float? = null,
    val impedanceOhm: Float? = null,
    val phaseAngleDeg: Float? = null
)

/** Steady-state multi-frame fused BIA result with contact stability rating. */
data class BiaFusedResult(
    val fatPct: Float,
    val fatMassKg: Float?,
    val leanKg: Float?,
    val leanPct: Float?,
    val muscleKg: Float?,
    val musclePct: Float?,
    val waterKg: Float?,
    val bmrKcal: Int?,
    val impedanceOhm: Float?,
    val phaseAngleDeg: Float?,
    val impedanceSpreadOhm: Float?,
    val stability: ContactStability,
    val sampleCount: Int
)

data class MetricRange(
    val low: Float,
    val high: Float,
    val scaleMin: Float,
    val scaleMax: Float
) {
    fun zone(value: Float): RangeZone = when {
        value < low -> RangeZone.LOW
        value > high -> RangeZone.HIGH
        else -> RangeZone.NORMAL
    }

    /**
     * Maps [value] onto [0f, 1f] for a 3-segment Low | Normal | High bar,
     * where [low] lands at 1/3 and [high] lands at 2/3.
     */
    fun barPosition(value: Float): Float {
        val third = 1f / 3f
        return when {
            value <= scaleMin -> 0.02f
            value >= scaleMax -> 0.98f
            value < low -> (((value - scaleMin) / (low - scaleMin).coerceAtLeast(0.001f)) * third).coerceIn(0.02f, third)
            value <= high -> (third + ((value - low) / (high - low).coerceAtLeast(0.001f)) * third).coerceIn(third, 2f * third)
            else -> (2f * third + ((value - high) / (scaleMax - high).coerceAtLeast(0.001f)) * third).coerceIn(2f * third, 0.98f)
        }
    }
}

data class BodySummary(
    val weightKg: Float,
    val heightCm: Float?,
    val male: Boolean,
    val age: Int?,
    val bmi: Float?,
    val fatPct: Float,
    val fatMassKg: Float?,
    val muscleKg: Float?,
    val musclePct: Float?,
    val waterKg: Float?,
    val waterPct: Float?,
    val leanKg: Float?,
    val leanPct: Float?,
    val bmrKcal: Int?,
    val impedanceOhm: Float?,
    val phaseAngleDeg: Float?,
    val stability: ContactStability? = null,
    val impedanceSpreadOhm: Float? = null,
    val bmiZone: RangeZone?,
    val fatZone: RangeZone,
    val muscleZone: RangeZone?,
    val waterZone: RangeZone?,
    val bodyType: BodyType
)

object BodyComposition {
    val BMI_RANGE = MetricRange(low = 18.5f, high = 24.9f, scaleMin = 14.0f, scaleMax = 35.0f)

    fun fatRange(male: Boolean): MetricRange =
        if (male) MetricRange(low = 10.0f, high = 20.0f, scaleMin = 4.0f, scaleMax = 38.0f)
        else MetricRange(low = 18.0f, high = 28.0f, scaleMin = 10.0f, scaleMax = 44.0f)

    fun muscleRange(male: Boolean): MetricRange =
        if (male) MetricRange(low = 36.0f, high = 45.0f, scaleMin = 24.0f, scaleMax = 56.0f)
        else MetricRange(low = 28.0f, high = 36.0f, scaleMin = 18.0f, scaleMax = 46.0f)

    fun waterRange(male: Boolean): MetricRange =
        if (male) MetricRange(low = 50.0f, high = 65.0f, scaleMin = 38.0f, scaleMax = 75.0f)
        else MetricRange(low = 45.0f, high = 60.0f, scaleMin = 34.0f, scaleMax = 70.0f)

    fun bmi(heightCm: Float, weightKg: Float): Float? {
        if (heightCm <= 50f || weightKg <= 10f) return null
        val hm = heightCm / 100f
        return ((weightKg / (hm * hm)) * 10f).roundToInt() / 10f
    }

    fun classifyBodyType(fatZone: RangeZone, muscleZone: RangeZone?): BodyType = when {
        muscleZone == RangeZone.HIGH && fatZone != RangeZone.HIGH -> BodyType.D_SHAPE
        muscleZone == RangeZone.NORMAL && fatZone == RangeZone.LOW -> BodyType.D_SHAPE
        fatZone == RangeZone.HIGH && muscleZone != RangeZone.HIGH -> BodyType.C_SHAPE
        muscleZone == RangeZone.LOW && fatZone != RangeZone.LOW -> BodyType.C_SHAPE
        else -> BodyType.I_SHAPE
    }

    fun analyze(values: Map<String, Number>, fallbackProfile: Profile? = null): BodySummary? {
        val fatPct = values["fat"]?.toFloat() ?: return null
        val weightKg = values["weight"]?.toFloat()?.takeIf { it > 10f }
            ?: fallbackProfile?.weight?.takeIf { it > 10f }
            ?: return null
        val heightCm = values["height"]?.toFloat()?.takeIf { it > 50f }
            ?: fallbackProfile?.height?.takeIf { it > 50f }
        val male = values["male"]?.toInt()?.let { it != 0 } ?: fallbackProfile?.male ?: true
        val age = values["age"]?.toInt()?.takeIf { it in 5..120 } ?: fallbackProfile?.age
        val bmiVal = values["bmi"]?.toFloat()?.takeIf { it in 8f..80f }
            ?: heightCm?.let { bmi(it, weightKg) }

        val fatMassKg = values["fatMass"]?.toFloat()?.takeIf { it > 0f }
            ?: ((weightKg * fatPct / 100f) * 10f).roundToInt() / 10f
        val muscleKg = values["muscle"]?.toFloat()?.takeIf { it > 0f }
        val musclePct = values["musclePct"]?.toFloat()?.takeIf { it > 0f }
            ?: muscleKg?.let { ((it / weightKg) * 1000f).roundToInt() / 10f }
        val waterKg = values["water"]?.toFloat()?.takeIf { it > 0f }
        val waterPct = waterKg?.let { ((it / weightKg) * 1000f).roundToInt() / 10f }
        val leanKg = values["lean"]?.toFloat()?.takeIf { it > 0f }
            ?: ((weightKg - fatMassKg) * 10f).roundToInt() / 10f
        val leanPct = values["leanPct"]?.toFloat()?.takeIf { it > 0f }
            ?: ((leanKg / weightKg) * 1000f).roundToInt() / 10f
        val bmrKcal = values["bmr"]?.toFloat()?.roundToInt()?.takeIf { it > 0 }
        val impedanceOhm = values["impedance"]?.toFloat()?.takeIf { it > 0f }
        val phaseAngleDeg = values["phaseAngle"]?.toFloat()?.takeIf { it != 0f }
        val stability = ContactStability.fromCode(values["stability"]?.toInt())
        val impedanceSpreadOhm = values["impSpread"]?.toFloat()?.takeIf { it >= 0f }

        val bmiZone = bmiVal?.let { BMI_RANGE.zone(it) }
        val fatZone = fatRange(male).zone(fatPct)
        val muscleZone = musclePct?.let { muscleRange(male).zone(it) }
        val waterZone = waterPct?.let { waterRange(male).zone(it) }
        val bodyType = classifyBodyType(fatZone, muscleZone)

        return BodySummary(
            weightKg = weightKg,
            heightCm = heightCm,
            male = male,
            age = age,
            bmi = bmiVal,
            fatPct = fatPct,
            fatMassKg = fatMassKg,
            muscleKg = muscleKg,
            musclePct = musclePct,
            waterKg = waterKg,
            waterPct = waterPct,
            leanKg = leanKg,
            leanPct = leanPct,
            bmrKcal = bmrKcal,
            impedanceOhm = impedanceOhm,
            phaseAngleDeg = phaseAngleDeg,
            stability = stability,
            impedanceSpreadOhm = impedanceSpreadOhm,
            bmiZone = bmiZone,
            fatZone = fatZone,
            muscleZone = muscleZone,
            waterZone = waterZone,
            bodyType = bodyType
        )
    }

    /**
     * Fuses steady-state BIA frames (progress >= 45%) using a trimmed median to eliminate
     * end-of-scan finger-twitch jitter and grades electrode contact stability from impedance spread.
     */
    fun fuseSteadySamples(samples: List<BiaSample>): BiaFusedResult? {
        val valid = samples.filter { s ->
            s.fatPct in 2f..70f && (s.impedanceOhm == null || s.impedanceOhm in 100f..1500f)
        }
        if (valid.isEmpty()) return null

        val rawImps = valid.mapNotNull { it.impedanceOhm }
        val spread = if (rawImps.size >= 2) {
            ((rawImps.max() - rawImps.min()) * 10f).roundToInt() / 10f
        } else null

        val stability = when {
            spread == null -> ContactStability.STABLE
            spread <= 10.0f -> ContactStability.STABLE
            spread <= 25.0f -> ContactStability.FAIR
            else -> ContactStability.SHAKY
        }

        val trimmed = if (valid.size >= 4) {
            val sorted = if (rawImps.size == valid.size) {
                valid.sortedBy { it.impedanceOhm!! }
            } else {
                valid.sortedBy { it.fatPct }
            }
            sorted.subList(1, sorted.size - 1)
        } else {
            valid
        }

        fun median1(values: List<Float>): Float? {
            if (values.isEmpty()) return null
            val s = values.sorted()
            val mid = s.size / 2
            val raw = if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2f
            return (raw * 10f).roundToInt() / 10f
        }

        val fat = median1(trimmed.map { it.fatPct }) ?: return null
        return BiaFusedResult(
            fatPct = fat,
            fatMassKg = median1(trimmed.mapNotNull { it.fatMassKg?.takeIf { v -> v > 0f } }),
            leanKg = median1(trimmed.mapNotNull { it.leanKg?.takeIf { v -> v > 0f } }),
            leanPct = median1(trimmed.mapNotNull { it.leanPct?.takeIf { v -> v > 0f } }),
            muscleKg = median1(trimmed.mapNotNull { it.muscleKg?.takeIf { v -> v > 0f } }),
            musclePct = median1(trimmed.mapNotNull { it.musclePct?.takeIf { v -> v > 0f } }),
            waterKg = median1(trimmed.mapNotNull { it.waterKg?.takeIf { v -> v > 0f } }),
            bmrKcal = median1(trimmed.mapNotNull { it.bmrKcal?.takeIf { v -> v > 0f } })?.roundToInt(),
            impedanceOhm = median1(trimmed.mapNotNull { it.impedanceOhm?.takeIf { v -> v > 0f } }),
            phaseAngleDeg = median1(trimmed.mapNotNull { it.phaseAngleDeg?.takeIf { v -> v != 0f } }),
            impedanceSpreadOhm = spread,
            stability = stability,
            sampleCount = valid.size
        )
    }
}
