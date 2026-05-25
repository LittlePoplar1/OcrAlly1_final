package com.example.ocrally1.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import android.view.View

class HighlightView @JvmOverloads constructor(
    context: Context,
    attrs: android.util.AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val paint = Paint().apply {
        // 设置为半透明红色填充，更容易被看到
        color = Color.argb(100, 255, 0, 0)
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint().apply {
        // 2像素宽的白色边框
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        Log.d("HighlightView", "onDraw called with width: $width, height: $height") // 确认绘制被调用
        // 先画填充色
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        // 再画白色边框
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), borderPaint)
    }
}