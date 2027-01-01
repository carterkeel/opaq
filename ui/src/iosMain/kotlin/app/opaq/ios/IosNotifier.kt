package app.opaq.ios

import app.opaq.core.Engine
import app.opaq.core.Notice
import app.opaq.core.model.sharingWithCount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationPresentationOptionBanner
import platform.UserNotifications.UNNotificationPresentationOptionList
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject

/**
 * The iOS side of Android's "Circle changes" notifications: someone wants to join, joined or left
 * a circle, or you were let in or taken out ([Engine.notices]), and the monthly "You're still sharing your location" reminder. These are
 * local notifications; nothing goes through Apple's push service.
 */
class IosNotifier(private val engine: Engine, scope: CoroutineScope) {
    private val center = UNUserNotificationCenter.currentNotificationCenter()
    private val delegate = Delegate()
    private var asked = false

    init {
        center.delegate = delegate
        scope.launch(Dispatchers.Main) { engine.notices.collect { post(it) } }
    }

    /** Asks once for permission to show notifications. Call while the app is on screen. */
    fun requestPermission() {
        if (asked) return
        asked = true
        center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound) { _, _ -> }
    }

    /** "You're still sharing your location", with how many people see it. */
    fun sharingReminder() {
        val people = engine.state.value.sharingWithCount(engine.myPubkey)
        post(Notice("You're still sharing your location", "With $people ${if (people == 1) "person" else "people"}. Tap to check who."))
    }

    private fun post(n: Notice) {
        val content = UNMutableNotificationContent().apply {
            setTitle(n.title)
            setBody(n.text)
            setSound(UNNotificationSound.defaultSound)
        }
        // The same title replaces the last one, as on Android, so repeated join requests can't pile up.
        // iOS drops it quietly if notifications aren't allowed.
        center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier("${n.kind}|${n.title}", content, null), null)
    }

    /** Shows them while Opaq is open too, as Android does. */
    private class Delegate : NSObject(), UNUserNotificationCenterDelegateProtocol {
        override fun userNotificationCenter(
            center: UNUserNotificationCenter,
            willPresentNotification: UNNotification,
            withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
        ) {
            withCompletionHandler(UNNotificationPresentationOptionBanner or UNNotificationPresentationOptionList)
        }
    }
}
