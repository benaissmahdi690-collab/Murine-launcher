package app.murinelauncher.widget.search

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import androidx.annotation.RequiresApi
import com.android.launcher3.Utilities
import java.lang.ref.WeakReference

/**
 * Dedicated background layer for the floating search capsule.
 *
 * Strictly separated from foreground TextView/ImageView layers so text and icons always remain
 * sharp with setRenderEffect(null).
 *
 * Supports three modes from [QsbCapsuleStyle]:
 * - [QsbCapsuleStyle.GLASS]: Continuous AGSL rounded-rect refraction/dispersion (Ever-Dialer style)
 *   spanning the entire capsule width with no oval mask or side fade clipping.
 * - [QsbCapsuleStyle.FROSTED]: Smooth uniform RenderEffect blur over the backdrop.
 * - [QsbCapsuleStyle.MATERIAL]: Opaque solid surface with no blur or distortion.
 */
class QsbCapsuleBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var style: QsbCapsuleStyle = QsbCapsuleStyle.GLASS
        set(value) {
            if (field != value) {
                field = value
                updatePaintColors()
                invalidate()
            }
        }

    var surfaceOpacity: Float = 1f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                updatePaintColors()
                invalidate()
            }
        }

    private var customCornerRadiusPx: Float = -1f
    private var backdropSourceRef: WeakReference<View>? = null
    private var backdropNode: Any? = null // RenderNode on API 31+
    private var refractionShader: Any? = null // RuntimeShader on API 33+

    private val rectF = RectF()
    private val clipPath = Path()
    private val selfLocation = IntArray(2)
    private val sourceLocation = IntArray(2)

    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeWidth = context.resources.displayMetrics.density * 1.1f
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeWidth = context.resources.displayMetrics.density * 1.0f
    }

    private val density = context.resources.displayMetrics.density

    init {
        setWillNotDraw(false)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width <= 0 || view.height <= 0) return
                val r = resolveCornerRadius(view.width.toFloat(), view.height.toFloat())
                outline.setRoundRect(0, 0, view.width, view.height, r)
            }
        }
        updatePaintColors()
    }

    fun setBackdropSource(source: View?) {
        backdropSourceRef = source?.let { WeakReference(it) }
        invalidate()
    }

    fun setCornerRadiusPx(radiusPx: Float) {
        if (customCornerRadiusPx != radiusPx) {
            customCornerRadiusPx = radiusPx
            invalidateOutline()
            invalidate()
        }
    }

    private fun resolveCornerRadius(w: Float, h: Float): Float {
        val maxR = minOf(w, h) * 0.5f
        return if (customCornerRadiusPx >= 0f) customCornerRadiusPx.coerceAtMost(maxR) else maxR
    }

    private fun updatePaintColors() {
        val dark = Utilities.isDarkTheme(context)
        when (style) {
            QsbCapsuleStyle.GLASS -> {
                val baseAlpha = ((if (dark) 44 else 62) * surfaceOpacity).toInt().coerceIn(0, 255)
                tintPaint.color = if (dark) Color.argb(baseAlpha, 28, 32, 42)
                else Color.argb(baseAlpha, 248, 250, 255)
                strokePaint.color = if (dark) Color.argb(96, 255, 255, 255)
                else Color.argb(145, 255, 255, 255)
            }
            QsbCapsuleStyle.FROSTED -> {
                val baseAlpha = ((if (dark) 128 else 148) * surfaceOpacity).toInt().coerceIn(0, 255)
                tintPaint.color = if (dark) Color.argb(baseAlpha, 30, 32, 38)
                else Color.argb(baseAlpha, 245, 247, 252)
                strokePaint.color = if (dark) Color.argb(56, 255, 255, 255)
                else Color.argb(96, 255, 255, 255)
            }
            QsbCapsuleStyle.MATERIAL -> {
                tintPaint.color = if (dark) Color.rgb(42, 45, 52)
                else Color.rgb(240, 242, 247)
                strokePaint.color = if (dark) Color.argb(40, 255, 255, 255)
                else Color.argb(28, 0, 0, 0)
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rectF.set(0f, 0f, w.toFloat(), h.toFloat())
        highlightPaint.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            if (Utilities.isDarkTheme(context)) Color.argb(120, 255, 255, 255)
            else Color.argb(200, 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        invalidateOutline()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val radius = resolveCornerRadius(w.toFloat(), h.toFloat())
        rectF.set(0f, 0f, w.toFloat(), h.toFloat())
        clipPath.reset()
        clipPath.addRoundRect(rectF, radius, radius, Path.Direction.CW)

        canvas.save()
        // Strictly clip to the continuous rounded capsule shape; never use an oval mask or side fade.
        canvas.clipPath(clipPath)

        when (style) {
            QsbCapsuleStyle.MATERIAL -> {
                // Solid opaque surface: icons passing underneath are completely hidden behind it.
                canvas.drawRoundRect(rectF, radius, radius, tintPaint)
                drawBorder(canvas, radius)
            }
            QsbCapsuleStyle.FROSTED -> {
                drawBackdropFrosted(canvas, w, h)
                canvas.drawRoundRect(rectF, radius, radius, tintPaint)
                drawBorder(canvas, radius)
            }
            QsbCapsuleStyle.GLASS -> {
                drawBackdropGlass(canvas, w, h, radius)
                canvas.drawRoundRect(rectF, radius, radius, tintPaint)
                drawBorder(canvas, radius)
                // Specular top highlight rim inside glass mode only.
                val inset = highlightPaint.strokeWidth * 0.5f
                canvas.drawRoundRect(
                    inset, inset, w - inset, h - inset,
                    (radius - inset).coerceAtLeast(0f),
                    (radius - inset).coerceAtLeast(0f),
                    highlightPaint
                )
            }
        }

        canvas.restore()
    }

    private fun drawBorder(canvas: Canvas, radius: Float) {
        val inset = strokePaint.strokeWidth * 0.5f
        canvas.drawRoundRect(
            inset, inset, width - inset, height - inset,
            (radius - inset).coerceAtLeast(0f),
            (radius - inset).coerceAtLeast(0f),
            strokePaint
        )
    }

    private fun drawBackdropFrosted(canvas: Canvas, w: Int, h: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val source = backdropSourceRef?.get() ?: return
        if (!canvas.isHardwareAccelerated || !source.isAttachedToWindow || isCapturing) return

        drawCapturedWithEffect(canvas, source, w, h) {
            RenderEffect.createBlurEffect(
                BLUR_RADIUS_DP * density,
                BLUR_RADIUS_DP * density,
                Shader.TileMode.CLAMP
            )
        }
    }

    private fun drawBackdropGlass(canvas: Canvas, w: Int, h: Int, radius: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val source = backdropSourceRef?.get() ?: return
        if (!canvas.isHardwareAccelerated || !source.isAttachedToWindow || isCapturing) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            drawCapturedWithEffect(canvas, source, w, h) {
                createGlassRefractionEffect(w.toFloat(), h.toFloat(), radius)
            }
        } else {
            drawCapturedWithEffect(canvas, source, w, h) {
                RenderEffect.createBlurEffect(
                    FALLBACK_GLASS_BLUR_DP * density,
                    FALLBACK_GLASS_BLUR_DP * density,
                    Shader.TileMode.CLAMP
                )
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun drawCapturedWithEffect(
        canvas: Canvas,
        source: View,
        w: Int,
        h: Int,
        effectFactory: () -> RenderEffect
    ) {
        val node = (backdropNode as? RenderNode) ?: RenderNode("QsbCapsuleBackdrop").also {
            backdropNode = it
        }
        // Record a margin around the capsule so refraction/blur samples neighboring icon pixels cleanly.
        val sampleMargin = (SAMPLE_MARGIN_DP * density).toInt()
        val nodeW = w + sampleMargin * 2
        val nodeH = h + sampleMargin * 2

        getLocationInWindow(selfLocation)
        source.getLocationInWindow(sourceLocation)
        val dx = sourceLocation[0] - selfLocation[0] + sampleMargin
        val dy = sourceLocation[1] - selfLocation[1] + sampleMargin

        isCapturing = true
        try {
            node.setPosition(0, 0, nodeW, nodeH)
            val rec = node.beginRecording(nodeW, nodeH)
            rec.translate(dx.toFloat(), dy.toFloat())
            source.draw(rec)
            node.endRecording()

            node.setRenderEffect(effectFactory())
            canvas.save()
            canvas.translate(-sampleMargin.toFloat(), -sampleMargin.toFloat())
            canvas.drawRenderNode(node)
            canvas.restore()
        } catch (_: Throwable) {
            // Gracefully fall back to tint overlay if a OEM canvas rejects RenderNode draw.
        } finally {
            isCapturing = false
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createGlassRefractionEffect(w: Float, h: Float, radius: Float): RenderEffect {
        val shader = (refractionShader as? RuntimeShader)
            ?: RuntimeShader(QsbCapsuleShaders.ROUNDED_RECT_REFRACTION_WITH_DISPERSION_SHADER)
                .also { refractionShader = it }

        val sampleMargin = SAMPLE_MARGIN_DP * density
        val maxR = minOf(w, h) * 0.5f
        val r = radius.coerceAtMost(maxR)
        val refractionHeight = minOf(REFRACTION_HEIGHT_DP * density, maxR * 0.92f).coerceAtLeast(1f)
        val refractionAmount = -(REFRACTION_AMOUNT_DP * density)

        shader.setFloatUniform("size", w, h)
        shader.setFloatUniform("offset", -sampleMargin, -sampleMargin)
        shader.setFloatUniform("cornerRadii", floatArrayOf(r, r, r, r))
        shader.setFloatUniform("refractionHeight", refractionHeight)
        shader.setFloatUniform("refractionAmount", refractionAmount)
        shader.setFloatUniform("depthEffect", 0.35f)
        shader.setFloatUniform("chromaticAberration", 0.65f)

        val refractionEffect = RenderEffect.createRuntimeShaderEffect(shader, "content")
        val subtleBlur = RenderEffect.createBlurEffect(
            GLASS_SOFTEN_BLUR_DP * density,
            GLASS_SOFTEN_BLUR_DP * density,
            Shader.TileMode.CLAMP
        )
        return RenderEffect.createChainEffect(refractionEffect, subtleBlur)
    }

    companion object {
        private const val SAMPLE_MARGIN_DP = 18f
        private const val BLUR_RADIUS_DP = 18f
        private const val FALLBACK_GLASS_BLUR_DP = 10f
        private const val GLASS_SOFTEN_BLUR_DP = 1.6f
        private const val REFRACTION_HEIGHT_DP = 22f
        private const val REFRACTION_AMOUNT_DP = 16f

        /** Re-entrancy guard preventing recursive draws if a backdrop ancestor overlaps this view. */
        @Volatile
        private var isCapturing: Boolean = false
    }
}
