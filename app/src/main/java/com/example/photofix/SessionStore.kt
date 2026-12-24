package com.example.photofix

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * 跨页面共享的会话数据。
 * 首页选图后写入 works，概览 / 编辑 / 单图展示共用同一份对象，
 * 避免 Parcelable 传递大对象；缩略图由各页面按需释放。
 */
object SessionStore {

    /** 一条成片输出记录：临时文件夹里的文件 ↔ 原始照片 Uri（供覆盖原图）。 */
    data class OutputRecord(
        val fileName: String,
        val originalUri: String,
        val displayName: String
    ) {
        fun file(context: Context): File = File(tempDir(context), fileName)
    }

    var works: MutableList<PhotoWork> = mutableListOf()
    val outputs: MutableList<OutputRecord> = mutableListOf()
    /** 当前 works 是否已完成自动识别（prepare）。 */
    var prepared = false

    /** 临时文件夹：应用专属外部目录，文件管理器可见、不进系统相册、无需存储权限。 */
    fun tempDir(context: Context): File {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?.resolve("PhotoFix_Edited")
            ?: context.filesDir.resolve("PhotoFix_Edited")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun manifestFile(context: Context): File = File(tempDir(context), "manifest.json")

    /** 新导入一批照片时清空旧输出与临时文件夹中的旧成片。 */
    fun reset(context: Context) {
        works.forEach { it.releaseThumb() }
        works = mutableListOf()
        outputs.clear()
        prepared = false
        val dir = tempDir(context)
        dir.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.startsWith("edited_") || f.name == "manifest.json")) f.delete()
        }
    }

    /** 逐张渲染成片并写入临时文件夹，同时生成映射清单。 */
    fun renderAllToTemp(
        context: Context,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): Int {
        outputs.clear()
        val dir = tempDir(context)
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith("edited_")) f.delete()
        }
        var done = 0
        for (w in works) {
            if (w.error == null) {
                val fileName = "edited_%03d.jpg".format(w.index + 1)
                val out = File(dir, fileName)
                val ok = renderOne(context, w, out)
                if (ok) {
                    outputs += OutputRecord(
                        fileName = fileName,
                        originalUri = w.uri.toString(),
                        displayName = displayName(context, w.uri)
                    )
                } else {
                    w.error = "生成成片失败"
                }
            }
            done++
            onProgress(done, works.size)
        }
        saveManifest(context)
        return outputs.size
    }

    private fun renderOne(context: Context, w: PhotoWork, out: File): Boolean {
        return try {
            val full = decodeFull(context, w.uri) ?: return false
            try {
                val filtered = PhotoPipeline.renderFiltered(full, w)
                val result = PhotoPipeline.frameFromWork(w, filtered, w.effectivePreset?.displayName)
                FileOutputStream(out).use { stream ->
                    result.bitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream)
                }
                if (!filtered.isRecycled) filtered.recycle()
                if (!result.bitmap.isRecycled) result.bitmap.recycle()
                true
            } finally {
                if (!full.isRecycled) full.recycle()
            }
        } catch (e: Exception) {
            false
        }
    }

    /** 从本批成片中移除单张：更新清单并删除临时文件夹里对应文件，不影响其余成片。 */
    fun removeOutput(context: Context, position: Int): Boolean {
        val rec = outputs.getOrNull(position) ?: return false
        outputs.removeAt(position)
        rec.file(context).delete()
        saveManifest(context)
        return true
    }

    fun saveManifest(context: Context) {
        val arr = JSONArray()
        outputs.forEach { r ->
            arr.put(JSONObject().apply {
                put("file", r.fileName)
                put("uri", r.originalUri)
                put("name", r.displayName)
            })
        }
        manifestFile(context).writeText(arr.toString())
    }

    fun loadManifest(context: Context) {
        val f = manifestFile(context)
        if (!f.exists()) return
        outputs.clear()
        try {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val rec = OutputRecord(
                    fileName = o.optString("file"),
                    originalUri = o.optString("uri"),
                    displayName = o.optString("name")
                )
                if (rec.file(context).exists()) outputs += rec
            }
        } catch (_: Exception) {
            outputs.clear()
        }
    }

    /** 取原始文件的显示名，用于「覆盖原图」提示。 */
    fun displayName(context: Context, uri: Uri): String {
        try {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                DocumentsContract.getDocumentId(uri)?.let { id ->
                    val parts = id.split(":")
                    if (parts.size > 1 && parts[1].contains('/')) return parts[1].substringAfterLast('/')
                }
            }
            val cursor: Cursor? = context.contentResolver.query(
                uri, arrayOf(MediaStore.Images.Media.DISPLAY_NAME), null, null, null
            )
            cursor?.use { c ->
                val idx = c.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) return c.getString(idx)
            }
        } catch (_: Exception) {}
        return uri.lastPathSegment ?: "原图"
    }

    /** 按 EXIF 转正并缩放到最长边 2400，与 prepare 口径一致。 */
    private fun decodeFull(context: Context, uri: Uri): Bitmap? {
        val source = android.graphics.BitmapFactory.decodeStream(context.contentResolver.openInputStream(uri))
            ?: return null
        val degrees = try {
            context.contentResolver.openInputStream(uri)?.use {
                androidx.exifinterface.media.ExifInterface(it).getAttributeInt(
                    androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION,
                    androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
                )
            } ?: androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL
        }
        val angle = when (degrees) {
            androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val upright = if (angle == 0f) source else {
            val matrix = android.graphics.Matrix().apply { postRotate(angle) }
            val r = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
            if (r !== source && !source.isRecycled) source.recycle()
            r
        }
        val longest = maxOf(upright.width, upright.height)
        if (longest <= 2400) return upright
        val ratio = 2400f / longest
        val scaled = Bitmap.createScaledBitmap(
            upright, (upright.width * ratio).toInt(), (upright.height * ratio).toInt(), true
        )
        if (scaled !== upright && !upright.isRecycled) upright.recycle()
        return scaled
    }
}
