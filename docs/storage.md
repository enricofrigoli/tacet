# Storage

Everything is in the folder `no_backup` inside the app's private storage, which Android leaves out of its backups. On top of that,
`allowBackup` is off and `data_extraction_rules.xml` excludes everything.

| File | Content | Protection |
| --- | --- | --- |
| `keys.preferences_pb` | The API keys and the key of the database | Each entry encrypted with the master key |
| `history.db` | Chats, images, documents, instructions and the log of costs | SQLCipher |
| `settings.preferences_pb` | The settings | None. It contains no key and no text from a chat |
| `backup/` | Exists only during an export or import | Holds only the encrypted form |

## Encrypted records

`Sealer` encrypts small secrets with AES-256-GCM. A record is Base64 of these bytes:

| Bytes | Content |
| --- | --- |
| 1 | Version, currently 1 |
| 1 | Length of the nonce |
| 12 | The nonce, chosen by the keystore |
| rest | The encrypted secret with its 16-byte tag |

The *context* is part of the calculation but not of the record. For an API key it is `tacet|<PROVIDER>|<host>`, for the database it is
`tacet|history`. A record that is opened with another context fails.

In `keys.preferences_pb`, a provider has the entries `<PROVIDER>.sealed` and `<PROVIDER>.last_four`. The key of the database is in
`history.sealed`.

A damaged file counts as empty. If the key of the database cannot be opened, `history.db` stays untouched, because the key may work again
later. The app then offers to try again or to start over.

`MasterKey` needs an unlocked phone. Everything that uses it goes through `UnlockedPhone`, which waits for the unlock. Without that, a
history that is fine would look unreadable.

## The database

SQLCipher 4 with a random 256-bit key. Foreign keys and `secure_delete` are on. The version of the tables is in `user_version`,
currently **5**.

### `conversation`

| Column | Meaning |
| --- | --- |
| `id` | Number of the chat |
| `title` | The first words of the first question, at most 60 characters. No model is asked for a title |
| `provider`, `model`, `effort` | The choice for the next message |
| `created_at`, `changed_at` | Milliseconds since 1970 |
| `last_message_id` | The end of the branch that is on the screen |
| `instructions_name`, `instructions` | The chat's own copy |
| `searches_web` | 1 while the web search is on |

### `message`

| Column | Meaning |
| --- | --- |
| `id`, `conversation_id` | A message disappears with its chat |
| `parent_id` | The message that this one follows, or null for the first one. This makes the branches |
| `role` | `USER` or `ASSISTANT` |
| `text`, `thinking` | What was written, and what the model thought |
| `state` | `WRITING`, `DONE`, `STOPPED` or `FAILED` |
| `problem`, `problem_detail` | Why a reply failed, and the provider's own words |
| `hit_length_limit` | 1 when the reply was cut off |
| `provider`, `model` | Who answered |
| `usage_id` | The line in `usage` |
| `created_at` | |

A running reply is saved once a second. One that is still `WRITING` when it is read from the database was interrupted.

### `usage`

One line per reply. It has no text and no link to the chat, because it stays when the chat is deleted.

| Column | Meaning |
| --- | --- |
| `sent_at`, `duration_ms` | When, and how long it took |
| `provider`, `privacy`, `model`, `effort` | What was asked |
| `served_by` | The company that ran the model |
| `tokens_in`, `tokens_out`, `tokens_thinking` | `tokens_thinking` is a part of `tokens_out` |
| `cost`, `currency`, `is_estimate` | In US dollars. An estimate comes from a price list |
| `generation_id` | The provider's number for the reply. With it, the cost of a stopped reply can be asked for later |
| `key_ending` | The last four characters of the key that paid |

### `picture`, `document`, `web_step`, `prompt`

| Table | Columns |
| --- | --- |
| `picture` | `message_id`, `jpeg`, and `document_id` when it is a page of a document |
| `document` | `message_id`, `name`, `page_count`, `text`. The file itself is not kept |
| `web_step` | `message_id`, `kind` (`SEARCH`, `OPEN`, `FOUND`, `CITED`), `text`, `title` |
| `prompt` | `name`, `text` of saved instructions |

### Changing the tables

1. Raise `VERSION` in `ChatDatabase.kt` and add the new statements to `migrate`. Never change the statements of older versions.
2. `migrate` also runs for old backups when they are imported, so it must work for them too.
3. Extend `copyChats` if a new table belongs to a message, or it will be missing after an import.
4. Add a test to `ChatDatabaseTest` that starts with the old tables.
5. Update this page.

A database with a newer version than the app is refused and left alone.

| Version | What was new |
| --- | --- |
| 1 | Chats, messages, usage |
| 2 | The provider of a chat and a message |
| 3 | `key_ending` |
| 4 | Branches, instructions, images |
| 5 | Documents, web search |

## Temporary chats

They use the same code as saved chats, with `TemporaryRecord` in the place of the database. It keeps nothing and passes on only the line for
`usage`. Its numbers are negative, so they can never be mixed up with saved ones.

## Backup format

An export is a normal SQLCipher 4 database with the tables above, encrypted with your passphrase and SQLCipher's default settings
(`sqlcipher_export`). To read it on a computer:

```
$ sqlcipher tacet-2026-12-24.db
sqlite> PRAGMA key = 'your passphrase';
sqlite> SELECT title FROM conversation;
```

Importing never changes or deletes anything on the phone:

- A chat counts as the same when `created_at` and `title` are equal. It is skipped if the one on the phone is as new or newer. Otherwise it
  is added next to it.
- Lines in `usage` with the same time, duration and model are not added twice.
- All of it happens in one transaction. If something fails, nothing was added.
