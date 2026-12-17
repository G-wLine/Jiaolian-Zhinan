package com.example.jiaolian

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.*
import android.widget.*


/** UI 工具：rpx→px 转换 + 小程序配色 + 创建 View 辅助 */
object Ui {
    // 小程序 750rpx = 屏宽。以 360dp 基准：1rpx ≈ 0.48dp
    var scale = 1f
    fun init(ctx: Context) {
        val w = ctx.resources.displayMetrics.widthPixels
        val density = ctx.resources.displayMetrics.density
        scale = w / 750f // 1rpx 对应的 px 数
        dm = ctx.resources.displayMetrics
    }
    lateinit var dm: android.util.DisplayMetrics
    fun rpx(v: Float): Int = (v * scale).toInt()
    fun rpx(v: Int): Int = rpx(v.toFloat())
    fun dp(v: Float): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, dm).toInt()
    /** 状态栏高度（内容延伸到状态栏下时用作顶部padding） */
    var statusBarHeight = 0

    // 配色（来自小程序 wxss）
    val BLUE = Color.parseColor("#1a73e8")
    val HERO_BLUE = Color.parseColor("#1a73e8") // hero与状态栏统一色
    val BLUE2 = Color.parseColor("#3f8ef7")
    val TEXT = Color.parseColor("#1f2329")
    val TEXT2 = Color.parseColor("#3c4043")
    val MUTED = Color.parseColor("#8a9099")
    val HINT = Color.parseColor("#a0a6ad")
    val BG = Color.parseColor("#f2f5f9")
    val WHITE = Color.WHITE
    val BORDER = Color.parseColor("#e3e8ef")
    val LIGHTBLUE = Color.parseColor("#e8f1ff")
    val RED = Color.parseColor("#E21836")

    /** 与首页相同的蓝色渐变 */
    fun gradientBlue() = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(HERO_BLUE, BLUE2))

    fun rounded(color: Int, radiusRpx: Float, stroke: Int = 0, strokeColor: Int = BORDER): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = rpx(radiusRpx).toFloat()
        if (stroke > 0) g.setStroke(rpx(stroke.toFloat()), strokeColor)
        return g
    }

    fun text(ctx: Context, content: String, sizeRpx: Float, color: Int = TEXT, bold: Boolean = false): TextView =
        TextView(ctx).apply {
            text = content
            setTextSize(TypedValue.COMPLEX_UNIT_PX, rpx(sizeRpx).toFloat())
            setTextColor(color)
            if (bold) paint.isFakeBoldText = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

    fun linear(ctx: Context, vertical: Boolean = true): LinearLayout = LinearLayout(ctx).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
    }

    fun margins(v: View, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) {
        (v.layoutParams as? LinearLayout.LayoutParams)?.setMargins(l, t, r, b)
    }
    fun paddings(v: View, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) = v.setPadding(l, t, r, b)
}

/** 自动换行流式布局（替代 flex-wrap，用于筛选chip行） */
class FlowLayout @JvmOverloads constructor(
    context: android.content.Context, attrs: android.util.AttributeSet? = null
) : android.view.ViewGroup(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthSize = android.view.View.MeasureSpec.getSize(widthMeasureSpec)
        val maxW = widthSize - paddingLeft - paddingRight
        var lineW = 0; var lineH = 0; var totalH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == android.view.View.GONE) continue
            measureChildWithMargins(c, widthMeasureSpec, 0, heightMeasureSpec, 0)
            val lp = c.layoutParams as MarginLayoutParams
            val cw = c.measuredWidth + lp.leftMargin + lp.rightMargin
            val ch = c.measuredHeight + lp.topMargin + lp.bottomMargin
            if (lineW + cw > maxW && lineW > 0) { totalH += lineH; lineW = cw; lineH = ch }
            else { lineW += cw; lineH = maxOf(lineH, ch) }
        }
        totalH += lineH
        setMeasuredDimension(widthSize, totalH + paddingTop + paddingBottom)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l - paddingLeft - paddingRight
        var x = paddingLeft; var y = paddingTop; var lineH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == android.view.View.GONE) continue
            val lp = c.layoutParams as MarginLayoutParams
            val cw = c.measuredWidth; val ch = c.measuredHeight
            val mw = cw + lp.leftMargin + lp.rightMargin
            if (x + mw > paddingLeft + maxW && x > paddingLeft) { x = paddingLeft; y += lineH; lineH = 0 }
            c.layout(x + lp.leftMargin, y + lp.topMargin, x + lp.leftMargin + cw, y + lp.topMargin + ch)
            x += mw; lineH = maxOf(lineH, ch + lp.topMargin + lp.bottomMargin)
        }
    }
    override fun generateDefaultLayoutParams(): LayoutParams = MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
    override fun generateLayoutParams(p: LayoutParams?): LayoutParams = MarginLayoutParams(p)
    override fun checkLayoutParams(p: LayoutParams?): Boolean = p is MarginLayoutParams
}

/** 环形进度（对齐小程序 conic-gradient 进度环） */
class CircleProgressView @JvmOverloads constructor(
    context: android.content.Context, attrs: android.util.AttributeSet? = null
) : android.view.View(context, attrs) {
    var progress = 0f
        set(v) { field = v.coerceIn(0f, 100f); invalidate() }
    private val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; color = Color.parseColor("#e8f0fe")
        strokeWidth = Ui.rpx(6f).toFloat()
    }
    private val fgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; color = Color.parseColor("#1a73e8")
        strokeWidth = Ui.rpx(6f).toFloat(); strokeCap = android.graphics.Paint.Cap.ROUND
    }
    override fun onDraw(canvas: android.graphics.Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = (minOf(width, height) - fgPaint.strokeWidth) / 2f
        canvas.drawCircle(cx, cy, r, bgPaint)
        if (progress > 0f) {
            val rect = android.graphics.RectF(cx - r, cy - r, cx + r, cy + r)
            canvas.drawArc(rect, -90f, 360f * progress / 100f, false, fgPaint)
        }
    }
}
