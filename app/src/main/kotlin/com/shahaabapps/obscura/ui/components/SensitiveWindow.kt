package com.shahaabapps.obscura.ui.components

import android.os.Build
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Marks the window this is placed in as holding sensitive data, so that only genuine assistive
 * tools can read it.
 *
 * The main window is marked when the app starts, but a sheet or a dialog is a window of its own
 * and does not inherit it — and those are where file names are shown: the clip a GIF is being
 * made from, the file a confirmation is about to shred. Put this at the top of any sheet or
 * dialog that shows something out of the vault.
 */
@Composable
fun SensitiveWindow() {
    val view = LocalView.current
    DisposableEffect(view) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            view.rootView.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
        }
        onDispose { }
    }
}

/**
 * Keeps [content] readable only by genuine assistive tools (TalkBack, Switch Access) on a screen
 * that is otherwise open to every accessibility service, such as a parental control app.
 *
 * Android marks sensitivity per view, so the content gets a view of its own. Used for the PIN
 * pad and the secret fields on the lock screen: a service that may watch the lock screen must
 * still never see which keys are pressed or what is typed.
 */
@Composable
fun SensitiveRegion(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val parent = rememberCompositionContext()
    val current by rememberUpdatedState(content)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            ComposeView(context).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
                }
                setParentCompositionContext(parent)
                setContent { current() }
            }
        },
    )
}
