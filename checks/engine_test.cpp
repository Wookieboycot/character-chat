// Runs the engine on a computer with a tiny model. Usage: engine_test <model.gguf> <end-of-turn text>
#include "../app/src/main/cpp/engine.h"
#include "../app/src/main/cpp/memory.h"
#include <cstdio>
#include <cstdlib>
#define CHECK(x) do { if (!(x)) { printf("FAILED line %d: %s\n", __LINE__, #x); exit(1); } } while (0)

int main(int, char ** v) {
    { Engine bad; CHECK(!bad.load("/nowhere.gguf", 512, 2, true, [](float) { return true; }).empty()); }
    { Engine e; CHECK(!e.load(v[1], 512, 2, true, [](float) { return false; }).empty()); }
    // Unloading gives everything back, also after a load that was stopped.
    CHECK(big_memory() == 0);
    { Engine e; CHECK(e.load(v[1], 1024, 2, true, [](float) { return true; }).empty()); CHECK(big_memory() > 0); e.set_threads(1, 2); }
    CHECK(big_memory() == 0);
    Engine e;
    CHECK(e.load(v[1], 1024, 2, atoi(v[4]) != 0, [](float) { return true; }).empty());
    CHECK(e.count(v[2]) == 1); // the turn marker is one special token, not plain text
    std::string chat;
    for (int i = 0; i < 60; i++) chat += "This is line " + std::to_string(i) + " of a chat. ";
    GenParams p; p.max_tokens = 12; p.seed = 7; p.temp = 0.7f; p.min_p = 0.05f; p.repeat = 1.1f; p.top_p = 0.9f;
    auto run = [&](const std::string & text, GenStats & s) {
        std::string out;
        CHECK(e.generate({"", text, v[2]}, "", p, [&](const std::string & x) { out += x; return true; }, s).empty());
        return out;
    };
    GenStats a, b, c, d;
    std::string first = run(chat, a);
    CHECK(a.reused_tokens == 0 && a.new_tokens > 0);
    run(chat + v[2] + first + " And one more.", b);
    CHECK(b.reused_tokens >= a.prompt_tokens - 2); // the second message only reads what is new
    run(chat, c);
    CHECK(c.reused_tokens >= c.prompt_tokens - 2 || c.reused_tokens == 0); // "new reply" starts from the same place
    run(chat, c);
    CHECK(c.reused_tokens >= c.prompt_tokens - 2);

    // Two characters take turns. Each one's system part is read once, then comes back from its file.
    std::string dir = v[3], one = "First person. " + std::string(chat, 50, 900) + v[2], two = "Somebody else. " + std::string(chat, 100, 900) + v[2];
    remove((dir + "/one").c_str()); remove((dir + "/two").c_str());
    p.temp = 0.01f; // always the likeliest word, so that the same chat gives the same reply
    auto as = [&](const std::string & who, const std::string & file, const std::string & text, GenStats & s) {
        std::string out;
        CHECK(e.generate({who, text + v[2], "Reply:"}, dir + "/" + file, p, [&](const std::string & x) { out += x; return true; }, s).empty());
        return out;
    };
    GenStats x;
    std::string r1 = as(one, "one", "hello there", x); CHECK(x.reused_tokens == 0);
    std::string r2 = as(two, "two", "hello there", x); CHECK(x.reused_tokens == 0);
    CHECK(as(one, "one", "hello there", x) == r1); CHECK(x.reused_tokens == e.count(one));
    CHECK(as(two, "two", "hello there", x) == r2); CHECK(x.reused_tokens == e.count(two));
    CHECK(as(two, "two", "hello there", x) == r2); CHECK(x.reused_tokens > e.count(two)); // a new reply
    { FILE * f = fopen((dir + "/one").c_str(), "wb"); fputs("damaged", f); fclose(f); }
    CHECK(as(one, "one", "hello there", x) == r1); CHECK(x.reused_tokens == 0); // a damaged file is just made again
    int n = 0;
    CHECK(e.generate({"", chat, v[2]}, "", p, [&](const std::string &) { return ++n < 3; }, d).empty());
    CHECK(n <= 3);
    GenStats s;
    CHECK(e.generate({"", chat, v[2]}, "", p, [&](const std::string &) { e.cancel(); return true; }, s).empty());
    CHECK(s.stopped && s.new_tokens == 1);
    std::string again = run(chat, a);
    CHECK(!again.empty()); // still works after a cancel
    std::string huge; for (int i = 0; i < 400; i++) huge += "word after word after word ";
    CHECK(!e.generate({"", huge, v[2]}, "", p, [](const std::string &) { return true; }, s).empty());
    printf("engine ok: %d prompt tokens, %d reused\n", c.prompt_tokens, c.reused_tokens);
}
