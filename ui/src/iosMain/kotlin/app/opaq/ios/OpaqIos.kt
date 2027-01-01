package app.opaq.ios

import kotlin.native.setUnhandledExceptionHook
import platform.Foundation.NSBundle
import platform.UIKit.UIApplicationState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import app.opaq.core.Engine
import app.opaq.core.StoredState
import app.opaq.core.nostr.RelayUrls
import app.opaq.core.protocol.InviteLinks
import app.opaq.ui.OpaqScreens
import app.opaq.ui.epochSeconds
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import platform.CoreLocation.kCLAuthorizationStatusDenied
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform
import platform.Foundation.NSLog
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSString
import platform.Network.nw_path_get_status
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIApplicationProtectedDataDidBecomeAvailable
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIColor
import platform.UIKit.addChildViewController
import platform.UIKit.didMoveToParentViewController
import platform.UIKit.removeFromParentViewController
import platform.UIKit.willMoveToParentViewController
import platform.UIKit.UIDevice
import platform.UIKit.UIView
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.systemBackgroundColor
import platform.darwin.NSObjectProtocol
import platform.darwin.dispatch_get_main_queue

/**
 * The iOS app's Kotlin side. Swift calls three things:
 * - `OpaqIos.shared.start()` from `application(_:didFinishLaunchingWithOptions:)`, including
 *   background relaunches by significant-change monitoring;
 * - `OpaqIos.shared.handleUrl(url:)` for `opaq://join` links;
 * - `OpaqIosKt.MainViewController()` for the screen.
 */
@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
object OpaqIos {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val engine: Engine by lazy {
        // Debug builds may use a relay on this Mac over plain ws://; release builds never do.
        RelayUrls.allowLocalPlaintext = Platform.isDebugBinary
        val store = IosStateStore()
        DemoSeed.runIfRequested(store)
        Engine(
            store = store,
            scope = scope,
            now = ::epochSeconds,
            // A Kotlin String passed through C varargs isn't bridged to NSString and crashes; cast it.
            log = { NSLog("Opaq: %@", it as NSString) },
            deviceName = UIDevice.currentDevice.model,
            // Time since boot: changing the date can't shorten a PIN lockout.
            elapsed = { NSProcessInfo.processInfo.systemUptime.toLong() },
            historyFiles = IosHistoryFiles(),
            testRelays = testRelays(),
        ).also { it.start() }
    }

    /**
     * Debug builds only: the relay saved as `opaqTestRelay` in the app's settings, instead of the
     * saved relays, for testing against a relay on this Mac (tools/test-relay.sh). Set it from the Mac:
     *   xcrun simctl spawn booted defaults write me.opaq.app opaqTestRelay ws://localhost:7777
     * and delete it (`defaults delete me.opaq.app opaqTestRelay`) to go back. Read when the app starts.
     */
    private fun testRelays(): List<String>? {
        if (!Platform.isDebugBinary) return null
        return NSUserDefaults.standardUserDefaults.stringForKey(TEST_RELAY_KEY)?.trim()?.takeIf { it.isNotEmpty() }?.let { listOf(it) }
    }

    private const val TEST_RELAY_KEY = "opaqTestRelay"

    /** "1.0 (412)" from the app bundle, for the diagnostic log. */
    fun appVersion(): String {
        val info = NSBundle.mainBundle.infoDictionary
        return "Opaq ${info?.get("CFBundleShortVersionString") ?: "?"} (${info?.get("CFBundleVersion") ?: "?"})"
    }

    /** Created on first use, on the main thread, as CoreLocation requires. */
    val location: IosLocationService by lazy { IosLocationService(engine, scope, notifier) }

    /** Join/leave notifications and the monthly sharing reminder. */
    val notifier: IosNotifier by lazy { IosNotifier(engine, scope) }
    private val metrics: IosMetrics by lazy { IosMetrics(engine) }

    internal val platform: IosPlatform by lazy { IosPlatform(location) }

    internal val incomingLink = MutableStateFlow<String?>(null)
    private var unlockObserver: NSObjectProtocol? = null
    private var started = false
    private var networkUp: Boolean? = null
    private var cover: UIView? = null

    /**
     * Starts relays and, if sharing is on, location updates. After a reboot iOS can relaunch the
     * app before the phone's first unlock, when saved state can't be read yet; then this waits
     * for the unlock instead of starting with an empty state. Call on the main thread.
     *
     * Only the first unlock matters: the state file and its Keychain key stay readable while the
     * phone is locked after that. Waiting whenever the phone is locked (isProtectedDataAvailable)
     * meant a background relaunch from a geofence or significant change, which nearly always
     * happens with the phone locked, shared nothing until the phone was next unlocked.
     */
    fun start() {
        if (savedStateLocked()) {
            if (unlockObserver == null) {
                unlockObserver = NSNotificationCenter.defaultCenter.addObserverForName(
                    UIApplicationProtectedDataDidBecomeAvailable,
                    `object` = null,
                    queue = NSOperationQueue.mainQueue,
                ) { _ ->
                    unlockObserver?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
                    unlockObserver = null
                    start()
                }
            }
            return
        }
        if (!started) {
            // Diagnostic log (#154): each launch, including background relaunches (the app isn't
            // in the foreground then), and any Kotlin crash before the app ends.
            val state = UIApplication.sharedApplication.applicationState
            engine.diagnostic("App started (${appVersion()} on iOS ${UIDevice.currentDevice.systemVersion}, ${if (state == UIApplicationState.UIApplicationStateBackground) "in the background: relaunched by iOS" else "opened"})")
            var previous: ((Throwable) -> Unit)? = null
            previous = setUnhandledExceptionHook { e ->
                runCatching {
                    kotlinx.coroutines.runBlocking {
                        kotlinx.coroutines.withTimeoutOrNull(1_500) { engine.noteDiagnostic("Crash: ${e.stackTraceToString()}", maxLength = 4_000) }
                    }
                }
                previous?.invoke(e)
            }
        }
        location.update()
        if (started) return
        started = true
        watchNetwork()
        coverInAppSwitcher()
        logForegroundChanges()
        notifier // follow notices from now on, even if the screen never opens (background relaunch)
        metrics.start() // Apple's daily energy and exit report, into the diagnostic log (#165)
    }

    /** Before the phone's first unlock since it started, the saved state can't be read yet. */
    private fun savedStateLocked(): Boolean =
        !UIApplication.sharedApplication.isProtectedDataAvailable() &&
            (IosStateStore().read() as? StoredState.Unreadable)?.retryable == true

    /** The network came back: reconnect to relays now instead of after the retry wait, as Android does. */
    private fun watchNetwork() {
        val monitor = nw_path_monitor_create()
        nw_path_monitor_set_update_handler(monitor) { path ->
            val up = nw_path_get_status(path) == nw_path_status_satisfied
            if (up && networkUp == false) engine.networkAvailable()
            networkUp = up
        }
        nw_path_monitor_set_queue(monitor, dispatch_get_main_queue())
        nw_path_monitor_start(monitor)
    }

    /**
     * Diagnostic log (#165): when Opaq goes to the background and comes back, so a log shows which
     * quiet stretches were the app sitting in the background and which were iOS freezing it.
     */
    private fun logForegroundChanges() {
        val center = NSNotificationCenter.defaultCenter
        center.addObserverForName(UIApplicationDidEnterBackgroundNotification, `object` = null, queue = NSOperationQueue.mainQueue) { _ ->
            engine.diagnostic("App in the background")
            location.appBackgrounded()
        }
        center.addObserverForName(UIApplicationWillEnterForegroundNotification, `object` = null, queue = NSOperationQueue.mainQueue) { _ ->
            engine.diagnostic("App opened")
            location.appOpened()
        }
    }

    /**
     * "Hide in recent apps": covers the screen whenever Opaq stops being the active app, so the
     * app switcher's snapshot shows a blank page instead of the map. (iOS gives apps no way to block
     * screenshots, unlike Android's FLAG_SECURE.)
     */
    private fun coverInAppSwitcher() {
        val center = NSNotificationCenter.defaultCenter
        center.addObserverForName(UIApplicationWillResignActiveNotification, `object` = null, queue = NSOperationQueue.mainQueue) { _ ->
            if (engine.state.value.hideInRecents && cover == null) {
                val window = keyWindow() ?: return@addObserverForName
                cover = UIView(frame = window.bounds).apply {
                    backgroundColor = UIColor.systemBackgroundColor
                    autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
                    window.addSubview(this)
                }
            }
        }
        center.addObserverForName(UIApplicationDidBecomeActiveNotification, `object` = null, queue = NSOperationQueue.mainQueue) { _ ->
            cover?.removeFromSuperview()
            cover = null
        }
    }

    private fun keyWindow(): UIWindow? = UIApplication.sharedApplication.connectedScenes
        .filterIsInstance<UIWindowScene>()
        .flatMap { scene -> scene.windows.filterIsInstance<UIWindow>() }
        .firstOrNull { it.isKeyWindow() }

    /** Handles an `opaq://join…` or `opaq://j…` (short, #195) or shared web invite link. Returns false for links that aren't Opaq's. */
    fun handleUrl(url: String): Boolean {
        val ours = InviteLinks.SCHEMES.any { url.startsWith("$it://") } ||
            InviteLinks.WEB_PREFIXES.any { url.startsWith(it) }
        if (!ours) return false
        incomingLink.value = url
        return true
    }
}

/** The app's only screen: the shared Compose UI, let go while the app is in the background. */
@Suppress("FunctionName", "unused") // Called from Swift.
fun MainViewController(): UIViewController = ComposeHost()

/**
 * Holds the Compose screens and lets them go [RELEASE_AFTER_MILLIS] after the app leaves the
 * screen, building them again when it comes back (#165). The map and its tiles are most of the
 * app's memory, and in the background iOS ends the apps using the most memory first; that stopped
 * Opaq sharing until the phone had moved far enough for iOS to start it again. Compose can't do
 * this itself: on iOS it stops recomposing once the app is in the background.
 *
 * Coming back after that opens the home map, where it was (`LastCamera` in MapPane).
 */
@OptIn(ExperimentalForeignApi::class)
private class ComposeHost : UIViewController(nibName = null, bundle = null) {
    private var screens: UIViewController? = null
    private var release: kotlinx.coroutines.Job? = null
    private val observers = mutableListOf<NSObjectProtocol>()

    override fun viewDidLoad() {
        super.viewDidLoad()
        attach()
        val center = NSNotificationCenter.defaultCenter
        observers += center.addObserverForName(UIApplicationDidEnterBackgroundNotification, `object` = null, queue = NSOperationQueue.mainQueue) { _ ->
            release?.cancel()
            release = OpaqIos.scope.launch(Dispatchers.Main) {
                delay(RELEASE_AFTER_MILLIS)
                detach()
            }
        }
        observers += center.addObserverForName(UIApplicationWillEnterForegroundNotification, `object` = null, queue = NSOperationQueue.mainQueue) { _ ->
            release?.cancel()
            release = null
            attach()
        }
    }

    private fun attach() {
        if (screens != null) return
        val child = ComposeUIViewController { IosRoot() }
        addChildViewController(child)
        child.view.setFrame(view.bounds)
        child.view.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        view.addSubview(child.view)
        child.didMoveToParentViewController(this)
        screens = child
    }

    private fun detach() {
        val child = screens ?: return
        screens = null
        child.willMoveToParentViewController(null)
        child.view.removeFromSuperview()
        child.removeFromParentViewController()
        OpaqIos.engine.diagnostic("Screens let go in the background")
    }

}

/** A quick look at another app doesn't rebuild the screens ([ComposeHost]). */
private const val RELEASE_AFTER_MILLIS = 30_000L

@Composable
private fun IosRoot() {
    val app = OpaqIos
    val platform = app.platform
    val location = app.location
    val link by app.incomingLink.collectAsState()
    val authorization by location.authorization.collectAsState()
    val message by platform.message.collectAsState()
    val sharingSettings = remember(authorization) { platform.sharingSettings(location.hasAlways) }
    val state by app.engine.state.collectAsState()
    // Ask about notifications once someone can join or leave, after the location prompt (iOS shows
    // one system prompt at a time).
    val askNotifications = state.circles.isNotEmpty() && authorization != kCLAuthorizationStatusNotDetermined
    LaunchedEffect(askNotifications) { if (askNotifications) app.notifier.requestPermission() }

    Box(Modifier.fillMaxSize()) {
        OpaqScreens(
            engine = app.engine,
            scope = app.scope,
            platform = platform,
            hasLocationPermission = location.hasPermission,
            // iOS asks once. After a refusal only its Settings can turn location on, so a tap goes there.
            onRequestLocation = { if (authorization == kCLAuthorizationStatusDenied) platform.openAppSettings() else location.requestPermission() },
            onAskLocation = location::requestPermission,
            sharingSettings = sharingSettings,
            incomingLink = link,
            onLinkHandled = { app.incomingLink.value = null },
        )
        message?.let { text ->
            LaunchedEffect(text) {
                delay(3_000)
                platform.clearMessage(text)
            }
            Surface(
                color = Color(0xEE1F1F1F),
                contentColor = Color.White,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(24.dp),
            ) {
                Text(text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }
        }
    }
}
