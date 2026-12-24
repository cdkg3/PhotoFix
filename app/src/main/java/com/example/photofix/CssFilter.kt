package com.example.photofix

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * CSS filter 函数 → Android 颜色矩阵（4x5，行主序 20 个 float）。
 *
 * 滤镜参数取自 Instagram.css（MIT 许可）中各滤镜的 filter 声明，
 * 面向手机日常摄影（人像 / 美食 / 花草 / 风景 / 夜景）。
 * 只实现本项目实际用到的 6 个函数：
 *   sepia / saturate / grayscale / hue-rotate / brightness / contrast
 *
 * 注意：Android ColorMatrix 的第 5 列 offset 以 0~255 为单位，
 * 所以 CSS contrast 的归一化偏移 0.5*(1-c) 需要乘 255。
 */
object CssFilter {

    private val filterRe = Regex("""([a-z-]+)\(([^)]+)\)""")

    /** 单位矩阵 */
    internal fun identity(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f, 0f,
        0f, 0f, 1f, 0f, 0f,
        0f, 0f, 0f, 1f, 0f
    )

    /** 把 3x3 RGB 矩阵（+RGB 偏移）扩展成 4x5，A 通道保持不变 */
    private fun rgb(m: FloatArray, off: FloatArray = floatArrayOf(0f, 0f, 0f)): FloatArray =
        floatArrayOf(
            m[0], m[1], m[2], 0f, off[0],
            m[3], m[4], m[5], 0f, off[1],
            m[6], m[7], m[8], 0f, off[2],
            0f, 0f, 0f, 1f, 0f
        )

    /** out = a * b（4x5 仿射矩阵乘法，末行固定 [0,0,0,0,1]） */
    private fun mul(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(20)
        for (r in 0..3) {
            for (c in 0..3) {
                var sum = 0f
                for (k in 0..3) sum += a[r * 5 + k] * b[k * 5 + c]
                out[r * 5 + c] = sum
            }
            var s = 0f
            for (k in 0..3) s += a[r * 5 + k] * b[k * 5 + 4]
            out[r * 5 + 4] = s + a[r * 5 + 4]
        }
        return out
    }

    /** sepia(a)：(1-a)*单位阵 + a*标准棕褐矩阵。非对角线必须乘 a，不是 (1-a)。 */
    private fun sepia(a: Float): FloatArray {
        val k = a.coerceIn(0f, 1f)
        val i = 1f - k
        return rgb(
            floatArrayOf(
                0.393f + 0.607f * i, 0.769f * k, 0.189f * k,
                0.349f * k, 0.686f + 0.314f * i, 0.168f * k,
                0.272f * k, 0.534f * k, 0.131f + 0.869f * i
            )
        )
    }

    /** saturate(s)：s=1 原色，s=0 灰度，s>1 高饱和 */
    private fun saturate(s: Float): FloatArray {
        val v = s.coerceIn(0f, 4f)
        return rgb(
            floatArrayOf(
                0.213f + 0.787f * v, 0.715f - 0.715f * v, 0.072f - 0.072f * v,
                0.213f - 0.213f * v, 0.715f + 0.285f * v, 0.072f - 0.072f * v,
                0.213f - 0.213f * v, 0.715f - 0.715f * v, 0.072f + 0.928f * v
            )
        )
    }

    /** hue-rotate(deg)：W3C YIQ 色相旋转矩阵 */
    private fun hueRotate(deg: Float): FloatArray {
        val rad = deg * PI.toFloat() / 180f
        val c = cos(rad)
        val s = sin(rad)
        return rgb(
            floatArrayOf(
                0.213f + c * 0.787f - s * 0.213f,
                0.715f - c * 0.715f - s * 0.715f,
                0.072f - c * 0.072f + s * 0.928f,
                0.213f - c * 0.213f + s * 0.143f,
                0.715f + c * 0.285f + s * 0.140f,
                0.072f - c * 0.072f - s * 0.283f,
                0.213f - c * 0.213f - s * 0.787f,
                0.715f - c * 0.715f + s * 0.715f,
                0.072f + c * 0.928f + s * 0.072f
            )
        )
    }

    /** brightness(b)：线性放大 RGB */
    private fun brightness(b: Float): FloatArray =
        rgb(floatArrayOf(b, 0f, 0f, 0f, b, 0f, 0f, 0f, b))

    /** contrast(c)：对比度，归一化偏移转成 0~255 单位 */
    private fun contrast(c: Float): FloatArray {
        val off = 127.5f * (1f - c)
        return rgb(
            floatArrayOf(c, 0f, 0f, 0f, c, 0f, 0f, 0f, c),
            floatArrayOf(off, off, off)
        )
    }

    private fun matrixOf(fn: String, value: Float): FloatArray = when (fn) {
        "sepia" -> sepia(value)
        "saturate" -> saturate(value)
        "grayscale" -> saturate(1f - value.coerceIn(0f, 1f))
        "hue-rotate" -> hueRotate(value)
        "brightness" -> brightness(value)
        "contrast" -> contrast(value)
        else -> identity()
    }

    /**
     * 解析 CSS filter 串，按从左到右的顺序依次左乘。
     * 例："sepia(.4) contrast(1.5) brightness(1.2) saturate(1.4) hue-rotate(-10deg)"
     */
    fun parse(css: String): FloatArray {
        var total = identity()
        for (m in filterRe.findAll(css)) {
            val fn = m.groupValues[1]
            val value = m.groupValues[2].removeSuffix("deg").toFloatOrNull() ?: continue
            total = mul(matrixOf(fn, value), total)
        }
        return total
    }

    /** 按强度把矩阵向单位矩阵插值，避免滤镜过重 */
    fun mixWithIdentity(m: FloatArray, strength: Float): FloatArray {
        val s = strength.coerceIn(0f, 1f)
        val id = identity()
        return FloatArray(20) { i -> id[i] + (m[i] - id[i]) * s }
    }

    /**
     * 动态调参入口：把语义参数直接组合成颜色矩阵，不再套固定 CSS 串。
     * 组合顺序与 CSS filter 从左到右一致：
     *   sepia(暖度) → hue-rotate(冷调/换版) → saturate → brightness → contrast
     * 亮度写死上限 1.0 附近由调用方保证，这里只做安全限幅。
     */
    fun build(
        bright: Float,
        contra: Float,
        warmth: Float,
        satur: Float,
        hueDeg: Float
    ): FloatArray {
        var total = identity()
        if (warmth > 0f) {
            total = mul(sepia(warmth.coerceIn(0f, 1f)), total)
        } else if (warmth < 0f) {
            // 负暖度表示偏冷：用小幅色相旋转往青蓝方向推
            total = mul(hueRotate(warmth * 20f), total)
        }
        if (hueDeg != 0f) total = mul(hueRotate(hueDeg), total)
        total = mul(saturate(satur.coerceIn(0f, 4f)), total)
        total = mul(brightness(bright.coerceIn(0.3f, 1.5f)), total)
        total = mul(contrast(contra.coerceIn(0.5f, 2f)), total)
        return total
    }

    /**
     * 从 Lightroom 预设参数生成颜色矩阵（仅含可用矩阵表达的部分）。
     *
     * 映射策略（LR 的 -100~100 → CSS 语义）：
     *   exp 曝光 → brightness，但封顶 1.10，避免高光溢出（既往"发白蒙雾"教训）
     *   con 对比 → contrast
     *   sat 饱和 + vib 自然饱和 → saturate（vib 只占小权重）
     *   temp 色温(K) → 偏离中性 5500K 的量 → sepia(暖)/hue-rotate(冷)
     *   tint 色调 → 小幅色相旋转
     *   mono 黑白 → saturate(0)
     * 曲线、三向颜色分级、颗粒、暗角、锐化由 FilterEngine 逐像素处理。
     */
    fun buildFromPreset(p: XmpPreset): FloatArray {
        val bright = (1f + p.exp / 500f).coerceIn(0.85f, 1.10f)
        val contra = (1f + p.con / 200f).coerceIn(0.6f, 1.5f)
        val satur = if (p.mono) 0f
                    else (1f + p.sat / 100f + p.vib / 300f).coerceIn(0.2f, 2.2f)
        // 色温：LR 值越大越暖；5500K 视为中性
        val warmth = ((p.temp - 5500) / 6500f * 0.15f).coerceIn(-0.12f, 0.15f)
        val hueDeg = -(p.tint / 100f) * 10f
        return build(bright, contra, warmth, satur, hueDeg)
    }

    /**
     * 把色调曲线控制点插值成 256 级查找表（LUT），并叠加 LR 的分区明暗微调。
     * 曲线点 x/y ∈ 0~255；hi/sh/wh/bk ∈ -100~100。
     */
    fun buildLut(
        curve: List<Pair<Int, Int>>,
        hi: Int, sh: Int, wh: Int, bk: Int
    ): IntArray {
        val pts = curve.sortedBy { it.first }
        val lut = IntArray(256)
        for (i in 0..255) {
            var v = i.toFloat()
            // ① 显式曲线：分段线性插值
            if (pts.size >= 2) {
                v = when {
                    i <= pts.first().first -> pts.first().second.toFloat()
                    i >= pts.last().first -> pts.last().second.toFloat()
                    else -> {
                        var seg = 1
                        while (seg < pts.size && pts[seg].first < i) seg++
                        val (x0, y0) = pts[seg - 1]
                        val (x1, y1) = pts[seg]
                        val t = (i - x0).toFloat() / (x1 - x0).coerceAtLeast(1)
                        y0 + t * (y1 - y0)
                    }
                }
            }
            // ② 分区明暗：暗部/高光/白场/黑场按亮度权重叠加
            val t = i / 255f
            val wSh = (1f - t) * (1f - t)
            val wHi = t * t
            val wWh = wHi * wHi
            val wBk = wSh * wSh
            v += sh / 100f * 38f * wSh
            v += hi / 100f * 38f * wHi
            v += wh / 100f * 28f * wWh
            v += bk / 100f * 28f * wBk
            lut[i] = v.coerceIn(0f, 255f).toInt()
        }
        return lut
    }

    /** HSV(h∈0..360, s/v∈0..1) → RGB(0..255)，用于三向颜色分级的染色目标。 */
    fun hsvToRgb(hDeg: Float, s: Float, v: Float): IntArray {
        val h = ((hDeg % 360f) + 360f) % 360f / 60f
        val c = v * s
        val x = c * (1f - kotlin.math.abs((h % 2f) - 1f))
        val m = v - c
        val (r, g, b) = when (h.toInt()) {
            0 -> floatArrayOf(c, x, 0f)
            1 -> floatArrayOf(x, c, 0f)
            2 -> floatArrayOf(0f, c, x)
            3 -> floatArrayOf(0f, x, c)
            4 -> floatArrayOf(x, 0f, c)
            else -> floatArrayOf(c, 0f, x)
        }
        return intArrayOf(
            ((r + m) * 255f).toInt(),
            ((g + m) * 255f).toInt(),
            ((b + m) * 255f).toInt()
        )
    }
}
