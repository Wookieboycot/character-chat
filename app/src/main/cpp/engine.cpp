#include "engine.h"
#include <algorithm>
#include <chrono>
#include <mutex>

// The library is pinned to one version, so its older one-sequence batch helpers are safe to use.
#pragma GCC diagnostic ignored "-Wdeprecated-declarations"

using Clock = std::chrono::steady_clock;
static double ms_since(Clock::time_point t) {
    return std::chrono::duration<double, std::milli>(Clock::now() - t).count();
}

static constexpr int BATCH = 512;

Engine::~Engine() {
    if (ctx) llama_free(ctx);
    if (model) llama_model_free(model);
}

std::string Engine::load(const std::string & path, int n_ctx, int threads, const std::function<bool(float)> & progress) {
    static std::once_flag once;
    std::call_once(once, [] {
        // Chat text must never end up in the phone's system log.
        llama_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
        llama_backend_init();
    });
    auto mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    mp.load_mode = LLAMA_LOAD_MODE_MMAP;
    mp.progress_callback = [](float v, void * data) { return (*static_cast<const std::function<bool(float)> *>(data))(v); };
    mp.progress_callback_user_data = const_cast<std::function<bool(float)> *>(&progress);
    model = llama_model_load_from_file(path.c_str(), mp);
    if (!model) return "The model file could not be opened";
    vocab = llama_model_get_vocab(model);

    auto cp = llama_context_default_params();
    cp.n_ctx = n_ctx;
    cp.n_batch = BATCH;
    cp.n_ubatch = BATCH;
    cp.n_threads = cp.n_threads_batch = threads;
    cp.type_k = cp.type_v = GGML_TYPE_Q8_0; // half the memory of the default
    cp.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
    cp.abort_callback = [](void * data) { return static_cast<Engine *>(data)->cancelled.load(); };
    cp.abort_callback_data = this;
    ctx = llama_init_from_model(model, cp);
    if (!ctx) return "There was not enough memory to start the model";
    return "";
}

std::vector<llama_token> Engine::tokenize(const std::string & text) const {
    std::vector<llama_token> out(text.size() + 8);
    int n = llama_tokenize(vocab, text.data(), (int) text.size(), out.data(), (int) out.size(), false, true);
    if (n < 0 && n != INT32_MIN) {
        out.resize(-n);
        n = llama_tokenize(vocab, text.data(), (int) text.size(), out.data(), (int) out.size(), false, true);
    }
    out.resize(std::max(n, 0));
    return out;
}

int Engine::count(const std::string & text) const { return (int) tokenize(text).size(); }
int Engine::context_size() const { return (int) llama_n_ctx(ctx); }
void Engine::set_threads(int threads) { llama_set_n_threads(ctx, threads, threads); }
void Engine::forget() { llama_memory_clear(llama_get_memory(ctx), true); past.clear(); }

std::string Engine::generate(const std::string & prompt, const GenParams & p,
                             const std::function<bool(const std::string &)> & on_piece, GenStats & stats) {
    cancelled = false;
    auto tokens = tokenize(prompt);
    if (tokens.empty()) return "There is nothing to reply to";
    if ((int) tokens.size() + p.max_tokens > context_size()) return "The chat is too long for this model";

    // Keep the part of the chat that the model has already read. The last token is always read again,
    // because its result is what the reply starts from.
    size_t keep = 0;
    while (keep < past.size() && keep + 1 < tokens.size() && past[keep] == tokens[keep]) keep++;
    if (keep < past.size() && !llama_memory_seq_rm(llama_get_memory(ctx), 0, (llama_pos) keep, -1)) keep = 0;
    if (keep == 0) forget(); // some model types can't step back, so they start over
    past.resize(keep);

    stats.prompt_tokens = (int) tokens.size();
    stats.reused_tokens = (int) keep;
    auto start = Clock::now();
    for (size_t i = keep; i < tokens.size(); i += BATCH) {
        int n = (int) std::min(tokens.size() - i, (size_t) BATCH);
        int r = llama_decode(ctx, llama_batch_get_one(tokens.data() + i, n));
        if (r != 0) {
            forget();
            stats.stopped = cancelled;
            return cancelled ? "" : "The model failed while reading the chat";
        }
        past.insert(past.end(), tokens.begin() + i, tokens.begin() + i + n);
    }
    stats.prompt_ms = ms_since(start);

    auto * chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (p.repeat != 1.0f) llama_sampler_chain_add(chain, llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 128, p.repeat, 0.0f, 0.0f));
    if (p.top_k > 0) llama_sampler_chain_add(chain, llama_sampler_init_top_k(p.top_k));
    if (p.top_p < 1.0f) llama_sampler_chain_add(chain, llama_sampler_init_top_p(p.top_p, 1));
    if (p.min_p > 0.0f) llama_sampler_chain_add(chain, llama_sampler_init_min_p(p.min_p, 1));
    llama_sampler_chain_add(chain, llama_sampler_init_temp(p.temp));
    llama_sampler_chain_add(chain, llama_sampler_init_dist(p.seed));

    std::string error;
    start = Clock::now();
    for (int i = 0; i < p.max_tokens; i++) {
        llama_token t = llama_sampler_sample(chain, ctx, -1);
        if (llama_vocab_is_eog(vocab, t)) break;
        char buf[256];
        int n = llama_token_to_piece(vocab, t, buf, sizeof buf, 0, false);
        stats.new_tokens++;
        if (n > 0 && !on_piece(std::string(buf, n))) break;
        if (cancelled) { stats.stopped = true; break; }
        if (llama_decode(ctx, llama_batch_get_one(&t, 1)) != 0) {
            forget();
            stats.stopped = cancelled;
            if (!cancelled) error = "The model failed while writing";
            break;
        }
        past.push_back(t);
    }
    stats.gen_ms = ms_since(start);
    llama_sampler_free(chain);
    return error;
}
