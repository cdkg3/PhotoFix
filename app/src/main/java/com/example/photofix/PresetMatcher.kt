package com.example.photofix

/**
 * 场景 → 胶片预设自动匹配器。
 *
 * 规则来源：摄影后期通用搭配逻辑（检索归纳）：
 *   人像=肤色优先/阴影提亮/柔化对比；美食=暖调+高饱和；雪=冷调通透+高对比；
 *   花=明亮淡彩；海=青蓝通透；天空/日落=暖调高对比；城市夜景=暗调+颗粒；
 *   山野森林=暖调沉稳+锐化。
 *
 * 匹配策略（两段式，已用 tools/verify_matcher.py 验证）：
 *   ① 关键词主锚：人工审核的 tags（场景标签）+ 英文原名 n + 中文旧名 ocn2/ocn3
 *      命中场景词，每项 -1200 分；英文词按完整单词边界匹配（tree 不能命中 street）。
 *   ② 参数距离辅：明暗/阴影/对比/饱和/冷暖/颗粒加权平方差，落在库内真实分布。
 *   黑白预设对不需要黑白的场景直接罚 1e9 排除。
 *   识别失败(GENERAL)时选接近"零风格"的预设，不硬套风格。
 */
object PresetMatcher {

    // 场景关键词（英文小写 + 中文）。英文词按完整单词边界匹配。
    private val KEYWORDS: Map<Scene, List<String>> = mapOf(
        Scene.PERSON to listOf(
            "portrait", "people", "selfie", "face", "skin", "wedding",
            "人像", "肖像", "婚纱", "柔肤", "柔光", "自拍", "写真"
        ),
        Scene.FOOD to listOf(
            "food", "espresso", "coffee", "appetizing", "dinner", "breakfast", "cafe",
            "美食", "食物", "咖啡", "意式", "浓缩", "食欲"
        ),
        Scene.SNOW to listOf(
            "snow", "winter", "frost", "ice", "glacier", "雪", "冬", "冰", "寒冷"
        ),
        Scene.FLOWER to listOf(
            "flower", "blossom", "floral", "garden", "sakura", "花", "春", "樱", "花卉", "花园"
        ),
        Scene.SEA to listOf(
            "sea", "ocean", "beach", "coast", "seaside", "shore", "海", "沙滩", "海岸", "蓝调"
        ),
        Scene.SKY to listOf(
            "sky", "sunset", "sunrise", "dawn", "dusk", "cloud",
            "晚霞", "朝霞", "天空", "日落", "日出", "云"
        ),
        Scene.CITY to listOf(
            "city", "urban", "street", "neon", "cyberpunk", "cityscape",
            "城市", "街头", "霓虹", "都市", "赛博"
        ),
        Scene.MOUNTAIN to listOf(
            "mountain", "landscape", "nature", "wilderness", "山", "风光", "自然", "旷野"
        ),
        Scene.FOREST to listOf(
            "forest", "woodland", "jungle", "tree", "森林", "深林", "树林", "田野", "草木"
        ),
        Scene.PET to listOf(
            "pet", "dog", "cat", "animal", "puppy", "kitten", "wildlife",
            "宠物", "萌宠", "猫", "狗", "动物"
        ),
        Scene.NIGHT to listOf(
            "night", "neon", "starry", "milky way", "aurora", "midnight",
            "夜景", "夜空", "星空", "霓虹", "极光", "午夜"
        ),
        Scene.STILL_LIFE to listOf(
            "still life", "product", "interior", "macro", "vase", "ceramic",
            "静物", "微距", "室内", "产品", "家居", "极简"
        ),
        Scene.EVENT to listOf(
            "event", "sports", "concert", "wedding", "festival", "ceremony",
            "纪实", "活动", "运动", "婚礼", "演出", "庆典", "舞台"
        ),
        Scene.GENERAL to emptyList()
    )

    // 目标画像：hi/sh/con/sat 为 LR 标度(-100~100)，warm 冷暖分，grain 颗粒
    private data class Target(
        val hi: Int, val sh: Int, val con: Int, val sat: Int,
        val warm: Int, val grain: Int, val monoOk: Boolean
    )

    private val TARGETS: Map<Scene, Target> = mapOf(
        Scene.PERSON to Target(-15, 28, -8, 3, 30, 12, true),
        Scene.FOOD to Target(-15, 10, 15, 15, 45, 8, false),
        Scene.SNOW to Target(5, 5, 20, -8, -40, 5, false),
        Scene.FLOWER to Target(-5, 20, 8, 8, 15, 8, false),
        Scene.SEA to Target(-10, 10, 12, 5, -20, 10, false),
        Scene.SKY to Target(-20, 5, 25, 12, 25, 10, true),
        Scene.CITY to Target(-30, 20, 30, -12, -40, 25, true),
        Scene.MOUNTAIN to Target(-20, 10, 22, 10, 25, 20, true),
        Scene.FOREST to Target(-20, 10, 20, 5, 15, 20, true),
        Scene.PET to Target(-10, 20, 5, 8, 20, 8, false),
        Scene.NIGHT to Target(-30, 15, 30, -5, -30, 20, true),
        Scene.STILL_LIFE to Target(-10, 12, 12, 8, 10, 6, false),
        Scene.EVENT to Target(-15, 12, 22, 5, 15, 15, true),
        Scene.GENERAL to Target(0, 0, 0, 0, 0, 0, false)
    )

    private val KEY_BONUS = 1200.0

    /** 冷暖分：从 cg（三向颜色分级）与 temp（色温）计算。 */
    private fun warmth(p: XmpPreset): Int {
        var w = 0.0
        p.cg.values.forEach { v ->
            if (v.size >= 2 && v[1] >= 12) {
                val h = v[0]
                if (h <= 90 || h >= 300) w += v[1] * 0.5       // 暖：橙黄红
                else if (h in 180..270) w -= v[1] * 0.5         // 冷：青蓝紫
            }
        }
        if (p.temp >= 5500) w += 20
        else if (p.temp in 1..4500) w -= 20
        return w.coerceIn(-100.0, 100.0).toInt()
    }

    /** 英文关键词完整单词边界匹配；中文直接包含。 */
    private fun containsWord(text: String, word: String): Boolean {
        val isAscii = word.all { it in 'a'..'z' }
        if (!isAscii) return word in text
        var from = 0
        while (true) {
            val at = text.indexOf(word, from)
            if (at < 0) return false
            val beforeOk = at == 0 || !text[at - 1].isLetterOrDigit()
            val end = at + word.length
            val afterOk = end == text.length || !text[end].isLetterOrDigit()
            if (beforeOk && afterOk) return true
            from = at + 1
        }
    }

    private fun keywordHits(p: XmpPreset, scene: Scene): Int {
        // 与 tools/verify_matcher.py 完全一致：tags 标签 + 英文原名 n + 旧名 ocn2/ocn3。
        val text = buildString {
            append(p.name).append(' ').append(p.oldNames)
        }.lowercase()
        val nameHits = KEYWORDS[scene].orEmpty().count { containsWord(text, it.lowercase()) }
        val tagHit = if (scene.name in p.tags) 1 else 0
        return nameHits + tagHit
    }

    /** 目标画像：季节与时段微调（季节取 EXIF 硬证据，时段取清晨/黄昏/夜间）。 */
    private fun targetFor(sc: SceneContext): Target {
        val base = TARGETS[sc.scene] ?: TARGETS.getValue(Scene.GENERAL)
        var hi = base.hi; var sh = base.sh; var con = base.con
        var sat = base.sat; var warm = base.warm; var grain = base.grain
        when (sc.season) {
            Season.SPRING -> { hi += 5; sat += 3 }
            Season.SUMMER -> { hi += 5; sh -= 5; warm -= 10 }
            Season.AUTUMN -> { con += 5; warm += 15 }
            Season.WINTER -> { con += 5; warm -= 15; sat -= 5 }
            Season.UNKNOWN -> {}
        }
        val hour = sc.hour
        if (hour != null) {
            if (hour in 5..9 || hour in 16..19) { warm += 15; con += 5 }
            else if (hour >= 20 || hour <= 4) { warm -= 15; con += 10 }
        }
        return Target(hi, sh, con, sat, warm, grain, base.monoOk)
    }

    private fun sq(v: Int): Int = v * v

    private fun score(p: XmpPreset, t: Target, scene: Scene): Double {
        if (p.mono && !t.monoOk) return 1e9
        val d = 1.0 * sq(p.hi - t.hi) +
                0.8 * sq(p.sh - t.sh) +
                1.2 * sq(p.con - t.con) +
                0.7 * sq(p.sat - t.sat) +
                0.5 * sq(warmth(p) - t.warm) +
                0.3 * sq(p.grain - t.grain)
        return d - KEY_BONUS * keywordHits(p, scene)
    }

    /**
     * 入口：为场景挑一个最合适的预设。
     * all 为空或场景无候选时返回 null（调用方回退到动态调色）。
     */
    fun match(scene: SceneContext, all: List<XmpPreset>): XmpPreset? {
        if (all.isEmpty()) return null
        val t = targetFor(scene)
        return all.minByOrNull { score(it, t, scene.scene) }
    }
}
