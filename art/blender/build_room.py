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
CELL = {"shell": 0.14, "body": 0.10, "figure": 0.14, "strap": 1.0, "marking": 1.0}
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


def box_of(part, board_edges, board_bevel, origin=(0, 0, 0), yaw=0.0):
    size = np.array(part["size"], float)
    bevel = part.get("bevel")
    if bevel is None:
        bevel = min(board_bevel, float(size.min()) * 0.2) if board_edges else 0.0
    if bevel < MIN_BEVEL:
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
    return [(group["origin"] + turn @ b["centre"], turn @ b["rot"], b["size"] / 2, b["id"]) for b in group["boxes"]]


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
        if box["flat"] or box["bevel"] == 0:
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
    colour = tree.nodes.new("ShaderNodeVertexColor")
    tree.links.new(colour.outputs["Color"], glow.inputs["Color"])
    tree.links.new(glow.outputs["Emission"], out.inputs["Surface"])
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


def build_room():
    """Stage 1. Every box as its own mesh, joined into one object a group."""
    art, layout, palette = read("room-art.json"), read("bodies.json"), palette_of(read("tokens.json"))
    scene = clear_file()
    mat = material_for_export()
    shell = collection(scene, "shell")
    report = {}
    groups = groups_of(art, layout)
    furniture = [b for g in groups if g["kind"] == "body" for b in in_room(g)]
    for group in groups:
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
    for name in STRAPS.values():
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
    art, layout = read("room-art.json"), read("bodies.json")
    groups = {g["id"]: g for g in groups_of(art, layout)}
    shell = in_room(groups["room-shell"])
    desk = in_room(groups["desk"])
    bodies = [b for g in groups.values() if g["kind"] == "body" for b in in_room(g)]
    report = {}
    for name, group in groups.items():
        obj = bpy.data.objects[name]
        if group["kind"] in ("strap", "marking"):
            # Tape and its bolts keep their clean colour: only the way a face looks shades them.
            report[name] = bake_object(obj, group)
        elif name == "desk":
            # The desk is fixed to the floor, so the room may shade it.
            report[name] = bake_object(obj, group, desk + shell)
        elif group["kind"] in ("body", "figure"):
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
    scene.eevee.taa_render_samples = 32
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
    art, layout, palette = read("room-art.json"), read("bodies.json"), palette_of(read("tokens.json"))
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


def show(scene, state, only=None):
    """Chooses what a still shows: "standing", "fallen", "inside" or "inside-fallen"."""
    fallen = state.endswith("fallen")
    seen = {"desk", "bed", "tabletop"}
    seen |= {n + "-fallen" for n in FALLEN} if fallen else set(FALLEN)
    seen |= {"room-shell", "markings-settled"} if fallen else {"room-shell-standing", "markings-standing"}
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
    eye = np.array(layout["personFloorPosition"]) + np.array(layout["figureEyeOffset"])
    camera(scene, "under-the-desk", eye, layout["lifeSizeAim"], 48.0)
    return render_to(scene, "under-the-desk-fallen.png" if fallen else "under-the-desk.png")


def render_turntable():
    """Each piece alone from four sides, on one sheet: a column a piece, a row a side."""
    art, layout, palette = read("room-art.json"), read("bodies.json"), palette_of(read("tokens.json"))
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
    files = [render_table(), render_table(True), render_inside(), render_inside(True), render_turntable(), side_by_side(), side_by_side(True)]
    show(bpy.data.scenes["room"], "standing")
    bpy.ops.wm.save_mainfile()
    return files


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
]


def export_object(obj, path):
    """One object as a GLB with its own origin at the file's origin and no turn."""
    scene = bpy.data.scenes["room"]
    bpy.context.window.scene = scene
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
                colours.append(accessor_of(doc, blob, primitive["attributes"]["COLOR_0"])[:, :3])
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
            "textures": len(doc.get("textures", [])),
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
    else:
        entry["origin"] = "room origin" if group["kind"] == "shell" else "the group's origin in room-art.json"
    entry["placeAt"] = np.round(group["origin"], 4).tolist()
    return entry


def export_all():
    """Stage 3. One GLB a piece and the manifest."""
    art, layout, tokens = read("room-art.json"), read("bodies.json"), read("tokens.json")
    groups = {g["id"]: g for g in groups_of(art, layout)}
    groups["room-shell-standing"] = {**groups["room-shell"], "id": "room-shell-standing"}
    os.makedirs(MODELS, exist_ok=True)
    files = []
    for name, file_name in EXPORTS:
        path = os.path.join(MODELS, file_name)
        export_object(bpy.data.objects[name], path)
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
        "totals": {
            "note": "The two shells are alternatives: one is drawn at a time.",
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
    art, layout = read("room-art.json"), read("bodies.json")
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
        place(obj, group["origin"], about("y", group["yaw"]))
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
            "grey": bool(now_colour.std(axis=0).max() < 0.005) if name not in STRAPS.values() else False,
            "ok": bool(not turned and far < 2e-4 and tint < 0.01 and layer_name != ""),
        }
        for extra in new:
            if extra is not obj:
                bpy.data.objects.remove(extra)
    bpy.data.objects["check.room-shell"].hide_render = True
    bpy.data.objects["check.room-shell"].hide_viewport = True
    still_settings(scene)
    if not bpy.data.objects.get("tabletop"):
        tabletop(bpy.data.scenes["room"])
    view = TABLE_VIEW
    camera(scene, "table-view", orbit(view["target"], view["azimuth"], view["elevation"], view["distance"]), view["target"], view["fov"])
    room = bpy.data.scenes["room"]
    show(room, "standing")
    report["still"] = render_to(scene, "check-reimported.png")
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
}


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
    floor = lit_material("background-floor", palette["face"])
    top = lit_material("background-table", palette["table"])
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
    slab(home, "background-daylight", (x0 - 0.62, wy0 - 1.2, wz0 - 0.9), (x0 - 0.6, wy1 + 1.2, wz1 + 0.9), sky)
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
