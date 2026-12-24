# -*- coding: utf-8 -*-
"""
把 Lightroom XMP 预设压缩包转成 App 可直接加载的紧凑 JSON。

运行：python3 tools/convert_xmp.py <xmp.zip> <输出 presets.json>

提取策略（面向本项目的简化渲染引擎）：
- 曲线：只取主曲线（0~255 控制点），R/G/B 分通道曲线在胶片预设里与主曲线相同，忽略。
- 颜色分级：shadow / midtone / highlight 的 hue(0~360) + sat(0~100)；
  lum 几乎都是 0，global 也几乎都是 0，忽略以压缩体积。
- 明暗：Exposure/Contrast/Highlights/Shadows/Whites/Blacks（PV2012，单位 -100~100）。
- 颗粒：GrainAmount（0~100）。
- 黑白：Treatment=Monochrome 或 ConvertToGrayscale=True。
- 色温/色调：Temperature(K)、Tint(-100~100)。
- 饱和度/自然饱和度：Saturation、Vibrance。
- 裁剪后暗角：VignetteAmount（负值压暗四角）。

零值字段一律不写入，减小 JSON 体积。
"""
import sys, zipfile, re, json, os

def num(d, key, cast=float):
    v = d.get(key)
    if v is None: return None
    try:
        n = cast(v)
        return n if n != 0 else None
    except (ValueError, TypeError):
        return None

def curve_points(xml):
    """返回主曲线的 [[x,y],...]，直线(0,0)-(255,255) 返回 None。"""
    m = re.search(r'<crs:ToneCurvePV2012>(.*?)</crs:ToneCurvePV2012>', xml, re.S)
    if not m: return None
    pts = []
    for x, y in re.findall(r'<rdf:li>\s*(\d+)\s*,\s*(\d+)\s*</rdf:li>', m.group(1)):
        pts.append([int(x), int(y)])
    if len(pts) < 2: return None
    # 直线曲线（首尾 0→0、255→255 且中间点也在对角线上）不值得应用
    if pts[0][0] == pts[0][1] and pts[-1][0] == pts[-1][1] and len(pts) <= 2:
        return None
    if all(abs(x - y) <= 1 for x, y in pts): return None
    return pts

def main(src, dst):
    z = zipfile.ZipFile(src)
    names = sorted(n for n in z.namelist() if n.lower().endswith('.xmp'))
    out = []
    for n in names:
        xml = z.read(n).decode('utf-8', 'ignore')
        d = dict(re.findall(r'crs:([A-Za-z0-9]+)="([^"]*)"', xml))
        p = {"n": os.path.splitext(os.path.basename(n))[0]}

        mono = d.get('Treatment') == 'Monochrome' or d.get('ConvertToGrayscale') in ('True', '1')
        if mono: p['mono'] = 1

        for src_key, out_key in [
            ('Exposure2012','exp'), ('Contrast2012','con'), ('Highlights2012','hi'),
            ('Shadows2012','sh'), ('Whites2012','wh'), ('Blacks2012','bk'),
            ('Saturation','sat'), ('Vibrance','vib'), ('GrainAmount','grain'),
            ('VignetteAmount','vig'), ('Temperature','temp'), ('Tint','tint'),
            ('Clarity2012','clar'), ('Sharpen','sharp'), ('Sharpness','sharp'),
        ]:
            v = num(d, src_key, int)
            if v is not None: p[out_key] = v

        # 颜色分级：三向 hue + sat（lum/global 恒为 0 的居多，仍保留非 0 的 global）
        cg = {}
        for band, key in [('s','Shadow'), ('m','Midtone'), ('h','Highlight'), ('g','Global')]:
            hue = num(d, 'ColorGrade%sHue' % key, int)
            sat = num(d, 'ColorGrade%sSat' % key, int)
            lum = num(d, 'ColorGrade%sLum' % key, int)
            if hue is not None or sat is not None or lum is not None:
                cg[band] = [hue or 0, sat or 0, lum or 0]
        if cg:
            p['cg'] = cg
        for key, out_key in [('ColorGradeBlending','cgb'), ('ColorGradeBalance','cgbal')]:
            v = num(d, key, int)
            if v is not None: p[out_key] = v

        cp = curve_points(xml)
        if cp: p['curve'] = cp

        out.append(p)

    with open(dst, 'w', encoding='utf-8') as f:
        json.dump(out, f, ensure_ascii=False, separators=(',', ':'))
    print('写入 %d 个预设 → %s (%d 字节)' % (len(out), dst, os.path.getsize(dst)))
    # 抽样打印
    for p in out[:2]: print(json.dumps(p, ensure_ascii=False))

if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2])
