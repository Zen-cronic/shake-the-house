# Shake the house

A small flat sits in front of you like a doll's house. You take hold of it and that starts an earthquake: strong shaking for seven seconds. The shelf tips, the cupboard comes down on the bed. Touch the figure under the desk and you are under that desk at life size. Go back out, strap the shelf, strap the cupboard, move the bed, and run the same shake again to see what changed.

It is a native Kotlin app for PICO headsets, built on the PICO Spatial SDK, and it runs in PICO's emulator.

This is a way to look at one room. It is not a safety tool and it does not predict what a real earthquake will do.

## What is in this build

- A box room at one tenth size with a shelf, a tall cupboard, a floor lamp, a bed and a desk. The room, the furniture and the figure are drawn with the models in `art/models`, in the colours of `art/tokens.json`, with a soft shadow under each piece that can move (see "How the room is drawn").
- One stored shake, kept as a list of timed floor positions in `app/src/main/assets/recorded_shake.csv`. It is made from sine waves by `tools/make_recorded_shake.py`. It is not a record of a real earthquake.
- Physics from the SDK's own collision and rigid body components. Ten replays of the same stored shake in the emulator ended the same way each time (see "Repeat test").
- Two views of the same room: on the table, and at life size from under the desk, facing the door.
- Three fixes: strap the shelf, strap the cupboard, move the bed. With all three on, nothing heavy comes down.
- A plain result, before and after the fixes side by side: which heavy items came down where you sleep, where you shelter and in the way out, how many that is, and whether the way out is blocked or clear. A heavy item that falls anywhere else is named in a line of its own, so the count never hides it.
- Comfort controls: a one-line note before the shake says what will happen, Stop ends the shake at once and stands the room up again, and Skip to the result shows the room at rest without playing the shake. There is no sound.

## Build and run in the emulator

You need the PICO CLI with the Spatial SDK and emulator installed, JDK 21 and the Android SDK (API 35).

```bash
export PICO_HOME=$HOME/.pico
export ANDROID_HOME=$HOME/Library/Android/sdk
# 1. Start the emulator (use the name of your own emulator device)
pico-cli emulator start --avd <your-avd-name> --yes

# The emulator's serial is in the first column of `adb devices`, for example emulator-5554.
# Every command below names it, so it still works with other devices attached.
ADB="$PICO_HOME/6.3/emulator/system-images/platform-tools/adb -s emulator-5554"

# 2. Build
./gradlew assembleDebug

# 3. Install and start
$ADB install -r app/build/outputs/apk/debug/app-debug.apk
$ADB shell am start -n com.kaungzinhein.shakethehouse/.platform.LaunchActivity
```

The room appears in front of you with a panel to its right.

- **Start the shake** plays the stored shake. **Stop** ends it at once and stands the room up again.
- **Skip to the result** shows the room as the stored shake leaves it, without playing the shake. It is the same end state a full run gives: kept from an earlier run of the same room, or worked out by a run that goes through every step and is not drawn.
- Dragging a wall or the floor of the model also starts it, once your hand has moved about 5 cm. The hand only starts the shake. What plays is always the same stored shake.
- **Look from under the desk** (or a tap on the figure) puts you under the desk at life size, facing the door. The panel moves with you, so Stop stays in reach. **Return to the table** takes you back.
- **Reset furniture** stands the room up again with the fixes you have chosen.
- **Strap the shelf**, **Strap the cupboard** and **Move the bed** change the room. Shake again and the panel shows the result before and after.

## Tests

```bash
./gradlew testDebugUnitTest
```

130 unit tests cover the geometry, the stored shake format, the room and its fixes, the result rules, the panel's table values, the kept results behind Skip to the result, where the room is placed at life size, the models and the art data. For the models: every piece in each of the eight rooms has a model file on disk that the reader can read, with the triangle count its list gives, inside its collision box to the centimetre and filling it from floor to top; splitting a model by colour changes no colour; the loose books show only while the shelf lies on its front; and a shadow is full under a standing piece, goes as the piece tips, comes back when it lies flat, and is half as strong under the cupboard on the bed. For the art data: every drawn piece of furniture is a tested one, every part stays within 1 cm of its collision box, every colour used is in the palette, every face takes one tested shade, each counted place has one floor marking that takes the right state, and the run of a strap reaches from its fixed wall end to the furniture when the furniture slides, tips or turns. They need no emulator. What the headset draws from these numbers is checked by eye, not by a test.

## How the room is drawn

The look of the room is data, in two layers. `art/models` holds one model for each piece of furniture, one for the figure and one for the room itself (walls, floor, window, door and rug), listed in `art/models/manifest.json`. `art/room-art.json` lists every piece as a handful of plain boxes: each has a size, a place, a named colour, and sometimes a turn or a cut edge. `art/tokens.json` holds the palette. The build reads the three lists and writes them out as Kotlin (`generateRoomArt` in `app/build.gradle.kts`), and packs every model the list names into the app (`packRoomModels`), so a box, a colour or a file name is written down in one place only. Change a file, build, and the room changes. A file the build cannot read, or a model that is missing, stops the build.

What is drawn with a model:

- Each piece of furniture, the figure and the room. A model hangs on the same holder its boxes did, at the middle of the piece's collision box, and follows the piece every frame. `model/Glb.kt` reads the files: places, normals and a colour for every corner, no pictures.
- The colours and the shading come from the file. Each corner holds a palette colour times a share: 1 on a face that looks up, 0.90 to the front, 0.85 to the side, 0.70 underneath, less where two things meet or one stands over the other. The app adds no shade of its own to a model. The engine keeps a corner colour in eight bits, which is too coarse for the dark colours, so each triangle is handed to the darkest palette colour that still covers its three corners and only the share is stored with the corner (`ModelColours` in `model/RoomModels.kt`). What comes out is the colour in the file.
- A soft shadow lies on the floor under every piece that can move, a quarter wider than the piece. It fades as the piece leans and is gone at 15 degrees. It comes back under a piece that has come to rest lying down, and is half as strong under the cupboard when it rests on the bed (`ContactShadow`).
- Three loose books lie beside the shelf once it rests on its front (`SpilledBooks`). They are drawn only. Nothing can bump into them.

What is still drawn from boxes: the straps and the floor markings, which change shape or state while the app runs, and any piece whose model cannot be read.

A debug build keeps the boxes of every piece as well, so the two can be compared in the same frame:

```bash
$ADB shell am broadcast -a com.kaungzinhein.shakethehouse.DEBUG --es cmd draw --es style boxes
$ADB shell am broadcast -a com.kaungzinhein.shakethehouse.DEBUG --es cmd draw --es style models
```

How the boxes work:

- The boxes of a piece of furniture hang on that piece and move with it. Their places are measured from the middle of the piece's collision box.
- Walls, floor, window, door, rug and floor markings belong to the room. On the table they sway with it.
- A strap is drawn only while its fix is on. Its wall plate stays on the wall, its end plate rides on the furniture, and the flat run between them is redrawn every frame as the furniture rocks.
- The floor markings are thin green lines until a shake has come to rest. Then each takes the widths the art data gives for a settled room, a wide band on most sides: green where nothing heavy came to rest, dark with pale stripes where something did. Moving the bed moves its marking with it, where the art data gives two of its sides narrower widths, and adds a green outline under the bed that goes when something heavy lands there.
- All boxes of one colour in one piece are joined into a single mesh, so the room drawn as boxes is about fifty meshes for some two hundred boxes.
- The colours are flat. A material that takes light (`PhysicallyBasedMaterial`) is lit by the place the room stands in, and drew the palette about a quarter darker on walls and far darker under things. The room uses `UnlitMaterial` with tone mapping off instead, so a face that looks up shows its palette colour exactly. The shade of a face of a box is fixed by the way it looks and is stored in the mesh: 1 looking up, 0.90 along the room's depth, 0.72 along its width, 0.66 looking down (`Palette.kt`; the first three are read off the art previews). The shade belongs to the piece, so it does not change when the piece falls over. The `roughness` and `metallic` values in the palette file are not used.
- The system draws in Display P3. A palette colour comes out on the headset as the sRGB colour it names, but a screenshot or recording holds the Display P3 values under an sRGB label, so the green looks greyer in the file than on the device. `tools/sample_colours.py` turns the values back before it compares a capture with the palette, and prints the table used to check the look.

None of this is physics. Each piece still collides as the one box given in `model/RoomLayout.kt`, with the mass and friction it was tested with.

The app draws nothing behind the room: the SDK has no call that puts a picture around the viewer. The emulator has one. `art/preview/blender/background-panorama.png` is a plain room made for it:

```bash
pico-cli emulator config set background art/preview/blender/background-panorama.png
pico-cli emulator config get background     # answers "custom" once the picture is up
pico-cli emulator config reset background   # back to the emulator's own room
```

The first command can end by saying the emulator did not confirm the change in time. The picture was up each time all the same, and the second command says so.

## Repeat test

A debug build listens for a broadcast that replays the stored shake a number of times, each time in a newly built physics world, and writes every piece's final position and rotation to the log.

```bash
$ADB logcat -c
$ADB shell am broadcast -a com.kaungzinhein.shakethehouse.DEBUG --es cmd replay --ei runs 10
# The broadcast returns at once. Ten runs take about two and a half minutes, so wait for the summary.
until $ADB logcat -d -s ShakeTest | grep -q SUMMARY; do sleep 5; done
$ADB logcat -d -s ShakeTest
```

Each run prints one `RUN {...}` line. After the last run a `SUMMARY {...}` line gives the largest difference between any two runs, per piece, in centimetres and degrees, whether every run ended the same way, and how many runs were left out. A run is left out when the engine took more than one step in a frame or a piece could not be read back.

Every run's line ends with a `state_hash`: one short text for the exact end state. Two runs with the same hash ended the same to the last bit.

Options: `--ez strap true`, `--ez cupboard true` and `--ez bed true` apply the fixes, `--ef gain 0.75` plays the shake at another strength. Other commands (`--es cmd ...`): `shake`, `skip`, `fixes` (with the same three options), `stop`, `reset`, `inside`, `table`, and `draw` with `--es style boxes` or `--es style models`.

`skip` prints a `SKIP {...}` line with the hash of the room it shows. While nothing else is running the app works out the result for the room on show with a run that is not drawn, and prints it as a `QUIET {...}` line in the same form as a `RUN` line.

System properties, read when the app starts, change the physics for trials, or what a debug build draws. None is set in normal use.

| Property | What it does |
| --- | --- |
| `debug.shakehouse.hz` | Physics steps a second, default 60 |
| `debug.shakehouse.friction` | Grip between furniture and floor, default 0.4 |
| `debug.shakehouse.wardrobe` | Puts a deeper, loaded wardrobe in the cupboard's place: depth, height and width in metres, mass in kilograms, and the height of its centre of mass as a share of its height, for example `0.6,2.0,0.9,95,0.65` |
| `debug.shakehouse.push` | Plays one steady sideways floor acceleration (m/s²) in place of the stored shake, to check a piece against the simple tipping rule |
| `debug.shakehouse.draw` | `boxes` starts the room drawn as plain boxes. Anything else, or nothing, starts it with its models |

## How the shake is kept repeatable

- Physics runs at life size in a hidden physics world. The model you see copies it at one tenth size. Small bodies never came to rest in the engine, life-size ones do.
- The floor does not move. Each piece is pushed with its mass times the floor's acceleration, the other way, which is the same physics.
- The physics clock takes at most one fixed step for each drawn frame, and the push is looked up by step number. A slow frame slows the scene. It does not change what happens.
- Every run gets a new physics world, built at the same point of a frame whoever asked for it.
- The push is worked out once at the stored shake's own sample rate, so a different physics step length gets the same shake.
- Skip to the result never makes up a room. It shows an end state that a full run of the same steps produced.

## Layout of the code

| Path | What it holds |
| --- | --- |
| `app/src/main/java/com/kaungzinhein/shakethehouse/model` | Plain Kotlin: geometry, the stored shake, the room and its furniture, the result rules, the panel's table values, the placement at life size, the rules that turn the art data into boxes and triangles (`RoomArt.kt`), the reader for the model files (`Glb.kt`), and which model, shadow and loose books go with which piece (`RoomModels.kt`) |
| `app/src/main/java/com/kaungzinhein/shakethehouse/sim` | The physics room and the controller that runs a shake |
| `app/src/main/java/com/kaungzinhein/shakethehouse/view` | The drawn room. `Palette.kt` hands out every colour, read from the palette file, and the shade of each face |
| `art` | What the room looks like: `models` (the model files and their list), `room-art.json` (every box), `tokens.json` (the palette), the scene and script the models are built from, a preview renderer, proposed panel wording and a mark |
| `app/src/main/java/com/kaungzinhein/shakethehouse/content` | The stage, the panel, hand input and the debug trigger. Panel sizes are at the top of `ControlPanel.kt` |
| `tools/make_recorded_shake.py` | Writes the stored shake |
| `tools/sample_colours.py` | Compares the colours in a capture with the palette, at the points listed in `tools/sample-points` |

## Licence

MIT. See `LICENSE`.
