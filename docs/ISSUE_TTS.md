# Owner issue voice gateway

The existing Vertex AI Voice Factory can also receive a one-voice request in a GitHub Issue.
Only a new issue opened by the repository owner `addvaluewithai-hub` on the default branch is eligible.
The workflow rejects other users, edits, reruns, unknown fields, custom voices and oversized requests before cloud auth.
An issue is a single bounded studio-voice WAV job (one cast member/take). Uses the existing Vertex WIF, STT and Cloudinary credentials.

Title must start with `TTS: `. Body is exactly one JSON fenced block (literal triple tildes):

~~~json
{
  "schemaVersion": 1,
  "mode": "dry-run",
  "job_id": "leno-test",
  "request": {
    "text": "Hello!",
    "style": "Bright, warm, playful character.",
    "voice": "Puck",
    "routing": "quality",
    "format": "wav",
    "sample_rate": 24000,
    "transcript": {"language_codes": ["en-US"], "write_vtt": true}
  }
}
~~~

`dry-run` validates without authenticating to Google Cloud or synthesizing. Use a **new** issue with `"mode":"produce"`
only when the owner has approved the cost. Existing request schema and per-turn style apply, but this gateway limits
requests to at most 50 turns and 8,000 spoken characters total (1,200 per turn, 2,500 style characters each).
For exact model selection, use `routing: "explicit"`, `model: "gemini-3.8-flash-tts"`, `allow_model_fallback: false`.
`quality` follows the existing factory routing; the factory can make a second take if recognition agreement is poor.

The issue number namespaces the Cloudinary output as `gemini-tts/tts-issue-<number>-<job_id>` to protect existing jobs.
A comment and Actions summary report the WAV, word-timed transcript JSON, VTT, model, duration and agreement.
Only `status: completed` with all three URLs is a successful delivery; review flagged recordings before use.
If a job fails, inspect its run before creating another issue; do not rerun or blindly retry paid work.

**Public repository:** issue text and generated output links are public. Never place credentials, private lesson scripts,
personal data or confidential material in issues. Use the original workflow request mechanism for private inputs.
The original manual/repository-dispatch voice workflow is unchanged. Media job issues use their original contract.
