# Architecture

Tacet is one Android module in Kotlin, with Jetpack Compose and Material 3 Expressive. About 14,000 lines, no dependency injection
framework and no web view.

- [The parts](#the-parts)
- [Who may see what](#who-may-see-what)
- [How a question becomes a reply](#how-a-question-becomes-a-reply)
- [Branches](#branches)
- [Screens](#screens)
- [Replies in the background](#replies-in-the-background)
- [App lock](#app-lock)
- [Costs](#costs)
- [Updates](#updates)
- [Errors](#errors)
- [Libraries](#libraries)
- [Adding a provider](#adding-a-provider)

## The parts

All packages are in `app/src/main/java/app/tacet/chat`.

| Package | Part | May read API keys |
| --- | --- | --- |
| `ui` | Screens, themes, drawing of Markdown and formulas, PDF export | No, only save and delete |
| `chat` | The open chat, running replies, branches, search in text | No |
| `provider` | Common types, connections, streaming. `openrouter` and `direct` hold the formats of the providers | Its own key only |
| `vault` | The master key, encrypted API keys, the key of the database | Yes |
| `history` | The encrypted database, export and import | No |
| `spending` | The log of costs and the comparison with OpenRouter's totals | No |
| `settings` | The settings and the app lock | No |
| `background` | The foreground service and notifications | No |
| `document`, `picture` | Read files and images | No |
| `markdown`, `formula` | Turn text into parts that can be drawn. Pure Kotlin without Android | No |
| `update` | Asks GitHub for a new version | No |

`TacetApp.kt` creates every part once and connects them (`AppParts`). It is the only place that knows all of them, so it is also the place
to see who gets what. `MainActivity.kt` is the only activity. It holds what has to belong to an activity, such as choosing files.

## Who may see what

```mermaid
flowchart LR
    ui[Screens] -- "save, delete" --> vault[Key vault]
    ui --> engine[Chat engine]
    engine --> providers[Providers]
    engine --> db[(Encrypted database)]
    providers --> clients[Provider clients]
    clients -- "read its own key" --> vault
    clients -- "HTTPS, one host each" --> net((Provider))
    vault --> master[Master key in secure hardware]
    db -- "its key" --> master
```

- `KeyVault` implements `KeySlots`, which is all that the screens get. It has no function to read a key.
- `vault.readerFor(provider)` returns a `KeyReader` for exactly one provider. `AppParts` hands it to that provider's client.
- `KeyedHttp` is bound to a base address. `KeyedHttp.forProvider` takes the host from `ProviderId` and refuses to create a connection to
  Tinfoil that was not checked.
- `Providers` is the only way from the chat engine to a client. It checks the setting "Allow providers that keep chats" for every request.

## How a question becomes a reply

1. `Composer` collects text, images and documents. `SendBlock` says why something cannot be sent, for example images to a model that
   cannot see.
2. `ChatViewModel` calls the `ChatEngine`, which owns all running replies. They belong to the app and not to a screen.
3. `ChatSession.ask` saves the question. **If saving fails, nothing is sent.**
4. `ChatSession.answer` builds a `ChatRequest`: the branch on the screen, the instructions, and the date while the web search is on. It saves
   an empty reply.
5. `Providers.stream` passes the request to the client of the provider. The client loads its list of models if it is older than six hours
   and refuses models that are not on it.
6. `replyTo` sends the request away from the main thread and reads the answer line by line (`SseReader`). A `ReplyReader` for the
   provider's format turns each piece into a `ChatEvent`.
7. `ChatSession` adds every event to the message and saves it at most once a second, and always at the end.
8. The screen shows the messages as they change. While text arrives, only the last blocks are drawn again.

Stop cancels the coroutine, which closes the connection. The reply keeps what has arrived and gets the state `Stopped`.

The events of a reply are at most one `Started`, any number of `Thinking`, `Text` and `Web`, and exactly one `Finished` or `Failed`.

## Branches

Every message names the one that it follows (`parent`). `MessageTree` finds the branch on the screen by walking back from its last message.

- Changing a question adds a new question with the same parent.
- Asking again adds a new reply with the same parent.
- So nothing is ever overwritten. Only a reply without any text and without successors is removed when you ask again.
- Only the branch on the screen is sent.

A message can only follow an older one. This ends the walk even if the links in the database are damaged.

## Screens

`Tacet.kt` decides which page is shown. There are few pages, so an `enum` is enough and there is no navigation library.

| File | Content |
| --- | --- |
| `KeyScreen`, `KeyViewModel` | Entering a key |
| `ChatScreen`, `ChatViewModel`, `Messages`, `Composer`, `ChoiceBar` | The chat |
| `ModelSheet` | Choosing the model and the effort |
| `HistoryDrawer` | The menu with the list of chats and the search |
| `SettingsScreen`, `PrivacyInfo`, `Updates`, `LicencesScreen` | The settings and explanations |
| `UsageScreen`, `UsageViewModel` | Costs |
| `MarkdownText`, `FormulaDrawing`, `WebSources`, `Documents`, `Pictures` | Parts of messages |
| `PdfPrinter`, `Paper` | PDF export |
| `Theme`, `Palette`, `Parts` | Colours and shared pieces |

All pages have the same even background. A temporary chat has the same hue but is darker, in light and in dark mode (`ThemeTest`). Light or
dark goes through Android's `UiModeManager`, so Android remembers it and the first moment of the next start is right as well.

The texts are in `res/values/strings.xml`, in English only so far.

## Replies in the background

`BackgroundReplies` watches the running replies. As soon as one starts, it starts `ReplyService`, a foreground service of the type
`dataSync`. The service does no work itself. It only tells Android not to stop the app. It ends with the last reply, or after the six hours
per day that Android allows.

Without the permission for notifications, Android shows nothing, and the reply continues all the same.

## App lock

`LockGate` stands in front of all screens. While the settings are loading, nothing is shown. While the lock is closed, the content does not
exist, so there is nothing to look behind. Damaged settings count as locked, allow no provider that keeps chats and look for no updates.

The lock does not change how anything is encrypted, because the user can turn it off. The state is Compose state and not a flow, so that the
very first picture after a return shows the lock.

## Costs

`usage` in the database gets one line per reply (`UsageLog`). OpenRouter and Tinfoil report the real cost. For Anthropic and OpenAI, `Price`
calculates it from OpenRouter's public list (`PublicModels`), with cached tokens and the prices for long prompts.

`KeyWatch` compares what OpenRouter counts for the key with the app's own log, whenever the app is opened but at most once an hour.

- The log is read *after* OpenRouter's total. A reply that ends in between can then only hide a gap, never invent one.
- Lines that do not name their key count for every key, for the same reason.
- Stopped replies have no cost yet. The app asks for it later, because it would otherwise look like use by someone else.
- "That was me" stores the amount, so only further use warns again.

## Updates

`UpdateCheck` runs when the app comes to the front, at most once a day. After a failure it waits an hour, or until the app
starts anew. `Releases` asks GitHub for the
list of releases by the number of the repository, which stays the same if the repository gets another name. It uses the list and not "latest",
because GitHub leaves pre-releases out there. The newest version that has an `.apk` on `https://github.com/` counts. Versions are compared as
numbers, so 0.10 is newer than 0.9.

The app does not download or install anything itself. It opens the address in the browser, and Android checks the signature during the
installation.

## Errors

Everything that can go wrong with a provider becomes a `Problem` with one of the kinds in `LlmProvider.kt` and, if there is one, the provider's
own message. `ProblemText` explains each kind and says what to do next. Errors of the database become a `StoreException`.

The app does not repeat a request by itself, with one exception: when OpenAI refuses to show the thinking, the same request is sent once more
without asking for it. The model has not seen the question by then. OkHttp can send a request again when the connection breaks before
an answer begins. The new one goes to the same host with the same content.

## Libraries

| Library | For |
| --- | --- |
| Compose, Material 3, Activity, Lifecycle | Screens |
| Kotlin coroutines and serialization | Work in the background, JSON |
| OkHttp | Connections |
| DataStore | Settings and encrypted records |
| SQLCipher | The encrypted database |
| Tinfoil | The check of Tinfoil's servers |

Every library runs next to the API keys, so there are few, and each of them needs a reason. Markdown, formulas, Office files and server-sent
events are read by the app's own code. Gradle checks the checksum of every file (`gradle/verification-metadata.xml`).

## Adding a provider

1. Add it to `ProviderId` with its host and an honest level of privacy.
2. If it has a list of models and a chat address, implement `DirectApi`: how to read the list, how to write a request, how to read a reply and
   its errors. `DirectClient` does the rest.
3. Create the client in `AppParts` with its own `KeyReader`.
4. Add the form of its keys to `KeySetup`. Refuse keys that can manage an account.
5. Add names and addresses to `ProviderNames` and the explanation to `PrivacyInfo`.
6. Write tests with recorded answers, like those in `app/src/test/java/app/tacet/chat/provider`. `TinyServer` plays the provider.
7. Update [Providers and keys](providers.md), [Provider formats](provider-apis.md) and [Privacy and security](privacy.md).

Please open an issue first. A provider that trains on chats, or one that is much like an existing one, will probably not be added.
