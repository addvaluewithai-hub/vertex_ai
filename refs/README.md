# refs

Reference images that image jobs may send to the model (`reference_images: ["refs/..."]`). Only files committed here
can be used by path; nothing outside `refs/` can be read.

| Folder | What |
|---|---|
| `peek/` | Peek, the Earth Report alien spy: the four approved poses from `channel-earth-report/brand/peek/` |
| `seaside/` | Owner's travertine-terrace stills, 1920x1080, used as first and last frame of the Veo loops in `jobs/seaside/` |
| `glenmede/` | Composition guide for the Glenmede homepage hero: open sky on the left for the headline, travertine wall with a pine shadow on the right |

When a generated character sheet is approved, commit it here (e.g. `peek/peek-3d-turnaround.png`) and use it as the
reference for every later shot, so the character stays the same from Short to Short.
