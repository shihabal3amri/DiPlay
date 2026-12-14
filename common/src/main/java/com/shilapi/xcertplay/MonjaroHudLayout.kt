package com.shilapi.xcertplay

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.network.MonjaroHeadUnit
import java.util.concurrent.CopyOnWriteArrayList

/** One item DiPlay can draw on the KX11 windshield HUD. Sizes are display-2 pixels at 100 %. */
internal enum class HudWidget(
    val key: String,
    val defaultShown: Boolean,
    val defaultX: Int,
    val defaultY: Int,
    val baseWidth: Int,
    val baseHeight: Int,
    val defaultColor: Int,
    val hasColor: Boolean,
    val defaultVariant: Int = 0,
) {
    NAV_CARD("nav_card", true, 0, 0, 400, 186, 0, true),
    SPEED_LIMIT("speed_limit", true, 528, 122, 64, 64, 0, false),
    /** The lane strip, centred over the car (334..390): its own window, out of the turn card. */
    LANES("lanes", true, 262, 4, 200, 40, 0, true),
    /** Waze's camera, speed-bump and other alerts, copied from its CarPlay map. */
    WAZE_ALERT("waze_alert", true, 410, 142, 112, 44, 0, true),
    // Defaults sit clear of the car's own HUD content (MonjaroHudLayout.factory). The signals sit just either
    // side of the car (334..390): 236 wide leaves a 72 px gap for it between the two ends.
    TURN_SIGNALS("turn_signals", true, 244, 91, 236, 44, 1, true, TurnSignalStyle.CHEVRONS.ordinal),
    FUEL("fuel", false, 612, 134, 110, 34, 0, true),
    RANGE("range", false, 396, 150, 130, 34, 0, true),
    ODOMETER("odometer", false, 222, 150, 170, 34, 0, true),
    GEAR("gear", false, 684, 8, 34, 44, 0, true),
    OUTSIDE_TEMP("outside_temp", false, 0, 150, 100, 34, 0, true),
    RPM("rpm", false, 410, 46, 140, 34, 0, true),
    CLOCK("clock", false, 404, 52, 100, 34, 0, true),
}

/** What the car's own HUD always draws, in HUD-area pixels: shown on the editor's canvas, not movable. */
internal enum class FactoryHudElement { SPEEDOMETER, CAR, CENTRE_LANES, SIDE_LANES, SPEED_LIMIT }

internal data class FactoryHudShape(val element: FactoryHudElement, val left: Int, val top: Int, val width: Int, val height: Int)

/** [variant] is a widget's look, such as the turn signals' animation ([TurnSignalStyle]). */
internal data class HudWidgetStyle(
    val shown: Boolean,
    val x: Int,
    val y: Int,
    val sizePercent: Int,
    val color: Int,
    val variant: Int = 0,
)

/** How the turn signals light up: each lamp flash plays the animation once. */
internal enum class TurnSignalStyle { ARROW, CHEVRONS, DOTS, SWEEP }

/** A widget's window on display 2, in pixels, after its size and position are fitted into the HUD. */
internal data class HudBox(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * Where and how DiPlay draws each HUD widget, like mHUD's canvas: shown, position inside the HUD
 * area, size and colour. Changes apply live; while the editor is open the HUD shows sample data.
 */
internal object MonjaroHudLayout {
    /** The factory HUD window on display 2: what the windshield shows (`com.ecarx.hud`, 728x186 at 0,720). */
    const val HUD_LEFT = 0
    const val HUD_TOP = 720
    const val HUD_WIDTH = 728
    const val HUD_HEIGHT = 186

    const val MIN_SIZE = 50
    const val MAX_SIZE = 200
    const val SIZE_STEP = 5

    /** White, green, cyan, yellow, amber, red: bright enough to read on the windshield. */
    val colors = intArrayOf(
        Color.WHITE,
        Color.rgb(60, 230, 90),
        Color.rgb(70, 220, 255),
        Color.rgb(255, 230, 60),
        Color.rgb(255, 160, 30),
        Color.rgb(255, 70, 60),
    )

    /**
     * The car's fixed HUD content, so widgets can be arranged around it. Measured from three windshield
     * photos against DiPlay's own card and badge (Dec 2026): the speedometer, the car and its lane, and the
     * car's speed-limit sign (the small one, about 48 px). The outer lane lines did not show in the photos,
     * so their place is an estimate. The fuel-use line over the speedometer is optional in the car's HUD
     * settings, so it is left out.
     */
    val factory = listOf(
        FactoryHudShape(FactoryHudElement.SIDE_LANES, 250, 44, 222, 100),
        FactoryHudShape(FactoryHudElement.CENTRE_LANES, 305, 66, 120, 52),
        FactoryHudShape(FactoryHudElement.CAR, 334, 86, 56, 54),
        FactoryHudShape(FactoryHudElement.SPEEDOMETER, 553, 60, 116, 68),
        FactoryHudShape(FactoryHudElement.SPEED_LIMIT, 556, 137, 48, 48),
    )

    private const val PREFS = "monjaro_hud"
    private const val HIDE_FACTORY_LIMIT = "hide_factory_limit"
    private const val LIMIT_BESIDE_FACTORY = "speed_limit_beside_factory_sign"
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** While the canvas editor is open, the HUD shows every placed widget, with sample values where needed. */
    @Volatile var editorOpen = false
        set(value) {
            field = value
            if (!value) selected = null
            changed()
        }

    /** The widget selected on the canvas: outlined on the HUD too. */
    @Volatile var selected: HudWidget? = null
        set(value) {
            field = value
            changed()
        }

    /** Only on the exact KX11 head unit with DiPlay's live HUD test build. */
    fun available(context: Context): Boolean = MonjaroHeadUnit.detected && runCatching {
        context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
            .metaData?.getBoolean("com.shihab.diplay.KX11_LIVE_HUD") == true
    }.getOrDefault(false)

    /** The widget's name in the driver's language, for the editor and settings. */
    fun title(context: Context, widget: HudWidget): String = context.getString(when (widget) {
        HudWidget.NAV_CARD -> R.string.settings_hud_nav_card
        HudWidget.SPEED_LIMIT -> R.string.settings_hud_speed_limit
        HudWidget.WAZE_ALERT -> R.string.settings_hud_waze_alert
        HudWidget.LANES -> R.string.settings_hud_lanes
        HudWidget.TURN_SIGNALS -> R.string.settings_hud_turn_signals
        HudWidget.FUEL -> R.string.settings_hud_fuel
        HudWidget.RANGE -> R.string.settings_hud_range
        HudWidget.ODOMETER -> R.string.settings_hud_odometer
        HudWidget.GEAR -> R.string.settings_hud_gear
        HudWidget.OUTSIDE_TEMP -> R.string.settings_hud_outside_temp
        HudWidget.RPM -> R.string.settings_hud_rpm
        HudWidget.CLOCK -> R.string.settings_hud_clock
    })

    fun style(context: Context, widget: HudWidget): HudWidgetStyle {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Once: the badge goes back beside the car's own sign (Dec 2026). The car draws its sign after
        // DiPlay's picture, so a badge on top of it only overlapped.
        if (widget == HudWidget.SPEED_LIMIT && !prefs.getBoolean(LIMIT_BESIDE_FACTORY, false)) {
            val key = widget.key
            prefs.edit().remove("${key}_x").remove("${key}_y").remove("${key}_size").putBoolean(LIMIT_BESIDE_FACTORY, true).apply()
        }
        return HudWidgetStyle(
            shown = prefs.getBoolean("${widget.key}_shown", widget.defaultShown),
            x = prefs.getInt("${widget.key}_x", widget.defaultX),
            y = prefs.getInt("${widget.key}_y", widget.defaultY),
            sizePercent = prefs.getInt("${widget.key}_size", 100).coerceIn(MIN_SIZE, MAX_SIZE),
            color = prefs.getInt("${widget.key}_color", widget.defaultColor).coerceIn(colors.indices),
            variant = prefs.getInt("${widget.key}_variant", widget.defaultVariant),
        )
    }

    fun save(context: Context, widget: HudWidget, style: HudWidgetStyle) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("${widget.key}_shown", style.shown)
            .putInt("${widget.key}_x", style.x)
            .putInt("${widget.key}_y", style.y)
            .putInt("${widget.key}_size", style.sizePercent)
            .putInt("${widget.key}_color", style.color)
            .putInt("${widget.key}_variant", style.variant)
            .apply()
        changed()
    }

    fun reset(context: Context, widget: HudWidget) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        listOf("shown", "x", "y", "size", "color", "variant").forEach { edit.remove("${widget.key}_$it") }
        edit.apply()
        changed()
    }

    /** Black out the car's own speed-limit sign while DiPlay shows a limit. */
    fun hideFactoryLimit(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(HIDE_FACTORY_LIMIT, true)

    fun saveHideFactoryLimit(context: Context, hide: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(HIDE_FACTORY_LIMIT, hide).apply()
        changed()
    }

    fun color(style: HudWidgetStyle): Int = colors[style.color.coerceIn(colors.indices)]

    /** The window for [widget]: scaled, then kept whole inside the HUD area. */
    fun box(widget: HudWidget, style: HudWidgetStyle): HudBox {
        val fit = minOf(HUD_WIDTH * 100 / widget.baseWidth, HUD_HEIGHT * 100 / widget.baseHeight)
        val percent = style.sizePercent.coerceIn(MIN_SIZE, maxOf(MIN_SIZE, minOf(MAX_SIZE, fit)))
        val width = widget.baseWidth * percent / 100
        val height = widget.baseHeight * percent / 100
        val x = style.x.coerceIn(0, maxOf(0, HUD_WIDTH - width))
        val y = style.y.coerceIn(0, maxOf(0, HUD_HEIGHT - height))
        return HudBox(HUD_LEFT + x, HUD_TOP + y, width, height)
    }

    /** The largest size that still fits [widget] inside the HUD area. */
    fun maxSize(widget: HudWidget): Int =
        minOf(MAX_SIZE, HUD_WIDTH * 100 / widget.baseWidth, HUD_HEIGHT * 100 / widget.baseHeight) / SIZE_STEP * SIZE_STEP

    fun observe(listener: () -> Unit): () -> Unit {
        listeners += listener
        return { listeners -= listener }
    }

    private fun changed() = main.post { listeners.forEach { it() } }
}
