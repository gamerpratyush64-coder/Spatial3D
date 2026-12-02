package com.boss.spatial3d

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

object UiAnimator {

    @Volatile
    private var hasPlayedLaunchAnim = false

    fun playAppLaunchAnimationIfNeeded(activity: Activity) {
        if (hasPlayedLaunchAnim) return
        hasPlayedLaunchAnim = true
        val decor = activity.window?.decorView as? ViewGroup ?: return
        var overlayRef: SpatialLaunchOverlayView? = null
        val overlay = SpatialLaunchOverlayView(activity) {
            decor.post {
                try { overlayRef?.let { decor.removeView(it) } } catch (_: Throwable) {}
            }
        }
        overlayRef = overlay
        overlay.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        overlay.elevation = 999f
        decor.addView(overlay)
        overlay.startAnimation()
    }

    /**
     * Faithful staggered Material You entrance animation for all top-level cards.
     */
    fun animateScreenEntrance(activity: Activity) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val cards = ArrayList<View>()
        fun collect(v: View) {
            if (v is MaterialCardView && v.visibility == View.VISIBLE && v.height >= 0) {
                if (v.parent is ViewGroup && (v.parent as ViewGroup) !is MaterialCardView) {
                    cards.add(v)
                    return
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) collect(v.getChildAt(i))
            }
        }
        collect(root)

        val interp = DecelerateInterpolator(2.1f)
        val slidePx = 22f * activity.resources.displayMetrics.density
        cards.take(10).forEachIndexed { idx, card ->
            card.alpha = 0f
            card.translationY = slidePx
            card.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay((idx * 38L).coerceAtMost(260L))
                .setDuration(320L)
                .setInterpolator(interp)
                .start()
        }
    }

    /**
     * Attaches subtle tactile spring press feedback to clickable MaterialButtons and MaterialCardViews.
     */
    fun attachSpringPress(root: View) {
        val pressInterp = DecelerateInterpolator(1.6f)
        val releaseInterp = OvershootInterpolator(1.8f)

        fun walk(v: View) {
            if ((v is MaterialButton || v is MaterialCardView) && v.isClickable) {
                v.setOnTouchListener { view, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            view.animate().cancel()
                            view.animate()
                                .scaleX(0.965f)
                                .scaleY(0.965f)
                                .setDuration(95L)
                                .setInterpolator(pressInterp)
                                .start()
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            view.animate().cancel()
                            view.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(190L)
                                .setInterpolator(releaseInterp)
                                .start()
                        }
                    }
                    false
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(root)
    }
}

/**
 * Spatial3D V6 Launch Animation:
 * 1) Three layered 3D tiles slide & stack together to form the Spatial3D icon
 * 2) The assembled icon drops downward onto the screen with subtle squash impact
 * 3) A circular Material You ripple expands outward from impact, opening the interface cleanly
 */
class SpatialLaunchOverlayView(
    context: Context,
    private val onFinished: () -> Unit
) : View(context) {

    private val pal = AppThemeConfig.getPalette(context)
    private val density = resources.displayMetrics.density

    private var progress = 0f // 0.0 -> 1.0 over 1320ms
    private var animator: ValueAnimator? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0B0C10")
        style = Paint.Style.FILL
    }
    private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val rippleRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
        color = pal.accent
    }
    private val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 15f * density
        letterSpacing = 0.14f
        isFakeBoldText = true
    }

    private val clipPath = Path()
    private val tileRect = RectF()

    fun startAnimation() {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1320L
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    onFinished()
                }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
    }

    private fun easeOutBack(t: Float): Float {
        val c1 = 1.70158f
        val c3 = c1 + 1f
        val x = (t - 1f)
        return 1f + c3 * x * x * x + c1 * x * x
    }

    private fun easeInQuad(t: Float): Float = t * t

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t
        return 1f - inv * inv * inv
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val startCy = h * 0.44f
        val dropCy = h * 0.54f

        // Phase boundaries:
        // [0.00 - 0.42]: 3 tiles slide & stack into Spatial3D icon
        // [0.42 - 0.66]: Assembled icon drops down to impact point
        // [0.66 - 1.00]: Circular ripple opens the interface underneath
        val stackT = (progress / 0.42f).coerceIn(0f, 1f)
        val dropT = ((progress - 0.42f) / 0.24f).coerceIn(0f, 1f)
        val rippleT = ((progress - 0.66f) / 0.34f).coerceIn(0f, 1f)

        val maxRadius = hypot(cx, max(dropCy, h - dropCy)) * 1.08f
        val holeRadius = if (rippleT > 0f) easeOutCubic(rippleT) * maxRadius else 0f

        // Draw dark backdrop with expanding circular cutout during Phase 3
        canvas.save()
        if (holeRadius > 1f) {
            clipPath.reset()
            clipPath.addCircle(cx, dropCy, holeRadius, Path.Direction.CW)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                canvas.clipOutPath(clipPath)
            } else {
                @Suppress("DEPRECATION")
                canvas.clipPath(clipPath, Region.Op.DIFFERENCE)
            }
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Draw brand tag softly during stacking/drop
        val brandAlpha = ((1f - rippleT * 2.2f) * min(1f, stackT * 2f) * 210f).toInt().coerceIn(0, 210)
        if (brandAlpha > 4) {
            brandPaint.alpha = brandAlpha
            canvas.drawText("SPATIAL3D V6", cx, dropCy + 84f * density, brandPaint)
        }
        canvas.restore()

        // Draw the 3 stacked tiles forming the icon (fade out cleanly as ripple expands)
        val iconAlpha = ((1f - rippleT * 2.5f) * 255f).toInt().coerceIn(0, 255)
        if (iconAlpha > 4) {
            val iconSize = 84f * density
            val corner = 22f * density
            val curCy = startCy + easeInQuad(dropT) * (dropCy - startCy)

            // Subtle impact squash right as drop finishes
            val squash = if (dropT > 0.85f && rippleT < 0.25f) {
                val s = 1f - (rippleT / 0.25f)
                0.08f * s
            } else 0f

            val stackEase = easeOutBack(stackT)
            val spread = (1f - stackEase) * 56f * density

            canvas.save()
            canvas.translate(cx, curCy)
            canvas.scale(1f + squash, 1f - squash)

            // Tile 1 (Back layer — deep container accent, slides from top-left)
            drawTile(
                canvas,
                offsetX = -spread * 0.85f,
                offsetY = -spread * 0.95f - 8f * density * (1f - dropT * 0.4f),
                size = iconSize * 0.92f,
                corner = corner,
                colorTop = pal.container,
                colorBot = Color.parseColor("#1A1B24"),
                strokeCol = Color.argb((iconAlpha * 0.55f).toInt(), Color.red(pal.accent), Color.green(pal.accent), Color.blue(pal.accent)),
                alpha = iconAlpha
            )

            // Tile 2 (Middle layer — clock/glass tile, slides from right)
            drawTile(
                canvas,
                offsetX = spread * 0.90f,
                offsetY = -spread * 0.20f,
                size = iconSize * 0.96f,
                corner = corner,
                colorTop = Color.parseColor("#2A2C38"),
                colorBot = Color.parseColor("#181920"),
                strokeCol = Color.argb((iconAlpha * 0.8f).toInt(), 255, 255, 255),
                alpha = iconAlpha
            )

            // Tile 3 (Front layer — bright Material You accent tile, drops from above)
            drawTile(
                canvas,
                offsetX = 0f,
                offsetY = spread * 0.95f + 6f * density * (1f - dropT * 0.4f),
                size = iconSize,
                corner = corner,
                colorTop = pal.accent,
                colorBot = pal.container,
                strokeCol = Color.argb(iconAlpha, 255, 255, 255),
                alpha = iconAlpha
            )

            // Crisp "3D" glyph on front tile
            val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = pal.onAccent
                alpha = iconAlpha
                textAlign = Paint.Align.CENTER
                textSize = 26f * density
                isFakeBoldText = true
            }
            val fm = glyphPaint.fontMetrics
            val glyphBaseY = spread * 0.95f + 6f * density * (1f - dropT * 0.4f) - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText("3D", 0f, glyphBaseY, glyphPaint)

            canvas.restore()
        }

        // Draw glowing circular ripple ring at the expanding reveal edge
        if (rippleT > 0f && rippleT < 0.98f) {
            val ringAlpha = ((1f - rippleT) * 230f).toInt().coerceIn(0, 230)
            rippleRingPaint.alpha = ringAlpha
            rippleRingPaint.strokeWidth = (4.5f - rippleT * 3f).coerceAtLeast(1f) * density
            canvas.drawCircle(cx, dropCy, holeRadius, rippleRingPaint)
        }
    }

    private fun drawTile(
        canvas: Canvas,
        offsetX: Float,
        offsetY: Float,
        size: Float,
        corner: Float,
        colorTop: Int,
        colorBot: Int,
        strokeCol: Int,
        alpha: Int
    ) {
        val half = size * 0.5f
        tileRect.set(offsetX - half, offsetY - half, offsetX + half, offsetY + half)
        tilePaint.shader = LinearGradient(
            tileRect.left, tileRect.top,
            tileRect.right, tileRect.bottom,
            colorTop, colorBot, Shader.TileMode.CLAMP
        )
        tilePaint.alpha = alpha
        canvas.drawRoundRect(tileRect, corner, corner, tilePaint)
        strokePaint.color = strokeCol
        canvas.drawRoundRect(tileRect, corner, corner, strokePaint)
    }
}
