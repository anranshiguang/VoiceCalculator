package com.example.voicecalculator

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View

/**
 * 标题栏左上角的小徽标：圆角方底 + 2×2 四颗运算符圆钮（− + ÷ =），
 * 右下角的等号用主题高亮色并带一圈柔光，跟参考图那种 App 图标一个意思。
 * 颜色全部取当前主题属性，白天 / 夜间 / 护眼各自一套配色。
 */
class CalcBadgeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val density = resources.displayMetrics.density

    private fun ac(attr: Int): Int {
        val tv = TypedValue()
        if (!context.theme.resolveAttribute(attr, tv, true)) return 0xFF1769FF.toInt()
        return if (tv.resourceId != 0) resources.getColor(tv.resourceId) else tv.data
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 外框：上下渐变圆角方底
        val radius = w * 0.235f
        rect.set(0f, 0f, w, h)
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f, 0f, 0f, h,
            ac(R.attr.vcBadgeBgTop), ac(R.attr.vcBadgeBgBottom),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.shader = null

        val cxL = w * 0.295f
        val cxR = w * 0.705f
        val cyT = h * 0.295f
        val cyB = h * 0.705f
        val cr = w * 0.205f

        val circleColor = ac(R.attr.vcBadgeCircle)
        paint.alpha = 255
        paint.color = circleColor
        canvas.drawCircle(cxL, cyT, cr, paint)
        canvas.drawCircle(cxR, cyT, cr, paint)
        canvas.drawCircle(cxL, cyB, cr, paint)

        // 右下角：高亮圆 + 外圈柔光
        val hiTop = ac(R.attr.vcBadgeHiTop)
        val hiBottom = ac(R.attr.vcBadgeHiBottom)
        val glow = ac(R.attr.vcBadgeGlow)
        // Paint 的 alpha 会乘到 shader 上，画半透明圆钮后必须恢复成 255
        paint.alpha = 255
        val glowColor = (glow and 0x00FFFFFF) or 0x99000000.toInt()
        paint.shader = RadialGradient(
            cxR, cyB, cr * 1.62f,
            intArrayOf(glowColor, glowColor and 0x00FFFFFF),
            floatArrayOf(0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cxR, cyB, cr * 1.62f, paint)
        paint.shader = LinearGradient(
            cxR, cyB - cr, cxR, cyB + cr,
            hiTop, hiBottom, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cxR, cyB, cr, paint)
        paint.shader = null
        paint.alpha = 255

        // 运算符：圆头白线
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = cr * 0.30f
        paint.color = ac(R.attr.vcBadgeSymbol)

        val bar = cr * 0.44f

        // −
        canvas.drawLine(cxL - bar, cyT, cxL + bar, cyT, paint)
        // +
        canvas.drawLine(cxR - bar, cyT, cxR + bar, cyT, paint)
        canvas.drawLine(cxR, cyT - bar, cxR, cyT + bar, paint)
        // ÷：横线 + 上下两点
        canvas.drawLine(cxL - bar, cyB, cxL + bar, cyB, paint)
        paint.style = Paint.Style.FILL
        val dot = cr * 0.115f
        canvas.drawCircle(cxL, cyB - cr * 0.36f, dot, paint)
        canvas.drawCircle(cxL, cyB + cr * 0.36f, dot, paint)

        // =：高亮色符号，两条横线
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = cr * 0.26f
        paint.color = ac(R.attr.vcBadgeHiSymbol)
        val eqBar = cr * 0.42f
        val eqGap = cr * 0.23f
        canvas.drawLine(cxR - eqBar, cyB - eqGap, cxR + eqBar, cyB - eqGap, paint)
        canvas.drawLine(cxR - eqBar, cyB + eqGap, cxR + eqBar, cyB + eqGap, paint)
    }
}
