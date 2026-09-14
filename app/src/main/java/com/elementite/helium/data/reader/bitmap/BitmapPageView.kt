package com.elementite.helium.data.reader.bitmap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.animation.ValueAnimator
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.VelocityTracker
import kotlin.math.abs
import com.elementite.helium.R

class BitmapPageView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val spinnerPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val spinnerBitmap = BitmapFactory.decodeResource(resources, R.drawable.progress_72)
    private var page: RenderedPage? = null
    private var loadingTarget = false
    private var loadingAngle = 0f
    private var loadingAnimator: ValueAnimator? = null
    var onNavigate: ((TurnDirection) -> Unit)? = null
    var onTurnBegin: ((TurnDirection) -> Boolean)? = null
    var onTurnProgress: ((Float) -> Unit)? = null
    var onTurnRelease: ((Boolean, Float) -> Unit)? = null
    var onToggleControls: (() -> Unit)? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var tapEligible = false
    private var swipeDirection: TurnDirection? = null
    private var turnActive = false
    private var velocityTracker: VelocityTracker? = null
    private val minimumFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity

    fun show(page: RenderedPage) {
        this.page = page
        setTargetLoading(false)
        setBackgroundColor(page.backgroundColor)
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.alpha = 255
        paint.color = Color.WHITE
        page?.let { canvas.drawBitmap(it.bitmap, null, canvas.clipBounds, paint) }
        if (loadingTarget) {
            canvas.drawColor(page?.backgroundColor ?: Color.BLACK)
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
                    when {
                        event.x < width / 3f -> onNavigate?.invoke(TurnDirection.BACKWARD)
                        event.x > width * 2f / 3f -> onNavigate?.invoke(TurnDirection.FORWARD)
                        else -> onToggleControls?.invoke()
                    }
                }
                pointerId = MotionEvent.INVALID_POINTER_ID
                tapEligible = false
                swipeDirection = null
                turnActive = false
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return true
    }

    private companion object {
        const val COMMIT_DISTANCE_FRACTION = 0.33f
        const val MIN_FLING_DISTANCE_FRACTION = 0.09f
    }
}
