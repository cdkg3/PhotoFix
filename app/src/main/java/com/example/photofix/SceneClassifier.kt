package com.example.photofix

/**
 * 场景 + 季节归类器：文案引擎与相框引擎共用的"单一事实源"。
 *
 * 联合判定（取交集）：单一信号容易误判——芦苇会被图像标签打成"花/植物"，
 * 于是配到春天文案。现在把三路证据交叉验证：
 *   ① 图像标签 → 场景类别；
 *   ② EXIF 日期 → 拍摄季节（硬证据，照片何时拍的就是什么季节）；
 *   ③ 标签里的物候词（snow/blossom/autumn leaves）→ 季节/题材校正。
 * 场景与季节都确定后，再取交集修正：例如"花类 + 冬季"判为冬花（梅）、
 * "芦苇/枯草 + 春季"降级为田野而非春花，避免单一标签带偏。
 */

/** 场景大类：由图像标签归类而来，覆盖日常摄影的高频题材 */
enum class Scene {
    SEA,        // 海 / 湖 / 河 / 水边
    MOUNTAIN,   // 山 / 丘陵 / 峡谷
    SKY,        // 天空 / 云 / 日出日落
    FLOWER,     // 花 / 植物 / 花园
    SNOW,       // 雪 / 冰 / 雾凇
    FOREST,     // 森林 / 树 / 草地 / 田野 / 芦苇（秋冬枯草）
    CITY,       // 城市 / 建筑 / 街道
    FOOD,       // 美食 / 水果 / 咖啡
    PERSON,     // 人像 / 自拍 / 合影
    PET,        // 动物 / 宠物 / 野生动物
    NIGHT,      // 夜景 / 星空 / 极光 / 霓虹
    STILL_LIFE, // 静物 / 微距 / 室内 / 产品
    EVENT,      // 活动 / 纪实 / 运动 / 演出 / 婚礼仪式
    GENERAL     // 兜底：没识别出来
}

/** 季节：优先取 EXIF 拍摄月份，缺失时用标签物候词兜底 */
enum class Season(val label: String) {
    SPRING("春"), SUMMER("夏"), AUTUMN("秋"), WINTER("冬"), UNKNOWN("")
}

/** 归类结果，传给文案与相框共用 */
data class SceneContext(
    val scene: Scene,
    val season: Season,
    val hour: Int?,
    val placeName: String
) {
    /** 相框角标 / 文案落款用的短标签，例如「海 · 秋」 */
    val tag: String
        get() = buildString {
            append(SCENE_LABEL[scene] ?: "风景")
            if (season != Season.UNKNOWN) append(" · ").append(season.label)
        }

    /** 造型相框用的季节：季节未知时按场景给一个合理默认，保证造型不缺 */
    val effectiveSeason: Season
        get() = if (season != Season.UNKNOWN) season else defaultSeasonFor(scene)

    companion object {
        val SCENE_LABEL = mapOf(
            Scene.SEA to "海", Scene.MOUNTAIN to "山", Scene.SKY to "天空",
            Scene.FLOWER to "花", Scene.SNOW to "雪", Scene.FOREST to "森林",
            Scene.CITY to "城", Scene.FOOD to "食", Scene.PERSON to "人",
            Scene.PET to "萌宠", Scene.NIGHT to "夜", Scene.STILL_LIFE to "静物",
            Scene.EVENT to "纪实", Scene.GENERAL to "风景"
        )

        /** 场景自带的默认季节（只在 EXIF 和物候都缺失时用） */
        fun defaultSeasonFor(scene: Scene): Season = when (scene) {
            Scene.SNOW -> Season.WINTER
            Scene.FLOWER -> Season.SPRING
            Scene.SEA -> Season.SUMMER
            Scene.MOUNTAIN, Scene.FOREST -> Season.AUTUMN
            else -> Season.SUMMER
        }
    }
}

object SceneClassifier {

    /**
     * 归类入口。labels 来自 ML Kit 图像标签（英文，大小写混合），
     * dateTime 形如 "2026:12:08 18:30:00"，placeName 来自离线经纬度匹配。
     *
     * 联合判定顺序：
     *  1. 季节：EXIF 日期优先（硬证据）→ 缺失时用标签物候词 → 再缺失用场景默认；
     *  2. 场景：标签归类，但用季节做交集修正（秋冬的植物归田野、不当春花）。
     */
    fun classify(labels: List<String>, dateTime: String?, placeName: String?, hour: Int?): SceneContext {
        val season = resolveSeason(labels, dateTime)
        val scene = resolveScene(labels, season)
        return SceneContext(
            scene = scene,
            season = season,
            hour = hour,
            placeName = placeName ?: "这一站"
        )
    }

    /**
     * 季节联合判定：拍摄时间是不可伪造的硬证据，优先采信；
     * 只有 EXIF 缺失/乱码时，才退而用标签里的物候词（雪=冬、 blossom=春、落叶=秋）。
     */
    fun resolveSeason(labels: List<String>, dateTime: String?): Season {
        val fromDate = seasonOf(dateTime)
        if (fromDate != Season.UNKNOWN) return fromDate
        return seasonFromPhenology(labels)
    }

    /**
     * 场景联合判定：先按标签归类，再用季节取交集修正。
     *  - 芦苇/枯草类标签（pampas/reed/dry grass）即使被识别成 flower，也归 FOREST；
     *  - 花类 + 冬季 → 判定为冬花（梅），仍归 FLOWER 但文案会走冬季交集池；
     *  - 植物类在秋冬且无明确花卉词 → 归 FOREST（枯草/落叶），不配春花文案。
     */
    fun resolveScene(labels: List<String>, season: Season): Scene {
        val tags = labels.map { it.lowercase() }
        val base = sceneOf(labels)

        // 芦苇/干草/麦田：图像标签常误打成 flower/plant，按题材纠正为田野
        val dryGrass = tags.any { it in DRY_GRASS }
        if (dryGrass && base == Scene.FLOWER) return Scene.FOREST

        // 植物类在秋冬、且没有明确"真花"标签时，按枯草/落叶归田野
        val hasRealFlower = tags.any { it in REAL_FLOWER }
        if (base == Scene.FLOWER && !hasRealFlower &&
            (season == Season.AUTUMN || season == Season.WINTER)) {
            return Scene.FOREST
        }
        return base
    }

    /**
     * 兼容旧调用：仅按标签归类（不含季节修正）。
     * 优先级：强事件词 > 人像 > 美食 > 宠物 > 静物 > 活动 > 夜景 > 原有风光/城市顺序。
     * 这样「海边带狗」不会被海浪抢走、「室内人像」不会被室内静物抢走。
     */
    fun sceneOf(labels: List<String>): Scene {
        val tags = labels.map { it.lowercase() }
        return when {
            tags.any { it in EVENT_STRONG } -> Scene.EVENT
            tags.any { it in PERSON } -> Scene.PERSON
            tags.any { it in FOOD } -> Scene.FOOD
            tags.any { it in PET } -> Scene.PET
            tags.any { it in STILL_LIFE } -> Scene.STILL_LIFE
            tags.any { it in EVENT } -> Scene.EVENT
            tags.any { it in NIGHT } -> Scene.NIGHT
            tags.any { it in SNOW } -> Scene.SNOW
            tags.any { it in FLOWER } -> Scene.FLOWER
            tags.any { it in SEA } -> Scene.SEA
            tags.any { it in MOUNTAIN } -> Scene.MOUNTAIN
            tags.any { it in SKY } -> Scene.SKY
            tags.any { it in FOREST } -> Scene.FOREST
            tags.any { it in CITY } -> Scene.CITY
            else -> Scene.GENERAL
        }
    }

    /** EXIF 日期 → 季节。取 "yyyy:MM:dd" 的第 6~7 位月份，容错处理空值/乱码。 */
    fun seasonOf(dateTime: String?): Season {
        val month = dateTime?.let { dt ->
            try {
                if (dt.length >= 7) dt.substring(5, 7).toIntOrNull() else null
            } catch (e: Exception) {
                null
            }
        } ?: return Season.UNKNOWN
        return when (month) {
            in 3..5 -> Season.SPRING
            in 6..8 -> Season.SUMMER
            in 9..11 -> Season.AUTUMN
            12, 1, 2 -> Season.WINTER
            else -> Season.UNKNOWN
        }
    }

    /** 标签物候词 → 季节。只在 EXIF 缺失时兜底，避免"拍于秋天但标签有 blossom"被带偏。 */
    fun seasonFromPhenology(labels: List<String>): Season {
        val tags = labels.map { it.lowercase() }
        return when {
            tags.any { it in PHENO_WINTER } -> Season.WINTER
            tags.any { it in PHENO_SPRING } -> Season.SPRING
            tags.any { it in PHENO_AUTUMN } -> Season.AUTUMN
            tags.any { it in PHENO_SUMMER } -> Season.SUMMER
            else -> Season.UNKNOWN
        }
    }

    // ML Kit 默认标签模型的常见英文标签，尽量覆盖同义词
    private val PERSON = setOf(
        "person", "face", "human", "selfie", "portrait", "people", "woman", "man", "smile", "child", "baby"
    )
    private val FOOD = setOf(
        "food", "fruit", "dessert", "cake", "coffee", "dish", "meal", "breakfast", "lunch",
        "dinner", "snack", "vegetable", "bread", "sushi", "pizza", "drink"
    )
    private val SNOW = setOf(
        "snow", "snowfall", "ice", "glacier", "frost", "blizzard", "skiing", "winter"
    )
    private val FLOWER = setOf(
        "flower", "flowerbed", "blossom", "plant", "garden", "rose", "tulip", "petal",
        "cherry blossom", "sunflower", "orchid", "flowering plant", "botanical", "flora"
    )
    /** 明确会开花的词，用于区分"真花"和"被误标的枯草" */
    private val REAL_FLOWER = setOf(
        "blossom", "rose", "tulip", "cherry blossom", "sunflower", "orchid", "flowering plant",
        "flowerbed", "petal", "peony", "lily", "jasmine", "hydrangea", "cosmos"
    )
    /** 芦苇/枯草/麦田：秋冬常被识别成 flower/plant，单独拎出来纠正 */
    private val DRY_GRASS = setOf(
        "reed", "reeds", "pampas grass", "dry grass", "wheat", "barley", "cattail",
        "hay", "straw", "grassland", "savanna", "prairie"
    )
    private val SEA = setOf(
        "sea", "ocean", "beach", "coast", "shore", "wave", "lake", "river", "water",
        "island", "harbor", "seaside", "pond", "waterfall"
    )
    private val MOUNTAIN = setOf(
        "mountain", "mountains", "hill", "valley", "peak", "cliff", "canyon", "highland", "volcano"
    )
    private val SKY = setOf(
        "sky", "cloud", "sunset", "sunrise", "dawn", "dusk", "rainbow",
        "sun", "horizon", "clouds"
    )
    private val FOREST = setOf(
        "forest", "tree", "woodland", "jungle", "grass", "field", "pasture", "meadow",
        "bush", "foliage", "park", "lawn"
    )
    private val CITY = setOf(
        "city", "building", "street", "architecture", "urban", "skyscraper", "tower",
        "bridge", "road", "house", "temple", "cityscape", "neighborhood"
    )
    /** 动物 / 宠物：不放 bird，避免海边/天空里的飞鸟误判 */
    private val PET = setOf(
        "dog", "cat", "pet", "puppy", "kitten", "animal", "wildlife", "horse",
        "rabbit", "deer", "fox", "squirrel", "elephant", "lion", "tiger", "bear",
        "monkey", "zoo", "pet bird"
    )
    /** 夜景 / 星空 / 极光 / 霓虹：night 从 CITY 挪到这里，避免与白天城市混用 */
    private val NIGHT = setOf(
        "night", "nightscape", "night sky", "starry sky", "star", "stars",
        "milky way", "aurora", "fireworks", "moon", "neon", "neon light"
    )
    /** 静物 / 微距 / 室内 / 产品 */
    private val STILL_LIFE = setOf(
        "still life", "product", "vase", "ceramic", "pottery", "candle", "book",
        "jewelry", "watch", "perfume", "interior", "furniture", "lamp", "tabletop",
        "macro", "close-up", "artwork", "painting", "sculpture", "decoration"
    )
    /** 强事件词：命中时优先于人像，避免婚礼/运动现场被 person 标签抢走 */
    private val EVENT_STRONG = setOf(
        "wedding ceremony", "ceremony", "concert", "sports", "soccer", "basketball",
        "marathon", "stage performance", "fireworks", "festival", "parade", "carnival"
    )
    /** 一般活动 / 纪实 / 运动 */
    private val EVENT = setOf(
        "wedding", "ceremony", "concert", "festival", "sports", "soccer",
        "basketball", "marathon", "performance", "graduation", "stage", "party",
        "celebration", "parade", "carnival", "race", "competition", "documentary"
    )

    private val PHENO_WINTER = setOf("snow", "winter", "frost", "ice", "blizzard", "skiing", "plum blossom")
    private val PHENO_SPRING = setOf(
        "blossom", "cherry blossom", "sakura", "tulip", "spring", "peach blossom", "rapeseed"
    )
    private val PHENO_AUTUMN = setOf(
        "autumn", "fall", "maple", "fallen leaf", "dry leaf", "yellow leaf", "harvest", "reed", "pampas grass"
    )
    private val PHENO_SUMMER = setOf("summer", "sunflower", "lotus", "beach", "sunbathing")
}
