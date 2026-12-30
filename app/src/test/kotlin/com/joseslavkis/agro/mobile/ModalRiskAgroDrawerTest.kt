package com.joseslavkis.agro.mobile

import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.joseslavkis.agro.mobile.core.designsystem.AgroTheme
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModalRiskAgroDrawerTest {
    @Test
    fun cachedVirtualBackgroundActionCannotActivateWhileDrawerIsOpen() {
        val drawer = Probe()
        val background = drawer.node("Contenido")
        assertTrue(drawer.perform(background.id, AccessibilityNodeInfo.ACTION_CLICK))
        assertEquals(1, drawer.contentClicks)
        drawer.open()
        drawer.frame(1500)
        assertTrue(drawer.node("Mis campos").boundsInRoot.width > 100f)
        val coveredClick = drawer.perform(background.id, AccessibilityNodeInfo.ACTION_CLICK)
        assertEquals(false to 1, coveredClick to drawer.contentClicks)
    }

    @Test
    fun focusedBackgroundCannotBeActivatedByHardwareEnterWhileDrawerIsOpen() {
        val drawer = Probe()
        assertTrue(drawer.focus.requestFocus())
        drawer.frame(32)
        assertEquals(true, drawer.node("Contenido").config.getOrNull(SemanticsProperties.Focused))
        drawer.enter()
        assertEquals(1, drawer.contentClicks, "focused content responds when closed")
        drawer.open()
        drawer.frame(1500)
        drawer.enter()
        assertEquals(1, drawer.contentClicks, "hardware Enter must not activate covered content")
        drawer.back()
        drawer.frame(1500)
        assertTrue(drawer.focus.requestFocus())
        drawer.enter()
        assertEquals(2, drawer.contentClicks, "content is available after dismissal")
    }

    @Test
    fun fixedButtonReversesTwiceAndNavigationRemainsAvailable() {
        val drawer = Probe()
        val center = drawer.menu("Abrir menú").boundsInRoot.center
        drawer.tap(center.x, center.y)
        drawer.frame(32)
        assertEquals(center, drawer.menu("Cerrar menú").boundsInRoot.center)
        drawer.tap(center.x, center.y)
        drawer.frame(32)
        assertEquals(center, drawer.menu("Abrir menú").boundsInRoot.center)
        drawer.tap(center.x, center.y)
        drawer.frame(1500)
        assertEquals(center, drawer.menu("Cerrar menú").boundsInRoot.center)
        val fields = drawer.node("Mis campos").boundsInRoot.center
        drawer.tap(fields.x, fields.y)
        drawer.frame(1500)
        assertEquals(listOf(AgroDestination.Fields), drawer.selections)
        assertEquals(center, drawer.menu("Abrir menú").boundsInRoot.center)
        drawer.tap(850f, 400f)
        assertEquals(1, drawer.contentClicks)
    }
}

private class Probe {
    var contentClicks = 0
    var underlyingBacks = 0
    val selections = mutableListOf<AgroDestination>()
    val focus = FocusRequester()
    private val route = mutableStateOf(AgroDestination.Inicio.route)
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private val view: View
    private val root: RootForTest

    init {
        Settings.Global.putFloat(activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        activity.onBackPressedDispatcher.addCallback(
            activity,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    underlyingBacks++
                }
            },
        )
        activity.setContent {
            AgroTheme {
                AgroDrawer(route.value, onSelect = {
                    selections += it
                    route.value = it.route
                }) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().focusRequester(focus).clickable { contentClicks++ }) {
                            Text("Contenido")
                        }
                        AgroDrawerPageMenuControl()
                    }
                }
            }
        }
        shadowOf(activity.mainLooper).idle()
        view = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        layout()
        root = requireNotNull(findRoot(view))
        frame(32)
    }

    fun open() {
        val center = menu("Abrir menú").boundsInRoot.center
        tap(center.x, center.y)
    }

    fun back() = activity.onBackPressedDispatcher.onBackPressed()

    fun enter() {
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            (root as View).dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_ENTER))
        }
        frame(0)
    }

    fun perform(
        id: Int,
        action: Int,
    ): Boolean = checkNotNull((root as View).accessibilityNodeProvider).performAction(id, action, null)

    fun menu(label: String): SemanticsNode =
        nodes().single {
            label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        }

    fun node(text: String): SemanticsNode =
        assertNotNull(
            nodes().firstOrNull { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { line -> line.text == text } == true &&
                    node.config.getOrNull(SemanticsActions.OnClick) != null
            },
            text,
        )

    fun tap(
        x: Float,
        y: Float,
    ) {
        val now = android.os.SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, now, action, x, y, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        frame(0)
    }

    fun frame(ms: Long) {
        Snapshot.sendApplyNotifications()
        shadowOf(activity.mainLooper).idleFor(Duration.ofMillis(ms))
        layout()
        root.measureAndLayoutForTest()
        Snapshot.sendApplyNotifications()
        shadowOf(activity.mainLooper).idle()
    }

    private fun layout() {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 1080, 1000)
    }

    private fun nodes(): Sequence<SemanticsNode> =
        sequence {
            suspend fun SequenceScope<SemanticsNode>.visit(node: SemanticsNode) {
                yield(node)
                node.children.forEach { visit(it) }
            }
            visit(root.semanticsOwner.rootSemanticsNode)
        }

    private fun findRoot(view: View): RootForTest? =
        when (view) {
            is RootForTest -> view
            is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findRoot(view.getChildAt(it)) }
            else -> null
        }
}
