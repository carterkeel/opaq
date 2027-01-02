package app.opaq

import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * A see-through screen that runs one quick control (a long-press shortcut, or the tile turning
 * sharing on), shows what happened as a toast and closes. It's a screen rather than a background
 * job because Android only lets Opaq start its location service while something of Opaq's is on
 * screen. See [QuickControls].
 */
class QuickActionActivity : ComponentActivity() {
    private var started = false

    override fun onResume() {
        super.onResume()
        // Once resumed, so Opaq counts as on screen when sharing starts.
        if (started) return
        started = true
        val app = OpaqApp.from(this)
        val action = intent?.action
        val circle = intent?.getStringExtra(QuickControls.EXTRA_CIRCLE)
        lifecycleScope.launch {
            val message = QuickControls.run(app, action, circle)
            Toast.makeText(app, message, Toast.LENGTH_LONG).show()
            finish()
        }
    }
}
