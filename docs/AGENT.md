# Vertex AI Media Factory — autonomous agent contract

Repository: addvaluewithai-hub/vertex_ai (private). This is an **asynchronous** image/video generation factory modeled after addvaluewithai-hub/gemini-tts.

## Request schema

Each job is ONE image, ONE video or ONE song. Required properties: schemaVersion = 1, kind = image, video, video_edit or music, prompt (3–4000 chars). mode defaults to dry-run; to make a paid request the caller MUST explicitly set mode to produce and have user authorization. All unrecognized fields are rejected.

### Image request (dry-run)

~~~json
{
  "schemaVersion": 1,
  "mode": "dry-run",
  "kind": "image",
  "prompt": "A futuristic library at sunrise, beautiful photorealism",
  "model": "gemini-3.1-flash-lite-image",
  "aspect_ratio": "16:9",
  "image_size": "1K"
}
~~~

Valid still models: gemini-3.1-flash-lite-image (default), gemini-3.1-flash-image and gemini-nano-banana-3 (Nano Banana 3). The factory limits output to one 1K still per job; gemini-nano-banana-3 may also be asked for `"image_size": "2K"` (owner approval 2026-12-17) when a frame has to hold up full-width. Aspect ratios: 1:1, 2:3, 3:2, 3:4, 4:3, 9:16, 16:9, 21:9.

Optional `reference_images` (1-3 entries) keeps a character or a style consistent: each entry is a file committed under
`refs/` in this repository (e.g. `refs/peek/peek-present.png`, read from the Actions checkout), a public Cloudinary image
URL, or a gs:// object. They are sent before the prompt, so the prompt should say how to use them ("keep his design
exactly as in the attached images"). Ready jobs for the Peek English Shorts are in `jobs/peek-en/`.

### Video request (dry-run)

~~~json
{
  "schemaVersion": 1,
  "mode": "dry-run",
  "kind": "video",
  "prompt": "A cinematic tracking shot of a floating red paper airplane with natural ambient audio",
  "model": "gemini-omni-1.1-flash-preview",
  "duration_seconds": 3,
  "resolution": "360p",
  "aspect_ratio": "16:9"
}
~~~

Video uses the Google Cloud Agent Platform Interactions API, not the Gemini Developer API. Video length must be an integer between 3 and 10 seconds and <= MAX_VIDEO_SECONDS (Actions Variable default 5). Video output must be <= MAX_VIDEO_RESOLUTION (CLI default 360p; workflow pinned to the owner-approved 720p cap on 2026-10-23). Aspect ratio: 16:9 or 9:16. Optional reference_image_uri accepts a readable gs://bucket/path/to/startframe.png or .jpg, or a public https://res.cloudinary.com/CLOUD/image/upload/...png, .jpg or .webp URL. Cloudinary references are downloaded with a 10 MiB limit and no redirects, checked for their actual image signature, and sent as inline original bytes. No GCS bucket or GCS permissions are needed for Cloudinary input. Higher resolutions still require separate approval and a policy change.

### Veo video with a first and a last frame (dry-run)

~~~json
{
  "schemaVersion": 1,
  "mode": "dry-run",
  "kind": "video",
  "model": "veo-3.1-generate-001",
  "prompt": "Locked-off shot. The shadow of the branches sways slowly across the wall.",
  "duration_seconds": 8,
  "resolution": "1080p",
  "aspect_ratio": "16:9",
  "reference_image_uri": "https://res.cloudinary.com/CLOUD/image/upload/v1/vertex-media-factory/still.png",
  "last_frame_image_uri": "https://res.cloudinary.com/CLOUD/image/upload/v1/vertex-media-factory/still.png"
}
~~~

Omni stays the default video model. Veo (veo-3.1-generate-001, or veo-3.1-fast-generate-001) is used only when a job names it; the owner approved it on 2026-12-17 for clips that need a first and a last frame. `reference_image_uri` is the first frame and `last_frame_image_uri` the last; give the same image for both and the clip ends where it starts, so it loops. Frames are PNG or JPEG, from Cloudinary, gs:// or a file committed under `refs/` (e.g. `refs/seaside/oak-terrace.jpg`, read from the Actions checkout). Veo durations are 4, 6 or 8 seconds (<= MAX_VEO_SECONDS, workflow value 8) and resolutions 720p or 1080p (<= MAX_VEO_RESOLUTION, workflow value 1080p); these caps are separate from the Omni caps. Veo runs as a long-running prediction in us-central1 and usually takes a few minutes; the factory polls it and delivers the MP4 the same way as any other video. Output is silent (generateAudio is off). Veo cannot be used for video_edit.

### Music request (dry-run)

~~~json
{
  "schemaVersion": 1,
  "mode": "dry-run",
  "kind": "music",
  "model": "lyria-3-pro-preview",
  "prompt": "High-energy Egyptian mahraganat track, 125 BPM, one male singer, no backing vocals.\n\nLyrics:\n[Verse]\n..."
}
~~~

One song per job from a text prompt: describe genre, mood, instruments, tempo and vocals, then put your own lyrics under a `Lyrics:` header with section tags. The only fields are schemaVersion, mode, kind, prompt and model; image and video fields are rejected. Models: lyria-3-pro-preview (default, full songs), lyria-3-clip-preview (always 30 seconds), lyria-3.5. Google Cloud documents the first two for this platform; lyria-3.5 is documented for the Gemini Developer API, so a request for it here may be refused with an HTTP error, which costs nothing. The song is delivered as MP3 on Cloudinary, and result.json carries `model_text` with the lyrics and description Lyria returned.

## Trigger through GitHub repository_dispatch

For an agent with an appropriate GitHub token to this private repository, send:

~~~bash
curl -L -X POST \
  -H "Accept: application/vnd.github+json" \
  -H "Authorization: Bearer $GITHUB_TOKEN" \
  "https://api.github.com/repos/addvaluewithai-hub/vertex_ai/dispatches" \
  -d '{"event_type":"media.generate","client_payload":{"job_id":"demo-001","request":{"schemaVersion":1,"mode":"dry-run","kind":"image","prompt":"A futuristic library at sunrise"}}}'
~~~

An accepted dispatch is NOT completed media. Poll the Actions run (or inspect its logs and artifact). Do not blindly retry a paid request; the job ID is not a durable idempotency key.

## Owner-only GitHub Issue gateway

If the agent has GitHub Issue-create access but cannot call repository_dispatch, it may open a NEW GitHub Issue authored as addvaluewithai-hub. The Issue body must be ONLY the fenced JSON below, with exactly ~~~json delimiters. Owner-created Issue on open triggers the factory; other Issue authors/actors are explicitly refused.

~~~~text
~~~json
{"schemaVersion":1,"mode":"dry-run","kind":"image","prompt":"A futuristic library at sunrise"}
~~~
~~~~

For an authorized paid job, create a separate Issue using mode produce. Editing an existing Issue does not trigger another attempt.

## Manual workflow trigger

Actions -> Vertex AI Media Factory -> Run workflow. Set request_json to a complete example JSON and optional job_id.

## Result and delivery

Read completed outputs via the Actions run's job summary or, for Issue-gateway submissions, the reply comment on the Issue. A production job **requires** CLOUDINARY_URL Secret and publishes the file at result.output.url. The GitHub artifact upload is best effort: this account is currently over its GitHub Actions artifact-storage quota. If you free quota, media-RUN_ID artifacts will also contain result.json and out/JOB_ID.png, .jpg, .webp, or .mp4.

- status validated, billable false: dry-run, NO media and NO Google Cloud billing.
- status completed, billable true: media generated, output filename/mime/bytes, optional Cloudinary URL and github_run_url.
- status failed: inspect error, but some failed attempts may still be billable.

GitHub artifact retention is 7 days where artifact uploads are possible. Missing Cloudinary credentials block production before any Google Cloud call.

## Security & billing

Never include Google credentials, Cloudinary secrets or GitHub tokens in an Issue, payload, or log. Use GitHub Actions Variables for non-secret GCP WIF identifiers and Actions Secret for CLOUDINARY_URL. Do not dispatch bulk paid work without owner approval. Preview model quota and $300 trial credit eligibility must be checked; do not assume all preview SKUs are covered. Read docs/SETUP.md.

## Existing-video editing

Set kind to video_edit and pass exactly one of source_video_url (public Cloudinary MP4 URL) or source_video_uri (already-trimmed GCS MP4). Use trim_start_seconds=0, trim_duration_seconds=8, preserve_audio=true, aspect_ratio=9:16, and resolution=360p for the speaker-in-a-cafe sample. The factory will trim public Cloudinary sources before calling Omni video task=edit. MAX_EDIT_SECONDS defaults to 8 and is separate from the 5-second new-video generation cap. Dry-run validates only. See [VIDEO_EDIT.md](VIDEO_EDIT.md) for the full payload and constraints.

