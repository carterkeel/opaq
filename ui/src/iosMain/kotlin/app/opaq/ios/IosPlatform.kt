package app.opaq.ios

import app.opaq.ui.AppIcons
import app.opaq.ui.BiometricResult
import app.opaq.ui.PillSwipeHint
import app.opaq.ui.PlatformBridge
import app.opaq.ui.SettingItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIPasteboard
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.alternateIconName
import platform.UIKit.popoverPresentationController
import platform.UIKit.setAlternateIconName
import platform.UIKit.supportsAlternateIcons

/** iOS side of the shared screens. */
class IosPlatform(private val location: IosLocationService) : PlatformBridge {
    private val _message = MutableStateFlow<String?>(null)
    /** The message to show at the bottom of the screen, if any; iOS has no toasts. */
    val message: StateFlow<String?> = _message.asStateFlow()

    override fun showMessage(text: String) {
        _message.value = text
    }

    fun clearMessage(text: String) {
        if (_message.value == text) _message.value = null
    }

    override fun copyToClipboard(label: String, text: String) {
        UIPasteboard.generalPasteboard.string = text
        showMessage("Copied")
    }

    override fun shareText(text: String, title: String) {
        val presenter = topViewController() ?: return
        val sheet = UIActivityViewController(activityItems = listOf(text), applicationActivities = null)
        // iPad shows the share sheet as a popover, which needs an anchor.
        sheet.popoverPresentationController?.sourceView = presenter.view
        presenter.presentViewController(sheet, animated = true, completion = null)
    }

    override fun ensureSharingService() = location.update()

    override fun refreshMyLocation() = location.refreshNow()

    override val directionsApps = listOf("Apple Maps", "Google Maps")

    override fun openUrl(url: String) {
        val link = NSURL.URLWithString(url) ?: return
        UIApplication.sharedApplication.openURL(link, options = emptyMap<Any?, Any>(), completionHandler = null)
    }

    override fun openDirections(app: String, lat: Double, lon: Double, name: String) {
        val to = "$lat,$lon"
        val urls = when (app) {
            // The Google Maps app if it's installed (needs comgooglemaps in LSApplicationQueriesSchemes), otherwise the web.
            "Google Maps" -> listOf("comgooglemaps://?daddr=$to&directionsmode=driving", "https://www.google.com/maps/dir/?api=1&destination=$to")
            else -> listOf("https://maps.apple.com/?daddr=$to&dirflg=d")
        }
        val application = UIApplication.sharedApplication
        val url = urls.mapNotNull { NSURL.URLWithString(it) }.firstOrNull { application.canOpenURL(it) } ?: return
        application.openURL(url, options = emptyMap<Any?, Any>(), completionHandler = null)
    }

    private val biometrics = IosBiometrics()

    override val biometricName: String? get() = biometrics.name
    override fun enrollBiometrics(reason: String, onResult: (BiometricResult) -> Unit) = biometrics.enroll(reason, onResult)
    override fun checkBiometrics(reason: String, onResult: (BiometricResult) -> Unit) = biometrics.check(reason, onResult)
    override fun forgetBiometrics() = biometrics.forget()
    override fun confirmPhoneOwner(reason: String, onResult: (BiometricResult) -> Unit) = biometrics.confirmOwner(reason, onResult)

    private val photoPicker = IosPhotoPicker()

    override fun pickProfilePhoto(onResult: (String?) -> Unit) {
        val presenter = topViewController() ?: return onResult(null)
        photoPicker.pick(presenter, onResult)
    }

    private val qrScanner = IosQrScanner(::showMessage)

    override fun scanQrCode(onResult: (String?) -> Unit) {
        val presenter = topViewController() ?: return onResult(null)
        qrScanner.scan(presenter, onResult)
    }

    override val diagnosticsHeader: String
        get() = "${OpaqIos.appVersion()} on iOS ${platform.UIKit.UIDevice.currentDevice.systemVersion}, ${platform.UIKit.UIDevice.currentDevice.model}"

    // iOS has no persistent notification: it shows location use at the top of the screen. On
    // iPhones with a Dynamic Island that's a blue pill, which can be swiped away once location
    // access is Always (IosLocationService.wantsSession); Settings → Sharing shows how.
    override val supportsSleepWhileStill: Boolean get() = true

    override val sharingIndicatorText: String
        get() = if (hasDynamicIsland()) "While you're sharing, a blue pill shows at the top of the screen. Settings → Sharing shows how to hide it"
        else "While you're sharing, iOS shows the location arrow at the top of the screen"

    override val sharingHint: @Composable () -> Unit = {
        val authorization by location.authorization.collectAsState()
        val island = remember { hasDynamicIsland() }
        // With Always access iOS shows no pill at all (showsBackgroundLocationIndicator is off and
        // there's no background session), so there's nothing to hide: only While Using gets the card.
        if (island && authorization != kCLAuthorizationStatusAuthorizedAlways) PillSwipeHint(needsAlways = true)
    }

    /**
     * Whether this iPhone has a Dynamic Island: its safe area at the top (or the side, turned) is
     * over 51 points. Notched iPhones have 44 to 50, older ones and iPads less.
     */
    @OptIn(ExperimentalForeignApi::class)
    private fun hasDynamicIsland(): Boolean =
        keyWindow()?.safeAreaInsets?.useContents { maxOf(top, left, right) > 51.0 } ?: false

    // iOS lets apps cover their app-switcher snapshot, but not block screenshots.
    override val hideInRecentsDetail = "Blank Opaq's screen in the app switcher"

    /** Alternate icon sets in Assets.xcassets, by app icon id. Dark A on white is the main AppIcon. */
    private val alternateIcons = mapOf("twotone" to "AppIcon-TwoTone", "oversized" to "AppIcon-Oversized")

    override val appIcon: String?
        get() {
            val app = UIApplication.sharedApplication
            if (!app.supportsAlternateIcons) return null
            val name = app.alternateIconName ?: return "white"
            return alternateIcons.entries.firstOrNull { it.value == name }?.key ?: "white"
        }

    override fun setAppIcon(id: String) {
        val app = UIApplication.sharedApplication
        if (!app.supportsAlternateIcons || id == appIcon) return
        // iOS shows its own "You have changed the icon" alert.
        app.setAlternateIconName(alternateIcons[id], completionHandler = null)
    }

    private val filePicker = IosFilePicker(::showMessage)

    override fun saveTextFile(fileName: String, text: String, onDone: (Boolean) -> Unit) {
        val presenter = topViewController() ?: return onDone(false)
        filePicker.save(presenter, fileName, text, onDone)
    }

    override fun openTextFile(onResult: (String?) -> Unit) {
        val presenter = topViewController() ?: return onResult(null)
        filePicker.open(presenter, onResult)
    }

    /** Settings → Sharing rows: "Always" access keeps sharing going in the background. */
    fun sharingSettings(hasAlways: Boolean): List<SettingItem> = listOf(
        SettingItem(
            "Allow all the time",
            if (hasAlways) "Granted. Sharing continues in the background and after a restart."
            else "Needed to keep sharing while Opaq is in the background. Choose Location → Always.",
            if (hasAlways) null else "Open",
            icon = AppIcons.Clock,
            brief = if (hasAlways) "Allowed" else "Keeps sharing when Opaq is closed",
        ) {
            NSURL.URLWithString(UIApplicationOpenSettingsURLString)?.let {
                UIApplication.sharedApplication.openURL(it, options = emptyMap<Any?, Any>(), completionHandler = null)
            }
        },
    )

    private fun keyWindow(): UIWindow? = UIApplication.sharedApplication.connectedScenes
        .filterIsInstance<UIWindowScene>()
        .flatMap { scene -> scene.windows.filterIsInstance<UIWindow>() }
        .firstOrNull { it.isKeyWindow() }

    private fun topViewController(): UIViewController? {
        var top = keyWindow()?.rootViewController
        while (top?.presentedViewController != null) top = top.presentedViewController
        return top
    }
}
