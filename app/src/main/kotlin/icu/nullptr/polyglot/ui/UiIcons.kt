package icu.nullptr.polyglot.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.widget.ImageView
import kotlin.math.min

/**
 * Pure Canvas 24x24 vector icons with zero AndroidX / XML resource ID dependencies.
 * Works identically inside both the standalone manager App and YouTube's Xposed host process.
 */
object UiIcons {

    enum class Icon {
        HEADPHONES,
        BOOK,
        SYNC,
        SLIDERS,
        PLAY,
        EXTERNAL,
        SEARCH,
        CLOSE,
        PLUS,
        IMPORT,
        EXPORT,
        MORE,
        SPARKLES,
        VOLUME,
        CHECK,
        CHECK_CIRCLE,
        CIRCLE_OUTLINE,
        CHEVRON_RIGHT,
        CHEVRON_DOWN,
        CHEVRON_LEFT,
        SKIP_PREV,
        REPLAY,
        REPEAT,
        SKIP_NEXT,
        TRANSCRIPT,
        LAYERS,
        TRASH,
        CLIPBOARD,
        FLASHCARD,
        QUIZ,
        CHART,
        FILM,
        USER,
    }

    fun drawable(
        context: Context,
        icon: Icon,
        color: Int,
        sizeDp: Float = 20f,
        strokeDp: Float = 1.9f,
    ): VectorIconDrawable =
        VectorIconDrawable(
            icon = icon,
            iconColor = color,
            intrinsicPx = dp(context, sizeDp),
            strokeRatio = strokeDp / 24f,
        )

    fun imageView(
        context: Context,
        icon: Icon,
        color: Int,
        sizeDp: Float = 20f,
        strokeDp: Float = 1.9f,
    ): ImageView =
        ImageView(context).apply {
            setImageDrawable(drawable(context, icon, color, sizeDp, strokeDp))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }

    /** Crisp 4-color official Google "G" mark drawn purely on Canvas (zero bitmap/XML assets). */
    fun googleGDrawable(context: Context, sizeDp: Float = 18f): Drawable =
        GoogleGDrawable(dp(context, sizeDp))

    private class GoogleGDrawable(private val intrinsicPx: Int) : Drawable() {
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.BUTT
        }
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFF4285F4.toInt()
        }
        private val rect = RectF()

        override fun getIntrinsicWidth(): Int = intrinsicPx
        override fun getIntrinsicHeight(): Int = intrinsicPx

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val size = min(b.width(), b.height()).toFloat()
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val stroke = size * 0.205f
            val r = (size - stroke) * 0.48f
            arcPaint.strokeWidth = stroke
            rect.set(cx - r, cy - r, cx + r, cy + r)

            // Red (top-left to top-right)
            arcPaint.color = 0xFFEA4335.toInt()
            canvas.drawArc(rect, 212f, 108f, false, arcPaint)
            // Yellow (left)
            arcPaint.color = 0xFFFBBC05.toInt()
            canvas.drawArc(rect, 148f, 66f, false, arcPaint)
            // Green (bottom)
            arcPaint.color = 0xFF34A853.toInt()
            canvas.drawArc(rect, 40f, 110f, false, arcPaint)
            // Blue (right-lower arc + center horizontal bar)
            arcPaint.color = 0xFF4285F4.toInt()
            canvas.drawArc(rect, -8f, 52f, false, arcPaint)
            val barHalfH = stroke * 0.49f
            canvas.drawRect(cx, cy - barHalfH, cx + r + stroke * 0.49f, cy + barHalfH, barPaint)
        }

        override fun setAlpha(alpha: Int) {
            arcPaint.alpha = alpha
            barPaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            arcPaint.colorFilter = colorFilter
            barPaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    class VectorIconDrawable(
        private val icon: Icon,
        iconColor: Int,
        private val intrinsicPx: Int,
        private val strokeRatio: Float,
    ) : Drawable() {

        var color: Int = iconColor
            set(value) {
                if (field != value) {
                    field = value
                    invalidateSelf()
                }
            }

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        private val path = Path()
        private val rect = RectF()

        override fun getIntrinsicWidth(): Int = intrinsicPx
        override fun getIntrinsicHeight(): Int = intrinsicPx

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val size = min(b.width(), b.height()).toFloat()
            if (size <= 0f) return

            val save = canvas.save()
            val offsetX = b.left + (b.width() - size) * 0.5f
            val offsetY = b.top + (b.height() - size) * 0.5f
            canvas.translate(offsetX, offsetY)

            val u = size / 24f
            strokePaint.color = color
            strokePaint.strokeWidth = (size * strokeRatio).coerceAtLeast(1.5f)
            fillPaint.color = color

            path.reset()
            drawIcon(canvas, u)
            canvas.restoreToCount(save)
        }

        private fun drawIcon(c: Canvas, u: Float) {
            when (icon) {
                Icon.HEADPHONES -> {
                    rect.set(4f * u, 4f * u, 20f * u, 20f * u)
                    path.addArc(rect, 180f, 180f)
                    c.drawPath(path, strokePaint)
                    rect.set(3.5f * u, 12.5f * u, 7.5f * u, 19.5f * u)
                    c.drawRoundRect(rect, 2f * u, 2f * u, strokePaint)
                    rect.set(16.5f * u, 12.5f * u, 20.5f * u, 19.5f * u)
                    c.drawRoundRect(rect, 2f * u, 2f * u, strokePaint)
                }

                Icon.BOOK -> {
                    // Open book (Lucide book-open)
                    path.moveTo(12f * u, 6.5f * u)
                    path.cubicTo(10f * u, 5f * u, 6.5f * u, 4.8f * u, 3f * u, 5.5f * u)
                    path.lineTo(3f * u, 18.5f * u)
                    path.cubicTo(6.5f * u, 17.8f * u, 10f * u, 18f * u, 12f * u, 19.5f * u)
                    path.moveTo(12f * u, 6.5f * u)
                    path.cubicTo(14f * u, 5f * u, 17.5f * u, 4.8f * u, 21f * u, 5.5f * u)
                    path.lineTo(21f * u, 18.5f * u)
                    path.cubicTo(17.5f * u, 17.8f * u, 14f * u, 18f * u, 12f * u, 19.5f * u)
                    path.moveTo(12f * u, 6.5f * u)
                    path.lineTo(12f * u, 19.5f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.SYNC -> {
                    rect.set(4.5f * u, 4.5f * u, 19.5f * u, 19.5f * u)
                    path.addArc(rect, 205f, 130f)
                    path.moveTo(16f * u, 4.5f * u)
                    path.lineTo(19.5f * u, 8f * u)
                    path.lineTo(15.2f * u, 8.6f * u)

                    path.addArc(rect, 25f, 130f)
                    path.moveTo(8f * u, 19.5f * u)
                    path.lineTo(4.5f * u, 16f * u)
                    path.lineTo(8.8f * u, 15.4f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.SLIDERS -> {
                    c.drawLine(4f * u, 7f * u, 10f * u, 7f * u, strokePaint)
                    c.drawLine(14f * u, 7f * u, 20f * u, 7f * u, strokePaint)
                    c.drawCircle(12f * u, 7f * u, 2.2f * u, strokePaint)

                    c.drawLine(4f * u, 12f * u, 14f * u, 12f * u, strokePaint)
                    c.drawLine(18f * u, 12f * u, 20f * u, 12f * u, strokePaint)
                    c.drawCircle(16f * u, 12f * u, 2.2f * u, strokePaint)

                    c.drawLine(4f * u, 17f * u, 6f * u, 17f * u, strokePaint)
                    c.drawLine(10f * u, 17f * u, 20f * u, 17f * u, strokePaint)
                    c.drawCircle(8f * u, 17f * u, 2.2f * u, strokePaint)
                }

                Icon.PLAY -> {
                    path.moveTo(7.5f * u, 5.5f * u)
                    path.lineTo(18.5f * u, 12f * u)
                    path.lineTo(7.5f * u, 18.5f * u)
                    path.close()
                    c.drawPath(path, fillPaint)
                }

                Icon.EXTERNAL -> {
                    path.moveTo(7f * u, 17f * u)
                    path.lineTo(17f * u, 7f * u)
                    path.moveTo(9f * u, 7f * u)
                    path.lineTo(17f * u, 7f * u)
                    path.lineTo(17f * u, 15f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.SEARCH -> {
                    c.drawCircle(10.8f * u, 10.8f * u, 6.2f * u, strokePaint)
                    c.drawLine(15.4f * u, 15.4f * u, 19.8f * u, 19.8f * u, strokePaint)
                }

                Icon.CLOSE -> {
                    c.drawLine(6.5f * u, 6.5f * u, 17.5f * u, 17.5f * u, strokePaint)
                    c.drawLine(17.5f * u, 6.5f * u, 6.5f * u, 17.5f * u, strokePaint)
                }

                Icon.PLUS -> {
                    c.drawLine(12f * u, 5.5f * u, 12f * u, 18.5f * u, strokePaint)
                    c.drawLine(5.5f * u, 12f * u, 18.5f * u, 12f * u, strokePaint)
                }

                Icon.IMPORT -> {
                    path.moveTo(12f * u, 4.5f * u)
                    path.lineTo(12f * u, 14.5f * u)
                    path.moveTo(8f * u, 10.8f * u)
                    path.lineTo(12f * u, 14.8f * u)
                    path.lineTo(16f * u, 10.8f * u)
                    path.moveTo(4.5f * u, 16.5f * u)
                    path.lineTo(4.5f * u, 18.5f * u)
                    path.quadTo(4.5f * u, 19.5f * u, 5.5f * u, 19.5f * u)
                    path.lineTo(18.5f * u, 19.5f * u)
                    path.quadTo(19.5f * u, 19.5f * u, 19.5f * u, 18.5f * u)
                    path.lineTo(19.5f * u, 16.5f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.EXPORT -> {
                    path.moveTo(12f * u, 14.5f * u)
                    path.lineTo(12f * u, 4.5f * u)
                    path.moveTo(8f * u, 8.2f * u)
                    path.lineTo(12f * u, 4.2f * u)
                    path.lineTo(16f * u, 8.2f * u)
                    path.moveTo(4.5f * u, 16.5f * u)
                    path.lineTo(4.5f * u, 18.5f * u)
                    path.quadTo(4.5f * u, 19.5f * u, 5.5f * u, 19.5f * u)
                    path.lineTo(18.5f * u, 19.5f * u)
                    path.quadTo(19.5f * u, 19.5f * u, 19.5f * u, 18.5f * u)
                    path.lineTo(19.5f * u, 16.5f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.MORE -> {
                    c.drawCircle(6f * u, 12f * u, 1.6f * u, fillPaint)
                    c.drawCircle(12f * u, 12f * u, 1.6f * u, fillPaint)
                    c.drawCircle(18f * u, 12f * u, 1.6f * u, fillPaint)
                }

                Icon.SPARKLES -> {
                    // Clean 4-point star + mini star
                    path.moveTo(11f * u, 4f * u)
                    path.quadTo(11f * u, 11f * u, 18f * u, 11f * u)
                    path.quadTo(11f * u, 11f * u, 11f * u, 18f * u)
                    path.quadTo(11f * u, 11f * u, 4f * u, 11f * u)
                    path.quadTo(11f * u, 11f * u, 11f * u, 4f * u)
                    c.drawPath(path, strokePaint)
                    c.drawLine(18.5f * u, 15.5f * u, 18.5f * u, 20.5f * u, strokePaint)
                    c.drawLine(16f * u, 18f * u, 21f * u, 18f * u, strokePaint)
                }

                Icon.VOLUME -> {
                    path.moveTo(4.5f * u, 9.5f * u)
                    path.lineTo(8f * u, 9.5f * u)
                    path.lineTo(12.5f * u, 5.5f * u)
                    path.lineTo(12.5f * u, 18.5f * u)
                    path.lineTo(8f * u, 14.5f * u)
                    path.lineTo(4.5f * u, 14.5f * u)
                    path.close()
                    c.drawPath(path, strokePaint)

                    path.reset()
                    rect.set(12.5f * u, 8.5f * u, 16.5f * u, 15.5f * u)
                    path.addArc(rect, -55f, 110f)
                    rect.set(14f * u, 6f * u, 20f * u, 18f * u)
                    path.addArc(rect, -55f, 110f)
                    c.drawPath(path, strokePaint)
                }

                Icon.CHECK -> {
                    path.moveTo(5f * u, 12.5f * u)
                    path.lineTo(9.8f * u, 17.2f * u)
                    path.lineTo(19f * u, 7.5f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.CHECK_CIRCLE -> {
                    c.drawCircle(12f * u, 12f * u, 8.5f * u, strokePaint)
                    path.moveTo(8.3f * u, 12.2f * u)
                    path.lineTo(11f * u, 14.9f * u)
                    path.lineTo(16f * u, 9.6f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.CIRCLE_OUTLINE -> {
                    c.drawCircle(12f * u, 12f * u, 8.5f * u, strokePaint)
                }

                Icon.CHEVRON_RIGHT -> {
                    path.moveTo(9.5f * u, 6.5f * u)
                    path.lineTo(15f * u, 12f * u)
                    path.lineTo(9.5f * u, 17.5f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.CHEVRON_DOWN -> {
                    path.moveTo(6.5f * u, 9.5f * u)
                    path.lineTo(12f * u, 15f * u)
                    path.lineTo(17.5f * u, 9.5f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.CHEVRON_LEFT -> {
                    path.moveTo(14.5f * u, 6.5f * u)
                    path.lineTo(9f * u, 12f * u)
                    path.lineTo(14.5f * u, 17.5f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.SKIP_PREV -> {
                    c.drawLine(6f * u, 6f * u, 6f * u, 18f * u, strokePaint)
                    path.moveTo(17.5f * u, 6.2f * u)
                    path.lineTo(9.2f * u, 12f * u)
                    path.lineTo(17.5f * u, 17.8f * u)
                    path.close()
                    c.drawPath(path, strokePaint)
                }

                Icon.SKIP_NEXT -> {
                    c.drawLine(18f * u, 6f * u, 18f * u, 18f * u, strokePaint)
                    path.moveTo(6.5f * u, 6.2f * u)
                    path.lineTo(14.8f * u, 12f * u)
                    path.lineTo(6.5f * u, 17.8f * u)
                    path.close()
                    c.drawPath(path, strokePaint)
                }

                Icon.REPLAY -> {
                    rect.set(5f * u, 5.5f * u, 19f * u, 19.5f * u)
                    path.addArc(rect, -85f, 295f)
                    path.moveTo(11.5f * u, 3.2f * u)
                    path.lineTo(8.2f * u, 5.8f * u)
                    path.lineTo(11.8f * u, 8.3f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.REPEAT -> {
                    path.moveTo(17f * u, 4f * u)
                    path.lineTo(20f * u, 7f * u)
                    path.lineTo(17f * u, 10f * u)
                    path.moveTo(4f * u, 11f * u)
                    path.lineTo(4f * u, 9.5f * u)
                    path.quadTo(4f * u, 7f * u, 6.5f * u, 7f * u)
                    path.lineTo(20f * u, 7f * u)

                    path.moveTo(7f * u, 20f * u)
                    path.lineTo(4f * u, 17f * u)
                    path.lineTo(7f * u, 14f * u)
                    path.moveTo(20f * u, 13f * u)
                    path.lineTo(20f * u, 14.5f * u)
                    path.quadTo(20f * u, 17f * u, 17.5f * u, 17f * u)
                    path.lineTo(4f * u, 17f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.TRANSCRIPT -> {
                    c.drawLine(4.5f * u, 6.5f * u, 19.5f * u, 6.5f * u, strokePaint)
                    c.drawLine(4.5f * u, 12f * u, 15.5f * u, 12f * u, strokePaint)
                    c.drawLine(4.5f * u, 17.5f * u, 18f * u, 17.5f * u, strokePaint)
                }

                Icon.LAYERS -> {
                    path.moveTo(12f * u, 4.2f * u)
                    path.lineTo(20f * u, 8.5f * u)
                    path.lineTo(12f * u, 12.8f * u)
                    path.lineTo(4f * u, 8.5f * u)
                    path.close()
                    path.moveTo(4f * u, 13.2f * u)
                    path.lineTo(12f * u, 17.5f * u)
                    path.lineTo(20f * u, 13.2f * u)
                    path.moveTo(4f * u, 17f * u)
                    path.lineTo(12f * u, 21f * u)
                    path.lineTo(20f * u, 17f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.TRASH -> {
                    c.drawLine(4.5f * u, 6.5f * u, 19.5f * u, 6.5f * u, strokePaint)
                    path.moveTo(9f * u, 6.5f * u)
                    path.lineTo(9f * u, 4.8f * u)
                    path.quadTo(9f * u, 4f * u, 10f * u, 4f * u)
                    path.lineTo(14f * u, 4f * u)
                    path.quadTo(15f * u, 4f * u, 15f * u, 4.8f * u)
                    path.lineTo(15f * u, 6.5f * u)

                    path.moveTo(6.8f * u, 6.5f * u)
                    path.lineTo(7.5f * u, 18.5f * u)
                    path.quadTo(7.6f * u, 19.8f * u, 9f * u, 19.8f * u)
                    path.lineTo(15f * u, 19.8f * u)
                    path.quadTo(16.4f * u, 19.8f * u, 16.5f * u, 18.5f * u)
                    path.lineTo(17.2f * u, 6.5f * u)
                    c.drawPath(path, strokePaint)
                }

                Icon.CLIPBOARD -> {
                    rect.set(6f * u, 5.5f * u, 18f * u, 20f * u)
                    c.drawRoundRect(rect, 2f * u, 2f * u, strokePaint)
                    rect.set(9f * u, 3.8f * u, 15f * u, 7f * u)
                    c.drawRoundRect(rect, 1.2f * u, 1.2f * u, strokePaint)
                }

                Icon.FLASHCARD -> {
                    rect.set(3.8f * u, 6.5f * u, 17.5f * u, 18.8f * u)
                    c.drawRoundRect(rect, 2.2f * u, 2.2f * u, strokePaint)
                    path.moveTo(7.2f * u, 6.5f * u)
                    path.lineTo(7.2f * u, 5.2f * u)
                    path.quadTo(7.2f * u, 4f * u, 8.6f * u, 4f * u)
                    path.lineTo(18.8f * u, 4f * u)
                    path.quadTo(20.2f * u, 4f * u, 20.2f * u, 5.4f * u)
                    path.lineTo(20.2f * u, 14.8f * u)
                    path.quadTo(20.2f * u, 16f * u, 18.8f * u, 16f * u)
                    path.lineTo(17.5f * u, 16f * u)
                    c.drawPath(path, strokePaint)
                    c.drawLine(7.2f * u, 11.2f * u, 14f * u, 11.2f * u, strokePaint)
                    c.drawLine(7.2f * u, 14.5f * u, 11.6f * u, 14.5f * u, strokePaint)
                }

                Icon.QUIZ -> {
                    c.drawCircle(12f * u, 12f * u, 8.5f * u, strokePaint)
                    path.moveTo(9.4f * u, 9.4f * u)
                    path.cubicTo(9.4f * u, 7.6f * u, 14.6f * u, 7.6f * u, 14.6f * u, 9.8f * u)
                    path.cubicTo(14.6f * u, 11.4f * u, 12f * u, 11.6f * u, 12f * u, 13.5f * u)
                    c.drawPath(path, strokePaint)
                    c.drawCircle(12f * u, 16.6f * u, 1.05f * u, fillPaint)
                }

                Icon.CHART -> {
                    c.drawLine(4.5f * u, 19.2f * u, 19.5f * u, 19.2f * u, strokePaint)
                    rect.set(5.8f * u, 12.5f * u, 8.8f * u, 19.2f * u)
                    c.drawRoundRect(rect, 0.9f * u, 0.9f * u, strokePaint)
                    rect.set(10.5f * u, 8.5f * u, 13.5f * u, 19.2f * u)
                    c.drawRoundRect(rect, 0.9f * u, 0.9f * u, strokePaint)
                    rect.set(15.2f * u, 5.2f * u, 18.2f * u, 19.2f * u)
                    c.drawRoundRect(rect, 0.9f * u, 0.9f * u, strokePaint)
                }

                Icon.FILM -> {
                    rect.set(3.8f * u, 5.2f * u, 20.2f * u, 18.8f * u)
                    c.drawRoundRect(rect, 2f * u, 2f * u, strokePaint)
                    c.drawLine(8f * u, 5.2f * u, 8f * u, 18.8f * u, strokePaint)
                    c.drawLine(16f * u, 5.2f * u, 16f * u, 18.8f * u, strokePaint)
                    c.drawLine(3.8f * u, 9.8f * u, 8f * u, 9.8f * u, strokePaint)
                    c.drawLine(3.8f * u, 14.2f * u, 8f * u, 14.2f * u, strokePaint)
                    c.drawLine(16f * u, 9.8f * u, 20.2f * u, 9.8f * u, strokePaint)
                    c.drawLine(16f * u, 14.2f * u, 20.2f * u, 14.2f * u, strokePaint)
                }

                Icon.USER -> {
                    c.drawCircle(12f * u, 8.4f * u, 3.6f * u, strokePaint)
                    path.moveTo(5.2f * u, 19.2f * u)
                    path.cubicTo(5.2f * u, 15.2f * u, 18.8f * u, 15.2f * u, 18.8f * u, 19.2f * u)
                    c.drawPath(path, strokePaint)
                }
            }
        }

        override fun setAlpha(alpha: Int) {
            strokePaint.alpha = alpha
            fillPaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            strokePaint.colorFilter = colorFilter
            fillPaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
