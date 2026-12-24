package com.example.photofix

import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.GridView
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 临时文件夹概览：展示成片；点进去看效果；
 * 「一键另存到手机」写入相册，「覆盖手机原图」写回原始 Uri；
 * 完成后清空页面栈回首页。
 */
class ResultActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var grid: GridView
    private lateinit var saveAllButton: Button
    private lateinit var overwriteButton: Button
    private var adapter: BaseAdapter? = null
    private var overwriteLauncher: ActivityResultLauncher<IntentSenderRequest>? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_result)
        statusText = findViewById(R.id.resultStatus)
        grid = findViewById(R.id.resultGrid)
        saveAllButton = findViewById(R.id.saveAllButton)
        overwriteButton = findViewById(R.id.overwriteButton)

        SessionStore.loadManifest(this)
        val records = SessionStore.outputs
        updateStatus()
        adapter = object : BaseAdapter() {
            override fun getCount() = records.size
            override fun getItem(position: Int) = records[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: View.inflate(this@ResultActivity, R.layout.grid_photo_item, null)
                val thumb = view.findViewById<ImageView>(R.id.gridThumb)
                val index = view.findViewById<TextView>(R.id.gridIndex)
                val badge = view.findViewById<TextView>(R.id.gridBadge)
                val status = view.findViewById<TextView>(R.id.gridStatus)
                val remove = view.findViewById<TextView>(R.id.gridRemove)
                val rec = records[position]
                thumb.setImageBitmap(thumbOf(rec.file(this@ResultActivity)))
                index.text = "${position + 1}"
                badge.visibility = View.GONE
                status.text = ""
                remove.visibility = View.VISIBLE
                remove.setOnClickListener { confirmRemove(position) }
                view.setOnClickListener {
                    startActivity(Intent(this@ResultActivity, ViewerActivity::class.java)
                        .putExtra("source", "result")
                        .putExtra("index", position))
                }
                return view
            }
        }
        grid.adapter = adapter
        saveAllButton.setOnClickListener { saveAllToGallery() }
        overwriteButton.setOnClickListener { confirmOverwrite() }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            overwriteLauncher = registerForActivityResult(
                ActivityResultContracts.StartIntentSenderForResult()
            ) { result ->
                if (result.resultCode == RESULT_OK) performOverwrite()
                else Toast.makeText(this, "未授权修改原图，可改用「一键另存到手机」", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshList()
    }

    private fun updateStatus() {
        val n = SessionStore.outputs.size
        statusText.text = if (n == 0) "已清空本批成片，可返回概览重新生成"
        else "共 $n 张成片存于临时文件夹，点进去看效果；点右上角「×」可清除单张"
    }

    /** 从单图展示页返回或清除单张后，重新读取清单并刷新网格。 */
    private fun refreshList() {
        SessionStore.loadManifest(this)
        updateStatus()
        adapter?.notifyDataSetChanged()
    }

    /** 清除单张成片：只移除本张，不影响其余照片的一键另存或覆盖。 */
    private fun confirmRemove(position: Int) {
        if (busy) {
            Toast.makeText(this, "正在保存中，请稍候", Toast.LENGTH_SHORT).show()
            return
        }
        val rec = SessionStore.outputs.getOrNull(position) ?: return
        AlertDialog.Builder(this)
            .setTitle("清除这张成片？")
            .setMessage("仅从本批结果中移除「${rec.displayName}」并删除临时文件夹里对应文件，\n不影响其他照片的一键另存或覆盖，也不会改动手机原图。")
            .setPositiveButton("清除") { _, _ ->
                if (SessionStore.removeOutput(this, position)) {
                    Toast.makeText(this, "已清除这张成片", Toast.LENGTH_SHORT).show()
                    refreshList()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun thumbOf(file: java.io.File): Bitmap? {
        return try {
            val raw = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            val t = PhotoPipeline.makeThumb(raw)
            if (t !== raw && !raw.isRecycled) raw.recycle()
            t
        } catch (_: Exception) {
            null
        }
    }

    /** 一键另存到手机相册（新建副本，不动原图）。 */
    private fun saveAllToGallery() {
        if (busy) return
        val records = SessionStore.outputs.toList()
        if (records.isEmpty()) return
        busy = true
        saveAllButton.isEnabled = false
        statusText.text = "正在另存…"
        lifecycleScope.launch {
            var ok = 0
            withContext(Dispatchers.IO) {
                for (rec in records) {
                    if (saveCopyToMediaStore(rec.file(this@ResultActivity))) ok++
                }
            }
            Toast.makeText(this@ResultActivity, "已另存 $ok / ${records.size} 张到相册", Toast.LENGTH_SHORT).show()
            backToHome()
        }
    }

    private fun saveCopyToMediaStore(file: java.io.File): Boolean {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.DISPLAY_NAME,
                    "PhotoFix_${System.currentTimeMillis()}_${(Math.random() * 10000).toInt()}.jpg")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PhotoFix")
                }
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return false
            contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            } ?: return false
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun confirmOverwrite() {
        val records = SessionStore.outputs
        if (records.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("覆盖手机原图？")
            .setMessage("将用 ${records.size} 张成片直接覆盖对应的原始照片。\n覆盖后原图不可恢复，如需保留请先点「一键另存到手机」。")
            .setPositiveButton("确认覆盖") { _, _ -> requestOverwritePermission() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun requestOverwritePermission() {
        val uris = SessionStore.outputs.mapNotNull {
            runCatching { Uri.parse(it.originalUri) }.getOrNull()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val launcher = overwriteLauncher
            if (launcher == null || uris.isEmpty()) {
                Toast.makeText(this, "当前照片来源不支持覆盖，请改用「一键另存到手机」", Toast.LENGTH_SHORT).show()
                return
            }
            try {
                val pending = MediaStore.createWriteRequest(contentResolver, uris.distinct())
                launcher.launch(IntentSenderRequest.Builder(pending.intentSender).build())
            } catch (_: Exception) {
                Toast.makeText(this, "当前照片来源不支持覆盖，请改用「一键另存到手机」", Toast.LENGTH_SHORT).show()
            }
        } else {
            performOverwrite()
        }
    }

    private fun performOverwrite() {
        if (busy) return
        val records = SessionStore.outputs.toList()
        busy = true
        overwriteButton.isEnabled = false
        statusText.text = "正在覆盖原图…"
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                var n = 0
                for (rec in records) {
                    try {
                        val outUri = Uri.parse(rec.originalUri)
                        contentResolver.openOutputStream(outUri, "w")?.use { out ->
                            rec.file(this@ResultActivity).inputStream().use { it.copyTo(out) }
                        }
                        n++
                    } catch (_: Exception) {}
                }
                n
            }
            Toast.makeText(this@ResultActivity, "已覆盖 $ok / ${records.size} 张原图", Toast.LENGTH_SHORT).show()
            backToHome()
        }
    }

    /** 完成后回到首页并清空页面栈，此时再侧滑即退出 App。 */
    private fun backToHome() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        finish()
    }
}
