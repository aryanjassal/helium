package com.elementite.helium

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.elementite.helium.ui.HeliumApp
import com.elementite.helium.ui.theme.HeliumTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as HeliumApplication
        setContent {
            HeliumTheme {
                HeliumApp(
                    bookRepository = app.bookRepository,
                    importQueue = app.importQueue
                )
            }
        }
    }
}
