#!/usr/bin/env python3
"""Set the FeurStagram identity in Google Sans Flex, in the Sketch document.

Shapes the wordmark with HarfBuzz from design/fonts/GoogleSansFlex.ttf, then runs
design/build-identity.js in Sketch, which redraws the wordmark component, lays
out the compositions and artboards around its new width and sets the shared
text styles. Run design/export.py --from-sketch afterwards.
"""

import argparse
import json
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.recordingPen import RecordingPen
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont
import pathops
import uharfbuzz as hb

DESIGN = Path(__file__).resolve().parent
FONT = DESIGN / "fonts/GoogleSansFlex.ttf"
SKETCH = DESIGN / "sketch/FeurStagram.sketch"
SCRIPT = DESIGN / "build-identity.js"

NAME = "FeurStagram"
# The wordmark's setting: heavy, fully rounded, display optical size.
AXES = {"wght": 780, "ROND": 100, "opsz": 144, "wdth": 100, "GRAD": 0, "slnt": 0}
TRACKING = -0.02   # of the em, between every pair of letters
HEIGHT = 96        # from the cap top to the bottom of the g, on the reference grid


class HarfBuzzPen:
    """Forward HarfBuzz draw callbacks to a fontTools pen."""

    def __init__(self, pen):
        self.pen = pen

    def move_to(self, x, y, _=None):
        self.pen.moveTo((x, y))

    def line_to(self, x, y, _=None):
        self.pen.lineTo((x, y))

    def quadratic_to(self, x1, y1, x, y, _=None):
        self.pen.qCurveTo((x1, y1), (x, y))

    def cubic_to(self, x1, y1, x2, y2, x, y, _=None):
        self.pen.curveTo((x1, y1), (x2, y2), (x, y))

    def close_path(self, _=None):
        self.pen.closePath()


def glyphs():
    """Each letter as a recorded outline in font units, at its shaped position."""
    blob = hb.Blob.from_file_path(str(FONT))
    face = hb.Face(blob)
    font = hb.Font(face)
    font.set_variations(AXES)
    buffer = hb.Buffer()
    buffer.add_str(NAME)
    buffer.guess_segment_properties()
    hb.shape(font, buffer, {"kern": True, "liga": False})
    upem = face.upem
    x = 0
    letters = []
    funcs = hb.DrawFuncs()
    funcs.set_move_to_func(lambda x0, y0, pen: pen.move_to(x0, y0))
    funcs.set_line_to_func(lambda x0, y0, pen: pen.line_to(x0, y0))
    funcs.set_quadratic_to_func(lambda a, b, c, d, pen: pen.quadratic_to(a, b, c, d))
    funcs.set_cubic_to_func(lambda a, b, c, d, e, f, pen: pen.cubic_to(a, b, c, d, e, f))
    funcs.set_close_path_func(lambda pen: pen.close_path())
    for info, position, char in zip(buffer.glyph_infos, buffer.glyph_positions, NAME):
        # Variable glyphs keep overlapping contours: merge them, so any fill rule draws them whole.
        path = pathops.Path()
        pen = HarfBuzzPen(TransformPen(path.getPen(), (1, 0, 0, 1, x + position.x_offset, position.y_offset)))
        font.draw_glyph(info.codepoint, funcs, pen)
        path.simplify(fix_winding=True)
        recording = RecordingPen()
        path.draw(recording)
        letters.append((char, recording))
        x += position.x_advance + TRACKING * upem
    return letters


def wordmark():
    """Letters as SVG paths in a box of HEIGHT units, y down, with the box's width."""
    letters = glyphs()
    bounds = BoundsPen(None)
    for _, recording in letters:
        recording.replay(bounds)
    x_min, y_min, x_max, y_max = bounds.bounds
    scale = HEIGHT / (y_max - y_min)
    transform = (scale, 0, 0, -scale, -x_min * scale, y_max * scale)
    result = []
    for index, (char, recording) in enumerate(letters, 1):
        # Each letter's path starts at its own bounds' origin, with the bounds as its frame.
        box = BoundsPen(None)
        recording.replay(TransformPen(box, transform))
        left, top, right, bottom = box.bounds
        svg = SVGPathPen(None, ntos=lambda value: f"{value:.3f}".rstrip("0").rstrip("."))
        recording.replay(TransformPen(TransformPen(svg, (1, 0, 0, 1, -left, -top)), transform))
        result.append({"name": f"{index:02d} · {char}", "path": svg.getCommands(),
                       "frame": [round(left, 4), round(top, 4), round(right - left, 4), round(bottom - top, 4)]})
    return {"width": round((x_max - x_min) * scale, 3), "height": HEIGHT, "letters": result}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--json", action="store_true", help="print the wordmark outlines and stop")
    args = parser.parse_args()
    data = wordmark()
    if args.json:
        print(json.dumps(data, indent=1))
        return
    sketchtool = os.environ.get("SKETCHTOOL", "/Applications/Sketch.app/Contents/MacOS/sketchtool")
    with TemporaryDirectory(prefix="feurstagram-identity-") as directory:
        outlines = Path(directory) / "wordmark.json"
        outlines.write_text(json.dumps(data))
        context = {"sketch": str(SKETCH), "wordmark": str(outlines), "font": str(FONT)}
        subprocess.run(
            [sketchtool, "run-script",
             f"eval(String(NSString.stringWithContentsOfFile_encoding_error('{SCRIPT}', 4, null)))",
             "--context=" + json.dumps(context), "--without-activating=YES"],
            check=True,
        )
    print(f"Mot-symbole : {data['width']} × {data['height']}")


if __name__ == "__main__":
    main()
