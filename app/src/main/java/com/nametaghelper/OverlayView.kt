package com.nametaghelper

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** Transparent full-screen view that draws a sharp-cornered red rectangle around each name tag. */
class OverlayView(context: Context) : View(context) {
    private val paint = Paint().apply {
        color = Color.RED
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * resources.displayMetrics.density
        strokeJoin = Paint.Join.MITER   // sharp corners
        strokeMiter = 10f
        isAntiAlias = false
    }

    @Volatile
    private var boxes: List<RectF> = emptyList()

    fun setBoxes(b: List<RectF>) {
        boxes = b
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        for (r in boxes) canvas.drawRect(r, paint)
    }
}
