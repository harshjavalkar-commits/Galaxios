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

/**
 * Trampoline activity launched from the ECG & SpO2 Wear OS Tile.
 * Keeps MeasureActivity's signature-permission boundary intact while allowing direct
 * launch into ECG or Blood Oxygen measurement from the watch face.
 */
class EcgTileActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = intent.getStringExtra(EXTRA_TARGET)
        val kind = if (target == TARGET_SPO2) Kind.OXYGEN else Kind.ECG
        val mode = intent.getStringExtra(EXTRA_MODE)
        val launch = Intent(this, MeasureActivity::class.java).apply {
            putExtra(MeasureActivity.EXTRA_KIND, kind.name)
            if (kind == Kind.ECG && mode != null) {
                putExtra(MeasureActivity.EXTRA_ECG_MODE, mode)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(launch)
        finish()
    }

    companion object {
        const val EXTRA_TARGET = "ecg_tile_target"
        const val EXTRA_MODE = "ecg_mode"
        const val TARGET_ECG = "ecg"
        const val TARGET_SPO2 = "spo2"
        const val MODE_MEASURE = "measure"
        const val MODE_REPORT = "report"
    }
}

/**
 * Swipeable Wear OS Tile providing one-tap access to Live ECG and Blood Oxygen (SpO2),
 * showing the latest readings right on the watch face carousel.
 */
class EcgQuickTileService : TileService() {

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
        val lastEcg = MeasureActivity.lastReading(this, Kind.ECG)
        val lastSpo2 = MeasureActivity.lastReading(this, Kind.OXYGEN)
        val cardW = device.screenWidthDp * 0.84f

        val header = if (zh) "心电与血氧" else "ECG & SpO₂"

        val ecgHr = lastEcg?.values?.get("hr")?.toInt()
        val ecgRhythm = lastEcg?.values?.get("rhythm")?.toInt()?.let { EcgRhythm.fromCode(it) }
        val ecgVal = ecgHr?.let { "$it bpm" } ?: if (zh) "点击测量" else "Tap to record"
        val ecgSub = when (ecgRhythm) {
            EcgRhythm.SINUS -> if (zh) "窦性规整" else "Regular"
            EcgRhythm.LOW_HR -> if (zh) "心率偏低" else "Low HR"
            EcgRhythm.HIGH_HR -> if (zh) "心率偏高" else "High HR"
            EcgRhythm.IRREGULAR -> if (zh) "节律不齐" else "Irregular"
            EcgRhythm.BORDERLINE -> if (zh) "偶发波动" else "Borderline"
            EcgRhythm.INCONCLUSIVE -> if (zh) "无法判读" else "Inconclusive"
            null -> if (zh) "30 秒单导联心电图" else "30s Lead-I ECG"
        }
        val ecgSubColor = when (ecgRhythm) {
            EcgRhythm.SINUS -> GREEN
            EcgRhythm.IRREGULAR -> RED
            EcgRhythm.BORDERLINE, EcgRhythm.LOW_HR, EcgRhythm.HIGH_HR -> ORANGE
            else -> GRAY
        }

        val spo2Val = lastSpo2?.values?.get("spo2")?.toInt()?.let { "$it%" }
            ?: if (zh) "点击测量" else "Tap to measure"
        val spo2Sub = if (zh) "血氧饱和度" else "Blood Oxygen"

        val ecgCardClick = openTile(
            EcgTileActivity.TARGET_ECG,
            if (lastEcg != null) EcgTileActivity.MODE_REPORT else EcgTileActivity.MODE_MEASURE
        )
        val ecgMeasureClick = openTile(EcgTileActivity.TARGET_ECG, EcgTileActivity.MODE_MEASURE)
        val spo2Click = openTile(EcgTileActivity.TARGET_SPO2, null)

        return column(
            txt(header, 13f, PINK, bold = true),
            gap(6f),
            card(
                column(
                    row(
                        txt(if (zh) "心电图" else "ECG", 11f, PINK, bold = true),
                        gap(8f),
                        txt(ecgSub, 10.5f, ecgSubColor, bold = true)
                    ),
                    gap(2f),
                    txt(ecgVal, 17f, WHITE, bold = true),
                    start = true
                ),
                ecgCardClick,
                width = cardW
            ),
            gap(5f),
            card(
                row(
                    column(
                        txt(spo2Sub, 10.5f, TEAL, bold = true),
                        txt(spo2Val, 16f, WHITE, bold = true),
                        start = true
                    )
                ),
                spo2Click,
                width = cardW
            ),
            gap(6f),
            row(
                pill(if (zh) "测心电" else "ECG", PINK, WHITE, ecgMeasureClick),
                gap(8f),
                pill(if (zh) "测血氧" else "SpO₂", TEAL, BG_BLACK, spo2Click)
            )
        )
    }

    private fun openTile(target: String, mode: String?): Clickable = Clickable.Builder()
        .setId("ecg_tile_${target}_${mode ?: "go"}")
        .setOnClick(
            ActionBuilders.LaunchAction.Builder()
                .setAndroidActivity(
                    ActionBuilders.AndroidActivity.Builder()
                        .setPackageName(packageName)
                        .setClassName(EcgTileActivity::class.java.name)
                        .addKeyToExtraMapping(EcgTileActivity.EXTRA_TARGET, ActionBuilders.stringExtra(target))
                        .apply {
                            if (mode != null) {
                                addKeyToExtraMapping(EcgTileActivity.EXTRA_MODE, ActionBuilders.stringExtra(mode))
                            }
                        }
                        .build()
                ).build()
        ).build()

    private fun txt(value: String, size: Float, color: Int, bold: Boolean = false): LayoutElement =
        LayoutElementBuilders.Text.Builder()
            .setText(value)
            .setMaxLines(1)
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
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_START)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setClickable(click)
                    .setBackground(bg(PLATTER, 18f))
                    .setPadding(
                        ModifiersBuilders.Padding.Builder()
                            .setStart(dp(12f)).setEnd(dp(12f))
                            .setTop(dp(7f)).setBottom(dp(7f)).build()
                    ).build()
            )
            .addContent(content)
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
                            .setStart(dp(14f)).setEnd(dp(14f))
                            .setTop(dp(6f)).setBottom(dp(6f)).build()
                    ).build()
            )
            .addContent(txt(label, 12.5f, textColor, bold = true))
            .build()

    private fun bg(color: Int, corner: Float) = ModifiersBuilders.Background.Builder()
        .setColor(argb(color))
        .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(corner)).build())
        .build()

    private fun <T> done(value: T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { c ->
        c.set(value)
        "done"
    }

    companion object {
        private const val BG_BLACK = 0xFF000000.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val GRAY = 0xFFA1A1A6.toInt()
        private const val PLATTER = 0xFF1F1D22.toInt()
        private const val PINK = 0xFFFF375F.toInt()
        private const val TEAL = 0xFF40C8E0.toInt()
        private const val GREEN = 0xFF30D158.toInt()
        private const val ORANGE = 0xFFFF9F0A.toInt()
        private const val RED = 0xFFFF453A.toInt()

        fun requestUpdate(context: Context) {
            runCatching {
                getUpdater(context).requestUpdate(EcgQuickTileService::class.java)
            }
        }
    }
}
