#!/usr/bin/env python3
"""For the eye: finished pictures and strips of the settings, by SheetLookTest, which is the app's own code without a phone.

    python3 -I scripts/sheets/look.py unpack <folder> plains rockies
    SHEET_LOOK=<folder> bash gradlew :app:testDebugUnitTest --tests '*SheetLookTest'
    python3 -I scripts/sheets/look.py png <folder>

About 170 MB a land; needs Pillow, which reads WebP where the test cannot.
"""
import io
import json
import struct
import sys
from pathlib import Path

from PIL import Image

PACKS = Path(__file__).resolve().parents[2] / "app/src/main/assets/sheets"


def unpack(folder, lands):
    for land in lands:
        pack = (PACKS / f"{land}.sheets").read_bytes()
        length = struct.unpack("<I", pack[12:16])[0]
        store = (16 + length + 7) // 8 * 8
        (folder / land).mkdir(parents=True, exist_ok=True)
        for i, part in enumerate(json.loads(pack[16:16 + length])["parts"]):
            if part["as"] in ("webp", "png"):
                picture = Image.open(io.BytesIO(pack[store + part["at"]:store + part["at"] + part["len"]]))
                (folder / land / f"{i}.rgba").write_bytes(picture.convert("RGBA").tobytes())


def png(folder):
    for raw in folder.glob("*.raw"):
        dots = raw.read_bytes()
        Image.frombytes("RGBA", struct.unpack(">II", dots[:8]), dots[8:], "raw", "ARGB").convert("RGB").save(raw.with_suffix(".png"))
        raw.unlink()


if __name__ == "__main__":
    if len(sys.argv) > 3 and sys.argv[1] == "unpack":
        unpack(Path(sys.argv[2]), sys.argv[3:])
    elif len(sys.argv) == 3 and sys.argv[1] == "png":
        png(Path(sys.argv[2]))
    else:
        sys.exit(__doc__)
