package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

/** The entity picker across one Activity recreation; the Library ViewModel lives outside the Activity. */
class EntityPickerRecreationTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test fun pickerOpenAcrossRecreationKeepsDrafts() = withEntityPickerLibrary(composeRule) { library, detailId ->
        val picker = EntityPickerDriver(composeRule)
        val model = library.viewModel()
        fun render() = composeRule.activityRule.scenario.onActivity { activity ->
            activity.setContent { EntityPickerDetailContent(detailId, model) }
        }
        render()
        picker.addDrafts()
        picker.open()

        composeRule.activityRule.scenario.recreate()
        render()
        picker.awaitOpen()
        picker.awaitSelected(2)

        picker.pressSystemBack()
        picker.assertClosedWithDrafts()
    }
}
