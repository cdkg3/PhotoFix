package com.example.photofix

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.widget.Button
import android.widget.GridView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 所有照片概览：导入后自动识别并展示每张的自动效果缩略图。
 * 点某张 → 单张编辑；点「生成成片」→ 写入临时文件夹 → 临时文件夹概览。
 * 系统侧滑返回 → 首页。
 */
class OverviewActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var grid: GridView
    private lateinit var generateButton: Button
    private var adapter: PhotoGridAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_overview)
        statusText = findViewById(R.id.overviewStatus)
        grid = findViewById(R.id.overviewGrid)
        generateButton = findViewById(R.id.generateButton)

        adapter = PhotoGridAdapter(this, SessionStore.works) { pos ->
            val w = SessionStore.works[pos]
            if (w.error != null) {
                android.widget.Toast.makeText(this, "这张处理失败，已跳过", android.widget.Toast.LENGTH_SHORT).show()
                return@PhotoGridAdapter
            }
            startActivity(Intent(this, EditorActivity::class.java).putExtra("index", pos))
        }
        grid.adapter = adapter

        generateButton.setOnClickListener { generateAll() }

        if (!SessionStore.prepared) prepareAll()
        else {
            generateButton.isEnabled = true
            statusText.text = "点某张微调，或直接点「生成成片」"
        }
    }

    override fun onResume() {
        super.onResume()
        adapter?.notifyDataSetChanged()
    }

    /** 逐张自动识别：场景、人脸朝向裁剪、451 预设匹配、自动调色与缩略图。 */
    private fun prepareAll() {
        generateButton.isEnabled = false
        val works = SessionStore.works
        statusText.text = "正在识别 ${works.size} 张照片…"
        lifecycleScope.launch {
            var ok = 0
            for (w in works) {
                try {
                    val p = withContext(Dispatchers.IO) { PhotoPipeline.prepare(this@OverviewActivity, w.uri) }
                    w.scene = p.scene
                    w.place = p.place
                    w.hour = p.hour
                    w.labels = p.labels
                    w.dateTime = p.dateTime
                    w.autoCrop = p.initialCrop
                    w.cropRect = Rect(p.initialCrop)
                    w.baseTone = p.baseTone
                    w.tone = p.baseTone
                    w.suggestedPreset = p.suggestedPreset
                    w.preset = p.suggestedPreset
                    w.thumb = withContext(Dispatchers.IO) {
                        val filtered = PhotoPipeline.renderFiltered(p.scaled, w)
                        val t = PhotoPipeline.makeThumb(filtered)
                        if (!filtered.isRecycled) filtered.recycle()
                        t
                    }
                    if (!p.scaled.isRecycled) p.scaled.recycle()
                    ok++
                } catch (e: Exception) {
                    w.error = e.message ?: "处理失败"
                }
                adapter?.notifyDataSetChanged()
                statusText.text = "正在识别… ${ok}/${works.size}"
            }
            SessionStore.prepared = true
            generateButton.isEnabled = ok > 0
            statusText.text = if (ok > 0) {
                "已自动处理 $ok 张。点某张可微调，满意后点「生成成片」"
            } else {
                "全部处理失败，请返回重新选择照片"
            }
        }
    }

    /** 全部成片写入临时文件夹，然后进入临时文件夹概览。 */
    private fun generateAll() {
        generateButton.isEnabled = false
        statusText.text = "正在生成成片…"
        lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                SessionStore.renderAllToTemp(this@OverviewActivity) { done, total ->
                    runOnUiThread { statusText.text = "正在生成成片… ${done}/${total}" }
                }
            }
            if (count > 0) {
                startActivity(Intent(this@OverviewActivity, ResultActivity::class.java))
            } else {
                generateButton.isEnabled = true
                statusText.text = "生成失败，请重试"
            }
        }
    }
}
