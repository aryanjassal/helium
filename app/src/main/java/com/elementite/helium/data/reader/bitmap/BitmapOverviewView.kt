package com.elementite.helium.data.reader.bitmap

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.*
import android.view.animation.DecelerateInterpolator
import com.elementite.helium.R
import kotlin.math.*

/** A recyclable 32-card overview strip; only nearby card bitmaps are resident. */
class BitmapOverviewView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x35000000 }
    private val spinner = BitmapFactory.decodeResource(resources, R.drawable.progress_72)
    private val clip = Path()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var cards = emptyMap<Int, RenderedPage>()
    private var first = 1; private var last = 1; private var position = 1f
    private var downX = 0f; private var downPosition = 1f; private var dragged = false
    private var velocity: VelocityTracker? = null
    private var settling: ValueAnimator? = null
    private var spinnerAngle = 0f
    private var pageBackground = Color.WHITE
    var onSelectPage: ((Int) -> Unit)? = null
    var onRequestPages: ((IntRange) -> Unit)? = null
    var onExit: (() -> Unit)? = null

    init { visibility = GONE }

    fun show(current: Int, total: Int, pages: Collection<RenderedPage>, background: Int, pageColor: Int) {
        setBackgroundColor(background); pageBackground = pageColor; updateWindow(current, total, pages)
        visibility = VISIBLE; alpha = 1f; scaleX = 1.45f; scaleY = 1.45f
        animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
    }

    fun updateWindow(current: Int, totalPages: Int, pages: Collection<RenderedPage>) {
        val total = totalPages.coerceAtLeast(current).coerceAtLeast(1)
        first = (current - CARD_COUNT / 2).coerceAtLeast(1)
        last = (first + CARD_COUNT - 1).coerceAtMost(total)
        first = (last - CARD_COUNT + 1).coerceAtLeast(1)
        cards = pages.associateBy(RenderedPage::pageNumber)
        if (!dragged && settling?.isRunning != true) position = current.coerceIn(first, last).toFloat()
        requestVisible(); invalidate()
    }

    fun updatePage(page: RenderedPage) { if (page.pageNumber in first..last) { cards = cards + (page.pageNumber to page); invalidate() } }
    fun replacePages(pages: Collection<RenderedPage>) {
        cards = pages.associateBy(RenderedPage::pageNumber)
        invalidate()
    }
    fun hide() {
        settling?.cancel(); animate().cancel()
        animate().scaleX(1.45f).scaleY(1.45f).alpha(0f).setDuration(180)
            .withEndAction { visibility = GONE; alpha = 1f }.start()
    }

    override fun onDraw(canvas: Canvas) {
        val cardWidth = width * .68f; val cardHeight = height * .68f; val spacing = cardWidth + width * .06f
        val top = (height - cardHeight) / 2f
        var hasVisibleLoader = false
        for (number in floor(position).toInt() - 2..floor(position).toInt() + 3) {
            if (number !in first..last) continue
            val cx = width / 2f + (number - position) * spacing
            val bounds = RectF(cx - cardWidth / 2, top, cx + cardWidth / 2, top + cardHeight)
            canvas.drawRoundRect(RectF(bounds).apply { offset(0f, 8f) }, 12f, 12f, shadow)
            canvas.save(); clip.reset(); clip.addRoundRect(bounds, 12f, 12f, Path.Direction.CW); canvas.clipPath(clip)
            val page = cards[number]; canvas.drawColor(page?.backgroundColor ?: pageBackground)
            if (page != null) canvas.drawBitmap(page.bitmap, null, bounds, paint) else {
                hasVisibleLoader = true
                drawSpinner(canvas, bounds)
            }
            canvas.restore()
        }
        if (hasVisibleLoader) { spinnerAngle = (spinnerAngle + 4f) % 360f; postInvalidateOnAnimation() }
    }

    private fun drawSpinner(canvas: Canvas, card: RectF) {
        val s = 32f * resources.displayMetrics.density
        val bounds = RectF(card.centerX()-s/2, card.centerY()-s/2, card.centerX()+s/2, card.centerY()+s/2)
        canvas.save(); canvas.rotate(spinnerAngle, card.centerX(), card.centerY()); canvas.drawBitmap(spinner, null, bounds, paint); canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { settling?.cancel(); downX=event.x; downPosition=position; dragged=false; velocity?.recycle(); velocity=VelocityTracker.obtain().also{it.addMovement(event)} }
            MotionEvent.ACTION_MOVE -> { velocity?.addMovement(event); dragged = dragged || abs(event.x-downX)>slop; if(dragged){ val spacing=width*.74f; position=(downPosition-(event.x-downX)/spacing).coerceIn(first.toFloat(),last.toFloat()); requestVisible(); invalidate() } }
            MotionEvent.ACTION_UP -> { velocity?.addMovement(event); velocity?.computeCurrentVelocity(1000); if(!dragged) onExit?.invoke() else settleTo((position-(velocity?.xVelocity?:0f)/width.coerceAtLeast(1)*.32f).roundToInt().coerceIn(first,last)); velocity?.recycle(); velocity=null }
            MotionEvent.ACTION_CANCEL -> { settleTo(position.roundToInt()); velocity?.recycle(); velocity=null }
        }; return true
    }

    private fun settleTo(page: Int) {
        settling?.cancel(); settling=ValueAnimator.ofFloat(position,page.toFloat()).apply {
            duration=(140+abs(position-page)*45).toLong().coerceAtMost(420); interpolator=DecelerateInterpolator()
            addUpdateListener { position=it.animatedValue as Float; requestVisible(); invalidate() }
            addListener(object:AnimatorListenerAdapter(){override fun onAnimationEnd(animation:Animator){dragged=false;onSelectPage?.invoke(page)}}); start()
        }
    }
    private fun requestVisible(){val c=position.roundToInt();onRequestPages?.invoke((c-2).coerceAtLeast(first)..(c+2).coerceAtMost(last))}
    private companion object { const val CARD_COUNT=32 }
}
