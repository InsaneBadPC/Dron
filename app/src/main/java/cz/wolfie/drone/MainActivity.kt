// language: Kotlin, file: MainActivity.kt, target: Android API 26+
package cz.wolfie.drone

import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import cz.wolfie.drone.ui.CockpitColors
import cz.wolfie.drone.ui.FlightScreen
import cz.wolfie.drone.ui.FlightViewModel

private val WolfieDarkColorScheme = darkColorScheme(
    primary = CockpitColors.AmberAccent,
    secondary = CockpitColors.SignalOk,
    tertiary = CockpitColors.CyanTelemetry,
    error = CockpitColors.DangerRed,
    background = CockpitColors.BgDeep,
    surface = CockpitColors.CardSurface,
    onPrimary = CockpitColors.BgDeep,
    onBackground = CockpitColors.TextPrimary,
    onSurface = CockpitColors.TextPrimary
)

class MainActivity : ComponentActivity() {

    private val flightViewModel: FlightViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableImmersiveHud()

        setContent {
            MaterialTheme(colorScheme = WolfieDarkColorScheme) {
                FlightScreen(viewModel = flightViewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveHud()
        flightViewModel.onAppResume()
    }

    override fun onPause() {
        // Immediate axis reset to 0x80 on app backgrounding / incoming call
        flightViewModel.onAppPause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enableImmersiveHud()
        } else {
            flightViewModel.onAppPause()
        }
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (flightViewModel.handleGamepadMotionEvent(ev)) {
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (flightViewModel.handleGamepadKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun enableImmersiveHud() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}
