# Seamless loop, exact: frames are blended in numpy (tail of the clip fades into its head), then encoded.
# usage: make-loop.py in.mp4 out.mp4 WxH crf [fade_frames]
import subprocess, sys, numpy as np
src, out, size, crf = sys.argv[1:5]
info=subprocess.run(['ffprobe','-v','error','-select_streams','v:0','-show_entries','stream=width,height,nb_frames','-of','csv=p=0',src],capture_output=True,text=True).stdout.strip().split(',')
W,H,NF=int(info[0]),int(info[1]),int(info[2]); fb=W*H*3
dec=subprocess.Popen(['ffmpeg','-v','error','-i',src,'-f','rawvideo','-pix_fmt','rgb24','-'],stdout=subprocess.PIPE)
fr=[np.frombuffer(dec.stdout.read(fb),np.uint8).reshape(H,W,3) for _ in range(NF)]; dec.wait()
small=np.stack([f[::16,::16].astype(np.float32) for f in fr])  # coarse copy just to choose the fade length
def seam(N):  # step from the last blended frame to the first frame of the loop
    t=N/(N+1); w=t*t*(3-2*t); return float(np.abs(w*small[N-1]+(1-w)*small[-1]-small[N]).mean())
N=int(sys.argv[5]) if len(sys.argv)>5 else min(range(18,31), key=seam)
print(out,'fade frames',N,'step across the loop point (coarse) %.2f'%seam(N))
ow,oh=size.split('x')
enc=subprocess.Popen(['ffmpeg','-v','error','-y','-f','rawvideo','-pix_fmt','rgb24','-s',f'{W}x{H}','-r','24','-i','-','-vf',f'scale={ow}:{oh}:flags=lanczos,format=yuv420p','-an','-c:v','libx264','-preset','slow','-crf',crf,'-x264-params','ipratio=1.0:pbratio=1.0:qcomp=0.8','-movflags','+faststart',out],stdin=subprocess.PIPE)
for i in range(N,NF-N): enc.stdin.write(fr[i].tobytes())
for i in range(N):
    t=(i+1)/(N+1); w=t*t*(3-2*t)  # smoothstep
    enc.stdin.write(np.clip((1-w)*fr[NF-N+i].astype(np.float32)+w*fr[i].astype(np.float32)+.5,0,255).astype(np.uint8).tobytes())
enc.stdin.close(); enc.wait()
