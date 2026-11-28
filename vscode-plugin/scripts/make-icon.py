#!/usr/bin/env python3
"""生成 Marketplace 图标 media/icon.png（256×256，内容居中）。

qlmanage 把 SVG 栅格化时内容会贴偏，故按 media/loglens.svg 的几何用 PIL 精确重绘：
viewBox 16×16 → 64px/单位（1024×1024 超采样）→ LANCZOS 缩到 256。
用法：python3 scripts/make-icon.py
"""
from pathlib import Path

from PIL import Image, ImageDraw

SCALE = 64  # 1 个 viewBox 单位 = 64px（1024 超采样，保证缩到 256 后边缘平滑）
CANVAS = 16 * SCALE
OUT = 256


def u(v: float) -> int:
    return round(v * SCALE)


img = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
d = ImageDraw.Draw(img)

BLACK = (0, 0, 0, 255)
GRAY = (0, 0, 0, 128)  # SVG 第二条 path 的 opacity 0.5

# 外框圆角矩形（同 <rect x="1.5" y="2.5" width="13" height="11" rx="1.5" stroke-width 默认 1>）
d.rounded_rectangle(
    (u(1.5), u(2.5), u(14.5), u(13.5)),
    radius=u(1.5),
    outline=BLACK,
    width=u(1),
)

# 三行日志条：左短黑 + 右长灰（同两条 path，linecap=round → 全圆角胶囊）
for y in (5.5, 8.0, 10.5):
    r = u(0.5)
    d.rounded_rectangle((u(4) - r, u(y) - r, u(6) + r, u(y) + r), radius=r, fill=BLACK)
    d.rounded_rectangle((u(7.5) - r, u(y) - r, u(11.5) + r, u(y) + r), radius=r, fill=GRAY)

img = img.resize((OUT, OUT), Image.Resampling.LANCZOS)

out_path = Path(__file__).resolve().parent.parent / "media" / "icon.png"
img.save(out_path)

# 居中校验：内容外接框的四边留白应两两对称
bbox = img.getbbox()
left, top, right, bottom = bbox
print(f"生成 {out_path} ({OUT}x{OUT})")
print(f"内容外接框 {bbox}，留白 左{left} 右{OUT - right} 上{top} 下{OUT - bottom}")
assert OUT - right == left and OUT - bottom == top, "图标内容未居中！"
print("居中校验通过")
