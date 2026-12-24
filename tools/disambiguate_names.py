# -*- coding: utf-8 -*-
"""给重名预设加细微区分：用参数标签形容词 + 参数数值细分词作前缀。

只处理重名项；不重名的保持原样。仍是纯中文形容词，不加人名、品牌、数字。
参数完全相同的项允许保留少量重名，不用怪后缀硬凑。

用法: python tools/disambiguate_names.py [--apply]
"""
import itertools
import json
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JSON = ROOT / "app" / "src" / "main" / "assets" / "presets.json"
BACKUP = ROOT / "tools" / "presets_backup_before_short.json"

# 参数标签里的形容词（按区分度排序，泛词在后）
DIM = [
    "通透", "明亮", "哑光", "暗调", "朦胧", "奶白", "沉稳", "深邃", "硬朗", "柔和", "层次",
    "粗颗粒", "细颗粒", "颗粒", "柔焦", "清晰", "锐利",
    "浓烈", "鲜明", "鲜艳", "清淡", "素雅",
    "暖橙", "金黄", "青蓝", "蓝调", "紫调", "玫粉", "暖调", "冷调",
    "高对比", "低对比", "中性", "淡彩", "自然",
]
MAX_LEN = 8


def tag_dims(tag):
    hits = [w for w in DIM if w in tag]
    out = []
    for w in hits:
        if not any(w != o and w in o for o in hits):
            out.append(w)
    return out


def param_dims(x):
    """从真实参数生成细分形容词，作为区分词补充。"""
    out = []
    wh, bk = x.get("wh", 0), x.get("bk", 0)
    grain, con = x.get("grain", 0), x.get("con", 0)
    sharp, hi = x.get("sharp", 0), x.get("hi", 0)
    if wh >= 12:
        out.append("亮白")
    elif wh <= -5:
        out.append("暗白")
    if bk <= -30:
        out.append("深黑")
    elif bk >= -10:
        out.append("柔黑")
    if grain >= 55:
        out.append("重颗粒")
    elif 40 <= grain < 55:
        out.append("粗颗粒")
    elif 25 <= grain < 40:
        out.append("中颗粒")
    elif 10 <= grain < 25:
        out.append("细颗粒")
    if con >= 40:
        out.append("强对比")
    elif con >= 25:
        out.append("高对比")
    elif con < 0:
        out.append("低对比")
    if sharp >= 30:
        out.append("锐利")
    if hi <= -55:
        out.append("深邃")
    return out


def candidates(core, dims):
    """由短到长生成候选名，最多两个区分词，控制总长。
    区分词若与核心名有重叠字（如「金黄金」「深黑黑白」）则跳过。"""
    dims = [d for d in dims if not any(ch in core for ch in d)]
    out = []
    for k in (1, 2):
        for combo in itertools.combinations(dims, k):
            # 两个区分词也不能重叠字（如「细颗粒中颗粒」）
            if k == 2 and any(ch in combo[1] for ch in combo[0]):
                continue
            name = "".join(combo) + core
            if len(name) <= MAX_LEN:
                out.append(name)
    return list(dict.fromkeys(out))


def main():
    apply = "--apply" in sys.argv
    data = json.loads(JSON.read_text(encoding="utf-8"))
    backup = json.loads(BACKUP.read_text(encoding="utf-8"))

    groups = defaultdict(list)
    for i, p in enumerate(data):
        groups[p["cn"]].append(i)

    # 不重名的名字先占位，避免区分后撞上已有名字
    used = {name for name, idxs in groups.items() if len(idxs) == 1}
    result = {}
    for core, idxs in groups.items():
        if len(idxs) == 1:
            continue
        assigned = set()
        for i in idxs:
            td = tag_dims(backup[i].get("cn", ""))
            pd = [w for w in param_dims(data[i]) if w not in td and not any(w in o for o in td)]
            dims = td + pd or ["自然"]
            pick = None
            for name in candidates(core, dims):
                if name not in used and name not in assigned:
                    pick = name
                    break
            if pick is None:
                # 参数完全相同：保留原名（少量重名可接受）
                pick = core
            used.add(pick)
            assigned.add(pick)
            result[i] = pick

    print("=== 重名细微区分（预演） ===")
    print("重名组:", sum(1 for v in groups.values() if len(v) > 1), "重名项:", len(result))
    c = Counter(data[i]["cn"] for i in range(len(data)) if i not in result)
    c.update(result.values())
    print("不同名称:", len(c), "最大重名:", c.most_common(5))
    print("改名后长度 max:", max((len(v) for v in result.values()), default=0))
    print("非纯中文:", [v for v in result.values() if not re.fullmatch(r"[一-鿿]+", v)][:10])
    print("含人名品牌:", [v for v in result.values() if any(k in v for k in ["柯达", "富士", "伊尔福", "王家卫", "何藩"])][:10])
    print()

    for core in sorted(groups, key=lambda k: -len(groups[k]))[:6]:
        idxs = groups[core]
        if len(idxs) < 2:
            continue
        print("=== %s (%d) ===" % (core, len(idxs)))
        for i in idxs:
            print("  %3d %s => %s" % (i, data[i]["cn"], result.get(i, "")))
        print()

    if apply:
        for i, name in result.items():
            data[i].setdefault("ocn3", data[i]["cn"])
            data[i]["cn"] = name
        JSON.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
        print("已写回:", JSON)
    else:
        print("（预演，未写文件）")


if __name__ == "__main__":
    main()
