package com.elementite.helium.data.reader.bitmap

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.OverScroller
import androidx.core.graphics.withRotation
import androidx.core.graphics.withSave
import com.elementite.helium.R
import kotlin.math.*

/** A virtual overview strip; only six card views and eleven nearby bitmaps are resident. */
class BitmapOverviewView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x35000000 }
    private val spinner = BitmapFactory.decodeResource(resources, R.drawable.progress_72)
    private val clip = Path()
    private val bounds = RectF()
    private val shadowBounds = RectF()
    private val spinnerBounds = RectF()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val minimumFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private val scroller = OverScroller(context)
    private var cards = emptyMap<Int, RenderedPage>()
    private var first = 1
    private var last = 1
    private var total = 1
    private var position = 1f
    private var downX = 0f
    private var downPosition = 1f
    private var downInterruptedMotion = false
    private var dragged = false
    private var velocity: VelocityTracker? = null
    private var settling: ValueAnimator? = null
    private var flinging = false
    private var motionActive = false
    private var lastReportedCenterPage = 1
    private var transition: ValueAnimator? = null
    private var transitionProgress = 1f
    private var transitionPage = 1
    private var spinnerAngle = 0f
    private var pageBackground = Color.WHITE
    var onSelectPage: ((Int) -> Unit)? = null
    var onActivatePage: ((Int) -> Unit)? = null
    var onMotionChanged: ((Boolean) -> Unit)? = null
    var onCenteredPageChanged: ((Int) -> Unit)? = null
    var onExit: (() -> Unit)? = null

    init {
        scroller.setFriction(ViewConfiguration.getScrollFriction() * FLING_FRICTION_MULTIPLIER)
        visibility = GONE
        isClickable = true
    }

    fun show(current: Int, total: Int, pages: Collection<RenderedPage>, background: Int, pageColor: Int) {
        setBackgroundColor(background)
        pageBackground = pageColor
        updateWindow(current, total, pages)
        lastReportedCenterPage = current.coerceIn(first, last)
        transitionPage = current
        visibility = VISIBLE
        animateTransition(0f, 1f, 220L)
    }

    fun updateWindow(current: Int, totalPages: Int, pages: Collection<RenderedPage>) {
        total = totalPages.coerceAtLeast(current).coerceAtLeast(1)
        first = 1
        last = total
        cards = pages.associateBy(RenderedPage::pageNumber)
        if (!motionActive) {
            position = current.coerceIn(first, last).toFloat()
            val page = position.roundToInt()
            contentDescription = context.getString(R.string.reader_open_page, page)
            onSelectPage?.invoke(page)
        }
        invalidate()
    }

    fun updatePage(page: RenderedPage) {
        if (page.pageNumber in first..last) {
            cards = cards + (page.pageNumber to page)
            invalidate()
        }
    }

    fun replacePages(pages: Collection<RenderedPage>) {
        cards = pages.associateBy(RenderedPage::pageNumber)
        invalidate()
    }

    fun scrubTo(page: Float, finished: Boolean) {
        if (!page.isFinite() || transition?.isRunning == true) return
        val target = page.coerceIn(1f, total.toFloat())
        if (finished) settleTo(target.roundToInt()) else {
            cancelSettlement()
            beginMotion()
            position = target
            invalidate()
        }
    }

    fun animateToPage(page: Int) {
        val target = page.coerceIn(1, total)
        settleTo(target)
    }

    fun hide(finished: () -> Unit = {}) {
        cancelSettlement()
        velocity?.recycle()
        velocity = null
        dragged = false
        downInterruptedMotion = false
        endMotion()
        transitionPage = position.roundToInt()
        animateTransition(transitionProgress, 0f, 200L) {
            visibility = GONE
            finished()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val cardWidth = width * .68f
        val cardHeight = height * .68f
        val spacing = cardWidth + width * .06f
        val progress = transitionProgress
        val itemWidth = width + (cardWidth - width) * progress
        val itemHeight = height + (cardHeight - height) * progress
        val currentSpacing = width + (spacing - width) * progress
        val itemTop = (height - itemHeight) / 2f
        shadow.alpha = (53 * progress).roundToInt()
        var hasVisibleLoader = false
        val center = floor(position).toInt()
        val start = max(first, center - 2)
        val end = min(last, center + 3)
        // Draw the transition page last without sorting or allocating a list per frame.
        for (index in start..end + 1) {
            val number = if (index > end) {
                if (transitionPage !in start..end) continue
                transitionPage
            } else {
                if (index == transitionPage || progress <= 0f) continue
                index
            }
            val cx = width / 2f + (number - position) * currentSpacing
            bounds.set(cx - itemWidth / 2, itemTop, cx + itemWidth / 2, itemTop + itemHeight)
            if (progress > 0f) {
                shadowBounds.set(bounds)
                shadowBounds.offset(0f, 8f * progress)
                canvas.drawRoundRect(shadowBounds, 12f * progress, 12f * progress, shadow)
            }
            paint.alpha = 255
            clip.reset()
            clip.addRoundRect(bounds, 12f * progress, 12f * progress, Path.Direction.CW)
            canvas.withSave {
                clipPath(clip)
                val page = cards[number]
                paint.color = page?.backgroundColor ?: pageBackground
                drawRect(bounds, paint)
                if (page != null && !page.bitmap.isRecycled) {
                    drawBitmap(page.bitmap, null, bounds, paint)
                } else {
                    hasVisibleLoader = true
                    drawSpinner(canvas, bounds)
                }
            }
        }
        if (hasVisibleLoader) {
            spinnerAngle = (spinnerAngle + 4f) % 360f
            postInvalidateOnAnimation()
        }
        paint.alpha = 255
    }

    private fun drawSpinner(canvas: Canvas, card: RectF) {
        val s = 32f * resources.displayMetrics.density
        val x = card.centerX()
        val y = card.centerY()
        spinnerBounds.set(x - s / 2, y - s / 2, x + s / 2, y + s / 2)
        canvas.withRotation(spinnerAngle, x, y) {
            drawBitmap(spinner, null, spinnerBounds, paint)
        }
    }

    override fun performClick(): Boolean {
        if (!isEnabled || transition?.isRunning == true) return false
        super.performClick()
        settleTo(position.roundToInt(), activate = true)
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (transition?.isRunning == true) return true
        // Ignore the rest of a gesture whose DOWN occurred during the transition.
        if (event.actionMasked != MotionEvent.ACTION_DOWN && velocity == null) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downInterruptedMotion = flinging || settling?.isRunning == true
                cancelSettlement()
                beginMotion()
                downX = event.x
                downPosition = position
                dragged = false
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(event) }
            }

            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(event)
                if (abs(event.x - downX) > slop) dragged = true
                if (dragged) {
                    val spacing = width * .74f * DRAG_RESISTANCE
                    position = (downPosition - (event.x - downX) / spacing).coerceIn(
                        first.toFloat(),
                        last.toFloat()
                    )
                    reportCenteredPage()
                    invalidate()
                }
            }

            MotionEvent.ACTION_UP -> {
                velocity?.addMovement(event)
                velocity?.computeCurrentVelocity(1000)
                val xVelocity = velocity?.xVelocity ?: 0f
                if (!dragged) {
                    if (downInterruptedMotion) {
                        // The first tap during inertia is a brake, not an
                        // activation. Snap the interrupted position to rest and
                        // require a separate stationary tap before exiting.
                        settleTo(position.roundToInt().coerceIn(first, last))
                    } else {
                        val target = pageAt(event.x)
                        if (target == position.roundToInt()) performClick()
                        else settleTo(target, activate = true)
                    }
                } else if (abs(xVelocity) >= minimumFlingVelocity) {
                    startFling(xVelocity)
                } else settleTo(position.roundToInt())
                velocity?.recycle()
                velocity = null
            }

            MotionEvent.ACTION_CANCEL -> {
                settleTo(position.roundToInt())
                velocity?.recycle()
                velocity = null
            }
        }
        return true
    }

    private fun settleTo(page: Int, activate: Boolean = false) {
        cancelSettlement()
        beginMotion()
        val animator = ValueAnimator.ofFloat(position, page.toFloat()).apply {
            duration = (150 + abs(position - page) * 55).toLong().coerceAtMost(380)
            interpolator = OvershootInterpolator(.65f)
            addUpdateListener {
                position = (it.animatedValue as Float).coerceIn(first.toFloat(), last.toFloat())
                reportCenteredPage()
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (settling === animation) {
                        settling = null
                        position = page.toFloat()
                        dragged = false
                        contentDescription = context.getString(R.string.reader_open_page, page)
                        if (activate) onActivatePage?.invoke(page)
                        else onSelectPage?.invoke(page)
                        endMotion()
                        if (activate) onExit?.invoke()
                    }
                }
            })
        }
        settling = animator
        animator.start()
    }

    private fun cancelSettlement() {
        if (!scroller.isFinished) scroller.abortAnimation()
        flinging = false
        val previous = settling
        settling = null
        previous?.cancel()
    }

    private fun startFling(xVelocity: Float) {
        settling?.cancel()
        settling = null
        flinging = true
        beginMotion()
        val scale = FLING_POSITION_SCALE
        scroller.fling(
            (position * scale).roundToInt(), 0,
            (-xVelocity / width.coerceAtLeast(1) * scale * FLING_VELOCITY_FACTOR).roundToInt(), 0,
            first * scale, last * scale, 0, 0,
        )
        postInvalidateOnAnimation()
    }

    override fun computeScroll() {
        if (!flinging) return
        if (scroller.computeScrollOffset()) {
            position = (scroller.currX.toFloat() / FLING_POSITION_SCALE)
                .coerceIn(first.toFloat(), last.toFloat())
            reportCenteredPage()
            if (scroller.currVelocity <= SNAP_VELOCITY_UNITS_PER_SECOND) {
                scroller.abortAnimation()
                flinging = false
                settleTo(position.roundToInt().coerceIn(first, last))
            } else postInvalidateOnAnimation()
        } else {
            flinging = false
            settleTo(position.roundToInt().coerceIn(first, last))
        }
    }

    private fun beginMotion() {
        if (!motionActive) {
            motionActive = true
            onMotionChanged?.invoke(true)
        }
    }

    private fun endMotion() {
        if (motionActive) {
            motionActive = false
            onMotionChanged?.invoke(false)
        }
    }

    private fun reportCenteredPage() {
        val page = position.roundToInt().coerceIn(first, last)
        if (page != lastReportedCenterPage) {
            lastReportedCenterPage = page
            onCenteredPageChanged?.invoke(page)
        }
    }

    private fun animateTransition(from: Float, to: Float, durationMs: Long, finished: (() -> Unit)? = null) {
        val previous = transition
        transition = null
        previous?.cancel()
        val animator = ValueAnimator.ofFloat(from, to).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                transitionProgress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (transition === animation) finished?.invoke()
                }
            })
        }
        transition = animator
        animator.start()
    }

    private fun pageAt(x: Float): Int {
        val cardSpacing = width * .74f
        return (position + (x - width / 2f) / cardSpacing).roundToInt().coerceIn(first, last)
    }

    private companion object {
        const val FLING_POSITION_SCALE = 10_000
        const val DRAG_RESISTANCE = 1.25f
        const val FLING_VELOCITY_FACTOR = 1.1f
        const val FLING_FRICTION_MULTIPLIER = 2.25f
        // OverScroller operates in the fixed-point page units above. Begin the
        // spring once inertial travel falls below roughly 1 page/second.
        const val SNAP_VELOCITY_UNITS_PER_SECOND = 10_000f
    }

}
