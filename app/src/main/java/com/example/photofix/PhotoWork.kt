package com.example.photofix

import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri

/**
 * 批量流程中单张照片的工作状态。
 *
 * 全程只保留轻量元数据 + 当前步骤的缩略图，不长期持有完整尺寸位图，
 * 避免批量导入几十张时 OOM。完整位图在单张编辑 / 批量保存时按需 decode，
 * 用完立即回收。
 */
class PhotoWork(
    val uri: Uri,
    val index: Int
) {
    // ---- 识别元数据（prepare 阶段得到）----
    var scene: SceneContext? = null
    var place: Place? = null
    var hour: Int? = null
    var labels: List<String> = emptyList()
    var dateTime: String? = null
    var autoCrop: Rect? = null          // 自动构图算出的初始框
    var baseTone: Tone? = null          // 自动调色
    var suggestedPreset: XmpPreset? = null  // 按场景自动匹配的预设

    // ---- 用户可改的各步骤参数 ----
    var cropRect: Rect? = null          // null = 使用 autoCrop
    var tone: Tone? = null              // null = 使用 baseTone
    var preset: XmpPreset? = null       // 非 null 时覆盖 tone 走预设引擎
    var variant: Int = 0                // 文案变体
    var shapeOverride: FrameComposer.Shape? = null  // 相框造型，null=自动

    // ---- 概览缩略图（同一时刻通常只保留当前步骤的一种）----
    var thumb: Bitmap? = null
    var error: String? = null

    // ---- 被手动改过的步骤标记（概览角标显示「改」）----
    private val editedSteps = mutableSetOf<String>()

    val effectiveCrop: Rect get() = cropRect ?: autoCrop ?: Rect()
    val effectiveTone: Tone get() = tone ?: baseTone ?: Tone.fromSliders(100, 100, 15, 100)
    val effectivePreset: XmpPreset? get() = preset

    fun markEdited(step: String) { editedSteps.add(step) }
    fun isEdited(step: String) = editedSteps.contains(step)
    fun editedBadge(): String = buildString {
        if (isEdited("crop")) append("改")
        if (isEdited("tone")) append("调")
        if (isEdited("frame")) append("框")
    }

    fun releaseThumb() {
        thumb?.let { if (!it.isRecycled) it.recycle() }
        thumb = null
    }
}
