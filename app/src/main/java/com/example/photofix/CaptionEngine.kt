package com.example.photofix

/** 本地句库：地点 + 时段 + 场景词拼装，不联网不调用大模型 */
object CaptionEngine {

    private val templates = listOf(
        "{place}的{time}，{scene}刚好。",
        "{time}的{place}，把{scene}留在这里。",
        "在{place}遇见{scene}，{time}正好。",
        "{place} · {time}，{scene}值得记住。",
        "这一刻的{place}，{scene}刚刚好。"
    )

    private val sceneWords = mapOf(
        "beach" to "海风", "sea" to "海风", "ocean" to "海风",
        "sky" to "云", "sunset" to "落日", "mountain" to "山色",
        "food" to "好味道", "fruit" to "好味道", "coffee" to "咖啡香",
        "flower" to "花开", "plant" to "绿意", "garden" to "花香",
        "person" to "你的样子", "face" to "你的样子", "human" to "你的样子",
        "city" to "街景", "street" to "街景", "building" to "城光"
    )

    fun build(place: Place?, hour: Int?, labels: List<String>): String {
        val h = hour ?: -1
        val time = when {
            h in 5..9 -> "清晨"
            h in 10..16 -> "午后"
            h in 17..19 -> "黄昏"
            h in 20..23 || h in 0..4 -> "夜里"
            else -> "这一天"
        }
        val placeText = place?.name ?: "这一站"
        val scene = labels.firstNotNullOfOrNull { label ->
            sceneWords[label.lowercase()]
        } ?: "风景"

        val seed = placeText.length + (hour ?: 0) + scene.length
        val template = templates[seed % templates.size]
        return template
            .replace("{place}", placeText)
            .replace("{time}", time)
            .replace("{scene}", scene)
    }
}
