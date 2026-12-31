package com.shilapi.xcertplay.vehicle.adapters.pioneer

import android.content.Context
import android.os.SystemClock
import android.view.ViewConfiguration
import com.shilapi.xcertplay.vehicle.api.WheelCommand
import com.shilapi.xcertplay.vehicle.api.SteeringWheelInputSource
import java.io.File
import java.lang.reflect.Proxy

/** One PAL connection for wheel input and microphone diagnostics. Only active sessions consume keys. */
internal object PalSteeringWheelInputAdapter : SteeringWheelInputSource {
    private var appContext: Context? = null
    @Volatile private var consumer: ((WheelCommand) -> Unit)? = null
    @Volatile private var report: (String) -> Unit = {}
    private val sdkLoadLock = Any()
    @Volatile private var cachedLoader: ClassLoader? = null
    private var initialized = false
    private var initializing = false
    @Volatile private var serviceCallback: Any? = null
    private var keyCallback: Any? = null
    private var registeredCabin: Any? = null
    private var directEvents = 0L
    private var bridgeEventsIgnored = 0L
    private val presses by lazy { WheelPressRecognizer(ViewConfiguration.getLongPressTimeout().toLong()) }
    private var lastEvent: PalWheelKeys.Event? = null
    private var lastDecision: WheelPressRecognizer.Decision? = null

    @Synchronized
    fun prepare(context: Context, report: (String) -> Unit) {
        appContext = context.applicationContext
        this.report = report
        ensureInitialized()
    }

    @Synchronized
    override fun start(onCommand: (WheelCommand) -> Unit, report: (String) -> Unit) {
        presses.cancel()
        consumer = onCommand
        this.report = report
        ensureInitialized()
        publishInputState(if (registeredCabin != null) "registered" else "starting")
    }

    private fun ensureInitialized() {
        if (initialized || initializing) return
        val context = appContext ?: return
        initializing = true
        publishInputState("starting")
        // Keep vendor class initialization and service binding off startup callbacks.
        // SDK bytecode is part of the APK and is optimized by Android during installation.
        Thread({ initializeSdk(context) }, "pioneer-pal-init").apply { isDaemon = true; start() }
    }

    private fun initializeSdk(context: Context) {
        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
        report("Vehicle: PAL SDK initialization starting asynchronously")
        try {
            val loader = loadSdk(context)
            // Fail here rather than crashing the SDK's asynchronous worker thread.
            loader.loadClass("com.google.gson.Gson")
            val manager = loader.loadClass("com.tencent.tai.pal.client.PALServiceManager")
            val callbackType = loader.loadClass("com.tencent.tai.pal.client.PALServiceManager\$d")
            val callback = proxy(loader, callbackType, "DiPlayPalService") { name, _ ->
                when (name) {
                    "onConnected" -> register(loader, manager)
                    "onDisconnected" -> synchronized(this) {
                        registeredCabin = null
                        keyCallback = null
                        presses.cancel()
                        publishInputState("disconnected")
                        this.report("Vehicle: PAL disconnected")
                    }
                    "onError" -> this.report("Vehicle: PAL service error")
                }
                null
            }
            serviceCallback = callback
            // Preserve the SDK's main-thread invocation: it may create a Handler during initialization.
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try {
                    manager.getMethod("a", Context::class.java, callbackType).invoke(null, context, callback)
                    synchronized(this) { initialized = true }
                    report("Vehicle: PAL initialization requested")
                } catch (error: Exception) {
                    report("Vehicle: PAL unavailable ${error.javaClass.simpleName}: ${error.message}")
                } finally {
                    synchronized(this) { initializing = false }
                }
            }
        } catch (error: Exception) {
            synchronized(this) { initialized = false }
            report("Vehicle: PAL unavailable ${error.javaClass.simpleName}: ${error.message}")
            synchronized(this) { initializing = false }
        }
    }

    /** Diagnostic microphone access shares the already provisioned SDK and connection. */
    internal fun audioServiceForTest(context: Context): Pair<ClassLoader, Any> {
        val launch = synchronized(this) {
            if (!initialized && !initializing) { initializing = true; true } else false
        }
        if (launch) initializeSdk(context)
        val loader = loadSdk(context)
        val service = loader.loadClass("com.tencent.tai.pal.client.PALServiceManager")
        val audioType = loader.loadClass("com.tencent.tai.pal.client.a")
        val remoteType = loader.loadClass("com.tencent.tai.pal.audio.b")
        val deadline = SystemClock.elapsedRealtime() + 12_000L
        do {
            val remote = runCatching {
                val client = service.getMethod("a", Class::class.java).invoke(null, audioType) ?: return@runCatching null
                client.javaClass.declaredFields.firstOrNull { it.type == remoteType }?.let {
                    it.isAccessible = true
                    it.get(client)
                }
            }.getOrNull()
            if (remote != null) return loader to remote
            Thread.sleep(50)
        } while (SystemClock.elapsedRealtime() < deadline)
        error("PAL 音频服务未就绪或不支持麦克风焦点")
    }

    private fun loadSdk(context: Context): ClassLoader = synchronized(sdkLoadLock) {
        cachedLoader?.let { return@synchronized it }
        val loader = context.classLoader
        // Reflection keeps builds without the locally provisioned vehicle SDK usable on other cars.
        loader.loadClass("com.tencent.tai.pal.client.PALServiceManager")
        cachedLoader = loader
        clearLegacySdkCache(context)
        loader
    }

    /** One background migration of our obsolete extracted SDK and optimized output. */
    private fun clearLegacySdkCache(context: Context) {
        for (directory in listOf(File(context.filesDir, "vehicle-pal-sdk"),
                File(context.codeCacheDir, "vehicle-pal-opt"), File(context.noBackupFilesDir, "vehicle-pal-opt"))) {
            clearLegacySdkCacheDirectory(directory)
        }
    }

    internal fun clearLegacySdkCacheDirectory(directory: File) {
        val artifact = Regex("""pal-[0-9a-f]{64}\.dex(?:\.flock)?""")
        runCatching {
            // Do not follow a substituted directory outside the app-owned cache location.
            val parent = directory.parentFile ?: return@runCatching
            if (directory.canonicalFile != File(parent.canonicalFile, directory.name)) return@runCatching
            for (file in directory.listFiles().orEmpty()) {
                if ((artifact.matches(file.name) || file.name == "pal.tmp") && file.isFile) file.delete()
            }
            if (directory.listFiles()?.isEmpty() == true) directory.delete()
        }
    }

    @Synchronized
    private fun register(loader: ClassLoader, managerClass: Class<*>) {
        try {
            val cabinType = loader.loadClass("com.tencent.tai.pal.client.c")
            val cabin = checkNotNull(managerClass.getMethod("a", Class::class.java).invoke(null, cabinType))
            if (registeredCabin === cabin) return
            val keys = PalWheelKeys(loader.loadClass("com.tencent.tai.pal.input.CabinKeyEvent"))
            val listenerType = loader.loadClass("com.tencent.tai.pal.client.c\$a")
            val filterType = loader.loadClass("com.tencent.tai.pal.input.KeyFilter")
            val filter = filterType.getConstructor().newInstance()
            val add = filterType.getMethod("addFilter", Int::class.javaPrimitiveType)
            keys.keyCodes.forEach { add.invoke(filter, it) }
            lateinit var callback: Any
            callback = proxy(loader, listenerType, "DiPlayPalKeys") { name, args ->
                when (name) {
                    "i" -> filter
                    "a", "b" -> {
                        args?.firstOrNull()?.let { onEvent(callback, keys, it) }
                        null
                    }
                    else -> null
                }
            }
            cabinType.getMethod("a", listenerType).invoke(cabin, callback)
            presses.cancel()
            keyCallback = callback
            registeredCabin = cabin
            publishInputState("registered")
            report("Vehicle: PAL track and voice listener registered source=PAL_DIRECT")
        } catch (error: Exception) {
            report("Vehicle: PAL registration failed ${error.javaClass.simpleName}: ${error.message}")
            publishInputState("registration_failed")
        }
    }

    @Synchronized
    private fun onEvent(callback: Any, keys: PalWheelKeys, raw: Any) {
        if (callback !== keyCallback) return
        val target = consumer
        runCatching {
            val event = keys.decode(raw) ?: return
            val decision = presses.accept(event, active = target != null)
            lastEvent = event
            lastDecision = decision
            val command = event.commandFor(decision)
            val dispatch = command != null && target != null
            if (dispatch) directEvents++
            publishInputState(if (dispatch) "dispatched" else "event")
            report("Vehicle: PAL key=${event.keyCode} button=${event.button} action=${event.action} durationMs=${event.durationMs} decision=$decision")
            if (dispatch) {
                report("Vehicle: wheel command=$command source=PAL_DIRECT")
                target(command)
            }
        }.onFailure { report("Vehicle: PAL event rejected ${it.javaClass.simpleName}") }
    }

    @Synchronized
    internal fun recordIgnoredRelay() {
        bridgeEventsIgnored++
        publishInputState("relay_ignored")
    }

    @Synchronized
    override fun stop() {
        consumer = null
        presses.cancel()
        publishInputState("inactive")
    }

    private fun publishInputState(state: String) {
        val json = org.json.JSONObject()
            .put("policy", "PAL_DIRECT")
            .put("state", state)
            .put("registered", registeredCabin != null)
            .put("accepting", consumer != null)
            .put("initialized", initialized)
            .put("directEvents", directEvents)
            .put("relayedWheelEventsIgnored", bridgeEventsIgnored)
            .put("lastKey", lastEvent?.keyCode ?: org.json.JSONObject.NULL)
            .put("lastButton", lastEvent?.button?.name ?: org.json.JSONObject.NULL)
            .put("lastAction", lastEvent?.actionCode ?: org.json.JSONObject.NULL)
            .put("lastDurationMs", lastEvent?.durationMs ?: org.json.JSONObject.NULL)
            .put("lastDecision", lastDecision?.name ?: org.json.JSONObject.NULL)
            .put("updatedAtMs", System.currentTimeMillis())
        val text = json.toString()
        com.shilapi.xcertplay.pioneer.PioneerDebugRuntime.steeringWheelState = text
    }

    private fun proxy(loader: ClassLoader, type: Class<*>, label: String,
                      callback: (String, Array<out Any?>?) -> Any?): Any =
        Proxy.newProxyInstance(loader, arrayOf(type)) { instance, method, args ->
            when (method.name) {
                "toString" -> label
                "hashCode" -> System.identityHashCode(instance)
                "equals" -> instance === args?.firstOrNull()
                else -> callback(method.name, args)
            }
        }
}
