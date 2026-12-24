package com.example.photofix

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 单张微调：裁剪 / 调色 / 相框 三个标签自由切换。
 * 点「完成」自动保存这张的参数并结束本页，进入单图展示；
 * 系统侧滑返回视为放弃本次编辑，直接回到概览。
 */
class EditorActivity : AppCompatActivity() {

    private enum class Tab { CROP, TONE, FRAME }

    private lateinit var titleText: TextView
    private lateinit var statusText: TextView
    private lateinit var previewImage: ImageView
    private lateinit var cropView: CropPreviewView
    private lateinit var cropPanel: FrameLayout
    private lateinit var tonePanel: View
    private lateinit var framePanel: View
    private lateinit var tabCrop: Button
    private lateinit var tabTone: Button
    private lateinit var tabFrame: Button
    private lateinit var brightnessSeek: SeekBar
    private lateinit var contrastSeek: SeekBar
    private lateinit var warmthSeek: SeekBar
    private lateinit var saturationSeek: SeekBar

    private var index = -1
    private var work: PhotoWork? = null
    private var tab = Tab.CROP
    private var detailFull: Bitmap? = null
    private var detailFiltered: Bitmap? = null
    private var detailFramed: Bitmap? = null
    private var detailTone: Tone? = null
    private var detailPreset: XmpPreset? = null
    private var detailVariant = 0
    private var detailShape: FrameComposer.Shape? = null
    private var toneDirty = false
    private var frameDirty = false
    private var toneGen = 0
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)
        index = intent.getIntExtra("index", -1)
        work = SessionStore.works.getOrNull(index)
        if (work == null) {
            Toast.makeText(this, "照片不存在", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        titleText = findViewById(R.id.editorTitle)
        statusText = findViewById(R.id.editorStatus)
        previewImage = findViewById(R.id.previewImage)
        cropView = findViewById(R.id.cropView)
        cropPanel = findViewById(R.id.cropPanel)
        tonePanel = findViewById(R.id.tonePanel)
        framePanel = findViewById(R.id.framePanel)
        tabCrop = findViewById(R.id.tabCrop)
        tabTone = findViewById(R.id.tabTone)
        tabFrame = findViewById(R.id.tabFrame)
        brightnessSeek = findViewById(R.id.brightnessSeek)
        contrastSeek = findViewById(R.id.contrastSeek)
        warmthSeek = findViewById(R.id.warmthSeek)
        saturationSeek = findViewById(R.id.saturationSeek)

        val w = work!!
        titleText.text = "第 ${index + 1} 张 · 单张微调"
        detailTone = w.effectiveTone
        detailPreset = w.effectivePreset
        detailVariant = w.variant
        detailShape = w.shapeOverride
        setSeeksFromTone(w.effectiveTone)

        tabCrop.setOnClickListener { switchTab(Tab.CROP) }
        tabTone.setOnClickListener { switchTab(Tab.TONE) }
        tabFrame.setOnClickListener { switchTab(Tab.FRAME) }

        findViewById<Button>(R.id.doneButton).setOnClickListener { finishAndSave() }
        findViewById<Button>(R.id.presetButton).setOnClickListener { showPresetPicker() }
        findViewById<Button>(R.id.resetToneButton).setOnClickListener { resetTone() }
        findViewById<Button>(R.id.changeShapeButton).setOnClickListener { changeShape() }
        findViewById<Button>(R.id.changeCaptionButton).setOnClickListener { changeCaption() }
        findViewById<Button>(R.id.autoShapeButton).setOnClickListener { autoShape() }

        val seekListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                detailPreset = null
                detailTone = toneFromSeeks()
                toneDirty = true
                statusText.text = "手动调色：明暗 %d%% · 对比 %d%% · 色温 %d · 饱和 %d%%".format(
                    brightnessSeek.progress + 70, contrastSeek.progress + 70,
                    warmthSeek.progress - 15, saturationSeek.progress + 60
                )
                previewImage.removeCallbacks(previewRefresh)
                previewImage.postDelayed(previewRefresh, 90)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                detailTone = toneFromSeeks()
                previewImage.removeCallbacks(previewRefresh)
                previewImage.post(previewRefresh)
            }
        }
        brightnessSeek.setOnSeekBarChangeListener(seekListener)
        contrastSeek.setOnSeekBarChangeListener(seekListener)
        warmthSeek.setOnSeekBarChangeListener(seekListener)
        saturationSeek.setOnSeekBarChangeListener(seekListener)

        switchTab(Tab.CROP)
        statusText.text = "正在载入…"
        lifecycleScope.launch {
            val full = withContext(Dispatchers.IO) { decodeFull(w.uri) }
            if (isFinishing || isDestroyed) {
                full?.recycle(); return@launch
            }
            if (full == null) {
                statusText.text = "载入失败"; return@launch
            }
            detailFull = full
            cropView.setBitmap(full, w.effectiveCrop)
            refreshCurrentTab()
        }
    }

    private val previewRefresh = Runnable { refreshTonePreview() }

    /** 离开调色页时先把滑杆/预设写回 work，否则相框页预览会用到旧调色。 */
    private fun commitToneIfDirty() {
        if (!toneDirty) return
        val w = work ?: return
        w.preset = detailPreset
        w.tone = detailTone
        w.markEdited("tone")
        toneDirty = false
    }

    private fun switchTab(next: Tab) {
        if (tab == Tab.TONE && next != Tab.TONE) commitToneIfDirty()
        tab = next
        tabCrop.setBackgroundColor(resolveTabColor(next == Tab.CROP))
        tabTone.setBackgroundColor(resolveTabColor(next == Tab.TONE))
        tabFrame.setBackgroundColor(resolveTabColor(next == Tab.FRAME))
        cropPanel.visibility = if (next == Tab.CROP) View.VISIBLE else View.GONE
        tonePanel.visibility = if (next == Tab.TONE) View.VISIBLE else View.GONE
        framePanel.visibility = if (next == Tab.FRAME) View.VISIBLE else View.GONE
        previewImage.visibility = if (next == Tab.CROP) View.GONE else View.VISIBLE
        refreshCurrentTab()
    }

    private fun resolveTabColor(active: Boolean): Int =
        if (active) android.graphics.Color.parseColor("#E0A458")
        else android.graphics.Color.parseColor("#2A2A2E")

    private fun refreshCurrentTab() {
        if (detailFull == null) return
        when (tab) {
            Tab.CROP -> statusText.text = "拖动四角或框内调整，满意后点「完成（自动保存）」"
            Tab.TONE -> {
                statusText.text = if (detailPreset != null) {
                    "已按场景匹配：${detailPreset?.displayName}\n可换预设或拖滑杆"
                } else "拖动滑杆实时预览"
                refreshTonePreview()
            }
            Tab.FRAME -> refreshFramePreview()
        }
    }

    private fun refreshTonePreview() {
        val full = detailFull ?: return
        val w = work ?: return
        val preset = detailPreset
        val tone = detailTone ?: return
        val gen = ++toneGen
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                val cropped = CropEngine.cropManual(full, w.effectiveCrop)
                val out = if (preset != null) FilterEngine.applyPreset(cropped, preset)
                          else FilterEngine.apply(cropped, tone, 1f)
                if (cropped !== out && !cropped.isRecycled) cropped.recycle()
                out
            }
            if (gen == toneGen && !isFinishing) {
                detailFiltered?.let { if (it !== bmp && !it.isRecycled) it.recycle() }
                detailFiltered = bmp
                previewImage.setImageBitmap(bmp)
            } else if (!bmp.isRecycled) {
                bmp.recycle()
            }
        }
    }

    private fun refreshFramePreview() {
        val full = detailFull ?: return
        val w = work ?: return
        lifecycleScope.launch {
            val (filtered, framed) = withContext(Dispatchers.IO) {
                val f = PhotoPipeline.renderFiltered(full, w)
                val r = PhotoPipeline.frameFromWork(w, f, w.effectivePreset?.displayName)
                f to r.bitmap
            }
            if (isFinishing) {
                if (!filtered.isRecycled) filtered.recycle()
                if (!framed.isRecycled) framed.recycle()
                return@launch
            }
            clearPreviewBitmaps()
            detailFiltered = filtered
            detailFramed = framed
            previewImage.setImageBitmap(framed)
            val shapeName = w.shapeOverride?.label ?: "自动"
            statusText.text = "造型：$shapeName · 文案第 ${w.variant + 1} 版 · 可换造型/文案"
        }
    }

    private fun showPresetPicker() {
        val presets = PresetLibrary.all(this)
        val names = presets.map { it.displayName }.toTypedArray()
        val checked = detailPreset?.let { p -> presets.indexOfFirst { it.name == p.name } } ?: -1
        AlertDialog.Builder(this)
            .setTitle("胶片预设（共 ${presets.size} 款）")
            .setSingleChoiceItems(names, checked) { dialog, which ->
                detailPreset = presets[which]
                toneDirty = true
                statusText.text = "已套用：${presets[which].displayName}\n拖滑杆可切回手动调色"
                refreshTonePreview()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun resetTone() {
        val w = work ?: return
        detailPreset = null
        detailTone = w.baseTone
        toneDirty = true
        setSeeksFromTone(w.baseTone ?: w.effectiveTone)
        statusText.text = "已恢复自动调色"
        refreshTonePreview()
    }

    private fun changeShape() {
        val w = work ?: return
        val all = FrameComposer.allShapes
        val idx = if (w.shapeOverride == null) -1 else all.indexOf(w.shapeOverride)
        w.shapeOverride = all[(idx + 1) % all.size]
        detailShape = w.shapeOverride
        frameDirty = true
        refreshFramePreview()
    }

    private fun autoShape() {
        val w = work ?: return
        w.shapeOverride = null
        detailShape = null
        frameDirty = true
        refreshFramePreview()
    }

    private fun changeCaption() {
        val w = work ?: return
        w.variant++
        detailVariant = w.variant
        frameDirty = true
        refreshFramePreview()
    }

    /** 点「完成」：写回参数、刷新该张缩略图、进入单图展示并结束本页。 */
    private fun finishAndSave() {
        val w = work ?: return
        if (busy) return
        busy = true
        lifecycleScope.launch {
            commitToneIfDirty()
            if (tab == Tab.CROP) {
                detailFull?.let {
                    val rect = cropView.getCropRect()
                    w.cropRect = Rect(rect)
                    w.markEdited("crop")
                }
            }
            if (toneDirty) {
                w.preset = detailPreset
                w.tone = detailTone
                w.markEdited("tone")
            }
            if (frameDirty) {
                w.variant = detailVariant
                w.shapeOverride = detailShape
                w.markEdited("frame")
            }
            w.releaseThumb()
            val full = detailFull
            w.thumb = withContext(Dispatchers.IO) {
                if (full == null || full.isRecycled) null
                else {
                    val filtered = PhotoPipeline.renderFiltered(full, w)
                    val result = PhotoPipeline.frameFromWork(w, filtered, w.effectivePreset?.displayName)
                    val t = PhotoPipeline.makeThumb(result.bitmap)
                    if (!filtered.isRecycled) filtered.recycle()
                    if (!result.bitmap.isRecycled) result.bitmap.recycle()
                    t
                }
            }
            releaseBitmaps()
            startActivity(Intent(this@EditorActivity, ViewerActivity::class.java)
                .putExtra("source", "works")
                .putExtra("index", index))
            finish()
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

    private fun clearPreviewBitmaps() {
        previewImage.setImageBitmap(null)
        detailFiltered?.let { if (!it.isRecycled) it.recycle() }
        detailFiltered = null
        detailFramed?.let { if (!it.isRecycled) it.recycle() }
        detailFramed = null
    }

    private fun releaseBitmaps() {
        cropView.clearBitmap()
        clearPreviewBitmaps()
        detailFull?.let { if (!it.isRecycled) it.recycle() }
        detailFull = null
    }

    private fun toneFromSeeks(): Tone = Tone.fromSliders(
        brightness = brightnessSeek.progress + 70,
        contrast = contrastSeek.progress + 70,
        warmth = warmthSeek.progress - 15,
        saturation = saturationSeek.progress + 60
    )

    private fun setSeeksFromTone(t: Tone) {
        brightnessSeek.progress = ((t.brightness * 100).toInt() - 70).coerceIn(0, brightnessSeek.max)
        contrastSeek.progress = ((t.contrast * 100).toInt() - 70).coerceIn(0, contrastSeek.max)
        warmthSeek.progress = ((t.warmth * 100).toInt() + 15).coerceIn(0, warmthSeek.max)
        saturationSeek.progress = ((t.saturation * 100).toInt() - 60).coerceIn(0, saturationSeek.max)
    }

    override fun onDestroy() {
        super.onDestroy()
        releaseBitmaps()
    }
}
