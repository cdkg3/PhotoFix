package com.example.photofix

/**
 * 场景 × 季节 文案引擎（全离线句库）。
 *
 * 选句用"取交集"而不是只看场景：
 *  ① 先按识别场景取场景池；
 *  ② 再与拍摄季节取交集 —— 只保留「通用句」或「标注了当前季节的句子」；
 *  ③ 交集为空（极端情况）回退到整个场景池。
 * 这样"芦苇 + 秋天"只会落到秋日芦苇/落叶句，不会跑到"寄一个春天给你"。
 *
 * 同一张照片：内容哈希稳定选句，每次打开不变；"换一版"在同一交集里顺移，
 * 每 5 版插一句古诗。地点作为落款。
 */
object CaptionEngine {

    /** 一句文案 + 它适用的季节。seasons 为空 = 四季通用 */
    private data class Line(val text: String, val seasons: Set<Season> = emptySet())

    /** 通用句（四季皆宜） */
    private fun any(text: String) = Line(text)
    /** 季节专属句 */
    private fun season(text: String, vararg s: Season) = Line(text, s.toSet())

    /** 场景池：每条都标注季节，春季花句不会在秋天被选中 */
    private val sceneLines = mapOf(
        Scene.SEA to listOf(
            any("海很辽阔，足以接住今天所有的情绪"),
            any("去看海吧，风会替你收纳心事"),
            any("海浪无声，却把心事都听去了"),
            any("把烦恼留在岸上，只带走海风"),
            any("潮起潮落，日子自有它的节奏"),
            any("面朝大海，把锋利的日子过柔软"),
            any("海的尽头，是下一次出发"),
            any("浪花会离开沙滩，照片会留下这一刻"),
            season("这一片蓝，是夏天寄来的信", Season.SUMMER),
            season("今日份治愈：三分海风，七分日落", Season.SUMMER),
            season("春天去看海，风都是软的", Season.SPRING),
            season("秋天的海，比夏天更沉静", Season.AUTUMN),
            season("冬天的海，有另一种辽阔", Season.WINTER)
        ),
        Scene.MOUNTAIN to listOf(
            any("有趣的人生，一半是山川湖海"),
            any("山不说话，却回答了所有问题"),
            any("翻过这座山，风都是新的"),
            any("见山，见云，也见自己"),
            any("山野千里，你是微风中的欢喜"),
            any("把自己交给山，把答案留给路"),
            any("登高望远，心也跟着开阔起来"),
            any("山有回音，喊一声都有回应"),
            any("会当凌绝顶，一览众山小"),
            season("在山的褶皱里，藏一整个秋天", Season.AUTUMN),
            season("层林尽染，秋色连波", Season.AUTUMN),
            season("春山淡冶而如笑", Season.SPRING),
            season("雪后山静，像一幅水墨", Season.WINTER)
        ),
        Scene.SKY to listOf(
            any("天空没有重复的颜色，日子也是"),
            any("每一次日落，都是天空写给大地的情书"),
            any("赶在天黑以前，收藏今天最后一束光"),
            any("日落尤其温柔，人间皆是浪漫"),
            any("晚霞是天空不打招呼的浪漫"),
            any("云慢慢走，时间也慢了下来"),
            any("借一片晚霞，把今天温柔收尾"),
            any("天边的橙，是白天留给夜晚的吻"),
            any("追不上落日，就收藏这一刻的光"),
            season("落霞与孤鹜齐飞，秋水共长天一色", Season.AUTUMN),
            season("冬日的天空，清透如水", Season.WINTER)
        ),
        Scene.FLOWER to listOf(
            any("花开枝头，你在心头"),
            any("一草一木皆风景，一花一叶总是情"),
            any("每一朵花，都在认真地开"),
            any("路过花间，顺便把烦恼丢风里"),
            any("花开的瞬间，时间也温柔了"),
            season("把春天，悄悄别在衣襟上", Season.SPRING),
            season("花不急，春天也不急", Season.SPRING),
            season("人间四月芳菲尽，山寺桃花始盛开", Season.SPRING),
            season("寄一个春天给你，请查收", Season.SPRING),
            season("春风有信，花开有期", Season.SPRING),
            season("夏日的花，开得肆意", Season.SUMMER),
            season("一池清荷，替夏天留了白", Season.SUMMER),
            season("秋花不语，独自芬芳", Season.AUTUMN),
            season("秋日花开，别样红", Season.AUTUMN),
            season("墙角数枝梅，凌寒独自开", Season.WINTER),
            season("雪里看花，别有一番清欢", Season.WINTER)
        ),
        Scene.SNOW to listOf(
            any("忽如一夜春风来，千树万树梨花开"),
            any("孤舟蓑笠翁，独钓寒江雪"),
            any("雪落无声，却盖住了整座喧嚣"),
            any("把冬天拍下来，等春天再看"),
            any("白雪皑皑，万物静默如初"),
            any("每一片雪花，都是独一无二的来客"),
            any("雪后初晴，天地干净得像新的一样"),
            any("墙角数枝梅，凌寒独自开"),
            any("在雪地里，写一封给春天的信"),
            season("冬天适合拥抱，也适合期待春天", Season.WINTER)
        ),
        Scene.FOREST to listOf(
            any("林里听风，花间对饮，把生活过成诗"),
            any("明月松间照，清泉石上流"),
            any("树影斑驳，是阳光写下的诗行"),
            any("走进森林，把城市的噪音留在门外"),
            any("听，叶子在替风说话"),
            any("林间有风，山中有雾，刚刚好"),
            any("把脚步放慢，跟上森林的呼吸"),
            any("一棵树，就是一整个夏天"),
            any("最长情的陪伴，是这片不变的绿"),
            season("芦苇苍苍，白露为霜", Season.AUTUMN),
            season("一岸芦花，替秋天白了头", Season.AUTUMN),
            season("秋风扫过，层林尽染", Season.AUTUMN),
            season("满地落叶，是秋天写的信", Season.AUTUMN),
            season("春山可望，草木可亲", Season.SPRING),
            season("枯枝也好看，因为雪来过", Season.WINTER)
        ),
        Scene.CITY to listOf(
            any("城市很忙，我慢慢走"),
            any("街角的光，藏着生活的另一面"),
            any("万家灯火，总有一盏为你而亮"),
            any("在熟悉的城市里，发现新的角落"),
            any("建筑是凝固的诗，街景是流动的人间"),
            any("白天看风景，夜晚看城市的故事"),
            any("车流不息，日子也在向前"),
            any("霓虹亮起时，城市换了一张脸"),
            any("风穿过高楼，带来远方的消息"),
            any("走过这条街，又收藏了一段人间")
        ),
        Scene.FOOD to listOf(
            any("好好吃饭，是最温柔的自我照顾"),
            any("人间烟火气，最抚凡人心"),
            any("这一口，是生活给的小确幸"),
            any("把日子，过得有滋有味"),
            any("食物有温度，生活有滋味"),
            any("甜一点，日子就没那么难了"),
            any("咖啡微苦，日子回甘"),
            any("认真对待每一餐，就是认真对待生活"),
            any("美食治愈一切，包括坏心情"),
            any("舌尖上的快乐，最诚实")
        ),
        Scene.PERSON to listOf(
            any("不迎合目光，只记录喜欢的自己"),
            any("光落在脸上，我留在此刻"),
            any("自在，是最好的滤镜"),
            any("今天的状态，是刚刚好的自己"),
            any("把笑容定格，把烦恼留在昨天"),
            any("你站在光里，一切都温柔了"),
            any("记录真实，比完美更动人"),
            any("岁月悠长，愿你始终是少年"),
            any("这一刻的你，值得被记住"),
            any("从容一点，美好自会到来")
        ),
        Scene.PET to listOf(
            any("它不会说话，却把陪伴写满了整个画面"),
            any("有你在的地方，连时光都变得柔软"),
            any("毛茸茸的小家伙，是生活给的小礼物"),
            any("它认真看着世界，我认真看着它"),
            any("快乐有时候很简单，比如它恰好望向你"),
            any("它把尾巴摇成了风，把心事都吹散了"),
            any("被依赖的瞬间，心也跟着软了一下"),
            any("一起散步的路，都值得多拍一张"),
            any("小家伙的此刻，值得被好好收藏")
        ),
        Scene.NIGHT to listOf(
            any("白天属于忙碌，夜晚属于自己"),
            any("抬头看见星空，才想起世界有多辽阔"),
            any("灯火把夜色烫出一个温柔的缺口"),
            any("有些光，只有在天黑以后才看得见"),
            any("把月亮收进镜头，今晚就不算白过"),
            any("夜风很轻，城市把秘密都交给了光"),
            any("星光不问赶路人，时光不负有心人"),
            any("霓虹亮起时，故事才刚刚开始"),
            any("安静下来的夜，最适合听见自己")
        ),
        Scene.STILL_LIFE to listOf(
            any("安静的物件，也有自己的呼吸"),
            any("把寻常一角，摆成喜欢的样子"),
            any("光落在杯沿上，日子就有了形状"),
            any("慢下来，才看得见一束花的好"),
            any("一桌一器，都是认真生活的证据"),
            any("留白处，藏着不慌不忙的节奏"),
            any("微小的美好，值得被放大来看"),
            any("静物不语，却替生活说了许多话"),
            any("器物有温度，光影有分寸")
        ),
        Scene.EVENT to listOf(
            any("有些瞬间，只发生一次"),
            any("人群里那一声欢呼，值得被记住"),
            any("把所有力气，都留给这一刻"),
            any("一起走过的热闹，后来都成了回忆"),
            any("镜头来不及犹豫，快乐已经冲过终点"),
            any("重要的不是名次，是全力以赴的样子"),
            any("掌声会散，照片会把那一刻留下来"),
            any("仪式感，是把平凡日子过成纪念"),
            any("这一场相逢，刚好被光撞见")
        ),
        Scene.GENERAL to listOf(
            any("风月都好看，人间也浪漫"),
            any("时光会走远，照片会永存"),
            any("热爱漫无边际，生活自有分寸"),
            any("一切美好，都在来的路上"),
            any("生活不是赶路，是感受路"),
            any("把平凡的日子，过成喜欢的样子"),
            any("留一点空白，给生活自己填满"),
            any("这一刻，值得被认真收藏"),
            any("慢慢来，谁还没有一个过程"),
            any("愿每一张照片，都有回响")
        )
    )

    /** 季节点缀：约 1/3 概率追加，给场景句添一层时令感 */
    private val seasonLines = mapOf(
        Season.SPRING to listOf("春风有信，花开有期。", "把期待种进春天。", "春日来信，内容是阳光与花。"),
        Season.SUMMER to listOf("阳光很盛，日子很长。", "汽水、晚风与蝉鸣。", "想把所有晴朗，都收藏进这个夏天。"),
        Season.AUTUMN to listOf("秋风捎来消息，日子开始温柔。", "落叶是秋天寄给大地的信。", "秋天适合想念，也适合相见。"),
        Season.WINTER to listOf("冬日漫长，所幸心里有光。", "把温柔藏进围巾。", "冬天适合拥抱，也适合期待春天。")
    )

    /** 古诗词备选：换一版时每隔几版插一句 */
    private val classicLines = listOf(
        "行到水穷处，坐看云起时。",
        "风月都好看，人间也浪漫。",
        "落霞与孤鹜齐飞，秋水共长天一色。",
        "明月松间照，清泉石上流。",
        "春有百花秋有月，夏有凉风冬有雪。"
    )

    /**
     * 生成文案。ctx 来自 SceneClassifier，保证与相框用同一识别结果。
     * variant 用于"换一版"：0=原句，正数时在同一交集池里顺移。
     */
    fun build(ctx: SceneContext, variant: Int = 0): String {
        val pool = sceneLines[ctx.scene] ?: sceneLines.getValue(Scene.GENERAL)
        val season = ctx.effectiveSeason

        // 取交集：通用句 + 当前季节专属句；为空则回退整池
        val intersected = pool.filter { it.seasons.isEmpty() || season in it.seasons }
        val usePool = if (intersected.isNotEmpty()) intersected else pool

        val baseSeed = stableSeed(ctx)
        // 每隔 5 版插一句古诗，给"换一版"增加文雅层次
        val main = if (variant > 0 && variant % 5 == 0) {
            classic(variant / 5)
        } else {
            usePool[Math.floorMod(baseSeed + variant, usePool.size)].text
        }

        // 确定性点缀：哈希值 % 3 == 0 时追加季节句，避免句句都加显得啰嗦
        val seasonSet = seasonLines[season]
        val withSeason = if (seasonSet != null && Math.floorMod(baseSeed, 3) == 0) {
            "$main ${seasonSet[Math.floorMod(baseSeed / 3, seasonSet.size)]}"
        } else main

        // 地点落款：省略号结尾时直接拼接，否则用破折号，避免标点打架
        return if (withSeason.endsWith("。") || withSeason.endsWith("，")) {
            withSeason + ctx.placeName
        } else {
            "$withSeason · ${ctx.placeName}"
        }
    }

    /** 备选古诗：换一版时每隔几版插一句诗 */
    fun classic(index: Int): String = classicLines[Math.floorMod(index, classicLines.size)]

    /** 内容哈希：同一张照片（地点+场景+标签+时间）稳定选同一句 */
    private fun stableSeed(ctx: SceneContext): Int {
        var h = 17
        h = 31 * h + ctx.placeName.hashCode()
        h = 31 * h + ctx.scene.ordinal
        h = 31 * h + ctx.season.ordinal
        h = 31 * h + (ctx.hour ?: 0)
        return h and 0x7FFFFFFF
    }
}
