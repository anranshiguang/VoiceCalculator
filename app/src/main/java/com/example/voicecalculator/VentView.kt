package com.example.voicecalculator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/**
 * 喇叭发音孔装饰：一排 45° 斜线，纯装饰，不接收点击、不参与计算。
 * 放在键盘末行 0 和小数点下面，用来填掉底部那条空白，
 * 等于号顺势加高到它的底边，三颗按钮就落在同一条线上。
 */
class VentView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2f * density
        // 颜色跟着主题走：白天浅灰蓝，夜间深灰蓝，免得夜里亮成一条白线
        val tv = android.util.TypedValue()
        color = if (context.theme.resolveAttribute(R.attr.vcVent, tv, true)) tv.data
        else Color.parseColor("#C6D4E8")
    }

    private val gap = 7.5f * density

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val h = height.toFloat()
        val w = width.toFloat()
        if (h <= 0f || w <= 0f) return
        // 从左边外侧开始往右排，末尾自然被右边界裁掉，看起来像打孔的面板
        var x = -h
        while (x < w) {
            canvas.drawLine(x, h, x + h, 0f, paint)
            x += gap
        }
    }
}
