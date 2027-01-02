package app.opaq.ios

import app.opaq.core.WatchSnapshots
import app.opaq.ui.epochSeconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * What the Apple Watch app (iosApp/OpaqWatch) talks to, through `OpaqWatchBridge.swift`. The watch
 * has no keys and never reaches a relay: this phone sends it a snapshot of names, status and rough
 * position ([WatchSnapshots]: no coordinates), and runs the few actions it asks for. Call on the main thread.
 *
 * Like the Shortcuts actions, the watch can change only what this phone shares, and nothing it can
 * ask for returns a location.
 */
object OpaqWatch {
    private val engine get() = OpaqIos.engine

    /** A snapshot goes out at most this often, so a busy circle doesn't keep the Bluetooth link awake. */
    private const val MIN_GAP_MILLIS = 30_000L

    /**
     * Calls [onSnapshot] (main thread) with the snapshot as JSON, now and whenever something the
     * watch shows changes, no more than every 30 s. Call once.
     */
    fun watch(onSnapshot: (String) -> Unit) {
        OpaqIos.start()
        OpaqIos.scope.launch(Dispatchers.Main) {
            engine.state
                .map { WatchSnapshots.build(it, engine.myPubkey, epochSeconds()) }
                .distinctUntilChanged { a, b -> a.copy(at = 0) == b.copy(at = 0) }
                .conflate()
                .collect {
                    onSnapshot(WatchSnapshots.encode(it))
                    delay(MIN_GAP_MILLIS)
                }
        }
    }

    /** The snapshot as it is now, for a watch that asks (it just opened, or missed one). */
    fun snapshot(): String? {
        OpaqIos.start()
        if (engine.recovery.value != null) return null
        return WatchSnapshots.encode(WatchSnapshots.build(engine.state.value, engine.myPubkey, epochSeconds()))
    }
}
