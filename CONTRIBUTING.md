# Contributing

Thank you for looking into this. Reports of problems and ideas are welcome as [issues](../../issues). For a larger change,
please open an issue before you write the code, so that nobody works in vain.

## What the app is meant to be

A small, private chat app for people who use their own API keys. That leads to a few decisions:

- **No server, no account, no analytics, no crash reports.** The app talks to the providers and to GitHub, and to nobody else.
- **Few libraries.** Every library runs in the same process as the API keys. A new one needs a very good reason.
- **Few permissions.** The manifest names all of them, with the reason.
- **Privacy is built in and not advertised.** The screens carry no badges or banners. Explanations are in the settings, behind
  a question mark.
- **Quiet.** No notifications unless the user turns them on.

## Rules that must not break

These protect the user. Most of them have tests, and when such a test fails, the code is wrong and not the test.

1. An API key goes only to the host of its provider. HTTPS only, no redirects, no certificates that were installed by hand.
2. Only a provider's own client can read its key, through `KeyReader`. The screens get `KeySlots`, which can save and delete.
3. Every request to OpenRouter carries `provider.zdr: true` and `provider.data_collection: "deny"`. There is no switch for this,
   and nothing is sent again without it.
4. Nothing goes to Tinfoil before `TinfoilServer` has checked the server.
5. Keys and the text of chats are never logged, and never part of an SQL statement or an error message.
6. Nothing of a temporary chat reaches the storage, except what a reply has used.
7. Images only through `PictureReader`, which paints them again without the hidden details.
8. Nothing in a reply loads by itself. Links show their whole address before they open.
9. What other apps share waits in the message box and is never sent by itself.
10. The limits on the size and depth of Markdown, formulas and documents stay, because all of these can be hostile.

[Privacy and security](docs/privacy.md) gives the reasons, and [Architecture](docs/architecture.md) shows where each rule lives.

## Before you open a pull request

```
./gradlew testDebugUnitTest
./gradlew lintRelease assembleRelease
```

Changes to the database, to images, documents, the PDF export or Tinfoil also need the
[tests on an emulator](docs/building.md#tests-on-an-emulator). GitHub does not run those.

- Follow the style of the code around your change. Comments say why something is done, not what the next line does.
- Every new behaviour gets a test, if a test can show it.
- Texts for the user are in `strings.xml`, in plain words and without jargon.
- When you change what is stored or sent, change the documentation in the same pull request.
- Tests and examples use made-up keys. Never put a real one into code, a commit, an issue or a screenshot.

By sending a change, you agree that it is published under the [GNU General Public License, version 3](LICENSE).
