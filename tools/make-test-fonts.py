#!/usr/bin/env python3
"""The small fonts of the data test app (core/tests/app/data/res/font, assets): python3 tools/make-test-fonts.py

Every letter of a font is the same box, and each file has its box's width, so that a text's width says which file it is drawn with (the tests' own drawing measures a face made of a file by the
file: core/tests/mg_gfx_standin.c).

  res/font/word.ttf            regular, a letter as wide as the text's size
  res/font/word_bold.ttf       bold, twice
  res/font/word_slanted.ttf    italic, three times
  res/font/moves.ttf             axes wght 100..400..900 and FILL 0..0..1: once as it is, twice at wght 900, half at wght 100, 0.3 more at FILL 1
  assets/two.ttc               a collection of the first two

Needs fontTools (4.61 made the ones in the repository).
"""
import io
import os
import string

from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib import TTCollection, TTFont
from fontTools.ttLib.tables.TupleVariation import TupleVariation

HERE = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), 'core', 'tests', 'app', 'data')


def font(name, wide, weight, italic, axes=False):
    b = FontBuilder(1000, isTTF=True)
    b.setupGlyphOrder(['.notdef', 'box', 'space'])
    letters = {ord(c): 'box' for c in string.ascii_letters + string.digits}
    letters[32] = 'space'
    b.setupCharacterMap(letters)
    pen = TTGlyphPen(None)
    pen.moveTo((100, 0))
    pen.lineTo((100, 700))
    pen.lineTo((wide - 100, 700))
    pen.lineTo((wide - 100, 0))
    pen.closePath()
    empty = TTGlyphPen(None).glyph()
    b.setupGlyf({'.notdef': empty, 'box': pen.glyph(), 'space': empty})
    b.setupHorizontalMetrics({'.notdef': (500, 0), 'box': (wide, 100), 'space': (500, 0)})
    b.setupHorizontalHeader(ascent=800, descent=-200)
    style = ('Bold' if weight >= 600 else '') + ('Italic' if italic else '') or 'Regular'
    b.setupNameTable({'familyName': name, 'styleName': style})
    b.setupOS2(sTypoAscender=800, sTypoDescender=-200, usWinAscent=800, usWinDescent=200, usWeightClass=weight,
               fsSelection=(0x20 if weight >= 600 else 0) | (1 if italic else 0) or 0x40)
    b.setupPost()
    if axes:
        b.setupFvar([('wght', 100, 400, 900, 'Weight'), ('FILL', 0, 0, 1, 'Fill')], [])
        # The box's four corners, then the glyph's left side, its advance, its top and its bottom.
        def wider(by):
            return [(0, 0), (0, 0), (by, 0), (by, 0), (0, 0), (by, 0), (0, 0), (0, 0)]
        b.setupGvar({'box': [TupleVariation({'wght': (0, 1, 1)}, wider(1000)), TupleVariation({'wght': (-1, -1, 0)}, wider(-500)),
                             TupleVariation({'FILL': (0, 1, 1)}, wider(300))]})
    b.font['head'].created = b.font['head'].modified = 3786912000        # (the same bytes each time)
    out = io.BytesIO()
    b.font.recalcTimestamp = False
    b.save(out)
    return out.getvalue()


def main():
    os.makedirs(os.path.join(HERE, 'res', 'font'), exist_ok=True)
    regular, bold = font('Megler Word', 1000, 400, False), font('Megler Word', 2000, 700, False)
    files = {'res/font/word.ttf': regular, 'res/font/word_bold.ttf': bold, 'res/font/word_slanted.ttf': font('Megler Word', 3000, 400, True),
             'res/font/moves.ttf': font('Megler Moves', 1000, 400, False, axes=True)}
    both = TTCollection()
    both.fonts = [TTFont(io.BytesIO(regular), recalcTimestamp=False), TTFont(io.BytesIO(bold), recalcTimestamp=False)]
    out = io.BytesIO()
    both.save(out)
    files['assets/two.ttc'] = out.getvalue()
    for name, data in files.items():
        with open(os.path.join(HERE, *name.split('/')), 'wb') as f:
            f.write(data)
        print(name, len(data))


main()
