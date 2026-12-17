# Glenmede.com homepage refresh: hero micro-video

Brief (Dec 14, 2026): the client wants an immersive hero, but not the generic full-width B-roll every site uses.
The reference is "a tree's shadow and leaves moving", with only small motion in each frame. Warmth comes from the
imagery; the page itself stays true white. Produced on 2026-12-16 from `main` with the Media Factory.

| Job | What | Output |
| --- | --- | --- |
| `01-hero-still.json` | Start frame, generated fresh (the iStock previews in the brief are not licensed) | `vertex-media-factory/glenmede-hero-still-01-49928055314.png` |
| `02-hero-microvideo.json` | 5 s, 720p image-to-video: pine and leaf shadows sway, sea shimmers, locked-off camera | `vertex-media-factory/glenmede-hero-microvideo-01-49928195015.mp4` |

## Web loop

The model's last frame does not match its first, so the loop is cut and crossfaded with ffmpeg (4 s, muted):

```bash
ffmpeg -i in.mp4 -i in.mp4 -filter_complex \
  "[0:v]trim=1:5,setpts=PTS-STARTPTS[main];[1:v]trim=0:1,setpts=PTS-STARTPTS[head];[main][head]xfade=transition=fade:duration=1:offset=3,format=yuv420p[v]" \
  -map "[v]" -an -c:v libx264 -crf 20 -preset slow -movflags +faststart glenmede-hero-loop.mp4
ffmpeg -i glenmede-hero-loop.mp4 -c:v libvpx-vp9 -b:v 0 -crf 34 -an glenmede-hero-loop.webm
```

Result: MP4 about 1.5 MB, WebM about 0.7 MB. Per Takeoff's standards the hero still needs a visible pause control
(the loop plays indefinitely) and a reduced-motion fallback: show the poster frame instead.

## Version 2: text-safe stills and Veo loops (desktop and mobile)

The first clip could not carry the headline: the pine sat where the words go. These jobs make frames composed for the
type (open sky where the headline sits) and loop them with Veo, giving the same still as first and last frame so the
clip ends where it starts.

| Job | Model | Output |
|---|---|---|
| `03-hero-still-desktop.json` | gemini-nano-banana-3, 2K, 16:9, guided by `refs/glenmede/hero-plate.jpg` | `vertex-media-factory/glenmede-hero-still-desktop-02-49950583588.jpg` (2720x1530) |
| `04-hero-still-mobile.json` | gemini-nano-banana-3, 2K, 9:16, guided by the desktop still | `vertex-media-factory/glenmede-hero-still-mobile-02-49950758372.jpg` (1530x2720) |
| `05-hero-loop-desktop.json` | veo-3.1-generate-001, 8 s, 1080p, 16:9, first = last = desktop still | `vertex-media-factory/glenmede-hero-loop-desktop-02-49950765572.mp4` |
| `06-hero-loop-mobile.json` | veo-3.1-generate-001, 8 s, 1080p, 9:16, first = last = mobile still | `vertex-media-factory/glenmede-hero-loop-mobile-03-49951342510.mp4` |

Produced on 2026-12-17 from `main`. The job files now carry the URLs of the stills that were used, so 04, 05 and 06
can be dispatched as they are; to start from a new still, run 03 (then 04) and put the URL it prints into the later
jobs. Veo and the WIF credentials only work from `main`.

The first mobile loop (`glenmede-hero-loop-mobile-02-49950920169.mp4`) moved the sea but left the shadow on the wall
almost still, so job 06 was re-run with a prompt that makes the shadow the main action.

### Scene positions (for placing text over the footage)

| Cut | Horizon | Wall |
|---|---|---|
| Desktop 16:9 | 64% down | starts 63% across; a pine branch hangs in the top-right corner |
| Mobile 9:16 | 67% down | right half, top edge 47.5% down; the sky above it is clear |

### Web loop

Veo's last frame is close to the first but not identical, and the motion does not pick up at the same speed, so the
loop point still shows. `make-loop.py` fades the last second or so of the clip into its first (blended in numpy,
fade length chosen automatically) and encodes the result:

```bash
python3 make-loop.py loop-desktop.mp4 web-desktop.mp4 1600x900 25   # about 7.0 s, 2.9 MB
python3 make-loop.py loop-mobile.mp4  web-mobile.mp4  864x1536 23   # about 6.8 s, 1.9 MB
```

It needs ffmpeg, ffprobe and numpy. Measured on a blurred copy of each loop, the change across the loop point went
from four to six times an ordinary frame-to-frame step to roughly the largest steps found elsewhere in the clip (at or
below them in the full-size encodes, slightly above in the smaller web encodes). Nobody has reviewed the loop point
by eye on a real device yet. Use the first frame of each loop as its poster so the video starts without a jump.
