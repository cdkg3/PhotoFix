# -*- coding: utf-8 -*-
"""去掉缩写名里的摄影师人名与胶片品牌/型号，只保留风格形容词。

用法: python tools/strip_proper_names.py [--apply]
"""
import json
import re
import sys
from pathlib import Path
from collections import Counter

ROOT = Path(__file__).resolve().parent.parent
JSON = ROOT / "app" / "src" / "main" / "assets" / "presets.json"
BACKUP = ROOT / "tools" / "presets_backup_before_short.json"

# 人名 / 品牌：在名字任意位置出现都剥离
PERSON = [
    "索思", "韦布", "亚当斯", "舍曼", "拉沙佩勒", "何藩", "克鲁德森", "布列松",
    "迈耶罗维茨", "帕尔", "麦凯瑞", "肯纳", "戈尔丁", "林德伯格", "莱特",
    "萨尔加多", "沃克", "希多", "迈尔", "韦斯", "埃格尔斯顿",
]
BRAND = [
    "爱多", "爱克发", "贝格尔", "福马", "富士", "伊尔福", "肯特米尔", "禄来",
    "奥沃", "洛莫", "宝丽来", "霍尔加", "黛安娜", "圣塔", "费拉尼亚", "柯达",
    "克罗姆", "葡式",
]
# 规格后缀（不是形容词，剥离）
SUFFIX = ["增一档", "增两档", "减一档", "过期", "视频", "扫描", "减感", "增感",
          "大画幅", "120", "静置", "显影", "罗迪", "小相机"]
# 参数标签里的形容词（空名兜底用）
DIM = [
    "通透", "明亮", "哑光", "暗调", "朦胧", "奶白", "沉稳", "深邃", "硬朗", "柔和", "层次",
    "粗颗粒", "细颗粒", "颗粒", "柔焦", "清晰", "锐利",
    "浓烈", "鲜明", "清淡", "素雅",
    "暖调", "冷调", "暖橙", "金黄", "青蓝", "蓝调", "紫调", "玫粉", "淡彩",
]


def style_core(name):
    s = name
    s = re.sub(r"\d+年", "", s)   # 80年港风 -> 港风
    s = re.sub(r"\d+", "", s)     # 柯达400人像 -> 柯达人像
    s = s.replace("电影感", "@@FEEL@@")  # 保护形容词"电影感"
    for p in PERSON + BRAND:
        s = s.replace(p, "")
    s = re.sub(r"电影(?!感)", "", s)      # "电影"作品牌时剥离，保留"电影感"
    s = s.replace("@@FEEL@@", "电影感")
    for suf in SUFFIX:
        s = s.replace(suf, "")
    return s.strip()


def tag_dims(tag):
    hits = [w for w in DIM if w in tag]
    out = []
    for w in hits:
        if not any(w != o and w in o for o in hits):
            out.append(w)
    return out


def main():
    apply = "--apply" in sys.argv
    data = json.loads(JSON.read_text(encoding="utf-8"))
    backup = json.loads(BACKUP.read_text(encoding="utf-8")) if BACKUP.exists() else data

    result = {}
    for i, p in enumerate(data):
        if not p.get("short"):
            continue
        core = style_core(p["cn"])
        if not core:
            dims = tag_dims(backup[i].get("cn", ""))
            core = "".join(dims[:2]) if dims else "自然"
        result[i] = core

    print("=== 只保留形容词 ===")
    print("处理条数:", len(result))
    c = Counter(result.values())
    print("不同名称:", len(c), "最大重名:", c.most_common(8))
    print()
    for i in sorted(result)[:60]:
        print("  %3d %-20s => %s" % (i, data[i]["cn"][:18], result[i]))
    print()
    bad = [v for v in result.values() if not re.fullmatch(r"[一-鿿]+", v)]
    print("非纯中文:", bad[:10], "共", len(bad))
    still = [v for v in result.values() if any(p in v for p in PERSON + BRAND)]
    print("仍含人名/品牌:", still[:10], "共", len(still))

    if apply:
        for i, name in result.items():
            data[i].setdefault("ocn2", data[i]["cn"])
            data[i]["cn"] = name
        JSON.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
        print("\n已写回:", JSON)
    else:
        print("\n（预演，未写文件）")


if __name__ == "__main__":
    main()
