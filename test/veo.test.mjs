import test from "node:test";
import assert from "node:assert/strict";
import {validateRequest,isVeo} from "../src/schema.mjs";
import {veoUrl,buildVeoRequest,veoVideo,veoFrame} from "../src/veo.mjs";

const frame="https://res.cloudinary.com/demo/image/upload/v1/vertex-media-factory/still.png";
const base={schemaVersion:1,mode:"produce",kind:"video",model:"veo-3.1-generate-001",prompt:"Locked-off shot; the shadow sways."};
const open={maxVeoSeconds:8,maxVeoResolution:"1080p"};

test("Veo is opt-in by model and keeps Omni as the default",()=>{
  assert.equal(validateRequest({schemaVersion:1,kind:"video",prompt:"A kite"}).model,"gemini-omni-1.1-flash-preview");
  assert.ok(isVeo("veo-3.1-generate-001")); assert.ok(!isVeo("gemini-omni-1.1-flash-preview"));
  assert.throws(()=>validateRequest({...base,model:"veo-2.0-generate-001"}),/Unsupported model/);
});
test("Veo durations are 4, 6 or 8 seconds under MAX_VEO_SECONDS, independent of the Omni cap",()=>{
  assert.equal(validateRequest(base,{maxSeconds:5}).duration_seconds,8);
  assert.equal(validateRequest({...base,duration_seconds:6}).duration_seconds,6);
  for(const d of [3,5,7,10]) assert.throws(()=>validateRequest({...base,duration_seconds:d}),/4, 6 or 8/);
  assert.throws(()=>validateRequest({...base,duration_seconds:8},{maxVeoSeconds:6}),/MAX_VEO_SECONDS/);
});
test("Veo resolution is 720p unless the policy allows 1080p; 4k and 360p are refused",()=>{
  assert.equal(validateRequest(base).resolution,"720p");
  assert.throws(()=>validateRequest({...base,resolution:"1080p"},{maxVeoResolution:"720p"}),/MAX_VEO_RESOLUTION/);
  assert.equal(validateRequest({...base,resolution:"1080p"},open).resolution,"1080p");
  for(const r of ["360p","4k"]) assert.throws(()=>validateRequest({...base,resolution:r},open),/MAX_VEO_RESOLUTION/);
  // the Omni cap is untouched by the Veo policy
  assert.throws(()=>validateRequest({schemaVersion:1,kind:"video",prompt:"A kite",resolution:"1080p"},{...open,maxResolution:"720p"}),/MAX_VIDEO_RESOLUTION/);
});
test("a last frame needs Veo and a first frame, and frames are PNG or JPEG",()=>{
  const req=validateRequest({...base,reference_image_uri:frame,last_frame_image_uri:frame,aspect_ratio:"9:16"},open);
  assert.equal(req.last_frame_image_uri,frame); assert.equal(req.aspect_ratio,"9:16");
  assert.throws(()=>validateRequest({...base,last_frame_image_uri:frame}),/first frame/);
  assert.throws(()=>validateRequest({schemaVersion:1,kind:"video",prompt:"A kite",reference_image_uri:frame,last_frame_image_uri:frame}),/Veo model/);
  assert.throws(()=>validateRequest({...base,reference_image_uri:frame.replace(".png",".webp")}),/PNG or JPEG/);
  assert.throws(()=>validateRequest({...base,reference_image_uri:"https://example.com/a.png"}),/Cloudinary/);
  assert.throws(()=>validateRequest({...base,kind:"video_edit",source_video_uri:"gs://example-bucket/a.mp4"}),/Omni/);
  assert.throws(()=>validateRequest({...base,preserve_audio:true}),/video_edit/);
});
test("the Veo request carries both frames, silent, one sample, in us-central1",()=>{
  const req=validateRequest({...base,reference_image_uri:frame,last_frame_image_uri:frame,resolution:"1080p"},open);
  const img={type:"image",data:"AA==",mime_type:"image/png"};
  const body=buildVeoRequest(req,img,img);
  assert.deepEqual(body.instances,[{prompt:base.prompt,image:{bytesBase64Encoded:"AA==",mimeType:"image/png"},lastFrame:{bytesBase64Encoded:"AA==",mimeType:"image/png"}}]);
  assert.deepEqual(body.parameters,{aspectRatio:"16:9",durationSeconds:8,resolution:"1080p",sampleCount:1,generateAudio:false});
  assert.deepEqual(veoFrame({uri:"gs://example-bucket/a.jpg",mime_type:"image/jpeg"}),{gcsUri:"gs://example-bucket/a.jpg",mimeType:"image/jpeg"});
  assert.throws(()=>veoFrame({data:"AA==",mime_type:"image/webp"}),/PNG or JPEG/);
  assert.throws(()=>buildVeoRequest(req,img,null),/Missing/);
  assert.deepEqual(buildVeoRequest(validateRequest(base)).instances,[{prompt:base.prompt}]);
  assert.equal(veoUrl("my-project","veo-3.1-generate-001","predictLongRunning"),
    "https://us-central1-aiplatform.googleapis.com/v1/projects/my-project/locations/us-central1/publishers/google/models/veo-3.1-generate-001:predictLongRunning");
});
test("a finished operation yields inline video, and failures say why",()=>{
  assert.deepEqual(veoVideo({done:true,response:{videos:[{bytesBase64Encoded:"AAAA",mimeType:"video/mp4"}]}}),{data:"AAAA",mime_type:"video/mp4"});
  assert.throws(()=>veoVideo({done:true,error:{message:"quota"}}),/quota/);
  assert.throws(()=>veoVideo({done:true,response:{raiMediaFilteredCount:1,raiMediaFilteredReasons:["blocked"]}}),/filtered.*blocked/);
  assert.throws(()=>veoVideo({done:true,response:{videos:[{gcsUri:"gs://b/x.mp4"}]}}),/Cloud Storage/);
  assert.throws(()=>veoVideo({done:true,response:{}}),/without a video/);
});
test("Nano Banana 3 stills may be 2K; the other image models stay at 1K",()=>{
  const img={schemaVersion:1,kind:"image",prompt:"A calm sea",aspect_ratio:"16:9"};
  assert.equal(validateRequest({...img,model:"gemini-nano-banana-3",image_size:"2K"}).image_size,"2K");
  assert.equal(validateRequest({...img,model:"gemini-nano-banana-3"}).image_size,"1K");
  assert.throws(()=>validateRequest({...img,model:"gemini-nano-banana-3",image_size:"4K"}),/1K/);
  assert.throws(()=>validateRequest({...img,model:"gemini-3.1-flash-image",image_size:"2K"}),/1K/);
  assert.throws(()=>validateRequest({...img,last_frame_image_uri:frame}),/Veo model|Video fields/);
});
test("Veo frames may be files committed under refs/, read from the checkout as JPEG or PNG",async()=>{
  const {readRepoReference}=await import("../src/reference-image.mjs");
  const r=validateRequest({...base,duration_seconds:8,resolution:"1080p",reference_image_uri:"refs/seaside/oak-terrace.jpg",last_frame_image_uri:"refs/seaside/oak-terrace.jpg"},open);
  assert.equal(r.reference_image_uri,"refs/seaside/oak-terrace.jpg");
  assert.throws(()=>validateRequest({...base,reference_image_uri:"refs/../secret.png"},open));
  assert.throws(()=>validateRequest({...base,reference_image_uri:"src/cli.png"},open));
  assert.throws(()=>validateRequest({...base,reference_image_uri:"refs/peek/x.webp"},open),/PNG or JPEG/);
  const f=await readRepoReference(r.reference_image_uri);
  assert.equal(f.mime_type,"image/jpeg");
  const body=buildVeoRequest(r,f,f);
  assert.equal(body.instances[0].image.bytesBase64Encoded,body.instances[0].lastFrame.bytesBase64Encoded);
});
