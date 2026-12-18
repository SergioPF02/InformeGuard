package com.informeguard.app

object LlamaEngine {
    init {
        System.loadLibrary("informeguard_llm")
    }

    external fun cargarModelo(
        path: String,
        nCtx: Int = 2048,
        nThreads: Int = 4,
        nGpuLayers: Int = 0
    ): Boolean

    external fun generar(
        prompt: String,
        maxTokens: Int = 512,
        temperatura: Float = 0.35f
    ): String

    external fun liberar()
}
