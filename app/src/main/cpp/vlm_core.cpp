#include <algorithm>
#include "vlm_core.h"
#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"
#include <atomic>
#include <cstdio>
#include <cstring>

struct Vlm {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    mtmd_context * mctx = nullptr;
    const llama_vocab * vocab = nullptr;
    int n_batch = 512;
};

static std::atomic<bool> g_abort{false};
static bool abort_cb(void *) { return g_abort.load(); }
void vlm_abort(bool on) { g_abort.store(on); }
static std::atomic<int> g_progress{0};
int vlm_progress() { return g_progress.load(); }

static void quiet_log(enum ggml_log_level level, const char * text, void *) {
    if (level >= GGML_LOG_LEVEL_WARN) fputs(text, stderr);
}

Vlm * vlm_load(const char * model_path, const char * mmproj_path, int n_threads, int n_ctx) {
    static bool inited = false;
    if (!inited) {
        llama_log_set(quiet_log, nullptr);
        mtmd_log_set(quiet_log, nullptr);
        llama_backend_init();
        inited = true;
    }
    auto * v = new Vlm();
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    mp.load_mode = LLAMA_LOAD_MODE_MMAP;
    v->model = llama_model_load_from_file(model_path, mp);
    if (!v->model) { delete v; return nullptr; }
    v->vocab = llama_model_get_vocab(v->model);

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = n_ctx;
    cp.n_batch = v->n_batch;
    cp.n_ubatch = v->n_batch;
    cp.n_threads = n_threads;
    cp.n_threads_batch = n_threads;
    v->ctx = llama_init_from_model(v->model, cp);
    if (!v->ctx) { vlm_free(v); return nullptr; }
    llama_set_abort_callback(v->ctx, abort_cb, nullptr);

    mtmd_context_params mcp = mtmd_context_params_default();
    mcp.use_gpu = false;
    mcp.n_threads = n_threads;
    mcp.print_timings = false;
    mcp.warmup = false;
    v->mctx = mtmd_init_from_file(mmproj_path, v->model, mcp);
    if (!v->mctx) { vlm_free(v); return nullptr; }
    return v;
}

static std::string piece(const llama_vocab * vocab, llama_token t) {
    char buf[256];
    int n = llama_token_to_piece(vocab, t, buf, sizeof(buf), 0, false);
    if (n < 0) return "";
    return std::string(buf, n);
}

std::string vlm_run(Vlm * v, const std::string & system, const std::string & prompt,
                    const VlmImage * img, int max_tokens, float temp, uint32_t seed) {
    if (!v) return "";
    g_abort.store(false);
    g_progress.store(2);
    llama_memory_clear(llama_get_memory(v->ctx), true);

    // Use the model's own chat template, so the same engine serves any describer model.
    std::string user = img ? std::string(mtmd_default_marker()) + "\n" + prompt : prompt;
    std::string text;
    {
        llama_chat_message msgs[2];
        size_t n = 0;
        if (!system.empty()) msgs[n++] = { "system", system.c_str() };
        msgs[n++] = { "user", user.c_str() };
        const char * tmpl = llama_model_chat_template(v->model, nullptr);
        std::vector<char> buf(user.size() + system.size() + 1024);
        int32_t len = tmpl ? llama_chat_apply_template(tmpl, msgs, n, true, buf.data(), (int32_t) buf.size()) : -1;
        if (len > (int32_t) buf.size()) {
            buf.resize(len + 1);
            len = llama_chat_apply_template(tmpl, msgs, n, true, buf.data(), (int32_t) buf.size());
        }
        if (len > 0) {
            text.assign(buf.data(), len);
        } else {
            // SmolVLM style fallback
            text = "<|im_start|>" + (system.empty() ? std::string() : system + "\n") + "User:" + user +
                   "<end_of_utterance>\nAssistant:";
        }
    }
    mtmd_bitmap * bmp = nullptr;
    if (img) {
        bmp = mtmd_bitmap_init(img->w, img->h, img->rgb.data());
        if (!bmp) return "";
    }
    mtmd_input_text in;
    in.text = text.c_str();
    in.text_len = text.size();
    in.add_special = true;
    in.parse_special = true;
    mtmd_input_chunks * chunks = mtmd_input_chunks_init();
    const mtmd_bitmap * bmps[1] = { bmp };
    int32_t rc = mtmd_tokenize(v->mctx, chunks, &in, bmp ? bmps : nullptr, bmp ? 1 : 0);
    if (bmp) mtmd_bitmap_free(bmp);
    if (rc != 0) { mtmd_input_chunks_free(chunks); return ""; }

    g_progress.store(5);
    llama_pos n_past = 0;
    rc = mtmd_helper_eval_chunks(v->mctx, v->ctx, chunks, 0, 0, v->n_batch, true, &n_past);
    mtmd_input_chunks_free(chunks);
    if (rc != 0 || g_abort.load()) return "";
    g_progress.store(55);

    llama_sampler_chain_params sp = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sp);
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(v->vocab), 64, 1.1f, 0.0f, 0.0f));
    if (temp <= 0.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(seed));
    }

    std::string out;
    for (int i = 0; i < max_tokens; i++) {
        if (g_abort.load()) break;
        llama_token t = llama_sampler_sample(smpl, v->ctx, -1);
        if (llama_vocab_is_eog(v->vocab, t)) break;
        out += piece(v->vocab, t);
        // reading the picture is about half the work; a caption runs to roughly 120 tokens
        g_progress.store(55 + std::min(43, i * 43 / 120));
        static const std::string stop = "<end_of_utterance>";
        if (out.size() >= stop.size() && out.compare(out.size() - stop.size(), stop.size(), stop) == 0) {
            out.resize(out.size() - stop.size());
            break;
        }
        llama_token one = t;
        if (llama_decode(v->ctx, llama_batch_get_one(&one, 1)) != 0) break;
    }
    llama_sampler_free(smpl);
    g_progress.store(100);
    return out;
}

void vlm_free(Vlm * v) {
    if (!v) return;
    if (v->mctx) mtmd_free(v->mctx);
    if (v->ctx) llama_free(v->ctx);
    if (v->model) llama_model_free(v->model);
    delete v;
}
