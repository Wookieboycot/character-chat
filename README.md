# Character Chat

An Android app for texting with AI characters. The AI runs on your phone, so chats work with no internet, account or fees.

- Chats never leave your phone. The app only connects to download a model, to look for updates if you want that, and, if you turn it on, to look up the weather for a city you type.
- An Offline switch blocks all of these, and Settings lists every connection that the app has made.
- Characters can notice the weather, your calendar or notifications from apps you pick. All of it is off until you turn it on, and it stays on your phone.
- Needs Android 14 and a phone from about 2021 or later, with 8 GB of RAM for the small model or 16 GB for the big one.

## Models

The app downloads these from Hugging Face and checks each file's fingerprint. They are not part of this project.

| Model | Download | License |
| --- | --- | --- |
| [Stheno 8B v3.2](https://huggingface.co/bartowski/L3-8B-Stheno-v3.2-GGUF) | 4.9 GB | CC BY-NC 4.0, non-commercial use only |
| [Qwen3.5 4B, abliterated](https://huggingface.co/mradermacher/Huihui-Qwen3.5-4B-abliterated-i1-GGUF) | 2.7 GB | Apache 2.0 |

## Build it

You need the Android SDK, Java 21 and Gradle 9.9.4.

    git clone --recurse-submodules https://github.com/Wookieboycot/character-chat
    gradle assembleDebug

The AI engine is [llama.cpp](https://github.com/ggml-org/llama.cpp) (MIT license), fixed to one version.
