# -*- coding: utf-8 -*-
"""把胶片型号/摄影师类预设名替换为按参数生成的纯中文风格标签名。

用法:
    python tools/style_names.py            # 预演，只打印报告
    python tools/style_names.py --apply    # 写回 presets.json
"""
import json
import re
import sys
import collections
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JSON = ROOT / "app" / "src" / "main" / "assets" / "presets.json"

# ---------------------------------------------------------------- 分类词典

# 商业胶片/相机品牌与型号（英文原名匹配）
BRAND_RE = re.compile(
    r"(?i)\b(kodak|kodachrome|kodacolor|ektachrome|ektar|portra|velvia|provia|"
    r"astia|reala|superia|eterna|acros|neopan|natura|sensia|fortia|ultramax|"
    r"colorplus|vision3|aerochrome|elite|vericolor|verichrome|panatomic|"
    r"tri-x|t-max|plus-x|tech pan|technical pan|recording film| royal gold|"
    r"fuji|fujicolor|fujifilm|ilford|delta|hp5|fp4|pan f|ortho|xp2|"
    r"agfa|apx|optima|vista|scala|adox|silvermax|foma|fomapan|bergger|"
    r"pancro|kentmere|rollei|crossbird|orwo|cinestill|lomograph|lomo|"
    r"polaroid|holga|diana|santacolor|aerocolor|m645|x-pro|super 8|"
    r"ecn-2|ra-4|c41|e6|redscale|canon|nikon|ricoh|sony|leica|pentax|"
    r"olympus|panasonic|clarendon|juno|valencia|gingham|lark)\b"
)

# 摄影师 / 导演（中文显示名匹配）
PERSONS = {
    "亚历克·索思", "亚历克斯·韦布", "安塞尔·亚当斯 区域曝光系统", "辛迪·舍曼",
    "大卫·拉沙佩勒", "何藩", "格雷戈里·克鲁德森", "亨利·卡蒂埃-布列松",
    "乔尔·迈耶罗维茨", "马丁·帕尔", "迈克尔·肯纳", "南·戈尔丁",
    "彼得·林德伯格", "索尔·莱特", "塞巴斯蒂昂·萨尔加多", "史蒂夫·麦凯瑞",
    "蒂姆·沃克", "托德·希多", "薇薇安·迈尔", "威廉·埃格尔斯顿",
    "王家卫 80年代香港", "王家卫 香港 视频版", "韦斯·安德森 粉彩",
    "韦斯·安德森 粉彩 视频版", "麦凯瑞 柯达克罗姆",
}

# 已有形容词 / 场景 / 风格，保留
DESCRIPTIVE = [
    # 明暗与色调
    "明亮", "暗调", "高调", "低调", "暖", "冷", "柔和", "鲜艳", "清淡", "深邃",
    "朦胧", "通透", "洁净", "自然", "中性", "复古", "怀旧", "经典", "永恒",
    "梦幻", "清新", "极简", "前卫", "侘寂", "禅意", "史诗", "奢华", "魅力",
    "情绪", "戏剧", "诡暗", "喜庆", "浪漫", "温馨", "温暖", "活力", "高能",
    "强烈", "突出", "精细", "强化", "创意", "空灵", "粉彩", "哑光", "褪色",
    "金黄", "金色", "银白", "蓝", "绿", "紫", "粉", "灰", "白", "黑", "棕",
    "铜", "琥珀", "青橙", "霓虹", "电影感", "胶片感", "低保真", "摇滚",
    # 色彩工艺
    "色调", "调色", "印相", "冲洗", "日光化", "降噪", "去雾", "锐化", "暗角",
    "白平衡", "曝光", "校正", "开启", "关闭", "重置", "镜头",
    # 场景
    "婚纱", "婚礼", "婚宴", "典礼", "自拍", "美食", "室内", "街头", "花园",
    "寺庙", "海岸", "沙漠", "森林", "夜", "雪", "秋", "春", "夏", "樱花",
    "圣诞", "春节", "毕业", "孕照", "新生儿", "婴儿", "人像", "风光", "建筑",
    "产品", "电商", "舞台", "星空", "银河", "峡湾", "集市", "小镇", "梯田",
    "悬疑", "家庭", "旅行", "热带", "极地", "都市", "郊区", "海边", "冲浪",
    "宴会", "阅读", "厨房", "餐厅", "办公室", "体育馆", "草原",
    "圣诞", "万圣节", "排灯节", "情人节", "嘻哈", "朋克", "新浪潮", "千禧",
    # 补充：风格/色彩/场景描述
    "合成波", "年代", "米色", "奶油", "亚马逊", "彩色", "色系", "阴影",
    "餐馆", "闪光", "红外", "色彩", "胶卷", "印象", "浪漫", "电影", "动画",
    "准备", "颗粒", "弱光", "黄金", "表现",
    "迪拜", "京都", "曼谷", "巴厘", "伦敦", "巴黎", "纽约", "东京", "香港",
    "意大利", "希腊", "西班牙", "葡萄牙", "墨西哥", "摩洛哥", "越南",
    "苏联", "二战", "内战", "战后", "禁酒令", "维多利亚", "爱德华", "盖茨比",
]

CJK = re.compile(r"[^一-鿿]")

# 曝光补偿系列：原本叫「Exposure +0.30」，规整后会全变成「曝光」，单独给纯中文名
EXPOSURE_CN = {
    "Exposure +0.30": "曝光微增",
    "Exposure +0.70": "曝光小增",
    "Exposure +1.00": "曝光增一档",
    "Exposure +1.50": "曝光增一档半",
    "Exposure +2.00": "曝光大增",
    "Exposure -0.30": "曝光微减",
    "Exposure -0.70": "曝光小减",
    "Exposure -1.00": "曝光减一档",
}


def classify(n, cn):
    if cn in PERSONS:
        return True, "人名"
    if BRAND_RE.search(n):
        return True, "胶片型号"
    if not any(w in cn for w in DESCRIPTIVE):
        return True, "无形容或场景"
    return False, "保留"


def normalize_kept(cn, n):
    """保留 names 去掉数字/字母/符号，只留汉字。"""
    s = CJK.sub("", cn)
    # 80年代 -> 年代 -> 复古
    if re.search(r"\d+年代", cn):
        s = s.replace("年代", "复古", 1)
    s = s.strip()
    return s if len(s) >= 2 else ""


# ---------------------------------------------------------------- 标签生成

def dominant_cg(p):
    cg = p.get("cg") or {}
    best = None
    for v in cg.values():
        if not isinstance(v, list) or len(v) < 2:
            continue
        h, s = v[0], v[1]
        if best is None or s > best[1]:
            best = (h, s)
    return best or (0, 0)


def hue_word(h):
    if 15 <= h < 45 or h >= 345:
        return "暖橙"
    if 45 <= h < 80:
        return "金黄"
    if 80 <= h < 160:
        return "草绿"
    if 160 <= h < 200:
        return "青蓝"
    if 200 <= h < 255:
        return "蓝调"
    if 255 <= h < 300:
        return "紫调"
    if 300 <= h < 345:
        return "玫粉"
    return "自然"


def style_name(p):
    mono = p.get("mono") == 1
    hi = p.get("hi", 0)
    sh = p.get("sh", 0)
    wh = p.get("wh", 0)
    bk = p.get("bk", 0)
    con = p.get("con", 0)
    clar = p.get("clar", 0)
    sat = p.get("sat", 0)
    vib = p.get("vib", 0)
    grain = p.get("grain", 0)
    sharp = p.get("sharp", 0)
    temp = p.get("temp", 0)
    ch, cs = dominant_cg(p)
    curve = p.get("curve") or []

    # 1 明暗质感
    if sh <= -10:
        tone = "沉稳"
    elif hi <= -50 and sh >= 28:
        tone = "哑光"
    elif hi <= -50:
        tone = "暗调"
    elif bk >= 15 and con <= -8:
        tone = "奶白"
    elif sh >= 35:
        tone = "朦胧"
    elif hi >= -30 and wh >= 10:
        tone = "通透"
    elif hi >= -30:
        tone = "明亮"
    elif bk <= -25:
        tone = "深邃"
    elif con >= 32:
        tone = "硬朗"
    elif con <= -18:
        tone = "柔和"
    elif curve and len(curve) >= 3:
        tone = "层次"
    else:
        tone = "柔和"

    # 2 色调
    if mono:
        color = "黑白"
    elif temp >= 6200:
        color = "暖调"
    elif 0 < temp <= 5000:
        color = "冷调"
    elif cs >= 18:
        color = hue_word(ch)
    elif cs >= 8:
        color = "淡彩"
    else:
        color = "自然"

    # 3 浓淡 / 对比
    if mono:
        power = "高对比" if con >= 30 else ("低对比" if con <= 0 else "中性")
    elif sat <= -18 or vib <= -18:
        power = "清淡"
    elif sat >= 10 or vib >= 15:
        power = "鲜艳"
    elif con >= 42:
        power = "浓烈"
    elif con >= 28:
        power = "鲜明"
    elif con <= -8:
        power = "柔和"
    elif sat <= -8:
        power = "素雅"
    else:
        power = "自然"

    # 4 质感（用于打破重复）
    texture = ""
    if grain >= 45:
        texture = "粗颗粒"
    elif grain >= 28:
        texture = "颗粒"
    elif grain >= 18:
        texture = "细颗粒"
    elif clar >= 22 and "柔和" not in tone + power and "朦胧" not in tone:
        texture = "清晰"
    elif clar <= -15:
        texture = "柔焦"
    elif sharp >= 30 and "柔和" not in tone + power and "朦胧" not in tone:
        texture = "锐利"

    parts = []
    for w in (tone, color, power, texture):
        if w and w not in parts:
            parts.append(w)
    return "".join(parts)


# ---------------------------------------------------------------- 主流程

def main():
    apply = "--apply" in sys.argv
    data = json.loads(JSON.read_text(encoding="utf-8"))
    report = []
    replaced = 0
    kept = 0
    changed_kept = 0

    for i, p in enumerate(data):
        n, old = p["n"], p["cn"]
        if n in EXPOSURE_CN:
            p["cn"] = EXPOSURE_CN[n]
            kept += 1
            continue
        do_replace, reason = classify(n, old)
        if do_replace:
            new = style_name(p)
            p["ocn"] = old  # 保留原名，方便回溯
            p["cn"] = new
            replaced += 1
            report.append((i, n, old, new, reason))
        else:
            new = normalize_kept(old, n)
            if not new:
                new = style_name(p)
                p["ocn"] = old
                replaced += 1
                report.append((i, n, old, new, "原名非中文"))
            else:
                kept += 1
                if new != old:
                    changed_kept += 1
                p["cn"] = new

    print("=== 分类汇总 ===")
    print("替换:", replaced, " 保留:", kept, " 保留但做了纯中文规整:", changed_kept)
    print("最终纯中文:", all(re.fullmatch(r"[一-鿿]+", x["cn"]) for x in data))
    c = collections.Counter(x["cn"] for x in data)
    print("不同名称数:", len(c), " 重名最多:", c.most_common(8))
    print()
    print("=== 替换样例（前 70） ===")
    for i, n, old, new, reason in report[:70]:
        print("%3d [%s] %-32s %-20s => %s" % (i, reason, old, n[:30], new))
    print()
    print("=== 保留但被规整的名字 ===")
    original = json.loads(JSON.read_text(encoding="utf-8"))
    for i, p in enumerate(data):
        if "ocn" not in p and p["cn"] != original[i]["cn"]:
            print("%3d %s => %s" % (i, original[i]["cn"], p["cn"]))
    print()
    print("=== 各理由计数 ===")
    print(collections.Counter(r[4] for r in report))

    if apply:
        JSON.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
        print("\n已写回:", JSON)
    else:
        print("\n（预演模式，未写文件。加 --apply 才落盘）")


if __name__ == "__main__":
    main()
