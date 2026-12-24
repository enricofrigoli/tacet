# Changelog

The numbers follow `versionName` in `app/build.gradle.kts`. As long as they begin with 0, anything can still change, but the
chats of an older version always stay readable.

## 0.9.1 (December 2026)

The first public version. It contains what an audit of the whole app found:

- Password managers could still offer to save what you typed into instructions and other boxes, and got the text for it. They get nothing now
- Android no longer analyses the text that you select
- A model is not offered when OpenRouter's lists do not name a company that may keep its prompts
- "Erase everything" also forgets what the settings knew about the use of the key
- Damaged settings look for no updates
- A library no longer asks Google Play services for an emoji font
- The documentation says more exactly what the web search, the keyboard, the certificates and the lists do

## 0.9 (December 2026)

Not published.

- A new logo: bars that fade into silence
- The settings begin with the version. The app looks for a new one once a day and shows a message with a download link
- A page with the licences of all libraries
- The app works on phones whose security chip is missing or reports an error, and the settings explain where the master key is
- More room for the chats in the menu when the phone lies on its side

Versions 0.1 to 0.8 were not published either:

- Chats with OpenRouter, Tinfoil, Anthropic and OpenAI, with a choice of models and thinking effort
- Encrypted history, temporary chats, search, branches and instructions
- Images, documents, web search and PDF export
- Markdown, tables, code and formulas
- Costs by month, provider and model, and a warning when the OpenRouter key was used elsewhere
- App lock, blocked screenshots, automatic deletion, and an encrypted backup
