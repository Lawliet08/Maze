# HOLLOWS

A first-person horror maze game for Android. You're trapped in a dark labyrinth of brick, concrete
and old tile with a flashlight. Find the keys, unlock the exit door, and get out before the thing
that walks these halls finds you.

## Install

Download [`dist/Hollows.apk`](dist/Hollows.apk) to your phone, open it, and allow
"install unknown apps" when Android asks. Requires Android 8.0+ and a GPU with OpenGL ES 3.0
(any phone from the last several years). Plays in landscape.
**Play in the dark, with headphones:** sound is positional, so you can hear where it is.

## How to play

| Control | Action |
| --- | --- |
| Left side of the screen | Floating joystick: walk |
| Right side of the screen | Drag to look around (up and down too) |
| **RUN** (hold) | Sprint. Uses stamina, and it hears you from much farther away |
| **LIGHT** (tap) | Flashlight on/off. It sees the light from far away; with it off you're nearly blind |
| Pause button / Back | Pause (quality and brightness are on the pause and title screens) |

- Each level hides a set of **keys**. Collect them all and the **exit door** unlocks.
  Picking up the last key tells it where you are.
- **Batteries** recharge the flashlight. When the battery runs out, the light dies.
- **The stalker** lies still for a while after each level starts, then wanders. Over time it drifts
  towards you. When it sees you, it stops and stares. Then it screams and comes for you.
  It follows the sound of your running only while the sight of you is fresh. Break line of sight,
  keep moving, turn the light off, and it may lose you. When it hunts, it drops onto all fours.
  You can hear its joints crack when it twitches.
- Signs that it's close: your heartbeat and breathing speed up, static rises (from its
  direction), lamps and the flashlight stutter, the picture turns red and grainy, and the phone
  pulses with your heartbeat.
- The place is haunted between encounters: knocking inside the walls, whispers, footsteps that
  follow you and stop when you stop, lights dying, something standing at the far end of the
  corridor, new writing on the wall you just walked past.
- Each level is a larger maze with more keys and a faster stalker. Your deepest level is saved,
  and you can continue from it.

## Tech

Plain Java with the Android SDK only: no engine, no libraries, and no image or audio files.
Everything is generated or synthesized in code, apart from the sculpted creature mesh, which is
built offline by `tools/CreatureGen.java`.

- `gfx/GLRenderer.java`: OpenGL ES 3.0 forward renderer:
  - GGX lighting from the shadow-mapped flashlight and flickering wall lamps, occluded through
    the maze grid
  - parallax-mapped PBR materials generated on the GPU (`TextureGen`, `shaders/texgen.frag`)
  - blood decals and props
  - volumetric light shafts and dust in the beam
  - HDR bloom and filmic tonemapping
  - chromatic aberration, grain and tape tearing driven by fear
  - dynamic resolution to hold the frame rate
- `tools/CreatureGen.java` → `assets/creature.bin`: the stalker is sculpted from signed distance
  fields, meshed with surface nets, then simplified with QEM into two LODs. Its face is a skull
  with the skin shrunk onto it: deep orbits with small black eyes, a rotted-away nose, and a
  lipless mouth of crooked, broken teeth with threads of spit and torn sinew that stretch when
  the jaw unhinges. Its hands are long and spidery, with knotted four-jointed fingers and hooked
  claws. Ambient occlusion and thickness are baked in, and it has a 23-bone skeleton.
  - `gfx/CreaturePose.java` animates it procedurally:
    - a crooked, lopsided idle and a dragging, stop-motion walk
    - a sprint on all fours, with its head craned up at you
    - a stare in which its head slowly rolls over further than a neck can bend, and its jaw
      hangs open off its hinge
    - a scream with its head thrown back
    - sudden spasms that snap its head and twitch its fingers
    - the lunge, in which its jaw drops wide and both hands close in around your face
  - `shaders/creature.frag` shades it with dead, mottled skin, rot, veins crawling from the eyes
    and mouth, dried blood run down from the eyes, blackened fingertips, bared gums, and black
    eyes that throw the torchlight back.
- `Game.java`:
  - player movement and collision
  - the stalker's senses (sight depends on your light, hearing on path distance) and its states:
    dormant, wander, alert, stare, hunt, search
  - a scare director that paces apparitions, blackouts, sounds and wall writing between chases
  - level flow
- `Sound.java`: real-time 44.1 kHz stereo synthesis with positional voices (distance, panning,
  muffling through walls, head shadow) and a reverb. The ambient bed has a drone, tension strings,
  wind, lamp hum, your heartbeat and breathing, and static.
- `Maze.java` / `Level.java`: braided recursive-backtracker mazes with rooms and material zones,
  BFS pathfinding, line of sight; lamp, decal and pipe placement.
- `GameSurface.java`, `HudView.java`, `MainActivity.java`: GL view and loop (capped at 60 fps),
  multi-touch controls, HUD and menus, lifecycle, saved settings, haptics.

## Build

Needs JDK 17+ and the Android SDK (platform 34). Point `local.properties` at the SDK
(`sdk.dir=/path/to/android-sdk`) or set `ANDROID_HOME`, then:

```bash
./gradlew assembleRelease
```

The APK lands in `app/build/outputs/apk/release/`. The release build is signed with the debug
key so it installs directly. Set up your own signing config before publishing to the Play Store.

To regenerate the creature mesh after editing the sculpt:

```bash
javac -d /tmp/cg tools/CreatureGen.java && java -cp /tmp/cg CreatureGen app/src/main/assets/creature.bin
```
