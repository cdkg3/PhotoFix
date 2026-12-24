package com.example.photofix

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * 方案A：ML Kit 对象检测（bundled 离线模型，随包打包，不依赖 Google Play 服务）。
 *
 * - SINGLE_IMAGE_MODE：单图模式，静态照片专用，只返回最显著对象；
 * - 不调用 enableMultipleObjects()：只要一个主体框，不要一堆背景框；
 * - 返回主体边界框（相对传入 bitmap 的像素坐标）；检测失败或没识别出对象返回 null，
 *   交由 CropEngine 退回"能量中心"裁剪，保证任何照片都能出片。
 *
 * 关键约定：传入的 bitmap 必须与后续裁剪用的是同一张（同缩放、同方向），
 * 这样框坐标才对得上，所以这里 rotation 固定传 0，不做额外旋转变换。
 */
object SubjectDetector {

    suspend fun detectMostSalient(bitmap: Bitmap): Rect? = suspendCoroutine { cont ->
        var resumed = false
        try {
            val options = ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
                .build()
            val detector = ObjectDetection.getClient(options)
            val image = InputImage.fromBitmap(bitmap, 0)
            detector.process(image)
                .addOnSuccessListener { objects ->
                    // SINGLE_IMAGE_MODE 下最多一个对象；取第一个即最显著主体
                    val box = objects.firstOrNull()?.boundingBox
                    if (!resumed) { resumed = true; cont.resume(box) }
                    detector.close()
                }
                .addOnFailureListener {
                    if (!resumed) { resumed = true; cont.resume(null) }
                    detector.close()
                }
        } catch (e: Exception) {
            if (!resumed) cont.resume(null)
        }
    }
}
