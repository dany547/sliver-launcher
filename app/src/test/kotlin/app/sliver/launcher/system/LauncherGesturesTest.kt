package app.sliver.launcher.system

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import app.sliver.core.gesture.Action
import app.sliver.core.gesture.Binding
import app.sliver.core.gesture.Gesture
import app.sliver.core.gesture.Trigger
import app.sliver.core.gesture.Zone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class LauncherGesturesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val listState = LazyListState()
    private val actions = mutableListOf<Action>()
    private var clicks = 0

    @Test fun horizontalSwipeWithVerticalDriftIsNotStolenByList() {
        showList()
        compose.onNodeWithTag("list").performTouchInput {
            val start = Offset(width * .75f, center.y)
            down(start)
            moveTo(start + Offset(-40f, 4f)) // claim horizontal before crossing vertical slop
            moveTo(start + Offset(-100f, -55f))
            moveTo(start + Offset(-200f, -65f))
            up()
        }
        compose.runOnIdle {
            assertEquals(listOf(Action.OpenSettings), actions)
            assertListDidNotScroll()
        }
    }

    @Test fun verticalDragScrollsAndFiresNothingWhenVerticalSwipesAreDisabled() {
        showList()
        compose.onNodeWithTag("list").performTouchInput { swipeUp() }
        compose.runOnIdle {
            assertTrue(listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)
            assertTrue(actions.isEmpty())
        }
    }

    @Test fun twoFingerSwipeWorksOverList() {
        showList()
        compose.onNodeWithTag("list").performTouchInput {
            val first = Offset(width * .75f, center.y)
            val second = first + Offset(0f, 45f)
            down(0, first)
            down(1, second)
            for (delta in listOf(Offset(-40f, 4f), Offset(-100f, -55f), Offset(-200f, -65f))) {
                updatePointerTo(0, first + delta)
                updatePointerTo(1, second + delta)
                move()
            }
            up(0)
            up(1)
        }
        compose.runOnIdle {
            assertEquals(listOf(Action.OpenSearch), actions)
            assertListDidNotScroll()
        }
    }

    @Test fun clickableChildWinsAgainstParentTapBinding() {
        showList()
        compose.onNodeWithTag("clickable-row").performTouchInput { click() }
        compose.runOnIdle {
            assertEquals(1, clicks)
            assertTrue(actions.isEmpty())
        }
    }

    private fun showList() {
        compose.setContent {
            Box(
                Modifier.fillMaxSize().launcherGestures(
                    bindings = listOf(
                        Binding(Trigger(Zone.DRAWER, Gesture.SWIPE_LEFT), Action.OpenSettings),
                        Binding(Trigger(Zone.DRAWER, Gesture.SWIPE_UP), Action.OpenDrawer),
                        Binding(Trigger(Zone.DRAWER, Gesture.TWO_FINGER_LEFT), Action.OpenSearch),
                        Binding(Trigger(Zone.DRAWER, Gesture.TAP), Action.OpenClockApp),
                    ),
                    enabled = setOf(Gesture.SWIPE_LEFT, Gesture.TWO_FINGER_LEFT, Gesture.TAP),
                    zoneAt = { Zone.DRAWER },
                    onAction = { actions.add(it) },
                ),
            ) {
                LazyColumn(Modifier.fillMaxSize().testTag("list"), state = listState) {
                    items(100) { index ->
                        val row = Modifier.fillMaxWidth().height(56.dp)
                        Box(if (index == 0) row.testTag("clickable-row").clickable { clicks++ } else row)
                    }
                }
            }
        }
    }

    private fun assertListDidNotScroll() {
        assertEquals(0, listState.firstVisibleItemIndex)
        assertEquals(0, listState.firstVisibleItemScrollOffset)
    }
}
