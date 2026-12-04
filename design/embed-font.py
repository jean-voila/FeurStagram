#!/usr/bin/env python3
"""Embeds Google Sans Flex in a .sketch document, so its text renders with the right font
on a Mac where the font is not installed.

Usage: python3 design/embed-font.py design/sketch/<document>.sketch [...]
"""
import hashlib
import json
import sys
import uuid
import zipfile
from pathlib import Path

FONT = Path(__file__).resolve().parent / "fonts/GoogleSansFlex.ttf"
FAMILY = "Google Sans Flex"


def postscript_name(data: bytes) -> str:
    """The PostScript name (name id 6) from the font's `name` table."""
    u16 = lambda at: int.from_bytes(data[at:at + 2], "big")
    for table in range(u16(4)):
        record = 12 + table * 16
        if data[record:record + 4] != b"name":
            continue
        offset = int.from_bytes(data[record + 8:record + 12], "big")
        strings = offset + u16(offset + 4)
        for index in range(u16(offset + 2)):
            base = offset + 6 + index * 12
            platform, name_id, length, start = u16(base), u16(base + 6), u16(base + 8), u16(base + 10)
            if name_id == 6:
                raw = data[strings + start:strings + start + length]
                return raw.decode("utf-16-be") if platform in (0, 3) else raw.decode("latin-1")
    raise ValueError(f"no PostScript name in {FONT}")


def embed(path: Path) -> None:
    font = FONT.read_bytes()
    entry = "fonts/" + hashlib.sha1(font).hexdigest()
    with zipfile.ZipFile(path) as archive:
        files = {info.filename: archive.read(info.filename) for info in archive.infolist()}
    document = json.loads(files["document.json"])
    document["fontReferences"] = [{
        "_class": "fontReference",
        "do_objectID": str(uuid.uuid4()).upper(),
        "fontData": {"_class": "MSJSONFileReference", "_ref_class": "MSFontData", "_ref": entry},
        "fontFamilyName": FAMILY,
        "fontFileName": FONT.name,
        "options": 3,
        "postscriptNames": [postscript_name(font)],
    }]
    files["document.json"] = json.dumps(document, separators=(",", ":")).encode()
    files = {name: data for name, data in files.items() if not name.startswith("fonts/")}
    files[entry] = font
    temporary = path.with_suffix(".tmp")
    with zipfile.ZipFile(temporary, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, data in files.items():
            archive.writestr(zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0)), data, zipfile.ZIP_DEFLATED)
    temporary.replace(path)
    print(f"embedded {FAMILY} in {path}")


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit("Usage: python3 design/embed-font.py design/sketch/<document>.sketch [...]")
    for argument in sys.argv[1:]:
        embed(Path(argument))
