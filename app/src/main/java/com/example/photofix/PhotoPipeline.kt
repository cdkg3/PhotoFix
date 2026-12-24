package com.example.photofix

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 分步处理用的准备数据：已解码、转正、缩放，但尚未裁剪。
 * 裁剪阶段拿到 scaled + initialCrop 交给 CropPreviewView 手势调整。
 */
data class PreparedPhoto(
    val scaled: Bitmap,          // 转正、缩放后的完整图（未裁剪）
    val initialCrop: Rect,       // 自动构图算出的初始裁剪框（图片像素坐标）
    val baseTone: Tone,          // 自动算出的默认调色，作为滑杆初值
    val place: Place?,
    val hour: Int?,
    val labels: List<String>,
    val dateTime: String?,
    val scene: SceneContext,
    val suggestedPreset: XmpPreset?   // 按场景自动匹配的预设，null=无合适候选
)

data class PhotoResult(
    val bitmap: Bitmap,
    val caption: String,
    val footer: String,
    val tone: Tone,
    val shape: FrameComposer.Shape,
    val place: Place?
)

/**
 * 逐张三步流水线：
 *   prepare（解码+识别+算初始框） → 裁剪阶段（手势） → 调色阶段（滑杆） → frame（文案+相框）
 */
object PhotoPipeline {

    /** 兼容入口：一次性跑完（自动裁剪+自动调色+自动相框），预留给不需要分步的调用方。 */
    suspend fun process(context: Context, uri: Uri): PhotoResult {
        val prepared = prepare(context, uri)
        val cropped = CropEngine.cropManual(prepared.scaled, prepared.initialCrop)
        return frame(prepared, cropped, prepared.baseTone, 0, null)
    }

    /**
     * 准备阶段：读时间地点 + 识别内容 + 解码转正缩放 + 算初始裁剪框 + 场景归类。
     * 不实际裁剪，把完整图和初始框交给裁剪阶段做手势调整。
     */
    suspend fun prepare(context: Context, uri: Uri): PreparedPhoto = withContext(Dispatchers.IO) {
        val meta = ExifReader.read(context, uri)
        val places = PlaceResolver.load(context)
        val place = if (meta.latitude != null && meta.longitude != null) {
            PlaceResolver.nearest(meta.latitude, meta.longitude, places)
        } else null

        val labels = ImageLabeler.labels(context, uri)
        val (tone, _) = FilterEngine.choose(meta.hour, labels, place)

        val source = BitmapFactory.decodeStream(context.contentResolver.openInputStream(uri))
            ?: throw IllegalStateException("无法解码图片")
        val upright = rotateByExif(source, context, uri)
        val scaled = scaleDown(upright, 2400)
        if (source !== scaled) source.recycle()
        if (upright !== source && upright !== scaled) upright.recycle()

        // 主体检测 + 人脸朝向检测 + 自动构图，算出初始裁剪框（手势可再调）
        val subject = SubjectDetector.detectMostSalient(scaled)
        val face = FaceDetector.detectPrimary(scaled)
        val initialCrop = CropEngine.initialRect(scaled, subject, labels, face)

        val scene = SceneClassifier.classify(labels, meta.dateTime, place?.name, meta.hour)
        val suggestedPreset = PresetMatcher.match(scene, PresetLibrary.all(context))
        PreparedPhoto(scaled, initialCrop, tone, place, meta.hour, labels, meta.dateTime, scene, suggestedPreset)
    }

    /** 裁剪阶段产出：把用户确认的手势框作用到完整图。 */
    fun applyCrop(prepared: PreparedPhoto, rect: Rect): Bitmap =
        CropEngine.cropManual(prepared.scaled, rect)

    /** 调色阶段产出：给裁剪后的图套 Tone，返回"未套相框"的预览位图。 */
    fun applyTone(cropped: Bitmap, tone: Tone): Bitmap =
        FilterEngine.apply(cropped, tone, 1f)

    /** 调色阶段产出（胶片预设）：给裁剪后的图套 Lightroom 预设。 */
    fun applyPreset(cropped: Bitmap, preset: XmpPreset): Bitmap =
        FilterEngine.applyPreset(cropped, preset)

    /**
     * 相框阶段产出：调色后的图 + 文案 + 相框，生成最终成片。
     * variant 换文案，shapeOverride 手动指定造型（null=自动）。
     */
    fun frame(
        prepared: PreparedPhoto, cropped: Bitmap, tone: Tone,
        variant: Int, shapeOverride: FrameComposer.Shape?
    ): PhotoResult = frameFiltered(prepared, FilterEngine.apply(cropped, tone, 1f), tone, variant, shapeOverride)

    /** 复用已调色的位图套相框，供相框阶段反复换造型/换文案，不重复调色。
     *  presetName 非空时页脚显示预设名，否则显示 tone.label。 */
    fun frameFiltered(
        prepared: PreparedPhoto, filtered: Bitmap, tone: Tone,
        variant: Int, shapeOverride: FrameComposer.Shape?,
        presetName: String? = null
    ): PhotoResult {
        val caption = CaptionEngine.build(prepared.scene, variant)
        val footer = buildFooter(prepared.dateTime, prepared.place, presetName ?: tone.label)
        val shape = shapeOverride ?: FrameComposer.autoShape(prepared.scene)
        val framed = FrameComposer.compose(filtered, caption, footer, prepared.scene, shape)
        return PhotoResult(framed, caption, footer, tone, shape, prepared.place)
    }

    /** 按 EXIF Orientation 把照片转正。 */
    private fun rotateByExif(src: Bitmap, context: Context, uri: Uri): Bitmap {
        val degrees = try {
            context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
                ?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val angle = when (degrees) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (angle == 0f) return src
        val matrix = Matrix().apply { postRotate(angle) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    private fun scaleDown(src: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(src.width, src.height)
        if (longest <= maxEdge) return src
        val ratio = maxEdge.toFloat() / longest
        return Bitmap.createScaledBitmap(
            src, (src.width * ratio).toInt(), (src.height * ratio).toInt(), true
        )
    }

    private fun buildFooter(dateTime: String?, place: Place?, toneLabel: String): String {
        val date = dateTime?.take(10)?.replace(':', '.') ?: ""
        return listOf(date, place?.name ?: "", "调色「${toneLabel}」")
            .filter { it.isNotBlank() }
            .joinToString(" · ")
    }

    // ==================== 批量流程专用 ====================

    /** 生成概览缩略图（最长边 maxEdge），供网格显示，用完的源图由调用方回收。 */
    fun makeThumb(src: Bitmap, maxEdge: Int = 320): Bitmap {
        val scale = maxEdge.toFloat() / maxOf(src.width, src.height)
        if (scale >= 1f) return src.copy(Bitmap.Config.ARGB_8888, false)
        return Bitmap.createScaledBitmap(
            src, maxOf(1, (src.width * scale).toInt()), maxOf(1, (src.height * scale).toInt()), true
        )
    }

    /** 裁剪概览缩略图：在缩略图上画出自动裁剪框 + 三分线，让用户在网格里就能看到框定位置。 */
    fun makeCropThumb(src: Bitmap, crop: Rect, maxEdge: Int = 320): Bitmap {
        val scale = maxEdge.toFloat() / maxOf(src.width, src.height)
        val tw = maxOf(1, (src.width * scale).toInt())
        val th = maxOf(1, (src.height * scale).toInt())
        val base = Bitmap.createScaledBitmap(src, tw, th, true)
        val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(base, 0f, 0f, null)
        base.recycle()

        val f = RectF(crop.left * scale, crop.top * scale, crop.right * scale, crop.bottom * scale)
        val mask = Paint().apply { color = Color.parseColor("#99000000") }
        if (f.left > 0f) canvas.drawRect(0f, 0f, f.left, th.toFloat(), mask)
        if (f.right < tw) canvas.drawRect(f.right, 0f, tw.toFloat(), th.toFloat(), mask)
        if (f.top > 0f) canvas.drawRect(f.left, 0f, f.right, f.top, mask)
        if (f.bottom < th) canvas.drawRect(f.left, f.bottom, f.right, th.toFloat(), mask)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2.5f
        }
        canvas.drawRect(f, border)
        return out
    }

    /**
     * 批量流程：把单张 work 的裁剪框 + 调色参数作用到完整图，返回"未套框"的调色图。
     * 单张编辑预览、批量保存都走这里，保证概览与成片参数一致。
     */
    fun renderFiltered(src: Bitmap, work: PhotoWork): Bitmap {
        val cropped = CropEngine.cropManual(src, work.effectiveCrop)
        val preset = work.effectivePreset
        val out = if (preset != null) FilterEngine.applyPreset(cropped, preset)
                  else FilterEngine.apply(cropped, work.effectiveTone, 1f)
        if (cropped !== out && cropped !== src) cropped.recycle()
        return out
    }

    /** 批量流程：按 work 元数据把调色图套框成最终 PhotoResult。 */
    fun frameFromWork(
        work: PhotoWork, filtered: Bitmap, presetName: String? = null
    ): PhotoResult {
        val scene = work.scene ?: SceneContext(Scene.GENERAL, Season.AUTUMN, work.hour, work.place?.name ?: "")
        val tone = work.effectiveTone
        val caption = CaptionEngine.build(scene, work.variant)
        val footer = buildFooter(
            work.dateTime, work.place, presetName ?: work.effectivePreset?.displayName ?: tone.label
        )
        val shape = work.shapeOverride ?: FrameComposer.autoShape(scene)
        val framed = FrameComposer.compose(filtered, caption, footer, scene, shape)
        return PhotoResult(framed, caption, footer, tone, shape, work.place)
    }
}
