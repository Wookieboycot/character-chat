package io.github.wookieboycot.characterchat

import java.io.File

object NativeEngine {
    interface Progress { fun onProgress(done: Float): Boolean }
    interface Pieces { fun onPiece(piece: ByteArray): Boolean }

    external fun create(): Long
    external fun destroy(handle: Long)
    external fun cancel(handle: Long)
    external fun forget(handle: Long)
    external fun setThreads(handle: Long, write: Int, read: Int)
    external fun count(handle: Long, text: ByteArray): Int
    external fun load(handle: Long, path: ByteArray, context: Int, threads: Int, ownCopy: Boolean, listener: Progress): String
    external fun generate(
        handle: Long, system: ByteArray, chat: ByteArray, tail: ByteArray, stateFile: ByteArray, temp: Float, topK: Int, topP: Float, minP: Float, repeat: Float, maxTokens: Int,
        listener: Pieces, stats: DoubleArray,
    ): String

    /** Null when this phone can run the engine. */
    val problem: String? by lazy {
        val arm = android.os.Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"
        val features = if (arm) runCatching { File("/proc/cpuinfo").readText() }.getOrDefault("") else ""
        if (arm && listOf("asimddp", "i8mm", "fphp").any { it !in features }) "This phone's processor is too old to run the AI"
        else runCatching { System.loadLibrary("characterchat") }.exceptionOrNull()?.let { "The AI engine couldn't start on this phone" }
    }
}
