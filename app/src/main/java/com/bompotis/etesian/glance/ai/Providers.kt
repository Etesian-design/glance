package com.bompotis.etesian.glance.ai

/**
 * How a backend is spoken to. Most servers speak OpenAI's chat completions; Anthropic has its own Messages API.
 * A backend that is not HTTP at all (a model on the phone, later) gets a style of its own and its own [Engine].
 */
enum class ApiStyle { OPENAI_CHAT, ANTHROPIC_MESSAGES, /** A model file run on the phone ([Local]). */ ON_DEVICE }

/** How the key goes with each request. */
enum class Auth { NONE, BEARER, X_API_KEY }

/** Where a preset finds the models it offers. */
enum class ModelListing {
    /** GET <base>/models: {"data": [{"id": ...}]} (OpenAI, OpenRouter, Nous Portal, any OpenAI-compatible server). */
    OPENAI_MODELS,
    /** GET <base>/models with Anthropic's headers: {"data": [{"id", "display_name"}]}. */
    ANTHROPIC_MODELS,
    /** Ollama's own GET <server>/api/tags: {"models": [{"name": ...}]}; <server>/v1/models if that fails. */
    OLLAMA_TAGS,
    /** Open WebUI's GET <server>/api/models: {"data": [{"id", "name"}]}, its workspace models included. */
    OPEN_WEBUI_MODELS,
    /** The model files on the phone ([ModelStore]). */
    ON_DEVICE_FILES,
}

/**
 * A kind of backend, as data: what the settings offer under "Add a backend". The user's own backends ([Backend]) point
 * at one by [id]. [defaultUrl] is the base the paths are added to; for a server of the user's own ([ownServer]) it is
 * only an example to edit.
 */
data class Preset(
    val id: String,
    val name: String,
    val style: ApiStyle,
    val defaultUrl: String,
    val auth: Auth,
    /** Requests fail without a key (else it is optional, or not asked for at all with [Auth.NONE]). */
    val keyRequired: Boolean,
    val models: ModelListing,
    /** The chat endpoint, added to the base URL. */
    val chatPath: String,
    /** The user runs it: the address is theirs to type. */
    val ownServer: Boolean = false,
    /** Extra headers every request carries. */
    val headers: Map<String, String> = emptyMap(),
    /** A line for the settings page: where the key comes from, what the address looks like. */
    val notes: String = "",
)

object Providers {
    const val OPENAI = "openai"
    const val ANTHROPIC = "anthropic"
    const val NOUS = "nous"
    const val OPENROUTER = "openrouter"
    const val OLLAMA = "ollama"
    const val OPEN_WEBUI = "open_webui"
    const val CUSTOM = "openai_compatible"
    const val ON_DEVICE = "on_device"
    const val CLOUD_COMPANION = "cloud_companion"

    const val ANTHROPIC_VERSION = "2023-06-01"

    val all: List<Preset> = listOf(
        Preset(OPENAI, "OpenAI", ApiStyle.OPENAI_CHAT, "https://api.openai.com/v1", Auth.BEARER, keyRequired = true,
            models = ModelListing.OPENAI_MODELS, chatPath = "/chat/completions",
            notes = "An API key from platform.openai.com"),
        Preset(ANTHROPIC, "Anthropic (Claude)", ApiStyle.ANTHROPIC_MESSAGES, "https://api.anthropic.com/v1", Auth.X_API_KEY,
            keyRequired = true, models = ModelListing.ANTHROPIC_MODELS, chatPath = "/messages",
            headers = mapOf("anthropic-version" to ANTHROPIC_VERSION),
            notes = "An API key from console.anthropic.com"),
        Preset(NOUS, "Nous Portal", ApiStyle.OPENAI_CHAT, "https://inference-api.nousresearch.com/v1", Auth.BEARER,
            keyRequired = true, models = ModelListing.OPENAI_MODELS, chatPath = "/chat/completions",
            notes = "Nous Research's Hermes models; an API key from portal.nousresearch.com"),
        Preset(OPENROUTER, "OpenRouter", ApiStyle.OPENAI_CHAT, "https://openrouter.ai/api/v1", Auth.BEARER, keyRequired = true,
            models = ModelListing.OPENAI_MODELS, chatPath = "/chat/completions",
            // OpenRouter's optional app name, shown in the user's own activity there.
            headers = mapOf("X-Title" to "Etesian Glance"),
            notes = "Many providers' models with one key from openrouter.ai"),
        Preset(OLLAMA, "Ollama", ApiStyle.OPENAI_CHAT, "http://192.168.1.10:11434", Auth.NONE, keyRequired = false,
            models = ModelListing.OLLAMA_TAGS, chatPath = "/v1/chat/completions", ownServer = true,
            notes = "Your Ollama server's address, port 11434; no key"),
        Preset(OPEN_WEBUI, "Open WebUI", ApiStyle.OPENAI_CHAT, "http://192.168.1.10:3000", Auth.BEARER, keyRequired = true,
            models = ModelListing.OPEN_WEBUI_MODELS, chatPath = "/api/chat/completions", ownServer = true,
            notes = "Your Open WebUI's address; an API key from its Settings → Account. Its workspace models, tools and knowledge apply"),
        Preset(CUSTOM, "OpenAI-compatible server", ApiStyle.OPENAI_CHAT, "http://192.168.1.10:8080/v1", Auth.BEARER,
            keyRequired = false, models = ModelListing.OPENAI_MODELS, chatPath = "/chat/completions", ownServer = true,
            notes = "llama.cpp server, vLLM, LM Studio…: the address up to /v1; a key only if it asks for one"),
        // Cloud Companion's AI gateway (OpenAI's API in front of the services its owner connected). A paired phone reaches
        // it through the Companion app, signed as the phone (address "companion:/phe/ai/v1", no key: CloudCompanion);
        // otherwise its address and an API key from Cloud Companion's Settings → AI → Other apps.
        Preset(CLOUD_COMPANION, "Cloud Companion", ApiStyle.OPENAI_CHAT, "https://cloud-companion.local/phe/ai/v1", Auth.BEARER,
            keyRequired = true, models = ModelListing.OPENAI_MODELS, chatPath = "/chat/completions", ownServer = true,
            notes = "Every AI service your Cloud Companion connects; on a phone paired with it no key is needed"),
        Preset(ON_DEVICE, "On this phone", ApiStyle.ON_DEVICE, "", Auth.NONE, keyRequired = false,
            models = ModelListing.ON_DEVICE_FILES, chatPath = "",
            notes = "A model that runs on the phone itself: nothing leaves it; slower, and it uses the battery while it answers"),
    )

    fun of(id: String): Preset = all.firstOrNull { it.id == id } ?: all.first { it.id == CUSTOM }
}

/**
 * One backend the user set up: a [Preset] with their address, key and model. [key] is the secret: kept encrypted
 * ([Secrets]) or read from Etesian Settings, never logged ([toString] leaves it out) and never shared by Glance.
 */
data class Backend(
    val id: String,
    val provider: String,
    val label: String,
    val baseUrl: String,
    val model: String,
    val systemPrompt: String = "",
    val key: String = "",
    /** Offer the model tools (the phone's, MCP servers'); off for a model or server that cannot take them. */
    val tools: Boolean = true,
) {
    val preset: Preset get() = Providers.of(provider)
    override fun toString() = "Backend($id, $provider, $label, $baseUrl, $model)"
}

/**
 * A message as the APIs keep them: a role ("system", "user", "assistant", "tool") and its text. [extra] is JSON for
 * what is not text: the tool calls an answer made, the call a tool message answers ([ToolJson]).
 */
data class Message(val role: String, val content: String, val extra: String = "") {
    companion object {
        const val SYSTEM = "system"
        const val USER = "user"
        const val ASSISTANT = "assistant"
        /** A tool's result ([ToolJson]): the call it answers is in [extra]. */
        const val TOOL = "tool"
    }
}
