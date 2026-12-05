package app.yuji.atlas.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class UiSmokeTest {
    @Test
    fun canRenderAndTypeChinese() = runComposeUiTest {
        setContent {
            Text("禹迹")
        }
        onNodeWithText("禹迹").assertExists()
    }

    @Test
    fun textFieldAcceptsChineseInput() = runComposeUiTest {
        setContent {
            var v by remember { mutableStateOf("") }
            OutlinedTextField(value = v, onValueChange = { v = it })
        }
        onNodeWithText("").performTextInput("长安")
        onNodeWithText("长安").assertExists()
    }
}
