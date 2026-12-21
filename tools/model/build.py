"""Builds the Seal on-device AI bundle (CLIP ViT-B/32, int8) and checks the tokenizer port."""
import hashlib, json, os, re, shutil, zipfile
import numpy as np
import onnxruntime as ort
from huggingface_hub import hf_hub_download

REPO = "Xenova/clip-vit-base-patch32"
FILES = {"vision.onnx": "onnx/vision_model_quantized.onnx", "text.onnx": "onnx/text_model_quantized.onnx",
         "vocab.json": "vocab.json", "merges.txt": "merges.txt"}
os.makedirs("out/bundle", exist_ok=True)
for name, src in FILES.items():
    shutil.copy(hf_hub_download(REPO, src), f"out/bundle/{name}")
    print(name, os.path.getsize(f"out/bundle/{name}"))

# --- tokenizer port (mirrors ClipTokenizer.kt) ---
def bytes_to_unicode():
    bs = list(range(ord("!"), ord("~") + 1)) + list(range(ord("¡"), ord("¬") + 1)) + list(range(ord("®"), ord("ÿ") + 1))
    cs = bs[:]
    n = 0
    for b in range(256):
        if b not in bs:
            bs.append(b); cs.append(256 + n); n += 1
    return dict(zip(bs, map(chr, cs)))
BE = bytes_to_unicode()
vocab = json.load(open("out/bundle/vocab.json"))
merges = open("out/bundle/merges.txt", encoding="utf-8").read().strip().split("\n")[1:49152 - 256 - 2 + 1]
ranks = {tuple(m.split()): i for i, m in enumerate(merges)}
PAT = re.compile(r"<\|startoftext\|>|<\|endoftext\|>|'s|'t|'re|'ve|'m|'ll|'d|[^\W\d_]+|\d|[^\s\w]+|_+", re.I)
def bpe(tok):
    word = list(tok[:-1]) + [tok[-1] + "</w>"]
    while len(word) > 1:
        best = None
        for i in range(len(word) - 1):
            r = ranks.get((word[i], word[i + 1]))
            if r is not None and (best is None or r < best[0]):
                best = (r, i)
        if best is None:
            break
        a, b = word[best[1]], word[best[1] + 1]
        out, i = [], 0
        while i < len(word):
            if i < len(word) - 1 and word[i] == a and word[i + 1] == b:
                out.append(a + b); i += 2
            else:
                out.append(word[i]); i += 1
        word = out
    return word
def encode(text):
    text = " ".join(text.split()).lower()
    ids = [49406]
    for t in PAT.findall(text):
        t = "".join(BE[b] for b in t.encode("utf-8"))
        ids += [vocab[p] for p in bpe(t) if p in vocab]
    return (ids[:76] + [49407])

from transformers import CLIPTokenizer
ref = CLIPTokenizer.from_pretrained("openai/clip-vit-base-patch32")
tests = ["a photo of a dog", "Beach at SUNSET!!", "red dress, bedroom", "IMG_2041 selfie", "close-up portrait in low light", "two people kissing", "café über naïve 3d"]
bad = 0
for t in tests:
    mine, theirs = encode(t), ref(t)["input_ids"]
    print("OK " if mine == theirs else "BAD", t, mine, theirs)
    bad += mine != theirs
assert bad == 0, "tokenizer port mismatch"

# --- run both models once ---
so = ort.SessionOptions()
vis = ort.InferenceSession("out/bundle/vision.onnx", so)
txt = ort.InferenceSession("out/bundle/text.onnx", so)
for s, n in ((vis, "vision"), (txt, "text")):
    print(n, "inputs", [(i.name, i.shape, i.type) for i in s.get_inputs()], "outputs", [(o.name, o.shape) for o in s.get_outputs()])
feeds = {}
ids = np.array([encode("a photo of a dog")], dtype=np.int64)
for i in txt.get_inputs():
    feeds[i.name] = ids if "ids" in i.name else np.ones_like(ids)
t_out = dict(zip([o.name for o in txt.get_outputs()], txt.run(None, feeds)))
print({k: v.shape for k, v in t_out.items()})
v_out = dict(zip([o.name for o in vis.get_outputs()], vis.run(None, {vis.get_inputs()[0].name: np.random.rand(1, 3, 224, 224).astype(np.float32)})))
print({k: v.shape for k, v in v_out.items()})

# --- deterministic zip ---
zpath = "out/seal-ai-model.zip"
with zipfile.ZipFile(zpath, "w", zipfile.ZIP_STORED) as z:
    for name in sorted(FILES):
        zi = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
        z.writestr(zi, open(f"out/bundle/{name}", "rb").read())
h = hashlib.sha256(open(zpath, "rb").read()).hexdigest()
print("SHA256", h, os.path.getsize(zpath))
open("out/notes.md", "w").write(f"Seal on-device AI model (CLIP ViT-B/32, int8). Download on your phone, then add it in Seal under Settings.\n\nSHA-256: {h}\n")
