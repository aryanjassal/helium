package com.elementite.helium.data.reader.bitmap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.animation.ValueAnimator
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.VelocityTracker
import android.content.pm.ApplicationInfo
import kotlin.math.abs
import com.elementite.helium.R

class BitmapPageView(context: Context) : View(context) {
    private val showActionRegions = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pageBounds = Rect()
    private val spinnerPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val actionRegionFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.MAGENTA
        alpha = 64
        style = Paint.Style.FILL
    }
    private val actionRegionStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.MAGENTA
        alpha = 220
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density
    }
    private val spinnerBitmap = BitmapFactory.decodeResource(resources, R.drawable.progress_72)
    private var page: RenderedPage? = null
    private var loadingBackground = Color.BLACK
    private var loadingTarget = false
    private var loadingAngle = 0f
    private var loadingAnimator: ValueAnimator? = null
    var onNavigate: ((TurnDirection) -> Unit)? = null
    var onTurnBegin: ((TurnDirection) -> Boolean)? = null
    var onTurnProgress: ((Float) -> Unit)? = null
    var onTurnRelease: ((Boolean, Float) -> Unit)? = null
    var onToggleControls: (() -> Unit)? = null
    var onPageAction: ((PageAction) -> Unit)? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var tapEligible = false
    private var swipeDirection: TurnDirection? = null
    private var turnActive = false
    private var downAction: PageAction? = null
    private var downPageId: PageId? = null
    private var velocityTracker: VelocityTracker? = null
    private val minimumFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity

    fun show(page: RenderedPage) {
        this.page = page
        setTargetLoading(false)
        setBackgroundColor(page.backgroundColor)
        invalidate()
    }

    /** Keep a cheap overview rendering visible while its reading-quality replacement is prepared. */
    fun showPreviewDuringPromotion(page: RenderedPage) {
        this.page = page
        setBackgroundColor(page.backgroundColor)
        // The preview is already meaningful content. Promoting its quality is
        // deliberately silent so a spinner does not call attention to a swap
        // that is otherwise visually imperceptible.
        setTargetLoading(false)
        invalidate()
    }

    fun showBlankLoading(backgroundColor: Int) {
        page = null
        loadingBackground = backgroundColor
        setBackgroundColor(backgroundColor)
        setTargetLoading(true)
        invalidate()
    }

    fun setTargetLoading(loading: Boolean) {
        if (loadingTarget == loading) return
        loadingTarget = loading
        loadingAnimator?.cancel()
        loadingAnimator = null
        if (loading) {
            loadingAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
                duration = 850L
                repeatCount = ValueAnimator.INFINITE
                interpolator = null
                addUpdateListener {
                    loadingAngle = it.animatedValue as Float
                    postInvalidateOnAnimation()
                }
                start()
            }
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        loadingAnimator?.cancel()
        loadingAnimator = null
        velocityTracker?.recycle()
        velocityTracker = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.alpha = 255
        paint.color = Color.WHITE
        page?.takeUnless { it.bitmap.isRecycled }?.let {
            pageBounds.set(0, 0, width, height)
            canvas.drawBitmap(it.bitmap, null, pageBounds, paint)
            if (showActionRegions && it.quality == RenderQuality.READING) {
                drawActionRegions(canvas, it)
            }
        }
        if (loadingTarget) {
            canvas.drawColor(page?.backgroundColor ?: loadingBackground)
            drawSpinner(canvas, width, height)
        }
    }

    /** Freeze the page and loader into one curl texture so they turn away together. */
    fun snapshotWithLoader(): Bitmap? {
        val visiblePage = page ?: return null
        if (!loadingTarget) return null
        return createLoadingBitmap(visiblePage)
    }

    fun createLoadingBitmap(): Bitmap? = page?.let(::createLoadingBitmap)

    private fun createLoadingBitmap(visiblePage: RenderedPage): Bitmap {
        return Bitmap.createBitmap(
            visiblePage.bitmap.width,
            visiblePage.bitmap.height,
            Bitmap.Config.ARGB_8888,
        ).also { bitmap ->
            val canvas = Canvas(bitmap)
            canvas.drawColor(visiblePage.backgroundColor)
        }
    }

    private fun drawSpinner(canvas: Canvas, canvasWidth: Int, canvasHeight: Int) {
        val size = 36f * resources.displayMetrics.density
        val bounds = RectF(
            canvasWidth / 2f - size / 2f,
            canvasHeight / 2f - size / 2f,
            canvasWidth / 2f + size / 2f,
            canvasHeight / 2f + size / 2f,
        )
        canvas.save()
        canvas.rotate(loadingAngle, canvasWidth / 2f, canvasHeight / 2f)
        canvas.drawBitmap(spinnerBitmap, null, bounds, spinnerPaint)
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                tapEligible = true
                swipeDirection = null
                turnActive = false
                downAction = actionAt(event.x, event.y)
                downPageId = page?.id
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                val index = event.findPointerIndex(pointerId)
                if (index < 0) {
                    tapEligible = false
                } else {
                    val deltaX = event.getX(index) - downX
                    val deltaY = event.getY(index) - downY
                    if (abs(deltaX) > touchSlop || abs(deltaY) > touchSlop) tapEligible = false
                    if (!turnActive && abs(deltaX) > touchSlop && abs(deltaX) > abs(deltaY)) {
                        val candidate = if (deltaX < 0) TurnDirection.FORWARD else TurnDirection.BACKWARD
                        if (onTurnBegin?.invoke(candidate) == true) {
                            swipeDirection = candidate
                            turnActive = true
                        } else {
                            swipeDirection = candidate
                        }
                    }
                    if (turnActive) {
                        val directedDistance = when (swipeDirection) {
                            TurnDirection.FORWARD -> -deltaX
                            TurnDirection.BACKWARD -> deltaX
                            null -> 0f
                        }
                        val distance = (directedDistance - touchSlop).coerceAtLeast(0f)
                        onTurnProgress?.invoke((distance / width.coerceAtLeast(1)).coerceIn(0f, 1f))
                    }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                tapEligible = false
                swipeDirection = null
                if (turnActive) onTurnRelease?.invoke(false, 0f)
                turnActive = false
                downAction = null
                downPageId = null
                velocityTracker?.recycle()
                velocityTracker = null
            }
            MotionEvent.ACTION_UP -> {
                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000)
                val velocityX = velocityTracker?.xVelocity ?: 0f
                if (event.getPointerId(0) == pointerId && turnActive) {
                    val deltaX = event.x - downX
                    val distance = when (swipeDirection) {
                        TurnDirection.FORWARD -> -deltaX
                        TurnDirection.BACKWARD -> deltaX
                        null -> 0f
                    }.coerceAtLeast(0f)
                    val commitByDistance = distance >= width * COMMIT_DISTANCE_FRACTION
                    val commitByFling = distance >= width * MIN_FLING_DISTANCE_FRACTION &&
                        abs(velocityX) >= minimumFlingVelocity && when (swipeDirection) {
                            TurnDirection.FORWARD -> velocityX < 0f
                            TurnDirection.BACKWARD -> velocityX > 0f
                            null -> false
                        }
                    onTurnRelease?.invoke(commitByDistance || commitByFling, velocityX)
                } else if (event.getPointerId(0) == pointerId && swipeDirection != null) {
                    onNavigate?.invoke(swipeDirection!!)
                } else if (tapEligible && event.getPointerId(0) == pointerId) {
                    val action = actionAt(event.x, event.y)
                        ?.takeIf { page?.id == downPageId && it == downAction }
                    if (action != null) {
                        onPageAction?.invoke(action)
                    } else {
                        when {
                            event.x < width / 3f -> onNavigate?.invoke(TurnDirection.BACKWARD)
                            event.x > width * 2f / 3f -> onNavigate?.invoke(TurnDirection.FORWARD)
                            else -> onToggleControls?.invoke()
                        }
                    }
                }
                pointerId = MotionEvent.INVALID_POINTER_ID
                tapEligible = false
                swipeDirection = null
                turnActive = false
                downAction = null
                downPageId = null
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return true
    }

    private fun actionAt(viewX: Float, viewY: Float): PageAction? {
        val current = page?.takeIf { !loadingTarget && it.quality == RenderQuality.READING } ?: return null
        if (width <= 0 || height <= 0) return null
        val content = current.contentRect
        val pageX = content.left + viewX * content.width() / width
        val pageY = content.top + viewY * content.height() / height
        return current.semantics.actions
            .asSequence()
            .filter { it.bounds.contains(pageX, pageY) }
            .minByOrNull { it.bounds.width() * it.bounds.height() }
            ?.action
    }

    private fun drawActionRegions(canvas: Canvas, current: RenderedPage) {
        val content = current.contentRect
        if (content.width() <= 0 || content.height() <= 0) return
        val scaleX = width.toFloat() / content.width()
        val scaleY = height.toFloat() / content.height()
        for (region in current.semantics.actions) {
            val bounds = RectF(
                (region.bounds.left - content.left) * scaleX,
                (region.bounds.top - content.top) * scaleY,
                (region.bounds.right - content.left) * scaleX,
                (region.bounds.bottom - content.top) * scaleY,
            )
            canvas.drawRect(bounds, actionRegionFillPaint)
            canvas.drawRect(bounds, actionRegionStrokePaint)
        }
    }

    private companion object {
        const val COMMIT_DISTANCE_FRACTION = 0.33f
        const val MIN_FLING_DISTANCE_FRACTION = 0.09f
    }
}
