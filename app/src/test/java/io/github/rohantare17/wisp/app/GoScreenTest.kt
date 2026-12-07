package io.github.rohantare17.wisp.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.rohantare17.wisp.PlaceFinder
import io.github.rohantare17.wisp.app.ui.go.CHECK_STEPS
import io.github.rohantare17.wisp.app.ui.go.CheckStep
import io.github.rohantare17.wisp.app.ui.go.GoActions
import io.github.rohantare17.wisp.app.ui.go.GoContent
import io.github.rohantare17.wisp.app.ui.go.GoUiState
import io.github.rohantare17.wisp.app.ui.go.StepState
import io.github.rohantare17.wisp.app.ui.theme.WispTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Does nothing: for screens shown without a ViewModel. */
object NoGoActions : GoActions {
    override fun query(q: String) {}
    override fun search() {}
    override fun choose(c: PlaceFinder.Candidate) {}
    override fun dismissChoices() {}
    override fun hours(h: Double) {}
    override fun start(millis: Long?) {}
    override fun battery(pct: Int) {}
    override fun balance(v: Float) {}
    override fun freeOnly(v: Boolean) {}
}

class Recorder : GoActions by NoGoActions {
    val log = ArrayList<String>()
    override fun query(q: String) { log.add("query:$q") }
    override fun search() { log.add("search") }
    override fun choose(c: PlaceFinder.Candidate) { log.add("choose:${c.label}") }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GoScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun typing_and_search_reach_the_viewmodel() {
        val r = Recorder()
        rule.setContent { WispTheme { GoContent(GoUiState(), r) } }
        rule.onNodeWithTag("go_query").performTextInput("De Burger")
        rule.onNodeWithTag("go_search").performClick()
        assertTrue("typed text reported", "query:De Burger" in r.log)
        assertEquals("search", r.log.last())
    }

    @Test fun checklist_shows_while_busy() {
        val steps = CHECK_STEPS.mapIndexed { i, (ic, l) -> CheckStep(ic, l, if (i == 0) StepState.DONE else StepState.ACTIVE, if (i == 0) "Eindhoven" else "") }
        rule.setContent { WispTheme { GoContent(GoUiState(busy = true, steps = steps), NoGoActions) } }
        rule.onNodeWithTag("go_checklist").assertIsDisplayed()
        rule.onNodeWithText("Street parking zones (RDW)").assertIsDisplayed()
        rule.onNodeWithText("Eindhoven").assertIsDisplayed()
    }

    @Test fun which_one_lets_you_pick() {
        val a = PlaceFinder.Candidate("Five Guys, Eindhoven", 51.44, 5.47, "restaurant", "t", 1.0, 1.0)
        val b = a.copy(label = "Five Guys, Utrecht")
        val r = Recorder()
        rule.setContent { WispTheme { GoContent(GoUiState(choices = listOf(a, b)), r) } }
        rule.onNodeWithText("Which one?").assertIsDisplayed()
        rule.onAllNodesWithTag("choice")[1].performClick()
        assertEquals(listOf("choose:Five Guys, Utrecht"), r.log)
    }
}
