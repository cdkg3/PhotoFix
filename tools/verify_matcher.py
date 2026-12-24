# -*- coding: utf-8 -*-
"""用 Python 复现 PresetMatcher 混合规则并验证：场景关键词(主) + 参数距离(辅)。
只读脚本，不改 presets.json。"""
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
P = json.loads((ROOT / "app/src/main/assets/presets.json").read_text(encoding="utf-8"))

# 场景关键词：匹配英文原名 n 与中文旧名 ocn2/ocn3。命中一个给 KEY_BONUS 分减免。
KEYWORDS = {
    "PERSON": ["portrait", "people", "selfie", "face", "skin", "wedding", "人像", "肖像", "婚纱", "柔肤", "柔光", "自拍", "写真"],
    "FOOD": ["food", "espresso", "coffee", "appetizing", "dinner", "breakfast", "cafe", "美食", "食物", "咖啡", "意式", "浓缩", "食欲"],
    "SNOW": ["snow", "winter", "frost", "ice", "glacier", "雪", "冬", "冰", "寒冷"],
    "FLOWER": ["flower", "blossom", "floral", "garden", "sakura", "花", "春", "樱", "花卉", "花园"],
    "SEA": ["sea", "ocean", "beach", "coast", "seaside", "shore", "海", "沙滩", "海岸", "蓝调"],
    "SKY": ["sky", "sunset", "sunrise", "dawn", "dusk", "cloud", "晚霞", "朝霞", "天空", "日落", "日出", "云"],
    "CITY": ["city", "urban", "street", "neon", "cyberpunk", "cityscape", "城市", "街头", "霓虹", "都市", "赛博"],
    "MOUNTAIN": ["mountain", "landscape", "nature", "wilderness", "山", "风光", "自然", "旷野"],
    "FOREST": ["forest", "woodland", "jungle", "tree", "森林", "深林", "树林", "田野", "草木"],
    "PET": ["pet", "dog", "cat", "animal", "puppy", "kitten", "wildlife", "宠物", "萌宠", "猫", "狗", "动物"],
    "NIGHT": ["night", "neon", "starry", "milky way", "aurora", "midnight", "夜景", "夜空", "星空", "霓虹", "极光", "午夜"],
    "STILL_LIFE": ["still life", "product", "interior", "macro", "vase", "ceramic", "静物", "微距", "室内", "产品", "家居", "极简"],
    "EVENT": ["event", "sports", "concert", "wedding", "festival", "ceremony", "纪实", "活动", "运动", "婚礼", "演出", "庆典", "舞台"],
    "GENERAL": [],
}

TARGET = {
    "PERSON": dict(hi=-15, sh=28, con=-8, sat=3, warm=30, grain=12, mono_ok=True),
    "FOOD":   dict(hi=-15, sh=10, con=15, sat=15, warm=45, grain=8, mono_ok=False),
    "SNOW":   dict(hi=5, sh=5, con=20, sat=-8, warm=-40, grain=5, mono_ok=False),
    "FLOWER": dict(hi=-5, sh=20, con=8, sat=8, warm=15, grain=8, mono_ok=False),
    "SEA":    dict(hi=-10, sh=10, con=12, sat=5, warm=-20, grain=10, mono_ok=False),
    "SKY":    dict(hi=-20, sh=5, con=25, sat=12, warm=25, grain=10, mono_ok=True),
    "CITY":   dict(hi=-30, sh=20, con=30, sat=-12, warm=-40, grain=25, mono_ok=True),
    "MOUNTAIN": dict(hi=-20, sh=10, con=22, sat=10, warm=25, grain=20, mono_ok=True),
    "FOREST": dict(hi=-20, sh=10, con=20, sat=5, warm=15, grain=20, mono_ok=True),
    "PET": dict(hi=-10, sh=20, con=5, sat=8, warm=20, grain=8, mono_ok=False),
    "NIGHT": dict(hi=-30, sh=15, con=30, sat=-5, warm=-30, grain=20, mono_ok=True),
    "STILL_LIFE": dict(hi=-10, sh=12, con=12, sat=8, warm=10, grain=6, mono_ok=False),
    "EVENT": dict(hi=-15, sh=12, con=22, sat=5, warm=15, grain=15, mono_ok=True),
    "GENERAL": dict(hi=0, sh=0, con=0, sat=0, warm=0, grain=0, mono_ok=False),
}
SEASON_ADJ = {
    "SPRING": dict(hi=5, sat=3), "SUMMER": dict(hi=5, sh=-5, warm=-10),
    "AUTUMN": dict(con=5, warm=15), "WINTER": dict(con=5, warm=-15, sat=-5), "UNKNOWN": dict(),
}
HOUR_ADJ = dict(golden=dict(warm=15, con=5), night=dict(warm=-15, con=10), day=dict())
KEY_BONUS = 1200


def warmth(p):
    w = 0.0
    for v in (p.get("cg") or {}).values():
        if isinstance(v, list) and len(v) >= 2 and v[1] >= 12:
            h, s = v[0], v[1]
            if h <= 90 or h >= 300:
                w += s * 0.5
            elif 180 <= h <= 270:
                w -= s * 0.5
    t = p.get("temp", 0)
    if t >= 5500: w += 20
    elif 0 < t <= 4500: w -= 20
    return max(-100, min(100, w))


def target_for(scene, season="UNKNOWN", hour=None):
    t = dict(TARGET[scene])
    for k, v in SEASON_ADJ.get(season, {}).items(): t[k] = t.get(k, 0) + v
    adj = HOUR_ADJ["day"]
    if hour is not None:
        if 5 <= hour <= 9 or 16 <= hour <= 19: adj = HOUR_ADJ["golden"]
        elif hour >= 20 or hour <= 4: adj = HOUR_ADJ["night"]
    for k, v in adj.items(): t[k] = t.get(k, 0) + v
    return t


def keyword_hits(p, scene):
    text = " ".join(str(p.get(k, "")) for k in ("n", "ocn2", "ocn3")).lower()
    hits = 1 if scene in (p.get("tags") or []) else 0
    for w in KEYWORDS[scene]:
        if re.fullmatch(r"[a-z]+", w):
            # 英文按完整单词边界匹配，避免 tree 命中 street
            if re.search(r"\b" + re.escape(w) + r"\b", text): hits += 1
        elif w in text:
            hits += 1
    return hits


def score(p, t, scene):
    if p.get("mono") == 1 and not t["mono_ok"]: return 1e9
    d = 0.0
    d += 1.0 * (p.get("hi", 0) - t["hi"]) ** 2
    d += 0.8 * (p.get("sh", 0) - t["sh"]) ** 2
    d += 1.2 * (p.get("con", 0) - t["con"]) ** 2
    d += 0.7 * (p.get("sat", 0) - t["sat"]) ** 2
    d += 0.5 * (warmth(p) - t["warm"]) ** 2
    d += 0.3 * (p.get("grain", 0) - t["grain"]) ** 2
    d -= KEY_BONUS * keyword_hits(p, scene)
    return d


def top(scene, season="UNKNOWN", hour=None, n=5):
    t = target_for(scene, season, hour)
    ranked = sorted(P, key=lambda p: score(p, t, scene))[:n]
    return [(p["cn"], p.get("n", ""), keyword_hits(p, scene), round(score(p, t, scene))) for p in ranked]


if __name__ == "__main__":
    for scene in ["PERSON", "FOOD", "SNOW", "FLOWER", "SEA", "SKY", "CITY", "MOUNTAIN", "FOREST",
                  "PET", "NIGHT", "STILL_LIFE", "EVENT", "GENERAL"]:
        print("== %s ==" % scene)
        for cn, n, hits, s in top(scene, "AUTUMN", 18):
            print("   %-16s %-32s 命中=%d score=%d" % (cn, n[:32], hits, s))
    bad = [p for p in sorted(P, key=lambda p: score(p, target_for("FOOD"), "FOOD"))[:10] if p.get("mono") == 1]
    print("\nFOOD 前10黑白数:", len(bad))
