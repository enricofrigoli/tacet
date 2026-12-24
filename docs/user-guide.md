# User guide

- [First steps](#first-steps)
- [Chatting](#chatting)
- [Choosing a model](#choosing-a-model)
- [Images and documents](#images-and-documents)
- [Web search](#web-search)
- [Instructions](#instructions)
- [Temporary chats](#temporary-chats)
- [Finding and deleting chats](#finding-and-deleting-chats)
- [Sharing from other apps](#sharing-from-other-apps)
- [Saving a PDF](#saving-a-pdf)
- [What it costs](#what-it-costs)
- [Settings](#settings)
- [Backup and moving to another phone](#backup-and-moving-to-another-phone)
- [Updates](#updates)
- [If something does not work](#if-something-does-not-work)

## First steps

1. Install the app as the [README](../README.md#install) says.
2. Create an API key at one of the four providers. [Providers and keys](providers.md) explains how, and which one fits you.
3. Open Tacet, choose the provider, paste the key and tap **Check and save**. The app asks the provider whether the key works,
   encrypts it and clears the clipboard. If your keyboard keeps its own list of copied texts, delete the key there too.
4. Ask something.

You can add keys of the other providers later under **Settings > API keys**.

The app refuses keys that can manage an account, because they can do far more than answer chats.

## Chatting

Type into the box at the bottom and tap the arrow. The reply appears while the model writes it. The arrow becomes a square,
which stops the reply. What is already there stays.

Above a reply is the name of the model and the company that ran it. **Show thinking** opens what the model thought, if the
provider shows it. The line below the reply says how many tokens it used and what it cost. A tap on that line shows more, such
as the time it took.

The buttons below a reply:

- **Copy** puts the text of the reply on the clipboard.
- **Save as PDF** saves this reply or the whole chat.
- **Try again** (the round arrow) asks for another reply to the same question. Both stay, and small arrows switch between them.

The **pencil** next to a question changes it. That starts a new branch: the old question and everything after it stay, and the
arrows below the question lead back to them. Only the branch on the screen is sent to the model.

**Every message sends the whole chat again**, with all its images, documents and instructions, because the providers keep
nothing that the app could refer to. A long chat therefore costs more with every message. Start a new chat for a new subject.

A reply continues when you leave the app or lock the phone. If you want to hear about it, turn on **Settings > Notifications**.
The notification never contains text from the chat.

Replies can contain links. A tap first shows the whole address, because an address can carry text from your chat to a stranger's
server. Images in a reply are never loaded, only named, for the same reason.

## Choosing a model

The first button below the message box names the model. The one next to it says how long the model thinks.

The list shows the models of every provider for which you have a key, with their prices per million tokens. A million tokens
are roughly 750,000 English words. The first price is for what you send, the second for what the model writes. Thinking is
billed like writing.

**Thinking effort** offers only the levels that the chosen model knows. More effort often gives better answers to hard questions,
and costs more. "Default" leaves the choice to the model.

When a chat with messages would move to a less private provider, the app asks first, because the new provider receives
everything written in that chat so far. You can start a new chat instead.

For OpenRouter, the list contains only models that at least one company runs with strict zero data retention. That is why some
well-known models are missing.

## Images and documents

Tap **+** and choose **Images** or **Files**.

**Images.** Up to 8 per message. The app paints every image again, at most 2048 pixels wide or high, and removes the place, the
time, the camera and everything else that is hidden in the file. If the chosen model cannot see images, the app says so
before you send.

**Files.** PDF, Word, Excel, PowerPoint, OpenDocument, and text files such as CSV, JSON or program code. The app reads the file on
the phone and sends only its text. The file itself is neither sent nor kept. Tap a file in the message box to see exactly what
the model gets, and about how many tokens that is.

- A scanned PDF has no text, so its pages are sent as images, at most the first 20.
- For other PDFs, the same view offers **Send the pages as images**. That is better for formulas and drawings, and it costs more.
- Files with a password cannot be read. A file may have up to 50 MB and two million characters of text.

A chat can hold up to 40 MB of images. After that, start a new one.

## Web search

Tap **+** > **Web search**. The switch belongs to the chat and is off in every new one. While it is on, the model decides by
itself whether to search and with which words.

- It works with models from OpenRouter and Tinfoil. The list of models shows only suitable ones while the search is on.
- With **OpenRouter**, a search costs about $0.007, plus the tokens of what it finds. The search company, Exa, may keep the words and use them to improve its products and train its models.
- With **Tinfoil**, a reply that searches costs $0.05 more. A sealed server removes the personal details that it recognizes, and
  Exa does not learn who asks. Use it for private questions.

While the model works, you see what it searches for. The small button in the reply lists the words and the sources. The app itself
loads none of these pages. They open only when you tap them, in your browser.

If you write the address of a page into your message, the model can also open pages on that server. It cannot open others with
OpenRouter, because an address can carry text from your chat. With Tinfoil it can open any page, except in a chat with a
document where you have not written an address.

## Instructions

Tap **+** > **Instructions** to tell the model something for the whole chat, for example "Answer in one sentence" or "I am a
beginner in Kotlin". Saved instructions appear in a list and can be used in other chats.

Each chat keeps its own copy. If you change or delete saved instructions later, old chats do not change. Instructions are sent
and paid for with every message.

## Temporary chats

The button with the dashed speech bubble at the top right opens a temporary chat. You recognize it by the darker background.

- Its messages are never written to the storage. Only the cost of each reply is logged, without any text.
- It stays while you use other chats, and keeps replying. The same button leads back to it.
- It is gone when you close the app, for example by swiping it away in the list of recent apps, or when Android needs the memory.
- Only here does the app ask the keyboard not to learn from what you type. Most keyboards respect that, but none has to.
- Instructions that you write there are not saved.

The provider treats a temporary chat like any other. What it keeps depends on the [provider](providers.md) only.

## Finding and deleting chats

The menu at the top left lists your chats, newest first. The search looks through the titles and all messages. A tap on a result
opens the chat at the right place.

The bin next to a chat deletes it. **Settings > Chats** can delete old chats by itself after 7, 30 or 90 days. This is off at the
start. It counts from the last message in a chat.

The log of what replies cost stays when a chat is deleted. It contains no text.

## Sharing from other apps

- In another app, choose **Share** and then **Tacet** for text, images and files.
- Select text anywhere and choose **Tacet** in the menu that appears.

Both open a new chat and put everything into the message box. Nothing is sent until you tap the arrow.

## Saving a PDF

The arrow below a reply saves the reply or the whole chat as a PDF, with tables, code and formulas. Links are listed at the end.

A PDF is a normal file. It is not encrypted, and every app that may read your files can open it.

## What it costs

**Usage** in the menu shows what the replies of a month have cost, by provider and model.

- OpenRouter and Tinfoil report the real cost of every reply.
- Anthropic and OpenAI report only the tokens. The app multiplies them with the prices in OpenRouter's public list and marks the
  result with ≈. What counts is the bill of the company.

**Use of your key somewhere else.** OpenRouter tells the app what the key has spent in total. When that is at least one cent
more than the app has sent, a red dot appears on the menu button. **Usage > OpenRouter** then shows the difference. If that was
you, tap **That was me**. If not, replace the key and delete the old one at OpenRouter. The other providers do not offer this to a
normal key.

## Settings

| Setting | What it does | At the start |
| --- | --- | --- |
| Check for updates | Asks GitHub once a day for a new version | On |
| API keys | Adds, replaces and removes keys. The question mark explains what each provider does with your chats | |
| What happens to your chats | Explains the way of a chat, on the phone and at each provider | |
| Master key | Says where the key is that encrypts everything on this phone | |
| Allow providers that keep chats | Turns Anthropic and OpenAI off completely when it is off | On |
| OpenRouter account | Says whether your account also refuses companies that keep chats | |
| Light or dark, Wallpaper colours | The look of the app | System, off |
| App lock | Asks for your fingerprint or PIN, at once or some minutes after you leave the app, and hides the app in the list of recent apps. Needs a screen lock on the phone | Off |
| Block screenshots | Also blocks recording and sharing the screen | Off |
| Say when a reply is ready | A notification without text from the chat, only while you are not in the app | Off |
| Delete old chats by themselves | After 7, 30 or 90 days without a new message | Never |
| Backup | Exports and imports all chats | |
| Erase everything | Deletes chats, instructions, the log of costs, the keys and the master key. The other settings stay as they are | |

The app lock keeps people out who hold your unlocked phone. The keys and chats are encrypted with or without it.

## Backup and moving to another phone

Android's own backup is switched off for this app, so uninstalling the app or losing the phone also loses the chats. To keep them:

1. Under **Settings > Chats > Backup**, tap **Export**, choose a place outside of this phone and a passphrase with at least 12 characters. Several random words
   are a good choice. Nobody can open the file without the passphrase.
2. On the other phone, install Tacet, enter a key and tap **Import** in the same place.

The file contains all saved chats with their images and documents, the instructions and the log of costs. It does not contain API
keys or temporary chats. Importing adds chats and never replaces any. Chats that are already there are skipped.

Export from time to time and before you change phones. The backup is a normal SQLCipher 4 database, so you can also open it on a
computer, for example with DB Browser for SQLite in its SQLCipher edition.

## Updates

When there is a new version, the app shows a message. **Download** opens the file in your browser. Open the downloaded file, and
Android installs it over the old version. Your chats and keys stay. **Later** hides the message for this version. The top of the
settings still offers it.

You can also subscribe to the releases on GitHub (**Watch > Custom > Releases**) and turn the check off.

Never uninstall the old version to install a new one, because that deletes your chats. If Android refuses an update, the file is
probably not from this project. See [Check a download](releasing.md#check-a-download).

## If something does not work

| What you see | What to do |
| --- | --- |
| The key was rejected | It was deleted or has expired, or you copied only a part. Create a new one |
| No credit is left, or a limit is reached | Add credit or raise the limit of the key on the provider's website |
| No provider with zero data retention offers this model | Choose another model. The app does not weaken the rule |
| The list of providers without data retention could not be read | Check your connection, then **Settings > OpenRouter account > Check now** |
| The server of Tinfoil could not prove that it is sealed | Nothing was sent. Try again later or choose another provider |
| The chat is longer than the model can read | Choose a model with more context, a shorter document, or start a new chat |
| Your chats cannot be opened | Nothing was deleted. Try again, and restart the phone if that does not help. If the chats stay closed, the master key is damaged. Then start again and import a backup |
| The app says that a reply was interrupted | Android or you closed the app during the reply. Ask again |

If none of this helps, please [open an issue](../../../issues). Leave out keys and private text.
