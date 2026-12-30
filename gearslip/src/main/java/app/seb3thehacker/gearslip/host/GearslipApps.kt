package app.seb3thehacker.gearslip.host

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import app.seb3thehacker.gearslip.api.IGearslipApp
import app.seb3thehacker.gearslip.api.IGearslipHost
import app.seb3thehacker.gearslip.api.IScreenCallback
import app.seb3thehacker.gearslip.car.CarEnvironment
import app.seb3thehacker.gearslip.car.CarServices
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/** An installed app that speaks the Gearslip app protocol (docs/BUILDING_APPS.md, "Gearslip apps"). */
class GearslipAppInfo(val component: ComponentName, val label: String, val icon: Drawable?)

/** Finds the services that declare the Gearslip app action and a version Gearslip speaks. */
object GearslipAppCatalog {
    const val ACTION = "app.seb3thehacker.gearslip.APP"

    /**
     * The permission a Gearslip app's service must require. Only apps signed with Gearslip's key
     * hold it, so nothing else on the phone can bind the service and read the app's screens.
     */
    const val BIND_PERMISSION = "app.seb3thehacker.gearslip.permission.BIND_APP"
    private const val META_VERSION = "app.seb3thehacker.gearslip.version"
    private const val META_LABEL = "app.seb3thehacker.gearslip.label"
    private const val META_ICON = "app.seb3thehacker.gearslip.icon"

    fun installed(context: Context): List<GearslipAppInfo> = find(context, ACTION)

    /** Services answering [action] that only Gearslip can bind and that name a version. */
    internal fun find(context: Context, action: String): List<GearslipAppInfo> {
        val pm = context.packageManager
        val found = runCatching {
            // The flags-object overload is API 33; the int one still works and is all 12 has.
            @Suppress("DEPRECATION")
            pm.queryIntentServices(Intent(action), PackageManager.GET_META_DATA)
        }.getOrDefault(emptyList())
        return found.mapNotNull { info ->
            val service = info.serviceInfo ?: return@mapNotNull null
            if (!service.exported || service.packageName == context.packageName) return@mapNotNull null
            // A service any app could bind isn't offered: the driver's screens would be open to it.
            if (service.permission != BIND_PERMISSION) {
                Log.w("GearslipApp", "${service.packageName} skipped: its service doesn't require $BIND_PERMISSION")
                return@mapNotNull null
            }
            val meta = service.metaData
            // android:value="1" arrives as an Int; a string "1" is taken too.
            val version = meta?.get(META_VERSION)?.toString()?.toIntOrNull() ?: return@mapNotNull null
            if (version < 1) return@mapNotNull null
            val app = service.applicationInfo
            val res by lazy { runCatching { pm.getResourcesForApplication(app) }.getOrNull() }
            val label = meta.get(META_LABEL)?.let { value ->
                when (value) {
                    is Int -> runCatching { res?.getString(value) }.getOrNull()
                    else -> value.toString()
                }
            }?.trim()?.takeIf { it.isNotEmpty() }?.take(40) 
                // An app with a screen and an assistant names the assistant on its service.
                ?: (if (action == ACTION) app.loadLabel(pm) else service.loadLabel(pm)).toString().trim().take(40)
            val iconRes = meta.getInt(META_ICON, 0)
            val icon = (if (iconRes != 0) runCatching { pm.getDrawable(service.packageName, iconRes, app) }.getOrNull() else null)
                ?: runCatching { app.loadIcon(pm) }.getOrNull()
            GearslipAppInfo(ComponentName(service.packageName, service.name), label, icon)
        }.distinctBy { it.component }
    }
}

/**
 * One open Gearslip app: binds its service, negotiates, and keeps the screen it last described.
 *
 * Every call into the app runs on one worker thread, in order, since a slow app blocks the call
 * that reached it. The app's calls back to Gearslip arrive on binder threads and only post state;
 * after [stop] they do nothing, so an app that kept the host interface can't reach Gearslip
 * again until the driver opens it again.
 */
class GearslipAppSession(context: Context, val component: ComponentName) {

    sealed interface State {
        data object Connecting : State
        data object Ready : State
        /** The app left on its own (finish) or the driver can't use it; [reason] names which. */
        data class Failed(val reason: Reason) : State
        data object Finished : State
    }

    enum class Reason { NO_SERVICE, NEWER_VERSION, CRASHED, NOT_ANSWERING, BAD_SCREEN }

    /** The car keyboard the app asked for. */
    data class TextRequest(val fieldId: String, val prompt: String, val text: String)

    private val context = context.applicationContext
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "gearslip-app").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())
    private val alive = AtomicBoolean(true)
    private val refreshQueued = AtomicBoolean(false)
    private val request = AtomicInteger(0)
    @Volatile private var app: IGearslipApp? = null
    @Volatile private var bound = false

    private val stateFlow = MutableStateFlow<State>(State.Connecting)
    val state: StateFlow<State> = stateFlow

    private val screenFlow = MutableStateFlow<GearslipScreen?>(null)
    val screen: StateFlow<GearslipScreen?> = screenFlow

    private val textFlow = MutableStateFlow<TextRequest?>(null)
    val textRequest: StateFlow<TextRequest?> = textFlow

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val remote = IGearslipApp.Stub.asInterface(binder)
            runCatching { binder.linkToDeath({ fail(Reason.CRASHED) }, 0) }
            worker.execute { begin(remote) }
        }

        override fun onServiceDisconnected(name: ComponentName) = fail(Reason.CRASHED)
        override fun onBindingDied(name: ComponentName) = fail(Reason.CRASHED)
        override fun onNullBinding(name: ComponentName) = fail(Reason.NO_SERVICE)
    }

    fun start() {
        val intent = Intent(GearslipAppCatalog.ACTION).setComponent(component)
        bound = runCatching { context.bindService(intent, connection, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
        if (!bound) fail(Reason.NO_SERVICE)
        // A first screen that never comes gets a message instead of an endless spinner.
        main.postDelayed({ if (alive.get() && screenFlow.value == null && stateFlow.value !is State.Failed) fail(Reason.NOT_ANSWERING) }, ANSWER_MS)
    }

    /** Tells the app it's leaving and lets go of it. Safe to call twice. */
    fun stop() {
        if (!alive.getAndSet(false)) return
        main.removeCallbacksAndMessages(null)
        worker.execute {
            app?.let { a -> call("onStop") { a.onStop() } }
            app = null
            main.post { if (bound) runCatching { context.unbindService(connection) }; bound = false }
        }
        worker.shutdown()
    }

    fun action(id: String) = send("onAction") { it.onAction(id) }

    fun textInput(fieldId: String, text: String) = send("onTextInput") { it.onTextInput(fieldId, text) }

    fun closeKeyboard() { textFlow.value = null }

    private fun begin(remote: IGearslipApp) {
        if (!alive.get()) return
        val version = call("negotiate") { remote.negotiate(GearslipScreen.PROTOCOL) } ?: return fail(Reason.CRASHED)
        if (version != GearslipScreen.PROTOCOL) return fail(Reason.NEWER_VERSION)
        app = remote
        call("onCreate") { remote.onCreate(host) } ?: return fail(Reason.CRASHED)
        call("onStart") { remote.onStart() } ?: return fail(Reason.CRASHED)
        stateFlow.value = State.Ready
        refresh()
    }

    /** Asks for the screen again; repeated asks before the worker gets to it count once. */
    private fun refresh() {
        if (!alive.get() || !refreshQueued.compareAndSet(false, true)) return
        runCatching { worker.execute(::askForScreen) }
    }

    private fun askForScreen() {
        run {
            refreshQueued.set(false)
            val remote = app ?: return
            val mine = request.incrementAndGet()
            call("getScreen") {
                remote.getScreen(object : IScreenCallback.Stub() {
                    override fun onScreen(screenJson: String?) {
                        // An answer to an older ask, overtaken by a newer one, is dropped.
                        if (!alive.get() || mine != request.get()) return
                        val parsed = GearslipScreen.parse(screenJson)
                        if (parsed == null) {
                            Log.w(TAG, "${component.packageName} sent a screen Gearslip can't read")
                            if (screenFlow.value == null) fail(Reason.BAD_SCREEN)
                            return
                        }
                        screenFlow.value = parsed
                    }

                    override fun onError(message: String?) {
                        if (!alive.get()) return
                        Log.w(TAG, "${component.packageName} couldn't describe its screen: ${message?.take(200)}")
                        if (screenFlow.value == null) fail(Reason.BAD_SCREEN)
                    }
                })
            }
        }
    }

    private fun send(what: String, block: (IGearslipApp) -> Unit) {
        if (!alive.get()) return
        runCatching { worker.execute { app?.let { a -> call(what) { block(a) } } } }
    }

    /** One call into the app; null when it threw, which a dead app's binder does. */
    private fun <T> call(what: String, block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        Log.w(TAG, "${component.packageName} $what failed: ${e.javaClass.simpleName}")
        null
    }

    private fun fail(reason: Reason) {
        if (!alive.get() || stateFlow.value == State.Finished) return
        stateFlow.value = State.Failed(reason)
    }

    private val host = object : IGearslipHost.Stub() {
        override fun invalidate() = refresh()

        override fun requestTextInput(fieldId: String?, prompt: String?, initialText: String?) {
            if (!alive.get() || fieldId.isNullOrEmpty()) return
            textFlow.value = TextRequest(
                fieldId.take(GearslipScreen.MAX_ID),
                prompt.orEmpty().take(GearslipScreen.MAX_TITLE),
                initialText.orEmpty().take(GearslipScreen.MAX_VALUE),
            )
        }

        override fun getEnvironment(): String = if (!alive.get()) "{}" else environment()

        override fun getNowPlaying(): String {
            if (!alive.get()) return "{}"
            val now = CarServices.mediaOrNull()?.now?.value ?: return "{}"
            if (!now.hasTrack) return "{}"
            return JSONObject()
                .put("title", now.title)
                .put("artist", now.artist)
                .put("playing", now.playing)
                .put("durationMs", now.durationMs)
                .toString()
        }

        override fun mediaCommand(command: String?) {
            if (!alive.get()) return
            main.post {
                val media = CarServices.mediaOrNull() ?: return@post
                when (command) {
                    "play" -> media.play()
                    "pause" -> media.pause()
                    "toggle" -> media.togglePlay()
                    "next" -> media.next()
                    "previous" -> media.previous()
                }
            }
        }

        override fun finish() {
            if (alive.get()) stateFlow.value = State.Finished
        }
    }

    companion object {
        private const val TAG = "GearslipApp"
        private const val ANSWER_MS = 10_000L

        /** The car's state for getEnvironment, in the shape the doc gives. */
        fun environment(): String {
            val frame = CarEnvironment.frame.value
            val battery = CarEnvironment.battery.value
            return JSONObject()
                .put("protocol", GearslipScreen.PROTOCOL)
                .put("darkOutside", CarEnvironment.darkOutside.value)
                .put("moving", app.seb3thehacker.gearslip.car.DrivingState.moving)
                .put("frameWidth", frame.width)
                .put("frameHeight", frame.height)
                .put("densityDpi", frame.densityDpi)
                .put("batteryPercent", battery.percent)
                .put("charging", battery.charging)
                .put("vehicle", CarEnvironment.vehicle.value)
                .toString()
        }
    }
}
