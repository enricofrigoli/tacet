# Providers and keys

You need an account and an API key at one provider. You pay the provider for what you use, and Tacet costs nothing.

- [Which one?](#which-one)
- [Rules for every key](#rules-for-every-key)
- [OpenRouter](#openrouter)
- [Tinfoil](#tinfoil)
- [Anthropic](#anthropic)
- [OpenAI](#openai)
- [If a phone or a key is lost](#if-a-phone-or-a-key-is-lost)

## Which one?

| | OpenRouter | Tinfoil | Anthropic, OpenAI |
| --- | --- | --- | --- |
| Models | The widest choice, minus those without zero data retention | A few open models | Claude, or GPT |
| Who can read a chat | OpenRouter and the company that runs the model | Only the sealed server | The company |
| What is kept | Nothing, by policy | Nothing | Chats for about 30 days |
| Can the app check that? | It checks the lists and sends the rule with every request, but has to believe the companies | Yes, with a proof signed by the server's processor | No |
| Web search | Yes | Yes, more private | No |
| Cost of a reply | Exact | Exact | Estimate |

Start with OpenRouter if you want many models, and with Tinfoil if privacy matters most. You can use several side by side.

The terms of the providers can change. This page describes them as of December 2026.

## Rules for every key

- **Create a separate key for this phone.** Then you can delete it without touching anything else.
- **Give it a spending limit** and, where possible, an expiry date. The limit is the most that a stolen key can cost you.
- **Never use an admin or management key.** The app recognizes and refuses them.
- Save the addresses of the key pages in your password manager. You need them if the phone is gone.

## OpenRouter

OpenRouter passes your chat on to one of many companies. The app allows only companies with **zero data retention** (ZDR), and it
also leaves out those that keep prompts to look for abuse, which OpenRouter calls *Safety Retention*.

1. Create an account on [openrouter.ai](https://openrouter.ai) and add credit.
2. In the [privacy settings](https://openrouter.ai/settings/privacy), turn on ZDR for every model group and set Safety Retention to
   "ZDR only". The app enforces both rules by itself. With this setting, your account does too, so a mistake in the app could not
   send a chat to the wrong company.
3. Create a [key](https://openrouter.ai/settings/keys) with a small limit, for example $5 per month, and an expiry date.
4. Enter it in the app. **Settings > OpenRouter account** says whether the account is strict.

If you have Python on a computer, you can test the account itself:

```
python3 tools/check_zdr.py
```

It asks for the key at a hidden prompt, sends harmless test requests and ends with ALL PASSED when OpenRouter refuses what it should.
It tries examples from each model group, and not every model.

**Good to know**

- OpenRouter itself notes the time, the model and the number of tokens of each request, but not the text.
- It checks every request for child sexual abuse material, also with zero data retention, and may keep one that is flagged.
- Zero data retention does not cover the web search. The words of a search go to the company Exa, whose terms allow it to keep them.
- Some models are missing, because every company that runs them keeps prompts.

More: [OpenRouter about zero data retention](https://openrouter.ai/docs/guides/privacy/zero-data-retention).

## Tinfoil

Tinfoil runs open models on sealed servers, called *confidential computing*. Its own staff cannot look into them. You do not have to
believe that: before anything is sent, also the key, the app checks a proof signed by the processor of the server.

- The signature leads back to the maker of the processor, AMD or Intel.
- The server runs the code that Tinfoil has published, according to a public log.
- The encrypted connection ends inside that server.

If one of these is wrong, nothing is sent.

1. Create an account on [tinfoil.sh](https://tinfoil.sh) and add credit.
2. Leave automatic recharging off. Then the credit is the most that can be lost.
3. Create a key for this phone, with a spend limit and an expiry date. The limit counts everything the key ever uses, so raise it
   when it runs out.

**Good to know**

- You still trust the makers of the processors, the published code and the library that does the check.
- Tinfoil sees your IP address, the time, the model and the number of tokens, and keeps security logs for up to 90 days.

More: [Tinfoil's documentation](https://docs.tinfoil.sh).

## Anthropic

Anthropic can read your chats and keeps them for about 30 days, longer if its checks flag one. By default, it does not train on them.

1. Create an account on [platform.claude.com](https://platform.claude.com) and add credit.
2. Set a monthly spending limit. It counts for the whole account or for a workspace, not for one key. If you use the API elsewhere
   too, create a workspace for this phone.
3. Create a normal API key (`sk-ant-api…`).

When a model declines to answer, the app shows that. It does not send your question to another model by itself.

## OpenAI

OpenAI can read your chats and keeps them for about 30 days to look for abuse. By default, it does not train on them. The app
always asks OpenAI not to store the replies on top of that (`store: false`).

1. Create an account on [platform.openai.com](https://platform.openai.com) and add credit.
2. Create a project for this phone and set its spending limit.
3. Create a **restricted** key with these permissions and no others:
   - List models: Read
   - Model capabilities: Request
   - Responses: Write

If your organization is not verified, OpenAI does not show how the model thinks. The answers still arrive.

## If a phone or a key is lost

1. Open the key pages of your providers on another device and delete the keys of the phone.
2. Look at the usage pages for anything that was not you.
3. Create new keys for the new phone, and import your last [backup](user-guide.md#backup-and-moving-to-another-phone).

Someone who finds a locked phone cannot read the keys or chats, because the master key works only while the phone is unlocked.
Deleting the keys is still the right thing to do.
