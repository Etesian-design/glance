# What Glance kept of the AI assistant

The AI assistant is part of Etesian Messaging. Earlier versions of Glance kept it: the backends and their keys, the
MCP servers, and the chats. Messaging asks Glance once for what it kept then, in two reads that change and delete
nothing. They are the only way a key leaves Glance, and Glance checks the caller's permission again for each.

Access needs the permission `com.bompotis.etesian.glance.permission.AI_CHATS` (`signature|preinstalled`: apps signed
with the key Glance is signed with, and apps built into the ROM).

Authority `com.bompotis.etesian.glance.ai.chats`.

- Call `export_config`: returns `config`, JSON text: `version` (1), `default` (a backend id, or empty), `backends`
  (each `id`, `provider`, `label`, `base_url`, `model`, `system_prompt`, `tools`, and its API `key` in clear),
  `mcp_servers` (each `id`, `label`, `url`, `enabled`, and its `token` in clear).
- Open `content://com.bompotis.etesian.glance.ai.chats/export_chats` for reading
  (`ContentResolver.openInputStream`): UTF-8 text, one chat a line, oldest chat first, each a JSON object: `id`,
  `title`, `backend`, `model`, `created`, `updated` (ms), `messages` (each `role`, `content`, `extra`, `created`, as
  Glance kept them). The end of the stream is the end of the chats; the last read throws an `IOException` when Glance
  could not write them all.
- Call `enabled`: returns `enabled` false. Glance runs no chats any more; the provider's earlier reads and calls
  (the chats, their messages, send, stop…) are gone.

Glance writes nothing new to what it kept. How Glance uses the assistant now is in Etesian Messaging's
`docs/agents-api.md`; how the assistant searches the phone through Glance is in its `docs/search-phone-contract.md`.
