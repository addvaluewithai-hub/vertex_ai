# Seaside terraces: living-still loops

Two stills supplied by the owner (2026-12-17), each turned into an 8 s, 1080p, 16:9 Veo 3.1 loop. The still is both
the first and the last frame, so each clip ends where it starts and loops without a cut. Motion is kept small: the
camera is locked off and the architecture stays still; only the sea, the light, the clouds, the leaves and their
shadows move.

| Job | Frame | Motion |
|---|---|---|
| `01-travertine-overhang-loop.json` | `refs/seaside/travertine-overhang.jpg` | swells, sun glints, a drifting cloud wisp, light rippling on the stone |
| `02-oak-terrace-loop.json` | `refs/seaside/oak-terrace.jpg` | oak branch and leaves in the breeze, dancing leaf shadows, drifting clouds, waves |
| `03-oak-terrace-loop-wall-shadow.json` | `refs/seaside/oak-terrace.jpg` | as 02, but the tree shadow on the wall is the main subject and keeps swaying |

The frames are the owner's images cropped to exactly 16:9 and scaled to 1920x1080 (JPEG, quality 95). Run from `main`
with the Media Factory workflow (`request_json` = the job file). Output is silent.

## Notes from the first run

- Job 02 moved the leaves a lot but left the tree shadow on the wall almost frozen (frame-to-frame change 0.42 on
  the wall against 7.6 on the leaves). The owner wants the wall shadow to move most, so job 03 makes it the subject
  of the prompt.
- Veo's last frame is close to, but not exactly, the first: played on repeat there is a small jump. The delivered
  loops are cut and crossfaded (1 s) with ffmpeg, which gives a 7 s loop with no visible seam:

```bash
ffmpeg -i in.mp4 -i in.mp4 -filter_complex \
  "[0:v]trim=1:8,setpts=PTS-STARTPTS[main];[1:v]trim=0:1,setpts=PTS-STARTPTS[head];[main][head]xfade=transition=fade:duration=1:offset=6,format=yuv420p[v]" \
  -map "[v]" -an -c:v libx264 -crf 18 -preset slow -movflags +faststart loop.mp4
```
