# AI chats for other apps

Glance keeps everything to do with AI: the backends and their keys, MCP servers, on-device models, the chats, and the
turns themselves. Another app (Etesian's Messaging) can show the chats beside its own conversations and send, stop and
answer Allow/Deny through Glance. API keys never leave Glance.

Access needs the permission `com.bompotis.etesian.glance.permission.AI_CHATS` (`signature|preinstalled`: only apps
built into the ROM get it).

## Reading

Authority `com.bompotis.etesian.glance.ai.chats`. Every cursor is notified on `content://…/chats`; register with
`notifyForDescendants = true` to hear every chat. A chat that is answering notifies up to about 12 times a second.

| URI | Columns |
|---|---|
| `/chats` | `_id`, `title`, `backend` (id), `backend_label`, `provider` (preset id), `provider_name`, `model`, `last_text`, `last_role` (`user`/`assistant`), `updated` (ms), `unread` (0/1: an answer came since the chat was last read), `busy` (0/1) |
| `/chats/<id>` | the same, one row |
| `/chats/<id>/messages` | `_id`, `kind` (`user`, `assistant`, `tool`), `text` (Markdown for `assistant`; for `tool`, the step in words), `detail` (`tool`: what it was given and gave back), `error` (0/1), `created` (ms), `html` (`assistant`: the Markdown as simple HTML for `android.text.Html`) |
| `/chats/<id>/state` | `busy`, `status` (what is happening, or what the last turn left to say: an error, "Stopped"), `pending` (the tool waiting for the user's yes, in words; null when none waits) |
| `/backends` | `_id`, `label`, `provider`, `provider_name`, `model`, `is_default` |

An answer still being written has its text so far in `text`.

## Doing

`ContentResolver.call(authority, method, arg, extras)`:

| Method | `arg` | Extras | Returns |
|---|---|---|---|
| `enabled` | | | `enabled`: whether any backend is set up (hide everything AI when not) |
| `send` | chat id, `0` for a new chat | `text`, optional `backend`, `model` | `chat`: its id (0: not sent: empty text, no backend, or still answering) |
| `stop` | chat id | | |
| `answer` | chat id | `yes` (boolean) | Allow or Deny for the pending tool |
| `seen` | chat id | | the chat is read |
| `set_backend` | chat id | `backend`, optional `model` | `error` when there is no such backend |
| `models` | backend id | | `ids`, `names`, or `error`. Asks the server: never call it on a main thread |
| `delete` | chat id | | |

A turn runs in Glance, not in the calling app: it carries on when the app's screen goes. While a screen shows a chat,
it should hold a `ContentProviderClient` for the authority so Glance's process stays as important as the screen.

## Opening

Glance opens chats in the app that has an activity for `com.bompotis.etesian.messaging.AI_CHAT` and holds the
permission above; without one, in its own chat screen. The intent's extras: `chat` (long) and `message` (long, 0: the
end) to open a chat, or `prompt` and `backend` to start one with a prompt sent at once.
