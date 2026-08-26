package com.elementite.helium.ui.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.progressSemantics
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.elementite.helium.data.reader.EpubReaderEngine
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

@Composable
fun ReaderScreen(
    uiState: ReaderUiState,
    onBack: () -> Unit,
    onReady: () -> Unit,
    onRelocated: (String, Double) -> Unit,
    onError: (String) -> Unit,
    onVolumeHandlerChange: (((Boolean) -> Unit)?) -> Unit,
    modifier: Modifier = Modifier
) {
    val book = uiState.book
    if (book == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(uiState.error ?: "Loading book…")
        }
        return
    }

    val context = LocalContext.current
    val backgroundColor = MaterialTheme.colorScheme.background.toCssHex()
    val foregroundColor = MaterialTheme.colorScheme.onBackground.toCssHex()
    val accentColor = MaterialTheme.colorScheme.primary.toCssHex()
    var rendererReady by remember(book.id, backgroundColor, foregroundColor, accentColor) {
        mutableStateOf(false)
    }
    var controlsVisible by remember(book.id) { mutableStateOf(false) }
    BackHandler {
        if (controlsVisible) controlsVisible = false else onBack()
    }
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowInsetsControllerCompat(it, view) }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    androidx.compose.runtime.LaunchedEffect(view, controlsVisible) {
        val window = view.context.findActivity()?.window ?: return@LaunchedEffect
        val controller = WindowInsetsControllerCompat(window, view)
        if (controlsVisible) controller.show(WindowInsetsCompat.Type.systemBars())
        else controller.hide(WindowInsetsCompat.Type.systemBars())
    }
    val engine = remember(book.id, backgroundColor, foregroundColor, accentColor) {
        EpubReaderEngine(
            context = context,
            sourceUri = Uri.parse(book.sourceUri),
            locator = book.locator,
            backgroundColor = backgroundColor,
            foregroundColor = foregroundColor,
            accentColor = accentColor,
            listener = object : EpubReaderEngine.Listener {
                override fun onReady() {
                    rendererReady = true
                    onReady()
                }
                override fun onRelocated(locator: String, progress: Double) =
                    onRelocated(locator, progress)
                override fun onToggleControls() {
                    controlsVisible = !controlsVisible
                }
                override fun onError(message: String) = onError(message)
            }
        )
    }
    DisposableEffect(engine) {
        onVolumeHandlerChange { forward -> if (forward) engine.next() else engine.previous() }
        onDispose {
            onVolumeHandlerChange(null)
            engine.destroy()
        }
    }

    val cover = remember(book.coverFileName) {
        book.coverFileName?.let { name ->
            BitmapFactory.decodeFile(context.filesDir.resolve("covers").resolve(name).absolutePath)
                ?.asImageBitmap()
        }
    }

    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AndroidView(
            factory = { engine.webView },
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.displayCutout)
                .onSizeChanged { size ->
                    if (size.width > 0 && size.height > 0) engine.resize()
                }
        )

        AnimatedVisibility(
            visible = !rendererReady,
            modifier = Modifier.fillMaxSize(),
            enter = EnterTransition.None,
            exit = slideOutHorizontally(
                targetOffsetX = { -it },
                animationSpec = tween(durationMillis = 320)
            )
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (cover != null) {
                    Image(
                        bitmap = cover,
                        contentDescription = "Cover of ${book.title}",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }
                if (!rendererReady) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.30f))
                    )
                }
            }
        }

        if (!rendererReady && uiState.error == null) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = MaterialTheme.colorScheme.onPrimary
            )
        }

        uiState.error?.let { message ->
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.large
            ) {
                Text(message, modifier = Modifier.padding(20.dp))
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            modifier = Modifier.fillMaxSize(),
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180))
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.16f))
                    .clickable { controlsVisible = false }
            )
        }

        AnimatedVisibility(
            visible = controlsVisible,
            modifier = Modifier.align(Alignment.TopCenter),
            enter = slideInVertically(tween(240)) { -it },
            exit = slideOutVertically(tween(220)) { -it }
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { controlsVisible = false },
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text(book.title, style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = {}) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More options")
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = controlsVisible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(240)) { it },
            exit = slideOutVertically(tween(220)) { it }
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().clickable { controlsVisible = false },
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 4.dp
            ) {
                Column(
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 20.dp, vertical = 16.dp)
                ) {
                    LinearProgressIndicator(
                        progress = { uiState.progress.toFloat() },
                        modifier = Modifier.fillMaxWidth().progressSemantics(uiState.progress.toFloat())
                    )
                }
            }
        }
    }
}

private fun Color.toCssHex(): String = String.format("#%06X", toArgb() and 0xFFFFFF)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
