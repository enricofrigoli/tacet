package app.tacet.chat.ui

import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest

/** While [isOn], asks the keyboard not to learn from anything typed in [content]. A keyboard can ignore that. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun IncognitoKeyboard(isOn: Boolean, content: @Composable () -> Unit) {
    val learnsNothing by rememberUpdatedState(isOn)
    InterceptPlatformTextInput(
        interceptor = { request, next ->
            val incognito = object : PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: EditorInfo): InputConnection {
                    val connection = request.createInputConnection(outAttributes)
                    if (learnsNothing) {
                        outAttributes.imeOptions =
                            outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
                    return connection
                }
            }
            next.startInputMethod(incognito)
        },
        content = content,
    )
}
