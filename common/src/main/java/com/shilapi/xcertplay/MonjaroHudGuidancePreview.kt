package com.shilapi.xcertplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.shilapi.xcertplay.glance.CarPlayGlance
import com.shilapi.xcertplay.iap2.message.LaneGuidanceLane
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.network.MonjaroHeadUnit
import java.util.Locale

/**
 * Short, explicit KX11 windshield preview. It draws turn and lane symbols directly in DiPlay;
 * there is no map stream, mHUD dependency, or change to the factory HUD app. The preview expires
 * after 30 seconds. Its position must be checked while parked before a persistent mode is added.
 */
internal object MonjaroHudGuidancePreview {
    private const val TAG = "DiPlay-KX11-HUD"
    private const val DISPLAY_ID = 2
    private const val PREVIEW_MILLIS = 30_000L
    private const val HEIGHT = 186

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var controller: CarPlayController? = null
    private var stopRoute: (() -> Unit)? = null
    private var stopLanes: (() -> Unit)? = null
    private var windows: WindowManager? = null
    private var view: GuidanceView? = null
    private var route = CarPlayGlance.Snapshot()
    private var lanes = emptyList<LaneGuidanceLane>()
    private var previewUntil = 0L
    private var liveEnabled = false
    private val expire = Runnable { refresh() }

    // Waze sends no turn data: copy CarPlay's on-screen turn card to the HUD instead.
    private const val CARD_MILLIS = 500L
    private const val CARD_WIDTH = 400
    private const val CARD_HEIGHT = HEIGHT
    private var cardView: CardView? = null
    private var cardBitmap: Bitmap? = null
    private var cardScheduled = false
    private var cardLogged = false
    private val cardTick = Runnable { cardScheduled = false; copyCard() }

    fun attach(context: Context, next: CarPlayController) = main.post {
        if (!MonjaroHeadUnit.detected) return@post
        if (controller === next) return@post
        stopRoute?.invoke(); stopLanes?.invoke()
        app = context.applicationContext
        controller = next
        HudFrameLog.reset()
        liveEnabled = runCatching {
            context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
                .metaData?.getBoolean("com.shihab.diplay.KX11_LIVE_HUD") == true
        }.getOrDefault(false)
        if (liveEnabled) Log.i(TAG, "live route guidance enabled for the KX11 test build")
        installNow(context)
        MonjaroHudWidgets.setActive(context, liveEnabled)
        stopRoute = CarPlayGlance.observeNavigation { snapshot -> main.post { route = snapshot; refresh() } }
        stopLanes = CarPlayGlance.observeLanes { update -> main.post { lanes = update; refresh() } }
        stopSpeed?.invoke()
        val appContext = context.applicationContext
        stopSpeed = if (liveEnabled) EcarxVehicleData.observe(appContext) { state ->
            main.post { carSignCode = state.carSignCode; onSpeed(appContext, state.speedKmh) }
        } else null
    }

    fun detach(expected: CarPlayController) = main.post {
        if (controller !== expected) return@post
        controller = null
        liveEnabled = false
        previewUntil = 0L
        main.removeCallbacks(expire)
        stopRoute?.invoke(); stopRoute = null
        stopLanes?.invoke(); stopLanes = null
        stopSpeed?.invoke(); stopSpeed = null
        speedKmh = null
        route = CarPlayGlance.Snapshot()
        lanes = emptyList()
        stopCard()
        refresh()
        app?.let { MonjaroHudWidgets.setActive(it, false) }
    }

    /** Follows the HUD layout, so a Settings edit moves the card and the badge at once. */
    fun install(context: Context) = main.post { installNow(context) }

    private var stopLayout: (() -> Unit)? = null

    private fun installNow(context: Context) {
        if (app == null) app = context.applicationContext
        MonjaroHudWidgets.install(context)
        if (stopLayout == null) stopLayout = MonjaroHudLayout.observe { layoutChanged() }
    }

    /** While the canvas editor is open: sample card and badge where the layout puts them. */
    private var previewCard = false
    private var previewLimit = false
    private var previewAlert = false
    private var previewLanes = false

    private fun layoutChanged() {
        val context = app ?: return
        val open = MonjaroHudLayout.editorOpen && supported(context)
        val wasPreviewing = previewCard || previewLimit || previewAlert || previewLanes
        previewCard = open && MonjaroHudLayout.style(context, HudWidget.NAV_CARD).shown
        previewLimit = open && MonjaroHudLayout.style(context, HudWidget.SPEED_LIMIT).shown
        previewAlert = open && MonjaroHudLayout.style(context, HudWidget.WAZE_ALERT).shown
        previewLanes = open && MonjaroHudLayout.style(context, HudWidget.LANES).shown
        if (previewCard) showCard(context, sampleCard(context)) else if (wasPreviewing || !hudActive()) hideCard()
        if (previewLimit) {
            renderLimit(context, SAMPLE_LIMIT, filled = false,
                editing = MonjaroHudLayout.selected == HudWidget.SPEED_LIMIT)?.let { showLimit(context, it) }
        } else if (wasPreviewing || !hudActive()) {
            hideLimit()
        }
        if (previewAlert) sampleAlert(context)?.let { showAlert(context, it) }
        else if (wasPreviewing || !hudActive()) hideAlert()
        if (previewLanes) showLanes(context, routeLanes(context, HudWidgetPainter.sampleLanes, editing = true))
        else if (wasPreviewing || !hudActive()) hideLanes()
        // A live session redraws its real card and badge at the new place on the next frame.
        drawnKey = null
        refresh()
    }

    /** Called only from the DUMP-protected receiver in the private Monjaro test build. */
    fun preview(context: Context) = main.post {
        app = context.applicationContext
        if (!supported(context)) {
            Log.w(TAG, "preview unavailable: exact KX11 display profile or overlay permission missing")
            return@post
        }
        previewUntil = SystemClock.elapsedRealtime() + PREVIEW_MILLIS
        main.removeCallbacks(expire)
        main.postDelayed(expire, PREVIEW_MILLIS)
        refresh()
    }

    private fun refresh() {
        val context = app ?: return
        if (hudActive() && supported(context)) scheduleCard(0L) else stopCard()
        val previewActive = SystemClock.elapsedRealtime() < previewUntil
        val navStyle = MonjaroHudLayout.style(context, HudWidget.NAV_CARD)
        if (!MonjaroHudGuidancePolicy.showGuidance(
                liveEnabled, route.connected, route.maneuverType != null, previewActive) || !supported(context) ||
            !navStyle.shown) {
            hide()
            // Waze's lanes come from its copied card (see copyCard); otherwise there are none to show.
            if (!previewLanes && !copyingCard()) hideLanes()
            return
        }
        val actual = route.takeIf { it.connected && it.maneuverType != null }
        val current = actual
            ?: CarPlayGlance.Snapshot(connected = true, maneuverType = 2, distanceMeters = 250, road = "HUD preview")
        val currentLanes = if (actual != null) lanes else listOf(
            LaneGuidanceLane(0, 1, 0, null),
            LaneGuidanceLane(1, 2, 0, null),
            LaneGuidanceLane(2, 1, 30, null),
        )
        val box = MonjaroHudLayout.box(HudWidget.NAV_CARD, navStyle)
        val target = view ?: create(context, box) ?: return
        place(target, box)
        target.tint = MonjaroHudLayout.color(navStyle)
        target.route = current
        if (!previewLanes) {
            if (currentLanes.isEmpty()) hideLanes() else showLanes(context, routeLanes(context, currentLanes, editing = false))
        }
        target.invalidate()
    }

    private fun supported(context: Context): Boolean {
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(DISPLAY_ID) ?: return false
        val size = Point()
        @Suppress("DEPRECATION") display.getRealSize(size)
        return MonjaroHudGuidancePolicy.previewAllowed(
            Build.VERSION.SDK_INT, Build.FINGERPRINT, Build.PRODUCT, Build.MODEL,
            display.displayId, size.x, size.y, display.rotation, Settings.canDrawOverlays(context))
    }

    private fun create(context: Context, box: HudBox): GuidanceView? {
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(DISPLAY_ID) ?: return null
        val size = Point()
        @Suppress("DEPRECATION") display.getRealSize(size)
        if (size.x != 1920 || size.y != 1080 || display.rotation != 0) return null
        val displayContext = context.createDisplayContext(display)
        val manager = displayContext.getSystemService(WindowManager::class.java) ?: return null
        val target = GuidanceView(displayContext)
        val params = WindowManager.LayoutParams(box.width, box.height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = box.x; y = box.y
            title = "DiPlay KX11 guidance preview"
        }
        return runCatching {
            manager.addView(target, params)
            windows = manager
            view = target
            Log.i(TAG, "direct guidance on display 2 at ${box.x},${box.y} ${box.width}x${box.height}")
            target
        }.onFailure { Log.w(TAG, "guidance preview refused", it) }.getOrNull()
    }

    private fun copyingCard(): Boolean = MonjaroHudGuidancePolicy.copyTurnCard(
        liveEnabled, route.connected, route.maneuverType != null, route.routeApp)

    /** The frame loop runs during any live CarPlay session: Waze's turn and every app's speed limit. */
    private fun hudActive(): Boolean = liveEnabled && route.connected

    private fun scheduleCard(delay: Long) {
        if (cardScheduled) return
        cardScheduled = true
        main.postDelayed(cardTick, delay)
    }

    private fun stopCard() {
        main.removeCallbacks(cardTick)
        cardScheduled = false
        cardLogged = false
        limitHold.clear()
        drawnKey = null
        if (!previewCard) hideCard()
        if (!previewLimit) hideLimit()
        alertSeenAt = 0L
        alertPassed = false
        noLimitSince = 0L
        slowReadAt = 0L
        buffers.fill(null)
        if (!previewAlert) hideAlert()
        if (!previewLanes) hideLanes()
    }

    private fun copyCard() {
        val context = app ?: return
        if (!hudActive()) return stopCard()
        if (copyingCard() && !cardLogged) {
            cardLogged = true
            Log.i(TAG, "${route.routeApp} sends no turn data; reading its CarPlay turn card for the HUD")
        }
        val now = SystemClock.elapsedRealtime()
        val slow = now - slowReadAt >= LIMIT_MILLIS - SLOW_SLACK_MILLIS
        val cardWanted = !previewCard && copyingCard() && MonjaroHudLayout.style(context, HudWidget.NAV_CARD).shown
        val limitWanted = slow && !previewLimit && MonjaroHudLayout.style(context, HudWidget.SPEED_LIMIT).shown
        val alertWanted = slow && !previewAlert && MonjaroHudLayout.style(context, HudWidget.WAZE_ALERT).shown
        if (!cardWanted && !limitWanted && !alertWanted) {
            // Nothing to read this tick: no copy of the picture at all. A widget switched off goes away.
            if (!previewCard) hideCard()
            if (!previewLanes && copyingCard()) hideLanes()
            if (slow && !previewLimit) hideLimit()
            if (slow && !previewAlert) hideAlert()
            scheduleCard(if (copyingCard()) CARD_MILLIS else LIMIT_MILLIS)
            return
        }
        if (slow) slowReadAt = now
        CarPlayVideoTap.frame(main) { frame ->
            if (!hudActive()) return@frame stopCard()
            val cardStyle = MonjaroHudLayout.style(context, HudWidget.NAV_CARD)
            if (!previewCard) {
                cardTint = MonjaroHudLayout.color(cardStyle)
                cardLanes = null
                val card = if (copyingCard() && cardStyle.shown) frame?.let(::drawCard) else null
                if (card != null) showCard(context, card) else hideCard()
            }
            // The limit and alerts change slowly: read once a second, and keep what shows in between.
            if (slow && !previewLimit) {
                val limit = if (limitWanted) drawLimit(context, frame) else null
                if (limit != null) showLimit(context, limit) else hideLimit()
                pulseLimit()
            }
            if (!previewLanes) {
                val strip = cardLanes?.let { cardLaneBitmap(context, it) }
                if (strip != null) showLanes(context, strip) else if (copyingCard()) hideLanes()
            }
            if (slow && !previewAlert) {
                val alert = if (alertWanted) frame?.let { drawAlert(context, it) } else null
                if (alert != null) showAlert(context, alert) else hideAlert()
            }
            if (slow) frame?.let { noLimitPicture(context, it) }
            scheduleCard(if (copyingCard()) CARD_MILLIS else LIMIT_MILLIS)
        }
    }

    /**
     * Reads the number on the map's speed-limit sign and draws DiPlay's own badge with it: a red ring
     * and the limit in the head unit's condensed bold font, or a red disc when the map shows the driver
     * is over the limit. [limitHold] decides the number: see [SpeedLimitHold].
     */
    private fun drawLimit(context: Context, frame: Bitmap?): Bitmap? {
        val now = SystemClock.elapsedRealtime()
        var sign: SpeedLimitSign.Sign? = null
        var read: Int? = null
        // No picture (CarPlay is off the centre screen): no sign, so the hold keeps the last limit a while.
        if (frame != null) {
            val left = (frame.width * SpeedLimitSign.SEARCH_LEFT).toInt()
            val width = frame.width - left
            val height = (frame.height * SpeedLimitSign.SEARCH_BOTTOM).toInt()
            val pixels = buffer(LIMIT_BUFFER, width * height)
            frame.getPixels(pixels, 0, width, left, 0, width, height)
            sign = SpeedLimitSign.find(pixels, width, height, frame.height / 720f)
            read = sign?.let { readLimit(pixels, width, it) }
            if (sign != null && read == null && now - unreadPictureAt >= UNREAD_PICTURE_MILLIS) {
                // The evidence for the digits it lacks (2GIS has only 6 and 0 so far).
                unreadPictureAt = now
                HudFrameLog.save(context, frame, "limit-unread-${route.routeApp.ifBlank { "app" }}", UNREAD_PICTURES)
            }
        }
        val speed = carSpeed()
        val stopped = speed != null && speed < STOPPED_KMH
        val shown = limitHold.update(read, sign != null, sign?.filled == true, now, stopped)
            ?: run { loggedLimit = null; return null }
        val red = limitHold.filled || (speed != null && speed > shown)
        shownRed = red
        if (shown != loggedLimit || red != loggedFilled) {
            loggedLimit = shown
            loggedFilled = red
            Log.i(TAG, "speed limit $shown${if (red) " (over the limit at ${speed ?: "?"} km/h)" else ""}; " +
                "car sign ${carSignCode?.let { "raw=$it limit=${EcarxVehicleData.carSignLimit(it) ?: "-"}" } ?: "unread"}")
        }
        return renderLimit(context, shown, red, editing = false)
    }

    /** The cluster's speed, rounded, while the car reports it; null when unknown or stale. */
    private fun carSpeed(): Int? = speedKmh?.takeIf { SystemClock.elapsedRealtime() - speedAt <= SPEED_FRESH_MILLIS }

    /** A new speed: turns the badge red or back at once, rather than at the next once-a-second read. */
    private fun onSpeed(context: Context, kmh: Float?) {
        speedKmh = kmh?.let { kotlin.math.round(it).toInt() }
        speedAt = SystemClock.elapsedRealtime()
        val limit = limitHold.shown ?: return
        if (previewLimit || limitView == null) return
        val speed = speedKmh
        val red = limitHold.filled || (speed != null && speed > limit)
        if (red == shownRed) return
        shownRed = red
        loggedFilled = red
        Log.i(TAG, "speed limit $limit${if (red) " (over the limit at $speed km/h)" else " (back under)"}")
        renderLimit(context, limit, red, editing = false)?.let { showLimit(context, it) }
        pulseLimit()
    }

    /** Over the limit the badge beats like a heart, so the change catches the eye; otherwise it stays still. */
    private fun pulseLimit() {
        val view = limitView ?: return
        val geometry = limitGeometry ?: return
        val badge = geometry.badge
        val window = geometry.window
        view.pivot(badge.x - window.x + badge.width / 2f, badge.y - window.y + badge.height / 2f)
        view.pulsing = shownRed && !previewLimit
    }

    /** The badge where the layout puts it, and (if wanted) a black disc over the factory sign, in one window. */
    private data class LimitGeometry(val window: HudBox, val badge: HudBox, val cover: Boolean)

    private fun limitGeometry(context: Context, editing: Boolean): LimitGeometry? {
        val style = MonjaroHudLayout.style(context, HudWidget.SPEED_LIMIT)
        if (!style.shown) return null
        val badge = MonjaroHudLayout.box(HudWidget.SPEED_LIMIT, style)
        val cover = MonjaroHudLayout.hideFactoryLimit(context)
        var left = badge.x - 1
        var top = badge.y - 1
        var right = badge.x + badge.width + 1
        var bottom = badge.y + badge.height + 1
        if (cover) {
            left = minOf(left, FACTORY_X - FACTORY_COVER / 2 - 1)
            top = minOf(top, FACTORY_Y - FACTORY_COVER / 2 - 1)
            right = maxOf(right, FACTORY_X + FACTORY_COVER / 2 + 1)
            bottom = maxOf(bottom, FACTORY_Y + FACTORY_COVER / 2 + 1)
        }
        return LimitGeometry(HudBox(left, top, right - left, bottom - top), badge, cover)
    }

    /**
     * Draws DiPlay's badge: a red ring and the limit in the head unit's condensed bold font, or a red
     * disc when the map shows the driver is over the limit. Black is no light on the windshield; the
     * rest of the window is clear.
     */
    private fun renderLimit(context: Context, limit: Int, filled: Boolean, editing: Boolean): Bitmap? {
        val geometry = limitGeometry(context, editing) ?: return null
        val key = Triple(limit, filled, geometry) to editing
        if (key == drawnKey) return limitBitmap
        drawnKey = key
        val window = geometry.window
        val badge = limitBitmap?.takeIf { it.width == window.width && it.height == window.height }
            ?: Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888).also { limitBitmap = it }
        limitGeometry = geometry
        val canvas = Canvas(badge)
        canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        if (geometry.cover) {
            canvas.drawCircle((FACTORY_X - window.x).toFloat(), (FACTORY_Y - window.y).toFloat(), FACTORY_COVER / 2f, coverPaint)
        }
        val box = geometry.badge
        val scale = box.width / BADGE_SIZE.toFloat()
        val cx = box.x - window.x + box.width / 2f
        val cy = box.y - window.y + box.height / 2f
        val radius = box.width / 2f
        val ring = LIMIT_RING * scale
        canvas.drawCircle(cx, cy, radius, coverPaint)
        if (filled) {
            canvas.drawCircle(cx, cy, radius - 1f, discPaint)
        } else {
            // A real sign: white face inside the red ring, dark digits.
            canvas.drawCircle(cx, cy, radius - ring - 1f, facePaint)
            ringPaint.strokeWidth = ring
            canvas.drawCircle(cx, cy, radius - ring / 2 - 1f, ringPaint)
        }
        limitPaint.color = if (filled) Color.WHITE else Color.BLACK
        val text = limit.toString()
        limitPaint.textSize = (if (text.length > 2) LIMIT_TEXT_3 else LIMIT_TEXT) * scale
        val bounds = android.graphics.Rect()
        limitPaint.getTextBounds(text, 0, text.length, bounds)
        canvas.drawText(text, cx, cy - bounds.exactCenterY(), limitPaint)
        if (editing) canvas.drawRect(cx - radius, cy - radius, cx + radius, cy + radius, outlinePaint)
        return badge
    }

    private fun readLimit(pixels: IntArray, stride: Int, sign: SpeedLimitSign.Sign): Int? {
        val inset = ((sign.right - sign.left + 1) * SpeedLimitSign.RING).toInt()
        val x0 = sign.left + inset
        val y0 = sign.top + inset
        val w = sign.right - inset - x0 + 1
        val h = sign.bottom - inset - y0 + 1
        if (w <= 4 || h <= 4) return null
        val luma = IntArray(w * h) { i -> WazeCardReader.luma(pixels[(y0 + i / w) * stride + x0 + i % w]) }
        // Waze shows the limit while driving without a route too, when no app sends route guidance:
        // then the digits of the last route app, or Waze's with a cap so an unlike sign reads as nothing.
        if (route.routeApp.isNotBlank()) lastRouteApp = route.routeApp
        val digits = WazeDigits.forRoute(route.routeApp) ?: WazeDigits.forRoute(lastRouteApp)
            ?: WazeDigits.Digits(WazeDigits.waze.templates, NO_ROUTE_MAX_DISTANCE)
        val glyphs = SpeedLimitSign.glyphs(luma, w, h)
        val read = SpeedLimitSign.read(glyphs, digits.templates, digits.maxDistance)
        if (read == null && unreadLogged < UNREAD_LOG_MAX) {
            // A sign it cannot read, once per shape: the evidence (and templates) for the next build.
            val described = glyphs.take(3).joinToString(" | ", transform = SpeedLimitSign::describe)
            if (described != lastUnreadSign) {
                lastUnreadSign = described
                unreadLogged++
                Log.i(TAG, "${route.routeApp} speed limit not read${if (sign.filled) " (red sign)" else ""}: " +
                    "${glyphs.size} digits $described")
            }
        }
        return read
    }

    /**
     * Copies the alert Waze shows (a camera, a speed bump, police…) onto the HUD: its icon and distance,
     * see [WazeAlertReader]. It stays [ALERT_HOLD_MILLIS] after Waze stops showing it, so it does not
     * flicker while the card animates. The first picture of each alert is kept for calibration.
     */
    private fun drawAlert(context: Context, frame: Bitmap): Bitmap? {
        val style = MonjaroHudLayout.style(context, HudWidget.WAZE_ALERT)
        if (!style.shown) return null
        val scale = frame.height / 720f
        val now = SystemClock.elapsedRealtime()
        val found = readAlert(frame, scale)
        if (found == null) {
            if (alertSeenAt != 0L && now - alertSeenAt <= ALERT_HOLD_MILLIS) return alertBitmap.takeUnless { alertPassed }
            if (alertSeenAt != 0L) Log.i(TAG, "Waze alert cleared")
            alertSeenAt = 0L
            distanceRead = null
            alertPassed = false
            return null
        }
        if (alertSeenAt == 0L) {
            val type = WazeAlertReader.type(found.first.pixels, found.first.width, found.second.icon)
            Log.i(TAG, "Waze alert ${found.second.kind.name.lowercase()} ${type.name.lowercase()}: " +
                "icon ${found.second.icon} text ${found.second.text}")
            HudFrameLog.save(context, frame, "alert", ALERT_PICTURES)
        }
        alertSeenAt = now
        val (region, alert) = found
        val distance = alertDistance(region, alert, now)
        // Passed: the alert had a distance and none has read for ALERT_PASSED_MILLIS. Waze keeps the
        // alert up a while after the camera or bump; DiPlay drops it until Waze shows the next one.
        if (!alertPassed && distance == null && distanceRead != null && now - distanceReadAt > ALERT_PASSED_MILLIS) {
            alertPassed = true
            Log.i(TAG, "Waze alert passed: hidden ${ALERT_PASSED_MILLIS / 1000} s after its distance went")
        }
        // A fresh distance after that is the next alert, which Waze showed without clearing the card.
        if (alertPassed && distance != null && distanceReadAt == now) alertPassed = false
        if (alertPassed) return null
        val box = MonjaroHudLayout.box(HudWidget.WAZE_ALERT, style)
        val target = alertBitmap?.takeIf { it.width == box.width && it.height == box.height }
            ?: Bitmap.createBitmap(box.width, box.height, Bitmap.Config.ARGB_8888).also { alertBitmap = it }
        val canvas = Canvas(target)
        canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        WazeAlertPainter.draw(canvas, box.width.toFloat(), box.height.toFloat(), region.pixels, region.width, alert,
            distance, MonjaroHudLayout.color(style))
        return target
    }

    /**
     * The alert's distance as text, or null for the icon alone. A frame that does not read keeps the
     * last reading for [ALERT_HOLD_MILLIS], so the text does not switch between the two looks.
     */
    private fun alertDistance(region: Region, alert: WazeAlertReader.Alert, now: Long): String? {
        if (!alert.distance) return null
        val font = if (alert.kind == WazeAlertReader.Kind.PILL) WazeDistance.bold else WazeDistance.regular
        val read = WazeDistance.read(region.pixels, region.width, alert.text, alert.background, font,
            prefix = alert.kind == WazeAlertReader.Kind.CARD)
        if (read != null) {
            if (read != distanceRead) Log.i(TAG, "Waze alert distance $read")
            distanceRead = read
            distanceReadAt = now
            return read
        }
        return distanceRead?.takeIf { now - distanceReadAt <= ALERT_HOLD_MILLIS }
    }

    private class Region(val pixels: IntArray, val width: Int)

    /**
     * The card first (it names the alert and its distance), else the pill under the car arrow. A few
     * probe rows decide whether a region is worth reading in full; the buffers are kept between frames.
     */
    private fun readAlert(frame: Bitmap, scale: Float): Pair<Region, WazeAlertReader.Alert>? {
        val r = WazeAlertReader
        val cardTop = (frame.height * r.CARD_TOP).toInt()
        val cardWidth = (frame.width * r.CARD_RIGHT).toInt()
        val cardHeight = frame.height - cardTop
        if (probe(frame, 0, cardTop, cardWidth, cardHeight, r.cardProbeStep(scale)) { row -> r.buttonRow(row, cardWidth, scale) }) {
            val card = buffer(CARD_BUFFER, cardWidth * cardHeight)
            frame.getPixels(card, 0, cardWidth, 0, cardTop, cardWidth, cardHeight)
            r.card(card, cardWidth, cardHeight, scale)?.let { return Region(card, cardWidth) to it }
        }
        val pillLeft = (frame.width * r.PILL_LEFT).toInt()
        val pillWidth = (frame.width * r.PILL_RIGHT).toInt() - pillLeft
        val pillTop = (frame.height * r.PILL_TOP).toInt()
        val pillHeight = frame.height - pillTop
        if (!probe(frame, pillLeft, pillTop, pillWidth, pillHeight, r.pillProbeStep(scale)) { row -> r.pillRow(row, pillWidth, scale) }) {
            return null
        }
        val pill = buffer(PILL_BUFFER, pillWidth * pillHeight)
        frame.getPixels(pill, 0, pillWidth, pillLeft, pillTop, pillWidth, pillHeight)
        return r.pill(pill, pillWidth, pillHeight, scale)?.let { Region(pill, pillWidth) to it }
    }

    /** Whether any row of the region, [step] rows apart, passes [test]. */
    private inline fun probe(frame: Bitmap, left: Int, top: Int, width: Int, height: Int, step: Int,
                             test: (IntArray) -> Boolean): Boolean {
        val row = buffer(PROBE_BUFFER, width)
        var y = step / 2
        while (y < height) {
            frame.getPixels(row, 0, width, left, top + y, width, 1)
            if (test(row)) return true
            y += step
        }
        return false
    }

    /** An array of exactly [size] for [slot], kept between frames (the frame size rarely changes). */
    private fun buffer(slot: Int, size: Int): IntArray =
        buffers[slot]?.takeIf { it.size == size } ?: IntArray(size).also { buffers[slot] = it }

    /** Keeps a picture now and then while no route is set and no limit sign is seen: where is Waze's sign? */
    private fun noLimitPicture(context: Context, frame: Bitmap) {
        val now = SystemClock.elapsedRealtime()
        if (limitHold.shown != null || route.maneuverType != null || copyingCard()) { noLimitSince = 0L; return }
        if (noLimitSince == 0L) { noLimitSince = now; return }
        if (now - noLimitSince < NO_LIMIT_PICTURE_MILLIS) return
        noLimitSince = now
        HudFrameLog.save(context, frame, "no-limit", NO_LIMIT_PICTURES)
    }

    private fun sampleAlert(context: Context): Bitmap? {
        val style = MonjaroHudLayout.style(context, HudWidget.WAZE_ALERT)
        val box = MonjaroHudLayout.box(HudWidget.WAZE_ALERT, style)
        val target = Bitmap.createBitmap(box.width, box.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        WazeAlertPainter.sample(canvas, box.width.toFloat(), box.height.toFloat(), MonjaroHudLayout.color(style))
        if (MonjaroHudLayout.selected == HudWidget.WAZE_ALERT) {
            canvas.drawRect(1f, 1f, box.width - 1f, box.height - 1f, outlinePaint)
        }
        alertBitmap = target
        return target
    }

    private fun showAlert(context: Context, bitmap: Bitmap) {
        val style = MonjaroHudLayout.style(context, HudWidget.WAZE_ALERT)
        val box = MonjaroHudLayout.box(HudWidget.WAZE_ALERT, style)
        alertView?.let { place(it, box); it.bitmap = bitmap; it.invalidate(); return }
        alertView = addWindow(context, bitmap, box.width, box.height, box.x, box.y, "DiPlay KX11 Waze alert",
            opaque = false)
    }

    private fun hideAlert() {
        val target = alertView ?: return
        alertView = null
        runCatching { target.context.getSystemService(WindowManager::class.java)?.removeViewImmediate(target) }
    }

    /** The lane strip read from Waze's card this frame (white, the card's tint), or null. */
    private var cardLanes: Bitmap? = null
    private var lanesView: CardView? = null

    /** Waze's lane strip, scaled to fit the lane widget and centred in it. */
    private fun cardLaneBitmap(context: Context, strip: Bitmap): Bitmap? {
        val style = MonjaroHudLayout.style(context, HudWidget.LANES)
        if (!style.shown) { strip.recycle(); return null }
        val box = MonjaroHudLayout.box(HudWidget.LANES, style)
        val target = Bitmap.createBitmap(box.width, box.height, Bitmap.Config.ARGB_8888)
        val scale = minOf(box.height / strip.height.toFloat(), box.width / strip.width.toFloat())
        val w = strip.width * scale
        val h = strip.height * scale
        val left = (box.width - w) / 2
        val top = (box.height - h) / 2
        val tinted = Paint(cardPaint).apply {
            colorFilter = android.graphics.PorterDuffColorFilter(MonjaroHudLayout.color(style), android.graphics.PorterDuff.Mode.SRC_IN)
        }
        Canvas(target).drawBitmap(strip, null, android.graphics.RectF(left, top, left + w, top + h), tinted)
        strip.recycle()
        return target
    }

    /** Lanes the route sent (Apple Maps and other apps with lane data), drawn as shapes. */
    private fun routeLanes(context: Context, list: List<LaneGuidanceLane>, editing: Boolean): Bitmap {
        val style = MonjaroHudLayout.style(context, HudWidget.LANES)
        val box = MonjaroHudLayout.box(HudWidget.LANES, style)
        val target = Bitmap.createBitmap(box.width, box.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        HudWidgetPainter.lanes(canvas, box.width.toFloat(), box.height.toFloat(), MonjaroHudLayout.color(style), list)
        if (editing && MonjaroHudLayout.selected == HudWidget.LANES) {
            canvas.drawRect(1f, 1f, box.width - 1f, box.height - 1f, outlinePaint)
        }
        return target
    }

    private fun showLanes(context: Context, bitmap: Bitmap) {
        val style = MonjaroHudLayout.style(context, HudWidget.LANES)
        if (!style.shown) { bitmap.recycle(); return hideLanes() }
        val box = MonjaroHudLayout.box(HudWidget.LANES, style)
        lanesView?.let { view ->
            place(view, box)
            val old = view.bitmap
            view.bitmap = bitmap
            view.invalidate()
            if (old !== bitmap) old?.recycle()
            return
        }
        lanesView = addWindow(context, bitmap, box.width, box.height, box.x, box.y, "DiPlay KX11 lanes", opaque = false)
    }

    private fun hideLanes() {
        val target = lanesView ?: return
        lanesView = null
        runCatching { target.context.getSystemService(WindowManager::class.java)?.removeViewImmediate(target) }
    }

    private fun showLimit(context: Context, bitmap: Bitmap) {
        val box = limitGeometry?.window ?: return
        limitView?.let { place(it, box); it.bitmap = bitmap; it.invalidate(); return }
        limitView = addWindow(context, bitmap, box.width, box.height, box.x, box.y, "DiPlay KX11 speed limit",
            opaque = false)
    }

    /** Moves or resizes a window to [box] when the layout changed. */
    private fun place(view: View, box: HudBox) {
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        if (params.x == box.x && params.y == box.y && params.width == box.width && params.height == box.height) return
        params.x = box.x; params.y = box.y; params.width = box.width; params.height = box.height
        runCatching { view.context.getSystemService(WindowManager::class.java)?.updateViewLayout(view, params) }
    }

    private fun hideLimit() {
        val target = limitView ?: return
        limitView = null
        runCatching { target.context.getSystemService(WindowManager::class.java)?.removeViewImmediate(target) }
    }

    private fun addWindow(context: Context, bitmap: Bitmap, width: Int, height: Int, x: Int, y: Int, title: String,
                          opaque: Boolean = true): CardView? {
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(DISPLAY_ID) ?: return null
        val displayContext = context.createDisplayContext(display)
        val manager = displayContext.getSystemService(WindowManager::class.java) ?: return null
        val target = CardView(displayContext).apply { this.bitmap = bitmap; this.opaque = opaque }
        val params = WindowManager.LayoutParams(width, height,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            this.x = x; this.y = y
            this.title = title
        }
        return runCatching {
            manager.addView(target, params)
            Log.i(TAG, "$title on display 2 at $x,$y ${width}x$height")
            target
        }.onFailure { Log.w(TAG, "$title refused", it) }.getOrNull()
    }

    // DiPlay's badge goes where the HUD layout puts it: by default right on the car's own sign (from three
    // windshield photos, centred about (580,881) and about 48 px across), so the driver reads the map's
    // limit, not the car's, which is often wrong. The car draws its sign over DiPlay's picture, so neither
    // the badge nor the black disc can hide it fully (Dec 2026).
    private const val LIMIT_MILLIS = 1000L
    private const val BADGE_SIZE = 64
    private const val FACTORY_X = 580
    private const val FACTORY_Y = 881
    private const val FACTORY_COVER = 58
    private const val LIMIT_RING = 6f
    private const val LIMIT_TEXT = 30f
    private const val LIMIT_TEXT_3 = 24f
    private const val SAMPLE_LIMIT = 80
    private const val UNREAD_LOG_MAX = 40
    private val LIMIT_FONT: android.graphics.Typeface =
        android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
    private var limitView: CardView? = null
    private var alertView: CardView? = null
    private var alertBitmap: Bitmap? = null
    private var alertSeenAt = 0L
    private var distanceRead: String? = null
    private var distanceReadAt = 0L
    /** The current alert's distance went more than [ALERT_PASSED_MILLIS] ago: it stays hidden. */
    private var alertPassed = false
    private const val ALERT_PASSED_MILLIS = 5_000L
    private var noLimitSince = 0L
    /** Pixel buffers reused between frames, by slot. */
    private val buffers = arrayOfNulls<IntArray>(6)
    private const val CARD_BUFFER = 0
    private const val PILL_BUFFER = 1
    private const val PROBE_BUFFER = 2
    private const val LIMIT_BUFFER = 3
    private const val TURN_PIXELS = 4
    private const val TURN_LUMA = 5
    /** When the speed limit and alerts were last read: once a second, even while the turn card is read twice. */
    private var slowReadAt = 0L
    private const val SLOW_SLACK_MILLIS = 100L
    private const val ALERT_HOLD_MILLIS = 2_000L
    private const val ALERT_PICTURES = 20
    private const val NO_LIMIT_PICTURE_MILLIS = 60_000L
    private const val NO_LIMIT_PICTURES = 10
    private var lastUnreadSign: String? = null
    private var unreadLogged = 0
    private var limitBitmap: Bitmap? = null
    private val limitHold = SpeedLimitHold(holdMillis = 4_000L, missingHoldMillis = 20_000L, speedingHoldMillis = 60_000L)
    private var speedKmh: Int? = null
    /** The car's own sign code (`TsType`) for the log, to compare with the map's limit. */
    private var carSignCode: Int? = null
    private var speedAt = 0L
    private var shownRed = false
    private var lastRouteApp = ""
    /** Waze's own signs while no route runs measured up to 0.20 from its templates (Dec 2026). */
    private const val NO_ROUTE_MAX_DISTANCE = 0.25f
    private var stopSpeed: (() -> Unit)? = null
    private var unreadPictureAt = Long.MIN_VALUE / 2
    /** Below this the car counts as stopped: the limit cannot change, so it stays while Waze hides it. */
    private const val STOPPED_KMH = 5
    private const val SPEED_FRESH_MILLIS = 2_000L
    private const val UNREAD_PICTURE_MILLIS = 10_000L
    private const val UNREAD_PICTURES = 20
    private var drawnKey: Any? = null
    private var limitGeometry: LimitGeometry? = null
    private var loggedLimit: Int? = null
    private var loggedFilled = false
    private var cardTint = Color.WHITE
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(150, 255, 255, 255)
    }
    private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val limitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = LIMIT_FONT
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }
    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(230, 30, 30) }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(230, 30, 30)
        style = Paint.Style.STROKE
        strokeWidth = LIMIT_RING
    }

    /** A sample card for placing it, in the card's colour; outlined while it is selected. */
    private fun sampleCard(context: Context): Bitmap {
        val tint = MonjaroHudLayout.color(MonjaroHudLayout.style(context, HudWidget.NAV_CARD))
        val target = Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        if (MonjaroHudLayout.selected == HudWidget.NAV_CARD) {
            canvas.drawRect(1f, 1f, CARD_WIDTH - 1f, CARD_HEIGHT - 1f, outlinePaint)
        }
        HudWidgetPainter.sampleCard(canvas, CARD_WIDTH.toFloat(), CARD_HEIGHT.toFloat(), tint)
        return target
    }

    /**
     * Finds the turn card in [frame], reads its arrow, distance, road and lanes, and redraws them in
     * white on black (clear on the windshield): no card, map or colours, the same by day and night.
     */
    private fun drawCard(frame: Bitmap): Bitmap? {
        val p = MonjaroHudGuidancePolicy
        val width = frame.width
        val height = frame.height
        val scanLeft = (width * p.CARD_SCAN_LEFT).toInt()
        val scanRight = (width * p.CARD_SCAN_RIGHT).toInt()
        val referenceY = (height * p.CARD_REFERENCE_Y).toInt()
        val reference = p.cardReference(frame.getPixel(scanLeft, referenceY), frame.getPixel(scanRight, referenceY))
            ?: return null
        val scan = (height * p.CARD_SCAN_BOTTOM).toInt()
        val left = IntArray(scan)
        val right = IntArray(scan)
        frame.getPixels(left, 0, 1, scanLeft, 0, 1, scan)
        frame.getPixels(right, 0, 1, scanRight, 0, 1, scan)
        val rows = p.cardRows(left, right, reference, maxGap = (height * p.CARD_MAX_GAP).toInt(),
            maxTop = (height * p.CARD_MAX_TOP).toInt(), minHeight = (height * p.CARD_MIN_HEIGHT).toInt()) ?: return null
        val x0 = (width * (p.CARD_LEFT + p.CARD_INSET)).toInt()
        val cardWidth = (width * (p.CARD_RIGHT - p.CARD_INSET)).toInt() - x0
        val cardHeight = rows.last - rows.first + 1
        // The card's height changes with its content: buffers at least this big, kept between frames.
        val size = cardWidth * cardHeight
        val pixels = buffers[TURN_PIXELS]?.takeIf { it.size >= size } ?: IntArray(size).also { buffers[TURN_PIXELS] = it }
        val luma = buffers[TURN_LUMA]?.takeIf { it.size >= size } ?: IntArray(size).also { buffers[TURN_LUMA] = it }
        frame.getPixels(pixels, 0, cardWidth, x0, rows.first, cardWidth, cardHeight)
        for (i in 0 until size) luma[i] = WazeCardReader.luma(pixels[i])
        val background = WazeCardReader.luma(reference)
        val card = WazeCardReader.read(luma, cardWidth, cardHeight, background, height / 720f) ?: return null

        val target = cardBitmap ?: Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
            .also { cardBitmap = it }
        val canvas = Canvas(target)
        // Clear, not black: a black window would hide widgets under the card (such as the left signal).
        canvas.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        // The same layout as a route app that sends its turns (GuidanceView): arrow left, distance and
        // road beside it. The lanes go to their own widget, centred over the car.
        /** Draws one part fitted into [room], keeping its shape; [centre] centres it, else top-left. */
        fun part(box: WazeCardReader.Box, text: Boolean, room: android.graphics.RectF, centre: Boolean) {
            val bitmap = whiteShape(luma, cardWidth, box, background, text) ?: return
            val scale = minOf(room.height() / bitmap.height, room.width() / bitmap.width)
            val w = bitmap.width * scale
            val h = bitmap.height * scale
            val left = if (centre) room.centerX() - w / 2 else room.left
            val top = if (centre) room.centerY() - h / 2 else room.top
            canvas.drawBitmap(bitmap, null, android.graphics.RectF(left, top, left + w, top + h), cardPaint)
            bitmap.recycle()
        }
        part(card.arrow, false, GUIDE_ARROW, centre = true)
        val textRight = CARD_WIDTH - 8f
        val distanceBox = WazeAlertReader.Box(card.distance.left, card.distance.top, card.distance.right, card.distance.bottom)
        val distance = WazeDistance.read(pixels, cardWidth, distanceBox, reference, WazeDistance.bold, prefix = false)
        guidePaint.color = cardTint
        if (distance != null) {
            guidePaint.textSize = GUIDE_DISTANCE_SIZE
            canvas.drawText(distance, GUIDE_TEXT_X, GUIDE_DISTANCE_Y, guidePaint)
        } else {
            val capHeight = GUIDE_DISTANCE_SIZE * CAP_SHARE
            part(card.distance, false, android.graphics.RectF(GUIDE_TEXT_X, GUIDE_DISTANCE_Y - capHeight, textRight,
                GUIDE_DISTANCE_Y), centre = false)
        }
        if (distance != turnDistanceLogged) {
            turnDistanceLogged = distance
            Log.i(TAG, "Waze turn distance ${distance ?: "not read: copied"}")
        }
        cardLanes = card.lanes?.let { whiteShape(luma, cardWidth, it, background, false) }
        // The road, copied: names are any text in any script. Its box allows for descenders.
        card.road?.let {
            val capHeight = GUIDE_ROAD_SIZE * CAP_SHARE
            part(it, true, android.graphics.RectF(GUIDE_TEXT_X, GUIDE_ROAD_Y - capHeight, textRight,
                GUIDE_ROAD_Y - capHeight + capHeight * ROAD_BOX), centre = false)
        }
        // Under the road: "then" and the next maneuver's arrow, from Waze's "and then" row.
        card.then?.let { next ->
            guidePaint.textSize = GUIDE_THEN_SIZE
            canvas.drawText("then", GUIDE_TEXT_X, GUIDE_THEN_Y, guidePaint)
            val x = GUIDE_TEXT_X + guidePaint.measureText("then") + 8f
            val middle = GUIDE_THEN_Y - GUIDE_THEN_SIZE * CAP_SHARE / 2
            part(next, false, android.graphics.RectF(x, middle - GUIDE_THEN_ARROW / 2, x + GUIDE_THEN_ARROW * 1.5f,
                middle + GUIDE_THEN_ARROW / 2), centre = true)
        }
        return target
    }

    // Smaller than the card on the centre screen, so every part is scaled down and stays sharp.
    /** Where GuidanceView draws a route app's turn, in the 400×186 card; Waze's copy follows it. */
    private val GUIDE_ARROW = android.graphics.RectF(16f, 12f, 112f, 108f)
    private const val GUIDE_TEXT_X = 125f
    private const val GUIDE_DISTANCE_Y = 62f
    private const val GUIDE_DISTANCE_SIZE = 33f
    private const val GUIDE_ROAD_Y = 91f
    private const val GUIDE_ROAD_SIZE = 19f
    private const val GUIDE_THEN_Y = 124f
    private const val GUIDE_THEN_SIZE = 17f
    private const val GUIDE_THEN_ARROW = 24f
    /** Capital height over text size, for placing copied text on the same baseline. */
    private const val CAP_SHARE = 0.72f
    /** A copied road name's box over its capital height: room for descenders and accents. */
    private const val ROAD_BOX = 1.35f
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var turnDistanceLogged: String? = "none"

    /** One card part as a white shape whose opacity is its contrast with the card, cropped to its ink. */
    private fun whiteShape(luma: IntArray, stride: Int, box: WazeCardReader.Box, background: Int, text: Boolean): Bitmap? {
        val width = box.right - box.left + 1
        val height = box.bottom - box.top + 1
        if (width <= 0 || height <= 0) return null
        val alpha = IntArray(width * height) { i ->
            val value = luma[(box.top + i / width) * stride + box.left + i % width]
            val a = if (text) WazeCardReader.textAlpha(value, background) else WazeCardReader.alpha(value, background)
            (a * 255).toInt()
        }
        var top = height; var bottom = -1; var left = width; var right = -1
        for (i in alpha.indices) if (alpha[i] > INK) {
            val x = i % width; val yy = i / width
            if (yy < top) top = yy; if (yy > bottom) bottom = yy
            if (x < left) left = x; if (x > right) right = x
        }
        if (bottom < 0) return null
        val w = right - left + 1
        val h = bottom - top + 1
        val colors = IntArray(w * h) { i -> (alpha[(top + i / w) * width + left + i % w] shl 24) or (cardTint and 0xffffff) }
        return Bitmap.createBitmap(colors, w, h, Bitmap.Config.ARGB_8888)
    }

    private const val INK = 51

    private val cardPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun showCard(context: Context, bitmap: Bitmap) {
        val box = MonjaroHudLayout.box(HudWidget.NAV_CARD, MonjaroHudLayout.style(context, HudWidget.NAV_CARD))
        cardView?.let { place(it, box); it.bitmap = bitmap; it.invalidate(); return }
        cardView = addWindow(context, bitmap, box.width, box.height, box.x, box.y, "DiPlay KX11 turn card",
            opaque = false)
    }

    private fun hideCard() {
        val target = cardView ?: return
        cardView = null
        runCatching { target.context.getSystemService(WindowManager::class.java)?.removeViewImmediate(target) }
    }

    private class CardView(context: Context) : View(context) {
        var bitmap: Bitmap? = null
        /** False for a bitmap that draws its own black: the rest of the window stays clear. */
        var opaque = true
        private val filter = Paint(Paint.FILTER_BITMAP_FLAG)
        private var pivotXInBitmap = 0f
        private var pivotYInBitmap = 0f
        private var beat: android.animation.ValueAnimator? = null

        /** The point the beat scales around, in bitmap pixels. */
        fun pivot(x: Float, y: Float) { pivotXInBitmap = x; pivotYInBitmap = y }

        /** A heartbeat (two quick beats, then a rest) while true; never larger than the bitmap, so nothing clips. */
        var pulsing = false
            set(value) {
                if (field == value) return
                field = value
                beat?.cancel()
                beat = if (value) android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = BEAT_MILLIS
                    repeatCount = android.animation.ValueAnimator.INFINITE
                    interpolator = android.view.animation.LinearInterpolator()
                    addUpdateListener { invalidate() }
                    start()
                } else null
                invalidate()
            }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            beat?.cancel()
            beat = null
        }

        override fun onDraw(canvas: Canvas) {
            if (opaque) canvas.drawColor(Color.BLACK)
            val source = bitmap ?: return
            val animator = beat
            if (animator != null) {
                val t = animator.animatedValue as Float
                val k = BEAT_REST + (1f - BEAT_REST) * maxOf(bump(t, 0.12f), 0.75f * bump(t, 0.34f))
                val sx = width / source.width.toFloat()
                val sy = height / source.height.toFloat()
                canvas.save()
                canvas.scale(k, k, pivotXInBitmap * sx, pivotYInBitmap * sy)
            }
            canvas.drawBitmap(source, null, android.graphics.Rect(0, 0, width, height), filter)
            if (animator != null) canvas.restore()
        }

        private fun bump(t: Float, centre: Float): Float {
            val d = (t - centre) / 0.07f
            return kotlin.math.exp(-d * d)
        }

        private companion object {
            const val BEAT_MILLIS = 1000L
            /** The badge's size between beats, as a share of its full size. */
            const val BEAT_REST = 0.84f
        }
    }

    private fun hide() {
        val target = view ?: return
        view = null
        val manager = windows
        windows = null
        runCatching { manager?.removeViewImmediate(target) }
    }

    private class GuidanceView(context: Context) : View(context) {
        var route = CarPlayGlance.Snapshot()
        var tint = Color.WHITE
        private val bright = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 4f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

        override fun onDraw(canvas: Canvas) {
            canvas.save()
            val scale = height / HEIGHT.toFloat()
            canvas.scale(scale, scale)
            bright.color = tint
            route.maneuverType?.let { maneuver ->
                val drawable = ContextCompat.getDrawable(context, NavigationWidgetUpdater.arrow(maneuver, route.drivingSide))
                drawable?.setBounds(GUIDE_ARROW.left.toInt(), GUIDE_ARROW.top.toInt(), GUIDE_ARROW.right.toInt(),
                    GUIDE_ARROW.bottom.toInt())
                drawable?.draw(canvas)
            }
            bright.textSize = GUIDE_DISTANCE_SIZE
            bright.style = Paint.Style.FILL
            canvas.drawText(distance(route.distanceMeters), GUIDE_TEXT_X, GUIDE_DISTANCE_Y, bright)
            bright.textSize = GUIDE_ROAD_SIZE
            val road = route.road.take(22)
            canvas.drawText(road, GUIDE_TEXT_X, GUIDE_ROAD_Y, bright)
            canvas.restore()
        }

        private fun distance(meters: Int): String = when {
            meters < 995 -> "${((meters.coerceAtLeast(0) + 5) / 10) * 10} m"
            else -> String.format(Locale.US, "%.1f km", meters / 1000.0)
        }
    }
}

/** The shell-only test hook does not exist in ordinary DiPlay builds. */
class MonjaroHudGuidancePreviewReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "com.shihab.diplay.PREVIEW_KX11_HUD") MonjaroHudGuidancePreview.preview(context)
    }
}
