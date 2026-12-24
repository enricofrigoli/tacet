# Reporting a security problem

Please do not open a public issue for something that could put chats or keys at risk. Use **Security > Report a vulnerability**
on the page of this repository instead. Only the maintainer can read such a report.

It helps to say which version you use, on which phone, and how to see the problem. Never include a real API key or a private
chat.

Tacet is made by one person in their spare time, so an answer can take a few days. Only the newest version gets fixes.

## What counts

Problems in this list are always worth a report:

- A key that goes to an address other than its provider's, or that shows up in a log, a backup or an error message
- Text of a chat that leaves the phone in another way than to the chosen provider
- A request to OpenRouter without zero data retention, or one to Tinfoil without the check of the server
- A reply, an image or a document that makes the app load something from the internet by itself, or that crashes it
- A way around the app lock, or a trace of a temporary chat on the storage

[Privacy and security](docs/privacy.md) also says what the app does not protect against, such as a phone that is rooted or
infected while it is unlocked.
