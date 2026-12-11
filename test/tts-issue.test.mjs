import test from "node:test";
import assert from "node:assert/strict";
import { parseIssue } from "../tts/issue-prepare.mjs";
const owner = "addvaluewithai-hub", repo = owner + "/vertex_ai";
const env = { GITHUB_EVENT_NAME: "issues", GITHUB_RUN_ATTEMPT: "1", GITHUB_REPOSITORY: repo,
  GITHUB_REF: "refs/heads/main", GITHUB_ACTOR: owner };
const req = { voice: "Puck", routing: "quality", format: "wav", sample_rate: 24000,
  turns: [{text:"هَلْ أَنْتَ جَاهِز؟",style:"Leno, warm, playful."},{text:"I am ready.",style:"Clear American English."}],
  transcript: {language_codes:["ar-EG","en-US"],write_vtt:true} };
const input = (overrides = {}) => ({schemaVersion:1, mode:"dry-run", job_id:"leno-test",request:structuredClone(req), ...overrides});
const event = (plan = input()) => ({ action:"opened", repository:{full_name:repo}, sender:{login:owner},
  issue:{number:42, state:"open", title:"TTS: sample", user:{login:owner}, body:"~~~json\n"+JSON.stringify(plan)+"\n~~~"} });
test("dry run validates a bounded original-style request with an isolated job ID", () => {
  const got = parseIssue(event(), env);
  assert.equal(got.mode,"dry-run"); assert.equal(got.jobId,"tts-issue-42-leno-test");
  assert.equal(got.voice,"Puck"); assert.equal(got.turns,2);
});
test("produce requires explicit mode, and accepts exact 3.8", () => {
  const request = {...req,routing:"explicit",model:"gemini-3.8-flash-tts",allow_model_fallback:false};
  assert.equal(parseIssue(event(input({mode:"produce",request})),env).mode,"produce");
  assert.throws(()=>parseIssue(event(input({mode:undefined})),env), /explicit/);
});
test("rejects non-owner, non-main, rerun, edits and alternate event repo", () => {
  for(const patch of [{GITHUB_ACTOR:"someone"},{GITHUB_REPOSITORY:"someone/vertex_ai"},{GITHUB_REF:"refs/heads/feature"},{GITHUB_RUN_ATTEMPT:"2"},{GITHUB_EVENT_NAME:"pull_request"}])
    assert.throws(()=>parseIssue(event(),{...env,...patch}),/Only first-attempt/);
  for(const patch of [{sender:{login:"someone"}},{repository:{full_name:"someone/vertex_ai"}},{action:"edited"}])
    assert.throws(()=>parseIssue({...event(),...patch},env),/Only first-attempt/);
  for(const patch of [{user:{login:"someone"}},{state:"closed"},{pull_request:{}},{number:-1}])
    assert.throws(()=>parseIssue({...event(),issue:{...event().issue,...patch}},env),/Only first-attempt/);
});
test("rejects ambiguous/unbounded/unsupported requests and does not accept arbitrary job paths", () => {
  for(const plan of [
    input({job_id:"../existing"}), input({schemaVersion:2}), input({extra:"bad"}),
    input({request:{...req,voice:"voice_custom"}}), input({request:{...req,format:"mulaw"}}),
    input({request:{...req,transcript:false}}), input({request:{...req,transcript:{language_codes:[]}}}),
    input({request:{...req,turns:[{text:"x".repeat(1201)}]}}),
    input({request:{...req,turns:[{text:"hello",style:"x".repeat(2501)}]}}),
    input({request:{...req,turns:Array.from({length:8},()=>({text:"x".repeat(1100)}))}}),
    input({request:{...req,turns:[{text:"hi",speaker:"Leno"},{text:"bye",speaker:"Sam"}]}}),
  ]) assert.throws(()=>parseIssue(event(plan),env));
  const bad = event(); bad.issue.title="Other"; assert.throws(()=>parseIssue(bad,env),/title/);
  bad.issue.title="TTS: sample"; bad.issue.body+="\nextra"; assert.throws(()=>parseIssue(bad,env),/fenced/);
});
