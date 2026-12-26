# Blender build of the room

`build_room.py` makes everything here from `art/room-art.json`, `art/tokens.json` and
`art/bodies.json`: the room in Blender, its baked shading, the GLB files in `art/models/`, the
stills in `art/preview/blender/` and a plain background room. Nothing is downloaded and no add-on is
needed beyond the glTF exporter that ships with Blender. Blender 5.2.2 was used.

## Rebuild

1. Open `art/blender/shake-the-house.blend` in Blender (or a new empty file; the script empties the
   file it runs in, so never run it in another project's file).
2. In the Scripting tab's Python console, run:

   ```python
   import runpy
   runpy.run_path("/full/path/to/shake-the-house/art/blender/build_room.py", run_name="__main__")
   ```

   That runs every stage in order and saves `shake-the-house.blend`. It takes about ten seconds for
   the room, bake, export, check and stills, and about two and a half minutes more for the
   background (Cycles on the processor).
3. To run one stage, load the script without running it and call the stage:

   ```python
   ns = runpy.run_path(path, run_name="stages")
   ns["build_room"]()        # 1 the room from the data, one collection per body
   ns["bake"]()              # 2 shading into vertex colours
   ns["export_all"]()        # 3 GLB files and art/models/manifest.json
   ns["check_exports"]()     # 4 re-import into the scene "check", art/models/reimport-check.json
   ns["render_all"]()        # 5 stills
   ns["build_background"]()  # 6 background room, scene "background"
   ```

   Later stages need the earlier ones. After a change to the art data, run them all.

The settings a person may want to change are constants at the top of the script: `PALETTE_OPTION`
(which option of `tokens.json` to bake; empty takes the provisional one), the four `SHADE_` shares,
`AO_STRENGTH`, `CELL` (lattice size, which sets the triangle count), `TABLE_VIEW` and `BACKGROUND`.

## Axes and origins

- The app and glTF share one frame: x to the viewer's right, y up, z toward the open front, metres.
- Blender is z up. A point (x, y, z) of the app is built at (x, -z, y) in Blender: a quarter turn
  about x, no mirror. The exporter's "+Y up" option undoes that turn, so each GLB holds the app's own
  numbers and its node has no translation, rotation or scale.
- Part rotations in the data are applied z first, then y, then x, as the app does.
- Each moving body (`shelf`, `cupboard`, `lamp`, `bed`, `desk`) has its origin at the centre of its
  collision box from `art/bodies.json`. No part reaches more than 0.7 cm outside its box (the
  cupboard's door pulls, on x); the per-axis figures are in `art/models/manifest.json`.
- `figure.glb` has its origin at the floor point under the figure (`fittings.person.origin`), with
  no turn baked in: the app places it at `personFloorPosition` and applies its own turn about y. The
  touch box centre (0, 0.31, -0.05) is recorded in the manifest.
- `room-shell.glb`, `room-shell-standing.glb`, `shelf-strap.glb` and `cupboard-strap.glb` are in
  room coordinates, origin at the room's origin.

## What is baked

Vertex colours only, no image and no texture coordinates. Each face corner carries
palette colour x share in the attribute `COLOR_0` (linear light, as glTF asks), where the share is:

- a share by the way the face looks, in the frame of its own piece: up 1.00, front and back 0.90,
  sides 0.85, underside 0.70;
- contact darkening (ambient occlusion by ray casting, reach 0.45 m, up to 62% taken away), so
  furniture meets the floor and wall, the inside of the shelf is darker and so is under the desk;
- a soft shadow from light above and a little to the front, up to 30% taken away.

Top faces of boards keep exactly the token colour (share 1.00); side faces average 0.74 to 0.81.
Vertex colours were enough because the boxes are cut into a lattice (cells of 10 to 14 cm, with extra
lines where furniture touches the floor and walls), so no atlas was needed.

What each file's shading knows about:

- A moving body knows only its own parts and the floor under it, so its shading stays right when it
  falls or is moved.
- `desk.glb` (anchored) also knows the room.
- `room-shell.glb` knows the walls, floor and the desk only. It is right in every state.
- `room-shell-standing.glb` also has the contact shade of the shelf, cupboard, lamp and bed where
  they stand. It is right only while they stand there: swap to `room-shell.glb` when the shake
  starts or the bed is moved.
- Straps and floor markings take the direction share only, so the tape stays clean.

The material in every GLB is white base colour, roughness 1, metallic 0, no emission, no texture:
draw it unlit as vertex colour, or lit with a plain white material.

## Numbers

| File | Triangles | Vertices | Bytes |
| --- | ---: | ---: | ---: |
| shelf.glb | 5,552 | 6,604 | 272,168 |
| cupboard.glb | 5,676 | 6,448 | 267,304 |
| lamp.glb | 1,782 | 2,694 | 108,784 |
| bed.glb | 6,076 | 6,237 | 262,080 |
| desk.glb | 3,022 | 3,900 | 159,616 |
| figure.glb | 1,704 | 3,216 | 127,120 |
| room-shell.glb | 16,886 | 14,182 | 613,000 |
| room-shell-standing.glb | 16,886 | 14,182 | 613,016 |
| shelf-strap.glb | 100 | 200 | 8,912 |
| cupboard-strap.glb | 88 | 176 | 7,980 |

All files: 57,772 triangles, 2,439,980 bytes (2.44 MB). Drawn at once (one shell): 40,886 triangles.
Worst reach outside a collision box: 0.7 cm. The re-import check found every file the right way up,
the right size to the millimetre and coloured.

## Using the files in the app

1. Load one GLB per body and attach it to that body's holder with no offset: the holder already
   sits at the collision centre. Drop the boxes drawn for that body now.
2. Attach `figure.glb` to the figure's holder at the floor point, with the app's own turn.
3. Draw `room-shell-standing.glb` at the room's origin while the furniture stands, and
   `room-shell.glb` from the start of the shake and after the bed is moved. Using only
   `room-shell.glb` is the simple choice and loses a little contact shade.
4. Straps: `shelf-strap.glb` and `cupboard-strap.glb` are the fitted, resting shape in room
   coordinates. The app redraws the strap run each frame while a body moves, so keep that code for
   the moving part, or show the GLB only while the body is at rest.
5. Floor markings change with the state (settled, occupied, bed moved) and are not exported: keep
   drawing them from `art/room-art.json` as now.
6. The app multiplies vertex colour in linear light already, which matches `COLOR_0`. Do not shade
   the faces by direction again in code, or the sides are darkened twice.

## Background

Scene `background`, collection `background`, never part of an export. A plain room in palette
colours (walls `plaster`, floor `face`, ceiling and trim `paper`, a wide worktop in `table`), with
daylight from one window on the left. `art/preview/blender/background-panorama.png` is an
equirectangular image, 4096 x 2048, taken from a seated eye 1.25 m up; the middle of the image looks
across the worktop. `background-card-16x9.png` is the same room as an empty card.
