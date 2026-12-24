package com.example.photofix

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import kotlin.math.sqrt

/**
 * 动态调色参数（Tone = 色调）：由拍摄时间 + 地点 + 图像内容算出，
 * 不再套固定滤镜串。四个参数对应 CSS 的 brightness/contrast/sepia/saturate。
 *
 * 关键：brightness（明暗）控制在 1.0 附近，避免高光溢出造成的发白蒙雾。
 */
data class Tone(
    val brightness: Float,   // 明暗，1f 为原样
    val contrast: Float,     // 对比度，1f 为原样
    val warmth: Float,       // 色温，正值偏暖（sepia），负值偏冷（色相旋转）
    val saturation: Float,   // 饱和度，1f 为原样
    val label: String        // 展示名
) {
    companion object {
        /**
         * 从四个滑杆整数进度构造 Tone，供手动调色用。
         * 进度范围（与布局 SeekBar 一致）：
         *   brightness 70~135 (÷100 → 0.70~1.35，1.00 原样)
         *   contrast   70~140 (÷100)
         *   warmth    -15~25  (÷100 → -0.15~0.25)
         *   saturation 60~140 (÷100)
         */
        fun fromSliders(brightness: Int, contrast: Int, warmth: Int, saturation: Int): Tone = Tone(
            brightness = (brightness / 100f).coerceIn(0.7f, 1.35f),
            contrast = (contrast / 100f).coerceIn(0.7f, 1.4f),
            warmth = (warmth / 100f).coerceIn(-0.15f, 0.25f),
            saturation = (saturation / 100f).coerceIn(0.6f, 1.4f),
            label = "手动"
        )
    }
}

object FilterEngine {

    /** 把四个通道打包成一个 ARGB 像素。显式加括号，避免 shl/or 同优先级左结合算错。 */
    private fun packArgb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    /**
     * 场景标签 + 拍摄时段 + 地点 → 动态计算调色参数。
     * 全部参数都限幅，避免极端值导致画面发白或死黑。
     */
    fun choose(hour: Int?, labels: List<String>, place: Place?): Pair<Tone, Float> {
        val tags = labels.map { it.lowercase() }

        // ① 时段决定基础明暗与色温：亮度压在 1.0 附近，杜绝发白
        var brightness = 1.02f
        var warmth = 0.06f
        var contrast = 1.08f
        var saturation = 1.05f
        var name = "自然"

        when {
            hour != null && (hour in 5..9 || hour in 16..19) -> {
                brightness = 1.00f; warmth = 0.18f; contrast = 1.06f; name = "晨昏暖调"
            }
            hour != null && (hour in 20..23 || hour in 0..4) -> {
                brightness = 0.98f; warmth = -0.06f; contrast = 1.12f; name = "夜色冷调"
            }
            hour != null && hour in 10..15 -> {
                brightness = 1.02f; warmth = 0.02f; contrast = 1.10f; name = "日间清透"
            }
        }

        // ② 内容标签微调：美食提饱和、人像降对比、植物提饱和
        when {
            tags.any { it in setOf("food", "fruit", "dessert", "coffee", "cake") } -> {
                saturation = 1.20f; contrast = 1.04f; name = "美食鲜明"
            }
            tags.any { it in setOf("person", "face", "human") } -> {
                contrast = 0.98f; warmth = (warmth + 0.06f).coerceAtMost(0.2f); name = "人像柔暖"
            }
            tags.any { it in setOf("flower", "plant", "garden", "nature") } -> {
                saturation = 1.15f; name = "花草鲜美"
            }
            tags.any { it in setOf("beach", "sea", "ocean", "sky", "sunset", "mountain") } -> {
                saturation = 1.12f; warmth = (warmth + 0.06f).coerceAtMost(0.2f); name = "风景开阔"
            }
            tags.any { it in setOf("building", "city", "street", "night") } -> {
                warmth = -0.04f; contrast = 1.12f; name = "城光冷调"
            }
        }

        // ③ 地点纬度参与：低纬（南方）偏暖，高纬（北方）偏冷，幅度很小只做微调
        if (place != null) {
            val latBias = when {
                place.lat < 23.0 -> 0.04f
                place.lat > 40.0 -> -0.04f
                else -> 0f
            }
            warmth = (warmth + latBias).coerceIn(-0.15f, 0.25f)
        }

        // ④ 统一限幅：亮度绝不越过 1.05，避免高光截断
        val tone = Tone(
            brightness = brightness.coerceIn(0.9f, 1.05f),
            contrast = contrast.coerceIn(0.9f, 1.15f),
            warmth = warmth.coerceIn(-0.15f, 0.25f),
            saturation = saturation.coerceIn(0.95f, 1.25f),
            label = name
        )
        return tone to 1f // strength 恒为 1，动态参数已是最终值，不再混合削弱
    }

    /** 换一版：在基础参数上做小幅轮换，改变色温与对比，避免回退到固定滤镜 */
    fun next(current: Tone, hour: Int?, labels: List<String>, place: Place?): Tone {
        val (base, _) = choose(hour, labels, place)
        val variants = listOf(
            base,
            base.copy(warmth = (base.warmth + 0.12f).coerceAtMost(0.25f), label = "${base.label}·暖"),
            base.copy(warmth = (base.warmth - 0.12f).coerceAtLeast(-0.15f), label = "${base.label}·冷"),
            base.copy(contrast = (base.contrast + 0.08f).coerceAtMost(1.15f), label = "${base.label}·硬")
        )
        val idx = variants.indexOfFirst {
            it.warmth == current.warmth && it.contrast == current.contrast && it.saturation == current.saturation
        }
        return variants[(idx + 1).coerceAtLeast(0) % variants.size]
    }

    /**
     * 第一层：动态参数 → 颜色矩阵，用系统 ColorMatrix 执行。
     * 第二层：叠加自写像素算法做"风格感"——暗角 + 轻颗粒 + 锐化。
     * 颗粒强度从 5 降到 1，消除"磨砂玻璃"观感。
     */
    fun apply(src: Bitmap, tone: Tone, strength: Float = 1f): Bitmap {
        val matrix = CssFilter.build(
            bright = tone.brightness,
            contra = tone.contrast,
            warmth = tone.warmth,
            satur = tone.saturation,
            hueDeg = 0f
        )
        val effective = CssFilter.mixWithIdentity(matrix, strength)

        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(effective))
        }
        Canvas(out).drawBitmap(src, 0f, 0f, paint)

        var result = vignette(out)
        result = sharpen(result)
        result = grain(result, 0.5f)
        return result
    }

    /**
     * Lightroom 预设全链路：
     *   颜色矩阵(con/sat/temp/tint/mono) → 曲线 LUT → 三向颜色分级 → 颗粒 → 锐化
     * 与 apply(Tone) 并行，互不干扰。黑白预设在矩阵阶段已 saturate(0)，
     * 之后的颜色分级仍可给黑白照片上淡色（如 Cyanotype 蓝晒）——这正是胶片预设的味道。
     */
    fun applyPreset(src: Bitmap, p: XmpPreset): Bitmap {
        // ① 颜色矩阵
        val effective = CssFilter.buildFromPreset(p)
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(effective))
        }
        Canvas(out).drawBitmap(src, 0f, 0f, paint)

        // ② 曲线 LUT（含分区明暗），一次像素遍历；同时做三向颜色分级
        val lut = CssFilter.buildLut(p.curve, p.hi, p.sh, p.wh, p.bk)
        val graded = curveAndGrade(out, lut, p)

        // ③ 锐化：先锐化干净的图像。用带阈值的 USM，避免后续颗粒被放大成"磨砂/脏脸"
        val sharpened = sharpen(graded)

        // ④ 颗粒：LR GrainAmount 0~100 → 标准差 0~1.2（大幅降低），亮部肤色自动衰减
        val grainAmount = p.grain / 100f * 1.2f
        return if (grainAmount > 0.05f) grain(sharpened, grainAmount) else sharpened
    }

    /**
     * 曲线 LUT 映射 + 三向颜色分级，合并为一次像素遍历。
     * 三向分级：按像素亮度落在暗部/中间调/高光，注入对应 hue 的淡色；
     * cgBlending（40~80）控制染色强度，cgBalance 微调分界点。
     */
    private fun curveAndGrade(src: Bitmap, lut: IntArray, p: XmpPreset): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        // 预计算三向染色目标 RGB（相对 128 的偏移）
        data class Tint(val dr: Int, val dg: Int, val db: Int, val strength: Float)
        fun tintOf(band: String): Tint? {
            val arr = p.cg[band] ?: return null
            val hue = arr[0].toFloat()
            val sat = arr[1]
            if (sat <= 0) return null
            val rgb = CssFilter.hsvToRgb(hue, 1f, 1f)
            val blend = (sat / 100f) * (p.cgBlending / 100f) * 0.55f
            return Tint(rgb[0] - 128, rgb[1] - 128, rgb[2] - 128, blend.coerceIn(0f, 0.6f))
        }
        val shadowTint = tintOf("s")
        val midTint = tintOf("m")
        val highTint = tintOf("h")
        val globalTint = tintOf("g")
        val balanceShift = p.cgBalance / 500f // -0.08~0.1，轻微移动暗/亮分界

        for (i in pixels.indices) {
            val c = pixels[i]
            var r = (c shr 16) and 0xFF
            var g = (c shr 8) and 0xFF
            var b = c and 0xFF

            // 曲线：对 RGB 各通道分别过 LUT
            r = lut[r]
            g = lut[g]
            b = lut[b]

            // 三向颜色分级：按亮度权重
            if (shadowTint != null || midTint != null || highTint != null || globalTint != null) {
                val lum = (r + g + b) / (3f * 255f)
                val hs = (0.5f + balanceShift).coerceIn(0.15f, 0.85f)
                val wS = ((hs - lum) / hs).coerceIn(0f, 1f)
                val wH = ((lum - hs) / (1f - hs)).coerceIn(0f, 1f)
                val wM = (1f - wS - wH).coerceIn(0f, 1f)

                fun apply(t: Tint?, weight: Float) {
                    if (t == null) return
                    val k = t.strength * weight
                    r = (r + t.dr * k).coerceIn(0f, 255f).toInt()
                    g = (g + t.dg * k).coerceIn(0f, 255f).toInt()
                    b = (b + t.db * k).coerceIn(0f, 255f).toInt()
                }
                apply(shadowTint, wS)
                apply(midTint, wM)
                apply(highTint, wH)
                apply(globalTint, 1f)
            }
            pixels[i] = packArgb((c shr 24) and 0xFF, r, g, b)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    /** 暗角：越靠边越暗，强度从 0.35 降到 0.18，避免边缘发灰 */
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
                val factor = (1.0 - 0.18 * dist * dist).coerceIn(0.0, 1.0).toFloat()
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

    /** 胶片颗粒：固定种子保证同一张照片每次结果一致。
     *  亮度加权：中间调颗粒最明显，高光（皮肤/人脸）与深阴影自动衰减，避免脸变"脏"。
     */
    private fun grain(src: Bitmap, amount: Float): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val random = java.util.Random(42)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r0 = (c shr 16) and 0xFF
            val g0 = (c shr 8) and 0xFF
            val b0 = c and 0xFF
            val lum = (r0 + g0 + b0) / 3f
            // 亮度中心约 110，离得越远颗粒越弱；下限 0.12 保留极轻的胶片质感
            val weight = (1f - kotlin.math.abs(lum - 110f) / 170f).coerceIn(0.12f, 1f)
            val noise = (random.nextGaussian() * amount * weight).toInt()
            val r = (r0 + noise).coerceIn(0, 255)
            val g = (g0 + noise).coerceIn(0, 255)
            val b = (b0 + noise).coerceIn(0, 255)
            pixels[i] = packArgb((c shr 24) and 0xFF, r, g, b)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    /**
     * 轻量锐化：带阈值的 USM（原图 + 0.35 × (原图 - 高斯模糊)）。
     * 只有真实边缘（差值 ≥ 3）才锐化，平坦区域的噪点不会被放大 ——
     * 旧的 5 倍拉普拉斯核会把颗粒放大成"磨砂/脏脸"，这是本次修复的关键。
     */
    private fun sharpen(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val input = IntArray(w * h)
        val output = IntArray(w * h)
        src.getPixels(input, 0, w, 0, 0, w, h)
        val amount = 0.35f
        val threshold = 3f
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                var br = 0f
                var bg = 0f
                var bb = 0f
                var wsum = 0f
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        val wt = when {
                            dx == 0 && dy == 0 -> 4f
                            dx == 0 || dy == 0 -> 2f
                            else -> 1f
                        }
                        val c = input[(y + dy) * w + (x + dx)]
                        br += ((c shr 16) and 0xFF) * wt
                        bg += ((c shr 8) and 0xFF) * wt
                        bb += (c and 0xFF) * wt
                        wsum += wt
                    }
                }
                br /= wsum
                bg /= wsum
                bb /= wsum
                val c0 = input[i]
                val sr = (c0 shr 16) and 0xFF
                val sg = (c0 shr 8) and 0xFF
                val sb = c0 and 0xFF
                val dr = sr - br
                val dg = sg - bg
                val db = sb - bb
                val kr = if (kotlin.math.abs(dr) >= threshold) (sr + amount * dr).toInt() else sr
                val kg = if (kotlin.math.abs(dg) >= threshold) (sg + amount * dg).toInt() else sg
                val kb = if (kotlin.math.abs(db) >= threshold) (sb + amount * db).toInt() else sb
                output[i] = packArgb(
                    (c0 shr 24) and 0xFF,
                    kr.coerceIn(0, 255),
                    kg.coerceIn(0, 255),
                    kb.coerceIn(0, 255)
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
