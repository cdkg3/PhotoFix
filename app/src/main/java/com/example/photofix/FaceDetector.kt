package com.example.photofix

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/**
 * 人脸朝向检测（bundled 离线模型，随包打包，不依赖 Google Play 服务）。
 *
 * 用途：人像构图时判断视线方向，让裁剪框在人脸"看向的那一侧"多留白
 * （摄影里的视线空间 / looking room 法则），避免把人脸挤到朝向的角落。
 *
 * 返回最大人脸的：
 *  - box：人脸框（传入 bitmap 的像素坐标）
 *  - yaw：headEulerAngleY，正值=脸朝画面右，负值=朝画面左，接近 0=正面
 * 检测失败或没有人脸返回 null，交由 CropEngine 退回主体/能量中心规则。
 *
 * 关键约定：传入 bitmap 必须与后续裁剪同源同缩放同方向，rotation 固定 0。
 */
object FaceDetector {

    data class FaceInfo(val box: Rect, val yaw: Float) {
        /**
         * 面前方向：+1=面前在画面右侧，-1=面前在画面左侧，0=正面（无明确朝向）。
         * 完全由这张脸实测的 headEulerAngleY 得出：正值=脸朝画面右（面前在右）。
         * 不预设任何画面左右，正面 ±12° 内不强行造留白。
         */
        val frontSide: Int
            get() = if (yaw >= FRONT_MIN_DEG) 1 else if (yaw <= -FRONT_MIN_DEG) -1 else 0

        companion object {
            const val FRONT_MIN_DEG = 12f
        }
    }

    private val detector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .setMinFaceSize(0.15f)
            .build()
        FaceDetection.getClient(options)
    }

    suspend fun detectPrimary(bitmap: Bitmap): FaceInfo? = suspendCoroutine { cont ->
        var resumed = false
        try {
            val image = InputImage.fromBitmap(bitmap, 0)
            detector.process(image)
                .addOnSuccessListener { faces ->
                    // 取面积最大的人脸作为主体
                    val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                    val info = face?.let { FaceInfo(it.boundingBox, it.headEulerAngleY) }
                    if (!resumed) { resumed = true; cont.resume(info) }
                }
                .addOnFailureListener {
                    if (!resumed) { resumed = true; cont.resume(null) }
                }
        } catch (e: Exception) {
            if (!resumed) cont.resume(null)
        }
    }
}
