#include <jni.h>
#include <string>
#include <vector>
#include "llama.h"

static llama_model * g_model = nullptr;
static llama_context * g_ctx = nullptr;

extern "C" JNIEXPORT jboolean JNICALL
Java_com_informeguard_app_LlamaEngine_cargarModelo(
        JNIEnv *env,
        jobject /* this */,
        jstring path_jstr,
        jint n_ctx,
        jint n_threads,
        jint n_gpu_layers) {
    const char *path = env->GetStringUTFChars(path_jstr, nullptr);

    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }

    llama_backend_init();

    auto mparams = llama_model_default_params();
    mparams.n_gpu_layers = n_gpu_layers;
    g_model = llama_model_load_from_file(path, mparams);
    env->ReleaseStringUTFChars(path_jstr, path);

    if (!g_model) return JNI_FALSE;

    auto cparams = llama_context_default_params();
    cparams.n_ctx = n_ctx;
    cparams.n_threads = n_threads;
    cparams.n_threads_batch = n_threads;

    g_ctx = llama_init_from_model(g_model, cparams);
    return g_ctx != nullptr ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_informeguard_app_LlamaEngine_generar(
        JNIEnv *env,
        jobject /* this */,
        jstring prompt_jstr,
        jint max_tokens,
        jfloat temperatura) {
    if (!g_model || !g_ctx) {
        return env->NewStringUTF("ERROR: Modelo no cargado.");
    }

    const char *prompt_c = env->GetStringUTFChars(prompt_jstr, nullptr);
    std::string prompt(prompt_c);
    env->ReleaseStringUTFChars(prompt_jstr, prompt_c);

    const llama_vocab *vocab = llama_model_get_vocab(g_model);
    int n_prompt = -llama_tokenize(vocab, prompt.c_str(), prompt.size(), nullptr, 0, true, true);
    if (n_prompt <= 0) {
        return env->NewStringUTF("ERROR: No se pudo tokenizar el prompt.");
    }

    std::vector<llama_token> tokens(n_prompt);
    llama_tokenize(vocab, prompt.c_str(), prompt.size(), tokens.data(), tokens.size(), true, true);

    llama_memory_clear(llama_get_memory(g_ctx), true);

    llama_batch batch = llama_batch_get_one(tokens.data(), tokens.size());
    if (llama_decode(g_ctx, batch) != 0) {
        return env->NewStringUTF("ERROR: Falló llama_decode en el prompt.");
    }

    auto *smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperatura));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(42));

    std::string salida;
    char buf[256];

    for (int i = 0; i < max_tokens; ++i) {
        llama_token tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;

        int n = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, true);
        if (n > 0) salida.append(buf, n);

        batch = llama_batch_get_one(&tok, 1);
        if (llama_decode(g_ctx, batch) != 0) break;
    }

    llama_sampler_free(smpl);
    return env->NewStringUTF(salida.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_informeguard_app_LlamaEngine_liberar(
        JNIEnv * /* env */,
        jobject /* this */) {
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
}
