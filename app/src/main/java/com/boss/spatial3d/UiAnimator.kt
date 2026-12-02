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
import android.graphics.RadialGradient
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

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
     * Faithful staggered Material You entrance animation for top-level cards.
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
        val slidePx = 20f * activity.resources.displayMetrics.density
        cards.take(10).forEachIndexed { idx, card ->
            card.alpha = 0f
            card.translationY = slidePx
            card.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay((idx * 34L).coerceAtMost(240L))
                .setDuration(300L)
                .setInterpolator(interp)
                .start()
        }
    }

    /**
     * Subtle tactile spring press feedback for MaterialButtons and MaterialCardViews.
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
                                .scaleX(0.968f)
                                .scaleY(0.968f)
                                .setDuration(90L)
                                .setInterpolator(pressInterp)
                                .start()
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            view.animate().cancel()
                            view.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(185L)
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
 * Spatial3D V6 Signature Launch Animation — "3D Depth-Parallax Aperture":
 * 1) Showcases Spatial3D's 3-layer depth engine inside a sleek floating glass phone-card:
 *    Background aurora horizon + live clock digits + elevated foreground mountain crest
 *    that smoothly tilts with simulated gyroscope parallax and occludes the clock!
 * 2) Depth layers lock cleanly into a glowing emblem with a radial accent aura.
 * 3) Smooth 3D zoom-through circular aperture opens seamlessly into the Personalize interface.
 */
class SpatialLaunchOverlayView(
    context: Context,
    private val onFinished: () -> Unit
) : View(context) {

    private val pal = AppThemeConfig.getPalette(context)
    private val density = resources.displayMetrics.density
    private val timeText = try {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
    } catch (_: Throwable) { "12:00" }

    private var progress = 0f
    private var animator: ValueAnimator? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0B0C10")
        style = Paint.Style.FILL
    }
    private val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
    }
    private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 38f * density
        letterSpacing = -0.04f
        isFakeBoldText = true
    }
    private val fgMountainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fgRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }
    private val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 14f * density
        letterSpacing = 0.22f
        isFakeBoldText = true
    }
    private val subBrandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pal.accent
        textAlign = Paint.Align.CENTER
        textSize = 10.5f * density
        letterSpacing = 0.14f
        isFakeBoldText = true
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = pal.accent
    }

    private val holePath = Path()
    private val cardClipPath = Path()
    private val crestPath = Path()
    private val cardRect = RectF()

    fun startAnimation() {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1380L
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

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t
        return 1f - inv * inv * inv
    }

    private fun easeInOutCubic(t: Float): Float {
        return if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).let { it * it * it } / 2f
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.47f

        // [0.00 - 0.68]: 3D Depth-Parallax card entrance + live gyro tilt sweep
        // [0.68 - 1.00]: 3D zoom-through circular aperture opening into the live UI
        val introT = (progress / 0.22f).coerceIn(0f, 1f)
        val sweepT = ((progress - 0.10f) / 0.58f).coerceIn(0f, 1f)
        val revealT = ((progress - 0.68f) / 0.32f).coerceIn(0f, 1f)

        val maxRadius = hypot(cx, max(cy, h - cy)) * 1.08f
        val holeRadius = if (revealT > 0f) easeInOutCubic(revealT) * maxRadius else 0f

        // 1) Draw dark obsidian backdrop with smooth expanding circular aperture during Phase 3
        canvas.save()
        if (holeRadius > 1f) {
            holePath.reset()
            holePath.addCircle(cx, cy, holeRadius, Path.Direction.CW)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                canvas.clipOutPath(holePath)
            } else {
                @Suppress("DEPRECATION")
                canvas.clipPath(holePath, Region.Op.DIFFERENCE)
            }
        }
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // Subtle ambient Material You radial glow behind the 3D card
        val glowAlpha = ((1f - revealT * 1.4f) * easeOutCubic(introT) * 75f).toInt().coerceIn(0, 75)
        if (glowAlpha > 2) {
            auraPaint.shader = RadialGradient(
                cx, cy, 175f * density,
                Color.argb(glowAlpha, Color.red(pal.accent), Color.green(pal.accent), Color.blue(pal.accent)),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, 175f * density, auraPaint)
        }
        canvas.restore()

        // 2) Draw the Floating 3-Layer Spatial3D Depth Card
        val cardAlpha = ((1f - revealT * 2.1f) * easeOutCubic(introT) * 255f).toInt().coerceIn(0, 255)
        if (cardAlpha > 4) {
            val cardW = 122f * density
            val cardH = 178f * density
            val corner = 28f * density

            // Smooth simulated gyroscope tilt wave (left -> right -> center lock)
            val gyroWave = sin(sweepT * PI.toFloat() * 2f) * (1f - sweepT * 0.45f)
            val cardScale = (0.86f + 0.14f * easeOutCubic(introT)) + (easeInOutCubic(revealT) * 0.36f)
            val cardTiltDeg = gyroWave * 3.8f

            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(cardScale, cardScale)
            canvas.rotate(cardTiltDeg)

            cardRect.set(-cardW * 0.5f, -cardH * 0.5f, cardW * 0.5f, cardH * 0.5f)
            cardClipPath.reset()
            cardClipPath.addRoundRect(cardRect, corner, corner, Path.Direction.CW)

            // Back layer: deep sky + accent horizon glow (shifts OPPOSITE to foreground!)
            canvas.save()
            canvas.clipPath(cardClipPath)

            val bgShiftX = gyroWave * 10f * density
            cardPaint.shader = LinearGradient(
                cardRect.left + bgShiftX, cardRect.top,
                cardRect.right + bgShiftX, cardRect.bottom,
                intArrayOf(
                    Color.parseColor("#141522"),
                    pal.container,
                    Color.parseColor("#1D1E2E")
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            cardPaint.alpha = cardAlpha
            canvas.drawRect(cardRect, cardPaint)

            // Luminous sun/orb on back plane
            val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    bgShiftX, -cardH * 0.12f, 44f * density,
                    Color.argb((cardAlpha * 0.72f).toInt(), Color.red(pal.accent), Color.green(pal.accent), Color.blue(pal.accent)),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(bgShiftX, -cardH * 0.12f, 44f * density, orbPaint)

            // Middle layer: Live Clock numerals (minimal shift -> sits cleanly between back & front!)
            val clockShiftX = -gyroWave * 3f * density
            clockPaint.alpha = cardAlpha
            canvas.drawText(timeText, clockShiftX, -cardH * 0.03f, clockPaint)

            // Front layer: Elevated 3D Mountain / Prism Crest (shifts STRONGLY opposite to background, occluding clock!)
            val fgShiftX = -gyroWave * 16f * density
            crestPath.reset()
            crestPath.moveTo(cardRect.left - 24f * density + fgShiftX, cardRect.bottom + 10f * density)
            crestPath.lineTo(cardRect.left + cardW * 0.18f + fgShiftX, cardRect.bottom - cardH * 0.44f)
            crestPath.lineTo(cardRect.left + cardW * 0.44f + fgShiftX, cardRect.bottom - cardH * 0.30f)
            crestPath.lineTo(cardRect.left + cardW * 0.74f + fgShiftX, cardRect.bottom - cardH * 0.56f)
            crestPath.lineTo(cardRect.right + 24f * density + fgShiftX, cardRect.bottom + 10f * density)
            crestPath.close()

            fgMountainPaint.shader = LinearGradient(
                0f, cardRect.bottom - cardH * 0.56f,
                0f, cardRect.bottom,
                Color.parseColor("#252736"),
                Color.parseColor("#0D0E14"),
                Shader.TileMode.CLAMP
            )
            fgMountainPaint.alpha = cardAlpha
            canvas.drawPath(crestPath, fgMountainPaint)

            fgRimPaint.color = Color.argb(
                (cardAlpha * 0.78f).toInt(),
                Color.red(pal.accent), Color.green(pal.accent), Color.blue(pal.accent)
            )
            canvas.drawPath(crestPath, fgRimPaint)

            canvas.restore()

            // Crisp glass card border
            strokePaint.color = Color.argb(
                (cardAlpha * 0.65f).toInt(),
                Color.red(pal.accent), Color.green(pal.accent), Color.blue(pal.accent)
            )
            canvas.drawRoundRect(cardRect, corner, corner, strokePaint)
            canvas.restore()

            // Clean brand wordmark below the floating 3D card
            brandPaint.alpha = cardAlpha
            subBrandPaint.alpha = (cardAlpha * 0.85f).toInt()
            canvas.drawText("SPATIAL3D", cx, cy + cardH * 0.5f + 36f * density, brandPaint)
            canvas.drawText("DEPTH ENGINE V6", cx, cy + cardH * 0.5f + 54f * density, subBrandPaint)
        }

        // 3) Soft glowing accent ring tracing the expanding aperture edge
        if (revealT > 0.01f && revealT < 0.98f) {
            val ringAlpha = ((1f - revealT) * 210f).toInt().coerceIn(0, 210)
            ringPaint.alpha = ringAlpha
            ringPaint.strokeWidth = (3.8f - revealT * 2.6f).coerceAtLeast(1f) * density
            canvas.drawCircle(cx, cy, holeRadius, ringPaint)
        }
    }
}
