package com.example.voicecalculator

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.widget.TextView

/**
 * 按键文字控件。
 *
 * 默认只画一遍文字（不做多层浮雕，避免笔画发糊）；另有两条小能力：
 * 1. textYOffset：整体上下微调（大号符号的字框比按键高，居中会偏）；
 * 2. keyGlyph：用矢量画符号。删除键的「⌫」是字库里最细的一档线条，
 *    和旁边 48sp 的数字相比显得单薄，所以自己画一个粗细统一的删除符号。
 */
class KeyTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.textViewStyle
) : TextView(context, attrs, defStyleAttr) {

    private var textYOffset: Float = 0f
    private var glyph: String? = null

    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        attrs?.let {
            val a = context.obtainStyledAttributes(it, R.styleable.KeyTextView)
            textYOffset = a.getDimension(R.styleable.KeyTextView_textYOffset, 0f)
            glyph = a.getString(R.styleable.KeyTextView_keyGlyph)
            a.recycle()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (glyph == BACKSPACE) {
            drawBackspace(canvas)
            return
        }
        if (textYOffset == 0f) {
            super.onDraw(canvas)
            return
        }
        // 大号符号的字框比按键高，居中会略微偏下，这里整体微调一点
        val s = canvas.save()
        canvas.translate(0f, textYOffset)
        super.onDraw(canvas)
        canvas.restoreToCount(s)
    }

    /** 左尖右方的删除符号：外框 + 中间的叉，线宽固定，和数字一样有分量 */
    private fun drawBackspace(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        glyphPaint.color = currentTextColor
        glyphPaint.strokeWidth = 3.2f * resources.displayMetrics.density

        val gw = h * 0.66f          // 符号总宽
        val gh = h * 0.44f          // 符号高度
        val x0 = cx - gw / 2f       // 左尖
        val x1 = cx + gw / 2f       // 右边
        val y0 = cy - gh / 2f
        val y1 = cy + gh / 2f
        val x2 = x0 + gh * 0.52f    // 斜边与上下边的交点

        val path = Path().apply {
            moveTo(x0, cy)
            lineTo(x2, y0)
            lineTo(x1, y0)
            lineTo(x1, y1)
            lineTo(x2, y1)
            close()
        }
        canvas.drawPath(path, glyphPaint)

        // 里面的叉，收得比外框小一圈，视觉上不顶边
        val inset = gw * 0.16f
        val insetY = gh * 0.24f
        canvas.drawLine(x2 + inset, y0 + insetY, x1 - inset, y1 - insetY, glyphPaint)
        canvas.drawLine(x2 + inset, y1 - insetY, x1 - inset, y0 + insetY, glyphPaint)
    }

    private companion object {
        const val BACKSPACE = "backspace"
    }
}
