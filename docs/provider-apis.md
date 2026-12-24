# Provider formats

What the app sends to each provider and how it reads the answers, as of December 2026.

- [Common rules](#common-rules)
- [OpenRouter](#openrouter)
- [Tinfoil](#tinfoil)
- [Anthropic](#anthropic)
- [OpenAI](#openai)
- [GitHub](#github)

## Common rules

- HTTPS only, one host per provider, no redirects. The key is in the header `Authorization: Bearer …`. Only Tinfoil's library follows
  redirects, and only while it loads the proof of the server, without a key.
- No name, device or user identifier is sent, and not the version of the app. `User-Agent` only names the HTTP library. OpenRouter's optional
  headers with the name of the app are left out.
- Replies are streamed as server-sent events. Comment lines are skipped. An event that is cut off at the end is dropped.
- Unknown fields and unknown kinds of events are ignored, because all providers say that new ones can appear at any time.
- A connection may be silent for 90 seconds. For Anthropic and OpenAI it is 10 minutes, because a model can think that long without a sign.
- The lists are kept in memory only. While the app runs, lists of models are loaded again after six hours, and the public price list after a day.
- Images are JPEG in Base64. A document becomes text in front of the question:

  ```
  <document name="notes.pdf">
  [Page 1]
  …
  </document>
  ```

- Instructions go where each provider wants them. While the web search is on, the line `Today is 2026-12-24.` follows, because a model would
  otherwise search for news from the time of its training.

| | OpenRouter | Tinfoil | Anthropic | OpenAI |
| --- | --- | --- | --- | --- |
| Base | `openrouter.ai/api/v1` | `inference.tinfoil.sh/v1` | `api.anthropic.com/v1` | `api.openai.com/v1` |
| Chat | `chat/completions` | `chat/completions` | `messages` | `responses` |
| Models | `models/user`, `endpoints/zdr` | `models` | `models` | `models` |
| Check of a key | `key` | An empty chat | `models` | `models` |
| Effort | `reasoning.effort` | `reasoning_effort` | `output_config.effort` | `reasoning.effort` |
| Cost | In the reply | In a trailer | Calculated | Calculated |
| Code | `openrouter/` | `direct/TinfoilApi` | `direct/AnthropicApi` | `direct/OpenAiApi` |

## OpenRouter

```json
{
  "model": "openai/gpt-oss-120b",
  "messages": [
    { "role": "system", "content": "Answer in one sentence." },
    { "role": "user", "content": "Why does bread dough need to rest?" }
  ],
  "stream": true,
  "reasoning": { "effort": "high" },
  "provider": { "zdr": true, "data_collection": "deny", "ignore": ["some-provider"] }
}
```

- `provider` is part of every request. `ignore` names the companies that may keep prompts to look for abuse for this model.
- **Models.** `models/user` contains what the account may use. `endpoints/zdr` contains the companies with zero data retention, each with
  `safety_retention`. Only a clear `false` counts as strict. `ZdrCatalog` combines both.
- **Account check.** If `models/user` contains a real model that no strict company offers, the account allows more than it should. The settings
  then say so.
- **Web search** adds two tools that OpenRouter runs itself:

  ```json
  "tools": [
    { "type": "openrouter:web_search", "parameters": { "engine": "exa", "max_results": 5, "max_uses": 5 } },
    { "type": "openrouter:web_fetch", "parameters": { "engine": "openrouter", "allowed_domains": ["example.com"], "max_uses": 5 } }
  ]
  ```

  The second one is there only when the user has written an address into the chat. The engine is named, because OpenRouter would otherwise choose
  one by itself.
- **Reading.** Thinking is in `delta.reasoning_details`, or else in `delta.reasoning`. Searches appear there as
  `reasoning.server_tool_call`, and sources in `delta.annotations` as `url_citation`. The last piece has `usage` with the exact `cost`.
- **Errors** in the middle of a stream arrive with HTTP status 200 and the real code in `error.code`.
- **Cost of a stopped reply:** `generation?id=…`, some time later.
- **Use of the key:** `key` returns the limit, the expiry date and the totals of the day, week and month in UTC. `is_management_key` makes the app
  refuse the key.

## Tinfoil

The same format as OpenRouter, with these differences:

```json
{
  "model": "gpt-oss-120b",
  "stream": true,
  "stream_options": { "include_usage": true },
  "reasoning_effort": "high",
  "user_cache_secret": "<64 random hexadecimal digits>",
  "web_search_options": { "external_web_access": false },
  "messages": []
}
```

- All requests go through the connection that `TinfoilServer` has checked. The code that counts is `tinfoilsh/confidential-model-router`.
- `user_cache_secret` separates this app's cached prompts from all others. It is new at every start.
- `web_search_options` is there only while the search is on. `external_web_access: false` keeps the model from opening addresses. It is set when the
  chat has a document and the user has not named a page. In all other cases the model can open any page.
- **Check of a key.** The list of models is public, so it says nothing about the key. The app sends a chat without messages, which is refused for
  free, and looks at the reason.
- **Headers.** `X-Tinfoil-Request-Usage-Metrics: true` asks for the cost. It arrives after the reply in the trailer `X-Tinfoil-Usage-Metrics`,
  as in `prompt=67,completion=42,cost_usd=0.000042`. Without it, the app estimates the cost. `X-Tinfoil-Events: web_search` asks for reports about
  the search.
- **Reports** stand in the text as `<tinfoil-event>{…}</tinfoil-event>` and can be cut anywhere. `TinfoilReports` takes them out.

## Anthropic

```json
{
  "model": "claude-opus-5-6",
  "max_tokens": 64000,
  "stream": true,
  "system": "Answer in one sentence.",
  "messages": [{ "role": "user", "content": "Why does bread dough need to rest?" }],
  "thinking": { "type": "adaptive", "display": "summarized" },
  "output_config": { "effort": "high" }
}
```

- The header `anthropic-version` goes with every request.
- `max_tokens` is required and includes the thinking. The app asks for 64,000, or less if the model allows less.
- Anthropic's list says which models can think, which levels of effort they have and whether they see images.
- `thinking: { "type": "disabled" }` is sent only for the effort "Off", and only to models that allow it.
- Images come before the text.
- The stop reason `refusal` becomes "declined to answer". The app does not turn to another model.
- Prices come from OpenRouter's public list. `claude-haiku-4-5-20251001` is `anthropic/claude-haiku-4.5` there.

## OpenAI

```json
{
  "model": "gpt-6.2-sol",
  "stream": true,
  "store": false,
  "instructions": "Answer in one sentence.",
  "input": [{ "role": "user", "content": "Why does bread dough need to rest?" }],
  "reasoning": { "effort": "high", "summary": "auto" }
}
```

- `store: false` is part of every request. Without it, OpenAI also keeps every reply where its website shows it.
- OpenAI's list has only names. The app shows a model when OpenRouter's public list knows it too, because only that one says what the model can do.
- OpenAI refuses `summary` for organizations that it has not verified. The app then sends the request once more without it and remembers that until the
  list of models is loaded again.

## GitHub

```
GET https://api.github.com/repositories/<number>/releases?per_page=20
Accept: application/vnd.github+json
User-Agent: Tacet
```

No key and no version. Drafts are ignored. From every other release, the app reads `tag_name` and the first `browser_download_url` that ends in `.apk`
and is on `https://github.com/`.
