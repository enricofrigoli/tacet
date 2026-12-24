# Privacy and security

What Tacet protects, how it does that, and where it cannot help. The names in brackets are the classes where a rule lives.

- [In short](#in-short)
- [What leaves the phone](#what-leaves-the-phone)
- [The three levels](#the-three-levels)
- [How OpenRouter is kept to zero data retention](#how-openrouter-is-kept-to-zero-data-retention)
- [How the phone checks Tinfoil](#how-the-phone-checks-tinfoil)
- [Web search](#web-search)
- [API keys](#api-keys)
- [The master key](#the-master-key)
- [Chats on the phone](#chats-on-the-phone)
- [Replies, images and documents can be hostile](#replies-images-and-documents-can-be-hostile)
- [Permissions](#permissions)
- [What the app does not protect against](#what-the-app-does-not-protect-against)
- [Check it yourself](#check-it-yourself)

## In short

- There is no server of this project. The app talks to the providers whose keys you enter, and to GitHub for updates.
- It contains no analytics, no crash reports, no advertising and no Google Play services.
- Keys and chats are encrypted on the phone with a key that only the phone's secure hardware knows.
- A provider that can read your chats could always do so. The app chooses strict ones where it can, and tells you where it cannot.

## What leaves the phone

This is the complete list of addresses that the app contacts by itself.

| Address | When | What it gets |
| --- | --- | --- |
| `openrouter.ai` | You have a key for OpenRouter | The key, your chats, requests for the lists of models and for the use of the key |
| `openrouter.ai` | You have a key for Anthropic or OpenAI | A request for the public price list, after each start of the app and then at most once a day, without a key and without anything about you |
| `inference.tinfoil.sh` | You have a key for Tinfoil | First a request for the proof of the server, then the key and your chats |
| `api.anthropic.com` | You have a key for Anthropic | The key and your chats |
| `api.openai.com` | You have a key for OpenAI | The key and your chats |
| `api.github.com` | Once a day when you open the app, unless you turn it off | A request for the list of versions. It contains the word "Tacet", but not your version |

Every address sees your IP address, as with any connection. If you do not want that, use a VPN.

With each message, the provider gets the whole branch of the chat that is on the screen, with its images, the text of its documents
and the instructions. While the web search is on, it also gets the date. It gets no name, no device information and no
identifier from this app. Each connection names the library that makes it, as `okhttp` or, for Tinfoil's proof, `tinfoil-kt`.

Links and downloads open in your browser, after a tap.

## The three levels

`ProviderId` gives every provider one of three levels, from more to less private:

| Level | Provider | Meaning |
| --- | --- | --- |
| Verified | Tinfoil | The phone checks a proof that nobody can read or keep a chat before it sends anything |
| Zero data retention | OpenRouter | The companies on the way can read a chat and have promised to keep nothing |
| About 30 days | Anthropic, OpenAI | The company can read a chat and keeps it to look for abuse, longer if something is flagged |

- When a chat with messages would move to a lower level, the app asks first (`ChatSession.isLessPrivateWith`). It also offers to
  start a new chat.
- **Settings > Allow providers that keep chats** turns the lowest level off. The rule is checked again right before sending
  (`Providers.stream`), so no screen can get around it.

## How OpenRouter is kept to zero data retention

OpenRouter passes chats on to many companies, and most of the work is to rule out the wrong ones. Three things have to fit together:

1. **The list.** The app loads two lists: the models that your account may use, and the companies with zero data retention
   (`/endpoints/zdr`). A model can be used only if at least one company on the second list runs it *and* does not keep prompts to look for
   abuse ("Safety Retention"). If something in a list is missing or unclear, the company counts as one that keeps prompts. If it
   has no name by which a request could skip it, the model is not offered at all (`ZdrCatalog`). Without the lists, nothing is sent.
2. **The request.** Every request says `provider.zdr: true` and `provider.data_collection: "deny"`, and names the companies with Safety
   Retention to skip them (`OpenRouterWire`). There is no switch for this, and a refused request is never repeated without it.
3. **Your account.** The [privacy settings](providers.md#openrouter) at OpenRouter can enforce the same rules a second time. The app tells
   you in the settings when they do not.

What remains: the app loads the lists again when they are older than six hours. If OpenRouter adds a company with Safety Retention
in between, only the setting of your account rules it out, so do turn that on.

OpenRouter itself reads every request while passing it on. It notes the time, the model and the number of tokens, checks
every request for child sexual abuse material and may keep one that is flagged. The promise of the companies cannot be checked from
outside.

## How the phone checks Tinfoil

Before the first request, Tinfoil's library asks the server for a proof ("attestation") that its processor has signed (`TinfoilServer`). It
checks that

- the signature leads back to AMD or Intel,
- the measured code is the code that Tinfoil has published, according to a public log that nobody can change unnoticed,
- the encrypted connection ends inside that sealed server, and not in front of it.

Only then does the app send anything, also the key. If a check fails, nothing is sent and the app says so. When the proof gets old, the
library checks again.

The request for the proof is the only one of the app that follows a redirect, because the library makes it. It uses HTTPS and
contains a random number and the version of the library, but no key and nothing from a chat. A wrong server could not answer it with a
valid proof.

The address is fixed. The library could also pick a nearer server from a list, but then the key would go to addresses that change.

What remains: you trust the makers of the processors, the published code, and the library. The library contains a compiled part, written
in Go, of about 20 MB. Tinfoil sees your IP address, the time, the model and the number of tokens.

## Web search

The search is off in every new chat. While it is on, the model writes the words of a search itself, and they can contain something from
your chat.

- **OpenRouter:** the search company is always Exa. The rule about zero data retention covers the model and not the search, so Exa may
  keep the words. Its terms also allow it to improve its products and to train its models with them.
- **Tinfoil:** a sealed server removes personal details that it recognizes and does not tell Exa who asks. Tinfoil says that Exa
  has agreed to keep nothing.

A web address can carry text to a stranger's server. That is a known way to steal something from a chat: a page or a document tells the
model to open an address with the secret in it. So the app limits which pages a model can open:

- With OpenRouter, only pages on servers whose address *you* have written into the chat. Addresses in documents do not count.
- With Tinfoil, the model can open any page, because the search runs on the sealed server and Tinfoil looks for hidden instructions
  in what it finds. In a chat with a document it can open none, until you write an address yourself. From then on it can open any page
  again, so leave the search off when the chat is private and the document comes from a stranger.

Everything that comes back from the web is only text for the app. No page, image or icon is loaded.

## API keys

- **Entering.** The field is masked. The app checks the form of the key first, so that a key is never sent to the wrong provider. Keys
  that can manage an account are refused (`KeySetup`). After saving, the clipboard is cleared.
- **Storing.** Each key is encrypted separately with AES-256-GCM. The record is bound to its provider and to the provider's address, so
  it cannot be moved into another slot (`Sealer`, `KeyVault`). The file is in a folder that Android never backs up.
- **Reading.** Only the client of a provider can read its key (`KeyReader`). The screens can save and delete keys and see the last four
  characters (`KeySlots`). A key is decrypted for each request and not kept in between.
- **Sending.** Each connection is tied to one host (`KeyedHttp`). Callers give a path and never a whole address. Redirects are not
  followed. Only HTTPS is allowed, and certificates installed by hand are not trusted.
- **Public logs.** The app also asks Android to accept only certificates that appear in the public logs (*certificate transparency*).
  Android skips this check when it has no current list of these logs, for example on a phone that was offline for months.

There is no certificate pinning except at Tinfoil. Providers can change their certificates at any time, and an outdated pin would lock
you out.

The best protection is outside of the app: a separate key for the phone, with a small [spending limit](providers.md#rules-for-every-key).

## The master key

All secrets on the phone are encrypted with one AES-256 master key. It is created on the phone by the Android Keystore and never leaves the
secure hardware. The app can use it but not read it, and it works only while the phone is unlocked.

Where it is depends on the phone. **Settings > Master key** says which case applies to yours:

| Case | Where the key is |
| --- | --- |
| The phone has a security chip (*StrongBox*, for example Titan M2 in a Pixel) | In this separate chip, which does nothing but guard secrets. That is the hardest place to attack |
| The phone has no security chip | In the protected area of the main processor (*Trusted Execution Environment*). Other apps and Android itself cannot read it. Many good phones work like this |
| The chip reports an error | In the main processor too, so that the app still works. This is decided once, when the key is created |
| There is no secure hardware | In software. This happens on emulators, and hardly on a phone that is sold with Android 16 |

The app tries the chip first, and also tests the new key once, because a few chips create a key and fail when it is used (`MasterKey`).
Afterwards, it asks Android where the key really is, instead of assuming it.

A phone without a screen lock counts as always unlocked, so the last rule helps only if you use a PIN, a password or a pattern. The key survives
when you change or remove the screen lock. It is lost when the app is uninstalled or the phone is reset. Then only a
[backup](user-guide.md#backup-and-moving-to-another-phone) helps.

## Chats on the phone

- **The database** is encrypted as a whole with [SQLCipher](https://www.zetetic.net/sqlcipher/). Its random key is encrypted with the
  master key (`HistoryKey`). [Storage](storage.md) describes the tables.
- **Deleting** overwrites the old content (`secure_delete`). "Erase everything" first destroys the key, which makes whatever is left of the
  file unreadable.
- **Android's backup** and the transfer to a new phone are switched off for the app.
- **Your own backup** is encrypted with your passphrase of at least 12 characters. An attacker who has the file can try as many
  passphrases as they like, so choose a long one.
- **A temporary chat** exists only in memory (`TemporaryRecord`). What is saved is the cost of each reply, with time, model and number of
  tokens. Android also gets no picture of it for the list of recent apps, and the keyboard is asked not to learn from it.
- **Any other chat** can be seen in the list of recent apps, and the keyboard may learn from what you type there. Google's keyboard keeps
  such texts in a file of its own on the phone. The app lock and blocked screenshots hide the picture. The keyboard has a setting of its own.
- **The app lock** is a door in front of the screens and not a second encryption. While it is closed, the chats are not even drawn
  (`LockGate`). Replies continue behind it. It uses the screen lock of the phone, so it is open when the phone has none.
- **Notifications** are off at the start and never contain text from a chat.
- **Password managers and Android's text analysis** are kept out of the whole app (`MainActivity`). Otherwise, a password manager could offer
  to save what you type, and Android would look at what is on the screen or selected.
- **Logs.** The app writes neither keys nor chats to the phone's log. Chat text never becomes part of a database command, because
  SQLite would repeat it in error messages.

A PDF that you save is not encrypted.

## Replies, images and documents can be hostile

Text from a model can be written by a stranger, for example when it has read a web page. Files can come from anyone.

- Images in a reply are never loaded. An address with your chat hidden in it would otherwise reach a stranger without a tap.
- Links show their whole address before they open.
- Replies are drawn by the app's own code. There is no web view and so nothing that could run a script.
- Markdown, formulas and documents have limits on size and depth, so that none of them can exhaust the memory. See
  [Reading and drawing](content.md).
- Every image you send is painted again. Only what can be seen is left, without the place, the time or the camera.
- Files from other apps are accepted only through Android's sharing (`content://`). Another app cannot name a file of Tacet itself.
- What other apps share waits in the message box until you send it.

## Permissions

| Permission | Why |
| --- | --- |
| Internet | To reach the providers |
| Foreground service, data sync | A reply continues when the screen is off |
| Notifications | Only asked for when you turn on "Say when a reply is ready" |
| Biometrics | For the app lock. The app learns only yes or no |

The app does not ask for photos, files, the microphone, contacts or the place. Android shows its own picker for images and files, and
the app gets only what you choose.

## What the app does not protect against

- **A phone that is rooted or infected while it is unlocked.** Software with full control can read the memory of any app.
- **The provider.** Tacet can choose strict companies, but it cannot check a promise. Only Tinfoil gives a proof.
- **Someone who knows the PIN of your phone.** They can also open the app lock.
- **Your keyboard.** It sees everything you type. Use one that you trust.
- **Apps that you allow to read the screen**, such as an assistant or a service for accessibility.
- **Whoever runs your network.** They can see which providers the app contacts and when, but not what it sends.
- **A weak passphrase** of a backup that gets into the wrong hands.
- **What a chat says about you.** Text can identify you even without a name.

## Check it yourself

- The source is here, and the [release page](releasing.md#check-a-download) explains how to check that a download was built from it.
- No library was hidden: `gradle/libs.versions.toml` lists those that the app asks for, and `gradle/verification-metadata.xml` pins the
  checksum of every file.
- With a debug build, this finds readable keys in the app's files. It should print nothing:

  ```
  adb shell run-as app.tacet.chat.debug grep -rlE 'sk-|tk_' .
  ```

- This counts keys in the phone's log. It should print 0:

  ```
  adb logcat -b all -d | grep -cE '(sk-|tk_)[A-Za-z0-9_-]{20,}'
  ```

- A network monitor such as PCAPdroid shows the addresses that the app contacts. They should be those in the
  [table above](#what-leaves-the-phone).

Found something? [SECURITY.md](../SECURITY.md) says how to report it.
