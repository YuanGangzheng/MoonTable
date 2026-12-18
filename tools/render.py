"""Offline rendering: python render.py <path to Kokoro-v1.1-zh model folder>"""
from pathlib import Path
import sys, json, math
import numpy as np
import torch, soundfile as sf
from kokoro import KModel, KPipeline

root = Path(__file__).resolve().parent
weights = Path(sys.argv[1])
out = root.parent / "app/src/main/assets/voice"
out.mkdir(parents=True,exist_ok=True)
lines = json.loads((root / "台词.json").read_text("utf-8"))
torch.set_num_threads(4)
repo = "hexgrad/Kokoro-82M-v1.1-zh"
model = KModel(repo_id=repo, config=str(weights / "config.json"),
               model=str(weights / "kokoro-v1_1-zh.pth")).eval()
pipe = KPipeline(lang_code="z",repo_id=repo,model=model,device="cpu")
def voice(n):
    return torch.load(weights / f"voices/zf_{n:03}.pt",map_location="cpu",weights_only=True)
style = voice(1)*0.72+voice(3)*0.28
durations = {}
rate = 24000
with torch.inference_mode():
    for key, line in lines.items():
        if len(sys.argv) > 2 and key not in sys.argv[2:]:
            durations[key] = math.ceil(1000*sf.info(out / (key+".ogg")).frames/rate)
            continue
        frames = np.concatenate([r.audio.numpy() for r in pipe(line, voice=style, speed=.89)])
        assert len(frames)>7000 and np.isfinite(frames).all() and np.abs(frames).max()>.01
        active = np.flatnonzero(np.abs(frames)>.006)
        x = frames[max(0,active[0]-1500):active[-1]+2600]
        # Lower pitch slightly and soften the edges of edited clips.
        x = np.interp(np.arange(0,len(x),.955),np.arange(len(x)),x)
        ramp = np.linspace(0,1,240)
        x[:240] *= ramp
        x[-240:] *= ramp[::-1]
        x = np.tanh(x * min(2.5, .12 / max(.001,np.sqrt(np.mean(x*x)))))
        x = np.pad(x,(960,1800))
        sf.write(out / (key+".ogg"), x,rate,format="OGG",subtype="VORBIS")
        durations[key] = math.ceil(1000*sf.info(out / (key+".ogg")).frames/rate)
        print(key,durations[key],flush=True)
(out/"captions.json").write_text(json.dumps(lines,ensure_ascii=False,indent=2),"utf-8")
(out/"durations.json").write_text(json.dumps(durations,indent=2),"utf-8")
preview = []
for key in ("sample","night","wolf_open","wolf_discuss","wolf_vote","dawn","out_open","seat_6","out_end"):
    preview += [sf.read(out/(key+".ogg"))[0],np.zeros(5600)]
sf.write(root/"主持试听.wav",np.concatenate(preview),rate)
