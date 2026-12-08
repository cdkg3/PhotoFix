package com.example.photofix

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import kotlin.math.sqrt

enum class Style(val label: String) {
    WARM("暖阳"), FILM("胶片"), MONO("黑白"), JAPAN("日系"), COOL("冷调")
}

object FilterEngine {

    /**
     * 把四个通道打包成一个 ARGB 像素。
     * 必须显式加括号：Kotlin 的 shl/or 是同优先级中缀函数，左结合，
     * 不括号会把位移累加到前面所有结果上，导致颜色错乱。
     */
    private fun packArgb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    /** 场景标签 + 拍摄时段 → 选滤镜和强度 */
    fun choose(hour: Int?, labels: List<String>): Pair<Style, Float> {
        val tags = labels.map { it.lowercase() }
        val style = when {
            tags.any { it in setOf("beach", "sea", "ocean", "sky", "sunset", "mountain") } -> Style.WARM
            tags.any { it in setOf("food", "fruit", "dessert", "coffee", "cake") } -> Style.WARM
            tags.any { it in setOf("flower", "plant", "garden", "nature") } -> Style.JAPAN
            tags.any { it in setOf("building", "city", "street", "night") } -> Style.COOL
            tags.any { it in setOf("person", "face", "human") } -> Style.JAPAN
            hour != null && (hour in 5..9 || hour in 16..19) -> Style.WARM   // 清晨/黄昏偏暖
            hour != null && (hour in 20..23 || hour in 0..4) -> Style.COOL   // 夜晚偏冷
            else -> Style.JAPAN
        }
        return style to 0.6f // 强度宁低勿高
    }

    /**
     * 第一层：用系统自带 ColorMatrix 做基础调色（每个预设是一组 4x5 颜色矩阵）。
     * 第二层：叠加自写像素算法做系统做不出的"风格感"——暗角 + 颗粒 + 锐化。
     */
    fun apply(src: Bitmap, style: Style, strength: Float): Bitmap {
        val matrix = when (style) {
            Style.WARM -> floatArrayOf(
                1.08f, 0f, 0f, 0f, 8f,
                0f, 1.03f, 0f, 0f, 3f,
                0f, 0f, 0.95f, 0f, -4f,
                0f, 0f, 0f, 1f, 0f
            )
            Style.FILM -> floatArrayOf(
                1.10f, 0f, 0f, 0f, 6f,
                0f, 1.05f, 0f, 0f, 2f,
                0f, 0f, 0.90f, 0f, -6f,
                0f, 0f, 0f, 1f, 0f
            )
            Style.JAPAN -> floatArrayOf(
                1.03f, 0f, 0f, 0f, 6f,
                0f, 1.02f, 0f, 0f, 6f,
                0f, 0f, 1.02f, 0f, 6f,
                0f, 0f, 0f, 1f, 0f
            )
            Style.COOL -> floatArrayOf(
                0.95f, 0f, 0f, 0f, -4f,
                0f, 1.00f, 0f, 0f, 0f,
                0f, 0f, 1.10f, 0f, 8f,
                0f, 0f, 0f, 1f, 0f
            )
            Style.MONO -> floatArrayOf(
                0.33f, 0.33f, 0.33f, 0f, 0f,
                0.33f, 0.33f, 0.33f, 0f, 0f,
                0.33f, 0.33f, 0.33f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        }

        // 按强度把矩阵向单位矩阵插值，避免滤镜过重
        val blended = FloatArray(20) { i ->
            val identity = if (i % 6 == 0) 1f else 0f
            identity + (matrix[i] - identity) * strength
        }

        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(blended))
        }
        Canvas(out).drawBitmap(src, 0f, 0f, paint)

        // 内置补充算法：暗角 + 颗粒 + 锐化
        var result = vignette(out)
        result = grain(result)
        result = sharpen(result)
        return result
    }

    /** 暗角：越靠边越暗 */
    private fun vignette(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val cx = w / 2f
        val cy = h / 2f
        val maxDist = sqrt(cx * cx + cy * cy)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                val c = pixels[i]
                val dist = sqrt((x - cx) * (x - cx) + (y - cy) * (y - cy)) / maxDist
                val factor = (1.0 - 0.35 * dist * dist).coerceIn(0.0, 1.0).toFloat()
                pixels[i] = packArgb(
                    (c shr 24) and 0xFF,
                    (((c shr 16) and 0xFF) * factor).toInt(),
                    (((c shr 8) and 0xFF) * factor).toInt(),
                    ((c and 0xFF) * factor).toInt()
                )
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    /** 胶片颗粒：固定种子保证同一张照片每次结果一致 */
    private fun grain(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val random = java.util.Random(42)
        for (i in pixels.indices) {
            val c = pixels[i]
            val noise = (random.nextGaussian() * 5).toInt()
            val r = (((c shr 16) and 0xFF) + noise).coerceIn(0, 255)
            val g = (((c shr 8) and 0xFF) + noise).coerceIn(0, 255)
            val b = ((c and 0xFF) + noise).coerceIn(0, 255)
            pixels[i] = packArgb((c shr 24) and 0xFF, r, g, b)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    /** 锐化：3x3 卷积核 */
    private fun sharpen(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val input = IntArray(w * h)
        val output = IntArray(w * h)
        src.getPixels(input, 0, w, 0, 0, w, h)
        val kernel = floatArrayOf(0f, -1f, 0f, -1f, 5f, -1f, 0f, -1f, 0f)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                var r = 0f
                var g = 0f
                var b = 0f
                var k = 0
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val c = input[(y + dy) * w + (x + dx)]
                        val weight = kernel[k++]
                        r += ((c shr 16) and 0xFF) * weight
                        g += ((c shr 8) and 0xFF) * weight
                        b += (c and 0xFF) * weight
                    }
                }
                val a = (input[y * w + x] shr 24) and 0xFF
                output[y * w + x] = packArgb(
                    a,
                    r.toInt().coerceIn(0, 255),
                    g.toInt().coerceIn(0, 255),
                    b.toInt().coerceIn(0, 255)
                )
            }
        }
        // 边缘一圈直接复制，避免黑边
        for (x in 0 until w) {
            output[x] = input[x]
            output[(h - 1) * w + x] = input[(h - 1) * w + x]
        }
        for (y in 0 until h) {
            output[y * w] = input[y * w]
            output[y * w + w - 1] = input[y * w + w - 1]
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(output, 0, w, 0, 0, w, h)
        return out
    }
}
