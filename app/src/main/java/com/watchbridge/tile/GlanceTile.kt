package com.watchbridge.tile

import android.app.Activity
import android.content.Context
import androidx.annotation.DrawableRes
import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.DimensionBuilders.degrees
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
 * The tiles share the app's look: black, the system colors of watchOS, round buttons, cards.
 * A tile only says what is on it; the pieces to say it with are here.
 */
abstract class GlanceTile : TileService() {

    protected companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val GRAY = 0xFFA1A1A6.toInt()
        const val PLATTER = 0xFF262628.toInt()
        const val BLUE = 0xFF0A84FF.toInt()
        const val GREEN = 0xFF30D158.toInt()
        const val RED = 0xFFFF453A.toInt()
        const val ORANGE = 0xFFFF9F0A.toInt()
        const val PINK = 0xFFFF375F.toInt()
        const val EXERCISE = 0xFFA6F51A.toInt()
        const val STAND = 0xFF1AE6ED.toInt()
        private const val RING = 11f

        /** The same color, dark: behind a button's symbol, or the rest of a ring. */
        fun dark(color: Int): Int {
            fun part(shift: Int) = ((color shr shift and 0xFF) * 0.27f).toInt() shl shift
            return 0xFF000000.toInt() or part(16) or part(8) or part(0)
        }
    }

    /** Every picture the tile may show. */
    protected abstract val icons: List<Int>

    /** How long it may be shown before it is asked for again; 0 for as long as it isn't told otherwise. */
    protected open val freshFor = 0L

    /** [tapped] is the button that was just tapped, for buttons made with [reload]. */
    protected abstract fun content(device: DeviceParameters, tapped: String): LayoutElement

    // Resource numbers can change with every version of the app
    private val resourcesVersion by lazy {
        packageManager.getPackageInfo(packageName, 0).lastUpdateTime.toString()
    }

    override fun onTileRequest(request: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> = done(
        TileBuilders.Tile.Builder()
            .setResourcesVersion(resourcesVersion)
            .setTileTimeline(
                TimelineBuilders.Timeline.fromLayoutElement(
                    LayoutElementBuilders.Box.Builder().setWidth(expand()).setHeight(expand())
                        .addContent(content(request.deviceConfiguration, request.currentState.lastClickableId))
                        .build()
                )
            )
            .setFreshnessIntervalMillis(freshFor)
            .build()
    )

    override fun onTileResourcesRequest(
        request: RequestBuilders.ResourcesRequest
    ): ListenableFuture<ResourceBuilders.Resources> = done(
        ResourceBuilders.Resources.Builder().setVersion(resourcesVersion).apply {
            icons.forEach {
                addIdToImageMapping(
                    name(it),
                    ResourceBuilders.ImageResource.Builder().setAndroidResourceByResId(
                        ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(it).build()
                    ).build()
                )
            }
        }.build()
    )

    private fun <T> done(value: T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { completer ->
        completer.set(value)
        "done"
    }

    private fun name(@DrawableRes icon: Int) = resources.getResourceEntryName(icon)

    // --- Pieces ----------------------------------------------------------------------------------

    protected fun text(
        value: String, size: Float, color: Int = WHITE, bold: Boolean = false, lines: Int = 1
    ): LayoutElement = LayoutElementBuilders.Text.Builder().setText(value).setMaxLines(lines)
        .setOverflow(LayoutElementBuilders.TEXT_OVERFLOW_ELLIPSIZE)
        .setFontStyle(
            LayoutElementBuilders.FontStyle.Builder().setSize(sp(size)).setColor(argb(color)).setWeight(
                if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD else LayoutElementBuilders.FONT_WEIGHT_NORMAL
            ).build()
        ).build()

    /** [color] null keeps the picture's own colors. */
    protected fun icon(@DrawableRes icon: Int, size: Float, color: Int? = WHITE): LayoutElement =
        LayoutElementBuilders.Image.Builder().setResourceId(name(icon)).setWidth(dp(size)).setHeight(dp(size)).apply {
            if (color != null) setColorFilter(
                LayoutElementBuilders.ColorFilter.Builder().setTint(argb(color)).build()
            )
        }.build()

    protected fun space(size: Float): LayoutElement =
        LayoutElementBuilders.Spacer.Builder().setWidth(dp(size)).setHeight(dp(size)).build()

    protected fun row(vararg content: LayoutElement): LayoutElement = LayoutElementBuilders.Row.Builder()
        .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
        .apply { content.forEach(::addContent) }.build()

    protected fun column(
        vararg content: LayoutElement, start: Boolean = false, click: Clickable? = null
    ): LayoutElement = LayoutElementBuilders.Column.Builder().setHorizontalAlignment(
        if (start) LayoutElementBuilders.HORIZONTAL_ALIGN_START else LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER
    ).apply {
        if (click != null) setModifiers(ModifiersBuilders.Modifiers.Builder().setClickable(click).build())
        content.forEach(::addContent)
    }.build()

    /** A rounded card as wide as given, or only as wide as needed. */
    protected fun card(
        content: LayoutElement, click: Clickable, width: Float? = null, color: Int = PLATTER, corner: Float = 22f
    ): LayoutElement = LayoutElementBuilders.Box.Builder()
        .setWidth(if (width != null) dp(width) else wrap()).setHeight(wrap())
        .setHorizontalAlignment(
            if (width != null) LayoutElementBuilders.HORIZONTAL_ALIGN_START
            else LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER
        )
        .setModifiers(
            ModifiersBuilders.Modifiers.Builder().setClickable(click).setBackground(background(color, corner))
                .setPadding(
                    ModifiersBuilders.Padding.Builder().setStart(dp(14f)).setEnd(dp(14f))
                        .setTop(dp(9f)).setBottom(dp(9f)).build()
                ).build()
        ).addContent(content).build()

    protected fun capsule(label: String, color: Int, click: Clickable): LayoutElement =
        card(text(label, 14f, bold = true), click, color = color, corner = 50f)

    protected fun circle(
        content: LayoutElement, size: Float, color: Int, click: Clickable, description: String
    ): LayoutElement = LayoutElementBuilders.Box.Builder().setWidth(dp(size)).setHeight(dp(size))
        .setModifiers(
            ModifiersBuilders.Modifiers.Builder().setClickable(click).setBackground(background(color, size / 2))
                .setSemantics(
                    ModifiersBuilders.Semantics.Builder().setContentDescription(description).build()
                ).build()
        ).addContent(content).build()

    /** A ring along the edge of the screen, around [content]. */
    protected fun ring(progress: Float, color: Int, content: LayoutElement, click: Clickable): LayoutElement =
        rings(listOf(progress to color), content, click)

    /** Rings inside each other, the first along the edge of the screen. */
    protected fun rings(rings: List<Pair<Float, Int>>, content: LayoutElement, click: Clickable): LayoutElement {
        fun arc(length: Float, color: Int) = LayoutElementBuilders.Arc.Builder().setAnchorAngle(degrees(0f))
            .setAnchorType(LayoutElementBuilders.ARC_ANCHOR_START)
            .addContent(
                LayoutElementBuilders.ArcLine.Builder().setLength(degrees(length)).setThickness(dp(RING))
                    .setColor(argb(color)).build()
            ).build()
        return rings.foldRightIndexed(content) { index, (progress, color), inside ->
            LayoutElementBuilders.Box.Builder().setWidth(expand()).setHeight(expand())
                .setModifiers(
                    ModifiersBuilders.Modifiers.Builder().setPadding(
                        ModifiersBuilders.Padding.Builder().setAll(dp(if (index == 0) 5f else RING + 2f)).build()
                    ).apply { if (index == 0) setClickable(click) }.build()
                )
                .addContent(arc(360f, dark(color)))
                .addContent(arc(360f * progress.coerceIn(0.01f, 1f), color))
                .addContent(inside)
                .build()
        }
    }

    private fun background(color: Int, corner: Float) = ModifiersBuilders.Background.Builder()
        .setColor(argb(color)).setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(corner)).build()).build()

    // --- Taps ------------------------------------------------------------------------------------

    protected fun open(
        activity: Class<out Activity>, id: String = activity.simpleName,
        extra: Pair<String, ActionBuilders.AndroidExtra>? = null
    ): Clickable = Clickable.Builder().setId(id).setOnClick(
        ActionBuilders.LaunchAction.Builder().setAndroidActivity(
            ActionBuilders.AndroidActivity.Builder().setPackageName(packageName).setClassName(activity.name)
                .apply { if (extra != null) addKeyToExtraMapping(extra.first, extra.second) }.build()
        ).build()
    ).build()

    /** Asks for the tile again, with [id] as what was tapped: tiles can't run code otherwise. */
    protected fun reload(id: String): Clickable =
        Clickable.Builder().setId(id).setOnClick(ActionBuilders.LoadAction.Builder().build()).build()
}

/** Has the system ask for a tile again, when what it shows changed. */
inline fun <reified T : TileService> updateTile(context: Context) =
    TileService.getUpdater(context).requestUpdate(T::class.java)
