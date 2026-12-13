package com.elementite.helium

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.elementite.helium.ui.HeliumApp
import com.elementite.helium.ui.theme.HeliumTheme

class MainActivity : ComponentActivity() {
    private var volumeHandler: ((Boolean?) -> Unit)? = null

    private val heldVolumeKeys = linkedSetOf<Int>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as HeliumApplication
        setContent {
            HeliumTheme {
                HeliumApp(
                    bookRepository = app.bookRepository,
                    userPreferencesRepository = app.userPreferencesRepository,
                    importQueue = app.importQueue,
                    onVolumeHandlerChange = {
                        volumeHandler?.invoke(null)
                        heldVolumeKeys.clear()
                        volumeHandler = it
                    }
                )
            }
        }
    }

    // ComponentActivity's override is the correct activity-level interception point
    // for held hardware volume keys despite the androidx restricted-api annotation.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handler = volumeHandler
        if (handler != null && isVolumeKey(event.keyCode)) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                    heldVolumeKeys.remove(event.keyCode)
                    heldVolumeKeys.add(event.keyCode)
                    handler(heldVolumeKeys.last() == KeyEvent.KEYCODE_VOLUME_DOWN)
                }
                KeyEvent.ACTION_UP -> {
                    heldVolumeKeys.remove(event.keyCode)
                    handler(heldVolumeKeys.lastOrNull()?.let { it == KeyEvent.KEYCODE_VOLUME_DOWN })
                }
            }
            // Consume the entire press, including repeats and release, while reading.
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) clearHeldVolumeKeys()
    }

    override fun onPause() {
        clearHeldVolumeKeys()
        super.onPause()
    }

    private fun clearHeldVolumeKeys() {
        heldVolumeKeys.clear()
        volumeHandler?.invoke(null)
    }

    private fun isVolumeKey(keyCode: Int): Boolean =
        keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
}
