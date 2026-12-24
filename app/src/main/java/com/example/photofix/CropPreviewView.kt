package com.example.photofix

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 可手势操作的裁剪预览 View。
 *
 * 图片按 fitCenter 铺满显示；裁剪框以图片像素坐标存储（cropRect），固定比例
 * （横图 4:3、竖图 3:4，由 setBitmap 时锁定）。支持：
 *  - 单指拖动框内部 → 平移裁剪框；
 *  - 双指捏合 → 以两指中点为锚缩放裁剪框；
 *  - 四角手柄拖动 → 自由缩放（仍锁定比例）。
 * 框外半透明遮罩 + 三分线辅助构图。getCropRect() 返回图片像素坐标的裁剪框。
 */
class CropPreviewView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var bitmap: Bitmap? = null
    private var cropRect = RectF()
    private var targetRatio = 4f / 3f
    private var minSide = 120f

    // 图片在 View 中的显示区域（fitCenter）
    private var imgLeft = 0f
    private var imgTop = 0f
    private var imgScale = 1f

    private val maskPaint = Paint().apply { color = Color.parseColor("#B0000000") }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#66FFFFFF"); strokeWidth = 1.5f; style = Paint.Style.STROKE
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; strokeWidth = 3f; style = Paint.Style.STROKE
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFE0A4"); style = Paint.Style.FILL
    }

    /** 设置图片与初始裁剪框（图片像素坐标）。 */
    fun setBitmap(bmp: Bitmap, initial: Rect) {
        bitmap = bmp
        targetRatio = if (bmp.width >= bmp.height) 4f / 3f else 3f / 4f
        minSide = max(120f, min(bmp.width, bmp.height) * 0.25f)
        cropRect = RectF(initial)
        normalizeToRatio(cropRect)
        clampToImage(cropRect)
        requestLayout()
        invalidate()
    }

    /** 清空图片引用。必须在回收传入的 Bitmap 之前调用，避免 onDraw 画到已回收的图而崩溃。 */
    fun clearBitmap() {
        bitmap = null
        cropRect = RectF()
        invalidate()
    }

    /** 返回当前裁剪框（图片像素坐标，已取整、已限幅）。 */
    fun getCropRect(): Rect {
        val r = cropRect
        return Rect(
            max(0, r.left.toInt()), max(0, r.top.toInt()),
            min(bitmap?.width ?: r.right.toInt(), r.right.toInt()),
            min(bitmap?.height ?: r.bottom.toInt(), r.bottom.toInt())
        )
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        super.onMeasure(widthSpec, heightSpec)
        val bmp = bitmap
        if (bmp == null || measuredWidth == 0 || measuredHeight == 0) return
        val s = min(measuredWidth.toFloat() / bmp.width, measuredHeight.toFloat() / bmp.height)
        imgScale = s
        imgLeft = (measuredWidth - bmp.width * s) / 2f
        imgTop = (measuredHeight - bmp.height * s) / 2f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        if (bmp.isRecycled) { bitmap = null; return }
        val drawRect = RectF(
            imgLeft, imgTop,
            imgLeft + bmp.width * imgScale, imgTop + bmp.height * imgScale
        )
        canvas.drawBitmap(bmp, null, drawRect, null)

        val frame = RectF(
            imgLeft + cropRect.left * imgScale,
            imgTop + cropRect.top * imgScale,
            imgLeft + cropRect.right * imgScale,
            imgTop + cropRect.bottom * imgScale
        )

        // 框外四块遮罩
        canvas.drawRect(drawRect.left, drawRect.top, drawRect.right, frame.top, maskPaint)
        canvas.drawRect(drawRect.left, frame.bottom, drawRect.right, drawRect.bottom, maskPaint)
        canvas.drawRect(drawRect.left, frame.top, frame.left, frame.bottom, maskPaint)
        canvas.drawRect(frame.right, frame.top, drawRect.right, frame.bottom, maskPaint)

        // 三分线
        val thirdW = frame.width() / 3f
        val thirdH = frame.height() / 3f
        canvas.drawLine(frame.left + thirdW, frame.top, frame.left + thirdW, frame.bottom, gridPaint)
        canvas.drawLine(frame.left + 2 * thirdW, frame.top, frame.left + 2 * thirdW, frame.bottom, gridPaint)
        canvas.drawLine(frame.left, frame.top + thirdH, frame.right, frame.top + thirdH, gridPaint)
        canvas.drawLine(frame.left, frame.top + 2 * thirdH, frame.right, frame.top + 2 * thirdH, gridPaint)

        // 边框 + 四角手柄
        canvas.drawRect(frame, borderPaint)
        val hs = 18f
        for (hx in floatArrayOf(frame.left, frame.right)) {
            for (hy in floatArrayOf(frame.top, frame.bottom)) {
                canvas.drawRect(hx - hs / 2, hy - hs / 2, hx + hs / 2, hy + hs / 2, handlePaint)
            }
        }
    }

    // ---- 手势 ----
    private var mode = MODE_NONE
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f          // 按下时的 View 坐标，用于四角累计位移
    private var downY = 0f
    private var initialDist = 0f
    private var initialRect = RectF()

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitmap == null) return false
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                lastX = event.getX(0)
                lastY = event.getY(0)
                downX = lastX
                downY = lastY
                mode = hitTest(lastX, lastY)
                initialRect = RectF(cropRect)
                true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    mode = MODE_PINCH
                    initialDist = distance(event)
                    initialRect = RectF(cropRect)
                }
                true
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == MODE_PINCH && event.pointerCount >= 2) {
                    val d = distance(event)
                    if (initialDist > 1f) {
                        val factor = d / initialDist
                        scaleFromCenter(initialRect, factor)
                    }
                } else {
                    val dx = (event.getX(0) - lastX) / imgScale
                    val dy = (event.getY(0) - lastY) / imgScale
                    if (mode == MODE_MOVE) {
                        cropRect.offset(dx, dy)
                        clampToImage(cropRect)
                    } else if (mode == MODE_CORNER) {
                        // 用「从按下点起的累计位移」而非单帧增量，保证拖角连续跟手、不跳变
                        val totalDx = (event.getX(0) - downX) / imgScale
                        val totalDy = (event.getY(0) - downY) / imgScale
                        resizeFromCorner(initialRect, totalDx, totalDy)
                    }
                    lastX = event.getX(0)
                    lastY = event.getY(0)
                }
                invalidate()
                true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount <= 2) {
                    mode = MODE_MOVE
                    val idx = if (event.actionIndex == 0) 1 else 0
                    lastX = event.getX(idx)
                    lastY = event.getY(idx)
                }
                true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                mode = MODE_NONE
                normalizeToRatio(cropRect)
                clampToImage(cropRect)
                invalidate()
                true
            }
            else -> true
        }
    }

    /** 判断触点落在框的哪个手柄/内部。坐标由 View 换算到图片像素。 */
    private fun hitTest(vx: Float, vy: Float): Int {
        val px = (vx - imgLeft) / imgScale
        val py = (vy - imgTop) / imgScale
        val tol = 34f / imgScale // 手柄命中半径（转回图片像素）
        val l = cropRect.left; val t = cropRect.top; val r = cropRect.right; val b = cropRect.bottom
        val nearL = kotlin.math.abs(px - l) <= tol
        val nearR = kotlin.math.abs(px - r) <= tol
        val nearT = kotlin.math.abs(py - t) <= tol
        val nearB = kotlin.math.abs(py - b) <= tol
        if ((nearL || nearR) && (nearT || nearB)) {
            cornerX = if (nearL) l else r
            cornerY = if (nearT) t else b
            return MODE_CORNER
        }
        return MODE_MOVE
    }

    private var cornerX = 0f
    private var cornerY = 0f

    /** 四角缩放：以被拖角到对角的对角线长度决定框大小，保持比例。 */
    private fun resizeFromCorner(base: RectF, dx: Float, dy: Float) {
        val oppositeX = if (cornerX == base.left) base.right else base.left
        val oppositeY = if (cornerY == base.top) base.bottom else base.top
        val curX = cornerX + dx
        val curY = cornerY + dy
        val w = kotlin.math.abs(curX - oppositeX)
        val h = kotlin.math.abs(curY - oppositeY)
        val desiredSide = max(w, h * targetRatio)
        val side = desiredSide.coerceIn(minSide, maxImageSide())
        var ww = side
        var hh = side / targetRatio
        if (hh > imageHeight()) { hh = imageHeight(); ww = hh * targetRatio }
        val signX = if (cornerX < oppositeX) -1f else 1f
        val signY = if (cornerY < oppositeY) -1f else 1f
        cropRect.set(
            oppositeX + signX * ww, oppositeY + signY * hh,
            oppositeX, oppositeY
        )
        normalizeToRatio(cropRect)
        clampToImage(cropRect)
    }

    /** 双指缩放：以框中心为锚点等比缩放。 */
    private fun scaleFromCenter(base: RectF, factor: Float) {
        val cx = base.centerX()
        val cy = base.centerY()
        var w = base.width() * factor
        var h = w / targetRatio
        val maxS = maxImageSide()
        if (w > maxS) { w = maxS; h = w / targetRatio }
        if (h > imageHeight()) { h = imageHeight(); w = h * targetRatio }
        if (w < minSide) { w = minSide; h = w / targetRatio }
        cropRect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        clampToImage(cropRect)
    }

    private fun distance(e: MotionEvent): Float {
        val dx = e.getX(0) - e.getX(1)
        val dy = e.getY(0) - e.getY(1)
        return sqrt(dx * dx + dy * dy)
    }

    private fun imageWidth() = (bitmap?.width ?: 1).toFloat()
    private fun imageHeight() = (bitmap?.height ?: 1).toFloat()

    /** 框宽不得超过图片宽，也不得超过 图片高×比例。 */
    private fun maxImageSide(): Float = min(imageWidth(), imageHeight() * targetRatio)

    /** 强制框符合目标比例（以当前宽度为准，高度随之调整，中心不变）。 */
    private fun normalizeToRatio(r: RectF) {
        val cx = r.centerX()
        val cy = r.centerY()
        var w = r.width()
        val maxS = maxImageSide()
        if (w > maxS) w = maxS
        if (w < minSide) w = minSide
        val h = w / targetRatio
        r.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
    }

    /** 把框整体夹进图片范围（保持尺寸，只移动位置）。 */
    private fun clampToImage(r: RectF) {
        val iw = imageWidth()
        val ih = imageHeight()
        val w = r.width()
        val h = r.height()
        var l = r.left
        var t = r.top
        if (w >= iw) l = 0f else l = l.coerceIn(0f, iw - w)
        if (h >= ih) t = 0f else t = t.coerceIn(0f, ih - h)
        r.set(l, t, l + w, t + h)
    }

    companion object {
        private const val MODE_NONE = 0
        private const val MODE_MOVE = 1
        private const val MODE_CORNER = 2
        private const val MODE_PINCH = 3
    }
}
