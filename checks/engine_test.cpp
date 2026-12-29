// Runs the engine on a computer with a tiny model. Usage: engine_test <model.gguf> <end-of-turn text>
#include "../app/src/main/cpp/engine.h"
#include <cstdio>
#include <cstdlib>
#define CHECK(x) do { if (!(x)) { printf("FAILED line %d: %s\n", __LINE__, #x); exit(1); } } while (0)

int main(int, char ** v) {
    { Engine bad; CHECK(!bad.load("/nowhere.gguf", 512, 2, [](float) { return true; }).empty()); }
    { Engine e; CHECK(!e.load(v[1], 512, 2, [](float) { return false; }).empty()); }
    Engine e;
    CHECK(e.load(v[1], 1024, 2, [](float) { return true; }).empty());
    CHECK(e.count(v[2]) == 1); // the turn marker is one special token, not plain text
    std::string chat;
    for (int i = 0; i < 60; i++) chat += "This is line " + std::to_string(i) + " of a chat. ";
    GenParams p; p.max_tokens = 12; p.seed = 7; p.temp = 0.7f; p.min_p = 0.05f; p.repeat = 1.1f; p.top_p = 0.9f;
    auto run = [&](const std::string & text, GenStats & s) {
        std::string out;
        CHECK(e.generate(text, p, [&](const std::string & x) { out += x; return true; }, s).empty());
        return out;
    };
    GenStats a, b, c, d;
    std::string first = run(chat, a);
    CHECK(a.reused_tokens == 0 && a.new_tokens > 0);
    run(chat + first + " And one more.", b);
    CHECK(b.reused_tokens >= a.prompt_tokens - 1); // the second message only reads what is new
    run(chat, c);
    CHECK(c.reused_tokens == c.prompt_tokens - 1); // "new reply" starts from the same place
    int n = 0;
    CHECK(e.generate(chat, p, [&](const std::string &) { return ++n < 3; }, d).empty());
    CHECK(n <= 3);
    GenStats s;
    CHECK(e.generate(chat, p, [&](const std::string &) { e.cancel(); return true; }, s).empty());
    CHECK(s.stopped && s.new_tokens == 1);
    std::string again = run(chat, a);
    CHECK(!again.empty()); // still works after a cancel
    std::string huge; for (int i = 0; i < 400; i++) huge += "word after word after word ";
    CHECK(!e.generate(huge, p, [](const std::string &) { return true; }, s).empty());
    printf("engine ok: %d prompt tokens, %d reused\n", c.prompt_tokens, c.reused_tokens);
}
