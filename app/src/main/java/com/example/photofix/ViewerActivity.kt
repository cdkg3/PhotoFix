package com.example.photofix

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * 单图展示：支持左右滑切换上一张/下一张；系统边缘侧滑返回上一级页面。
 * source = "works"：显示 SessionStore.works 的合成效果；
 * source = "result"：显示临时文件夹中的成片。
 */
class ViewerActivity : AppCompatActivity() {

    private lateinit var titleText: TextView
    private lateinit var viewerImage: ImageView

    private var source = "works"
    private var index = 0
    private var gen = 0
    private var current: Bitmap? = null
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L

    private val total: Int get() = if (source == "result") SessionStore.outputs.size else SessionStore.works.size

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_viewer)
        titleText = findViewById(R.id.viewerTitle)
        viewerImage = findViewById(R.id.viewerImage)
        val removeButton = findViewById<Button>(R.id.removeOneButton)
        source = intent.getStringExtra("source") ?: "works"
        index = intent.getIntExtra("index", 0).coerceIn(0, (total - 1).coerceAtLeast(0))
        if (source == "result") {
            removeButton.visibility = View.VISIBLE
            removeButton.setOnClickListener { confirmRemoveCurrent() }
        }

        val edgePx = 24f * resources.displayMetrics.density
        viewerImage.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    downTime = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    val dt = System.currentTimeMillis() - downTime
                    // 屏幕最边缘留给系统侧滑返回；中间区域横滑切上一张/下一张
                    val inCenter = downX > edgePx && downX < resources.displayMetrics.widthPixels - edgePx
                    if (inCenter && dt < 900 && abs(dx) > 60f && abs(dx) > abs(dy) * 1.5f) {
                        val next = index + if (dx < 0) 1 else -1
                        if (next in 0 until total) {
                            index = next
                            loadCurrent()
                        }
                    }
                    true
                }
                else -> true
            }
        }
        loadCurrent()
    }

    /** 清除当前成片：只移除本张，其余照片的一键另存/覆盖不受影响。 */
    private fun confirmRemoveCurrent() {
        val rec = SessionStore.outputs.getOrNull(index) ?: return
        AlertDialog.Builder(this)
            .setTitle("清除这张成片？")
            .setMessage("仅从本批结果中移除「${rec.displayName}」并删除临时文件夹里对应文件，\n不影响其他照片的一键另存或覆盖，也不会改动手机原图。")
            .setPositiveButton("清除") { _, _ ->
                if (SessionStore.removeOutput(this, index)) {
                    Toast.makeText(this, "已清除这张成片", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun loadCurrent() {
        val myGen = ++gen
        titleText.text = "第 ${index + 1} / $total 张"
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { loadBitmap(index) }
            if (myGen != gen || isFinishing || isDestroyed) {
                bmp?.let { if (!it.isRecycled) it.recycle() }
                return@launch
            }
            current?.let { if (!it.isRecycled) it.recycle() }
            current = bmp
            viewerImage.setImageBitmap(bmp)
        }
    }

    private fun loadBitmap(pos: Int): Bitmap? {
        return try {
            if (source == "result") {
                val rec = SessionStore.outputs.getOrNull(pos) ?: return null
                BitmapFactory.decodeFile(rec.file(this).absolutePath)
            } else {
                val w = SessionStore.works.getOrNull(pos) ?: return null
                val full = decodeFull(w.uri) ?: return null
                try {
                    val filtered = PhotoPipeline.renderFiltered(full, w)
                    val result = PhotoPipeline.frameFromWork(w, filtered, w.effectivePreset?.displayName)
                    if (!filtered.isRecycled) filtered.recycle()
                    result.bitmap
                } finally {
                    if (!full.isRecycled) full.recycle()
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeFull(uri: android.net.Uri): Bitmap? {
        val source = android.graphics.BitmapFactory.decodeStream(contentResolver.openInputStream(uri))
            ?: return null
        val degrees = try {
            contentResolver.openInputStream(uri)?.use {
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

    override fun onDestroy() {
        super.onDestroy()
        viewerImage.setImageBitmap(null)
        current?.let { if (!it.isRecycled) it.recycle() }
        current = null
    }
}
