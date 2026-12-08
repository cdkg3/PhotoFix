package com.example.photofix

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var previewImage: ImageView
    private var results: MutableList<PhotoResult> = mutableListOf()

    private val pickPhotos = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            processPhotos(uris)
        }
    }

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.all { it }) {
            pickPhotos.launch("image/*")
        } else {
            statusText.text = "需要相册权限才能读取照片"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        previewImage = findViewById(R.id.previewImage)
        findViewById<Button>(R.id.pickButton).setOnClickListener {
            ensurePermissionsThenPick()
        }
    }

    private fun ensurePermissionsThenPick() {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        // 安卓10+ 读 GPS 必须要这个权限
        permissions.add(Manifest.permission.ACCESS_MEDIA_LOCATION)

        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            pickPhotos.launch("image/*")
        } else {
            requestPermissions.launch(missing.toTypedArray())
        }
    }

    private fun processPhotos(uris: List<Uri>) {
        results.clear()
        previewImage.visibility = View.GONE
        lifecycleScope.launch {
            for ((index, uri) in uris.withIndex()) {
                statusText.text = "处理中 ${index + 1}/${uris.size}…"
                try {
                    val result = PhotoPipeline.process(this@MainActivity, uri)
                    results.add(result)
                    if (index == 0) {
                        previewImage.setImageBitmap(result.bitmap)
                        previewImage.visibility = View.VISIBLE
                    }
                } catch (e: Exception) {
                    statusText.text = "第 ${index + 1} 张处理失败：${e.message}"
                }
            }
            val first = results.firstOrNull()
            statusText.text = if (first != null) {
                "完成 ${results.size} 张 · ${first.style.label} · ${first.caption}\n点击「保存到相册」导出"
            } else {
                "没有成功处理的照片"
            }
        }
    }

    fun saveResults(view: View) {
        if (results.isEmpty()) {
            Toast.makeText(this, "还没有成片", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            var saved = 0
            for (result in results) {
                if (saveToGallery(result.bitmap)) saved++
            }
            Toast.makeText(this@MainActivity, "已保存 $saved / ${results.size} 张到相册", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveToGallery(bitmap: Bitmap): Boolean {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(
                    MediaStore.Images.Media.DISPLAY_NAME,
                    "PhotoFix_${System.currentTimeMillis()}.jpg"
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PhotoFix")
                }
            }
            val uri = contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                values
            ) ?: return false
            contentResolver.openOutputStream(uri)?.use { stream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, stream)
            } ?: return false
            true
        } catch (e: Exception) {
            false
        }
    }
}
