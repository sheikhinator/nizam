#!/usr/bin/env bash
# Builds the Seal video describer (JoyCaption Beta One) in several sizes, tests each one on safe sample
# pictures, and splits every size into parts under GitHub's 2 GB file limit.
set -euo pipefail
LLAMA_COMMIT=d0a75b311e636c2aee571ba7ef0b555a60370523
REPO=fancyfeast/llama-joycaption-beta-one-hf-llava
W=/mnt/work
OUT=$PWD/out
HERE=$PWD/tools/describe
mkdir -p $W $OUT
cd $W

git clone -q https://github.com/ggml-org/llama.cpp.git llama.cpp
git -C llama.cpp checkout -q $LLAMA_COMMIT

python - <<PY
from huggingface_hub import snapshot_download, HfApi
p = snapshot_download("$REPO", local_dir="$W/hf", allow_patterns=["*.json", "*.safetensors", "*.txt", "*.model"])
info = HfApi().model_info("$REPO")
open("$W/hf_rev", "w").write(info.sha)
print("downloaded", info.sha)
PY
python -c "import json;c=json.load(open('$W/hf/config.json'));print({k:v for k,v in c.items() if k!='text_config' and k!='vision_config'});print('vision',{k:c['vision_config'].get(k) for k in ['model_type','image_size','patch_size','num_hidden_layers','hidden_size','hidden_act']})"

# llama.cpp tools: quantize + imatrix
cmake -S llama.cpp -B qbuild -G Ninja -DCMAKE_BUILD_TYPE=Release -DLLAMA_OPENSSL=OFF -DLLAMA_BUILD_TESTS=OFF \
  -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_SERVER=OFF -DGGML_NATIVE=ON > /dev/null
cmake --build qbuild --target llama-quantize llama-imatrix -j4 > /dev/null
# the app's own describer engine, for the test
cmake -S $HERE/../../app/src/main/cpp -B vbuild -G Ninja -DCMAKE_BUILD_TYPE=Release -DLLAMA_SRC_DIR=$W/llama.cpp -DGGML_NATIVE=ON > /dev/null
cmake --build vbuild --target vlm_test -j4 > /dev/null

python llama.cpp/convert_hf_to_gguf.py $W/hf --outtype f16 --outfile $W/joy-f16.gguf 2>&1 | tail -3
python $HERE/joy_mmproj.py $W/llama.cpp $W/hf $W/mmproj-q8.gguf q8_0 2>&1 | tail -5
rm -rf $W/hf
ls -la $W/*.gguf

# calibration so the 2-3 bit sizes keep their quality
(cd $W && python $HERE/calib.py)
# measured on an 8-bit copy, which fits in the runner's memory and runs much faster
./qbuild/bin/llama-quantize $W/joy-f16.gguf $W/joy-q8.gguf Q8_0 4 > /dev/null 2>&1
./qbuild/bin/llama-imatrix -m $W/joy-q8.gguf -f $W/calib.txt -o $W/imatrix.gguf -c 512 --chunks 40 -t 4 2>&1 | tail -3
rm -f $W/joy-q8.gguf

# safe sample pictures for the check
python - <<PY
from PIL import Image
import urllib.request
srcs = ["$W/llama.cpp/tools/mtmd/test-1.jpeg"]
for u in ["http://images.cocodataset.org/val2017/000000000632.jpg", "http://images.cocodataset.org/val2017/000000039769.jpg"]:
    try:
        f = "$W/" + u.rsplit("/", 1)[1]; urllib.request.urlretrieve(u, f); srcs.append(f)
    except Exception as e:
        print("skip", u, e)
for i, s in enumerate(srcs):
    im = Image.open(s).convert("RGB"); im.thumbnail((384, 384)); im.save(f"$W/sample{i}.ppm")
print(len(srcs), "samples")
PY

TAG="seal-ai-describe-$(cat $HERE/VERSION)"
gh release delete "$TAG" --repo "$GITHUB_REPOSITORY" -y --cleanup-tag || true
echo "# Seal video describer" > $OUT/notes.md
echo "JoyCaption Beta One ($REPO @ $(cat $W/hf_rev)), converted with llama.cpp $LLAMA_COMMIT." >> $OUT/notes.md
echo "" >> $OUT/notes.md
MM=$W/mmproj-q8.gguf
FIRST=1
# smallest first; each size is published the moment it is ready
for Q in IQ2_XXS IQ2_M; do
  M=$W/joy-$Q.gguf
  ./qbuild/bin/llama-quantize --imatrix $W/imatrix.gguf $W/joy-f16.gguf $M $Q 4 > /dev/null 2>&1
  echo "=== $Q $(stat -c %s $M) bytes + mmproj $(stat -c %s $MM) bytes"
  ./vbuild/vlm_test $M $MM 4 $W/sample*.ppm | tee $OUT/test-$Q.txt || true
  # pack: [mmproj][model], split into 1900 MiB parts
  cat $MM $M | split -b 1900M -d -a 1 - $OUT/seal-describer-$Q.part
  for p in $OUT/seal-describer-$Q.part*; do mv "$p" "$p.bin"; done
  rm -f $M
  {
    echo "## $Q"
    echo "mmproj_bytes=$(stat -c %s $MM) mmproj_sha=$(sha256sum $MM | cut -d' ' -f1)"
    for p in $OUT/seal-describer-$Q.part*.bin; do echo "$(basename $p) bytes=$(stat -c %s $p) sha=$(sha256sum $p | cut -d' ' -f1)"; done
    echo ""
  } | tee -a $OUT/notes.md
  cat $OUT/test-$Q.txt >> $OUT/notes.md
  echo "" >> $OUT/notes.md
  if [ $FIRST = 1 ]; then
    gh release create "$TAG" $OUT/seal-describer-$Q.part*.bin --repo "$GITHUB_REPOSITORY" --target "$GITHUB_SHA" \
      --title "Seal video describer $(cat $HERE/VERSION)" --notes-file $OUT/notes.md --latest=false
    FIRST=0
  else
    gh release upload "$TAG" $OUT/seal-describer-$Q.part*.bin --repo "$GITHUB_REPOSITORY"
    gh release edit "$TAG" --repo "$GITHUB_REPOSITORY" --notes-file $OUT/notes.md
  fi
  rm -f $OUT/seal-describer-$Q.part*.bin
done
