#!/usr/bin/env python3
"""Makes resources/japanese.ttf: the kana, the 2,965 most used kanji (JIS level 1) and the plain letters of DotGothic16.

  npm pack @expo-google-fonts/dotgothic16@0.4.2 && tar xzf *.tgz
  uv run --with fonttools==4.60.1 python tools/japanese.py package/400Regular/DotGothic16_400Regular.ttf
"""
import sys
from pathlib import Path
from fontTools import subset
from fontTools.ttLib import TTFont


def rows(first, last):
    """Letters by their place in Japan's own table."""
    for row in range(first, last + 1):
        for cell in range(1, 95):
            try: yield ord(bytes([0xA0 + row, 0xA0 + cell]).decode('euc_jp'))
            except UnicodeDecodeError: pass


font = TTFont(sys.argv[1])
options = subset.Options(); options.layout_features = []; options.name_IDs = [0, 1, 2, 13, 14]
s = subset.Subsetter(options)
s.populate(unicodes={*range(0x20, 0x7F), *range(0xA0, 0x180), 0x2026, *rows(1, 1), *rows(3, 5), *rows(16, 47)})
s.subset(font)
font.save(Path(__file__).resolve().parent.parent / 'resources/japanese.ttf')
