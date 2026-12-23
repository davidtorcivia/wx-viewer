#!/usr/bin/env python3
"""Cuts app/src/main/res/font/texturina.ttf from the upstream variable font.

    pip install fonttools
    curl -LO 'https://raw.githubusercontent.com/google/fonts/main/ofl/texturina/Texturina%5Bopsz,wght%5D.ttf'
    python3 scripts/build-texturina.py 'Texturina[opsz,wght].ttf' app/src/main/res/font/texturina.ttf

Texturina is under the SIL Open Font License 1.1 with no Reserved Font Name, so a modified version
may keep the name. No outline is squeezed. The changes are:

* weights 400 to 900 only, and the characters the app can show;
* lining figures by default instead of old-style ones;
* `tnum`: figures of one width, which upstream does not have, for columns and running readouts;
* a larger degree sign, level with the figures;
* a hyphen before a figure is drawn as a minus, and a straight quote after one as an inch mark;
* line metrics that centre capitals and figures in their line. Upstream leaves room for stacked
  Vietnamese accents, which pushes every button label below the middle.
"""
import copy
import io
import sys

from fontTools import subset
from fontTools.otlLib.builder import ChainContextSubstBuilder, ChainContextualRule, SingleSubstBuilder
from fontTools.ttLib import TTFont
from fontTools.ttLib.tables import otTables
from fontTools.ttLib.tables._g_l_y_f import GlyphCoordinates
from fontTools.ttLib.tables.TupleVariation import TupleVariation
from fontTools.varLib import instancer
from fontTools.varLib.hvar import add_HVAR
from fontTools.varLib.iup import iup_delta

CHARACTERS = [
    *range(0x20, 0x7F), *range(0xA0, 0x180), 0x18F, 0x192, 0x1A0, 0x1A1, 0x1AF, 0x1B0, 0x218, 0x219,
    0x21A, 0x21B, 0x259, 0x2BC, 0x2C6, 0x2C7, *range(0x2D8, 0x2DE), 0x300, 0x301, 0x303, 0x309, 0x323,
    *range(0x1E00, 0x1F00), 0x2009, 0x200A, *range(0x2010, 0x2015), 0x2018, 0x2019, 0x201A, 0x201C,
    0x201D, 0x201E, 0x2022, 0x2026, 0x202F, 0x2032, 0x2033, 0x2039, 0x203A, 0x2044, 0x20AC, 0x2122,
    0x215B, 0x215C, 0x215D, 0x215E, *range(0x2190, 0x2194), *range(0x2196, 0x219A), 0x2212, 0x2248,
    0x2260, 0x2264, 0x2265,
]
FEATURES = ["kern", "mark", "mkmk", "ccmp", "locl", "liga", "tnum", "case", "calt"]
FIGURES = "0123456789"
FIGURE_WIDTH = 600  # The mean of the ten; only the 0 gives up some of its generous side bearing.
ASCENT, DESCENT = 970, -270  # Capital accents fit, and capitals (704 tall) sit in the middle.


def lining(font):
    swap = {}
    gsub = font["GSUB"].table
    for record in gsub.FeatureList.FeatureRecord:
        if record.FeatureTag != "lnum":
            continue
        for index in record.Feature.LookupListIndex:
            for table in gsub.LookupList.Lookup[index].SubTable:
                swap.update(getattr(getattr(table, "ExtSubTable", table), "mapping", {}))
    for table in font["cmap"].tables:
        if table.isUnicode():
            for code in map(ord, FIGURES):
                if table.cmap.get(code) in swap:
                    table.cmap[code] = swap[table.cmap[code]]


def limit_weight(font):
    font = instancer.instantiateVariableFont(font, {"wght": (400, 400, 900)})
    data = io.BytesIO()
    font.save(data)
    data.seek(0)
    return TTFont(data)


def larger_degree(font, scale=1.4, top=700):
    name = font.getBestCmap()[0xB0]
    glyph = font["glyf"][name]
    assert not glyph.isComposite()
    left, old_top = glyph.xMin, glyph.yMax
    for variation in font["gvar"].variations.get(name, []):
        variation.coordinates = [
            None if d is None else (round(d[0] * scale), round(d[1] * scale)) for d in variation.coordinates
        ]
    for i, (x, y) in enumerate(list(glyph.coordinates)):
        glyph.coordinates[i] = (round(left + (x - left) * scale), round(top + (y - old_top) * scale))
    glyph.recalcBounds(font["glyf"])
    font["hmtx"][name] = (round(font["hmtx"][name][0] * scale), left)


def tabular_figures(font):
    """Copies of the figures, centred in one width that does not change with weight or size."""
    glyf, gvar, hmtx = font["glyf"], font["gvar"], font["hmtx"]
    order = list(font.getGlyphOrder())
    pairs = {}
    for figure in FIGURES:
        source = font.getBestCmap()[ord(figure)]
        name = f"{source.split('.')[0]}.tnum"
        advance = hmtx[source][0]
        # Expanding gives the four phantom points the variations also carry.
        points, control = glyf._getCoordinatesAndControls(source, hmtx.metrics)
        ends = list(control.endPts)
        assert control.numberOfContours > 0
        shift = round((FIGURE_WIDTH - advance) / 2)
        variations = []
        for variation in gvar.variations.get(source, []):
            full = iup_delta(variation.coordinates, points, ends)
            left, right = full[-4][0], full[-3][0]
            assert left == 0
            moved = [(round(x - right / 2), round(y)) for x, y in full[:-4]]
            variations.append(TupleVariation(dict(variation.axes), moved + [(0, 0)] * 4))
        glyph = copy.deepcopy(glyf[source])
        glyph.coordinates = GlyphCoordinates([(x + shift, y) for x, y in glyph.coordinates])
        glyf[name] = glyph
        glyph.recalcBounds(glyf)
        hmtx[name] = (FIGURE_WIDTH, glyph.xMin)
        gvar.variations[name] = variations
        order.append(name)
        pairs[source] = name
    font.setGlyphOrder(order)
    glyf.glyphOrder = order
    return pairs


def add_features(font, pairs):
    cmap = font.getBestCmap()
    figures = set(pairs) | set(pairs.values())
    joined = figures | {cmap[c] for c in [*range(0x41, 0x5B), *range(0x61, 0x7B), 0x2D, 0x2E, 0xB0]}
    hyphen, minus, quote, inches = (cmap[c] for c in (0x2D, 0x2212, 0x22, 0x2033))

    lookups = []

    def single(mapping):
        builder = SingleSubstBuilder(font, None)
        builder.mapping = mapping
        lookups.append(builder)
        return builder

    def chain(rules):
        builder = ChainContextSubstBuilder(font, None)
        for before, glyph, after, action in rules:
            builder.rules.append(
                ChainContextualRule([before] if before else [], [{glyph}], [after] if after else [], [action])
            )
        lookups.append(builder)

    single(pairs)
    signs = single({hyphen: minus, quote: inches})
    # A range or a hyphenated word keeps its hyphen; "-12" does not.
    chain([(joined, hyphen, None, None), (None, hyphen, figures, [signs])])
    chain([(figures, quote, None, [signs])])

    gsub = font["GSUB"].table
    start = len(gsub.LookupList.Lookup)
    for i, builder in enumerate(lookups):
        builder.lookup_index = start + i
    gsub.LookupList.Lookup += [builder.build() for builder in lookups]
    gsub.LookupList.LookupCount = len(gsub.LookupList.Lookup)
    records = gsub.FeatureList.FeatureRecord
    systems = [
        system
        for script in gsub.ScriptList.ScriptRecord
        for system in [script.Script.DefaultLangSys, *(r.LangSys for r in script.Script.LangSysRecord)]
        if system
    ]
    for tag, indices in (("tnum", [start]), ("calt", [start + 2, start + 3])):
        record = otTables.FeatureRecord()
        record.FeatureTag = tag
        record.Feature = otTables.Feature()
        record.Feature.FeatureParams = None
        record.Feature.LookupListIndex = indices
        record.Feature.LookupCount = len(indices)
        for system in systems:
            system.FeatureIndex = [*system.FeatureIndex, len(records)]
            system.FeatureCount = len(system.FeatureIndex)
        records.append(record)
    gsub.FeatureList.FeatureCount = len(records)
    # Feature records must be in the order of their tags.
    ranks = sorted(range(len(records)), key=lambda i: records[i].FeatureTag)
    gsub.FeatureList.FeatureRecord = [records[i] for i in ranks]
    for system in systems:
        system.FeatureIndex = sorted(ranks.index(i) for i in system.FeatureIndex)


def rename(font):
    names = font["name"]
    for record in list(names.names):
        if record.nameID == 25:
            names.removeNames(nameID=25)
    for name_id, text in {
        1: "Texturina", 2: "Regular", 3: "1.002;wx-viewer;Texturina-Regular", 4: "Texturina Regular",
        5: "Version 1.002; subset with tabular figures for wx-viewer", 6: "Texturina-Regular",
    }.items():
        names.setName(text, name_id, 3, 1, 0x409)
    for name_id in (16, 17):
        names.removeNames(nameID=name_id)


def line_metrics(font):
    font["hhea"].ascent, font["hhea"].descent, font["hhea"].lineGap = ASCENT, DESCENT, 0
    os2 = font["OS/2"]
    os2.sTypoAscender, os2.sTypoDescender, os2.sTypoLineGap = ASCENT, DESCENT, 0


def main(source, target):
    font = TTFont(source)
    lining(font)
    font = limit_weight(font)
    larger_degree(font)
    add_features(font, tabular_figures(font))
    options = subset.Options()
    options.layout_features = FEATURES
    options.hinting = False
    options.name_IDs = [0, 1, 2, 3, 4, 5, 6, 13, 14]
    options.notdef_outline = True
    cutter = subset.Subsetter(options)
    cutter.populate(unicodes=CHARACTERS)
    cutter.subset(font)
    rename(font)
    line_metrics(font)
    del font["HVAR"]
    add_HVAR(font)
    font.save(target)


if __name__ == "__main__":
    main(*sys.argv[1:])
