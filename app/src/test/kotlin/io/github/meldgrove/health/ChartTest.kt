package io.github.meldgrove.health

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ChartTest {
    private val touch: Touch = mutableStateOf(null)
    private lateinit var view: View

    /** A chart at the top of a page that is longer than the screen. */
    @Before
    fun show() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Chart("", 200.dp, touch, axis = 0.dp) {}
                if (touch.value != null) Chosen("Chosen", touch, Modifier.fillMaxWidth())
                Spacer(Modifier.height(3000.dp))
            }
        }
        view = activity.window.decorView
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))

    /** The finger goes along [places], as parts of the width and of the height of the chart. */
    private fun finger(vararg places: Pair<Float, Float>) {
        val start = SystemClock.uptimeMillis()
        val height = 200 * view.resources.displayMetrics.density
        fun send(action: Int, at: Pair<Float, Float>) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, at.first * view.width, at.second * height, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
            idle()
        }
        send(MotionEvent.ACTION_DOWN, places.first())
        for (it in places.drop(1)) send(MotionEvent.ACTION_MOVE, it)
        send(MotionEvent.ACTION_UP, places.last())
    }

    private fun assertChosen(x: Float) = assertEquals(x, touch.value!!.x, .01f)

    @Test
    fun `a tap chooses a place, which stays until the next one`() {
        finger(.25f to .5f)
        assertChosen(.25f)
        finger(.75f to .5f)
        assertChosen(.75f)
    }

    @Test
    fun `a tap on what is chosen lets go of it`() {
        finger(.25f to .5f)
        finger(.5f to 1.04f)
        assertNull(touch.value)
    }

    @Test
    fun `dragging sideways chooses where the finger was last`() {
        finger(.2f to .5f, .4f to .5f, .6f to .5f)
        assertChosen(.6f)
    }

    @Test
    fun `scrolling the page chooses nothing`() {
        finger(.5f to .9f, .5f to .6f, .5f to .2f)
        assertNull(touch.value)
    }

    @Test
    fun `scrolling the page keeps what was chosen`() {
        touch.value = Offset(.3f, .5f)
        finger(.5f to .9f, .5f to .6f, .5f to .2f)
        assertChosen(.3f)
    }

    @Test
    fun `a slanted swipe that goes more up than sideways scrolls too`() {
        finger(.5f to .9f, .6f to .6f, .7f to .3f, .8f to .1f)
        assertNull(touch.value)
    }
}
