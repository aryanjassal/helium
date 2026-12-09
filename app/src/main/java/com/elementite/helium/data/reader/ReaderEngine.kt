package com.elementite.helium.data.reader

import android.view.View

interface ReaderEngineListener {
    fun onPagination(current: Int, total: Int)
    fun onReady()
    fun onRelocated(locator: String, progress: Double)
    fun onToggleControls()
    fun onError(message: String)
}

interface ReaderEngine {
    val view: View
    fun setVolumeDirection(forward: Boolean?)
    fun setOverview(visible: Boolean)
    fun setPageAnimation(animation: String)
    fun setReadingStyle(json: String)
    fun scrubPage(page: Float, finished: Boolean)
    fun seekPage(page: Int)
    fun next()
    fun previous()
    fun resize()
    fun destroy()
}
