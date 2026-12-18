package com.bompotis.etesian.glance.ai

import android.content.Context
import org.json.JSONObject

/**
 * Cloud Companion's AI models: where they are, as the server tells a phone paired with it (GET /phe/ai, signed as the
 * phone). Glance never holds the pairing: the Etesian Companion app signs the request ([CcBridge]), and the key for
 * Open WebUI always comes from the user (Open WebUI → Settings → Account → API keys).
 */
data class CcAi(val configured: Boolean, val kind: String = "", val url: String = "", val reachable: Boolean = false) {
    val ollama get() = kind == "ollama"
}

/** Asks the Companion app for /phe/ai; [done] runs on the main thread with the answer, or a readable error. */
fun interface CcBridge {
    fun ai(ctx: Context, done: (CcAi?, String?) -> Unit)
}

object CloudCompanion {
    /** The ROM's Glance carries this (app/src/companion, built by Soong with etesian-companion-client); Gradle's has none. */
    const val BRIDGE = "com.bompotis.etesian.glance.ai.companion.CompanionBridge"

    /** The bridge, when this build has one and the Companion app is on the phone. Tests set it. */
    @Volatile var bridge: CcBridge? = null
        get() {
            if (field == null) field = runCatching { Class.forName(BRIDGE).getDeclaredConstructor().newInstance() as CcBridge }.getOrNull()
            return field
        }

    /** The server's answer; anything else is an error worth showing. */
    fun parse(body: String): CcAi {
        val o = runCatching { JSONObject(body) }.getOrNull() ?: throw AiException("Cloud Companion's answer was not understood")
        if (!o.optBoolean("configured")) return CcAi(false)
        val kind = o.optString("kind").ifEmpty { "open-webui" }
        val url = o.optString("url").trim().trimEnd('/')
        if (url.isEmpty()) throw AiException("Cloud Companion gave no address for its models")
        return CcAi(true, kind, url, o.optBoolean("reachable"))
    }

    /**
     * [b] pointed at what the server said: Open WebUI stays this preset (a key needed), Ollama becomes the Ollama
     * preset (no key). The name is kept unless it was the preset's own.
     */
    fun apply(b: Backend, ai: CcAi): Backend {
        if (!ai.configured) return b
        val provider = if (ai.ollama) Providers.OLLAMA else Providers.CLOUD_COMPANION
        val label = if (b.label == Providers.of(b.provider).name) "Cloud Companion" else b.label
        return b.copy(provider = provider, baseUrl = ai.url, label = label)
    }

    /** What the HTTP status of /phe/ai means. */
    fun httpError(code: Int): String = when (code) {
        403 -> "This phone is not signed in to Cloud Companion"
        404 -> "This Cloud Companion is too old to share its AI models: update it"
        else -> "Cloud Companion answered $code"
    }
}
