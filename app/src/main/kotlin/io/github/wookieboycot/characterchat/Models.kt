package io.github.wookieboycot.characterchat

import java.io.File

data class Model(
    val id: String, val name: String, val note: String, val url: String, val sha256: String, val gigabytes: Double,
    val needsFreeGb: Double, val context: Int, val format: ChatFormat,
    val temp: Float, val topK: Int, val topP: Float, val minP: Float, val repeat: Float,
) {
    fun file(folder: File) = File(folder, "$id.gguf")
    fun part(folder: File) = File(folder, "$id.part")
}

/** Both are fixed to one exact file. The app refuses a file that doesn't match its fingerprint. */
object Models {
    val stheno = Model(
        "stheno-8b", "Stheno 8B", "Better at staying in character",
        "https://huggingface.co/bartowski/L3-8B-Stheno-v3.2-GGUF/resolve/dcf7446b0049ee524188ea0b15bd9a5e24cd889b/L3-8B-Stheno-v3.2-Q4_K_M.gguf",
        "8e98c1953f9c04e060fd9640bbe866685c844363a2360f09099b79c6c9195fc4", 4.92,
        5.6, 4096, ChatFormat.LLAMA3, 1.12f, 50, 1f, 0.075f, 1.1f,
    )
    val qwen = Model(
        "qwen-4b", "Qwen3.5 4B", "Lighter: less RAM, heat and battery",
        "https://huggingface.co/mradermacher/Huihui-Qwen3.5-4B-abliterated-i1-GGUF/resolve/d9b9a9650c8c52635ab327bb8ceea77bc705e6d7/Huihui-Qwen3.5-4B-abliterated.i1-Q4_K_M.gguf",
        "7271e08993f5dbaf9c8fcdaf727c0fb2e42c21beea0d1f27e2a943bed4e81b64", 2.71,
        3.3, 8192, ChatFormat.QWEN, 0.8f, 40, 0.9f, 0.05f, 1.05f,
    )
    val all = listOf(stheno, qwen)
    fun byId(id: String?) = all.firstOrNull { it.id == id }
}
