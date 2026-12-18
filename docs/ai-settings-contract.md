# AI settings in Etesian Settings

Glance keeps its own AI settings (Settings → AI) until Etesian Settings offers them. Once Etesian Settings has the
provider below, Glance uses its settings instead of its own. It does not copy them, and its AI page shows them read-only
with a line saying they are managed in Etesian Settings. This page describes what Etesian Settings has to provide.

## Provider

| | |
|---|---|
| Authority | `com.bompotis.etesian.settings.ai` |
| Read permission | `com.bompotis.etesian.settings.permission.AI`, `protectionLevel="signature"` (Glance built into the ROM holds it) |
| Exported | yes, guarded by the permission above; no write permission (Glance only reads) |

Glance uses these settings when `PackageManager.resolveContentProvider("com.bompotis.etesian.settings.ai")` finds the
provider and Glance has been granted the permission. Otherwise it uses its own settings.

## `content://com.bompotis.etesian.settings.ai/backends`

One row per backend, in the order they should be listed.

| Column | Type | Meaning |
|---|---|---|
| `id` | text | Stable and unique. Chats remember the backend by this id |
| `provider` | text | A preset id: `openai`, `anthropic`, `nous`, `openrouter`, `ollama`, `open_webui`, `openai_compatible`, `on_device` |
| `label` | text | The name shown ("Claude", "Ollama at home") |
| `base_url` | text | The base the preset's paths are added to (see below). Empty means the preset's default |
| `model` | text | The model id sent in requests; for `on_device`, the model's file name (see below) |
| `system_prompt` | text | Optional, may be empty |
| `is_default` | integer | 1 for the default backend (at most one row), else 0 |
| `use_tools` | integer | Optional. 1 (or no column): the model is offered tools; 0: never |

Never put API keys in this cursor.

## `content://com.bompotis.etesian.settings.ai/flags`

One row.

| Column | Type | Default | Meaning |
|---|---|---|---|
| `ask_as_you_type` | integer 0/1 | 0 | A short answer shows in the Ask row while the user types a question |
| `chats_in_search` | integer 0/1 | 1 | Search looks through earlier chats |

## `call("api_key", <backend id>)`

Returns a Bundle with the string `key` (empty or missing when the backend has no key). Keys are handed over only through
this call, one backend at a time, never in a cursor. Etesian Settings should keep them encrypted (Android Keystore) and
must never log them. Glance does not cache a key it reads this way, and never passes it on.

## `content://com.bompotis.etesian.settings.ai/mcp`

One row per remote MCP server (Streamable HTTP) whose tools the models may call. Optional: no such path means none.

| Column | Type | Meaning |
|---|---|---|
| `id` | text | Stable and unique |
| `label` | text | The name shown. Its tools reach the model as `<label in lower-case letters, digits and _>__<tool>` |
| `url` | text | The server's MCP endpoint, e.g. `https://example.org/mcp` |
| `enabled` | integer 0/1 | 0: kept but not offered |

Never put tokens in this cursor.

## `call("mcp_token", <MCP server id>)`

Returns a Bundle with the string `token`, sent as `Authorization: Bearer <token>`; empty or missing for a server
without one. The same rules as `api_key` apply.

## Changes

Call `notifyChange(content://com.bompotis.etesian.settings.ai)` when anything changes. Glance reads the settings again
each time it needs them.

## What each preset expects in `base_url`

| Preset | Example | Chat endpoint | Models | Key |
|---|---|---|---|---|
| `openai` | `https://api.openai.com/v1` | `/chat/completions` | `GET /models` | Bearer |
| `anthropic` | `https://api.anthropic.com/v1` | `/messages` (system as a top-level field, `max_tokens`) | `GET /models` | `x-api-key` and `anthropic-version: 2023-06-01` |
| `nous` | `https://inference-api.nousresearch.com/v1` | `/chat/completions` | `GET /models` | Bearer |
| `openrouter` | `https://openrouter.ai/api/v1` | `/chat/completions` | `GET /models` | Bearer |
| `ollama` | `http://<host>:11434` | `/v1/chat/completions` | `GET /api/tags`, else `/v1/models` | none |
| `open_webui` | `http://<host>:3000` | `/api/chat/completions` (applies its workspace models, tools and knowledge) | `GET /api/models` | Bearer |
| `openai_compatible` | `http://<host>:8080/v1` | `/chat/completions` | `GET /models` | Bearer, optional |

| `on_device` | empty | none: the model runs in Glance (LiteRT-LM) | the `.litertlm` files in Glance's storage | none |

Glance's own copy of this list is in `app/src/main/java/com/bompotis/etesian/glance/ai/Providers.kt`. A new preset id
that Glance does not know is treated as `openai_compatible`.

## Models on the phone (`on_device`)

The model files stay in Glance's private storage: Etesian Settings cannot hold them, so it only names one. A row with
`provider` `on_device` sets `model` to a file name, for example `Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm`.
Glance's settings page downloads and deletes the models and keeps the "Download on Wi-Fi only" choice; those
stay in Glance even when Etesian Settings provides the backends. If the named file is not in Glance's storage, a
chat says so and points to Glance's settings.

Glance's catalogue of downloadable models (name, Hugging Face URL, size, SHA-256, licence, whether it can call tools)
is in `app/src/main/java/com/bompotis/etesian/glance/ai/Local.kt`. Set `use_tools` to 0 for a model that cannot call
tools: only Gemma 4 in the catalogue can.
