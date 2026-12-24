package com.example.photofix

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.PI

/**
 * 场景造型相框引擎。
 *
 * 相框不再是方方正正的白边：按场景 + 季节画一个"标志性物品"的大剪影
 * （海=鲸鱼、秋=枫叶、春=花朵、冬=雪花、山=山峰、天空=云、城=天际线、
 * 美食=餐盘、人像=柔光心形），照片圆角居中盖在剪影上，四周露出造型轮廓。
 *
 * 注意：成片以 JPEG 保存，透明区域会变黑，所以不用镂空背景；
 * 造型靠"纸张色打底 + 场景色剪影"实现，照片始终完整不裁切。
 */
object FrameComposer {

    private data class Palette(val background: String, val accent: String, val ink: String)

    /** 场景色盘：background=纸张底色，accent=造型与点缀色，ink=文案色 */
    private val scenePalettes = mapOf(
        Scene.SEA to Palette("#F2F7F8", "#2E6B8A", "#173847"),
        Scene.MOUNTAIN to Palette("#F3F4EF", "#4A6B5D", "#27352E"),
        Scene.SKY to Palette("#FDF6EE", "#D98352", "#5A3A26"),
        Scene.FLOWER to Palette("#FCF2F2", "#C77B8B", "#5E3038"),
        Scene.SNOW to Palette("#F4F7FA", "#6E8CA8", "#2C3E50"),
        Scene.FOREST to Palette("#F1F5EC", "#5E7A4E", "#2C3B23"),
        Scene.CITY to Palette("#F3F3F1", "#5B6472", "#2E333B"),
        Scene.FOOD to Palette("#FBF4E9", "#B4793C", "#5A3B1E"),
        Scene.PERSON to Palette("#F8F3EF", "#9A7B6B", "#46332A"),
        Scene.PET to Palette("#F8F3EE", "#A6836A", "#48352B"),
        Scene.NIGHT to Palette("#1E2029", "#8FA3C4", "#E8EAF0"),
        Scene.STILL_LIFE to Palette("#F5F3EE", "#8B8377", "#33302B"),
        Scene.EVENT to Palette("#F6F3EE", "#8D6E5C", "#3A2B24"),
        Scene.GENERAL to Palette("#F4EFE6", "#8A827A", "#2A2622")
    )

    /** 季节色盘：给纸底色做极轻微偏移；造型仍以场景色为主 */
    private val seasonTint = mapOf(
        Season.SPRING to "#FBF6F2",
        Season.SUMMER to "#F7F9F4",
        Season.AUTUMN to "#F9F3E9",
        Season.WINTER to "#F3F6F9"
    )

    /** 造型种类：由场景 + 季节共同决定，也允许手动切换 */
    enum class Shape(val label: String) {
        WHALE("鲸鱼"), MAPLE("枫叶"), BLOSSOM("花朵"), SNOWFLAKE("雪花"),
        MOUNTAIN("山峰"), CLOUD("云朵"), SKYLINE("天际线"),
        PLATE("餐盘"), HEART("心形"), FRAME("方框")
    }

    /** 自动造型（场景+季节推断），供"恢复自动"用 */
    fun autoShape(ctx: SceneContext): Shape = shapeOf(ctx)

    /** 全部造型，供手动轮换 */
    val allShapes: List<Shape> = Shape.values().toList()

    fun compose(
        photo: Bitmap, caption: String, footer: String, ctx: SceneContext,
        shapeOverride: Shape? = null
    ): Bitmap {
        val palette = scenePalettes[ctx.scene] ?: scenePalettes.getValue(Scene.GENERAL)
        // 夜景保留深色纸底，不被季节浅色调覆盖；其余场景用季节微调纸色
        val paper = if (ctx.scene == Scene.NIGHT) palette.background
        else (seasonTint[ctx.season] ?: palette.background)
        val accent = Color.parseColor(palette.accent)

        val pad = 56
        val topPad = 132          // 顶部给造型剪影留位置
        val bottomPad = 232       // 底部文案 + 页脚
        val width = photo.width + pad * 2
        val height = photo.height + topPad + bottomPad
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // 纸张底色铺满（JPEG 无透明，避免黑边）
        canvas.drawColor(Color.parseColor(paper))

        // 造型剪影：画在照片下方，照片盖上去后四周露出造型轮廓
        val shape = shapeOverride ?: shapeOf(ctx)
        drawShape(canvas, shape, accent, photo.width, photo.height, pad, topPad, width)

        // 照片：圆角裁切，画面完整保留
        val photoRect = RectF(pad.toFloat(), topPad.toFloat(), (pad + photo.width).toFloat(), (topPad + photo.height).toFloat())
        canvas.save()
        val clip = Path().apply { addRoundRect(photoRect, 26f, 26f, Path.Direction.CW) }
        canvas.clipPath(clip)
        canvas.drawBitmap(photo, pad.toFloat(), topPad.toFloat(), null)
        canvas.restore()

        // 分隔线：细线、低透明
        val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            alpha = 60
            strokeWidth = 2f
        }
        val ruleY = (topPad + photo.height + 44).toFloat()
        canvas.drawLine(pad.toFloat(), ruleY, (width - pad).toFloat(), ruleY, rulePaint)

        // 文案：过长自动缩字号，避免被边缘裁掉
        val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(palette.ink)
            textSize = 44f
        }
        drawFittedText(canvas, caption, captionPaint, pad, width - pad, topPad + photo.height + 108)

        // 页脚：日期 · 地点 · 场景 · 调色
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            alpha = 210
            textSize = 28f
        }
        val footerWithTag = if (ctx.tag.isBlank()) footer else "$footer  ·  ${ctx.tag}"
        drawFittedText(canvas, footerWithTag, footerPaint, pad, width - pad, topPad + photo.height + 172)

        return out
    }

    /** 造型选择：季节标志物优先（春花/秋枫/冬雪花），否则按场景 */
    private fun shapeOf(ctx: SceneContext): Shape {
        val season = ctx.effectiveSeason
        return when {
            season == Season.SPRING && ctx.scene in setOf(Scene.FLOWER, Scene.FOREST, Scene.MOUNTAIN) -> Shape.BLOSSOM
            season == Season.AUTUMN && ctx.scene in setOf(Scene.FOREST, Scene.MOUNTAIN, Scene.FLOWER) -> Shape.MAPLE
            season == Season.WINTER && ctx.scene !in setOf(
                Scene.FOOD, Scene.PERSON, Scene.PET, Scene.STILL_LIFE, Scene.EVENT
            ) -> Shape.SNOWFLAKE
            else -> when (ctx.scene) {
                Scene.SEA -> Shape.WHALE
                Scene.SNOW -> Shape.SNOWFLAKE
                Scene.MOUNTAIN -> Shape.MOUNTAIN
                Scene.SKY -> Shape.CLOUD
                Scene.FLOWER -> Shape.BLOSSOM
                Scene.FOREST -> Shape.MAPLE
                Scene.CITY -> Shape.SKYLINE
                Scene.FOOD -> Shape.PLATE
                Scene.PERSON -> Shape.HEART
                Scene.PET -> Shape.HEART
                Scene.NIGHT -> Shape.FRAME
                Scene.STILL_LIFE -> Shape.PLATE
                Scene.EVENT -> Shape.FRAME
                Scene.GENERAL -> Shape.FRAME
            }
        }
    }

    /** 按造型画剪影：淡填充 + 细描边，不喧宾夺主 */
    private fun drawShape(
        canvas: Canvas, shape: Shape, accent: Int,
        photoW: Int, photoH: Int, pad: Int, topPad: Int, width: Int
    ) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent; alpha = 42; style = Paint.Style.FILL
        }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent; alpha = 105; style = Paint.Style.STROKE; strokeWidth = 3f
        }
        val cx = width / 2f
        val cy = topPad + photoH / 2f
        val rx = photoW / 2f + 46f
        val ry = photoH / 2f + 40f

        when (shape) {
            Shape.WHALE -> drawWhale(canvas, fill, line, cx, cy, rx, ry, topPad)
            Shape.MAPLE -> drawMaple(canvas, fill, line, cx, cy, rx, ry)
            Shape.BLOSSOM -> drawBlossom(canvas, fill, line, cx, cy, rx, ry)
            Shape.SNOWFLAKE -> drawSnowflake(canvas, line, cx, cy, rx, ry)
            Shape.MOUNTAIN -> drawMountain(canvas, fill, line, pad, topPad, photoW, photoH)
            Shape.CLOUD -> drawClouds(canvas, fill, line, cx, topPad, rx)
            Shape.SKYLINE -> drawSkyline(canvas, fill, line, pad, topPad, photoW, photoH)
            Shape.PLATE -> drawPlate(canvas, fill, line, cx, cy, rx, ry)
            Shape.HEART -> drawHeart(canvas, fill, line, cx, cy, rx, ry)
            Shape.FRAME -> drawFrame(canvas, line, pad, topPad, photoW, photoH)
        }
    }

    /** 鲸鱼：椭圆身体 + 尾鳍 + 背鳍 + 喷水，照片盖在身体中部 */
    private fun drawWhale(c: Canvas, fill: Paint, line: Paint, cx: Float, cy: Float, rx: Float, ry: Float, topPad: Int) {
        val body = RectF(cx - rx, cy - ry, cx + rx, cy + ry)
        c.drawOval(body, fill)
        c.drawOval(body, line)
        // 尾鳍（右侧）
        val tail = Path().apply {
            moveTo(cx + rx - 10, cy)
            quadTo(cx + rx + 46, cy - 52, cx + rx + 36, cy - 6)
            quadTo(cx + rx + 58, cy + 34, cx + rx - 10, cy)
            close()
        }
        c.drawPath(tail, fill); c.drawPath(tail, line)
        // 背鳍
        val fin = Path().apply {
            moveTo(cx - 20, cy - ry + 6)
            quadTo(cx + 6, cy - ry - 34, cx + 34, cy - ry + 6)
            close()
        }
        c.drawPath(fin, fill); c.drawPath(fin, line)
        // 喷水：顶部三颗小圆
        for (i in 0..2) {
            c.drawCircle(cx - rx * 0.62f + i * 12f, topPad - 34f - i * 9f, (5 - i).toFloat(), line)
        }
        // 眼睛
        c.drawCircle(cx - rx * 0.6f, cy - ry * 0.35f, 4f, line)
    }

    /** 枫叶：11 角星形 + 叶柄 */
    private fun drawMaple(c: Canvas, fill: Paint, line: Paint, cx: Float, cy: Float, rx: Float, ry: Float) {
        val outer = maxOf(rx, ry)
        val inner = outer * 0.56f
        val path = Path()
        for (i in 0 until 22) {
            val a = (i * PI / 11 - PI / 2).toFloat()
            val r = if (i % 2 == 0) outer else inner
            val x = cx + cos(a) * r
            val y = cy + sin(a) * r
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        c.drawPath(path, fill); c.drawPath(path, line)
        // 叶柄
        c.drawLine(cx, cy + inner * 0.9f, cx, cy + outer + 26f, line)
    }

    /** 花朵：6 片圆花瓣 + 花心 */
    private fun drawBlossom(c: Canvas, fill: Paint, line: Paint, cx: Float, cy: Float, rx: Float, ry: Float) {
        val r = maxOf(rx, ry) * 0.62f
        val dist = maxOf(rx, ry) * 0.42f
        for (i in 0 until 6) {
            val a = (i * PI / 3).toFloat()
            val px = cx + cos(a) * dist
            val py = cy + sin(a) * dist
            c.drawCircle(px, py, r, fill)
            c.drawCircle(px, py, r, line)
        }
    }

    /** 雪花：六条主干 + 每条两侧分叉 */
    private fun drawSnowflake(c: Canvas, line: Paint, cx: Float, cy: Float, rx: Float, ry: Float) {
        val r = maxOf(rx, ry)
        for (i in 0 until 6) {
            val a = (i * PI / 3).toFloat()
            val dx = cos(a); val dy = sin(a)
            c.drawLine(cx, cy, cx + dx * r, cy + dy * r, line)
            for (t in floatArrayOf(0.55f, 0.8f)) {
                val bx = cx + dx * r * t
                val by = cy + dy * r * t
                val branch = r * 0.16f
                c.drawLine(bx, by, bx + cos(a + 0.9f) * branch, by + sin(a + 0.9f) * branch, line)
                c.drawLine(bx, by, bx + cos(a - 0.9f) * branch, by + sin(a - 0.9f) * branch, line)
            }
        }
    }

    /** 山峰：连绵三角 */
    private fun drawMountain(c: Canvas, fill: Paint, line: Paint, pad: Int, top: Int, pw: Int, ph: Int) {
        val base = (top + ph + 70).toFloat()
        val path = Path().apply {
            moveTo(pad.toFloat(), base)
            lineTo((pad + pw * 0.18f), base - ph * 0.32f)
            lineTo((pad + pw * 0.34f), base - ph * 0.14f)
            lineTo((pad + pw * 0.55f), base - ph * 0.46f)
            lineTo((pad + pw * 0.74f), base - ph * 0.18f)
            lineTo((pad + pw).toFloat(), base - ph * 0.4f)
            lineTo((pad + pw).toFloat(), base)
            close()
        }
        c.drawPath(path, fill); c.drawPath(path, line)
    }

    /** 云朵：几个圆叠加 */
    private fun drawClouds(c: Canvas, fill: Paint, line: Paint, cx: Float, top: Int, rx: Float) {
        val cy = top - 46f
        val circles = listOf(
            Triple(cx - rx * 0.5f, cy + 10f, 26f),
            Triple(cx - rx * 0.2f, cy - 8f, 36f),
            Triple(cx + rx * 0.2f, cy, 30f),
            Triple(cx + rx * 0.52f, cy + 12f, 22f)
        )
        for ((x, y, r) in circles) {
            c.drawCircle(x, y, r, fill); c.drawCircle(x, y, r, line)
        }
    }

    /** 天际线：高低错落的矩形楼 */
    private fun drawSkyline(c: Canvas, fill: Paint, line: Paint, pad: Int, top: Int, pw: Int, ph: Int) {
        val base = (top + ph + 66).toFloat()
        val heights = listOf(0.18f, 0.34f, 0.24f, 0.44f, 0.3f, 0.38f, 0.22f)
        val bw = pw / heights.size.toFloat()
        for (i in heights.indices) {
            val l = pad + i * bw
            val r = RectF(l, base - ph * heights[i], l + bw - 6, base)
            c.drawRect(r, fill); c.drawRect(r, line)
        }
    }

    /** 餐盘：同心圆 */
    private fun drawPlate(c: Canvas, fill: Paint, line: Paint, cx: Float, cy: Float, rx: Float, ry: Float) {
        val r = maxOf(rx, ry) * 0.92f
        c.drawCircle(cx, cy, r, fill); c.drawCircle(cx, cy, r, line)
        c.drawCircle(cx, cy, r * 0.72f, line)
    }

    /** 心形：两条贝塞尔 + 底部尖 */
    private fun drawHeart(c: Canvas, fill: Paint, line: Paint, cx: Float, cy: Float, rx: Float, ry: Float) {
        val w = rx * 0.85f
        val h = ry * 0.8f
        val path = Path().apply {
            moveTo(cx, cy + h * 0.75f)
            quadTo(cx - w * 1.5f, cy - h * 0.35f, cx, cy - h)
            quadTo(cx + w * 1.5f, cy - h * 0.35f, cx, cy + h * 0.75f)
            close()
        }
        c.drawPath(path, fill); c.drawPath(path, line)
    }

    /** 通用：圆角矩形细框 */
    private fun drawFrame(c: Canvas, line: Paint, pad: Int, top: Int, pw: Int, ph: Int) {
        val r = RectF(pad - 12f, top - 12f, pad + pw + 12f, top + ph + 12f)
        c.drawRoundRect(r, 22f, 22f, line)
    }

    /** 文案过长时自动缩小字号，避免画出画布被裁掉 */
    private fun drawFittedText(
        canvas: Canvas, text: String, paint: Paint,
        left: Int, right: Int, baseline: Int
    ) {
        val maxWidth = (right - left).toFloat()
        var size = paint.textSize
        while (size > 22f && paint.measureText(text) > maxWidth) {
            size -= 2f
            paint.textSize = size
        }
        canvas.drawText(text, left.toFloat(), baseline.toFloat(), paint)
    }
}
