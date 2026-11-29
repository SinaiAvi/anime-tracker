package com.example.animetracker.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import com.example.BuildConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Android TV / Google TV: remote control, no touch, no camera, usually no browser. */
object Tv {
    @Volatile private var cached: Boolean? = null

    /** True on a TV. Debug builds: `adb shell setprop debug.animetracker.tv 1` makes any device act as one. */
    fun isTv(context: Context): Boolean = cached ?: run {
        val ui = context.getSystemService(android.app.UiModeManager::class.java)?.currentModeType ==
            Configuration.UI_MODE_TYPE_TELEVISION
        val forced = BuildConfig.DEBUG && runCatching {
            Runtime.getRuntime().exec(arrayOf("getprop", "debug.animetracker.tv")).inputStream
                .bufferedReader().readText().trim() == "1"
        }.getOrDefault(false)
        (ui || forced).also { cached = it }
    }
}

/** A text field's TV behaviour: [readOnly] until OK is pressed on it (then the keyboard opens), [modifier] for it. */
class TvField(val readOnly: Boolean, val modifier: Modifier)

/**
 * For every text field. The remote can leave it: Up / Down move to the next control (Compose text fields keep the
 * arrow keys, so the remote would be stuck in the search box). On a TV the keyboard opens only when you press OK
 * on the field - passing over it with the remote doesn't pop it up (the field is read-only until then).
 */
@androidx.compose.runtime.Composable
fun rememberTvField(): TvField {
    val tv = Tv.isTv(androidx.compose.ui.platform.LocalContext.current)
    val focus = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var editing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val m = Modifier
        .onFocusChanged { if (!it.hasFocus) editing = false }
        .onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
                Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter ->
                    if (tv && !editing) {
                        editing = true
                        scope.launch { delay(80); keyboard?.show() }
                        true
                    } else false
                else -> false
            }
        }
    return TvField(readOnly = tv && !editing, modifier = m)
}
