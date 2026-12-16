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
