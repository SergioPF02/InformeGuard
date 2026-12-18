package com.informeguard.app

object LlamaEngine {
    init {
        System.loadLibrary("informeguard_llm")
    }

    external fun cargarModelo(path: String, nCtx: Int = 4096): Boolean
    external fun generar(prompt: String, maxTokens: Int = 1024): String
    external fun liberar()
}
