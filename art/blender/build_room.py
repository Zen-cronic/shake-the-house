"""Shake the house: the room, its baked shading and its GLB files, built from the art data.

Run inside Blender (5.2 was used). From an empty file:

    import runpy
    runpy.run_path("<repo>/art/blender/build_room.py", run_name="__main__")

or stage by stage, after `ns = runpy.run_path(path)`: ns["build_room"](), ns["bake"](),
ns["export_all"](), ns["check_exports"](), ns["render_all"](), ns["build_background"]().

Everything is made from art/room-art.json, art/tokens.json and art/bodies.json. No image, model or
add-on is fetched from anywhere.

Axes. The app and glTF share one frame: x to the viewer's right, y up, z toward the open front.
Blender is z up, so a point (x, y, z) of the app is built at (x, -z, y) in Blender, a quarter turn
about x with no mirror. The glTF exporter's "+Y up" option undoes exactly that turn, so a GLB holds
the app's own numbers.
"""
import json
import math
import os
import struct

import bpy
import numpy as np
from mathutils import Matrix, Vector
from mathutils.bvhtree import BVHTree

HERE = os.path.dirname(os.path.abspath(__file__)) if "__file__" in globals() else os.path.dirname(bpy.data.filepath)
ART = os.path.dirname(HERE)
MODELS = os.path.join(ART, "models")
PREVIEW = os.path.join(ART, "preview", "blender")
BLEND = os.path.join(HERE, "shake-the-house.blend")
CAPTURE_12 = os.path.join(os.path.dirname(ART), "captures", "packet-3", "12-table-after-the-shake-16x9.png")

# Palette option to bake. None takes the one tokens.json marks as provisional.
PALETTE_OPTION = None

# App (x, y, z) to Blender (x, -z, y).
A2B = np.array([[1.0, 0.0, 0.0], [0.0, 0.0, -1.0], [0.0, 1.0, 0.0]])
B2A = A2B.T

# Largest lattice cell, in metres, per group. Smaller cells carry the bake better and cost triangles.
CELL = {"shell": 0.14, "body": 0.10, "figure": 0.14, "strap": 1.0, "marking": 1.0, "loose": 0.3}
# Parts that carry contact shading get finer cells; flat plates on a wall need none.
CELL_PART = {"floor/floor": 0.10, "window/": 0.4, "door/": 0.4, "swing/": 1.0}
MAX_SEGMENTS = 64
# An edge cut smaller than this is left square: it cannot be seen and would cost 96 triangles a box.
MIN_BEVEL = 0.002

# The share of its colour a face keeps by the way it looks, in the frame of its own piece.
SHADE_UP, SHADE_FRONT, SHADE_SIDE, SHADE_UNDER = 1.0, 0.90, 0.85, 0.70
# Ambient occlusion: reach in metres and how much of the colour full occlusion takes away.
AO_REACH, AO_STRENGTH, AO_RAYS = 0.45, 0.62, 48
# The figure is drawn in the darkest colours, so it takes less.
AO_STRENGTH_KIND = {"figure": 0.35}
# What a point buried in another part gets, so the crease where two parts meet reads as contact.
CREASE = 0.55
# Soft light from above and a little to the front, as in the design previews.
TOP_LIGHT = (-0.16, 1.0, 0.57)
TOP_SPREAD, TOP_STRENGTH, TOP_RAYS = 1.08, 0.30, 20
SAMPLE_LIFT = 0.003
# A gap thinner than this between two parts is treated as no gap: nothing is seen or lit through it.
THIN_GAP = 0.004
DARKEST = 0.36

SHELL_FITTINGS = ["floor", "back", "left", "right", "window", "door", "swing", "rug"]
MARKINGS = ["sleep", "shelter", "wayOut"]
STRAPS = {"shelfStrap": "shelf-strap", "cupboardStrap": "cupboard-strap"}
# Hand poses for the fallen still. A look reference, not physics.
FALLEN = {
    "shelf": {"centre": (0.964, 0.16, -1.109), "roll": 90.0},
    "cupboard": {"centre": (-0.929, 0.58, -0.075), "roll": -90.0},
    "lamp": {"centre": (-1.458, 0.763, 1.35), "roll": 31.0},
}
COLOUR = "Col"

# Changes to the art data made here, for the models only: room-art.json itself is not edited.
# Each entry replaces values of the named part; None leaves the part out.
ART_CHANGES = {
    # The blanket, its stripes and the footboard rise to the top of the bed's collision box (0.2
    # above its centre), so that a piece lying on the box is seen to lie on the bed.
    "bed": {
        "blanket": {"offset": [-0.252, 0.152, 0], "size": [1.38, 0.092, 0.94]},
        "wide stripe": {"offset": [-0.83, 0.197, 0]},
        "thin stripe": {"offset": [-0.75, 0.197, 0]},
        "footboard": {"offset": [-0.972, 0.05575, 0], "size": [0.052, 0.2885, 0.944]},
    },
    # The shade's upper part fills the top of the lamp's collision box, so the leaning lamp is seen
    # to touch the wall where its box does. The finial would stand outside the box and is left out.
    "lamp": {
        "upper fold": {"offset": [0, 0.7595, 0], "size": [0.298, 0.081, 0.298]},
        "finial": None,
    },
}
# Three books that lie on the floor beside the open side of the fallen shelf. Their frame here: the
# origin is the middle of the shelf's top front edge where it meets the floor, y is up, +x runs
# along the shelf toward its foot and +z is the shelf's open side.
BOOKS = [
    {"name": "cloth book", "offset": [0.95, 0.026, 0.62], "size": [0.3, 0.052, 0.215], "colour": "cloth", "rotateY": 24},
    {"name": "pale book", "offset": [1.27, 0.02, 0.84], "size": [0.27, 0.04, 0.19], "colour": "paper", "rotateY": -38},
    {"name": "dark book", "offset": [1.5, 0.019, 0.6], "size": [0.25, 0.038, 0.18], "colour": "ink", "rotateY": 70},
]
# The soft shadow card: a one metre square, full strength inside the middle 80 percent of each side.
SHADOW = {"core": 0.40, "alpha": 0.34, "lift": 0.012}


# Data

def read(name):
    with open(os.path.join(ART, name), encoding="utf-8") as handle:
        return json.load(handle)


def palette_of(tokens):
    option = PALETTE_OPTION or tokens["provisional"]
    return tokens["options"][option - 1]["hex"]


def srgb_of(text):
    return np.array([int(text[i:i + 2], 16) / 255.0 for i in (1, 3, 5)])


def linear_of(value):
    value = np.asarray(value, float)
    return np.where(value <= 0.04045, value / 12.92, ((value + 0.055) / 1.055) ** 2.4)


def about(axis, degrees):
    c, s = math.cos(math.radians(degrees)), math.sin(math.radians(degrees))
    if axis == "x":
        return np.array([[1, 0, 0], [0, c, -s], [0, s, c]], float)
    if axis == "y":
        return np.array([[c, 0, s], [0, 1, 0], [-s, 0, c]], float)
    return np.array([[c, -s, 0], [s, c, 0], [0, 0, 1]], float)


def turns(x, y, z):
    """The data's rotation: about z first, then y, then x."""
    return about("x", x) @ about("y", y) @ about("z", z)


def limb(name, start, end, wide, deep, colour, bevel, over=0.015):
    """A part that runs from one joint to another, a little past each. Its long side is its own y."""
    a, b = np.array(start, float), np.array(end, float)
    d = (b - a) / np.linalg.norm(b - a)
    a, b = a - d * over, b + d * over
    return {"name": name, "offset": np.round((a + b) / 2, 4).tolist(), "size": [wide, round(float(np.linalg.norm(b - a)), 4), deep],
            "colour": colour, "bevel": bevel,
            "rotateX": round(math.degrees(math.atan2(d[2], d[1])), 3), "rotateZ": round(-math.degrees(math.asin(d[0])), 3)}


def figure_parts(original):
    """The sheltering figure: kneeling and curled forward, hands clasped over the back of the head
    with the elbows apart. The legs are the data's own; the rest is built here inside the same touch
    box and on the same floor point. Head and hands are skin (face, paper), the body is one value
    lighter (edge) than the arms and thighs (cloth)."""
    parts = []
    for part in original:
        if any(word in part["name"] for word in ("shin", "thigh", "foot")):
            parts.append({**part, "colour": "ink" if "foot" in part["name"] else "seam" if "shin" in part["name"] else "cloth"})
    parts.append({"name": "body", "offset": [0, 0.325, -0.11], "size": [0.3, 0.3, 0.17], "colour": "edge", "rotateX": 40, "bevel": 0.07})
    parts.append(limb("neck", (0, 0.43, -0.02), (0, 0.385, 0.06), 0.07, 0.07, "board", 0.025, 0.0))
    parts.append({"name": "head", "offset": [0, 0.37, 0.1], "size": [0.19, 0.21, 0.2], "colour": "face", "shape": "ball"})
    for side, s in (("left", -1), ("right", 1)):
        shoulder, elbow = (s * 0.15, 0.42, -0.03), (s * 0.255, 0.33, 0.1)
        wrist, tips = (s * 0.105, 0.447, 0.07), (s * 0.006, 0.487, 0.07)
        parts.append(limb(side + " upper arm", shoulder, elbow, 0.085, 0.085, "cloth", 0.034))
        parts.append(limb(side + " forearm", elbow, wrist, 0.07, 0.07, "cloth", 0.028))
        parts.append(limb(side + " hand", wrist, tips, 0.034, 0.085, "paper", 0.013))
    return parts


def art_of():
    """room-art.json with the changes this script makes for the models."""
    art = read("room-art.json")
    for name, changes in ART_CHANGES.items():
        parts = [p for p in art["bodies"][name]["parts"] if changes.get(p["name"], {}) is not None]
        for part in parts:
            part.update(changes.get(part["name"], {}))
        art["bodies"][name]["parts"] = parts
    person = art["fittings"]["person"]
    person["originalParts"] = person["parts"]
    person["parts"] = figure_parts(person["parts"])
    return art


def box_of(part, board_edges, board_bevel, origin=(0, 0, 0), yaw=0.0):
    size = np.array(part["size"], float)
    bevel = part.get("bevel")
    ball = part.get("shape") == "ball"
    if bevel is None:
        bevel = min(board_bevel, float(size.min()) * 0.2) if board_edges else 0.0
    if bevel < MIN_BEVEL or ball:
        bevel = 0.0
    turn = about("y", yaw)
    return {
        "name": part["name"],
        "colour": part["colour"],
        "centre": np.array(origin, float) + turn @ np.array(part["offset"], float),
        "rot": turn @ turns(part.get("rotateX", 0), part.get("rotateY", 0), part.get("rotateZ", 0)),
        "size": size,
        "bevel": float(bevel),
        "flat": bevel > board_bevel,
        "ball": ball,
    }


def marking_parts(spec, settled, occupied):
    """The floor marking of one place, by the rule in the data's "marking" note."""
    parts = []
    for part in spec["parts"]:
        if part.get("show") == "occupied" and not occupied:
            continue
        state = {**part, **part["settled"]} if settled and "settled" in part else part
        parts.append({**state, **state["occupied"]} if occupied and "occupied" in state else state)
    return parts


def groups_of(art, layout):
    """Every drawn group: its place in the room, and its boxes in its own frame."""
    bevel = art["boardBevel"]
    groups = []
    for name, spec in art["bodies"].items():
        item = layout["items"][name]
        groups.append({
            "id": name, "kind": "body", "collection": name, "origin": np.array(item["centre"], float),
            "yaw": float(item.get("yawDegrees", 0)), "size": np.array(item["size"], float),
            "boxes": [box_of(p, spec.get("boardEdges"), bevel) for p in spec["parts"]],
        })
    shell = []
    for name in SHELL_FITTINGS:
        spec = art["fittings"][name]
        for part in spec["parts"]:
            box = box_of(part, spec.get("boardEdges"), bevel, spec["origin"], spec.get("yawDegrees", 0))
            box["name"] = name + "/" + part["name"]
            shell.append(box)
    groups.append({"id": "room-shell", "kind": "shell", "collection": "shell", "origin": np.zeros(3), "yaw": 0.0, "boxes": shell})
    person = art["fittings"]["person"]
    target = layout["figureTarget"]
    groups.append({
        "id": "figure", "kind": "figure", "collection": "figure", "origin": np.array(person["origin"], float),
        "yaw": float(person.get("yawDegrees", 0)), "size": np.array(target["size"], float),
        "touchCentre": np.array(target["centre"], float),
        "boxes": [box_of(p, False, bevel) for p in person["parts"]],
    })
    if "originalParts" in person:
        # The figure as the data has it, kept beside the new one for the readability sheet only.
        groups.append({**groups[-1], "id": "figure-original", "boxes": [box_of(p, False, bevel) for p in person["originalParts"]]})
    shelf = layout["items"]["shelf"]
    edge = np.array([-shelf["size"][0] / 2, shelf["size"][1] / 2, 0.0])
    lying = about("z", FALLEN["shelf"]["roll"])
    groups.append({
        "id": "books-spilled", "kind": "loose", "collection": "loose", "yaw": 0.0, "anchor": edge, "lying": lying,
        "origin": np.array(FALLEN["shelf"]["centre"], float) + lying @ edge,
        "boxes": [box_of(p, True, bevel) for p in BOOKS],
    })
    groups.append({"id": "contact-shadow", "kind": "card", "collection": "loose", "origin": np.zeros(3), "yaw": 0.0, "boxes": []})
    for name, file_id in STRAPS.items():
        spec = art["fittings"][name]
        groups.append({
            "id": file_id, "kind": "strap", "collection": "straps", "origin": np.array(spec["origin"], float),
            "yaw": float(spec.get("yawDegrees", 0)), "target": spec["target"],
            "boxes": [box_of(p, False, bevel) for p in spec["parts"]],
        })
    for state, settled, taken in (("standing", False, ()), ("settled", True, ("sleep", "wayOut"))):
        boxes = []
        for name in MARKINGS:
            spec = art["fittings"][name]
            for part in marking_parts(spec, settled, name in taken):
                box = box_of(part, False, bevel, spec["origin"], spec.get("yawDegrees", 0))
                box["name"] = name + "/" + part["name"]
                boxes.append(box)
        groups.append({"id": "markings-" + state, "kind": "marking", "collection": "markings", "origin": np.zeros(3), "yaw": 0.0, "boxes": boxes})
    number = 0
    for group in groups:
        for box in group["boxes"]:
            box["id"] = number
            number += 1
    return groups


def in_room(group):
    """A group's boxes as (centre, axes, half size, id) in room space, standing where the data puts it."""
    turn = about("y", group["yaw"])
    # A ball stands in for a box that fits inside it, so nothing is hidden or shaded by its corners.
    return [(group["origin"] + turn @ b["centre"], turn @ b["rot"], b["size"] / 2 * (0.58 if b["ball"] else 1.0), b["id"]) for b in group["boxes"]]


# Geometry

def grid_lines(length, count, extra, cell):
    """Evenly spaced lines across one side of a box, with a line moved or added at each extra place."""
    lines = ((np.arange(count + 1) / count - 0.5) * length).tolist()
    for place in sorted(extra):
        if abs(place) > length / 2 - 0.002:
            continue
        near = min(range(len(lines)), key=lambda i: abs(lines[i] - place))
        if abs(lines[near] - place) < 0.0015:
            continue
        if 0 < near < len(lines) - 1 and abs(lines[near] - place) < 0.4 * cell and not lines[near] in extra:
            lines[near] = place
        else:
            lines.append(place)
        lines.sort()
    return np.array(lines)


def lattice(size, bevel, cell, extra=None):
    """A box as a watertight grid of quads. With a bevel every edge is cut back in two flat steps
    and every corner to a point on the rounded corner: the cut the previews and the app draw.
    extra gives, for a square box, places along each axis where a grid line must fall."""
    if bevel > 0:
        flat = [max(1, min(MAX_SEGMENTS, math.ceil((s - 2 * bevel) / cell - 1e-6))) for s in size]
        seg = [f + 2 for f in flat]
    else:
        flat = [max(1, min(MAX_SEGMENTS, math.ceil(s / cell - 1e-6))) for s in size]
        seg = list(flat)
    along, push = [], []
    for j in range(3):
        k = np.arange(seg[j] + 1)
        if bevel > 0:
            t = np.clip(k - 1, 0, flat[j])
            along.append((t / flat[j] - 0.5) * (size[j] - 2 * bevel))
            push.append((k - 1 - t).astype(float))
        else:
            lines = grid_lines(size[j], seg[j], extra[j] if extra else (), cell)
            seg[j] = len(lines) - 1
            k = np.arange(seg[j] + 1)
            along.append(lines)
            push.append(np.where(k == 0, -1.0, np.where(k == seg[j], 1.0, 0.0)))
    index, points, directions = {}, [], []

    def vertex(i, j, k):
        key = (i, j, k)
        if key not in index:
            d = np.array([push[0][i], push[1][j], push[2][k]])
            p = np.array([along[0][i], along[1][j], along[2][k]])
            length = np.linalg.norm(d)
            if length > 0:
                d = d / length
                if bevel > 0:
                    p = p + bevel * d
            index[key] = len(points)
            points.append(p)
            directions.append(d)
        return index[key]

    quads, normals, cut = [], [], []
    for a in range(3):
        u, v = (a + 1) % 3, (a + 2) % 3
        for side in (0, 1):
            normal = np.zeros(3)
            normal[a] = 1.0 if side else -1.0
            for iu in range(seg[u]):
                for iv in range(seg[v]):
                    quad = []
                    for cu, cv in ((iu, iv), (iu + 1, iv), (iu + 1, iv + 1), (iu, iv + 1)):
                        ijk = [0, 0, 0]
                        ijk[a], ijk[u], ijk[v] = (seg[a] if side else 0), cu, cv
                        quad.append(vertex(*ijk))
                    quads.append(quad if side else quad[::-1])
                    normals.append(normal)
                    cut.append(bevel > 0 and (iu in (0, seg[u] - 1) or iv in (0, seg[v] - 1)))
    return np.array(points), np.array(directions), np.array(quads), np.array(normals), np.array(cut)


def inside_any(points, boxes, own, grow=1e-6):
    """Which points lie inside a box other than their own."""
    found = np.zeros(len(points), bool)
    for centre, axes, half, number in boxes:
        local = np.abs((points - centre) @ axes)
        found |= np.all(local <= half + grow, axis=1) & (own != number)
    return found


def contact_lines(box, touching):
    """Where the edges of the furniture standing against a square shell box fall on it, so that the
    grid has corners there and the contact shading keeps a clean edge."""
    lines = [[], [], []]
    low, high = box["centre"] - box["size"] / 2 - 0.012, box["centre"] + box["size"] / 2 + 0.012
    for centre, axes, half, _ in touching:
        reach = np.abs(axes) @ half
        if np.all(centre + reach >= low) and np.all(centre - reach <= high):
            for j in range(3):
                lines[j] += [float(centre[j] - reach[j] - box["centre"][j]), float(centre[j] + reach[j] - box["centre"][j])]
    return lines


def group_meshes(group, touching=()):
    """The triangles-to-be of one group, one entry per box, with the faces no eye can reach left out."""
    turn = about("y", group["yaw"])
    room_boxes = in_room(group)
    out = []
    for box in group["boxes"]:
        cell = CELL_PART.get(box["name"], CELL_PART.get(box["name"].split("/")[0] + "/", CELL[group["kind"]]))
        square = group["kind"] == "shell" and cell < 0.3 and box["bevel"] == 0 and np.allclose(box["rot"], np.eye(3))
        extra = contact_lines(box, touching) if square else None
        points, directions, quads, normals, cut = lattice(box["size"], box["bevel"], cell, extra)
        if box["ball"]:
            # A box of small cells pushed out onto the ball that fills it.
            points, directions, quads, normals, cut = lattice(box["size"], 0.0, float(box["size"].min()) / 4)
            unit = points / (box["size"] / 2)
            unit /= np.linalg.norm(unit, axis=1)[:, None]
            points = unit * (box["size"] / 2)
            directions = unit / (box["size"] / 2)
            directions /= np.linalg.norm(directions, axis=1)[:, None]
        local = points @ box["rot"].T + box["centre"]
        corners = local[quads]
        facet = np.cross(corners[:, 2] - corners[:, 0], corners[:, 3] - corners[:, 1])
        facet /= np.linalg.norm(facet, axis=1)[:, None]
        # Hidden faces. A face goes when, moved just outside itself, either its four corners all lie
        # inside one other box of the same group (inside that box's cut edges, so a chamfer never
        # counts as cover), or a five by five grid of points on it all lie inside the other boxes
        # each shrunk by more than half the spacing of those points, so that no sliver between two
        # covering boxes can fall between the points. The cover may touch the face or stand off it
        # by a gap too thin to see through.
        middle = corners.mean(axis=1)
        steps = np.linspace(0.0, 1.0, 5)
        u, v = steps[None, :, None, None], steps[None, None, :, None]
        c = corners[:, :, None, None, :]
        probes = (c[:, 0] * (1 - u) * (1 - v) + c[:, 1] * u * (1 - v) + c[:, 2] * u * v + c[:, 3] * (1 - u) * v).reshape(len(quads), 25, 3)
        at_corners = [0, 4, 20, 24]
        shrink = np.linalg.norm(corners[:, 2] - corners[:, 0], axis=1).max() / 8 + 0.001 if len(quads) else 0.0
        hidden = np.zeros(len(quads), bool)
        outward = np.repeat(facet @ turn.T, 25, axis=0)
        for step in (0.0004, 0.001, 0.002):
            room = ((probes + facet[:, None] * step).reshape(-1, 3) @ turn.T + group["origin"])
            covered = np.zeros(len(quads), bool)
            together = np.zeros(len(room), bool)
            for (centre, axes, half, number), other in zip(room_boxes, group["boxes"]):
                if number != box["id"]:
                    depth = np.abs((room - centre) @ axes)
                    inside = np.all(depth <= half - other["bevel"] - 0.0003, axis=1)
                    covered |= inside.reshape(-1, 25)[:, at_corners].all(axis=1)
                    # Shrunk sideways only: along the way the face looks the cover is taken as it is.
                    sideways = np.where(np.abs(outward @ axes) > 0.999, 0.0003, shrink)
                    together |= np.all(depth <= half - other["bevel"] - sideways, axis=1)
            covered |= together.reshape(-1, 25).all(axis=1)
            # Across a gap only a whole flat face counts: a cut edge beside it stays, or the eye sees in.
            hidden |= covered if step < 0.0005 else covered & ~cut
        if group["kind"] == "shell":
            # The underside of the base rests on the table.
            hidden |= (facet[:, 1] < -0.99) & (middle[:, 1] < -0.05)
        keep = ~hidden
        quads, facet, cut, normals = quads[keep], facet[keep], cut[keep], normals[keep]
        if box["ball"]:
            shade = (directions @ box["rot"].T)[quads]
        elif box["flat"] or box["bevel"] == 0:
            # One shade a facet.
            shade = np.repeat(facet[:, None], 4, axis=1)
        else:
            # A small cut on a board edge shades smoothly between the two faces it joins.
            shade = (directions @ box["rot"].T)[quads]
            shade[~cut] = (normals @ box["rot"].T)[~cut][:, None]
        used = np.unique(quads)
        remap = np.full(len(points), -1)
        remap[used] = np.arange(len(used))
        out.append({"box": box, "points": local[used], "quads": remap[quads], "shade": shade})
    return out


# Blender scene

def clear_file():
    """Empties the file, so the build starts from nothing."""
    if bpy.context.object and bpy.context.object.mode != "OBJECT":
        bpy.ops.object.mode_set(mode="OBJECT")
    main = bpy.data.scenes[0]
    for scene in list(bpy.data.scenes)[1:]:
        bpy.data.scenes.remove(scene)
    for store in (bpy.data.objects, bpy.data.collections, bpy.data.meshes, bpy.data.materials, bpy.data.cameras,
                  bpy.data.lights, bpy.data.images, bpy.data.worlds):
        for block in list(store):
            store.remove(block)
    main.name = "room"
    main.unit_settings.system = "METRIC"
    main.unit_settings.scale_length = 1.0
    return main


def collection(scene, name, parent=None):
    found = bpy.data.collections.get(name)
    if not found:
        found = bpy.data.collections.new(name)
    if found not in scene.collection.children_recursive:
        (parent or scene.collection).children.link(found)
    return found


def material_for_export():
    """White base colour times the mesh colour, rough, not metal, nothing glowing."""
    mat = bpy.data.materials.get("room-colour") or bpy.data.materials.new("room-colour")
    mat.use_nodes = True
    tree = mat.node_tree
    tree.nodes.clear()
    out = tree.nodes.new("ShaderNodeOutputMaterial")
    bsdf = tree.nodes.new("ShaderNodeBsdfPrincipled")
    colour = tree.nodes.new("ShaderNodeVertexColor")
    colour.layer_name = COLOUR
    bsdf.inputs["Roughness"].default_value = 1.0
    bsdf.inputs["Metallic"].default_value = 0.0
    tree.links.new(colour.outputs["Color"], bsdf.inputs["Base Color"])
    tree.links.new(bsdf.outputs["BSDF"], out.inputs["Surface"])
    mat.use_backface_culling = True
    return mat


def material_for_stills():
    """Shows the mesh colour as it is, lit by nothing, the way the app's unlit material does."""
    mat = bpy.data.materials.get("room-colour-unlit") or bpy.data.materials.new("room-colour-unlit")
    mat.use_nodes = True
    tree = mat.node_tree
    tree.nodes.clear()
    out = tree.nodes.new("ShaderNodeOutputMaterial")
    glow = tree.nodes.new("ShaderNodeEmission")
    clear = tree.nodes.new("ShaderNodeBsdfTransparent")
    mix = tree.nodes.new("ShaderNodeMixShader")
    colour = tree.nodes.new("ShaderNodeVertexColor")
    tree.links.new(colour.outputs["Color"], glow.inputs["Color"])
    tree.links.new(colour.outputs["Alpha"], mix.inputs[0])
    tree.links.new(clear.outputs[0], mix.inputs[1])
    tree.links.new(glow.outputs["Emission"], mix.inputs[2])
    tree.links.new(mix.outputs[0], out.inputs["Surface"])
    # Only the shadow card is see-through; every other mesh has a strength of one.
    mat.surface_render_method = "DITHERED"
    mat.use_backface_culling = True
    mat.use_fake_user = True
    return mat


def place(obj, origin, rotation=None):
    """Puts an object at a room point with a room rotation (3x3, app frame)."""
    turn = A2B @ (np.eye(3) if rotation is None else rotation) @ B2A
    matrix = Matrix(turn.tolist()).to_4x4()
    matrix.translation = Vector((A2B @ np.asarray(origin, float)).tolist())
    obj.matrix_world = matrix


def box_object(name, entry, palette, mat):
    points = entry["points"] @ A2B.T
    mesh = bpy.data.meshes.new(name)
    mesh.from_pydata(points.tolist(), [], entry["quads"].tolist())
    count = len(entry["quads"])
    mesh.attributes.new("box", "INT", "FACE").data.foreach_set("value", np.full(count, entry["box"]["id"], np.int32))
    mesh.attributes.new("shade_normal", "FLOAT_VECTOR", "CORNER").data.foreach_set("vector", entry["shade"].reshape(-1).astype(np.float32))
    flat = np.append(linear_of(srgb_of(palette[entry["box"]["colour"]])), 1.0)
    for attribute in ("palette", COLOUR):
        layer = mesh.color_attributes.new(attribute, "FLOAT_COLOR", "CORNER")
        layer.data.foreach_set("color", np.tile(flat, count * 4).astype(np.float32))
    mesh.color_attributes.active_color_name = COLOUR
    mesh.color_attributes.default_color_name = COLOUR
    mesh.materials.append(mat)
    mesh.update()
    return bpy.data.objects.new(name, mesh)


def shadow_arrays():
    """The soft shadow card: points of a one metre square on the floor, their strength and its quads."""
    lines = np.array([-0.5, -0.47, -0.44, -0.40, -0.2, 0.0, 0.2, 0.40, 0.44, 0.47, 0.5])
    points = np.array([[x, 0.0, z] for z in lines for x in lines])

    def fade(v):
        t = np.clip((0.5 - np.abs(v)) / (0.5 - SHADOW["core"]), 0.0, 1.0)
        return t * t * (3 - 2 * t)

    alpha = SHADOW["alpha"] * fade(points[:, 0]) * fade(points[:, 2])
    n = len(lines)
    quads = np.array([(r * n + c, (r + 1) * n + c, (r + 1) * n + c + 1, r * n + c + 1) for r in range(n - 1) for c in range(n - 1)])
    return points, alpha, quads


def shadow_card(scene, name, centre, size, strength=1.0, lift=None):
    """A shadow card laid on the floor under a footprint: centre and size are (x, z) in the room."""
    palette = palette_of(read("tokens.json"))
    points, alpha, quads = shadow_arrays()
    points = points * np.array([size[0], 1.0, size[1]]) + np.array([centre[0], SHADOW["lift"] if lift is None else lift, centre[1]])
    old = bpy.data.objects.get(name)
    if old:
        bpy.data.meshes.remove(old.data)
    mesh = bpy.data.meshes.new(name)
    mesh.from_pydata((points @ A2B.T).tolist(), [], quads.tolist())
    colour = np.concatenate([np.tile(linear_of(srgb_of(palette["ink"])), (len(points), 1)), (alpha * strength)[:, None]], axis=1)
    layer = mesh.color_attributes.new(COLOUR, "FLOAT_COLOR", "POINT")
    layer.data.foreach_set("color", colour.reshape(-1).astype(np.float32))
    mesh.materials.append(material_for_export())
    obj = bpy.data.objects.new(name, mesh)
    collection(scene, "loose").objects.link(obj)
    return obj


def build_room():
    """Stage 1. Every box as its own mesh, joined into one object a group."""
    art, layout, palette = art_of(), read("bodies.json"), palette_of(read("tokens.json"))
    scene = clear_file()
    mat = material_for_export()
    shell = collection(scene, "shell")
    report = {}
    groups = groups_of(art, layout)
    furniture = [b for g in groups if g["kind"] == "body" for b in in_room(g)]
    for group in groups:
        if not group["boxes"]:
            continue
        parent = shell if group["collection"] == "markings" else None
        home = collection(scene, group["collection"], parent)
        boxes = []
        for entry in group_meshes(group, furniture):
            if not len(entry["quads"]):
                continue
            obj = box_object(group["id"] + "." + entry["box"]["name"], entry, palette, mat)
            home.objects.link(obj)
            place(obj, group["origin"], about("y", group["yaw"]))
            boxes.append(obj)
        bpy.context.view_layer.update()
        target = boxes[0]
        with bpy.context.temp_override(active_object=target, selected_editable_objects=boxes, selected_objects=boxes):
            bpy.ops.object.join()
        target.name = target.data.name = group["id"]
        for stale in [m for m in bpy.data.meshes if m.users == 0]:
            bpy.data.meshes.remove(stale)
        target["group_kind"] = group["kind"]
        report[group["id"]] = {"boxes": len(group["boxes"]), "faces": len(target.data.polygons), "vertices": len(target.data.vertices)}
    standing = bpy.data.objects["room-shell"].copy()
    standing.data = standing.data.copy()
    standing.name = standing.data.name = "room-shell-standing"
    shell.objects.link(standing)
    bpy.data.objects["markings-settled"].hide_render = True
    bpy.data.objects["markings-settled"].hide_viewport = True
    bpy.data.objects["room-shell-standing"].hide_render = True
    bpy.data.objects["room-shell-standing"].hide_viewport = True
    card = shadow_card(scene, "contact-shadow", (0.0, 0.0), (1.0, 1.0), lift=0.0)
    for name in list(STRAPS.values()) + ["figure-original", "books-spilled", card.name]:
        bpy.data.objects[name].hide_render = True
        bpy.data.objects[name].hide_viewport = True
    bpy.ops.wm.save_as_mainfile(filepath=BLEND)
    return report


# Bake

def shade_of(normals):
    """The share of its colour a face keeps by the way it looks. A slanted face lies between."""
    square = normals ** 2
    lift = np.where(normals[:, 1] >= 0, SHADE_UP, SHADE_UNDER)
    return (square[:, 1] * lift + square[:, 2] * SHADE_FRONT + square[:, 0] * SHADE_SIDE) / square.sum(axis=1)


def tree_of(boxes, floor=False):
    points, faces = [], []
    signs = np.array([[x, y, z] for x in (-1, 1) for y in (-1, 1) for z in (-1, 1)], float)
    sides = [(0, 1, 3, 2), (4, 6, 7, 5), (0, 4, 5, 1), (2, 3, 7, 6), (0, 2, 6, 4), (1, 5, 7, 3)]
    for centre, axes, half, _ in boxes:
        start = len(points)
        points.extend((centre + (signs * half) @ axes.T).tolist())
        faces.extend([tuple(start + i for i in side) for side in sides])
    if floor:
        start = len(points)
        points.extend([(-30, 0, -30), (30, 0, -30), (30, 0, 30), (-30, 0, 30)])
        faces.append((start, start + 1, start + 2, start + 3))
    return BVHTree.FromPolygons(points, faces)


def frames_of(normals):
    helper = np.where(np.abs(normals[:, :1]) > 0.9, np.array([[0.0, 1.0, 0.0]]), np.array([[1.0, 0.0, 0.0]]))
    first = np.cross(normals, helper)
    first /= np.linalg.norm(first, axis=1)[:, None]
    return first, np.cross(normals, first)


def light_of(points, normals, own, boxes, floor=False):
    """Ambient occlusion and the shadow share of the soft top light at each point, both 0 to 1."""
    samples = points + normals * SAMPLE_LIFT
    # A point under a thin plate (rug, window bar, blind) is lifted clear of it. One still buried
    # after six centimetres is where two parts meet: a crease.
    for _ in range(10):
        buried = inside_any(samples, boxes, own, THIN_GAP)
        if not buried.any():
            break
        samples[buried] += normals[buried] * 0.006
    buried = inside_any(samples, boxes, own, THIN_GAP)
    tree = tree_of(boxes, floor)
    i = np.arange(AO_RAYS)
    radius, angle = np.sqrt((i + 0.5) / AO_RAYS), i * 2.39996
    disc = np.stack([radius * np.cos(angle), radius * np.sin(angle), np.sqrt(1 - radius ** 2)], axis=1)
    first, second = frames_of(normals)
    j = np.arange(TOP_RAYS)
    radius, angle = np.sqrt((j + 0.5) / TOP_RAYS), j * 2.39996
    sun = np.stack([TOP_LIGHT[0] + TOP_SPREAD * radius * np.cos(angle), np.full(TOP_RAYS, TOP_LIGHT[1]),
                    TOP_LIGHT[2] + TOP_SPREAD * radius * np.sin(angle)], axis=1)
    sun /= np.linalg.norm(sun, axis=1)[:, None]
    mean = np.array(TOP_LIGHT) / np.linalg.norm(TOP_LIGHT)
    facing = np.clip(normals @ mean / mean[1], 0, 1)
    sun_rays = [tuple(d) for d in sun.tolist()]
    cast = tree.ray_cast
    occlusion, shadow = np.zeros(len(points)), np.zeros(len(points))
    starts = samples.tolist()
    for s in range(len(points)):
        if buried[s]:
            occlusion[s] = CREASE
            continue
        start = starts[s]
        rays = (disc[:, :1] * first[s] + disc[:, 1:2] * second[s] + disc[:, 2:] * normals[s]).tolist()
        total = 0.0
        for ray in rays:
            distance = cast(start, ray, AO_REACH)[3]
            if distance is not None:
                total += (1.0 - distance / AO_REACH) ** 2
        occlusion[s] = total / AO_RAYS
        if facing[s] > 0:
            lit = blocked = 0
            toward = normals[s] @ sun.T
            for k, ray in enumerate(sun_rays):
                if toward[k] > 0.05:
                    lit += 1
                    if cast(start, ray, 8.0)[3] is not None:
                        blocked += 1
            if lit:
                shadow[s] = facing[s] * blocked / lit
    return occlusion, shadow


def bake_object(obj, group, boxes=None, floor=False):
    """Writes palette colour times shade into the colour attribute of one object."""
    mesh = obj.data
    loops = len(mesh.loops)
    index = np.zeros(loops, np.int32)
    mesh.loops.foreach_get("vertex_index", index)
    points = np.zeros(len(mesh.vertices) * 3)
    mesh.vertices.foreach_get("co", points)
    points = points.reshape(-1, 3) @ B2A.T
    normals = np.zeros(loops * 3)
    mesh.attributes["shade_normal"].data.foreach_get("vector", normals)
    normals = normals.reshape(-1, 3)
    normals /= np.linalg.norm(normals, axis=1)[:, None]
    base = np.zeros(loops * 4)
    mesh.color_attributes["palette"].data.foreach_get("color", base)
    base = base.reshape(-1, 4)
    share = shade_of(normals)
    stats = {}
    if boxes is not None:
        box = np.zeros(len(mesh.polygons), np.int32)
        mesh.attributes["box"].data.foreach_get("value", box)
        totals = np.zeros(len(mesh.polygons), np.int32)
        mesh.polygons.foreach_get("loop_total", totals)
        own = np.repeat(box, totals)
        turn = about("y", group["yaw"])
        keys = np.concatenate([index[:, None], np.round(normals * 500).astype(np.int64)], axis=1)
        _, first, back = np.unique(keys, axis=0, return_index=True, return_inverse=True)
        back = back.reshape(-1)
        room_points = points[index[first]] @ turn.T + group["origin"]
        room_normals = normals[first] @ turn.T
        occlusion, shadow = light_of(room_points, room_normals, own[first], boxes, floor)
        occlusion, shadow = occlusion[back], shadow[back]
        strength = AO_STRENGTH_KIND.get(group["kind"], AO_STRENGTH)
        share = share * (1 - strength * occlusion) * (1 - TOP_STRENGTH * shadow)
        up = normals[:, 1] > 0.99
        top = points[index][:, 1] >= points[index][up][:, 1].max() - 0.002 if up.any() else up
        if (up & top).any():
            stats["topFaceShare"] = {"mean": round(float(share[up & top].mean()), 3), "least": round(float(share[up & top].min()), 3)}
        side = np.abs(normals[:, 1]) < 0.1
        if side.any():
            stats["sideFaceShareMean"] = round(float(share[side].mean()), 3)
    share = np.clip(share, DARKEST, 1.0)
    shown = np.clip(np.where(base[:, :3] <= 0.0031308, base[:, :3] * 12.92, 1.055 * base[:, :3] ** (1 / 2.4) - 0.055), 0, 1)
    colour = np.concatenate([linear_of(shown * share[:, None]), np.ones((loops, 1))], axis=1)
    mesh.color_attributes[COLOUR].data.foreach_set("color", colour.reshape(-1).astype(np.float32))
    mesh.update()
    stats["samples"] = int(loops)
    return stats


def bake():
    """Stage 2. Ambient occlusion and a soft top light, multiplied onto the palette colour of every
    corner. Vertex colours, no image."""
    art, layout = art_of(), read("bodies.json")
    groups = {g["id"]: g for g in groups_of(art, layout)}
    shell = in_room(groups["room-shell"])
    desk = in_room(groups["desk"])
    bodies = [b for g in groups.values() if g["kind"] == "body" for b in in_room(g)]
    report = {}
    for name, group in groups.items():
        if group["kind"] == "card":
            continue
        obj = bpy.data.objects[name]
        if group["kind"] in ("strap", "marking"):
            # Tape and its bolts keep their clean colour: only the way a face looks shades them.
            report[name] = bake_object(obj, group)
        elif name == "desk":
            # The desk is fixed to the floor, so the room may shade it.
            report[name] = bake_object(obj, group, desk + shell)
        elif group["kind"] in ("body", "figure", "loose"):
            # A piece that can move carries only its own shading and the floor under its feet.
            report[name] = bake_object(obj, group, in_room(group), floor=True)
        else:
            # The shell that is always true: shaded by itself and the fixed desk.
            report[name] = bake_object(obj, group, shell + desk)
            # The shell while everything still stands where the data puts it.
            report["room-shell-standing"] = bake_object(bpy.data.objects["room-shell-standing"], group, shell + bodies)
    bpy.ops.wm.save_mainfile()
    return report


# Stills

def camera(scene, name, eye, aim, fov=None, ortho=None, near=0.055):
    """A camera at a room point looking at a room point. fov is the vertical angle in degrees."""
    data = bpy.data.cameras.get(name) or bpy.data.cameras.new(name)
    obj = bpy.data.objects.get(name) or bpy.data.objects.new(name, data)
    home = collection(scene, "stills")
    if obj.name not in home.objects:
        home.objects.link(obj)
    eye_b, aim_b = A2B @ np.asarray(eye, float), A2B @ np.asarray(aim, float)
    forward = (aim_b - eye_b) / np.linalg.norm(aim_b - eye_b)
    right = np.cross(forward, [0.0, 0.0, 1.0])
    right /= np.linalg.norm(right)
    up = np.cross(right, forward)
    matrix = Matrix(np.stack([right, up, -forward], axis=1).tolist()).to_4x4()
    matrix.translation = Vector(eye_b.tolist())
    obj.matrix_world = matrix
    data.clip_start, data.clip_end = near, 200.0
    if ortho:
        data.type, data.ortho_scale = "ORTHO", ortho
    else:
        data.type, data.sensor_fit, data.angle_y = "PERSP", "VERTICAL", math.radians(fov)
    scene.camera = obj
    return obj


def orbit(target, azimuth, elevation, distance):
    """A point looking at target from the front, turned to the right by azimuth and raised by elevation."""
    a, e = math.radians(azimuth), math.radians(elevation)
    return np.asarray(target, float) + distance * np.array([math.sin(a) * math.cos(e), math.sin(e), math.cos(a) * math.cos(e)])


def still_settings(scene, width=1920, height=1080, ground="table"):
    """Flat and even: the mesh colour goes to the screen as it is, as in the app."""
    palette = palette_of(read("tokens.json"))
    render = scene.render
    render.engine = "BLENDER_EEVEE"
    render.resolution_x, render.resolution_y, render.resolution_percentage = width, height, 100
    render.image_settings.file_format = "PNG"
    render.image_settings.color_mode = "RGB"
    render.film_transparent = False
    scene.view_settings.view_transform = "Standard"
    scene.view_settings.look = "None"
    scene.view_settings.exposure, scene.view_settings.gamma = 0.0, 1.0
    scene.eevee.taa_render_samples = 128
    world = bpy.data.worlds.get("flat-" + ground) or bpy.data.worlds.new("flat-" + ground)
    world.use_nodes = True
    back = world.node_tree.nodes["Background"]
    back.inputs["Color"].default_value = (*linear_of(srgb_of(palette[ground])), 1.0)
    back.inputs["Strength"].default_value = 1.0
    scene.world = world
    scene.view_layers[0].material_override = material_for_stills()


def render_to(scene, name):
    os.makedirs(PREVIEW, exist_ok=True)
    scene.render.filepath = name if os.path.isabs(name) else os.path.join(PREVIEW, name)
    bpy.ops.render.render(write_still=True, scene=scene.name)
    return scene.render.filepath


def tabletop(scene):
    """A plain worktop under the model for the stills, shaded by the room standing on it. Not exported."""
    art, layout, palette = art_of(), read("bodies.json"), palette_of(read("tokens.json"))
    groups = {g["id"]: g for g in groups_of(art, layout)}
    boxes = [b for g in groups.values() if g["kind"] in ("body", "shell") for b in in_room(g)]
    level = min(c[1] - h[1] for c, _, h, _ in in_room(groups["room-shell"]))
    side = np.linspace(-9.0, 9.0, 121)
    grid = np.array([[x, level, z] for z in side for x in side])
    count = len(side)
    quads = [(r * count + c, r * count + c + count, r * count + c + count + 1, r * count + c + 1)
             for r in range(count - 1) for c in range(count - 1)]
    normals = np.tile([0.0, 1.0, 0.0], (len(grid), 1))
    occlusion, shadow = light_of(grid, normals, np.full(len(grid), -1), boxes)
    share = np.clip((1 - AO_STRENGTH * occlusion) * (1 - TOP_STRENGTH * 1.4 * shadow), DARKEST, 1)
    old = bpy.data.objects.get("tabletop")
    if old:
        bpy.data.meshes.remove(old.data)
    mesh = bpy.data.meshes.new("tabletop")
    mesh.from_pydata((grid @ A2B.T).tolist(), [], quads)
    layer = mesh.color_attributes.new(COLOUR, "FLOAT_COLOR", "POINT")
    colour = np.concatenate([linear_of(srgb_of(palette["table"])[None] * share[:, None]), np.ones((len(grid), 1))], axis=1)
    layer.data.foreach_set("color", colour.reshape(-1).astype(np.float32))
    mesh.materials.append(material_for_export())
    obj = bpy.data.objects.new("tabletop", mesh)
    collection(scene, "stills").objects.link(obj)
    return obj


def fallen_copies(scene):
    """The shelf, cupboard and lamp again, laid where the fallen still wants them."""
    home = collection(scene, "fallen")
    for name, pose in FALLEN.items():
        obj = bpy.data.objects.get(name + "-fallen")
        if not obj:
            obj = bpy.data.objects.new(name + "-fallen", bpy.data.objects[name].data)
            home.objects.link(obj)
        place(obj, pose["centre"], about("z", pose["roll"]))
    # A shadow card under each piece where it rests, as the app may lay them.
    items = read("bodies.json")["items"]
    foot = np.array(FALLEN["lamp"]["centre"]) + about("z", FALLEN["lamp"]["roll"]) @ np.array([0.0, -items["lamp"]["size"][1] / 2, 0.0])
    books = [g for g in groups_of(art_of(), read("bodies.json")) if g["id"] == "books-spilled"][0]["origin"]
    cards = [
        ("bed", (items["bed"]["centre"][0], items["bed"]["centre"][2]), (items["bed"]["size"][0], items["bed"]["size"][2]), 1.0),
        ("shelf", (FALLEN["shelf"]["centre"][0], FALLEN["shelf"]["centre"][2]), (items["shelf"]["size"][1], items["shelf"]["size"][2]), 1.0),
        # The cupboard lies on the bed, well above the floor, so its shadow there is faint.
        ("cupboard", (FALLEN["cupboard"]["centre"][0], FALLEN["cupboard"]["centre"][2]), (items["cupboard"]["size"][1], items["cupboard"]["size"][2]), 0.5),
        ("lamp", (foot[0], foot[2]), (0.36, 0.34), 0.8),
        ("books", (books[0] + 1.24, books[2] + 0.7), (0.8, 0.56), 0.7),
    ]
    for number, (name, centre, size, strength) in enumerate(cards):
        shadow_card(scene, "shadow." + name, centre, (size[0] * SHADOW_SCALE, size[1] * SHADOW_SCALE), strength, SHADOW["lift"] + 0.001 * number)


# A card covers its footprint when it is scaled to the footprint times this.
SHADOW_SCALE = 0.5 / SHADOW["core"]


def show(scene, state, only=None):
    """Chooses what a still shows: "standing", "fallen", "inside" or "inside-fallen"."""
    fallen = state.endswith("fallen")
    seen = {"desk", "bed", "tabletop"}
    seen |= {n + "-fallen" for n in FALLEN} if fallen else set(FALLEN)
    seen |= {"room-shell", "markings-settled"} if fallen else {"room-shell-standing", "markings-standing"}
    if fallen:
        seen |= {"books-spilled"} | {o.name for o in scene.objects if o.name.startswith("shadow.")}
    if not state.startswith("inside"):
        seen.add("figure")
    if only:
        seen = {only}
    for obj in scene.objects:
        if obj.type == "MESH":
            obj.hide_render = obj.name not in seen
            obj.hide_viewport = obj.hide_render


# Read off emulator still 12: nearly square on, a little to the right, about twenty degrees up.
TABLE_VIEW = {"target": (0.0, 0.98, -0.1), "azimuth": 12.0, "elevation": 17.0, "distance": 9.0, "fov": 26.0}
# Where the model sits in emulator still 12, in pixels of the 2160 by 1215 file: left, right, top, bottom.
CAPTURE_12_MODEL = (135, 1005, 645, 1170)


INSIDE_VIEW = {"eye": (0.6, 0.3, 1.45), "aim": (1.2, 0.75, -1.6), "fov": 70.0}


def render_table(fallen=False):
    scene = bpy.data.scenes["room"]
    still_settings(scene)
    if not bpy.data.objects.get("tabletop"):
        tabletop(scene)
    fallen_copies(scene)
    show(scene, "fallen" if fallen else "standing")
    view = TABLE_VIEW
    camera(scene, "table-view", orbit(view["target"], view["azimuth"], view["elevation"], view["distance"]), view["target"], view["fov"])
    return render_to(scene, "table-view-fallen.png" if fallen else "table-view.png")


def render_inside(fallen=False):
    """From the figure's eye point toward the door."""
    layout = read("bodies.json")
    scene = bpy.data.scenes["room"]
    still_settings(scene)
    fallen_copies(scene)
    show(scene, "inside-fallen" if fallen else "inside")
    if fallen:
        # Low between the two legs at the desk's right end, looking up a little: the underside of
        # the desk overhead, a back leg beside, the door and the fallen shelf beyond. From further
        # left under the desk the bed hides the shelf.
        camera(scene, "under-the-desk", INSIDE_VIEW["eye"], INSIDE_VIEW["aim"], INSIDE_VIEW["fov"])
    else:
        eye = np.array(layout["personFloorPosition"]) + np.array(layout["figureEyeOffset"])
        camera(scene, "under-the-desk", eye, layout["lifeSizeAim"], 48.0)
    return render_to(scene, "under-the-desk-fallen.png" if fallen else "under-the-desk.png")


def render_turntable():
    """Each piece alone from four sides, on one sheet: a column a piece, a row a side."""
    art, layout, palette = art_of(), read("bodies.json"), palette_of(read("tokens.json"))
    scene = bpy.data.scenes["room"]
    wide, high = 320, 270
    still_settings(scene, wide, high)
    groups = {g["id"]: g for g in groups_of(art, layout)}
    sheet = np.ones((high * 4, wide * 6, 4), np.float32)
    for column, name in enumerate(["shelf", "cupboard", "lamp", "bed", "desk", "figure"]):
        group = groups[name]
        centre = group["origin"] + about("y", group["yaw"]) @ group.get("touchCentre", np.zeros(3))
        radius = float(np.linalg.norm(group["size"])) / 2
        show(scene, "standing", only=name)
        for row, turn in enumerate((35.0, 125.0, 215.0, 305.0)):
            camera(scene, "turntable", orbit(centre, turn, 22.0, 8.0), centre, ortho=radius * 2.2 * wide / high)
            cell = load_pixels(render_to(scene, os.path.join(bpy.app.tempdir, "turntable-cell.png")))
            sheet[row * high:(row + 1) * high, column * wide:(column + 1) * wide] = cell
    still_settings(scene)
    return save_pixels(os.path.join(PREVIEW, "turntable-sheet.png"), sheet)


def render_all():
    """Stage 5. The stills, flat and even, so the baked colours show as they will in the app."""
    files = [render_table(), render_table(True), render_inside(), render_inside(True), render_turntable(), side_by_side(), side_by_side(True), figure_sheet()]
    show(bpy.data.scenes["room"], "standing")
    bpy.ops.wm.save_mainfile()
    return files


def figure_sheet():
    """The figure as a viewer meets it: under the desk, from the table camera. Top row the figure
    as the data has it, bottom row the rebuilt one. Left the still, then the same picture brought
    down to 96 and to 48 pixels tall and shown again at the size of the first (true size inset)."""
    layout, palette = read("bodies.json"), palette_of(read("tokens.json"))
    scene = bpy.data.scenes["room"]
    view = TABLE_VIEW
    eye = orbit(view["target"], view["azimuth"], view["elevation"], view["distance"])
    aim = np.array(layout["personFloorPosition"]) + np.array([0.0, 0.33, 0.0])
    side, frame = 384, 0.70
    still_settings(scene, side, side)
    if not bpy.data.objects.get("tabletop"):
        tabletop(scene)
    sheet = np.ones((side * 2, side * 3, 4), np.float32)
    for row, name in enumerate(("figure-original", "figure")):
        show(scene, "standing")
        for other in ("figure-original", "figure"):
            bpy.data.objects[other].hide_render = bpy.data.objects[other].hide_viewport = other != name
        camera(scene, "figure-view", eye, aim, math.degrees(2 * math.atan(frame / 2 / np.linalg.norm(eye - aim))))
        big = load_pixels(render_to(scene, os.path.join(bpy.app.tempdir, "figure-cell.png")))
        sheet[row * side:(row + 1) * side, :side] = big
        for column, small in ((1, 96), (2, 48)):
            step = side // small
            low = big.reshape(small, step, small, step, 4).mean(axis=(1, 3))
            cell = np.repeat(np.repeat(low, step, axis=0), step, axis=1)
            cell[6:6 + small + 4, 6:6 + small + 4, :3] = srgb_of(palette["ink"])
            cell[8:8 + small, 8:8 + small] = low
            sheet[row * side:(row + 1) * side, column * side:(column + 1) * side] = cell
    sheet[side - 1:side + 1, :, :3] = srgb_of(palette["ink"])
    sheet[:, side - 1:side + 1, :3] = srgb_of(palette["ink"])
    sheet[:, 2 * side - 1:2 * side + 1, :3] = srgb_of(palette["ink"])
    bpy.data.objects["figure-original"].hide_render = bpy.data.objects["figure-original"].hide_viewport = True
    still_settings(scene)
    return save_pixels(os.path.join(PREVIEW, "figure-readability.png"), sheet)


def rest_gaps(art, layout):
    """How far, in centimetres, each fallen piece stands off what it rests on in the fallen pose:
    between the collision boxes, and between what is drawn. Bevels (up to 0.4 cm) are left out."""
    items, out = layout["items"], {}
    signs = np.array([[x, y, z] for x in (-1, 1) for y in (-1, 1) for z in (-1, 1)], float)
    bed, cupboard, pose = items["bed"], items["cupboard"], FALLEN["cupboard"]
    under = pose["centre"][1] - cupboard["size"][0] / 2
    start, end = pose["centre"][0] - cupboard["size"][1] / 2, pose["centre"][0] + cupboard["size"][1] / 2
    drawn = {}
    for part in art["bodies"]["bed"]["parts"]:
        low, high = (bed["centre"][0] + part["offset"][0] + s * part["size"][0] / 2 for s in (-1, 1))
        if high > start and low < end and part["name"] in ("mattress", "blanket", "wide stripe", "footboard"):
            drawn[part["name"]] = round((under - (bed["centre"][1] + part["offset"][1] + part["size"][1] / 2)) * 100, 1)
    out["cupboard on the bed"] = {
        "collisionBoxes": round((under - (bed["centre"][1] + bed["size"][1] / 2)) * 100, 1), "drawnUnderside": drawn,
        "reachPastTheFootOfTheBed": round((bed["centre"][0] - bed["size"][0] / 2 - start) * 100, 1),
    }
    for name in ("shelf", "lamp"):
        pose, turn = FALLEN[name], about("z", FALLEN[name]["roll"])
        corners = []
        for part in art["bodies"][name]["parts"]:
            box = box_of(part, False, 0.0)
            corners.append(np.array(pose["centre"]) + (box["centre"] + (signs * box["size"] / 2) @ box["rot"].T) @ turn.T)
        corners = np.concatenate(corners)
        whole = np.array(pose["centre"]) + (signs * np.array(items[name]["size"]) / 2) @ turn.T
        out[name + " on the floor"] = {"collisionBoxes": round(float(whole[:, 1].min()) * 100, 1), "drawn": round(float(corners[:, 1].min()) * 100, 1)}
        if name == "lamp":
            wall = -layout["room"]["width"] / 2
            out["lamp against the left wall"] = {"collisionBoxes": round(float(whole[:, 0].min() - wall) * 100, 1), "drawn": round(float(corners[:, 0].min() - wall) * 100, 1)}
    return out


# Pictures

def load_pixels(path):
    """A picture file as rows from the top, each pixel four numbers from 0 to 1 as stored."""
    image = bpy.data.images.load(path, check_existing=False)
    wide, high = image.size
    flat = np.empty(wide * high * 4, np.float32)
    image.pixels.foreach_get(flat)
    bpy.data.images.remove(image)
    return flat.reshape(high, wide, 4)[::-1].copy()


def save_pixels(path, rows):
    high, wide = rows.shape[:2]
    image = bpy.data.images.new("sheet", wide, high, alpha=False)
    image.pixels.foreach_set(np.ascontiguousarray(rows[::-1]).reshape(-1).astype(np.float32))
    image.filepath_raw = path
    image.file_format = "PNG"
    image.save()
    bpy.data.images.remove(image)
    return path


def resized(rows, scale):
    """A picture scaled by one factor, each new pixel the mean of four samples."""
    high, wide = rows.shape[:2]
    new_high, new_wide = round(high * scale), round(wide * scale)
    out = np.zeros((new_high, new_wide, rows.shape[2]), np.float32)
    for dy in (0.25, 0.75):
        for dx in (0.25, 0.75):
            y = np.clip((np.arange(new_high) + dy) / scale - 0.5, 0, high - 1.001)
            x = np.clip((np.arange(new_wide) + dx) / scale - 0.5, 0, wide - 1.001)
            y0, x0 = y.astype(int), x.astype(int)
            fy, fx = (y - y0)[:, None, None], (x - x0)[None, :, None]
            top = rows[y0][:, x0] * (1 - fx) + rows[y0][:, x0 + 1] * fx
            low = rows[y0 + 1][:, x0] * (1 - fx) + rows[y0 + 1][:, x0 + 1] * fx
            out += (top * (1 - fy) + low * fy) / 4
    return out


def panel(rows, scale, centre, wide, high, fill):
    """A window of a scaled picture with the given point of the original at its middle."""
    scaled = resized(rows, scale)
    out = np.empty((high, wide, 4), np.float32)
    out[:] = fill
    left, top = round(centre[0] * scale - wide / 2), round(centre[1] * scale - high / 2)
    y0, y1 = max(top, 0), min(top + high, scaled.shape[0])
    x0, x1 = max(left, 0), min(left + wide, scaled.shape[1])
    out[y0 - top:y1 - top, x0 - left:x1 - left] = scaled[y0:y1, x0:x1]
    return out


def side_by_side(fallen=False):
    """A table still on the left and emulator still 12 on the right, the model the same width in both.
    Still 12 shows the room after the shake, so the fallen pair is the like-for-like one."""
    from bpy_extras.object_utils import world_to_camera_view
    palette = palette_of(read("tokens.json"))
    scene = bpy.data.scenes["room"]
    view = TABLE_VIEW
    cam = camera(scene, "table-view", orbit(view["target"], view["azimuth"], view["elevation"], view["distance"]), view["target"], view["fov"])
    scene.render.resolution_x, scene.render.resolution_y = 1920, 1080
    bpy.context.view_layer.update()
    corners = [(x, y, z) for x in (-2.08, 2.08) for y in (-0.08, 2.4) for z in (-1.68, 1.6)]
    seen = np.array([world_to_camera_view(scene, cam, Vector((A2B @ np.array(c)).tolist()))[:2] for c in corners])
    mine = (seen[:, 0].min() * 1920, seen[:, 0].max() * 1920, (1 - seen[:, 1].max()) * 1080, (1 - seen[:, 1].min()) * 1080)
    theirs = CAPTURE_12_MODEL
    width = 850.0
    fill = np.append(srgb_of(palette["table"]), 1.0)
    out = np.empty((1080, 1920, 4), np.float32)
    left = "table-view-fallen.png" if fallen else "table-view.png"
    for column, (path, box) in enumerate(((os.path.join(PREVIEW, left), mine), (CAPTURE_12, theirs))):
        middle = ((box[0] + box[1]) / 2, (box[2] + box[3]) / 2 - 40)
        out[:, column * 960:(column + 1) * 960] = panel(load_pixels(path), width / (box[1] - box[0]), middle, 960, 1080, fill)
    out[:, 958:962, :3] = srgb_of(palette["ink"])
    return save_pixels(os.path.join(PREVIEW, "side-by-side-fallen.png" if fallen else "side-by-side.png"), out)


# Export

EXPORTS = [
    ("shelf", "shelf.glb"), ("cupboard", "cupboard.glb"), ("lamp", "lamp.glb"), ("bed", "bed.glb"), ("desk", "desk.glb"),
    ("figure", "figure.glb"), ("room-shell", "room-shell.glb"), ("room-shell-standing", "room-shell-standing.glb"),
    ("shelf-strap", "shelf-strap.glb"), ("cupboard-strap", "cupboard-strap.glb"),
    ("books-spilled", "books-spilled.glb"), ("contact-shadow", "contact-shadow.glb"),
]


def write_glb(path, name, positions, normals, colours, triangles):
    """A GLB written by hand: one mesh with a colour and a strength at every point, blended."""
    chunks, views, accessors = [], [], []

    def add(values, kind, component, target, bounds=False):
        data = values.tobytes()
        views.append({"buffer": 0, "byteOffset": sum(len(c) for c in chunks), "byteLength": len(data), "target": target})
        chunks.append(data + b"\x00" * (-len(data) % 4))
        entry = {"bufferView": len(views) - 1, "componentType": component, "count": len(values), "type": kind}
        if bounds:
            entry["min"], entry["max"] = values.min(axis=0).tolist(), values.max(axis=0).tolist()
        accessors.append(entry)
        return len(accessors) - 1

    attributes = {
        "POSITION": add(positions.astype("<f4"), "VEC3", 5126, 34962, True),
        "NORMAL": add(normals.astype("<f4"), "VEC3", 5126, 34962),
        "COLOR_0": add(colours.astype("<f4"), "VEC4", 5126, 34962),
    }
    indices = add(triangles.astype("<u2").reshape(-1), "SCALAR", 5123, 34963)
    blob = b"".join(chunks)
    doc = {
        "asset": {"version": "2.0", "generator": "build_room.py"}, "scene": 0, "scenes": [{"nodes": [0]}],
        "nodes": [{"mesh": 0, "name": name}],
        "meshes": [{"name": name, "primitives": [{"attributes": attributes, "indices": indices, "material": 0}]}],
        "materials": [{"name": name, "alphaMode": "BLEND",
                       "pbrMetallicRoughness": {"baseColorFactor": [1.0, 1.0, 1.0, 1.0], "metallicFactor": 0.0, "roughnessFactor": 1.0}}],
        "accessors": accessors, "bufferViews": views, "buffers": [{"byteLength": len(blob)}],
    }
    text = json.dumps(doc, separators=(",", ":")).encode()
    text += b" " * (-len(text) % 4)
    with open(path, "wb") as handle:
        handle.write(struct.pack("<III", 0x46546C67, 2, 28 + len(text) + len(blob)))
        handle.write(struct.pack("<II", len(text), 0x4E4F534A) + text)
        handle.write(struct.pack("<II", len(blob), 0x004E4942) + blob)


def write_shadow_glb(path):
    palette = palette_of(read("tokens.json"))
    points, alpha, quads = shadow_arrays()
    colours = np.concatenate([np.tile(linear_of(srgb_of(palette["ink"])), (len(points), 1)), alpha[:, None]], axis=1)
    triangles = np.concatenate([quads[:, [0, 1, 2]], quads[:, [0, 2, 3]]])
    write_glb(path, "contact-shadow", points, np.tile([0.0, 1.0, 0.0], (len(points), 1)), colours, triangles)


def export_object(obj, path, turn=None):
    """One object as a GLB with its own origin at the file's origin and no turn. With turn (a room
    rotation) the points themselves are turned first, so the file is in another frame."""
    scene = bpy.data.scenes["room"]
    bpy.context.window.scene = scene
    source, name = obj, obj.name
    if turn is not None:
        obj = source.copy()
        obj.data = source.data.copy()
        obj.data.transform(Matrix((A2B @ turn @ B2A).tolist()).to_4x4())
        for home in source.users_collection:
            home.objects.link(obj)
        source.name = source.data.name = name + "-source"
        obj.name = obj.data.name = name
    kept = obj.matrix_world.copy(), obj.hide_viewport
    obj.hide_viewport = False
    obj.matrix_world = Matrix.Identity(4)
    for other in scene.objects:
        other.select_set(False)
    obj.select_set(True)
    bpy.context.view_layer.objects.active = obj
    bpy.ops.export_scene.gltf(
        filepath=path, export_format="GLB", use_selection=True, export_yup=True, export_apply=False,
        export_texcoords=False, export_normals=True, export_tangents=False, export_materials="EXPORT",
        export_vertex_color="MATERIAL", export_all_vertex_colors=False, export_attributes=False,
        export_cameras=False, export_lights=False, export_animations=False, export_skins=False,
        export_morph=False, export_extras=False)
    obj.select_set(False)
    obj.matrix_world, obj.hide_viewport = kept
    if turn is not None:
        bpy.data.meshes.remove(obj.data)
        source.name = source.data.name = name


def read_glb(path):
    with open(path, "rb") as handle:
        data = handle.read()
    length = struct.unpack_from("<I", data, 12)[0]
    return json.loads(data[20:20 + length]), data[20 + length + 8:]


def accessor_of(doc, blob, number):
    accessor = doc["accessors"][number]
    view = doc["bufferViews"][accessor["bufferView"]]
    kind = {5120: np.int8, 5121: np.uint8, 5122: np.int16, 5123: np.uint16, 5125: np.uint32, 5126: np.float32}[accessor["componentType"]]
    width = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4}[accessor["type"]]
    start = view.get("byteOffset", 0) + accessor.get("byteOffset", 0)
    values = np.frombuffer(blob, kind, accessor["count"] * width, start).reshape(-1, width).astype(np.float64)
    if accessor.get("normalized"):
        values /= np.iinfo(kind).max
    return values


def measure(path, group):
    """What a GLB holds, read back from the file itself."""
    doc, blob = read_glb(path)
    triangles = vertices = 0
    strength = [1.0, 1.0]
    low, high = np.full(3, np.inf), np.full(3, -np.inf)
    colours, attributes = [], set()
    for mesh in doc["meshes"]:
        for primitive in mesh["primitives"]:
            position = doc["accessors"][primitive["attributes"]["POSITION"]]
            triangles += doc["accessors"][primitive["indices"]]["count"] // 3
            vertices += position["count"]
            low, high = np.minimum(low, position["min"]), np.maximum(high, position["max"])
            attributes |= set(primitive["attributes"])
            if "COLOR_0" in primitive["attributes"]:
                every = accessor_of(doc, blob, primitive["attributes"]["COLOR_0"])
                colours.append(every[:, :3])
                if every.shape[1] == 4:
                    strength = [round(float(every[:, 3].min()), 3), round(float(every[:, 3].max()), 3)]
    material = doc["materials"][0] if doc.get("materials") else {}
    pbr = material.get("pbrMetallicRoughness", {})
    node = doc["nodes"][0]
    entry = {
        "file": os.path.basename(path), "id": group["id"], "kind": group["kind"], "bytes": os.path.getsize(path),
        "triangles": triangles, "vertices": vertices,
        "boundsSize": np.round(high - low, 4).tolist(), "boundsCentre": np.round((high + low) / 2, 4).tolist(),
        "attributes": sorted(attributes),
        "nodeIsPlain": not any(k in node for k in ("translation", "rotation", "scale", "matrix")),
        "material": {
            "baseColorFactor": pbr.get("baseColorFactor", [1, 1, 1, 1]), "roughnessFactor": pbr.get("roughnessFactor", 1),
            "metallicFactor": pbr.get("metallicFactor", 1), "emissiveFactor": material.get("emissiveFactor", [0, 0, 0]),
            "textures": len(doc.get("textures", [])), "alphaMode": material.get("alphaMode", "OPAQUE"),
        },
        "camerasAndLights": len(doc.get("cameras", [])) + len(doc.get("extensions", {}).get("KHR_lights_punctual", {}).get("lights", [])),
    }
    if colours:
        every = np.concatenate(colours)
        shown = np.where(every <= 0.0031308, every * 12.92, 1.055 * every ** (1 / 2.4) - 0.055)
        entry["colourMeanOnScreen"] = "#%02X%02X%02X" % tuple(int(round(v * 255)) for v in shown.mean(axis=0))
        entry["colourValuesDiffer"] = bool(every.std(axis=0).max() > 0.01)
    if group["kind"] in ("body", "figure"):
        centre = group.get("touchCentre", np.zeros(3))
        half = group["size"] / 2
        outside = np.maximum(high - (centre + half), (centre - half) - low) * 100
        entry["origin"] = "centre of the collision box" if group["kind"] == "body" else "the floor point under the figure (fittings.person.origin); the touch box centre is collisionCentre"
        entry["collisionSize"] = group["size"].tolist()
        entry["collisionCentre"] = centre.tolist()
        entry["outsideCollisionBoxCm"] = np.round(outside, 2).tolist()
        entry["sizeMinusCollisionSizeCm"] = np.round((high - low - group["size"]) * 100, 2).tolist()
        entry["within1Cm"] = bool(outside.max() <= 1.0 + 1e-4)
    elif group["kind"] == "loose":
        entry["origin"] = "the middle of the shelf's top front edge, in the shelf's own axes: place at the shelf's pose moved by anchorInShelf. Draw only when the shelf lies on its front. No collision."
        entry["anchorInShelf"] = group["anchor"].tolist()
    elif group["kind"] == "card":
        entry["origin"] = "the middle of a one metre square lying flat (y up)"
        entry["strengthRange"] = strength
        entry["use"] = ("Optional. Lay one under each piece at rest, about %.3f m above the floor, turned with the piece about y and scaled on x and z to the "
                        "footprint times %.2f. Draw unlit with alpha blending and no depth write: COLOR_0 holds the colour and, in its fourth number, the strength."
                        % (SHADOW["lift"], SHADOW_SCALE))
    else:
        entry["origin"] = "room origin" if group["kind"] == "shell" else "the group's origin in room-art.json"
    if group["kind"] != "card":
        entry["placeAt"] = np.round(group["origin"], 4).tolist()
    return entry


def export_all():
    """Stage 3. One GLB a piece and the manifest."""
    art, layout, tokens = art_of(), read("bodies.json"), read("tokens.json")
    groups = {g["id"]: g for g in groups_of(art, layout)}
    groups["room-shell-standing"] = {**groups["room-shell"], "id": "room-shell-standing"}
    os.makedirs(MODELS, exist_ok=True)
    files = []
    for name, file_name in EXPORTS:
        path = os.path.join(MODELS, file_name)
        if name == "contact-shadow":
            write_shadow_glb(path)
        else:
            export_object(bpy.data.objects[name], path, groups[name]["lying"].T if "lying" in groups[name] else None)
        files.append(measure(path, groups[name]))
    option = PALETTE_OPTION or tokens["provisional"]
    either = [f for f in files if f["id"] != "room-shell-standing"]
    manifest = {
        "units": "metres",
        "axes": "x to the viewer's right, y up, z toward the open front: the app's frame and glTF's",
        "palette": {"option": option, "name": tokens["options"][option - 1]["name"]},
        "colour": "COLOR_0 holds palette colour times baked shade, in linear light. Base colour is white, no texture.",
        "shade": {"up": SHADE_UP, "front": SHADE_FRONT, "side": SHADE_SIDE, "under": SHADE_UNDER,
                  "occlusionStrength": AO_STRENGTH, "occlusionReach": AO_REACH, "topLightStrength": TOP_STRENGTH},
        "files": files,
        "changesFromRoomArt": {
            "note": "Made in art/blender/build_room.py for the models only. room-art.json is unchanged, so boxes drawn from it do not have them.",
            "parts": ART_CHANGES,
            "figure": art["fittings"]["person"]["parts"],
        },
        "restGapsCm": {"fromRoomArt": rest_gaps(read("room-art.json"), layout), "asModelled": rest_gaps(art, layout)},
        "totals": {
            "note": "The two shells are alternatives: one is drawn at a time. The books and the shadow card are optional.",
            "trianglesDrawnAtOnce": sum(f["triangles"] for f in either),
            "trianglesAllFiles": sum(f["triangles"] for f in files),
            "bytesAllFiles": sum(f["bytes"] for f in files),
            "worstOutsideCollisionBoxCm": max(max(f["outsideCollisionBoxCm"]) for f in files if "within1Cm" in f),
            "everyBodyWithin1Cm": all(f["within1Cm"] for f in files if "within1Cm" in f),
        },
    }
    with open(os.path.join(MODELS, "manifest.json"), "w", encoding="utf-8") as handle:
        json.dump(manifest, handle, indent=2)
        handle.write("\n")
    bpy.ops.wm.save_mainfile()
    return manifest


# Check

def check_exports():
    """Stage 4. Reads every GLB back into its own scene, sets the pieces where the data puts them
    and compares each with the object it came from."""
    from mathutils.kdtree import KDTree
    art, layout = art_of(), read("bodies.json")
    groups = {g["id"]: g for g in groups_of(art, layout)}
    groups["room-shell-standing"] = groups["room-shell"]
    old = bpy.data.scenes.get("check")
    if old:
        for obj in list(old.collection.all_objects):
            if obj.name.startswith("check."):
                bpy.data.objects.remove(obj)
        bpy.data.scenes.remove(old)
    scene = bpy.data.scenes.new("check")
    home = bpy.data.collections.get("reimported") or bpy.data.collections.new("reimported")
    scene.collection.children.link(home)
    bpy.context.window.scene = scene
    layer = bpy.context.view_layer
    layer.active_layer_collection = layer.layer_collection.children["reimported"]
    report = {}
    for name, file_name in EXPORTS:
        before = set(bpy.data.objects)
        bpy.ops.import_scene.gltf(filepath=os.path.join(MODELS, file_name), merge_vertices=False)
        new = [o for o in bpy.data.objects if o not in before]
        meshes = [o for o in new if o.type == "MESH"]
        obj = meshes[0]
        turned = max(abs(a) for a in obj.rotation_euler) > 1e-6 or (obj.rotation_mode == "QUATERNION" and abs(obj.rotation_quaternion.w) < 0.999999)
        group = groups[name]
        obj.name = "check." + name
        obj.rotation_mode = "XYZ"
        place(obj, group["origin"], group.get("lying", about("y", group["yaw"])))
        layer.update()
        source = bpy.data.objects[name]

        def corners(o):
            mesh = o.data
            index = np.zeros(len(mesh.loops), np.int32)
            mesh.loops.foreach_get("vertex_index", index)
            points = np.zeros(len(mesh.vertices) * 3)
            mesh.vertices.foreach_get("co", points)
            world = np.array(o.matrix_world)
            points = points.reshape(-1, 3) @ world[:3, :3].T + world[:3, 3]
            layer_name = mesh.color_attributes.default_color_name or (mesh.color_attributes[0].name if len(mesh.color_attributes) else "")
            colour = np.zeros(len(mesh.loops) * 4)
            if layer_name:
                attribute = mesh.color_attributes[layer_name]
                if attribute.domain == "CORNER":
                    attribute.data.foreach_get("color", colour)
                    colour = colour.reshape(-1, 4)
                else:
                    per_point = np.zeros(len(mesh.vertices) * 4)
                    attribute.data.foreach_get("color", per_point)
                    colour = per_point.reshape(-1, 4)[index]
            else:
                colour = colour.reshape(-1, 4)
            return points[index], colour[:, :3], layer_name

        was_points, was_colour, _ = corners(source)
        now_points, now_colour, layer_name = corners(obj)
        tree = KDTree(len(was_points))
        for i, point in enumerate(was_points):
            tree.insert(point, i)
        tree.balance()
        far = tint = 0.0
        for point, colour in zip(now_points, now_colour):
            near = tree.find_range(point, 2e-4)
            if not near:
                far = max(far, tree.find(point)[2])
                continue
            tint = max(tint, min(float(np.abs(was_colour[i] - colour).max()) for _, i, _ in near))
        size_now = np.array(obj.dimensions)
        size_was = np.array(source.dimensions)
        report[name] = {
            "file": file_name,
            "importedWithATurn": bool(turned),
            "sizeDifferenceMm": round(float(np.abs(size_now - size_was).max()) * 1000, 3),
            "farthestCornerFromSourceMm": round(far * 1000, 3),
            "colourAttribute": layer_name,
            "largestColourDifference": round(tint, 4),
            "grey": bool(now_colour.std(axis=0).max() < 0.005) if group["kind"] not in ("strap", "card") else False,
            "ok": bool(not turned and far < 2e-4 and tint < 0.01 and layer_name != ""),
        }
        if group["kind"] == "card":
            attribute = obj.data.color_attributes[layer_name]
            values = np.zeros(len(attribute.data) * 4)
            attribute.data.foreach_get("color", values)
            strength = values.reshape(-1, 4)[:, 3]
            report[name]["strengthRange"] = [round(float(strength.min()), 3), round(float(strength.max()), 3)]
            report[name]["ok"] = bool(report[name]["ok"] and strength.min() < 0.01 and strength.max() > 0.2)
        for extra in new:
            if extra is not obj:
                bpy.data.objects.remove(extra)
    # The second shell is an alternative; the books and the card belong to the fallen room.
    for name in ("room-shell", "books-spilled", "contact-shadow"):
        bpy.data.objects["check." + name].hide_render = True
        bpy.data.objects["check." + name].hide_viewport = True
    still_settings(scene)
    if not bpy.data.objects.get("tabletop"):
        tabletop(bpy.data.scenes["room"])
    view = TABLE_VIEW
    camera(scene, "table-view", orbit(view["target"], view["azimuth"], view["elevation"], view["distance"]), view["target"], view["fov"])
    room = bpy.data.scenes["room"]
    show(room, "standing")
    report["still"] = os.path.relpath(render_to(scene, "check-reimported.png"), os.path.dirname(ART))
    bpy.context.window.scene = room
    with open(os.path.join(MODELS, "reimport-check.json"), "w", encoding="utf-8") as handle:
        json.dump(report, handle, indent=2)
        handle.write("\n")
    bpy.ops.wm.save_mainfile()
    return report


# Background

BACKGROUND = {
    # Blender metres, z up. The viewer sits at the origin looking along +y; the middle of the panorama.
    "eye": (0.0, 0.0, 1.25),
    "room": ((-3.4, -2.8, 0.0), (3.8, 3.6, 2.8)),
    "window": ((-1.5, 0.95), (0.9, 2.35)),
    "table": ((-1.5, 0.45, 0.70), (1.5, 1.75, 0.74)),
    "daylight": 60.0, "tilt": 30.0, "fill": 60.0, "sky": 1.0, "samples": 48,
    # A low sun through the window: a soft patch of daylight on the floor and far wall, left of the middle.
    "sun": 2.2, "sunDirection": (0.55, 0.75, -0.36), "sunAngle": 9.0,
    "plant": (2.75, 3.1),
}


def boarded(mat, long, wide, joint, grain, stagger=0.37, shift=0.0):
    """Adds boards to a plain material: a thin darker joint between them, a small step in value
    from board to board and a faint grain along them. Made by nodes; no picture is used."""
    tree = mat.node_tree
    shader = [n for n in tree.nodes if n.type == "BSDF_PRINCIPLED"][0]
    base = np.array(shader.inputs["Base Color"].default_value[:3])
    coords = tree.nodes.new("ShaderNodeTexCoord")
    brick = tree.nodes.new("ShaderNodeTexBrick")
    brick.offset, brick.squash = stagger, 1.0
    brick.inputs["Color1"].default_value = (*base, 1.0)
    brick.inputs["Color2"].default_value = (*(base * 0.94), 1.0)
    brick.inputs["Mortar"].default_value = (*(base * joint), 1.0)
    brick.inputs["Scale"].default_value = 1.0
    brick.inputs["Mortar Size"].default_value = 0.004
    brick.inputs["Mortar Smooth"].default_value = 0.0
    brick.inputs["Bias"].default_value = 0.0
    brick.inputs["Brick Width"].default_value = long
    brick.inputs["Row Height"].default_value = wide
    stretch = tree.nodes.new("ShaderNodeMapping")
    stretch.inputs["Scale"].default_value = (1.2, 55.0, 55.0)
    noise = tree.nodes.new("ShaderNodeTexNoise")
    noise.inputs["Scale"].default_value = 1.0
    noise.inputs["Detail"].default_value = 3.0
    level = tree.nodes.new("ShaderNodeMapRange")
    level.inputs["From Min"].default_value, level.inputs["From Max"].default_value = 0.3, 0.7
    level.inputs["To Min"].default_value, level.inputs["To Max"].default_value = 1.0 - grain, 1.0
    times = tree.nodes.new("ShaderNodeVectorMath")
    times.operation = "SCALE"
    moved = tree.nodes.new("ShaderNodeMapping")
    moved.inputs["Location"].default_value = (shift, 0.0, 0.0)
    tree.links.new(coords.outputs["Object"], moved.inputs["Vector"])
    tree.links.new(moved.outputs["Vector"], brick.inputs["Vector"])
    tree.links.new(coords.outputs["Object"], stretch.inputs["Vector"])
    tree.links.new(stretch.outputs["Vector"], noise.inputs["Vector"])
    tree.links.new(noise.outputs[0], level.inputs["Value"])
    tree.links.new(brick.outputs["Color"], times.inputs[0])
    tree.links.new(level.outputs[0], times.inputs["Scale"])
    tree.links.new(times.outputs["Vector"], shader.inputs["Base Color"])
    return mat


def plant(home, at, pot_mat, leaf_mat):
    """A plain plant in a pot, from cones: a tapered pot and a fan of upright blades."""
    import bmesh
    x, y = at
    for name, mat, pieces in (
        ("background-pot", pot_mat, [(0.15, 0.2, 0.36, (0.0, 0.0, 0.18), 0.0, 0.0, 1.0)]),
        ("background-plant", leaf_mat, [
            (0.05, 0.0, 0.5 + 0.09 * (k % 3), (0.0, 0.0, 0.34), 10.0 + 7.0 * (k % 4), k * 51.0, 0.32) for k in range(9)
        ]),
    ):
        bm = bmesh.new()
        for wide, narrow, tall, foot, lean, around, flat in pieces:
            made = bmesh.ops.create_cone(bm, cap_ends=True, cap_tris=False, segments=20, radius1=wide, radius2=narrow, depth=tall)
            turn = (Matrix.Translation((x + foot[0], y + foot[1], foot[2])) @ Matrix.Rotation(math.radians(around), 4, "Z")
                    @ Matrix.Rotation(math.radians(lean), 4, "Y") @ Matrix.Translation((0.0, 0.0, tall / 2 if lean else 0.0))
                    @ Matrix.Diagonal((1.0, flat, 1.0, 1.0)))
            bmesh.ops.transform(bm, matrix=turn, verts=made["verts"])
        mesh = bpy.data.meshes.new(name)
        bm.to_mesh(mesh)
        bm.free()
        mesh.materials.append(mat)
        home.objects.link(bpy.data.objects.new(name, mesh))


def lit_material(name, colour, glow=0.0):
    mat = bpy.data.materials.get(name) or bpy.data.materials.new(name)
    mat.use_nodes = True
    tree = mat.node_tree
    tree.nodes.clear()
    out = tree.nodes.new("ShaderNodeOutputMaterial")
    value = (*linear_of(srgb_of(colour)), 1.0)
    if glow:
        shader = tree.nodes.new("ShaderNodeEmission")
        shader.inputs["Color"].default_value = value
        shader.inputs["Strength"].default_value = glow
        tree.links.new(shader.outputs["Emission"], out.inputs["Surface"])
    else:
        shader = tree.nodes.new("ShaderNodeBsdfPrincipled")
        shader.inputs["Base Color"].default_value = value
        shader.inputs["Roughness"].default_value = 0.9
        shader.inputs["Metallic"].default_value = 0.0
        tree.links.new(shader.outputs["BSDF"], out.inputs["Surface"])
    return mat


def slab(home, name, low, high, mat):
    """A plain box between two corners, in Blender's own frame."""
    (x0, y0, z0), (x1, y1, z1) = low, high
    points = [(x, y, z) for x in (x0, x1) for y in (y0, y1) for z in (z0, z1)]
    faces = [(0, 1, 3, 2), (4, 6, 7, 5), (0, 4, 5, 1), (2, 3, 7, 6), (0, 2, 6, 4), (1, 5, 7, 3)]
    mesh = bpy.data.meshes.new(name)
    mesh.from_pydata(points, [], faces)
    mesh.materials.append(mat)
    obj = bpy.data.objects.new(name, mesh)
    home.objects.link(obj)
    return obj


def build_background(samples=None, scale=1.0):
    """Stage 6. A plain, calm room for the model's table to stand in, in its own scene and
    collection, so none of it can reach a GLB. Colours are palette colours under one soft daylight."""
    palette = palette_of(read("tokens.json"))
    spec = BACKGROUND
    old = bpy.data.scenes.get("background")
    if old:
        for obj in list(old.collection.all_objects):
            bpy.data.objects.remove(obj)
        bpy.data.scenes.remove(old)
    for stale in [c for c in bpy.data.collections if c.name == "background"]:
        bpy.data.collections.remove(stale)
    scene = bpy.data.scenes.new("background")
    home = bpy.data.collections.new("background")
    scene.collection.children.link(home)
    wall = lit_material("background-wall", palette["plaster"])
    floor = boarded(lit_material("background-floor", palette["floor"]), 1.9, 0.16, 0.86, 0.05)
    # The worktop's boards run its whole length, so no end joint crosses the middle.
    top = boarded(lit_material("background-table", palette["table"]), 8.0, 0.325, 0.84, 0.06, 0.0, 4.0)
    trim = lit_material("background-trim", palette["paper"])
    sky = lit_material("background-sky", palette["paper"], spec["sky"])
    (x0, y0, z0), (x1, y1, z1) = spec["room"]
    (wy0, wz0), (wy1, wz1) = spec["window"]
    t = 0.2
    slab(home, "background-floor", (x0 - t, y0 - t, z0 - t), (x1 + t, y1 + t, z0), floor)
    slab(home, "background-ceiling", (x0 - t, y0 - t, z1), (x1 + t, y1 + t, z1 + t), trim)
    slab(home, "background-wall-far", (x0 - t, y1, z0), (x1 + t, y1 + t, z1), wall)
    slab(home, "background-wall-behind", (x0 - t, y0 - t, z0), (x1 + t, y0, z1), wall)
    slab(home, "background-wall-right", (x1, y0, z0), (x1 + t, y1, z1), wall)
    slab(home, "background-wall-left-low", (x0 - t, y0, z0), (x0, y1, wz0), wall)
    slab(home, "background-wall-left-high", (x0 - t, y0, wz1), (x0, y1, z1), wall)
    slab(home, "background-wall-left-near", (x0 - t, y0, wz0), (x0, wy0, wz1), wall)
    slab(home, "background-wall-left-far", (x0 - t, wy1, wz0), (x0, y1, wz1), wall)
    slab(home, "background-sill", (x0 - t - 0.02, wy0 - 0.04, wz0 - 0.04), (x0 + 0.06, wy1 + 0.04, wz0), trim)
    slab(home, "background-daylight", (x0 - 0.62, wy0 - 1.2, wz0 - 0.9), (x0 - 0.6, wy1 + 1.2, wz1 + 0.9), sky).visible_shadow = False
    plant(home, spec["plant"], lit_material("background-pot", palette["board"]), lit_material("background-leaf", palette["cloth"]))
    sun = bpy.data.objects.new("background-sun", bpy.data.lights.new("background-sun", "SUN"))
    sun.data.energy, sun.data.angle = spec["sun"], math.radians(spec["sunAngle"])
    sun.rotation_euler = (-Vector(spec["sunDirection"])).to_track_quat("Z", "Y").to_euler()
    home.objects.link(sun)
    for name, low, high in (("far", (x0, y1 - 0.015, z0), (x1, y1, 0.09)), ("behind", (x0, y0, z0), (x1, y0 + 0.015, 0.09)),
                            ("right", (x1 - 0.015, y0, z0), (x1, y1, 0.09)), ("left", (x0, y0, z0), (x0 + 0.015, y1, 0.09))):
        slab(home, "background-skirting-" + name, low, high, trim)
    (tx0, ty0, tz0), (tx1, ty1, tz1) = spec["table"]
    slab(home, "background-table-top", (tx0, ty0, tz0), (tx1, ty1, tz1), top)
    slab(home, "background-table-end-left", (tx0 + 0.08, ty0 + 0.1, 0.0), (tx0 + 0.12, ty1 - 0.1, tz0), top)
    slab(home, "background-table-end-right", (tx1 - 0.12, ty0 + 0.1, 0.0), (tx1 - 0.08, ty1 - 0.1, tz0), top)

    def lamp(name, place, turn, size, power):
        data = bpy.data.lights.new(name, "AREA")
        data.shape, data.size, data.size_y, data.energy = "RECTANGLE", size[0], size[1], power
        obj = bpy.data.objects.new(name, data)
        obj.location, obj.rotation_euler = place, turn
        home.objects.link(obj)

    lamp("background-daylight-lamp", (x0 - 0.05, (wy0 + wy1) / 2, (wz0 + wz1) / 2), (0.0, math.radians(spec["tilt"] - 90.0), 0.0), (wz1 - wz0, wy1 - wy0), spec["daylight"])
    lamp("background-fill-lamp", ((x0 + x1) / 2, (y0 + y1) / 2, z1 - 0.05), (0.0, 0.0, 0.0), (x1 - x0 - 1, y1 - y0 - 1), spec["fill"])

    def eye(name, place, aim=None, fov=None):
        data = bpy.data.cameras.new(name)
        obj = bpy.data.objects.new(name, data)
        home.objects.link(obj)
        data.clip_start, data.clip_end = 0.05, 100.0
        if aim is None:
            data.type = "PANO"
            try:
                data.panorama_type = "EQUIRECTANGULAR"
            except (AttributeError, TypeError):
                data.cycles.panorama_type = "EQUIRECTANGULAR"
            obj.location, obj.rotation_euler = place, (math.radians(90), 0.0, 0.0)
        else:
            forward = np.array(aim, float) - np.array(place, float)
            forward /= np.linalg.norm(forward)
            right = np.cross(forward, [0.0, 0.0, 1.0])
            right /= np.linalg.norm(right)
            matrix = Matrix(np.stack([right, np.cross(right, forward), -forward], axis=1).tolist()).to_4x4()
            matrix.translation = Vector(place)
            obj.matrix_world = matrix
            data.sensor_fit, data.angle_y = "VERTICAL", math.radians(fov)
        return obj

    pano = eye("background-panorama-camera", spec["eye"])
    card = eye("background-card-camera", (0.3, -1.0, 1.32), (0.55, y1, 0.98), 36.0)
    world = bpy.data.worlds.get("background-dark") or bpy.data.worlds.new("background-dark")
    world.use_nodes = True
    world.node_tree.nodes["Background"].inputs["Color"].default_value = (0.0, 0.0, 0.0, 1.0)
    scene.world = world
    render = scene.render
    render.engine = "CYCLES"
    scene.cycles.samples = samples or spec["samples"]
    scene.cycles.use_denoising = True
    scene.cycles.max_bounces = 8
    render.image_settings.file_format = "PNG"
    render.image_settings.color_mode = "RGB"
    render.resolution_percentage = 100
    scene.view_settings.view_transform = "Standard"
    scene.view_settings.look = "None"
    scene.view_settings.exposure, scene.view_settings.gamma = 0.0, 1.0
    os.makedirs(PREVIEW, exist_ok=True)
    files = []
    for cam, name, size in ((pano, "background-panorama.png", (4096, 2048)), (card, "background-card-16x9.png", (1920, 1080))):
        scene.camera = cam
        render.resolution_x, render.resolution_y = round(size[0] * scale), round(size[1] * scale)
        render.filepath = os.path.join(PREVIEW, name)
        bpy.ops.render.render(write_still=True, scene=scene.name)
        files.append(render.filepath)
    bpy.ops.wm.save_mainfile()
    return files


def run_all():
    """Every stage in order, from an empty file."""
    report = {"build": build_room(), "bake": bake(), "export": export_all()["totals"]}
    report["check"] = {name: entry["ok"] for name, entry in check_exports().items() if isinstance(entry, dict)}
    report["stills"] = render_all()
    report["background"] = build_background()
    bpy.context.window.scene = bpy.data.scenes["room"]
    bpy.ops.wm.save_mainfile()
    return report


if __name__ == "__main__":
    run_all()
