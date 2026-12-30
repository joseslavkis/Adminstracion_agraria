package com.joseslavkis.agro.mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.SavedStateHandle
import com.joseslavkis.agro.mobile.core.designsystem.AgroScreen
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import com.joseslavkis.agro.mobile.fields.FakeFieldRepository
import com.joseslavkis.agro.mobile.fields.FieldsScreen
import com.joseslavkis.agro.mobile.fields.FieldsViewModel
import com.joseslavkis.agro.mobile.rainfall.EmptyRainfallRepository
import com.joseslavkis.agro.mobile.rainfall.RainfallScreen
import com.joseslavkis.agro.mobile.rainfall.RainfallViewModel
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
class DestinationBackgroundRenderTest {
    @Test
    fun agroScreenDestinationHasOpaqueBackground() {
        val bitmap =
            render {
                AgroScreen {
                    Text("Contenido")
                }
            }

        assertBackgroundCoversViewport(bitmap)
    }

    @Test
    fun agroScreenWithSnackbarHostKeepsOpaqueBackground() {
        val host = SnackbarHostState()
        val bitmap =
            render {
                AgroScreen(snackbarHostState = host) {
                    Text("Contenido")
                }
            }

        assertBackgroundCoversViewport(bitmap)
    }

    @Test
    fun fieldsScreenDestinationHasOpaqueBackground() {
        val viewModel = FieldsViewModel(FakeFieldRepository())
        val bitmap =
            render {
                FieldsScreen(
                    viewModel = viewModel,
                    onBack = {},
                    onAddField = {},
                    onOpenField = {},
                )
            }

        assertBackgroundCoversViewport(bitmap)
    }

    @Test
    fun settingsScreenDestinationHasOpaqueBackground() {
        val bitmap =
            render {
                SettingsScreen {}
            }

        assertBackgroundCoversViewport(bitmap)
    }

    @Test
    fun rainfallScreenDestinationHasOpaqueBackground() {
        val viewModel = RainfallViewModel(FakeFieldRepository(), EmptyRainfallRepository(), SavedStateHandle())
        val bitmap =
            render {
                RainfallScreen(
                    viewModel = viewModel,
                    onBack = null,
                    onAddField = {},
                    onAddReading = {},
                    onEdit = {},
                    onDelete = { false },
                    savedNotice = false,
                    onSavedNoticeShown = {},
                )
            }

        assertBackgroundCoversViewport(bitmap)
    }

    @Test
    fun primaryDestinationPageContainerHasOpaqueBackground() {
        val bitmap =
            render {
                AgroDestinationPage(AgroDestination.Inicio) {
                    Text("Contenido")
                }
            }

        assertBackgroundCoversViewport(bitmap)
    }

    private fun assertBackgroundCoversViewport(bitmap: Bitmap) {
        val background = 0xFFF4F1E8.toInt()
        val points =
            listOf(
                0 to 0,
                VIEWPORT_WIDTH / 2 to VIEWPORT_HEIGHT / 2,
                VIEWPORT_WIDTH - 1 to VIEWPORT_HEIGHT - 1,
            )
        for ((x, y) in points) {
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
