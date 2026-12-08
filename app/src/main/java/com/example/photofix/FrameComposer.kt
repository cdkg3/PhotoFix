package com.example.photofix

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

/** 相框模板：白边拍立得风格，底部放文案 + 日期地点滤镜信息 */
object FrameComposer {

    fun compose(photo: Bitmap, caption: String, footer: String): Bitmap {
        val pad = 48
        val bottom = 220
        val width = photo.width + pad * 2
        val height = photo.height + pad + bottom + pad
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        canvas.drawColor(Color.parseColor("#F4EFE6"))
        canvas.drawBitmap(photo, pad.toFloat(), pad.toFloat(), null)

        val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2A2622")
            textSize = 44f
        }
        canvas.drawText(caption, pad.toFloat(), (photo.height + pad + 96).toFloat(), captionPaint)

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#8A827A")
            textSize = 28f
        }
        canvas.drawText(footer, pad.toFloat(), (photo.height + pad + 158).toFloat(), footerPaint)
        return out
    }
}
