# The mascot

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

## The head

A still head of the same mascot, for an icon or an avatar, such as one in a list or next to a message. It has no
animation and no styles, and its background is transparent. The head is turned level and fills a square.

| File                         | Eyes                   | Size              |
|------------------------------|------------------------|-------------------|
| `mascot-head.svg`            | Open                   | 32 pixels or more |
| `mascot-head-wink.svg`       | The right eye winks    | 32 pixels or more |
| `mascot-head-small.svg`      | Open                   | 16 to 24 pixels   |
| `mascot-head-small-wink.svg` | The right eye winks    | 16 to 24 pixels   |

The small heads have thicker ears, eye rings and smile and no blush, which only blurs at that size. Each file has ids
of its own, so all of them can be on one page. An IntelliJ icon needs a `width` and a `height` on its `<svg>`, such as
`16`, in its copy in the plugin: the head has only a `viewBox`.

A PNG of a head: `node design/mascot/render-apng.mjs --svg mascot-head.svg --size 64` writes `mascot-head-64.png`.
Without `--svg` the script renders only the animated versions.

## The generators

The SVGs are written by two Python scripts (Python 3, no packages), not by hand: change a script and run it again.

```shell
python design/mascot/gen_mascot.py   # mascot-wave-wink.svg, mascot-wave.svg, mascot-wink.svg
python design/mascot/gen_head.py     # the four heads
```

`gen_mascot.py` holds the outlines traced on the team's pictures and the motion: the waving arm bends along its
skeleton, and its line stays straight while the arm is down. `gen_head.py` takes the head's outlines from it.
