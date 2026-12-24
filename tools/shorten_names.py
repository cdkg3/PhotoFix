# -*- coding: utf-8 -*-
"""把有代表性的预设名改成简短风格名（缩写）。

只处理三类：摄影师、经典胶片、知名场景风格；其余保持参数标签不动。
用法: python tools/shorten_names.py [--apply]
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JSON = ROOT / "app" / "src" / "main" / "assets" / "presets.json"

# 1. 摄影师 / 导演（按英文原名匹配）
PHOTOGRAPHERS = {
    "Alec Soth": "索思灰调",
    "Alex Webb": "韦布街头",
    "Ansel Adams Zone System": "亚当斯黑白",
    "Cindy Sherman": "舍曼扮演",
    "David LaChapelle": "拉沙佩勒浓艳",
    "Fan Ho": "何藩光影",
    "Gregory Crewdson": "克鲁德森剧场",
    "Henri Cartier-Bresson": "布列松瞬间",
    "Joel Meyerowitz": "迈耶罗维茨街头",
    "Martin Parr": "帕尔讽刺",
    "McCurry-Kodachrome": "麦凯瑞复古",
    "Michael Kenna": "肯纳极简",
    "Nan Goldin": "戈尔丁私摄",
    "Peter Lindbergh": "林德伯格黑白",
    "Saul Leiter": "莱特色块",
    "Sebastiao Salgado": "萨尔加多史诗",
    "Steve McCurry": "麦凯瑞纪实",
    "Tim Walker": "沃克童话",
    "Todd Hido": "希多夜色",
    "Vivian Maier": "迈尔街头",
    "WKW Hong Kong Video": "港风视频",
    "Wes Anderson Pastel": "韦斯粉彩",
    "Wes Anderson Pastel Video": "韦斯粉彩视频",
    "William Eggleston": "埃格尔斯顿彩色",
    "Wong Kar-Wai 80s Hong Kong": "80年港风",
}

# 2. 知名场景 / 风格（按当前中文名匹配）
SCENES = {
    "赛博朋克霓虹城市": "赛博霓虹",
    "赛博朋克霓虹视频版": "赛博霓虹视频",
    "黄金时刻自拍": "黄金自拍",
    "无尽黄金时刻": "黄金时刻",
    "明亮通透婚纱": "明亮婚纱",
    "经典永恒婚纱": "经典婚纱",
    "暗调情绪美食": "暗调美食",
    "电影感海滩青橙": "海滩青橙",
    "电影感梦境精调": "梦境精调",
    "电影感梦境视频版": "梦境视频",
    "电影感青橙": "青橙电影",
    "青橙电影感视频版": "青橙电影视频",
    "高对比时尚大片": "高对比时尚",
    "高调糖果建筑": "高调糖果",
    "圣诞雪景明亮": "圣诞雪景",
    "洁净明亮美食": "洁净美食",
    "洁净婴儿人像": "婴儿人像",
    "冷调现代室内": "冷调室内",
    "经典人像柔光": "人像柔光",
    "盖茨比装饰艺术": "盖茨比",
    "韩剧电影感": "韩剧电影",
    "情绪电影胶片创作者精调": "情绪电影精调",
    "情绪太平洋西北视频版": "西北情绪视频",
    "情绪太平洋西北": "西北情绪",
    "粉彩动漫空灵视频版": "粉彩动漫视频",
    "粉彩动漫空灵": "粉彩动漫",
    "麦地那青橙精调": "麦地那青橙",
}

# 3. 经典胶片：品牌 + 型号数字 + 风格词
FILM_BRAND = [
    ("Kodachrome", "克罗姆"), ("Kodak", "柯达"),
    ("Fujicolor", "富士"), ("Fujifilm", "富士"), ("Fuji", "富士"),
    ("Ilford", "伊尔福"), ("AgfaChrome", "爱克发"), ("Agfa", "爱克发"),
    ("Fomapan", "福马"), ("Foma", "福马"), ("Bergger", "贝格尔"),
    ("Kentmere", "肯特米尔"), ("Rollei", "禄来"), ("ORWO", "奥沃"),
    ("CineStill", "电影"), ("Lomography", "洛莫"), ("Lomo", "洛莫"),
    ("Polaroid", "宝丽来"), ("Holga", "霍尔加"), ("Diana", "黛安娜"),
    ("SantaColor", "圣塔"), ("Ferrania", "费拉尼亚"), ("Adox", "爱多"),
]

# 长的先匹配，避免 "Classic Chrome" 被 "Chrome" 截断
MODEL_STYLE = [
    ("Nostalgic Negative", "怀旧负片"), ("Classic Negative", "经典负片"),
    ("Classic Chrome", "经典铬"), ("Aerochrome", "红外"),
    ("Ektachrome", "反转"), ("Ektar", "风光"),
    ("Portra", "人像"), ("Velvia", "鲜艳"), ("Provia", "反转"),
    ("Astia", "柔和反转"), ("Superia", "日常"), ("Reala", "柔和"),
    ("ColorPlus", "彩色"), ("Ultramax", "鲜艳"), ("Vision3", "电影"),
    ("Tri-X", "经典黑白"), ("T-Max", "微粒黑白"), ("Plus-X", "黑白"),
    ("Panatomic-X", "黑白"), ("Vericolor", "负片"), ("Verichrome", "黑白"),
    ("Technical Pan", "技术黑白"), ("Recording Film", "技术黑白"),
    ("HP5", "黑白"), ("FP4", "黑白"), ("Delta", "黑白"),
    ("XP2", "彩色黑白"), ("Pan F", "黑白"), ("Ortho", "黑白"),
    ("SFX", "红外黑白"), ("MG Warmtone", "暖调黑白"),
    ("Neopan", "黑白"), ("Acros", "黑白"), ("Fomapan", "黑白"),
    ("Pancro", "黑白"), ("Superia", "日常"), ("APX", "黑白"),
    ("Scala", "反转黑白"), ("Optima", "彩色"), ("Vista", "彩色"),
    ("Eterna", "电影"), ("Sensia", "反转"), ("Fortia", "鲜艳"),
    ("Natura", "高速"), ("NPS", "负片"), ("NPH", "负片"),
    ("Crossbird", "交叉"), ("Retro", "复古"), ("Gold", "金"),
    ("Elite Chrome", "反转"), ("Farbwelt", "褪色"),
]

# 只处理这些型号/品牌打头的胶片，避免误伤
FILM_KEYS = [b for b, _ in FILM_BRAND] + [m for m, _ in MODEL_STYLE]

# 特例：泛化名与关键重名，按英文原名精确覆盖
FILM_OVERRIDE = {
    "Adox Color Implosion": "爱多色彩坍缩",
    "Cross-Processed Velvia": "交叉鲜艳",
    "Cross-Processed Velvia Video": "交叉鲜艳视频",
    "Eterna-Summer": "富士电影夏日",
    "Fuji Soft Ember (Classic Neg)": "富士柔和余烬",
    "Fujifilm-Nostalgic-Negative": "富士怀旧负片",
    "Portugal Nostalgic (Fuji Sim)": "葡式怀旧",
    "Lomo LC-A": "洛莫小相机",
    "Lomochrome Purple": "洛莫紫调",
    "Lomography-Metropolis": "洛莫大都会",
    "Nan Goldin": "戈尔丁私摄",
    "SantaColor Aerocolor": "圣塔航空卷",
    "Kodak Portra 400": "柯达400人像",
    "Kodak Portra 400 120": "柯达400人像120",
    "Kodak Portra 400 4x5": "柯达400人像大画幅",
    "Kodak Portra 400NC": "柯达400人像自然",
    "Kodak Portra 400UC": "柯达400人像超清",
    "Kodak Portra 400VC": "柯达400人像鲜艳",
    "Kodak Portra 160": "柯达160人像",
    "Kodak Portra 160NC": "柯达160人像自然",
    "Kodak Portra 160VC": "柯达160人像鲜艳",
    "Ilford HP5 Plus": "伊尔福400黑白",
    "Ilford HP5 Plus DD-X": "伊尔福400黑白显影",
    "Ilford HP5 Plus Stand Dev": "伊尔福400黑白静置",
    "Kodak Tri-X 400": "柯达400经典黑白",
    "Kodak Tri-X 400 120": "柯达400经典黑白120",
    "Kodak Tri-X 400 Rodinal": "柯达400经典黑白罗迪",
}


def shorten_film(n):
    if n in FILM_OVERRIDE:
        return FILM_OVERRIDE[n]
    low = n.lower()
    if not any(k.lower() in low for k in FILM_KEYS):
        return None
    brand = ""
    for b, cn in FILM_BRAND:
        if b.lower() in low:
            brand = cn
            break
    style = ""
    for m, s in MODEL_STYLE:
        if m.lower() in low:
            style = s
            break
    nums = re.findall(r"\d{2,4}", n)
    iso = nums[0] if nums else ""
    name = "".join(p for p in (brand, iso, style) if p)
    if not name:
        return None
    # 变体后缀
    if "+1" in n:
        name += "增一档"
    elif "+2" in n:
        name += "增两档"
    elif "-1" in n:
        name += "减一档"
    if re.search(r"expired|过期", n, re.I):
        name += "过期"
    if re.search(r"video|视频版", n, re.I):
        name += "视频"
    if re.search(r"frontier|noritsu|扫描", n, re.I):
        name += "扫描"
    if re.search(r"pulled|减感", n, re.I):
        name += "减感"
    if re.search(r"pushed|增感", n, re.I):
        name += "增感"
    if re.search(r"mid-century|世纪中叶", n, re.I):
        name += "复古"
    return name


def main():
    apply = "--apply" in sys.argv
    data = json.loads(JSON.read_text(encoding="utf-8"))
    changed = []
    used = set()

    for i, p in enumerate(data):
        old = p["cn"]
        new = None
        src = ""
        # 摄影师：按英文原名（含被替换过的 ocn 场景）
        if p["n"] in PHOTOGRAPHERS:
            new = PHOTOGRAPHERS[p["n"]]
            src = "摄影师"
        elif old in SCENES:
            new = SCENES[old]
            src = "场景"
        elif "ocn" in p:
            f = shorten_film(p["n"])
            if f:
                new = f
                src = "胶片"
        if new and new != old:
            p.setdefault("ocn", old)
            p["cn"] = new
            p["short"] = 1
            changed.append((i, old, new, src))
            used.add(src)

    print("=== 缩写汇总 ===")
    from collections import Counter
    c = Counter(x[3] for x in changed)
    print("总数:", len(changed), dict(c))
    print()
    for src in ("摄影师", "胶片", "场景"):
        print("=== %s 样例 ===" % src)
        for i, old, new, s in [x for x in changed if x[3] == src][:40]:
            print("  %3d %-22s => %s" % (i, old[:20], new))
        print()
    print("非中文数字字符检查:", [x[2] for x in changed if not re.fullmatch(r"[一-鿿0-9]+", x[2])])
    print("缩写后重名 TOP:", Counter(x[2] for x in changed).most_common(6))

    if apply:
        JSON.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
        print("\n已写回:", JSON)
    else:
        print("\n（预演，未写文件）")


if __name__ == "__main__":
    main()
