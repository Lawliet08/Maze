# HOLLOWS

A first-person horror maze game for Android. You're trapped in a dark brick labyrinth with
a flashlight. Find the keys, unlock the exit door, and get out before the thing that walks
these halls finds you.

## Install

Download [`dist/Hollows.apk`](dist/Hollows.apk) to your phone, open it, and allow
"install unknown apps" when Android asks. Requires Android 8.0+.
Plays in landscape. **Headphones recommended:** sounds are in stereo, so you can tell which
side it's coming from.

## How to play

| Control | Action |
| --- | --- |
| Left side of the screen | Floating joystick: walk |
| Right side of the screen | Drag to look around |
| **RUN** (hold) | Sprint. Uses stamina, and it can hear you from much farther away |
| **LIGHT** (tap) | Flashlight on/off. It sees the light from far away; with it off you're nearly blind |
| Back button | Pause |

- Each level hides a set of **keys** (gold, faintly glowing). Collect them all to unlock the **EXIT** door.
- **Batteries** recharge your flashlight. When the battery dies, the light dies.
- **The stalker** wakes a few seconds after each level starts. It wanders, drifts toward you over time,
  hunts you when it sees your light or hears you running, and paths through the maze to reach you.
  Picking up the last key alerts it.
- Signs that it's close: your heartbeat speeds up, static gets louder (panned toward it), the
  flashlight flickers, the image turns red and grainy, and the phone pulses with your heartbeat.
- Each level is a new, larger maze with more keys and a faster stalker. Your deepest level is saved.

## Tech

Plain Java with the Android SDK only, no libraries or image/audio assets:

- `Renderer.java`: software raycaster (textured walls, floor and ceiling, billboard sprites),
  flashlight cone lighting, distance fog, emissive glow, film grain and static
- `Maze.java`: recursive-backtracker maze with extra loops cut in, BFS pathfinding, line of sight
- `Game.java`: player movement and collision, items, the stalker AI (dormant, wandering, hunting), level flow
- `Sound.java`: real-time stereo synthesis (drone, heartbeat, static, breathing, footsteps, scream...)
- `Textures.java`: all textures, sprites and the jump-scare face are generated procedurally
- `GameView.java`: game loop thread, multi-touch controls, HUD and menus

## Build

Needs JDK 17+ and the Android SDK (platform 34). Point `local.properties` at the SDK
(`sdk.dir=/path/to/android-sdk`) or set `ANDROID_HOME`, then:

```bash
./gradlew assembleRelease
```

The APK lands in `app/build/outputs/apk/release/`. The release build is signed with the debug
key so it installs directly. Set up your own signing config before publishing to the Play Store.
