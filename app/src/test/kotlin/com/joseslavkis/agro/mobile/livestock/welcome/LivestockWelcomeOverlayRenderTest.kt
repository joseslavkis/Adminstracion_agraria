package com.joseslavkis.agro.mobile.livestock.welcome

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LivestockWelcomeOverlayRenderTest {
    @Test
    fun overlayCoversTheWholeViewportWithOpaqueBackground() {
        val viewModel = LivestockWelcomeViewModel(FakeWelcomeStore())
        val bitmap =
            render {
                LivestockWelcomeOverlay(
                    viewModel = viewModel,
                    onExploreLivestock = {},
                    onContinue = {},
                )
            }
        val paper = 0xFFF4F1E8.toInt()
        assertEquals(paper, bitmap.getPixel(0, 0), "top-left background")
        assertEquals(paper, bitmap.getPixel(VIEWPORT_WIDTH - 1, 0), "top-right background")
        assertEquals(paper, bitmap.getPixel(0, VIEWPORT_HEIGHT - 1), "bottom-left background")
        assertEquals(paper, bitmap.getPixel(VIEWPORT_WIDTH - 1, VIEWPORT_HEIGHT - 1), "bottom-right background")
        var y = 0
        while (y < VIEWPORT_HEIGHT) {
            var x = 0
            while (x < VIEWPORT_WIDTH) {
                val pixel = bitmap.getPixel(x, y)
                assertNotEquals(Color.MAGENTA, pixel, "magenta backdrop visible at ($x, $y)")
                assertEquals(0xFF, pixel ushr 24, "background not opaque at ($x, $y)")
                x += SAMPLE_STEP
            }
            y += SAMPLE_STEP
        }
    }

    private fun render(content: @Composable () -> Unit): Bitmap {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            AgroTheme {
                content()
            }
        }
        shadowOf(activity.mainLooper).idle()
        val view = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, VIEWPORT_WIDTH, VIEWPORT_HEIGHT)
        shadowOf(activity.mainLooper).idle()
        val bitmap = Bitmap.createBitmap(VIEWPORT_WIDTH, VIEWPORT_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.MAGENTA)
        view.draw(canvas)
        return bitmap
    }

    private companion object {
        const val VIEWPORT_WIDTH = 1080
        const val VIEWPORT_HEIGHT = 2400
        const val SAMPLE_STEP = 37
    }
}
