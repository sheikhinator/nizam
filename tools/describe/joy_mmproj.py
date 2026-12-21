"""Write JoyCaption's vision tower + projector as a llama.cpp mmproj file.

JoyCaption is LLaVA-style: SigLIP so400m (384px) -> 2-layer MLP -> Llama 3.1 8B.
llama.cpp's stock converter only handles the pixtral flavour of LlavaForConditionalGeneration,
so this registers a small SigLIP+MLP converter and then runs the normal converter.

usage: python joy_mmproj.py <llama.cpp dir> <model dir> <out.gguf> <outtype>
"""
import json
import sys
from pathlib import Path

llama_dir, model_dir, out_file, outtype = sys.argv[1:5]
sys.path.insert(0, llama_dir)
sys.path.insert(0, str(Path(llama_dir) / "gguf-py"))

import convert_hf_to_gguf  # noqa: E402
import conversion.llava  # noqa: E402,F401  (registers the stock class first, so ours replaces it)
from conversion.base import MmprojModel, ModelBase, ModelType, gguf  # noqa: E402

cfg = json.loads((Path(model_dir) / "config.json").read_text())
vcfg = cfg["vision_config"]
n_layers = vcfg["num_hidden_layers"]
feat = cfg.get("vision_feature_layer", -2)
assert isinstance(feat, int) and feat < 0, f"unexpected vision_feature_layer {feat}"
strategy = cfg.get("vision_feature_select_strategy", "full")
assert strategy in ("full", "default"), strategy
used = n_layers + 1 + feat          # encoder layers that feed the projector
keep = used + 1                     # llama.cpp's llava graph runs block_count - 1 layers
print(f"vision layers={n_layers} feature_layer={feat} used={used} strategy={strategy} act={vcfg.get('hidden_act')}")


class JoyVision(MmprojModel):
    def set_gguf_parameters(self):
        self.hparams["num_hidden_layers"] = keep
        super().set_gguf_parameters()
        self.gguf_writer.add_clip_projector_type("mlp")
        self.gguf_writer.add_vision_attention_layernorm_eps(self.hparams.get("layer_norm_eps", 1e-6))
        # SigLIP uses tanh-approximated GELU, which is what ggml_gelu computes
        self.gguf_writer.add_vision_use_gelu(True)

    def tensor_force_quant(self, name, new_name, bid, n_dims):
        if ".embeddings." in name or "position" in name:
            return gguf.GGMLQuantizationType.F32
        return super().tensor_force_quant(name, new_name, bid, n_dims)

    @classmethod
    def filter_tensors(cls, item):
        name, gen = item
        if not name.startswith(("multi_modal_projector.", "vision_tower.")):
            return None
        # HF takes hidden_states[feature_layer] before the final norm, and SigLIP's pooling head is unused
        if "post_layernorm" in name or ".head." in name:
            return None
        if ".encoder.layers." in name:
            bid = int(name.split(".encoder.layers.")[1].split(".")[0])
            if bid >= keep:
                return None
        name = name.replace("multi_modal_projector.linear_1.", "multi_modal_projector.linear_0.")
        return super().filter_tensors((name, gen))

    def modify_tensors(self, data_torch, name, bid):
        if name.startswith("multi_modal_projector.linear_0."):
            yield (f"mm.0.{name.rsplit('.', 1)[1]}", data_torch)
            return
        if name.startswith("multi_modal_projector.linear_2."):
            yield (f"mm.2.{name.rsplit('.', 1)[1]}", data_torch)
            return
        yield from super().modify_tensors(data_torch, name, bid)


import conversion as _conv  # noqa: E402
for _a in ("LlavaForConditionalGeneration", "SiglipVisionModel"):
    ModelBase._model_classes[ModelType.MMPROJ][_a] = JoyVision
    _conv.MMPROJ_MODEL_MAP[_a] = "llava"  # already imported, so the lookup keeps our class
sys.argv = ["convert_hf_to_gguf.py", model_dir, "--mmproj", "--outtype", outtype, "--outfile", out_file]
convert_hf_to_gguf.main()
