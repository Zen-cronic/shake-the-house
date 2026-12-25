# Shake the house

A small flat sits in front of you like a doll's house. You take hold of it and that starts an earthquake: strong shaking for seven seconds. The shelf tips, the cupboard comes down on the bed. Touch the figure under the desk and you are under that desk at life size. Go back out, strap the shelf, move the bed, and run the same shake again to see what changed.

It is a native Kotlin app for PICO headsets, built on the PICO Spatial SDK, and it runs in PICO's emulator.

This is a way to look at one room. It is not a safety tool and it does not predict what a real earthquake will do.

## What is in this build

- A box room at one tenth size with a shelf, a tall cupboard, a floor lamp, a bed and a desk, all made from simple blocks.
- One stored shake, kept as a list of timed floor positions in `app/src/main/assets/recorded_shake.csv`. It is made from sine waves by `tools/make_recorded_shake.py`. It is not a record of a real earthquake.
- Physics from the SDK's own collision and rigid body components. Ten replays of the same stored shake in the emulator ended the same way each time (see "Repeat test").
- Two views of the same room: on the table, and at life size from under the desk.
- Two fixes: strap the shelf, move the bed.
- A plain result: how many heavy items came down where you sleep, shelter or leave, and whether the way out is blocked or clear, before and after the fixes.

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

- **Start the shake** plays the stored shake. **Stop** ends it at once.
- Dragging a wall or the floor of the model also starts it, once your hand has moved about 5 cm. The hand only starts the shake. What plays is always the same stored shake.
- **Go inside** (or a tap on the figure) puts you under the desk at life size. **Back to the table** returns.
- **Strap the shelf** and **Move the bed** change the room. Shake again and the panel shows the result before and after.

## Tests

```bash
./gradlew testDebugUnitTest
```

38 unit tests cover the geometry, the stored shake format and the result rules. They need no emulator.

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

Options: `--ez strap true` and `--ez bed true` apply the fixes, `--ef gain 0.75` plays the shake at another strength. Other commands (`--es cmd ...`): `shake`, `stop`, `reset`, `inside`, `table`.

Two system properties, read when the app starts, change the physics for robustness checks: `debug.shakehouse.hz` (physics steps a second, default 60) and `debug.shakehouse.friction` (grip between furniture and floor, default 0.4).

## How the shake is kept repeatable

- Physics runs at life size in a hidden physics world. The model you see copies it at one tenth size. Small bodies never came to rest in the engine, life-size ones do.
- The floor does not move. Each piece is pushed with its mass times the floor's acceleration, the other way, which is the same physics.
- The physics clock takes at most one fixed step for each drawn frame, and the push is looked up by step number. A slow frame slows the scene. It does not change what happens.
- Every run gets a new physics world, built at the same point of a frame whoever asked for it.
- The push is worked out once at the stored shake's own sample rate, so a different physics step length gets the same shake.

## Layout of the code

| Path | What it holds |
| --- | --- |
| `app/src/main/java/com/kaungzinhein/shakethehouse/model` | Plain Kotlin: geometry, the stored shake, the room and its furniture, the result rules |
| `app/src/main/java/com/kaungzinhein/shakethehouse/sim` | The physics room and the controller that runs a shake |
| `app/src/main/java/com/kaungzinhein/shakethehouse/view` | The drawn room. `Palette.kt` holds every colour |
| `app/src/main/java/com/kaungzinhein/shakethehouse/content` | The stage, the panel, hand input and the debug trigger |
| `tools/make_recorded_shake.py` | Writes the stored shake |

## Licence

MIT. See `LICENSE`.
