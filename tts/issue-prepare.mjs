// Owner-only, opened-issue entry point for the existing Vertex voice factory.
// Read the event JSON (never interpolate issue data as shell code).
import { appendFile, readFile, writeFile } from "node:fs/promises";
import { pathToFileURL } from "node:url";
import { normalizeRequest } from "./schema.mjs";
import { isStudioVoice } from "./voices.mjs";

const OWNER = "addvaluewithai-hub";
const REPO = OWNER + "/vertex_ai";
const MAX_BODY = 60000;
const MAX_TEXT = 8000;
const MAX_STYLE = 2500;
const fail = (message) => { throw new Error(message); };
const isObject = (x) => !!x && typeof x === "object" && !Array.isArray(x);

export function parseIssue(event, env) {
  const issue = event?.issue;
  if (env.GITHUB_EVENT_NAME !== "issues" || env.GITHUB_RUN_ATTEMPT !== "1" ||
      env.GITHUB_REPOSITORY !== REPO || env.GITHUB_REF !== "refs/heads/main" ||
      env.GITHUB_ACTOR !== OWNER || event?.action !== "opened" ||
      event?.repository?.full_name !== REPO || event?.sender?.login !== OWNER ||
      issue?.user?.login !== OWNER || issue?.state !== "open" || issue?.pull_request ||
      !Number.isSafeInteger(issue?.number) || issue.number < 1) {
    fail("Only first-attempt owner-opened issues on main are allowed");
  }
  if (typeof issue.title !== "string" || !issue.title.startsWith("TTS: ")) fail("Expected TTS: issue title");
  const body = issue.body;
  if (typeof body !== "string" || body.length > MAX_BODY) fail("Issue body is missing or too large");
  const match = body.match(/^\s*~~~json\s*\n([\s\S]+?)\n~~~\s*$/);
  if (!match) fail("Issue body must be only one ~~~json fenced object");
  const plan = JSON.parse(match[1]);
  if (!isObject(plan) || plan.schemaVersion !== 1 ||
      Object.keys(plan).some((k) => !["schemaVersion","mode","job_id","request"].includes(k)) ||
      !["dry-run", "produce"].includes(plan.mode)) fail("Expected schemaVersion 1 and explicit dry-run or produce");
  if (typeof plan.job_id !== "string" || !/^[a-zA-Z0-9][a-zA-Z0-9._-]{0,79}$/.test(plan.job_id))
    fail("Invalid job_id");
  const d = plan.request;
  if (!isObject(d) || !isStudioVoice(d.voice) || d.format !== "wav" || d.sample_rate !== 24000 ||
      !(d.routing === "quality" || (d.routing === "explicit" && d.model === "gemini-3.8-flash-tts" && d.allow_model_fallback === false)) ||
      !isObject(d.transcript) || d.transcript.enabled === false || d.transcript.write_vtt === false)
    fail("Expected a studio voice, WAV/24 kHz, quality or explicit 3.8, and enabled timed transcript/VTT");
  if (Object.keys(d).some((k) => !["text","style","turns","voice","routing","model","allow_model_fallback","format","sample_rate","temperature","transcript","metadata"].includes(k)))
    fail("Unknown request field");
  if (d.routing === "quality" && (d.model !== undefined || d.allow_model_fallback === false)) fail("Quality selects its own model plan");
  const normalized = normalizeRequest(d);
  if (normalized.isMultiSpeaker || normalized.turns.some((t) => t.speaker || t.voice && t.voice !== normalized.voice))
    fail("Submit one voice per issue");
  if (Array.isArray(d.turns) && d.turns.some((t) => Object.keys(t).some((k) => !["text","style"].includes(k))))
    fail("Turn fields must be text and style only");
  const spoken = normalized.turns.reduce((sum, t) => sum + t.text.length, 0);
  if (spoken > MAX_TEXT || normalized.turns.some((t) => t.text.length > 1200 || (t.style?.length || 0) > MAX_STYLE))
    fail("Issue request exceeds text/style limits");
  if (!normalized.transcript.language_codes.length || normalized.transcript.language_codes.some((l) => !/^[a-z]{2,3}(-[A-Z]{2})?$/.test(l)))
    fail("Give valid transcript language_codes");
  // Namespace by issue number; cannot overwrite prior manually dispatched output names.
  return { mode: plan.mode, jobId: `tts-issue-${issue.number}-${plan.job_id}`, request: d, voice: normalized.voice, turns: normalized.turns.length, characters: spoken };
}

async function main() {
  const plan = parseIssue(JSON.parse(await readFile(process.env.GITHUB_EVENT_PATH, "utf8")), process.env);
  await writeFile("request.json", JSON.stringify(plan.request, null, 2) + "\n");
  await writeFile("result.json", JSON.stringify({
    id: plan.jobId, status: plan.mode === "dry-run" ? "validated" : "queued",
    mode: plan.mode, billable: false, voice: plan.voice, turns: plan.turns, characters: plan.characters
  }, null, 2) + "\n");
  await appendFile(process.env.GITHUB_OUTPUT, `mode=${plan.mode}\njob_id=${plan.jobId}\nvoice=${plan.voice}\n`);
  console.log(`TTS issue validated: ${plan.jobId} (${plan.mode}, ${plan.turns} turns)`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href)
  main().catch((e) => { console.error("Request rejected:", e.message); process.exitCode = 1; });
