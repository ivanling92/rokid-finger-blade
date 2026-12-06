# Finger Blade

A fruit-slicing game for the **Rokid Glasses** (the model with the green monochrome
display), played with your bare hand. The glasses' camera follows your index fingertip,
which becomes a blade; fruit is tossed up and you swipe through it.

Everything runs on the glasses: hand tracking, 3D rendering, the lot. No phone app, no
network, no Rokid SDK.

![The fruit, whole and cut](docs/fruit.png)

*Rendered on a desktop from the game's own renderer. On the glasses the shading is smooth
rather than faceted, and the one colour is the display's green.*

By [ivanling92](https://github.com/ivanling92). MIT licensed.

## Playing

- **Cut fruit** by swiping your index fingertip through it. A resting or slow finger does
  not cut; it has to be a swipe.
- **Three lives.** You lose one when a fruit falls away uncut, or when you cut a spiked
  mine (the dark ball with spikes and a blinking centre).
- **Several fruit in one stroke** score extra.
- It starts gently (single fruit, no mines) and builds over about a minute.

| On the glasses | Does |
| --- | --- |
| Swipe your finger through the hanging fruit | Start a game |
| Tap the temple | Start a game |
| Swipe forward on the temple | Set-up: line the blade up with your real finger |
| Swipe back on the temple | Forget the set-up |
| Double tap the temple | Exit |

### Set-up (optional)

Out of the box the middle 60% of the camera's view is spread over the display, so the
blade follows your finger but is not drawn on top of it. Set-up fixes that: a cross
appears, you rest your real fingertip on it until the ring fills, then the same for a
second cross. From then on the blade sits where you see your finger. It is remembered.

The alignment holds near the distance you set it up at; closer or further and it drifts,
because the camera and your eye are not in the same place.

## Installing

Download `FingerBlade.apk` from the [Releases](../../releases) page.

**Without a developer cable:** put the APK on the Android phone the glasses are paired
with, then in the Hi Rokid app go to **Toolbox → Glasses app management** and install it.

**With adb:**

```bash
adb install -r FingerBlade.apk
adb shell pm grant com.ivan.rokidslice android.permission.CAMERA
```

On first launch the app asks for the camera. If you did not grant it over adb, answer the
system prompt from the temple: swipe to "Allow", then tap.

## How it works

```
camera (640x480 YUV) ─► upright RGB ─► MediaPipe Hand Landmarker ─► index fingertip
                                                                        │
                       Canvas.drawVertices ◄─ Render ◄─ Game ◄──────────┘
```

- **`HandSource`** opens the camera with Camera2, converts each frame from YUV to an
  upright RGB bitmap (the sensor is mounted sideways), and feeds MediaPipe's Hand
  Landmarker. It tries the GPU and falls back to the CPU. Only one frame is in flight at a
  time, so results are always fresh. Expect roughly 15 to 25 results a second.
- **`Game`** is the rules and the blade. The blade has momentum: it glides after the
  fingertip between camera samples, coasts on for about a second when tracking drops out,
  and sweeps back to the finger (rather than jumping) when tracking returns. Cuts are
  tested along the blade's path every frame.
- **`Solid`** builds the fruit as triangle meshes (surfaces of revolution with a painted
  tone per vertex) and cuts them: a slice clips the mesh by the blade's plane and closes
  each half with a face painted like the inside of that fruit.
- **`Render`** lights and projects the meshes. Black is transparent on a waveguide
  display, so even the shadow side keeps a little light. Back-face culling is the only
  hidden-surface removal, which is enough for these convex shapes.
- **`BladeView`** is the only part that touches Android drawing: it implements the small
  `Render.Pen` interface with a `Canvas`.

`Game`, `Solid`, `Render` and `Mat` use no Android classes. That made it possible to
simulate whole games and render pictures on a desktop JVM while developing, without the
glasses.

### Things worth knowing if you build your own

- Temple gestures arrive as key events: tap is `KEYCODE_ENTER`, swipes are DPAD keys,
  double tap is `KEYCODE_BACK`. One swipe sends several key events, so debounce (150 ms
  here). Every gesture is preceded by `KEYCODE_NOTIFICATION`, which you can swallow.
- Keep the screen on with `FLAG_KEEP_SCREEN_ON`; the display sleeps within seconds.
- Draw white on black. Grey levels come out as dimmer green.
- The model file must stay uncompressed in the APK (`noCompress "task"`), and the build
  is arm64-only to keep the APK at about 23 MB.

## Building

Needs JDK 17 and the Android SDK (platform 34, build-tools 34).

Create `local.properties` (it is git-ignored) pointing at your SDK:

```
sdk.dir=/path/to/android/sdk
```

```bash
./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/app-debug.apk`. Always use the wrapper
(Gradle 8.11.1); a system-wide Gradle 9 cannot configure this project.

## Credits

- Hand tracking by [MediaPipe](https://developers.google.com/mediapipe) (Apache 2.0); see
  `NOTICE.md`.
- The Rokid developer community, whose notes on the glasses made this possible, in
  particular [awesome-rokid](https://github.com/Anezium/awesome-rokid) and
  [sses79/rokid-glasses](https://github.com/sses79/rokid-glasses), which showed that
  MediaPipe hand tracking runs well on this hardware.

This is an independent project, not affiliated with or endorsed by Rokid.

## Licence

[MIT](LICENSE) © ivanling92
