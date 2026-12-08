package com.example.photofix

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

object ImageLabeler {

    /**
     * ML Kit 默认图像标签模型，离线可用，识别 400+ 类。
     * 返回按置信度排序的前 5 个英文标签，例如 Beach / Food / Person。
     */
    suspend fun labels(context: Context, uri: Uri): List<String> = suspendCoroutine { cont ->
        try {
            val image = InputImage.fromFilePath(context, uri)
            val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
            labeler.process(image)
                .addOnSuccessListener { result ->
                    val tags = result.sortedByDescending { it.confidence }
                        .take(5)
                        .map { it.text }
                    cont.resume(tags)
                }
                .addOnFailureListener {
                    cont.resume(emptyList())
                }
        } catch (e: Exception) {
            cont.resume(emptyList())
        }
    }
}
