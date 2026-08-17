package com.elementite.helium.data.importer

import java.io.FileNotFoundException

internal const val MAX_RENDERER_RETRIES = 2

internal fun importErrorCode(error: Exception): EpubErrorCode =
    (error as? EpubEngineException)?.code
        ?: if (error is SecurityException || error is FileNotFoundException) {
            EpubErrorCode.SOURCE_UNAVAILABLE
        } else {
            EpubErrorCode.RENDERER_ERROR
        }

internal fun isRestartableRendererError(error: Exception): Boolean =
    error is EpubEngineException &&
        (error.code == EpubErrorCode.RENDERER_CRASHED ||
            error.code == EpubErrorCode.PAGE_LOAD_FAILED)

internal fun importErrorMessage(code: EpubErrorCode): String = when (code) {
    EpubErrorCode.INVALID_EPUB -> "This file is not a valid EPUB."
    EpubErrorCode.SOURCE_UNAVAILABLE -> "The selected EPUB is no longer accessible."
    EpubErrorCode.COVER_INVALID -> "The EPUB cover could not be read."
    EpubErrorCode.PAGE_LOAD_FAILED -> "The EPUB parser could not start."
    EpubErrorCode.RENDERER_CRASHED -> "The EPUB parser stopped unexpectedly."
    EpubErrorCode.RENDERER_ERROR -> "The EPUB could not be imported."
}
