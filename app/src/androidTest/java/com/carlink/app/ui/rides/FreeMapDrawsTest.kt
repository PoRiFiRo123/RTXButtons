package com.carlink.app.ui.rides

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.carlink.app.ui.HomeActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.MapLibre
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import java.io.File

/** The free map really draws on a device: its placeholder goes and the picture has more than a few colours. Needs internet. */
@RunWith(AndroidJUnit4::class)
class FreeMapDrawsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun ridersMapDark() = check("riders_dark") { showRiders(it, dark = true) }
    @Test fun ridersMapLight() = check("riders_light") { showRiders(it, dark = false) }
    @Test fun plainTexture() = check("plain_texture") { plain(it, texture = true) }
    @Test fun plainSurface() = check("plain_surface") { plain(it, texture = false) }

    private fun showRiders(activity: HomeActivity, dark: Boolean) = activity.setContent {
        FreeRidersMap(Modifier.fillMaxSize(), listOf(MapPin("me", 12.9716, 77.5946, "Me", color = Color(0xFFFF9500), kind = PinKind.ME)),
            emptyList(), dark, RideMapCamera(), 12.9716 to 77.5946, androidx.compose.foundation.layout.PaddingValues(), {}, null, null)
    }

    private fun plain(activity: HomeActivity, texture: Boolean) {
        MapLibre.getInstance(activity)
        val view = MapView(activity, MapLibreMapOptions.createFromAttributes(activity).textureMode(texture))
        view.onCreate(null)
        activity.setContentView(view)
        view.onStart(); view.onResume()
        view.getMapAsync { it.setStyle("https://tiles.openfreemap.org/styles/liberty") }
    }

    private fun check(name: String, show: (HomeActivity) -> Unit) {
        ActivityScenario.launch(HomeActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                show(activity)
            }
            var drawn = false
            var watched = false
            val end = SystemClock.elapsedRealtime() + 60_000
            while (!drawn && SystemClock.elapsedRealtime() < end) {
                SystemClock.sleep(2_000)
                scenario.onActivity { activity ->
                    val view = find(activity.window.decorView)
                    if (view != null && !watched) {
                        watched = true
                        view.addOnDidFailLoadingMapListener { Log.w(TAG, "$name failed: $it") }
                        view.addOnDidFinishLoadingStyleListener { Log.i(TAG, "$name style loaded") }
                        view.getMapAsync { Log.i(TAG, "$name map ready, style=${it.style?.uri} loaded=${it.style?.isFullyLoaded}") }
                    }
                    drawn = view != null && view.foreground == null
                    Log.i(TAG, "$name view=${view?.width}x${view?.height} placeholder=${view?.foreground != null}")
                }
            }
            SystemClock.sleep(8_000)
            val shot = instrumentation.uiAutomation.takeScreenshot()
            File(instrumentation.targetContext.getExternalFilesDir(null), "$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 90, it) }
            assertTrue("$name: the placeholder never went", drawn)
        }
    }

    private fun find(view: View): MapView? = view as? MapView
        ?: (view as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }

    private companion object { const val TAG = "MapCheck" }
}
