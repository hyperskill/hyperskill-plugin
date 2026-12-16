# The animated mascot

The Hyperskill mascot, drawn after the team's pictures, in three versions:

| Version            | What it does                  | Frames |
|--------------------|-------------------------------|--------|
| `mascot-wink`      | Winks                         | 62     |
| `mascot-wave`      | Waves twice                   | 102    |
| `mascot-wave-wink` | Waves twice and winks         | 102    |

The SVG of each version is the source: CSS and SMIL animations that loop. The APNG next to it is a render of the SVG,
256 by 256 pixels, 30 frames a second, with a transparent background.

The IDE can't play either of them by itself: its SVG renderer draws no animation, and Java reads only the first picture
of an APNG. So the plugin plays the APNG frame by frame (`AnimatedPng` in `hs-core`).

**In the plugin:** `mascot-wave.apng` is the waving mascot of the first step of the course dialog, copied to
`intellij-plugin/hs-core/resources/selectCourseDialog/hyperskill/mascotWave.apng`. Copy it there again after a new render.

**Render** the APNGs again after a change of an SVG, with Node 22 or newer and an installed Chrome, Edge or Chromium:

```shell
node design/mascot/render-apng.mjs
```

The options, such as another size or frame rate, are at the top of the script. `preview.html` shows the SVGs and the
APNGs side by side, on a light and a dark background: open it from this folder in a browser.
