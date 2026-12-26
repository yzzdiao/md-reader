#!/usr/bin/env python3
# -*- coding: utf-8 -*-
# MD Reader (黑金版) — 应用图标生成脚本
# Copyright (c) 2026 YG. All rights reserved.
# License: see LICENSE file in the project root (commercial use requires permission).
#
# 依赖 Pillow：python3 -m pip install pillow
# 输出：res/drawable/ic_launcher.png（512x512，蓝色渐变圆角底 + 白色文档 + MD 字样）
from PIL import Image, ImageDraw, ImageFont
import os

S = 512
img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
d = ImageDraw.Draw(img)
# 圆角蓝底
d.rounded_rectangle([0, 0, S-1, S-1], radius=112, fill=(47, 129, 247, 255))
d.rounded_rectangle([18, 18, S-19, S-19], radius=98, outline=(255, 255, 255, 45), width=3)

# 白色文档页
d.rounded_rectangle([136, 100, 376, 412], radius=24, fill=(255, 255, 255, 255))
# 折角
d.polygon([(312, 100), (376, 164), (312, 164)], fill=(214, 232, 255, 255))
d.line([(312, 100), (312, 164), (376, 164)], fill=(180, 210, 250, 255), width=4)

# 文档上的蓝色横线
for y, w in [(206, 168), (242, 140), (278, 160)]:
    d.rounded_rectangle([172, y, 172 + w, y + 14], radius=7, fill=(190, 214, 246, 255))

# 醒目的 "M↓" 标记
font = None
for path in ["/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
             "/usr/share/fonts/truetype/liberation2/LiberationSans-Bold.ttf"]:
    if os.path.exists(path):
        font = ImageFont.truetype(path, 116)
        break
if font is None:
    font = ImageFont.load_default()
d.text((164, 248), "M", font=font, fill=(47, 129, 247, 255))
d.line([(252, 290), (252, 376)], fill=(47, 129, 247, 255), width=14)
d.line([(224, 348), (252, 376), (280, 348)], fill=(47, 129, 247, 255), width=14, joint="curve")

out = "/root/apkbuild/mdreader/res/drawable/ic_launcher.png"
img.save(out)
print("icon:", out, img.size)
