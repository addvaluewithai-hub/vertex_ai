// Veo on Vertex AI: a long-running prediction in us-central1 (the only region Google lists for Veo 3.1).
// Request shape: https://docs.cloud.google.com/vertex-ai/generative-ai/docs/video/generate-videos-from-first-and-last-frames
export const VEO_LOCATION="us-central1";
export function veoUrl(project,model,method){
  return "https://"+VEO_LOCATION+"-aiplatform.googleapis.com/v1/projects/"+project+"/locations/"+VEO_LOCATION+"/publishers/google/models/"+model+":"+method;
}
// A prepared reference ({uri} for gs://, {data} for downloaded bytes) as a Veo frame.
export function veoFrame(ref){
  if(!["image/png","image/jpeg"].includes(ref?.mime_type)) throw Error("Veo frames must be PNG or JPEG");
  return ref.uri?{gcsUri:ref.uri,mimeType:ref.mime_type}:{bytesBase64Encoded:ref.data,mimeType:ref.mime_type};
}
// first = opening frame, last = closing frame. The same image in both gives a clip that ends where it starts, so it loops.
export function buildVeoRequest(req,first=null,last=null){
  if(Boolean(req.reference_image_uri)!==Boolean(first) || Boolean(req.last_frame_image_uri)!==Boolean(last)) throw Error("Missing or unexpected Veo frame");
  if(last && !first) throw Error("A last frame needs a first frame");
  return {
    instances:[{prompt:req.prompt,...(first?{image:veoFrame(first)}:{}),...(last?{lastFrame:veoFrame(last)}:{})}],
    // No storageUri: the video comes back inline. No audio: these are silent background loops, and silent output costs less.
    parameters:{aspectRatio:req.aspect_ratio,durationSeconds:req.duration_seconds,resolution:req.resolution,sampleCount:1,generateAudio:false}
  };
}
// The finished operation's video, or an error that says why there is none.
export function veoVideo(op){
  if(op?.error) throw Error("Veo failed: "+String(op.error.message??op.error.code??"unknown").slice(0,300));
  const r=op?.response??{}, v=(r.videos??r.generatedSamples?.map(s=>s.video)??[])[0];
  if(v?.bytesBase64Encoded) return {data:v.bytesBase64Encoded,mime_type:v.mimeType??"video/mp4"};
  if(r.raiMediaFilteredCount) throw Error("Veo filtered the video: "+String((r.raiMediaFilteredReasons??[]).join("; ")||"no reason given").slice(0,300));
  throw Error(v?.gcsUri?"Veo returned a Cloud Storage URI instead of inline bytes":"Veo finished without a video");
}
