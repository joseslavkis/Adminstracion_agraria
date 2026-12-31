package com.joseslavkis.agro.mobile.livestock.summary

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.core.domain.livestock.CattleCategory.COW
import com.joseslavkis.agro.mobile.fields.testField
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class LivestockSummaryBackgroundTest {
    @Test
    fun summaryContentHasOpaqueTintaBackground() {
        val field = testField("field-a", "La Esperanza", "90", agriculture = true, livestock = true)
        val sector = summarySector("a1", field.id, name = "Potrero 1", size = 0.002)
        val state =
            buildLivestockSummaryState(
                LivestockSummaryScope.Sector(sector.id),
                mapOf(sector.id to summaryStock(sector, COW to 10L)),
                listOf(field),
                listOf(sector),
            )
        val bitmap =
            render {
                LivestockSummaryContent(
                    state = state,
                    onRegister = {},
                    onHistory = {},
                )
            }
        val background = 0xFFF4F1E8.toInt()
        val corners =
            listOf(0 to 0, VIEWPORT_WIDTH - 1 to 0, 0 to VIEWPORT_HEIGHT - 1, VIEWPORT_WIDTH - 1 to VIEWPORT_HEIGHT - 1)
        for ((x, y) in corners) {
            assertEquals(background, bitmap.getPixel(x, y), "background at ($x, $y)")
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
    }
}
