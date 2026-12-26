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
   ns["render_all"]()        # 5 stills and the figure readability sheet
   ns["build_background"]()  # 6 background room, scene "background"
   ```

   Later stages need the earlier ones. After a change to the art data, run them all.

The settings a person may want to change are constants at the top of the script: `PALETTE_OPTION`
(which option of `tokens.json` to bake; empty takes the provisional one), the four `SHADE_` shares,
`AO_STRENGTH`, `CELL` (lattice size, which sets the triangle count), `TABLE_VIEW`, `INSIDE_VIEW`,
`BACKGROUND`, and the three blocks described next: `ART_CHANGES`, `BOOKS` and `SHADOW`.

## Changes from room-art.json

The script does not edit `art/room-art.json`. It changes a few parts for the models only, so boxes
drawn straight from the data do not have them. The exact values are in `ART_CHANGES` and
`figure_parts()` in the script and are copied into `art/models/manifest.json` under
`changesFromRoomArt`, ready to move into the data.

- Bed: the blanket, its two stripes and the footboard rise to the top of the bed's collision box.
  In the fallen pose the cupboard's box rests on the bed's box, and the drawn bedding was up to
  1.2 cm (blanket) and 7.1 cm (footboard) short of it; now 0.2 cm and 0. The mattress itself is
  9.4 cm below the box top, as before, and is covered by the blanket there.
- Lamp: the upper part of the shade fills the top of the lamp's box and the finial is left out. The
  leaning lamp's box touches the left wall; the drawn shade was 3.9 cm short of it, now 0.2 cm.
- Shelf: no change. It lies flat on the floor, box and drawing alike.
- Figure: rebuilt on the same floor point and inside the same touch box. A ball for the head in
  `face`, a neck, hands in `paper` clasped over the back of the head, elbows apart, body in `edge`,
  arms and thighs in `cloth`, shins in `seam`, feet in `ink`. The legs are the data's own parts.

`manifest.json` holds the gaps before and after under `restGapsCm`. Every body's origin, collision
size and reach outside its box are as before (worst 0.7 cm, the cupboard's door pulls). What still
makes the cupboard look as if it hangs is the pose: 68 cm of it reaches past the foot of the bed.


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
- `books-spilled.glb` knows its own three books and the floor they lie on.

The material in every GLB is white base colour, roughness 1, metallic 0, no emission, no texture:
draw it unlit as vertex colour, or lit with a plain white material.

## Numbers

| File | Triangles | Vertices | Bytes |
| --- | ---: | ---: | ---: |
| shelf.glb | 5,552 | 6,604 | 272,168 |
| cupboard.glb | 5,676 | 6,448 | 267,304 |
| lamp.glb | 1,674 | 2,478 | 100,360 |
| bed.glb | 6,060 | 6,216 | 261,228 |
| desk.glb | 3,022 | 3,900 | 159,616 |
| figure.glb | 2,042 | 3,794 | 149,952 |
| room-shell.glb | 16,886 | 14,182 | 613,000 |
| room-shell-standing.glb | 16,886 | 14,182 | 613,016 |
| shelf-strap.glb | 100 | 200 | 8,912 |
| cupboard-strap.glb | 88 | 176 | 7,980 |
| books-spilled.glb | 324 | 648 | 26,392 |
| contact-shadow.glb | 200 | 121 | 7,112 |

`manifest.json` has the figures of the last build; the table above is from round two.
All files: 58,510 triangles, 2,487,040 bytes (2.49 MB). Drawn at once (one shell, one shadow card):
41,624 triangles. Worst reach outside a collision box: 0.7 cm. The re-import check
(`art/models/reimport-check.json`) found every file the right way up, the right size to the
millimetre and coloured, and the shadow card's strength running from 0 to 0.34.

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
7. Optional, spilled books: `books-spilled.glb` is three loose books with no collision. Its origin
   is the middle of the shelf's top front edge and its axes are the shelf's own, so place it at the
   shelf's pose moved by (-0.16, 0.9, 0) in the shelf's frame (`anchorInShelf` in the manifest).
   Draw it only once the shelf has come to rest on its front; standing, or resting any other way,
   the books would float. They lie beside the shelf's open side.
8. Optional, contact shadow: `contact-shadow.glb` is one flat square, one metre a side, lying in
   the floor plane with its origin in the middle. `COLOR_0` has four numbers: the `ink` colour and
   a strength that is 0.34 inside the middle 80 percent of each side and fades to 0 at the edge.
   Lay one under each body at rest: centred under the body, turned with it about y, scaled on x and
   z to the body's footprint times 1.25, about 1.2 cm above the floor (above the floor markings;
   give each card a slightly different height so two never fight). Draw it unlit with alpha
   blending and no depth write, after the floor and markings. For a body that rests above the floor
   (the cupboard on the bed) halve the strength with the material's alpha. The fallen stills here
   use it this way. Without it the app looks as it does now.

## Colour

Green (`tape`) is only on floor markings and straps. In the stills the straps are hidden (no fixes
fitted) except in `check-reimported.png`, which shows every exported file at once. Before the
shake the data draws the outline of all three zones in tape; after it only the protected place
under the desk stays green and the blocked zones turn to ink with paper stripes. The backdrop has
no green: the plant is in `cloth`.

## Stills

- `table-view.png`, `table-view-fallen.png`: the table camera, standing and after the shake with no
  fixes (books and shadow cards shown).
- `under-the-desk.png`: from the figure's eye point toward the door. `under-the-desk-fallen.png`:
  low between the two legs at the desk's right end, the underside overhead, the door, the fallen
  shelf and its books beyond. From further left under the desk the bed hides the shelf.
- `figure-readability.png`: top row the figure as the data has it, bottom row the rebuilt one;
  left the still (a frame 0.70 m tall, under the desk, from the table camera), then the same
  picture at 96 and at 48 pixels tall, enlarged, with the true size inset. A 1080p table view shows
  that frame 182 pixels tall.
- `turntable-sheet.png`: shelf, cupboard, lamp, bed, desk, figure, each from four sides.
- `side-by-side.png`, `side-by-side-fallen.png`: beside emulator still 12.

## Background

Scene `background`, collection `background`, never part of an export. A plain room in palette
colours (walls `plaster`, floor boards in `floor`, ceiling and trim `paper`, a wide boarded worktop
in `table`), with daylight from one window on the left, a soft patch of sun on the floor and far
wall left of the middle, and one plant in a pot (`cloth`, `board`) by the far right corner. Board
joints and grain are made by nodes at low contrast; no picture is used. `art/preview/blender/background-panorama.png` is an
equirectangular image, 4096 x 2048, taken from a seated eye 1.25 m up; the middle of the image looks
across the worktop. `background-card-16x9.png` is the same room as an empty card.

## Round 2, unfinished

Status of the six items when the round closed. Every GLB on disk is from one build and matches
`manifest.json`, `reimport-check.json` and the saved .blend.

1. Cupboard looks suspended: done for the picture (bedding and footboard now meet the collision
   top, gaps in `restGapsCm`). Partly done for the look: 68 cm of the cupboard still reaches past
   the foot of the bed with air under it. That is the physics pose and was left alone.
2. Figure: done. `figure-readability.png` shows old and new at 96 and 48 pixels. The lighter body
   is mostly hidden behind the head and arms from the table camera, and the neck gap does not show
   from the front.
3. Spilled books: done (`books-spilled.glb`, shown in the fallen stills).
4. Contact shadow: done (`contact-shadow.glb`, notes for the app above).
5. Backdrop: done (sun patch, boards, plant, no green on the floor). The board joints and grain are
   faint, and the sun patch on the far wall is small.
6. Colour check: done, see Colour above. No colour was added.

Not done: `art/room-art.json` was not edited, so boxes the app draws from the data lack the bed,
lamp and figure changes until it loads the GLBs or the values in `changesFromRoomArt` are moved
into the data. `side-by-side.png` and `side-by-side-fallen.png` still compare against emulator
still 12 from before round two.
