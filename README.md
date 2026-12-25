# Etesian Glance

One screen, like Google News: a search bar on top that finds everything on the phone, the way Sesame does, and the
news under it.

## Search

Type a few letters and Glance looks everywhere at once, best matches first:

| Section | What | Needs |
|---|---|---|
| Applications | every app, in every profile | — |
| Shortcuts | what apps publish: a chat with someone, a new event… `wa ma` finds Maria in WhatsApp | the platform key (Etesian) |
| Contacts | by name, nickname or number | Contacts |
| Messages | text messages, and every message in chat notifications (WhatsApp, Signal…) | Etesian Messaging (texts), notification access |
| Notifications | all notifications of the last 30 days, kept after they are dismissed | notification access |
| Settings | the Settings pages people look for (Wi-Fi, Battery, Developer options…) | — |
| Files | by name | all files access |
| News | today's stories and the Feeds app's posts | — |
| Chats | earlier chats with the AI assistant, by what was said | Etesian Messaging, with a backend set up in it |
| Ask | the query asked of the AI assistant | Etesian Messaging, with a backend set up in it |
| Web | the query in the chosen search engine (DuckDuckGo by default); suggestions are opt-in | — |

Matching is Sesame's: the start of the name, the start of any word, initials (`gm` → Google Maps), or several
words each starting a word (`ma ka` → Maria Karra); letters in order only as a last resort. Enter opens the first
result. Nothing typed leaves the phone unless web suggestions are switched on.

What Glance may search in Etesian Messaging is chosen there (Settings → App and AI access). Where it wants to be asked
first, as for encrypted chats, a row under the results says so: tap it, answer Messaging's question, and the search
runs again with what you allowed.

## Ask the AI assistant

The assistant is part of [Etesian Messaging](https://github.com/Etesian-design/messaging): its backends, their keys,
the models and the chats are there, and Glance asks through it. With Messaging installed (signed with the same key
as Glance) and a backend added in its Settings → AI assistants:

- **Ask**: the search results include *Ask <backend>*. It starts a chat in Messaging with what you typed.
- **Ask as you type** (off by default, in Glance's settings): a short answer appears in the Ask row while you type a
  question (three words, or ending in "?"). Tapping the row keeps that exchange as a chat in Messaging.
- **Chats in search** (in Glance's settings): your earlier chats show up in search, with the matching part of each.
  A tap opens the chat in Messaging at that message.

The assistant can in turn search the phone through Glance: apps, contacts, notifications, settings, files and news,
only the sections switched on in Glance's settings.

Without Etesian Messaging, Glance has no AI rows or results and sends nothing to any AI service.

Glance kept the assistant itself in earlier versions. Messaging brings over the chats, backends and keys from
then by itself, once ([docs/ai-chats-contract.md](docs/ai-chats-contract.md)); models downloaded to the phone are
downloaded again in Messaging.

## News

- **Google News** without the app or the page: its RSS feeds (Top stories and the topics picked in Settings) for the
  phone's language and country. No ads, no tracking scripts.
- **Your feeds**: any site's RSS or Atom feed. With the Etesian Feeds app they are one list: a feed added or removed in
  either app is so in both.
- **Picked on the phone** (`news/Ranker.kt`): articles about the same thing become one story; a story ranks by how
  fresh it is (half-life 8 hours), how many outlets cover it, whether it is one of your feeds, and what you read
  (topics, outlets and words you open count more, "Fewer like this" counts less, fading over two weeks). Top stories
  are Google's picks; For you never lets one outlet or topic take over.

The choice of stories sits behind `Selection`: Cloud Companion's agents can take it over later without changing the
app.

### Summary

With an AI assistant set up in Etesian Messaging, Settings → AI → News summary puts a few short points on what matters
at the top of the news, each with its sources; a tap opens the story. It is off until switched on, and is made when you
tap Summarise or once a day.

- Glance fetches the articles itself, only on Wi-Fi, and sends the assistant the headlines, sources and first lines of
  up to 8 stories. Nothing about you is sent. A paid AI service charges for every summary.
- The model gets no tools. Its answer is shown as plain text; the links are Glance's own, never the model's.
- The last summary stays readable offline. When a new one cannot be made, a line says why.

## With the Etesian launcher

Signed with the ROM's platform key, Glance shares a signature permission with the launcher:

- **News view**: Settings → Home screen views → News puts the news left of the other views.
- **Search everything**: the Applications search shows Glance's results under the apps.

The launcher reads `GlanceProvider` (`news` query, `search` call) and opens results through Glance's own `Open`
activity, the only one able to start app shortcuts, fire notifications' own actions and lend its file access.

## Building

```
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Debug builds are signed with `~/android/etesian/keys/platform.p12` when it exists (the ROM's platform key, AOSP's
test key on test-keys builds), so they update the copy in the ROM. The ROM takes the release APK through
`vendor/etesian/glance/build-glance.sh`.

## Licence

Etesian, founded by Kyriakos Bompotis. Licensed under the GNU Affero General Public License, version 3 only (AGPL-3.0-only, [LICENSE](LICENSE)), with additional terms under its section 7 ([ADDITIONAL-TERMS.md](ADDITIONAL-TERMS.md)): the attribution "Etesian, founded by Kyriakos Bompotis" must be kept, also where a work based on it shows legal notices; no rights are granted to the Etesian names and logos ([TRADEMARKS.md](TRADEMARKS.md)); the Phorepoc project has an exception. Commercial licences are available from the founder. Third-party parts keep their own licences ([NOTICE](NOTICE)).
