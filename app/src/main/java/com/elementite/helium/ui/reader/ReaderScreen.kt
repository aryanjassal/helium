package com.elementite.helium.ui.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import com.elementite.helium.data.reader.EpubReaderEngine
import com.elementite.helium.data.reader.BitmapReaderEngine
import com.elementite.helium.data.reader.ReaderEngine
import com.elementite.helium.data.reader.ReaderEngineListener
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.net.toUri
import androidx.core.graphics.toColorInt
import com.elementite.helium.model.ReadingSettings
import com.elementite.helium.R
import com.elementite.helium.ui.components.CoverLoadState
import com.elementite.helium.ui.components.rememberBookCover

@Composable
fun ReaderScreen(
    uiState: ReaderUiState,
    onBack: () -> Unit,
    onReady: () -> Unit,
    onSettingsChange: (ReadingSettings) -> Unit,
    onRelocated: (String, Double) -> Unit,
    onError: (String) -> Unit,
    onVolumeHandlerChange: (((Boolean?) -> Unit)?) -> Unit,
    modifier: Modifier = Modifier
) {
    val book = uiState.book
    val settings = uiState.settings
    if (book == null || settings == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                when {
                    uiState.isBookMissing -> stringResource(R.string.book_missing)
                    uiState.settingsError != null -> uiState.settingsError
                    uiState.error != null -> uiState.error
                    else -> stringResource(R.string.loading_book)
                }
            )
        }
        return
    }

    val context = LocalContext.current
    var settingsVisible by remember(book.id) { mutableStateOf(false) }
    var currentPage by remember(book.id) { mutableStateOf(0) }
    var totalPages by remember(book.id) { mutableStateOf(0) }
    val initialTheme = remember(book.id) { settings.theme }
    val backgroundColor = initialTheme.background
    val foregroundColor = initialTheme.foreground
    val accentColor = MaterialTheme.colorScheme.primary.toCssHex()
    val overviewBackgroundColor = MaterialTheme.colorScheme.background.toArgb()
    var rendererReady by remember(book.id, backgroundColor, foregroundColor, accentColor, overviewBackgroundColor) {
        mutableStateOf(false)
    }
    var controlsVisible by remember(book.id) { mutableStateOf(false) }
    BackHandler {
        if (settingsVisible) settingsVisible = false
        else if (controlsVisible) controlsVisible = false else onBack()
    }
    val view = LocalView.current
    DisposableEffect(view) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowInsetsControllerCompat(it, view) }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val contrastEnforced = if (android.os.Build.VERSION.SDK_INT >= 29) window?.isNavigationBarContrastEnforced else null
        if (android.os.Build.VERSION.SDK_INT >= 29) window?.isNavigationBarContrastEnforced = false
        onDispose {
            if (android.os.Build.VERSION.SDK_INT >= 29 && contrastEnforced != null) {
                window?.isNavigationBarContrastEnforced = contrastEnforced
            }
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    androidx.compose.runtime.LaunchedEffect(view, controlsVisible) {
        val window = view.context.findActivity()?.window ?: return@LaunchedEffect
        val controller = WindowInsetsControllerCompat(window, view)
        if (controlsVisible) controller.show(WindowInsetsCompat.Type.systemBars())
        else controller.hide(WindowInsetsCompat.Type.systemBars())
    }
    val engine = remember(book.id, backgroundColor, foregroundColor, accentColor) {
        val listener = object : ReaderEngineListener {
            override fun onPagination(current: Int, total: Int) {
                currentPage = current
                totalPages = total
            }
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
        val create: (ReaderEngineListener) -> ReaderEngine = { engineListener ->
            val common = ReaderEngineArguments(
                context = context,
                sourceUri = book.sourceUri,
                contentHash = book.contentHash,
                locator = book.locator,
                initialProgress = book.progress,
                backgroundColor = backgroundColor,
                foregroundColor = foregroundColor,
                accentColor = accentColor,
                overviewBackgroundColor = overviewBackgroundColor,
                initialStyle = settings.rendererJson()
            )
            if (USE_BITMAP_READER) common.createBitmap(engineListener)
            else common.createLegacy(engineListener)
        }
        create(listener)
    }
    DisposableEffect(engine) {
        onVolumeHandlerChange(engine::setVolumeDirection)
        onDispose {
            onVolumeHandlerChange(null)
            engine.destroy()
        }
    }

    androidx.compose.runtime.LaunchedEffect(engine, rendererReady, controlsVisible) {
        if (rendererReady) engine.setOverview(controlsVisible)
    }
    val styleJson = settings.rendererJson()
    androidx.compose.runtime.LaunchedEffect(engine, rendererReady, styleJson) {
        if (rendererReady) engine.setReadingStyle(styleJson)
    }
    androidx.compose.runtime.LaunchedEffect(engine, rendererReady, settings.pageAnimation) {
        if (rendererReady) engine.setPageAnimation(settings.pageAnimation.name.lowercase())
    }
    DisposableEffect(view, settings.brightness) {
        val window = view.context.findActivity()?.window
        val original = window?.attributes?.screenBrightness
        if (window != null) {
            window.attributes = window.attributes.apply { screenBrightness = settings.brightness ?: -1f }
        }
        onDispose {
            if (window != null && original != null) {
                window.attributes = window.attributes.apply { screenBrightness = original }
            }
        }
    }

    val cover = rememberBookCover(book)

    val readerSurroundColor = if (controlsVisible) {
        MaterialTheme.colorScheme.background
    } else {
        Color(settings.theme.background.toColorInt())
    }
    Box(modifier = modifier.fillMaxSize().background(readerSurroundColor)) {
        AndroidView(
            factory = { engine.view },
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
                if (cover is CoverLoadState.Loaded) {
                    androidx.compose.foundation.Image(
                        bitmap = cover.bitmap,
                        contentDescription = stringResource(R.string.cover_of, book.title),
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

        (uiState.error ?: uiState.settingsError)?.let { message ->
            Surface(
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.large
            ) {
                Text(message, modifier = Modifier.padding(20.dp))
            }
        }

        ReaderControls(
            visible = controlsVisible,
            currentPage = currentPage,
            totalPages = totalPages,
            onBack = onBack,
            onSettings = { settingsVisible = true },
            onSeek = engine::seekPage,
            onScrub = engine::scrubPage
        )
        if (settingsVisible) {
            ReaderSettingsSheet(settings, onChange = onSettingsChange, onDismiss = { settingsVisible = false })
        }
    }
}

private fun Color.toCssHex(): String = String.format("#%06X", toArgb() and 0xFFFFFF)

private const val USE_BITMAP_READER = true

private data class ReaderEngineArguments(
    val context: Context,
    val sourceUri: String,
    val contentHash: String,
    val locator: String?,
    val initialProgress: Double,
    val backgroundColor: String,
    val foregroundColor: String,
    val accentColor: String,
    val overviewBackgroundColor: Int,
    val initialStyle: String
) {
    fun createBitmap(listener: ReaderEngineListener): ReaderEngine = BitmapReaderEngine(
        context, sourceUri.toUri(), contentHash, locator, initialProgress, backgroundColor,
        foregroundColor, accentColor, overviewBackgroundColor, initialStyle, listener
    )

    fun createLegacy(listener: ReaderEngineListener): ReaderEngine = EpubReaderEngine(
        context, sourceUri.toUri(), contentHash, locator, initialProgress, backgroundColor,
        foregroundColor, accentColor, initialStyle, listener
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
