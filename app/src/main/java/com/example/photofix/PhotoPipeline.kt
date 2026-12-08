package com.example.photofix

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class PhotoResult(
    val bitmap: Bitmap,
    val caption: String,
    val footer: String,
    val style: Style,
    val place: Place?
)

/** 五步流水线：读元数据 → 读内容 → 匹配滤镜 → 生成文案 → 合成相框 */
object PhotoPipeline {

    suspend fun process(context: Context, uri: Uri): PhotoResult = withContext(Dispatchers.IO) {
        // 第 1 步：拍摄时间 + 地点（无 GPS 时地点为 null，文案会退化成"这一站"）
        val meta = ExifReader.read(context, uri)
        val places = PlaceResolver.load(context)
        val place = if (meta.latitude != null && meta.longitude != null) {
            PlaceResolver.nearest(meta.latitude, meta.longitude, places)
        } else null

        // 第 2 步：识别照片内容
        val labels = ImageLabeler.labels(context, uri)

        // 第 3 步：选滤镜 + 应用
        val (style, strength) = FilterEngine.choose(meta.hour, labels)
        val source = BitmapFactory.decodeStream(context.contentResolver.openInputStream(uri))
            ?: throw IllegalStateException("无法解码图片")
        val scaled = scaleDown(source, 1600) // 限制长边，避免大图内存溢出
        val filtered = FilterEngine.apply(scaled, style, strength)

        // 第 4 步：生成文案
        val caption = CaptionEngine.build(place, meta.hour, labels)
        val footer = buildFooter(meta.dateTime, place, style)

        // 第 5 步：套相框合成
        val framed = FrameComposer.compose(filtered, caption, footer)
        PhotoResult(framed, caption, footer, style, place)
    }

    private fun scaleDown(src: Bitmap, maxEdge: Int): Bitmap {
        val longest = maxOf(src.width, src.height)
        if (longest <= maxEdge) return src
        val ratio = maxEdge.toFloat() / longest
        return Bitmap.createScaledBitmap(
            src, (src.width * ratio).toInt(), (src.height * ratio).toInt(), true
        )
    }

    private fun buildFooter(dateTime: String?, place: Place?, style: Style): String {
        val date = dateTime?.take(10)?.replace(':', '.') ?: ""
        return listOf(date, place?.name ?: "", "滤镜「${style.label}」")
            .filter { it.isNotBlank() }
            .joinToString(" · ")
    }
}
