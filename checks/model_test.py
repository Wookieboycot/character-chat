"""Chats with the real models through Ollama on this computer, in the app's exact format and with its settings.

Needs Ollama to be running. The first run downloads the models (about 8 GB). Usage: python checks/model_test.py
"""
import json
import re
import sys
import urllib.error
import urllib.request
from pathlib import Path

root = Path(__file__).parent.parent
code = root / "app/src/main/kotlin/io/github/wookieboycot/characterchat"
kotlin = (code / "Models.kt").read_text(encoding="utf-8")
about = re.search(r'put\("about", "(.+?)"\)', (code / "Store.kt").read_text(encoding="utf-8"))[1]
rules = (code / "ChatFormat.kt").read_text(encoding="utf-8").split("fun system")[1].split("fun turns")[0]
line = {k: re.search(rf'"(- {k}[^"]*?)\\n"', rules)[1].replace("$name", "Mia") for k in ("Short, casual", "To send more", "Only write", "Notes in")}
system = f"You are Mia, texting with a friend. Stay in character as Mia the whole time.\n\nAbout Mia:\n{about}\n\nHow Mia texts:\n" + "\n".join(line.values())

MODELS = {"stheno-8b": "hf.co/bartowski/L3-8B-Stheno-v3.2-GGUF:Q4_K_M", "qwen-4b": "hf.co/mradermacher/Huihui-Qwen3.5-4B-abliterated-i1-GGUF:i1-Q4_K_M"}
TEXTS = ["hey its me from the show last night", "my dog is named Biscuit btw, he ate my left shoe today", "what movie should i watch tonight", "ugh i had the worst day at work", "do you remember what my dog did?"]


def call(path, data):
    r = urllib.request.Request("http://127.0.0.1:11434" + path, json.dumps(data).encode(), {"Content-Type": "application/json"})
    with urllib.request.urlopen(r, timeout=3600) as f:
        return json.load(f)


def prompt(qwen, turns):
    out = "" if qwen else "<|begin_of_text|>"
    for role, text in [("system", system.strip()), *turns]:
        out += f"<|im_start|>{role}\n{text}<|im_end|>\n" if qwen else f"<|start_header_id|>{role}<|end_header_id|>\n\n{text}<|eot_id|>"
    return out + ("<|im_start|>assistant\n<think>\n\n</think>\n\n" if qwen else "<|start_header_id|>assistant<|end_header_id|>\n\n")


failed = False
for id_, name in MODELS.items():
    values = kotlin.split(f'"{id_}"')[1].split("ChatFormat.")[1]
    temp, top_k, top_p, min_p, repeat = [float(x.strip("f ")) for x in values.split(",")[1:6]]
    context = int(re.search(r"([0-9]+), ChatFormat", kotlin.split(f'"{id_}"')[1])[1])
    qwen = id_.startswith("qwen")
    print(f"\n===== {id_}\nGetting it from Ollama…", flush=True)
    try:
        call("/api/pull", {"model": name, "stream": False})
    except urllib.error.URLError as e:
        sys.exit(f"Ollama didn't answer, or doesn't have {name}: {e}")
    turns = [("assistant", "heyy, new number who dis")]
    for t in TEXTS:
        turns.append(("user", t))
        r = call("/api/generate", {"model": name, "prompt": prompt(qwen, turns), "raw": True, "stream": False, "options": {
            "temperature": temp, "top_k": int(top_k), "top_p": top_p, "min_p": min_p, "repeat_penalty": repeat, "repeat_last_n": 128,
            "num_predict": 220, "num_ctx": context, "seed": 7}})
        reply = r["response"].strip()
        turns.append(("assistant", reply))
        speed = r.get("eval_count", 0) / max(r.get("eval_duration", 1) / 1e9, 0.001)
        print(f"\nYou: {t}\nMia: " + reply.replace("\n", "\n     ") + f"\n     [{len(reply.split())} words, {r.get('done_reason')}, {speed:.0f} tokens/s on this PC]")
        problems = [w for w, bad in {"empty": not reply, "never ended": r.get("done_reason") != "stop", "leaked a marker": bool(re.search(r"<\||</?think>", reply)),
                                     "too long": len(reply.split()) > 90, "wrote your side": bool(re.search(r"(?im)^(you|friend|user):", reply))}.items() if bad]
        if problems:
            failed = True
            print("     PROBLEM: " + ", ".join(problems))
    # The notebook: what does the model write down about this chat?
    book = (code / "Notebook.kt").read_text(encoding="utf-8")
    ask = book.split('fun instructions')[1].split('"""')[1].replace("$name", "Mia").strip()
    chat = "The chat:\n" + "\n".join(("Friend: " if r == "user" else "Mia: ") + t.replace("\n", " ") for r, t in turns) + "\n\nWrite the new notes now."
    head = "" if qwen else "<|begin_of_text|>"
    for role, text in (("system", ask), ("user", chat)):
        head += f"<|im_start|>{role}\n{text}<|im_end|>\n" if qwen else f"<|start_header_id|>{role}<|end_header_id|>\n\n{text}<|eot_id|>"
    head += "<|im_start|>assistant\n<think>\n\n</think>\n\n" if qwen else "<|start_header_id|>assistant<|end_header_id|>\n\n"
    r = call("/api/generate", {"model": name, "prompt": head, "raw": True, "stream": False, "options": {"temperature": 0.2, "num_predict": 260, "num_ctx": context, "seed": 7}})
    print("\nNotebook:\n" + r["response"].strip())
    if not re.search(r"(?im)^\W*(FACT|EVENT)\W*:.*(biscuit|dog)", r["response"]):
        failed = True
        print("     PROBLEM: it didn't write down the dog")
    call("/api/generate", {"model": name, "keep_alive": 0})
print("\nSome replies need a look" if failed else "\nEvery reply was fine")
sys.exit(failed)
