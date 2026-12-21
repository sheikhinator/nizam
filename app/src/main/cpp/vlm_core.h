#pragma once
#include <string>
#include <vector>
#include <cstdint>

struct VlmImage {
    int w = 0, h = 0;
    std::vector<uint8_t> rgb; // w*h*3
};

struct Vlm;

// Loads the text model and the vision projector. Weights are memory-mapped.
Vlm * vlm_load(const char * model_path, const char * mmproj_path, int n_threads, int n_ctx);

// Runs one prompt. If img is non-null, it is placed before the prompt.
// Returns the generated text (empty on error).
std::string vlm_run(Vlm * v, const std::string & system, const std::string & prompt,
                    const VlmImage * img, int max_tokens, float temp, uint32_t seed);

void vlm_abort(bool on);
// 0..100 for the run in progress.
int vlm_progress();
void vlm_free(Vlm * v);
