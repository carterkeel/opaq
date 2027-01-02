package app.opaq

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * Smoke test of the first-run path, driven through the real screen like a person would (UI
 * Automator), so the app runs exactly as on a phone: enter a name, create a circle, keep running
 * with the map, people sheet and location service up, then open the invite screen.
 *
 * A crash anywhere kills the app process and fails the test; CI saves the stack trace from logcat
 * to the ci-logs branch.
 */
@RunWith(AndroidJUnit4::class)
class CreateCircleTest {
    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        *buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray(),
    )

    private companion object {
        const val TAG = "OpaqTest"
        const val PIN = "2468"
    }

    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    /**
     * Makes the next lookup read the screen as it is now. UI Automator keeps a cache of what's on
     * screen and only refreshes it when the app reports a change, and Compose doesn't always report
     * one: a section that expanded, a page that scrolled. Then a lookup sees the screen from seconds
     * earlier: "Create" missing for 30 s while plainly on screen (seen on a recording), or a page
     * frozen mid-animation that scrolls never move. Clearing the cache before each look fixes that
     * (Android 14 and later, as in CI).
     */
    private fun fresh() {
        if (Build.VERSION.SDK_INT >= 34) runCatching { InstrumentationRegistry.getInstrumentation().uiAutomation.clearCache() }
    }

    /** Looks for [selector] on a freshly read screen until it shows, or [timeoutMs] passes. */
    private fun find(selector: BySelector, timeoutMs: Long = 20_000): UiObject2? {
        val until = System.currentTimeMillis() + timeoutMs
        while (true) {
            fresh()
            device.findObject(selector)?.let { return it }
            if (System.currentTimeMillis() >= until) return null
            Thread.sleep(250)
        }
    }

    /** Waits, reading the screen afresh each time, until [selector] has gone. */
    private fun gone(selector: BySelector, timeoutMs: Long): Boolean {
        val until = System.currentTimeMillis() + timeoutMs
        while (true) {
            fresh()
            if (!device.hasObject(selector)) return true
            if (System.currentTimeMillis() >= until) return false
            Thread.sleep(250)
        }
    }

    /** Logs what's on screen and saves a screenshot, for a step that failed. */
    private fun failedHere(what: String) {
        logScreen()
        shot("failed-" + what.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40))
    }

    /** Waits for the home map, known by its circle button. */
    private fun waitForHome(timeoutMs: Long = 20_000): UiObject2 =
        find(By.desc("Switch circle"), timeoutMs) ?: run {
            failedHere("home")
            error("The home screen didn't appear within ${timeoutMs / 1000} s")
        }

    /** Opens the invite screen from the circle menu. */
    private fun openInvite() {
        tapDescUntil("Switch circle", expected = "New circle")
        (find(By.textStartsWith("Invite to"), 10_000) ?: error("no Invite row in the circle menu")).click()
    }

    private fun waitFor(text: String, timeoutMs: Long = 20_000): UiObject2 =
        find(By.text(text), timeoutMs) ?: run {
            failedHere(text)
            error("\"$text\" didn't appear within ${timeoutMs / 1000} s")
        }

    /**
     * Taps [label] until [expected] shows up, up to three times. A slow CI emulator sometimes puts a
     * system dialog (such as "isn't responding") over the app, which swallows the first tap.
     */
    private fun tapUntil(label: String, expected: String) {
        repeat(3) {
            dismissSystemDialogs()
            find(By.text(label), 10_000)?.click()
            if (find(By.text(expected), 10_000) != null) return
        }
        waitFor(expected, 1_000)
    }

    /**
     * Types [pin] into the PIN field labelled [label]. Taps the label (which focuses its field) and
     * types through the input method, so it works whether or not the keyboard hides other fields
     * and survives recomposition, which made UiObject2 handles go stale.
     */
    private fun typePin(label: String, pin: String = PIN) {
        repeat(5) { attempt ->
            hideKeyboard() // the keyboard can cover the next field, so a tap on it lands on a key
            val ok = runCatching {
                val dots = By.text("•".repeat(pin.length))
                fun dotFields(): Int { fresh(); return device.findObjects(dots).size }
                val before = dotFields()
                val field = find(By.text(label), 5_000) ?: error("no \"$label\" field")
                field.click()
                device.waitForIdle()
                device.executeShellCommand("input text $pin")
                device.waitForIdle()
                // The field shows one dot per digit once the text arrived.
                val deadline = System.currentTimeMillis() + 3_000
                while (dotFields() <= before && System.currentTimeMillis() < deadline) Thread.sleep(100)
                dotFields() > before
            }.getOrDefault(false)
            if (ok) return
            Log.e(TAG, "\"$label\" didn't take the PIN (attempt ${attempt + 1})")
            Thread.sleep(300)
        }
        error("\"$label\" never took the PIN")
    }

    private var shots = 0

    /**
     * Saves a half-size screenshot for the CI summary (ci/emulator-test.sh pulls them), so screens
     * can be checked for visual glitches without a device. The emulator has no real data on it.
     */
    private fun shot(name: String) {
        device.waitForIdle()
        Thread.sleep(600) // let animations settle
        shots++
        // screencap runs as the shell user, which can always write here and adb can always read.
        device.executeShellCommand("mkdir -p /sdcard/Download/opaq-screens")
        device.executeShellCommand("screencap -p /sdcard/Download/opaq-screens/%02d-%s.png".format(shots, name))
    }

    /** Switches the emulator between light and dark mode; the app follows the system. */
    private fun darkMode(on: Boolean) {
        device.executeShellCommand("cmd uimode night ${if (on) "yes" else "no"}")
        Thread.sleep(2_500)
    }

    /** Whether [label] is on screen, as a content description (icon buttons) or as text (list rows). */
    private fun shows(label: String): Boolean {
        fresh()
        return device.hasObject(By.desc(label)) || device.hasObject(By.text(label))
    }

    /**
     * Like [tapUntil], for a button found by its content description. [expected] may be either a
     * description or text: the circle picker's rows ("New circle", "Everyone") are plain text.
     */
    private fun tapDescUntil(label: String, expected: String) {
        repeat(3) {
            dismissSystemDialogs()
            // The button can be redrawn between finding and tapping it (the sharing pill widens and
            // narrows); then the next round finds it again.
            try {
                find(By.desc(label), 10_000)?.click()
            } catch (_: androidx.test.uiautomator.StaleObjectException) {
            }
            val until = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < until) {
                if (shows(expected)) return
                Thread.sleep(250)
            }
        }
        failedHere(label)
        error("\"$expected\" didn't appear")
    }

    /** Pinches the map several times, from the middle of the screen, to zoom far out. */
    private fun zoomMapOut() {
        repeat(5) {
            device.findObject(By.res("android:id/content"))?.let { root ->
                root.setGestureMargins(0, device.displayHeight / 5, 0, device.displayHeight / 2)
                root.pinchClose(0.9f)
            }
            Thread.sleep(400)
        }
        Thread.sleep(1_000)
    }

    /** Finds [text], scrolling the screen's scrollable part down until it shows. */
    private fun scrollTo(text: String, up: Boolean = false): UiObject2 {
        // A list under a map is short, so each scroll moves it only a little: allow plenty.
        repeat(15) {
            find(By.text(text), 0)?.let { return it }
            // Scroll the scrollable part, keeping clear of the screen's bottom edge: a swipe that
            // starts there is the system's "go home" gesture and sends the app to the background.
            // The map counts as scrollable too; the screen's list is the one reaching lowest.
            fresh()
            device.findObjects(By.scrollable(true)).maxByOrNull { it.visibleBounds.bottom }?.let { list ->
                list.setGestureMargin((device.displayHeight * 0.15).toInt())
                list.scroll(if (up) androidx.test.uiautomator.Direction.UP else androidx.test.uiautomator.Direction.DOWN, 0.9f)
            }
            Thread.sleep(500)
            // That scroll sometimes doesn't move the setup checklist at all (it missed "Open the map"
            // 15 times in a row in CI), so also drag the middle of the screen like a finger would,
            // well clear of both edges.
            if (find(By.text(text), 0) == null) {
                val x = device.displayWidth / 2
                val (from, to) = (device.displayHeight * 0.65).toInt() to (device.displayHeight * 0.35).toInt()
                if (up) device.swipe(x, to, x, from, 25) else device.swipe(x, from, x, to, 25)
                Thread.sleep(500)
            }
        }
        return waitFor(text, 2_000)
    }

    private fun hideKeyboard() {
        if ("mInputShown=true" in device.executeShellCommand("dumpsys input_method")) {
            device.pressBack()
            device.waitForIdle()
            Thread.sleep(300)
        }
    }

    private fun dismissSystemDialogs() {
        fresh()
        listOf("Wait", "OK").forEach { button ->
            device.findObject(By.pkg("android").text(button))?.let {
                Log.e(TAG, "dismissing a system dialog with \"$button\"")
                it.click()
                device.waitForIdle()
            }
        }
    }

    /** Logs the texts and descriptions on screen, so a failed step in CI shows what was there instead. */
    private fun logScreen() {
        fresh()
        val out = ByteArrayOutputStream()
        runCatching { device.dumpWindowHierarchy(out) }
        fun attr(node: String, name: String) = Regex(""" $name="([^"]*)"""").find(node)?.groupValues?.get(1).orEmpty()
        out.toString().split("<node").asSequence()
            .map { node -> attr(node, "package") to listOf(attr(node, "text"), attr(node, "content-desc")).filter { it.isNotBlank() } }
            .filter { it.second.isNotEmpty() }
            .map { (pkg, labels) -> "$pkg: ${labels.joinToString(" / ")}" }
            .distinct()
            .take(40)
            .forEach { Log.e(TAG, "on screen: $it") }
    }

    @Test
    fun setupCreateCircleAndUseTheMainScreens() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )

        // Setup, step 1: name.
        waitFor("What should people call you?")
        shot("setup-name")
        val nameField = find(By.clazz("android.widget.EditText"), 10_000) ?: error("no name field")
        nameField.click()
        nameField.text = "Tester"
        device.pressBack() // close the keyboard
        waitFor("Continue").click()

        // Step 2: photo (skip).
        waitFor("Add a profile photo")
        shot("setup-photo")
        waitFor("Skip").click()

        // Step 3: optional PIN (set one, so the PIN prompt gets exercised later).
        waitFor("Add a PIN?")
        shot("setup-pin")
        typePin("New PIN (4 to 8 digits)")
        typePin("New PIN again")
        hideKeyboard()
        waitFor("Set PIN").click()

        // Step 4: create a circle.
        waitFor("Create a circle")
        shot("setup-circle")
        // A tap while the step is still sliding in can be lost, so tap until the next screen shows.
        tapUntil("Create a circle", "Create")
        waitFor("Create").click()

        // Step 5: location (already granted by the test rule). The checklist of what Opaq needs (#158)
        // shows background location and the battery saver still to do; the button stays on screen.
        waitFor("Share your location")
        shot("setup-location")
        waitFor("Open the map").click()

        // The home screen with the map and people sheet appears and keeps running.
        waitForHome(30_000)
        Thread.sleep(25_000)
        assertNotNull("Home screen is gone after 25 s (did the app crash?)", find(By.desc("Switch circle"), 2_000))
        shot("home")

        // Sharing toggle on the map.
        // The sharing button is an icon described by what a tap does; it says "Sharing" or "Paused" for 5 s after one.
        tapDescUntil("Pause sharing", expected = "Paused")
        shot("sharing-paused")
        tapDescUntil("Start sharing", expected = "Sharing")

        // Invite screen with a QR code, as a link several people can use (#53). Creating an invite
        // asks for the PIN once the last entry is old.
        openInvite()
        waitFor("Let more than one person use this link").click()
        waitFor("Create invite").click()
        if ((find(By.text("Enter your PIN"), 5_000) != null)) {
            typePin("PIN")
            waitFor("Continue").click()
        }
        waitFor("Used by 0 of 10 people")
        shot("invite")
        // The buttons are below the QR code. Cancel the invite early: back to "Create invite".
        device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 4, 30)
        // Below the QR code, so a small screen has to scroll to them.
        scrollTo("Share link")
        // Short links (#195): the longer link for older versions is a tap away.
        // A tap while the page is still settling after that swipe only stops it, so tap again if need be.
        for (attempt in 1..3) {
            scrollTo("Compatibility issues?").click()
            if (find(By.text("Try a longer link"), 5_000) != null) break
        }
        waitFor("Try a longer link")
        shot("invite-longer-link")
        waitFor("Copy longer link")
        // Closed with Cancel: copying would put Android's clipboard bubble over the buttons below.
        waitFor("Cancel").click()
        gone(By.text("Try a longer link"), 10_000)
        scrollTo("Cancel this invite").click()
        waitFor("Create invite")
        device.pressBack()

        // An invite link cut off at the # (#96): the join screen says it's incomplete.
        waitForHome()
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://opaq.me/join"), context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        find(By.textContains("invite link is incomplete"), 20_000) ?: run {
            logScreen()
            error("the join screen didn't say the link is incomplete")
        }
        shot("join-incomplete")
        device.pressBack()

        // A short invite link (#195) nobody published: the join screen looks for it on the relays,
        // then says it couldn't find it.
        waitForHome()
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://opaq.me/j#AUs3Qm2xVb9TpL4wYc8RnD3sFgH6jZ1aEuQ5"), context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        find(By.textContains("Couldn't find this invite"), 40_000) ?: run {
            logScreen()
            error("the join screen didn't finish looking up the short link")
        }
        shot("join-short-not-found")
        device.pressBack()

        // A second circle, then Everyone and back while zoomed far out: switching like this once
        // crashed the map (a face's glide was worked out at the wrong zoom, far off screen).
        waitForHome()
        tapDescUntil("Switch circle", expected = "New circle")
        waitFor("New circle").click()
        val circleName = find(By.clazz("android.widget.EditText"), 10_000) ?: error("no circle name field")
        circleName.text = "Friends"
        waitFor("Create").click()
        waitForHome()
        zoomMapOut()
        tapDescUntil("Switch circle", expected = "Everyone")
        waitFor("Everyone").click()
        // "1 person from all your circles" or "N people …": the test's circles may hold just you.
        find(By.textContains("from all your circles"), 20_000) ?: run {
            logScreen()
            error("Everyone's caption didn't appear within 20 s")
        }
        // The menu stays open after a pick: close it to see the map.
        device.pressBack()
        Thread.sleep(3_000)
        shot("everyone")
        zoomMapOut()
        tapDescUntil("Switch circle", expected = "Family")
        waitFor("Family").click()
        Thread.sleep(600)
        device.pressBack()
        waitForHome()
        Thread.sleep(3_000)
        assertNotNull("The map crashed switching circles while zoomed out", find(By.desc("Switch circle"), 2_000))

        // Settings, then back to the map.
        waitForHome()
        (find(By.desc("Settings"), 10_000) ?: error("no Settings button")).click()
        waitFor("Appearance")
        shot("settings")
        // Each section opens on its own screen (#108). A row from each shows it opened.
        listOf(
            "Sharing" to "Share my location",
            "Circles" to "Family",
            "Appearance" to "Map",
            "Privacy" to "Location history",
            "Security" to "Security log",
            "Backups" to "Back up to a file",
            "Connection" to "Relays",
        ).forEach { (section, row) ->
            waitFor(section).click()
            waitFor(row)
            shot("settings-${section.lowercase()}")
            device.pressBack()
            waitFor("Appearance")
        }
        // Place alerts (#151): add one where the map is, see it listed, then delete it.
        waitFor("Place alerts").click()
        waitFor("Add a place").click()
        // Adding a place is a few steps: name, then where it is, then when to alert.
        val placeName = find(By.clazz("android.widget.EditText"), 20_000) ?: run { logScreen(); error("The new place screen didn't open") }
        placeName.text = "Home"
        device.pressBack() // close the keyboard
        waitFor("Next").click()
        waitFor("Where is it?")
        // Once this phone has shared a location, "Move to someone" on the map lists everyone (you
        // first), and picking one moves the place to them.
        find(By.text("Move to someone"), 5_000)?.let { move ->
            move.click()
            waitFor("Put it where someone is")
            waitFor("You").click()
            device.wait(Until.gone(By.text("Put it where someone is")), 10_000)
        }
        Thread.sleep(2_000) // let the map load
        shot("place-new")
        waitFor("Next").click()
        // With two or more circles (this test has made several by now) a step asks which one the
        // place is for; the default, every circle, is fine.
        find(By.text("Who should it watch?"), 5_000)?.let {
            shot("place-circles")
            waitFor("Next").click()
        }
        waitFor("Alert me when someone")
        waitFor("Add place").click() // the last step saves
        waitFor("Add a place")
        waitFor("Home")
        shot("places")
        waitFor("Home").click()
        waitFor("Edit place")
        (find(By.desc("Delete place"), 10_000) ?: error("no Delete place button")).click()
        waitFor("Delete").click()
        waitFor("Add a place")
        device.pressBack()
        waitFor("Appearance")

        // Diagnostic logs (#154), near the end of Settings.
        scrollTo("Diagnostic logs").click()
        waitFor("Export logs")
        waitFor("Latest events")
        shot("diagnostics")
        // Back to the map and into Settings again, which opens at the top, rather than scrolling
        // all the way back up. Settings is known by its title: coming back from a sub-screen it
        // starts at the top, so the "Diagnostic logs" row is off screen.
        device.pressBack()
        waitFor("Settings")
        device.pressBack()
        waitForHome()
        (find(By.desc("Settings"), 10_000) ?: error("no Settings button")).click()
        waitFor("Appearance")

        // The app's own theme, then back to following the phone.
        waitFor("Appearance").click()
        waitFor("Theme").click()
        waitFor("Dark").click()
        waitFor("Map")
        shot("settings-theme-dark")
        waitFor("Theme").click()
        waitFor("System default").click()
        waitFor("System default")
        // The launcher icon: switch to another and back, without the app closing.
        waitFor("App icon").click()
        waitFor("Oversized A")
        shot("settings-app-icon")
        waitFor("Two-tone").click()
        waitFor("Two-tone")
        waitFor("App icon").click()
        waitFor("Dark on white").click()
        waitFor("Dark on white")
        device.pressBack()
        waitFor("Appearance")
        device.pressBack()
        waitForHome()

        // Your profile, then your location history (#58).
        (find(By.desc("Your profile"), 10_000) ?: error("no profile button")).click()
        waitFor("Location history")
        shot("profile")
        waitFor("Location history").click()
        waitFor("Your history")
        waitFor("Today")
        Thread.sleep(3_000) // let the history map load
        shot("history")
        device.pressBack()
        waitFor("Location history")
        device.pressBack()
        waitForHome()

        // The same screens in dark mode.
        darkMode(true)
        try {
            waitForHome()
            shot("dark-home")
            (find(By.desc("Your profile"), 10_000) ?: error("no profile button")).click()
            waitFor("Location history")
            shot("dark-profile")
            waitFor("Location history").click()
            waitFor("Your history")
            Thread.sleep(2_000)
            shot("dark-history")
            device.pressBack()
            device.pressBack()
            (find(By.desc("Settings"), 10_000) ?: error("no Settings button")).click()
            waitFor("Appearance")
            shot("dark-settings")
            device.pressBack()
            waitForHome()
        } catch (t: Throwable) {
            // Screenshots only: a missed step here shouldn't fail the run (a crash still shows in logcat).
            Log.e(TAG, "dark mode screenshots stopped: ${t.message}")
            logScreen()
        } finally {
            darkMode(false)
        }
        Thread.sleep(3_000)
    }
}
