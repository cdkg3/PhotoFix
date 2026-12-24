package com.example.photofix

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一个 Lightroom 预设的简化参数（从 XMP 转换而来）。
 *
 * 单位约定（保持与 LR 一致，渲染时再归一化）：
 *   exp/con/hi/sh/wh/bk/sat/vib/grain/vig/clar/sharp: -100~100
 *   temp: 色温 K（约 2000~12000），tint: -100~100
 *   cg: 三向颜色分级，key=s/m/h/g，value=[hue(0~360), sat(0~100), lum]
 *   curve: 主色调曲线控制点 [[x,y],...]，x/y ∈ 0~255
 */
data class XmpPreset(
    val name: String,
    val cnName: String = "",
    /** 历次改名前的旧名拼接（n 之外的 ocn/ocn2/ocn3），供场景匹配关键词命中。 */
    val oldNames: String = "",
    /** 人工审核的场景锚点标签（presets.json 的 tags 字段），如 SNOW / FOREST / NIGHT。 */
    val tags: List<String> = emptyList(),
    val mono: Boolean = false,
    val exp: Int = 0,
    val con: Int = 0,
    val hi: Int = 0,
    val sh: Int = 0,
    val wh: Int = 0,
    val bk: Int = 0,
    val sat: Int = 0,
    val vib: Int = 0,
    val grain: Int = 0,
    val vig: Int = 0,
    val temp: Int = 0,
    val tint: Int = 0,
    val clar: Int = 0,
    val sharp: Int = 0,
    val cg: Map<String, IntArray> = emptyMap(),
    val cgBlending: Int = 75,
    val cgBalance: Int = 0,
    val curve: List<Pair<Int, Int>> = emptyList()
) {
    /** 界面显示名：优先中文，缺失时回退英文原名。 */
    val displayName: String get() = cnName.ifEmpty { name }

    companion object {
        fun fromJson(o: JSONObject): XmpPreset {
            val cg = mutableMapOf<String, IntArray>()
            o.optJSONObject("cg")?.let { cgo ->
                for (k in listOf("s", "m", "h", "g")) {
                    cgo.optJSONArray(k)?.let { arr ->
                        cg[k] = intArrayOf(
                            arr.optInt(0, 0), arr.optInt(1, 0), arr.optInt(2, 0)
                        )
                    }
                }
            }
            val curve = mutableListOf<Pair<Int, Int>>()
            o.optJSONArray("curve")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val pt = arr.optJSONArray(i) ?: continue
                    curve += pt.optInt(0) to pt.optInt(1)
                }
            }
            val oldNames = buildString {
                for (k in listOf("ocn2", "ocn3")) {
                    val v = o.optString(k, "")
                    if (v.isNotBlank()) { append(v).append(' ') }
                }
            }.trim()
            val tags = mutableListOf<String>()
            o.optJSONArray("tags")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i)
                    if (v.isNotBlank()) tags += v
                }
            }
            return XmpPreset(
                name = o.optString("n", "未命名"),
                cnName = o.optString("cn", ""),
                oldNames = oldNames,
                tags = tags,
                mono = o.optInt("mono") == 1,
                exp = o.optInt("exp"), con = o.optInt("con"),
                hi = o.optInt("hi"), sh = o.optInt("sh"),
                wh = o.optInt("wh"), bk = o.optInt("bk"),
                sat = o.optInt("sat"), vib = o.optInt("vib"),
                grain = o.optInt("grain"), vig = o.optInt("vig"),
                temp = o.optInt("temp"), tint = o.optInt("tint"),
                clar = o.optInt("clar"), sharp = o.optInt("sharp"),
                cg = cg,
                cgBlending = o.optInt("cgb", 75),
                cgBalance = o.optInt("cgbal"),
                curve = curve
            )
        }
    }
}

/** 预设仓库：App 启动时从 assets 读一次，缓存到内存。 */
object PresetLibrary {
    private var cache: List<XmpPreset>? = null

    fun all(context: Context): List<XmpPreset> {
        cache?.let { return it }
        val json = context.assets.open("presets.json").bufferedReader().use { it.readText() }
        val arr = JSONArray(json)
        val list = (0 until arr.length()).map { XmpPreset.fromJson(arr.getJSONObject(it)) }
        cache = list
        return list
    }

    /** 按名字取预设 */
    fun find(context: Context, name: String): XmpPreset? =
        all(context).firstOrNull { it.name == name }
}
