package com.watchbridge.health

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.DimensionBuilders.wrap
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import java.util.Locale

/**
 * Trampoline activity launched when the user taps the Body Composition Wear OS Tile.
 * Keeps MeasureActivity's signature-permission boundary intact while allowing direct
 * launch into Body Composition (ready/measure/report) from the watch face carousel.
 */
class BodyTileActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = intent.getStringExtra(EXTRA_MODE)
        val launch = Intent(this, MeasureActivity::class.java).apply {
            putExtra(MeasureActivity.EXTRA_KIND, Kind.BODY.name)
            if (mode != null) putExtra(MeasureActivity.EXTRA_BODY_MODE, mode)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(launch)
        finish()
    }

    companion object {
        const val EXTRA_MODE = "body_mode"
        const val MODE_MEASURE = "measure"
        const val MODE_REPORT = "report"
    }
}

/**
 * Samsung Health-inspired swipeable Wear OS Tile for Body Composition.
 * Shows the latest Body Fat %, Skeletal Muscle, Weight, C/I/D Body Type badge,
 * and a one-tap Measure button right from the watch face.
 */
class BodyCompositionTileService : TileService() {

    private val resourcesVersion by lazy {
        runCatching { packageManager.getPackageInfo(packageName, 0).lastUpdateTime.toString() }
            .getOrDefault("1")
    }

    override fun onTileRequest(request: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> = done(
        TileBuilders.Tile.Builder()
            .setResourcesVersion(resourcesVersion)
            .setTileTimeline(
                TimelineBuilders.Timeline.fromLayoutElement(
                    LayoutElementBuilders.Box.Builder()
                        .setWidth(expand())
                        .setHeight(expand())
                        .setModifiers(
                            ModifiersBuilders.Modifiers.Builder()
                                .setBackground(
                                    ModifiersBuilders.Background.Builder().setColor(argb(BG_BLACK)).build()
                                ).build()
                        )
                        .addContent(buildContent(request.deviceConfiguration))
                        .build()
                )
            )
            .build()
    )

    override fun onTileResourcesRequest(
        request: RequestBuilders.ResourcesRequest
    ): ListenableFuture<ResourceBuilders.Resources> = done(
        ResourceBuilders.Resources.Builder().setVersion(resourcesVersion).build()
    )

    private fun buildContent(device: DeviceParameters): LayoutElement {
        val zh = MeasureActivity.savedLanguage(this) == "zh"
        val profile = MeasureActivity.profile(this)
        val reading = MeasureActivity.lastBodyReading(this)
        val summary = reading?.let { BodyComposition.analyze(it.values, profile) }
        val cardW = device.screenWidthDp * 0.84f

        val headerTitle = if (zh) "身体成分" else "Body Composition"
        val measureLabel = if (zh) "开始测量" else "Measure"

        if (summary == null) {
            val emptyHint = if (zh) "抬起双臂，轻触双键\n测体脂、骨骼肌与水分" else "Measure body fat,\nmuscle & body water"
            return column(
                txt(headerTitle, 14f, GREEN, bold = true),
                gap(8f),
                card(
                    txt(emptyHint, 12.5f, GRAY, lines = 2),
                    openTile(BodyTileActivity.MODE_MEASURE),
                    width = cardW
                ),
                gap(10f),
                pill(measureLabel, GREEN, BG_BLACK, openTile(BodyTileActivity.MODE_MEASURE))
            )
        }

        val fatZoneColor = zoneColor(summary.fatZone)
        val typeText = when (summary.bodyType) {
            BodyType.D_SHAPE -> if (zh) "D型 · 健壮" else "D-Type"
            BodyType.I_SHAPE -> if (zh) "I型 · 均衡" else "I-Type"
            BodyType.C_SHAPE -> if (zh) "C型 · 偏高" else "C-Type"
        }
        val typeColor = when (summary.bodyType) {
            BodyType.D_SHAPE -> TEAL
            BodyType.I_SHAPE -> GREEN
            BodyType.C_SHAPE -> ORANGE
        }

        val fatStr = String.format(Locale.US, "%.1f%%", summary.fatPct)
        val weightStr = String.format(Locale.US, "%.1f kg", summary.weightKg)
        val muscleStr = summary.muscleKg?.let { String.format(Locale.US, "%.1f kg", it) }
            ?: summary.musclePct?.let { String.format(Locale.US, "%.1f%%", it) }
            ?: "--"
        val waterOrBmiLabel = if (summary.bmi != null) "BMI" else if (zh) "水分" else "Water"
        val waterOrBmiVal = summary.bmi?.let { String.format(Locale.US, "%.1f", it) }
            ?: summary.waterKg?.let { String.format(Locale.US, "%.1f kg", it) }
            ?: "--"

        val reportClick = openTile(BodyTileActivity.MODE_REPORT)
        val measureClick = openTile(BodyTileActivity.MODE_MEASURE)

        val statsCard = card(
            column(
                row(
                    column(
                        txt(if (zh) "体脂率" else "Body Fat", 10.5f, GRAY),
                        txt(fatStr, 22f, fatZoneColor, bold = true),
                        start = true
                    ),
                    gap(12f),
                    column(
                        badge(typeText, typeColor),
                        gap(3f),
                        txt(weightStr, 12.5f, WHITE, bold = true),
                        start = true
                    )
                ),
                gap(6f),
                row(
                    column(
                        txt(if (zh) "骨骼肌" else "Muscle", 10f, GRAY),
                        txt(muscleStr, 12.5f, WHITE, bold = true),
                        start = true
                    ),
                    gap(16f),
                    column(
                        txt(waterOrBmiLabel, 10f, GRAY),
                        txt(waterOrBmiVal, 12.5f, WHITE, bold = true),
                        start = true
                    )
                )
            ),
            reportClick,
            width = cardW
        )

        return column(
            txt(headerTitle, 13f, GREEN, bold = true),
            gap(5f),
            statsCard,
            gap(7f),
            pill(measureLabel, GREEN, BG_BLACK, measureClick)
        )
    }

    private fun openTile(mode: String): Clickable = Clickable.Builder()
        .setId("body_$mode")
        .setOnClick(
            ActionBuilders.LaunchAction.Builder()
                .setAndroidActivity(
                    ActionBuilders.AndroidActivity.Builder()
                        .setPackageName(packageName)
                        .setClassName(BodyTileActivity::class.java.name)
                        .addKeyToExtraMapping(BodyTileActivity.EXTRA_MODE, ActionBuilders.stringExtra(mode))
                        .build()
                ).build()
        ).build()

    private fun txt(value: String, size: Float, color: Int, bold: Boolean = false, lines: Int = 1): LayoutElement =
        LayoutElementBuilders.Text.Builder()
            .setText(value)
            .setMaxLines(lines)
            .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE)
            .setFontStyle(
                LayoutElementBuilders.FontStyle.Builder()
                    .setSize(sp(size))
                    .setColor(argb(color))
                    .setWeight(
                        if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD
                        else LayoutElementBuilders.FONT_WEIGHT_NORMAL
                    ).build()
            ).build()

    private fun gap(size: Float): LayoutElement =
        LayoutElementBuilders.Spacer.Builder().setWidth(dp(size)).setHeight(dp(size)).build()

    private fun row(vararg items: LayoutElement): LayoutElement =
        LayoutElementBuilders.Row.Builder()
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .apply { items.forEach(::addContent) }
            .build()

    private fun column(vararg items: LayoutElement, start: Boolean = false): LayoutElement =
        LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(
                if (start) LayoutElementBuilders.HORIZONTAL_ALIGN_START
                else LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER
            )
            .apply { items.forEach(::addContent) }
            .build()

    private fun card(content: LayoutElement, click: Clickable, width: Float): LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setWidth(dp(width))
            .setHeight(wrap())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(click)
                    .setBackground(bg(PLATTER, 20f))
                    .setPadding(
                        ModifiersBuilders.Padding.Builder()
                            .setStart(dp(12f)).setEnd(dp(12f))
                            .setTop(dp(8f)).setBottom(dp(8f)).build()
                    ).build()
            )
            .addContent(content)
            .build()

    private fun badge(label: String, color: Int): LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setWidth(wrap())
            .setHeight(wrap())
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(bg(dark(color), 10f))
                    .setPadding(
                        ModifiersBuilders.Padding.Builder()
                            .setStart(dp(7f)).setEnd(dp(7f))
                            .setTop(dp(2f)).setBottom(dp(2f)).build()
                    ).build()
            )
            .addContent(txt(label, 10.5f, color, bold = true))
            .build()

    private fun pill(label: String, bgColor: Int, textColor: Int, click: Clickable): LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setWidth(wrap())
            .setHeight(wrap())
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(click)
                    .setBackground(bg(bgColor, 50f))
                    .setPadding(
                        ModifiersBuilders.Padding.Builder()
                            .setStart(dp(18f)).setEnd(dp(18f))
                            .setTop(dp(7f)).setBottom(dp(7f)).build()
                    ).build()
            )
            .addContent(txt(label, 13f, textColor, bold = true))
            .build()

    private fun bg(color: Int, corner: Float) = ModifiersBuilders.Background.Builder()
        .setColor(argb(color))
        .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(corner)).build())
        .build()

    private fun zoneColor(zone: RangeZone): Int = when (zone) {
        RangeZone.LOW -> BLUE
        RangeZone.NORMAL -> GREEN
        RangeZone.HIGH -> ORANGE
    }

    private fun dark(color: Int): Int {
        fun part(shift: Int) = ((color shr shift and 0xFF) * 0.25f).toInt() shl shift
        return 0xFF000000.toInt() or part(16) or part(8) or part(0)
    }

    private fun <T> done(value: T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { c ->
        c.set(value)
        "done"
    }

    companion object {
        private const val BG_BLACK = 0xFF000000.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val GRAY = 0xFFA1A1A6.toInt()
        private const val PLATTER = 0xFF1F2227.toInt()
        private const val GREEN = 0xFF30D158.toInt()
        private const val TEAL = 0xFF40C8E0.toInt()
        private const val BLUE = 0xFF38BDF8.toInt()
        private const val ORANGE = 0xFFFF9F0A.toInt()

        fun requestUpdate(context: Context) {
            runCatching {
                getUpdater(context).requestUpdate(BodyCompositionTileService::class.java)
            }
        }
    }
}
