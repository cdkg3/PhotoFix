package com.example.photofix

import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 构图规则裁剪引擎。
 *
 * 落地的构图技巧（检索结论里"可落地"的那部分）：
 *  - 三分法：人像主体（脸/眼）对齐上 1/3 交点；风光主体对齐左/右 1/3，另一侧留白；
 *  - 对称：建筑/城市主体居中对齐；
 *  - 中心细节优先：没有主体框时，用拉普拉斯边缘能量重心定位画面最"抓眼"的区域；
 *  - 场景门控：人像禁用侧三分（不会把人挤到角落），美食居中突出色彩。
 *
 * 不做的（需要更重的能力，收益低）：引导线、框架式、黄金螺旋、地平线精确检测。
 *
 * 输出比例跟随原图方向：横图裁 4:3，竖图裁 3:4，不强行改横竖。
 */
object CropEngine {

    data class Plan(val left: Int, val top: Int, val width: Int, val height: Int, val mode: String)

    /** 直接裁剪；如果原图比例已接近目标，原样返回，不做无意义处理。 */
    fun crop(src: Bitmap, subject: Rect?, labels: List<String>): Bitmap {
        val p = plan(src, subject, labels)
        if (p.width == src.width && p.height == src.height) return src
        return Bitmap.createBitmap(src, p.left, p.top, p.width, p.height)
    }

    /** 自动裁剪计划转成矩形，作为手势裁剪 View 的初始框。 */
    fun initialRect(
        src: Bitmap, subject: Rect?, labels: List<String>,
        face: FaceDetector.FaceInfo? = null
    ): Rect {
        val p = plan(src, subject, labels, face)
        return Rect(p.left, p.top, p.left + p.width, p.top + p.height)
    }

    /** 按用户手动确认的裁剪框执行裁剪；框已由 View 限位，这里再做一次安全夹取。 */
    fun cropManual(src: Bitmap, rect: Rect): Bitmap {
        val l = rect.left.coerceIn(0, src.width - 1)
        val t = rect.top.coerceIn(0, src.height - 1)
        val r = rect.right.coerceIn(l + 1, src.width)
        val b = rect.bottom.coerceIn(t + 1, src.height)
        if (l == 0 && t == 0 && r == src.width && b == src.height) return src
        return Bitmap.createBitmap(src, l, t, r - l, b - t)
    }

    fun plan(src: Bitmap, subject: Rect?, labels: List<String>, face: FaceDetector.FaceInfo? = null): Plan {
        val w = src.width
        val h = src.height
        val target = if (w >= h) 4f / 3f else 3f / 4f

        // 裁剪框尺寸：用满短边，长边按目标比例收
        val cw: Int
        val ch: Int
        if (w.toFloat() / h > target) {
            ch = h
            cw = (h * target).roundToInt().coerceAtMost(w)
        } else {
            cw = w
            ch = (w / target).roundToInt().coerceAtMost(h)
        }
        // 原图比例已接近目标（差值≤2 像素），不裁
        if (w - cw <= 2 && h - ch <= 2) return Plan(0, 0, w, h, "原比例")

        val tags = labels.map { it.lowercase() }
        val isPerson = tags.any { it in PERSON_TAGS } || face != null
        val isLandscape = tags.any { it in LANDSCAPE_TAGS }
        val isArchitecture = tags.any { it in ARCHITECTURE_TAGS }
        val isFood = tags.any { it in FOOD_TAGS }

        // ① 焦点：人脸框 > 主体框 > 拉普拉斯能量重心
        // headEulerAngleY 编码的是"整张脸"的朝向，而人脸框中心是它在原图里的位置。
        val hasSubject = subject != null && subject.width() > 0 && subject.height() > 0
        val fx: Float
        val fy: Float
        val mode: String
        if (face != null) {
            fx = face.box.centerX().toFloat()
            fy = face.box.centerY().toFloat()
            mode = "人脸视线空间"
        } else if (hasSubject) {
            fx = subject!!.centerX().toFloat()
            fy = subject.centerY().toFloat()
            mode = "主体三分法"
        } else {
            val (ex, ey) = energyCenter(src)
            fx = ex * w
            fy = ey * h
            mode = "能量中心"
        }

        // ② 锚点：焦点在裁剪框内的相对位置
        // 视线空间（looking room）：面前在哪侧，就把人放到对侧 1/3，让面前留出约 2/3 画面。
        // 面前方向由这张脸实测的朝向决定（frontSide），不预设画面左右、不按人群习惯一概而论。
        val front = face?.frontSide ?: 0
        val anchorX: Float
        val anchorY: Float
        when {
            front != 0 -> {
                // front=+1 面前在右 → 人靠框左(1/3)、右侧留白；front=-1 面前在左 → 人靠框右(2/3)、左侧留白
                anchorX = if (front > 0) 1f / 3f else 2f / 3f
                anchorY = 1f / 3f                                          // 眼睛保留在上三分线
            }
            isPerson -> { anchorX = 0.5f; anchorY = 1f / 3f }              // 正面人像：居中，脸在上三分线
            isLandscape -> { anchorX = if (fx < w / 2f) 1f / 3f else 2f / 3f; anchorY = 0.5f } // 风光：主体侧三分，另一侧留白
            isArchitecture -> { anchorX = 0.5f; anchorY = 0.5f }           // 建筑：对称居中
            isFood -> { anchorX = 0.5f; anchorY = 0.5f }                   // 美食：居中突出色彩
            else -> { anchorX = if (fx < w / 2f) 1f / 3f else 2f / 3f; anchorY = 1f / 3f } // 默认三分法
        }

        var left = (fx - anchorX * cw).roundToInt().coerceIn(0, w - cw)
        var top = (fy - anchorY * ch).roundToInt().coerceIn(0, h - ch)

        // ③ 面前留白可行性：若面前那侧原图已没有足够空间（人几乎贴边），硬偏移会把人挤到角落。
        // 这种情况退回"人居中"，保证不裁脸、不贴边——即"往能留好面前留白的方向做"。
        if (front != 0) {
            val faceCenterX = face!!.box.centerX().toFloat()
            val roomInFront = if (front > 0) (w - faceCenterX) else faceCenterX   // 面前侧到原图边缘的可用宽度
            if (roomInFront < cw * 0.5f) {                                  // 面前空间不足半框，留白留不好
                left = (fx - 0.5f * cw).roundToInt().coerceIn(0, w - cw)    // 退回人居中
            }
        }

        // ④ 主体保护：clamp 后若焦点跑出裁剪框，重新以焦点为中心，避免裁掉人脸/主体。
        if (face != null || hasSubject) {
            val sx = fx
            val sy = fy
            if (sx < left || sx > left + cw) left = (sx - cw / 2f).roundToInt().coerceIn(0, w - cw)
            if (sy < top || sy > top + ch) top = (sy - ch / 2f).roundToInt().coerceIn(0, h - ch)
        }

        return Plan(left, top, cw, ch, mode)
    }

    /**
     * 拉普拉斯边缘能量重心：缩略图上算梯度能量，取加权平均坐标（归一化 0~1）。
     * 能量高的地方通常是主体纹理/轮廓，比纯几何中心更接近"画面的眼睛"。
     */
    private fun energyCenter(src: Bitmap): Pair<Float, Float> {
        val scale = 400f / max(src.width, src.height)
        val tw = max(2, (src.width * scale).roundToInt())
        val th = max(2, (src.height * scale).roundToInt())
        val thumb = Bitmap.createScaledBitmap(src, tw, th, true)
        val px = IntArray(tw * th)
        thumb.getPixels(px, 0, tw, 0, 0, tw, th)
        val gray = IntArray(tw * th) { i ->
            val c = px[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            (0.299 * r + 0.587 * g + 0.114 * b).toInt()
        }
        var sx = 0f
        var sy = 0f
        var total = 0f
        for (y in 1 until th - 1) {
            for (x in 1 until tw - 1) {
                val i = y * tw + x
                val e = abs(4 * gray[i] - gray[i - 1] - gray[i + 1] - gray[i - tw] - gray[i + tw]).toFloat()
                sx += x * e
                sy += y * e
                total += e
            }
        }
        thumb.recycle()
        return if (total > 0f) {
            (sx / total / (tw - 1)).coerceIn(0f, 1f) to (sy / total / (th - 1)).coerceIn(0f, 1f)
        } else {
            0.5f to 0.5f
        }
    }

    private val PERSON_TAGS = setOf("person", "face", "human", "selfie", "portrait", "people", "woman", "man")
    private val LANDSCAPE_TAGS = setOf("beach", "sea", "ocean", "sky", "sunset", "mountain", "landscape", "nature", "lake", "field")
    private val ARCHITECTURE_TAGS = setOf("building", "city", "street", "architecture", "tower", "bridge")
    private val FOOD_TAGS = setOf("food", "fruit", "dessert", "cake", "coffee", "dish", "meal")
}
