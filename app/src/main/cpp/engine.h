#pragma once
#include <atomic>
#include <functional>
#include <string>
#include <vector>
#include "llama.h"

struct GenParams {
    float temp = 0.8f, top_p = 1.0f, min_p = 0.0f, repeat = 1.0f;
    int top_k = 40, max_tokens = 220;
    uint32_t seed = LLAMA_DEFAULT_SEED;
};

// A chat in three parts. The first stays the same between replies, the second grows, and the last starts the reply.
struct Prompt { std::string system, chat, tail; };

struct GenStats {
    int prompt_tokens = 0, reused_tokens = 0, new_tokens = 0;
    double prompt_ms = 0, gen_ms = 0;
    bool stopped = false; // cancelled part-way
};

// One loaded model. Every call except cancel() must come from the same thread.
class Engine {
public:
    ~Engine();
    // own_copy rearranges the model into the app's own memory: faster, but all of it counts as used by the app.
    // Without it, the phone reads the model from the file and can take the memory back at any time.
    // Empty string when it worked, otherwise what went wrong.
    std::string load(const std::string & path, int n_ctx, int threads, bool own_copy, const std::function<bool(float)> & progress);
    int count(const std::string & text) const;
    int context_size() const;
    void set_threads(int write, int read);
    void cancel() { cancelled = true; }
    void forget(); // drops the processed text, for tests
    // on_piece gets raw bytes, which can end in the middle of a character. Returning false ends the reply.
    // state_file keeps the processed system part, so switching between characters doesn't mean reading it again.
    std::string generate(const Prompt & prompt, const std::string & state_file, const GenParams & p,
                         const std::function<bool(const std::string &)> & on_piece, GenStats & stats);
private:
    struct Checkpoint { size_t at; std::vector<uint8_t> data; };
    int read(const std::vector<llama_token> & tokens, size_t from, size_t to);
    size_t rewind(size_t to);
    void checkpoint();
    bool load_state(const std::string & file, const std::vector<llama_token> & tokens, size_t n);
    void save_state(const std::string & file);
    std::vector<llama_token> tokenize(const std::string & text) const;
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    std::vector<llama_token> past; // what the model has already processed
    std::vector<Checkpoint> checkpoints; // only for model types that can't step back by themselves
    std::atomic<bool> cancelled{false};
};
