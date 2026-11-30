package no.dte2503.volunteer.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import kotlin.math.roundToInt

internal fun mapMarker(context: Context, label: String, color: Int, selected: Boolean, facility: Boolean, outdoor: Boolean = true): BitmapDrawable {
    val density = context.resources.displayMetrics.density
    val size = ((if (outdoor) { if (selected) 66 else 56 } else { if (selected) 58 else 48 }) * density).roundToInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val border = 2f * density
    val bounds = RectF(border, border, size - border, size - border)
    fun shape() { if (facility) canvas.drawRoundRect(bounds, 10 * density, 10 * density, paint) else canvas.drawOval(bounds, paint) }
    paint.color = 0xFF101828.toInt()
    shape()
    bounds.inset(1.5f * density, 1.5f * density)
    paint.color = if (selected) 0xFFFFD400.toInt() else Color.WHITE
    shape()
    bounds.inset((if (selected) 5 else 3) * density, (if (selected) 5 else 3) * density)
    paint.color = color
    shape()
    paint.color = Color.WHITE
    paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    paint.textAlign = Paint.Align.CENTER
    paint.textSize = (if (label.length > 2) 13 else if (outdoor) 19 else 16) * density
    canvas.drawText(label, size / 2f, size / 2f - (paint.ascent() + paint.descent()) / 2, paint)
    return BitmapDrawable(context.resources, bitmap)
}
