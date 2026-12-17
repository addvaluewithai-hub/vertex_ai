# Seaside terraces: living-still loops

Two stills supplied by the owner (2026-12-17), each turned into an 8 s, 1080p, 16:9 Veo 3.1 loop. The still is both
the first and the last frame, so each clip ends where it starts and loops without a cut. Motion is kept small: the
camera is locked off and the architecture stays still; only the sea, the light, the clouds, the leaves and their
shadows move.

| Job | Frame | Motion |
|---|---|---|
| `01-travertine-overhang-loop.json` | `refs/seaside/travertine-overhang.jpg` | swells, sun glints, a drifting cloud wisp, light rippling on the stone |
| `02-oak-terrace-loop.json` | `refs/seaside/oak-terrace.jpg` | oak branch and leaves in the breeze, dancing leaf shadows, drifting clouds, waves |

The frames are the owner's images cropped to exactly 16:9 and scaled to 1920x1080 (JPEG, quality 95). Run from `main`
with the Media Factory workflow (`request_json` = the job file). Output is silent.
