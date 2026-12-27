#!/usr/bin/env python3
"""Compare the colours in a capture of the drawn room with the palette.

Reads a PNG and a list of sample points, and prints one row for each point: the palette colour
the surface is drawn in, the colour found in the picture, how far its value is from the palette
value in percent, and how far its hue is in degrees. A point names the way its face looks (up,
front, side or under), so the table shows the shading as well as the colour.

The points file is a JSON list. Each entry has "surface", "colour" (a name in art/tokens.json),
"face", and "x" and "y" in the picture's own pixels. "r" is optional: the patch averaged is
2 r + 1 pixels square, 5 by 5 when left out.

Hue is only compared where both colours have some colour in them (saturation of 0.08 or more).
Otherwise the column says "grey" and gives the saturation found.

A capture from the headset or the emulator holds Display P3 values, although the file is
labelled sRGB, so each patch is turned into sRGB before it is compared. Add --as-captured to
compare the values as they are in the file.

The lists in tools/sample-points go with captures of the room at rest with no fixes, taken
after placing the model with
    adb shell setprop debug.shakehouse "table=-0.24,1.36,-0.80"   (table-close-models.json, table-close.json)
    adb shell setprop debug.shakehouse "table=-0.05,1.76,-0.72"   (from-below.json)
and starting the app again. table-close-models.json is for the room drawn with its models. The
other two are for the room drawn as plain boxes (adb shell setprop debug.shakehouse.draw boxes).

A model carries its own shading, so a face of one is darker where it meets the floor or stands
under something, and the floor is darker in the soft shadow under a piece. A point in such a
place names its face with ", shaded" after the way it looks. It is listed and not checked.

Needs the sips tool that comes with macOS to read the PNG. Nothing else is installed.

Usage: python3 tools/sample_colours.py capture.png tools/sample-points/table-close.json
       add --check to fail when an up or front face is more than 12 percent in value or
       10 degrees in hue from its palette colour.
"""
import colorsys
import json
import os
import struct
import subprocess
import sys
import tempfile

VALUE_LIMIT_PERCENT = 12.0
HUE_LIMIT_DEGREES = 10.0
LEAST_SATURATION = 0.08
CHECKED_FACES = ("up", "front")


def read_pixels(png):
    """The picture as (width, height, function giving r, g, b at x, y)."""
    with tempfile.TemporaryDirectory() as folder:
        bmp = os.path.join(folder, "capture.bmp")
        done = subprocess.run(["sips", "-s", "format", "bmp", png, "--out", bmp], capture_output=True)
        if done.returncode != 0 or not os.path.exists(bmp):
            sys.exit("Could not read %s with sips" % png)
        data = open(bmp, "rb").read()
    start = struct.unpack_from("<I", data, 10)[0]
    width, height = struct.unpack_from("<ii", data, 18)
    size = struct.unpack_from("<H", data, 28)[0] // 8
    row = (width * size + 3) // 4 * 4
    bottom_up = height > 0
    height = abs(height)

    def at(x, y):
        line = height - 1 - y if bottom_up else y
        i = start + line * row + x * size
        return data[i + 2], data[i + 1], data[i]

    return width, height, at


def patch(at, x, y, r):
    total = [0, 0, 0]
    count = 0
    for dy in range(-r, r + 1):
        for dx in range(-r, r + 1):
            pixel = at(x + dx, y + dy)
            for c in range(3):
                total[c] += pixel[c]
            count += 1
    return tuple(round(v / count) for v in total)


def to_light(c):
    c /= 255
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


def from_light(v):
    v = min(1.0, max(0.0, v))
    c = v * 12.92 if v <= 0.0031308 else 1.055 * v ** (1 / 2.4) - 0.055
    return round(c * 255)


def display_p3_to_srgb(rgb):
    r, g, b = (to_light(c) for c in rgb)
    return (
        from_light(1.2249401 * r - 0.2249404 * g),
        from_light(-0.0420569 * r + 1.0420571 * g),
        from_light(-0.0196376 * r - 0.0786361 * g + 1.0982735 * b),
    )


def palette(tokens_path):
    tokens = json.load(open(tokens_path))
    chosen = next(o for o in tokens["options"] if o["id"] == tokens["provisional"])
    return {name: tuple(int(value[i:i + 2], 16) for i in (1, 3, 5)) for name, value in chosen["hex"].items()}


def hsv(rgb):
    h, s, v = colorsys.rgb_to_hsv(*(c / 255 for c in rgb))
    return h * 360, s, v


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    if len(args) != 2:
        sys.exit(__doc__)
    check = "--check" in sys.argv
    as_captured = "--as-captured" in sys.argv
    here = os.path.dirname(os.path.abspath(__file__))
    colours = palette(os.path.join(here, "..", "art", "tokens.json"))
    width, height, at = read_pixels(args[0])
    missed = 0
    print("| Surface | Face | Colour | Palette | In the picture | Value | Hue |")
    print("| --- | --- | --- | --- | --- | --- | --- |")
    for point in json.load(open(args[1])):
        r = point.get("r", 2)
        x, y = point["x"], point["y"]
        if not (r <= x < width - r and r <= y < height - r):
            sys.exit("%s is outside the picture" % point["surface"])
        wanted = colours[point["colour"]]
        found = patch(at, x, y, r)
        if not as_captured:
            found = display_p3_to_srgb(found)
        wanted_h, wanted_s, wanted_v = hsv(wanted)
        found_h, found_s, found_v = hsv(found)
        value = (found_v - wanted_v) / wanted_v * 100
        if wanted_s >= LEAST_SATURATION and found_s >= LEAST_SATURATION:
            turn = abs(found_h - wanted_h)
            turn = min(turn, 360 - turn)
            hue = "%.0f°" % turn
        else:
            turn = 0.0
            hue = "grey (%.2f, palette %.2f)" % (found_s, wanted_s)
        late = point["face"] in CHECKED_FACES and (abs(value) > VALUE_LIMIT_PERCENT or turn > HUE_LIMIT_DEGREES)
        missed += late
        print("| %s | %s | %s | #%02X%02X%02X | #%02X%02X%02X | %+.0f%%%s | %s |" % (
            point["surface"], point["face"], point["colour"], *wanted, *found, value, " MISSED" if late else "", hue))
    if check and missed:
        sys.exit("%d up or front faces are outside the limits" % missed)


if __name__ == "__main__":
    main()
