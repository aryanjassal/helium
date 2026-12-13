package com.elementite.helium.data.reader.curl

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.view.Display
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import com.elementite.helium.R

/** Persistent, content-agnostic GPU surface for a Google Books style page turn. */
class PageCurlView @JvmOverloads constructor(
    context: Context,
    onMissedFrames: (frameNanos: Long, missedFrames: Int) -> Unit = { _, _ -> },
) : GLSurfaceView(context) {
    private val frameBudgetNanos = (
        1_000_000_000.0 /
            ((context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
                ?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f)
        ).toLong()
    private val pageRenderer = PageCurlRenderer(
        spinner = BitmapFactory.decodeResource(resources, R.drawable.progress_72),
        dispatchFrameCallback = { callback -> post { postOnAnimation(callback) } },
        requestFrame = ::requestRender,
        frameBudgetNanos = frameBudgetNanos,
        onMissedFrames = onMissedFrames,
    )
    private var turnId = 0L
    private var progress = 0f

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setZOrderOnTop(true)
        setRenderer(pageRenderer)
        renderMode = RENDERMODE_WHEN_DIRTY
        // Keep the compositor surface alive. Recreating a translucent SurfaceView
        // during every turn can expose partially swapped WebView/GL buffers.
        isClickable = false
        visibility = VISIBLE
    }

    fun begin(
        source: Bitmap,
        destination: Bitmap,
        forward: Boolean,
        sourceLoading: Boolean = false,
        destinationLoading: Boolean = false,
    ): Boolean {
        if (source.isRecycled || destination.isRecycled) return false
        turnId += 1
        progress = 0f
        pageRenderer.setPages(source, destination, forward, sourceLoading, destinationLoading)
        requestRender()
        return true
    }

    fun setTurnProgress(value: Float) {
        progress = value.coerceIn(0f, 1f)
        pageRenderer.progress = progress
        requestRender()
    }

    fun replaceDestination(destination: Bitmap, loading: Boolean = false) {
        if (destination.isRecycled) return
        pageRenderer.replaceDestination(destination, loading)
        requestRender()
    }

    fun settle(commit: Boolean, velocityX: Float, finished: (Boolean) -> Unit) {
        val target = if (commit) 1f else 0f
        val distance = abs(target - progress)
        val duration = (90 + distance * 160 - min(abs(velocityX) * 35, 70f)).toLong().coerceAtLeast(80)
        val settlingTurn = turnId
        pageRenderer.settle(progress, target, duration) finish@{
            // The GL thread may have posted this callback before hide() or a new turn.
            if (turnId != settlingTurn) return@finish
            progress = target
            finished(commit)
        }
        requestRender()
    }

    fun hide() {
        turnId += 1
        pageRenderer.clearPages()
        requestRender()
    }

    fun dispose() {
        hide()
        onPause()
    }
}

private class PageCurlRenderer(
    private val spinner: Bitmap,
    private val dispatchFrameCallback: (() -> Unit) -> Unit,
    private val requestFrame: () -> Unit,
    private val frameBudgetNanos: Long,
    private val onMissedFrames: (frameNanos: Long, missedFrames: Int) -> Unit,
) : GLSurfaceView.Renderer {
    @Volatile var progress = 0f
    private var pendingSource: Bitmap? = null
    private var pendingDestination: Bitmap? = null
    private var forward = true
    private var sourceLoading = false
    private var destinationLoading = false
    private var settleStart = 0L
    private var settleDuration = 0L
    private var settleFrom = 0f
    private var settleTo = 0f
    private var settleCallback: (() -> Unit)? = null
    private var program = 0
    private val textures = IntArray(3)
    private var textureDirty = false
    @Volatile private var hasPages = false
    @Volatile private var nextFrameCallback: (() -> Unit)? = null
    private var lastFrameNanos = 0L
    private val projection = FloatArray(16)
    private var halfWidth = 1f
    private val vertices = FloatArray((SEGMENTS + 1) * 2 * 6)
    private val indices = ShortArray(SEGMENTS * 6)
    private val vertexBuffer: FloatBuffer = ByteBuffer.allocateDirect(vertices.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val indexBuffer: ShortBuffer = ByteBuffer.allocateDirect(indices.size * 2)
        .order(ByteOrder.nativeOrder()).asShortBuffer()

    init {
        for (segment in 0 until SEGMENTS) {
            val base = segment * 6
            val left = (segment * 2).toShort()
            val right = (segment * 2 + 2).toShort()
            indices[base] = left
            indices[base + 1] = (left + 1).toShort()
            indices[base + 2] = right
            indices[base + 3] = right
            indices[base + 4] = (left + 1).toShort()
            indices[base + 5] = (right + 1).toShort()
        }
        indexBuffer.put(indices).position(0)
    }

    @Synchronized fun setPages(
        source: Bitmap,
        destination: Bitmap,
        forward: Boolean,
        sourceLoading: Boolean,
        destinationLoading: Boolean,
    ) {
        pendingSource = source
        pendingDestination = destination
        this.forward = forward
        this.sourceLoading = sourceLoading
        this.destinationLoading = destinationLoading
        settleCallback = null
        progress = 0f
        textureDirty = true
        hasPages = true
    }

    @Synchronized fun clearPages() {
        pendingSource = null
        pendingDestination = null
        sourceLoading = false
        destinationLoading = false
        settleCallback = null
        nextFrameCallback = null
        hasPages = false
    }

    @Synchronized fun replaceDestination(destination: Bitmap, loading: Boolean) {
        pendingDestination = destination
        destinationLoading = loading
        textureDirty = true
    }

    @Synchronized fun settle(from: Float, to: Float, duration: Long, callback: () -> Unit) {
        settleFrom = from
        settleTo = to
        settleDuration = duration
        settleStart = SystemClock.uptimeMillis()
        settleCallback = callback
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        GLES20.glGenTextures(3, textures, 0)
        upload(textures[2], spinner)
        textureDirty = true
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        halfWidth = width.toFloat() / height
        val fieldOfView = if (width > height) 30f else 45f
        Matrix.perspectiveM(projection, 0, fieldOfView, halfWidth, 0.1f, 10f)
        // At this distance y=+-1 and x=+-aspect land exactly on the viewport
        // edges. A rounded constant visibly rescales the bitmap at handoff.
        val cameraDistance = 1f / tan(Math.toRadians(fieldOfView.toDouble() / 2.0)).toFloat()
        Matrix.translateM(projection, 0, 0f, 0f, -cameraDistance)
    }

    override fun onDrawFrame(gl: GL10?) {
        recordFrameTiming()
        updateSettlement()
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        uploadPendingTextures()
        if (hasPages && pendingSource != null && pendingDestination != null) {
            GLES20.glUseProgram(program)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uMatrix"), 1, false, projection, 0)
            // A previous-page turn unfolds the destination over the still-flat current page.
            // A forward turn curls the current page away to reveal the destination beneath it.
            // Draw the background at the exact WebView plane without depth writes.
            // Moving it backward to avoid z-fighting changes its projected size.
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            drawFlat(
                if (forward) textures[1] else textures[0],
                0f,
                1f,
                if (forward) destinationLoading else sourceLoading,
            )
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
            updateCurlMesh(progress, forward)
            drawMesh(
                if (forward) textures[0] else textures[1],
                if (forward) sourceLoading else destinationLoading,
            )
        }
        nextFrameCallback?.let { callback ->
            nextFrameCallback = null
            dispatchFrameCallback(callback)
        }
        if (settleCallback != null || sourceLoading || destinationLoading) requestFrame()
    }

    private fun recordFrameTiming() {
        val now = System.nanoTime()
        val elapsed = if (lastFrameNanos == 0L) 0L else now - lastFrameNanos
        lastFrameNanos = now
        if (!hasPages || elapsed <= frameBudgetNanos * 3 / 2) return
        val missed = (elapsed / frameBudgetNanos).toInt().coerceAtLeast(1) - 1
        if (missed > 0) onMissedFrames(elapsed, missed)
    }

    @Synchronized private fun updateSettlement() {
        val callback = settleCallback ?: return
        val elapsed = SystemClock.uptimeMillis() - settleStart
        val fraction = (elapsed.toFloat() / settleDuration.coerceAtLeast(1L)).coerceIn(0f, 1f)
        val eased = 1f - (1f - fraction) * (1f - fraction)
        progress = settleFrom + (settleTo - settleFrom) * eased
        if (fraction >= 1f) {
            settleCallback = null
            nextFrameCallback = callback
        }
    }

    @Synchronized private fun uploadPendingTextures() {
        if (!textureDirty) return
        val source = pendingSource ?: return
        val destination = pendingDestination ?: return
        upload(textures[0], source)
        upload(textures[1], destination)
        textureDirty = false
    }

    private fun upload(texture: Int, bitmap: Bitmap) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
    }

    private fun drawFlat(texture: Int, z: Float, shade: Float, loading: Boolean) {
        val flat = floatArrayOf(
            -halfWidth, -1f, z, 0f, 1f, shade,  -halfWidth, 1f, z, 0f, 0f, shade,
             halfWidth, -1f, z, 1f, 1f, shade,   halfWidth, 1f, z, 1f, 0f, shade,
        )
        vertexBuffer.clear(); vertexBuffer.put(flat).position(0)
        val flatIndices = shortArrayOf(0, 1, 2, 2, 1, 3)
        indexBuffer.clear(); indexBuffer.put(flatIndices).position(0)
        bind(texture, loading)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, 6, GLES20.GL_UNSIGNED_SHORT, indexBuffer)
        indexBuffer.clear(); indexBuffer.put(indices).position(0)
    }

    /** Moon-inspired quadratic strip deformation with arc-length-corrected texture U. */
    private fun updateCurlMesh(rawProgress: Float, forward: Boolean) {
        val progress = rawProgress.coerceIn(0f, 1f)
        // Moon's direction 1 evaluates t in [0,+1], while direction 2 evaluates
        // smooth(clamp(t,-1,0)+1): it begins folded at t=0 and unfolds at t=-1.
        val t = if (forward) progress * 1.2f else smooth(1f - progress)
        val positions = Array(SEGMENTS + 1) { FloatArray(2) }
        var totalLength = 0f
        val lengths = FloatArray(SEGMENTS + 1)
        val width = halfWidth * 2f
        val p0x = -halfWidth
        val p0z = 0f
        val p1x = halfWidth - width * t
        val p1z = 0.1f * t
        val q0x = Q0_X_SOURCE + (Q0_X_TARGET - Q0_X_SOURCE) * t
        val q0z = sqrt(max(t, 0f)) * width * 1.2f
        var q1x = Q1_X_SOURCE + (halfWidth - Q1_X_SOURCE) * t
        var q1z = if (t < 0.5f) {
            val root = sqrt(t * 2f) - 0.5f
            (root * root - 0.25f) * (Q1_Z_SOURCE / -0.25f)
        } else {
            val divisor = (0.25f - Q1_Z_SOURCE) / (Q1_Z_SOURCE + 0.05f)
            val value = t * 2f - 0.5f
            (value * value - divisor) * (Q1_Z_SOURCE / divisor)
        }
        q1x = min(q1x, p1x)
        if (t > 0.5f) q1z = min(q1z, p1z)
        for (column in 0..SEGMENTS) {
            val u = column.toFloat() / SEGMENTS
            val controlX = q0x + (q1x - q0x) * u
            val controlZ = q0z + (q1z - q0z) * u
            val inv = 1f - u
            // The three lerps are the same de Casteljau evaluation used by Moon+.
            val p0qx = p0x + (controlX - p0x) * u
            val p0qz = p0z + (controlZ - p0z) * u
            val qp1x = controlX + (p1x - controlX) * u
            val qp1z = controlZ + (p1z - controlZ) * u
            val x = p0qx + (qp1x - p0qx) * u
            val z = p0qz + (qp1z - p0qz) * u
            positions[column][0] = x
            positions[column][1] = z
            if (column == 0) positions[column][0] = -halfWidth
            if (column > 0) {
                val dx = x - positions[column - 1][0]
                val dz = z - positions[column - 1][1]
                totalLength += sqrt(dx * dx + dz * dz)
                lengths[column] = totalLength
            }
        }
        for (column in 0..SEGMENTS) {
            val textureU = if (totalLength > 0f) lengths[column] / totalLength else column.toFloat() / SEGMENTS
            val shade = (1f - min(0.24f, positions[column][1] * 0.16f)).coerceIn(0.72f, 1f)
            for (row in 0..1) {
                val base = (column * 2 + row) * 6
                vertices[base] = positions[column][0]
                vertices[base + 1] = if (row == 0) -1f else 1f
                vertices[base + 2] = positions[column][1]
                vertices[base + 3] = textureU
                vertices[base + 4] = if (row == 0) 1f else 0f
                vertices[base + 5] = shade
            }
        }
        vertexBuffer.clear(); vertexBuffer.put(vertices).position(0)
    }

    private fun drawMesh(texture: Int, loading: Boolean) {
        indexBuffer.position(0)
        bind(texture, loading)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indices.size, GLES20.GL_UNSIGNED_SHORT, indexBuffer)
    }

    private fun smooth(value: Float): Float = value * value * (3f - 2f * value)

    private fun bind(texture: Int, loading: Boolean) {
        val stride = 6 * 4
        val position = GLES20.glGetAttribLocation(program, "aPosition")
        val texCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
        val shade = GLES20.glGetAttribLocation(program, "aShade")
        vertexBuffer.position(0); GLES20.glVertexAttribPointer(position, 3, GLES20.GL_FLOAT, false, stride, vertexBuffer)
        vertexBuffer.position(3); GLES20.glVertexAttribPointer(texCoord, 2, GLES20.GL_FLOAT, false, stride, vertexBuffer)
        vertexBuffer.position(5); GLES20.glVertexAttribPointer(shade, 1, GLES20.GL_FLOAT, false, stride, vertexBuffer)
        GLES20.glEnableVertexAttribArray(position); GLES20.glEnableVertexAttribArray(texCoord); GLES20.glEnableVertexAttribArray(shade)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uLoading"), if (loading) 1f else 0f)
        val angle = ((SystemClock.uptimeMillis() % SPINNER_PERIOD_MS) / SPINNER_PERIOD_MS.toFloat()) *
            (Math.PI * 2.0).toFloat()
        val cosine = cos(angle)
        val sine = sin(angle)
        GLES20.glUniformMatrix2fv(
            GLES20.glGetUniformLocation(program, "uSpinnerRotation"),
            1,
            false,
            floatArrayOf(cosine, sine, -sine, cosine),
            0,
        )
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[2])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uSpinner"), 1)
        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(program, "uSpinnerScale"),
            halfWidth * 2f / SPINNER_PAGE_FRACTION,
            2f / SPINNER_PAGE_FRACTION,
        )
    }

    private fun createProgram(vertex: String, fragment: String): Int {
        fun shader(type: Int, source: String): Int = GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, source); GLES20.glCompileShader(it)
        }
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, shader(GLES20.GL_VERTEX_SHADER, vertex))
            GLES20.glAttachShader(it, shader(GLES20.GL_FRAGMENT_SHADER, fragment))
            GLES20.glLinkProgram(it)
        }
    }

    private companion object {
        const val SEGMENTS = 50
        const val Q0_X_SOURCE = -0.39375f
        const val Q0_X_TARGET = -1.5f
        const val Q1_X_SOURCE = -0.45f
        const val Q1_Z_SOURCE = -0.02f
        const val SPINNER_PAGE_FRACTION = 0.075f
        const val SPINNER_PERIOD_MS = 1750L
        const val VERTEX_SHADER = "attribute vec3 aPosition; attribute vec2 aTexCoord; attribute float aShade; uniform mat4 uMatrix; varying vec2 vTexCoord; varying float vShade; void main(){ gl_Position=uMatrix*vec4(aPosition,1.0); vTexCoord=aTexCoord; vShade=aShade; }"
        const val FRAGMENT_SHADER = "precision mediump float; uniform sampler2D uTexture; uniform sampler2D uSpinner; uniform float uLoading; uniform mat2 uSpinnerRotation; uniform vec2 uSpinnerScale; varying vec2 vTexCoord; varying float vShade; void main(){ vec4 c=texture2D(uTexture,vTexCoord); if(uLoading>0.5){ vec2 squareSpace=(vTexCoord-vec2(0.5))*uSpinnerScale; vec2 spinnerCoord=uSpinnerRotation*squareSpace+vec2(0.5); vec4 loader=texture2D(uSpinner,spinnerCoord); float inside=step(0.0,spinnerCoord.x)*step(spinnerCoord.x,1.0)*step(0.0,spinnerCoord.y)*step(spinnerCoord.y,1.0); c.rgb=mix(c.rgb,loader.rgb,loader.a*inside); } gl_FragColor=vec4(c.rgb*vShade,c.a); }"
    }
}
