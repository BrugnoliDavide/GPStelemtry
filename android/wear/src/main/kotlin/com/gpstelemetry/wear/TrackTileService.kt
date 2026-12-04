package com.gpstelemetry.wear

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.FontStyle
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.LayoutElementBuilders.Text
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.gpstelemetry.core.WatchLink

/**
 * RIQUADRO (tile) dell'orologio: il tracciato scelto e un grande pulsante
 * AVVIA che fa partire subito il cronometro sull'orologio, senza telefono.
 * Toccando il nome (o "cambia") si sceglie un altro tracciato.
 */
class TrackTileService : TileService() {

    private val white = 0xFFFFFFFF.toInt()
    private val grey = 0xFF94A3B8.toInt()
    private val green = 0xFF00E676.toInt()
    private val purple = 0xFFB026FF.toInt()
    private val accent = 0xFF38BDF8.toInt()

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val p = WatchStore.tilePackage(this)
        val content = if (p == null) empty() else track(p.track.id, p.track.name, p.benchmark?.lap?.best)
        val root = Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .addContent(content)
            .build()
        return Futures.immediateFuture(
            TileBuilders.Tile.Builder()
                .setResourcesVersion("1")
                // Si aggiorna quando cambiano i tracciati o i record (requestUpdate).
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(root))
                .build()
        )
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(ResourceBuilders.Resources.Builder().setVersion("1").build())

    private fun track(id: String, name: String, best: Long?): LayoutElementBuilders.LayoutElement =
        Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(text(getString(R.string.tile_label), 12f, grey))
            .addContent(Spacer.Builder().setHeight(dp(2f)).build())
            .addContent(
                Text.Builder()
                    .setText(name)
                    .setMaxLines(1)
                    .setFontStyle(font(16f, white, bold = true))
                    .setModifiers(click("pick", pickAction()))
                    .build()
            )
            .addContent(text(best?.let { getString(R.string.track_best, WatchLink.clock(it)) } ?: getString(R.string.track_no_best), 12f,
                if (best != null) purple else grey))
            .addContent(Spacer.Builder().setHeight(dp(8f)).build())
            .addContent(
                Box.Builder()
                    .setWidth(dp(76f))
                    .setHeight(dp(76f))
                    .setModifiers(
                        ModifiersBuilders.Modifiers.Builder()
                            .setBackground(
                                ModifiersBuilders.Background.Builder()
                                    .setColor(argb(green))
                                    .setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(38f)).build())
                                    .build()
                            )
                            .setClickable(clickable("start", startAction(id)))
                            .build()
                    )
                    .addContent(text(getString(R.string.track_start), 16f, 0xFF000000.toInt(), bold = true))
                    .build()
            )
            .addContent(Spacer.Builder().setHeight(dp(6f)).build())
            .addContent(
                Text.Builder()
                    .setText(getString(R.string.tile_change))
                    .setFontStyle(font(12f, accent))
                    .setModifiers(click("change", pickAction()))
                    .build()
            )
            .build()

    private fun empty(): LayoutElementBuilders.LayoutElement =
        Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(text(getString(R.string.tile_label), 12f, grey))
            .addContent(Spacer.Builder().setHeight(dp(6f)).build())
            .addContent(
                Text.Builder()
                    .setText(getString(R.string.tile_none))
                    .setMaxLines(3)
                    .setMultilineAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER)
                    .setFontStyle(font(14f, white))
                    .setModifiers(click("home", activity(MainActivity::class.java.name)))
                    .build()
            )
            .build()

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) =
        Text.Builder().setText(s).setMaxLines(1).setFontStyle(font(size, color, bold)).build()

    private fun font(size: Float, color: Int, bold: Boolean = false) = FontStyle.Builder()
        .setSize(sp(size))
        .setColor(argb(color))
        .setWeight(if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD else LayoutElementBuilders.FONT_WEIGHT_NORMAL)
        .build()

    private fun clickable(id: String, action: ActionBuilders.Action) =
        ModifiersBuilders.Clickable.Builder().setId(id).setOnClick(action).build()

    private fun click(id: String, action: ActionBuilders.Action) =
        ModifiersBuilders.Modifiers.Builder().setClickable(clickable(id, action)).build()

    private fun activity(cls: String, extras: Map<String, ActionBuilders.AndroidExtra> = emptyMap()): ActionBuilders.Action {
        val a = ActionBuilders.AndroidActivity.Builder().setPackageName(packageName).setClassName(cls)
        extras.forEach { (k, v) -> a.addKeyToExtraMapping(k, v) }
        return ActionBuilders.LaunchAction.Builder().setAndroidActivity(a.build()).build()
    }

    private fun startAction(trackId: String) = activity(
        TrackActivity::class.java.name,
        mapOf(
            TrackActivity.EXTRA_TRACK_ID to ActionBuilders.AndroidStringExtra.Builder().setValue(trackId).build(),
            TrackActivity.EXTRA_AUTOSTART to ActionBuilders.AndroidBooleanExtra.Builder().setValue(true).build(),
        ),
    )

    private fun pickAction() = activity(
        MainActivity::class.java.name,
        mapOf(MainActivity.EXTRA_PICK to ActionBuilders.AndroidBooleanExtra.Builder().setValue(true).build()),
    )
}
