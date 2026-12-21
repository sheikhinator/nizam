#!/usr/bin/env bash
# Builds the Seal describer from Huihui Qwen3-VL 4B Instruct (abliterated), tests it with the app's own
# engine and prompts on safe sample pictures, and publishes it in parts under GitHub's 2 GB file limit.
set -euo pipefail
LLAMA_COMMIT=d0a75b311e636c2aee571ba7ef0b555a60370523
REPO=huihui-ai/Huihui-Qwen3-VL-4B-Instruct-abliterated
Q=Q4_K_M
W=/mnt/work
OUT=$PWD/out
HERE=$PWD/tools/describe
P=$PWD/app/src/main/assets/describe
mkdir -p $W $OUT
cd $W

git clone -q https://github.com/ggml-org/llama.cpp.git llama.cpp
git -C llama.cpp checkout -q $LLAMA_COMMIT

python - <<PY
from huggingface_hub import snapshot_download, HfApi
p = snapshot_download("$REPO", local_dir="$W/hf", allow_patterns=["*.json", "*.safetensors", "*.txt", "*.model", "*.jinja", "README.md", "LICENSE*"])
info = HfApi().model_info("$REPO")
open("$W/hf_rev", "w").write(info.sha)
lic = (info.card_data or {}).get("license") if info.card_data else None
open("$W/hf_license", "w").write(str(lic))
print("downloaded", info.sha, "license", lic)
PY
python -c "import json;c=json.load(open('$W/hf/config.json'));print(c.get('architectures'))"

cmake -S llama.cpp -B qbuild -G Ninja -DCMAKE_BUILD_TYPE=Release -DLLAMA_OPENSSL=OFF -DLLAMA_BUILD_TESTS=OFF \
  -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_SERVER=OFF -DGGML_NATIVE=ON > /dev/null
cmake --build qbuild --target llama-quantize -j4 > /dev/null
cmake -S $HERE/../../app/src/main/cpp -B vbuild -G Ninja -DCMAKE_BUILD_TYPE=Release -DLLAMA_SRC_DIR=$W/llama.cpp -DGGML_NATIVE=ON > /dev/null
cmake --build vbuild --target vlm_test -j4 > /dev/null

python llama.cpp/convert_hf_to_gguf.py $W/hf --outtype f16 --outfile $W/qwen-f16.gguf 2>&1 | tail -2
python llama.cpp/convert_hf_to_gguf.py $W/hf --mmproj --outtype f16 --outfile $W/mmproj.gguf 2>&1 | tail -2
rm -rf $W/hf
./qbuild/bin/llama-quantize $W/qwen-f16.gguf $W/qwen-$Q.gguf $Q 4 > /dev/null 2>&1
rm -f $W/qwen-f16.gguf
M=$W/qwen-$Q.gguf
MM=$W/mmproj.gguf
ls -la $W/*.gguf

# safe sample pictures, plus a 2x2 grid of them like the app sends for a video
python - <<PY
from PIL import Image
import urllib.request
srcs = ["$W/llama.cpp/tools/mtmd/test-1.jpeg"]
for u in ["http://images.cocodataset.org/val2017/000000000632.jpg", "http://images.cocodataset.org/val2017/000000039769.jpg",
          "http://images.cocodataset.org/val2017/000000000139.jpg"]:
    try:
        f = "$W/" + u.rsplit("/", 1)[1]; urllib.request.urlretrieve(u, f); srcs.append(f)
    except Exception as e:
        print("skip", u, e)
ims = []
for i, s in enumerate(srcs[:3]):
    im = Image.open(s).convert("RGB"); im.thumbnail((512, 512)); im.save(f"$W/photo{i}.ppm"); ims.append(Image.open(s).convert("RGB"))
cells = [im.resize((384, 216)) for im in (ims + ims)[:4]]
g = Image.new("RGB", (768, 432))
for i, c in enumerate(cells): g.paste(c, ((i % 2) * 384, (i // 2) * 216))
g.save("$W/grid.ppm")
PY

echo "=== model $(stat -c %s $M) bytes + mmproj $(stat -c %s $MM) bytes"
VLM_SYS=$P/system.txt VLM_PROMPT=$P/photo.txt ./vbuild/vlm_test $M $MM 4 $W/photo*.ppm | tee $OUT/test-photo.txt || true
VLM_SYS=$P/system.txt VLM_PROMPT=$P/video.txt ./vbuild/vlm_test $M $MM 4 $W/grid.ppm | tee $OUT/test-video.txt || true

TAG="seal-ai-describe-$(cat $HERE/VERSION)"
gh release delete "$TAG" --repo "$GITHUB_REPOSITORY" -y --cleanup-tag || true
cat $MM $M | split -b 1900M -d -a 1 - $OUT/seal-describer-qwen4b.part
for p in $OUT/seal-describer-qwen4b.part*; do mv "$p" "$p.bin"; done
{
  echo "# Seal describer: Qwen3-VL 4B (abliterated)"
  echo "From $REPO @ $(cat $W/hf_rev) (license: $(cat $W/hf_license)), converted with llama.cpp $LLAMA_COMMIT, $Q."
  echo ""
  echo "mmproj_bytes=$(stat -c %s $MM)"
  for p in $OUT/seal-describer-qwen4b.part*.bin; do echo "$(basename $p) bytes=$(stat -c %s $p) sha=$(sha256sum $p | cut -d' ' -f1)"; done
  echo ""
  echo '```'; cat $OUT/test-photo.txt $OUT/test-video.txt; echo '```'
} > $OUT/notes.md
cat $OUT/notes.md
gh release create "$TAG" $OUT/seal-describer-qwen4b.part*.bin --repo "$GITHUB_REPOSITORY" --target "$GITHUB_SHA" \
  --title "Seal describer $(cat $HERE/VERSION): Qwen3-VL 4B" --notes-file $OUT/notes.md --latest=false
