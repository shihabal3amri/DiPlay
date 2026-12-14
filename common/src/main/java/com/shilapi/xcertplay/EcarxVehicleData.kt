package com.shilapi.xcertplay

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** What the HUD shows from the car. A null value is one the car has not given. */
internal data class VehicleHudState(
    val left: Boolean = false,
    val right: Boolean = false,
    /** Fuel left, litres. */
    val fuelLiters: Float? = null,
    val rangeKm: Float? = null,
    val odometerKm: Float? = null,
    val gear: Char? = null,
    val outsideCelsius: Float? = null,
    val rpm: Float? = null,
    /** The speed the car's cluster shows, km/h. */
    val speedKmh: Float? = null,
    /** The traffic-sign code the car itself shows (`TsType`), for comparison in the log. */
    val carSignCode: Int? = null,
)

/**
 * Turn signals, fuel, range, odometer, gear, outside temperature, RPM and speed from the ECARX car SDK
 * (KX11), for DiPlay's HUD widgets.
 * Read-only, through the same `Car.create` reflection as [EcarxWheelSpeed]: turn signals are the
 * body controller's `IBcm` functions, the rest `ISensor` values. Polled only while something observes.
 */
internal object EcarxVehicleData {
    private const val TAG = "DiPlay-EcarxVehicle"
    private const val CAR = "com.ecarx.xui.adaptapi.car.Car"
    private const val ICAR = "com.ecarx.xui.adaptapi.car.ICar"
    private const val SENSOR = "com.ecarx.xui.adaptapi.car.sensor.ISensor"
    private const val FUNCTION = "com.ecarx.xui.adaptapi.car.base.ICarFunction"
    private const val LEFT_SIGNAL = 553980160 // IBcm.BCM_FUNC_LIGHT_LEFT_TRUN_SIGNAL
    private const val RIGHT_SIGNAL = 553980416 // IBcm.BCM_FUNC_LIGHT_RIGHT_TRUN_SIGNAL
    private const val SENSOR_FUEL_LEVEL = 1050112
    private const val SENSOR_RANGE = 1050624 // SENSOR_TYPE_ENDURANCE_MILEAGE
    private const val SENSOR_ODOMETER = 1050368
    private const val SENSOR_GEAR = 2097664
    private const val SENSOR_AMBIENT = 1051392 // SENSOR_TYPE_TEMPERATURE_AMBIENT
    private const val SENSOR_RPM = 1050880
    private const val SENSOR_SPEED = 1048832 // SENSOR_TYPE_CAR_SPEED, m/s
    /** The cluster shows raw m/s × 3.72 (MConfig+), about 3 % over the true speed; drivers judge by it. */
    private const val CLUSTER_KMH = 3.72f
    private const val RPM_EVERY = 5
    private const val ON = 1
    private const val SIGNAL_MILLIS = 100L
    private const val SENSOR_EVERY = 20
    private const val RETRY_EVERY = 50
    /** `ecarx.car.ECarXCar` on the boot classpath; its `car_signal` manager reads raw car-network signals. */
    private const val ECARX_CAR = "ecarx.car.ECarXCar"
    private const val SIGNAL_SERVICE = "car_signal"
    /** `TsType` code 255: the car shows no sign. */
    private const val SIGN_NONE = 255

    private val listeners = CopyOnWriteArrayList<(VehicleHudState) -> Unit>()
    @Volatile private var context: Context? = null
    private var executor: ScheduledExecutorService? = null
    private var sensor: Any? = null
    private var function: Any? = null
    private var ticks = 0
    private var state = VehicleHudState()
    private var loggedRaw = false
    private var ecarxCar: Any? = null
    private var signalManager: Any? = null
    private var carSign: Int? = null
    private val loggedSignals = HashSet<String>()

    /** Whether the ECARX car SDK is on this head unit. */
    fun present(): Boolean = runCatching { Class.forName(CAR); Class.forName(FUNCTION) }.isSuccess

    @Synchronized
    fun observe(appContext: Context, listener: (VehicleHudState) -> Unit): () -> Unit {
        context = appContext.applicationContext
        listeners += listener
        listener(state)
        if (executor == null && present()) {
            ticks = 0
            executor = Executors.newSingleThreadScheduledExecutor { Thread(it, "DiPlay-EcarxVehicle") }.also {
                it.scheduleWithFixedDelay({ runCatching(::poll) }, 0, SIGNAL_MILLIS, TimeUnit.MILLISECONDS)
            }
        }
        return { stopObserving(listener) }
    }

    @Synchronized
    private fun stopObserving(listener: (VehicleHudState) -> Unit) {
        listeners -= listener
        if (listeners.isNotEmpty()) return
        executor?.shutdownNow()
        executor = null
        sensor = null
        function = null
        runCatching { ecarxCar?.javaClass?.getMethod("disconnect")?.invoke(ecarxCar) }
        ecarxCar = null
        signalManager = null
        carSign = null
    }

    private fun poll() {
        val tick = ticks++
        if ((sensor == null || function == null) && tick % RETRY_EVERY == 0) lookup()
        val left = signal(LEFT_SIGNAL, "left")
        val right = signal(RIGHT_SIGNAL, "right")
        var next = state.copy(left = left, right = right)
        if (tick % RPM_EVERY == 0) {
            next = next.copy(rpm = value(SENSOR_RPM), gear = gear(),
                speedKmh = value(SENSOR_SPEED)?.takeIf { it < 90f }?.let { it * CLUSTER_KMH })
            readCarSign(tick)
            next = next.copy(carSignCode = carSign)
        }
        if (tick % SENSOR_EVERY == 0) {
            val fuel = value(SENSOR_FUEL_LEVEL)
            val range = value(SENSOR_RANGE)
            val odometer = value(SENSOR_ODOMETER)
            val outside = value(SENSOR_AMBIENT, allowNegative = true)
            if (!loggedRaw && (fuel != null || range != null || odometer != null)) {
                loggedRaw = true
                Log.i(TAG, "car data raw: fuel=$fuel range=$range odometer=$odometer outside=$outside " +
                    "rpm=${next.rpm} gear=${next.gear}")
            }
            next = next.copy(fuelLiters = fuel?.let(::liters), rangeKm = range, odometerKm = odometer, outsideCelsius = outside)
        }
        if (next != state) {
            state = next
            listeners.forEach { it(next) }
        }
    }

    private fun lookup() {
        val app = context ?: return
        runCatching {
            val car = Class.forName(CAR).getMethod("create", Context::class.java).invoke(null, app)
            val icar = Class.forName(ICAR)
            sensor = icar.getMethod("getSensorManager").invoke(car)
            function = icar.getMethod("getICarFunction").invoke(car)
            Log.i(TAG, "car SDK found: sensors=${sensor != null} functions=${function != null}")
        }.onFailure { Log.w(TAG, "car SDK unavailable: ${it.javaClass.simpleName}") }
    }

    /**
     * The traffic sign the car itself shows (`CarSignalManager.getAccFusnTrfcSgn`, signal 0x70F3, a
     * `TsType` code: 2..32 = speed limit code × 5 km/h, 255 = none). Read-only and only logged for now:
     * the first drives show whether this is the number on the car's HUD sign.
     */
    private fun readCarSign(tick: Int) {
        val app = context ?: return
        if (ecarxCar == null) {
            if (tick % RETRY_EVERY != 0) return
            ecarxCar = runCatching {
                val noop = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit
                    override fun onServiceDisconnected(name: ComponentName?) = Unit
                }
                Class.forName(ECARX_CAR).getMethod("createCar", Context::class.java, ServiceConnection::class.java)
                    .invoke(null, app, noop)?.also { it.javaClass.getMethod("connect").invoke(it) }
            }.onFailure { Log.w(TAG, "car signals unavailable: ${it.javaClass.simpleName}") }.getOrNull()
            return
        }
        val car = ecarxCar ?: return
        if (signalManager == null) {
            val connected = runCatching { car.javaClass.getMethod("isConnected").invoke(car) as Boolean }.getOrDefault(false)
            if (!connected) return
            signalManager = runCatching { car.javaClass.getMethod("getCarManager", String::class.java).invoke(car, SIGNAL_SERVICE) }
                .onFailure { Log.w(TAG, "car signal manager refused: ${it.javaClass.simpleName}") }.getOrNull()
            Log.i(TAG, "car signal manager: ${signalManager != null}")
        }
        val manager = signalManager ?: return
        val code = runCatching { manager.javaClass.getMethod("getAccFusnTrfcSgn").invoke(manager) as Int }
            .onFailure { if (carSign == null) Log.w(TAG, "car traffic sign unreadable: ${it.javaClass.simpleName}") }
            .getOrNull() ?: return
        if (code != carSign) {
            carSign = code
            Log.i(TAG, "car traffic sign raw=$code limit=${carSignLimit(code) ?: "-"}")
        }
    }

    /**
     * The fuel sensor in litres. The KX11 reports millilitres (45400 with 410 km of range, 10 Dec 2026);
     * a value under 1000 is taken as litres already.
     */
    internal fun liters(raw: Float): Float = if (raw >= 1000f) raw / 1000f else raw

    /** km/h for a `TsType` speed-limit code, else null. */
    internal fun carSignLimit(code: Int): Int? = if (code in 2..32 && code != SIGN_NONE) code * 5 else null

    private fun signal(id: Int, name: String): Boolean {
        val target = function ?: return false
        val raw = runCatching {
            Class.forName(FUNCTION).getMethod("getFunctionValue", Int::class.javaPrimitiveType).invoke(target, id) as Int
        }.getOrNull() ?: return false
        // Each raw value once, so the first drive shows what the car reports for a blinking lamp.
        if (loggedSignals.add("$name=$raw")) Log.i(TAG, "$name turn signal raw=$raw")
        return raw == ON
    }

    private fun value(type: Int, allowNegative: Boolean = false): Float? {
        val target = sensor ?: return null
        val raw = runCatching {
            Class.forName(SENSOR).getMethod("getSensorLatestValue", Int::class.javaPrimitiveType).invoke(target, type) as Float
        }.getOrNull() ?: return null
        return raw.takeIf { it.isFinite() && (allowNegative || it >= 0f) }
    }

    private fun gear(): Char? {
        val target = sensor ?: return null
        val event = runCatching {
            Class.forName(SENSOR).getMethod("getSensorEvent", Int::class.javaPrimitiveType).invoke(target, SENSOR_GEAR) as Int
        }.getOrNull() ?: return null
        return EcarxWheelSpeed.gear(event)?.letter
    }
}
