#!/usr/bin/env node
import {readFile,writeFile,mkdir} from "node:fs/promises";
import {join} from "node:path";
import {validateRequest,validateJobId,imageParts,videoPart,audioPart,musicText,musicRequestVariants,responseShape,isVeo} from "./schema.mjs";
import {veoUrl,buildVeoRequest,veoVideo} from "./veo.mjs";
import {prepareEditVideoInput,buildEditRequest,remuxOriginalAudio} from "./edit-video.mjs";
import {prepareReferenceImage,readRepoReference,buildVideoRequest,buildImageRequest,referenceToGeminiPart} from "./reference-image.mjs";
function arg(k,d){const n=process.argv.indexOf("--"+k);return n<0?d:process.argv[n+1];}
function fail(m){throw Error(m);}
async function post(url,payload){
  const {GoogleAuth}=await import("google-auth-library");
  const auth=new GoogleAuth({scopes:["https://www.googleapis.com/auth/cloud-platform"]});
  const client=await auth.getClient();
  const t=await client.getAccessToken();
  if(!t.token) fail("No Google Cloud OAuth token from ADC");
  const r=await fetch(url,{method:"POST",headers:{Authorization:"Bearer "+t.token,"Content-Type":"application/json"},body:JSON.stringify(payload),signal:AbortSignal.timeout(10*60*1000)});
  const data=await r.json().catch(()=>({}));
  if(!r.ok) fail("Google Cloud HTTP "+r.status+": "+String(data.error?.message??"Unknown").slice(0,400));
  return data;
}
function outputBytes(base64){
  if(typeof base64!=="string"||!base64.length||base64.length>70_000_000) fail("Invalid or oversized inline media");
  const buffer=Buffer.from(base64,"base64");
  if(!buffer.length||buffer.length>52_000_000) fail("Empty or oversized generated media");
  return buffer;
}
async function generate(req,project){
  if(typeof project!=="string" || !/^[a-z][a-z0-9-]{4,62}$/.test(project)) fail("Missing/invalid GCP_PROJECT_ID");
  if(req.kind==="image"){
    const url="https://aiplatform.googleapis.com/v1/projects/"+project+"/locations/global/publishers/google/models/"+req.model+":generateContent";
    const refs=[];
    for(const source of req.reference_images??[]) refs.push(await referenceToGeminiPart(source));
    const r=await post(url,buildImageRequest(req,refs));
    const p=imageParts(r)[0]?.inlineData;
    if(!p) fail("Image model returned no supported image");
    return {bytes:outputBytes(p.data),mime:p.mimeType,usage:r.usageMetadata?.totalTokenCount??null};
  }
  if(req.kind==="music"){
    // Lyria runs on the Interactions API, global location only.
    const notes=[];
    for(const variant of musicRequestVariants(req)){
      let r;
      try{ r=await post("https://aiplatform.googleapis.com/"+variant.api+"/projects/"+project+"/locations/global/interactions",variant.body); }
      catch(e){
        // A rejected layout (400/404) generated nothing, so the next layout is safe to try. Anything else stops the job.
        if(!/^Google Cloud HTTP (400|404):/.test(e.message)) throw e;
        notes.push(variant.name+": "+e.message.slice(0,160));
        continue;
      }
      const p=audioPart(r);
      if(p) return {bytes:outputBytes(p.data),mime:p.mime_type??"audio/mpeg",usage:r.usage?.total_tokens??null,interaction_id:r.id??null,text:musicText(r)||null,request_layout:variant.name};
      const shape=JSON.stringify(responseShape(r)).slice(0,1200);
      notes.push(variant.name+": no audio "+shape);
      // Output without audio means the model ran; do not send (and pay for) the same song again.
      if(Array.isArray(r?.steps)&&r.steps.length){ const e=Error("Lyria returned output without audio"); e.shape=notes.join(" | ").slice(0,3000); throw e; }
    }
    const e=Error("Lyria returned no inline audio for any request layout"); e.shape=notes.join(" | ").slice(0,3000); throw e;
  }
  if(isVeo(req.model)){
    const frame=src=>src.startsWith("refs/")?readRepoReference(src):prepareReferenceImage(src);
    const first=req.reference_image_uri?await frame(req.reference_image_uri):null;
    const last=req.last_frame_image_uri?await frame(req.last_frame_image_uri):null;
    const started=await post(veoUrl(project,req.model,"predictLongRunning"),buildVeoRequest(req,first,last));
    if(typeof started.name!=="string") fail("Veo returned no operation name");
    // Generation takes a few minutes. Polling is free; the job is billed once, when the video is produced.
    for(let i=0;i<108;i++){
      await new Promise(r=>setTimeout(r,10_000));
      const op=await post(veoUrl(project,req.model,"fetchPredictOperation"),{operationName:started.name});
      if(!op.done) continue;
      const v=veoVideo(op);
      return {bytes:outputBytes(v.data),mime:v.mime_type,usage:null,interaction_id:started.name.split("/").pop()};
    }
    fail("Veo did not finish within 18 minutes (operation "+started.name.split("/").pop()+")");
  }
  const url="https://aiplatform.googleapis.com/v1beta1/projects/"+project+"/locations/global/interactions";
  if(req.kind==="video_edit"){
    const prepared=await prepareEditVideoInput(req);
    try {
      const r=await post(url,buildEditRequest(req,prepared.content));
      if(r.status && r.status!=="completed") fail("Edit status "+r.status+" (interaction "+(r.id??"unknown")+")");
      const part=videoPart(r);
      if(!part) fail("Omni returned no inline edited video");
      let bytes=outputBytes(part.data);
      if(req.preserve_audio && prepared.trimmedPath) bytes=await remuxOriginalAudio(bytes,prepared.trimmedPath);
      return {bytes,mime:part.mime_type??"video/mp4",usage:r.usage?.total_tokens??null,interaction_id:r.id??null};
    }finally{await prepared.cleanup();}
  }
  const reference=req.reference_image_uri?await prepareReferenceImage(req.reference_image_uri):null;
  const r=await post(url,buildVideoRequest(req,reference));
  if(r.status && r.status!=="completed") fail("Video status "+r.status+" (interaction "+(r.id??"unknown")+")");
  const p=videoPart(r);
  if(!p) fail("Omni returned no inline video");
  return {bytes:outputBytes(p.data),mime:p.mime_type??"video/mp4",usage:r.usage?.total_tokens??null,interaction_id:r.id??null};
}
function extension(m){return {"image/png":"png","image/jpeg":"jpg","image/webp":"webp","video/mp4":"mp4","audio/mpeg":"mp3","audio/mp3":"mp3","audio/wav":"wav","audio/x-wav":"wav"}[m]??null;}
async function publish(path,kind,jobId){
  if(!process.env.CLOUDINARY_URL) return null;
  try {
    const {v2:cloudinary}=await import("cloudinary");
    cloudinary.config({secure:true});
    const r=await cloudinary.uploader.upload(path,{resource_type:kind,public_id:"vertex-media-factory/"+jobId+"-"+(process.env.GITHUB_RUN_ID??"local"),overwrite:false});
    return r.secure_url;
  } catch {
    console.error("Cloudinary upload failed; download GitHub artifact instead");
    return null;
  }
}
async function main(){
  const jobId=validateJobId(arg("job-id",process.env.JOB_ID??"local"));
  const outputPath=arg("result","result.json"),outDir=arg("out","out");
  const req=validateRequest(JSON.parse(await readFile(arg("file","request.json"),"utf8")));
  let result={id:jobId,status:"validated",billable:false,mode:req.mode,kind:req.kind,model:req.model};
  if(process.argv.includes("--validate-only")||req.mode==="dry-run"){
    await writeFile(outputPath,JSON.stringify(result,null,2)+"\n");
    console.log("DRY RUN: zero Google Cloud requests");
    return;
  }
  if(!process.env.CLOUDINARY_URL){
    result={...result,status:"failed",error:"Missing Actions Secret CLOUDINARY_URL. Production requires durable Cloudinary delivery because GitHub artifact storage quota is exhausted."};
    await writeFile(outputPath,JSON.stringify(result,null,2)+"\n");
    console.error(result.error);
    process.exitCode=1;
    return; // IMPORTANT: no paid API call without delivery credentials.
  }
  result={...result,billable:true,status:"started"};
  try{
    const item=await generate(req,process.env.GCP_PROJECT_ID);
    const ext=extension(item.mime);
    if(!ext) fail("Unsupported output MIME: "+item.mime);
    await mkdir(outDir,{recursive:true});
    const name=jobId+"."+ext,local=join(outDir,name);
    await writeFile(local,item.bytes);
    // Cloudinary stores audio under the "video" resource type.
    const url=await publish(local,req.kind==="image"?"image":"video",jobId);
    if(!url) fail("Cloudinary upload failed; model request may already have incurred usage charges.");
    result={...result,status:"completed",completed_at:new Date().toISOString(),
      usage_tokens:item.usage,interaction_id:item.interaction_id??null,...(item.text?{model_text:item.text}:{}),...(item.request_layout?{request_layout:item.request_layout}:{}),
      output:{filename:"out/"+name,mime_type:item.mime,bytes:item.bytes.length,...(url?{url}:{})},
      github_run_url:process.env.GITHUB_REPOSITORY&&process.env.GITHUB_RUN_ID
        ?"https://github.com/"+process.env.GITHUB_REPOSITORY+"/actions/runs/"+process.env.GITHUB_RUN_ID:null};
    if(process.env.CLOUDINARY_URL&&!url) result.delivery_warning="Cloudinary delivery failed; use GitHub artifact";
  }catch(e){result={...result,status:"failed",error:String(e.message).slice(0,500),...(e.shape?{response_shape:e.shape}:{})};process.exitCode=1;}
  await writeFile(outputPath,JSON.stringify(result,null,2)+"\n");
  console.log("Job "+jobId+": "+result.status);
  if(result.output?.url) console.log("Media URL: "+result.output.url);
  if(result.status==="failed") console.error(result.error);
  if(result.response_shape) console.error("Response shape: "+result.response_shape);
}
main().catch(e=>{console.error("Factory error: "+e.message);process.exitCode=1;});

