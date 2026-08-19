package com.elementite.helium

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.elementite.helium.ui.HeliumApp
import com.elementite.helium.ui.theme.HeliumTheme

class MainActivity : ComponentActivity() {
    private var volumeHandler: ((Boolean) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as HeliumApplication
        setContent {
            HeliumTheme {
                HeliumApp(
                    bookRepository = app.bookRepository,
                    importQueue = app.importQueue,
                    onVolumeHandlerChange = { volumeHandler = it }
                )
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handler = volumeHandler ?: return super.dispatchKeyEvent(event)
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN
        ) return super.dispatchKeyEvent(event)

        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            handler(event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        }
        return true
    }
}
