package com.example.photofix

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * 首页：只负责选照片。
 * 选完进入「所有照片概览」；概览逐层侧滑返回到这里，再侧滑即退出 App。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView

    private val pickPhotos = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            SessionStore.reset(this)
            SessionStore.works = uris.mapIndexed { i, u -> PhotoWork(u, i) }.toMutableList()
            startActivity(Intent(this, OverviewActivity::class.java))
        }
    }

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.all { it }) pickPhotos.launch("image/*")
        else statusText.text = "需要相册权限才能读取照片"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        statusText = findViewById(R.id.statusText)
        statusText.text = "选好照片后会自动识别场景并算好裁剪、调色、相框，再逐张微调"
        findViewById<Button>(R.id.pickButton).setOnClickListener { ensurePermissionsThenPick() }
    }

    private fun ensurePermissionsThenPick() {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.READ_MEDIA_IMAGES)
        } else {
            permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        permissions.add(Manifest.permission.ACCESS_MEDIA_LOCATION)
        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) pickPhotos.launch("image/*")
        else requestPermissions.launch(missing.toTypedArray())
    }

    override fun onDestroy() {
        super.onDestroy()
        SessionStore.works.forEach { it.releaseThumb() }
    }
}
