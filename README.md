<p align="center"><img src="docs/images/logo.png" width="112" alt=""></p>
<h1 align="center">Tacet</h1>
<p align="center">A private Android chat app for large language models, with your own API keys.</p>

Tacet talks straight from your phone to the provider you choose. There is no server in between, no account, no analytics and
no crash reporting. Your chats and keys are encrypted on the phone and stay there.

The name comes from sheet music: *tacet* says that an instrument is silent.

| | | |
| --- | --- | --- |
| ![A chat with a formula and a table](docs/images/chat-dark.png) | ![Choosing a model and how long it thinks](docs/images/models.png) | ![The settings, with the version at the top](docs/images/settings.png) |
| ![The same chat in light mode](docs/images/chat-light.png) | ![An empty temporary chat](docs/images/temporary.png) | ![What the replies of a month have cost](docs/images/usage.png) |

*The pictures show made-up chats and a made-up key.*

> [!NOTE]
> Tacet is an early version (0.x). It is used on a Pixel 7 with Android 17 and tested on emulators with Android 16.
> Other phones have not been tried yet. The connections to Anthropic and OpenAI and the web search have only been tested
> against made-up servers so far. If something does not work, please [open an issue](../../issues).

## What it can do

- **Four providers:** [OpenRouter](https://openrouter.ai), [Tinfoil](https://tinfoil.sh), [Anthropic](https://www.anthropic.com)
  and [OpenAI](https://openai.com). One key is enough to start.
- **Models and thinking:** choose the model and how long it thinks for every message, with the prices next to the names.
- **Images and documents:** photos, PDF, Word, Excel, PowerPoint, OpenDocument and text files. Documents are read on the phone.
- **Web search:** a switch for each chat, with models from OpenRouter and Tinfoil.
- **Formatted replies:** Markdown, tables, program code and mathematical formulas, drawn without a web view.
- **Branches:** change an earlier question or ask again. The old version stays.
- **Instructions** for a chat, which you can save and use again.
- **Temporary chats** that never touch the storage.
- **Search** through all chats, **PDF export**, and an **encrypted backup** file.
- **Costs:** what every reply has cost, by month, provider and model, and a warning when your OpenRouter key was used
  somewhere else.
- **Sharing:** send text, images and files to Tacet from other apps.
- **Optional protection:** app lock, blocked screenshots and automatic deletion of old chats.

The [user guide](docs/user-guide.md) explains all of it.

## Who can read your chats

That depends on the provider. The app has three levels and asks before a chat moves to a less private one.

| Provider | Who can read a chat | What is kept |
| --- | --- | --- |
| Tinfoil | Only a sealed server, which proves to your phone what it runs before anything is sent | Nothing after the reply |
| OpenRouter | OpenRouter, and the company that runs the model | Nothing, by policy. The app allows only companies with zero data retention |
| Anthropic, OpenAI | The company | Chats for about 30 days, longer if they are flagged |

What the app does to enforce this, and where the limits are, is in [Privacy and security](docs/privacy.md).

## Install

You need a phone with **Android 16 or newer** and a 64-bit ARM processor, which almost every phone with that version has.

1. Open the [releases](../../releases) on your phone and download the file `tacet-….apk` of the newest version. Early
   versions are marked as pre-releases.
2. Open the file. Android asks once whether your browser may install apps.
3. Enter an API key. [Providers and keys](docs/providers.md) says how to create one with a spending limit.

The app looks for a new version once a day and shows a message with a download link. You can turn that off at the top of the
settings. It is not on the Play Store, and there are no plans for that.

To check that a file really comes from this project, see [Check a download](docs/releasing.md#check-a-download).

## Documentation

For users:

- [User guide](docs/user-guide.md): every function, from the first chat to moving to a new phone
- [Providers and keys](docs/providers.md): how to create a safe key at each provider, and what it costs
- [Privacy and security](docs/privacy.md): what is protected, what leaves the phone, and what the app cannot do
- [Changelog](CHANGELOG.md)

For developers:

- [Building and testing](docs/building.md)
- [Architecture](docs/architecture.md): the parts of the app and the rules between them
- [Provider formats](docs/provider-apis.md): what exactly is sent and how the answers are read
- [Storage](docs/storage.md): the encrypted files, the tables and the backup format
- [Reading and drawing](docs/content.md): documents, images, Markdown, formulas and PDF export
- [Releases](docs/releasing.md): how GitHub builds, signs and publishes a version
- [Contributing](CONTRIBUTING.md) and [reporting a security problem](SECURITY.md)

## Build it yourself

With Java 17 and the Android SDK:

```
./gradlew installDebug
```

This installs "Tacet (test)" next to the real app. [Building and testing](docs/building.md) has the details.

## Licence

Tacet is free software under the [GNU General Public License, version 3](LICENSE). The licences of the libraries are in the
app, under **Settings > Licences**, and in [`licences.json`](app/src/main/assets/licences.json).

Tacet does not belong to any of the providers named here. Their names belong to them.
