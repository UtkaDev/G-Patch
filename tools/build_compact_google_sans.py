"""Build the OFL-licensed UI fonts from the official Google Sans 14.000 variable files."""

import argparse
from pathlib import Path

from fontTools import subset
from fontTools.ttLib import TTFont


RANGES = (
    (0x20, 0x024F),      # Latin and IPA
    (0x02B0, 0x052F),    # Modifiers, combining marks, Greek, Cyrillic
    (0x1D00, 0x1FFF),    # Phonetic and extended Latin/Greek
    (0x2000, 0x206F),    # General punctuation
    (0x20A0, 0x20CF),    # Currency
    (0x2DE0, 0x2DFF),    # Cyrillic Extended-A
    (0xA640, 0xA69F),    # Cyrillic Extended-B
)


def build(source, destination, italic):
    options = subset.Options()
    options.layout_features = ["*"]
    options.recalc_bounds = True
    options.name_IDs = ["*"]
    options.name_languages = ["*"]
    options.name_legacy = True
    subsetter = subset.Subsetter(options=options)
    subsetter.populate(unicodes={
        codepoint for start, end in RANGES for codepoint in range(start, end + 1)
    } | {0x00A0, 0x2116, 0x2212})

    with TTFont(source, recalcTimestamp=False) as font:
        subsetter.subset(font)
        horizontal = font["hhea"]
        horizontal.ascent, horizontal.descent, horizontal.lineGap = 928, -244, 0
        metrics = font["OS/2"]
        metrics.sTypoAscender, metrics.sTypoDescender, metrics.sTypoLineGap = 928, -244, 0
        metrics.usWinAscent, metrics.usWinDescent = 1048, 271

        family = "Utka Sans UI"
        style = "Italic" if italic else "Regular"
        postscript = "UtkaSansUI-" + style
        replacements = {1: family, 2: style, 3: postscript + ";14.000;UtkaUI1",
                        4: family + " " + style, 6: postscript,
                        16: family, 17: style, 21: family, 22: style, 25: "UtkaSansUI"}
        for name in font["name"].names:
            if name.nameID in replacements:
                name.string = replacements[name.nameID]
        font.save(destination)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("upright", type=Path)
    parser.add_argument("italic", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    build(args.upright, args.output / "UtkaSansUI.ttf", italic=False)
    build(args.italic, args.output / "UtkaSansUI-Italic.ttf", italic=True)
