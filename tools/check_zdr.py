#!/usr/bin/env python3
"""Checks that OpenRouter itself enforces zero data retention (ZDR) for one API key.

Run it before the app gets the key, and again after changing OpenRouter's privacy settings:

    python3 tools/check_zdr.py

You type the key at a prompt, so it stays out of your shell history. The only text sent to a
model is TEST_PROMPT. Refused requests are free. If the settings are wrong, the answers can cost a few cents.
"""

import getpass
import json
import sys
import urllib.error
import urllib.request

BASE = "https://openrouter.ai/api/v1"
APP_MODEL = "openai/gpt-oss-120b"  # cheap, and offered by several strict providers
TEST_PROMPT = "Reply with the word ok."

# OpenRouter switches ZDR on per model group. Every model outside these belongs to "All other models".
GROUPS = {"Anthropic": "anthropic/", "OpenAI": "openai/", "Google": "google/", "SpaceXSI": "x-ai/"}
OTHER = "All other models"

ZDR_WORDS = ("zero data retention", "zdr")


class NoRedirects(urllib.request.HTTPRedirectHandler):
    """A followed redirect could carry the key to another host."""

    def redirect_request(self, *args, **kwargs):
        return None


HTTP = urllib.request.build_opener(NoRedirects)


def call(path, key=None, body=None):
    """Returns (HTTP status, parsed JSON)."""
    # Some firewalls refuse Python's default User-Agent.
    headers = {"Content-Type": "application/json", "User-Agent": "zdr-check"}
    if key:
        headers["Authorization"] = f"Bearer {key}"
    data = json.dumps(body).encode() if body else None
    request = urllib.request.Request(f"{BASE}/{path}", data=data, headers=headers)
    try:
        with HTTP.open(request, timeout=90) as response:
            return response.status, json.load(response)
    except urllib.error.HTTPError as error:
        text = error.read().decode(errors="replace")
        try:
            return error.code, json.loads(text)
        except ValueError:
            return error.code, {"error": {"message": text[:200]}}


def message_in(answer):
    error = answer.get("error")
    return error.get("message", "no message") if isinstance(error, dict) else str(error)


def ask(key, model, provider=None):
    body = {
        "model": model,
        "messages": [{"role": "user", "content": TEST_PROMPT}],
        "max_tokens": 200,
    }
    if provider:
        body["provider"] = provider
    return call("chat/completions", key, body)


def check_key(key):
    status, answer = call("key", key)
    if status != 200:
        sys.exit(f"STOP     OpenRouter rejected the key: {message_in(answer)}")
    info = answer["data"]
    if info.get("is_management_key") or info.get("is_provisioning_key"):
        sys.exit("STOP     This is a management key. It can create other keys. Use a normal key.")
    limit = info.get("limit")
    if limit is None:
        print("WARNING  The key has no spending limit.")
    else:
        print(f"OK       ${info.get('limit_remaining')} of ${limit} left, resets: {info.get('limit_reset')}.")
    if not info.get("expires_at"):
        print("WARNING  The key never expires.")
    return info


def group_of(model):
    return next((name for name, prefix in GROUPS.items() if model.startswith(prefix)), OTHER)


def paid_text_models():
    """Models that cost something and answer with text only, cheapest first."""
    found = []
    for model in call("models")[1]["data"]:
        price = float(model.get("pricing", {}).get("completion") or 0)
        output = model.get("architecture", {}).get("output_modalities", [])
        # "~" marks an alias for the latest model. The ZDR list has only real names, so an alias proves nothing.
        is_real = not model["id"].startswith("~") and ":" not in model["id"]
        if price > 0 and output == ["text"] and is_real:
            found.append((price, model["id"]))
    return [model for _, model in sorted(found)]


def check_refusal(key, label, models, provider=None, words=ZDR_WORDS):
    """Passes when OpenRouter refuses one of these models and gives one of these words as the reason."""
    if not models:
        print(f"UNTESTED {label}: no model to test this with. Check the setting by eye.")
        return True
    for model in models[:5]:
        status, answer = ask(key, model, provider)
        if status == 200:
            print(f"FAILED   {label}: {model} answered through {answer.get('provider')}.")
            return False
        reason = message_in(answer)
        # Every refusal mentions "data policy". The line that counts names the rule that was broken.
        rule = next((line for line in reason.splitlines() if any(word in line.lower() for word in words)), None)
        if rule:
            print(f"PASSED   {label}: {model} was refused: {rule}")
            return True
        print(f"         {model} did not answer, but not because of ZDR ({status}: {reason})")
    print(f"UNCLEAR  {label}: no refusal named ZDR as the reason. Read the messages above.")
    return False


def check_zdr_enforced(key, models, with_zdr):
    """Asks for models without a ZDR provider and leaves the ZDR flag out, as a buggy app might."""
    print("\nDoes OpenRouter refuse models without ZDR, even when the app does not ask for ZDR?")
    passed = True
    for group in (*GROUPS, OTHER):
        candidates = [model for model in models if model not in with_zdr and group_of(model) == group]
        passed &= check_refusal(key, group, candidates)
    if not passed:
        print("         Turn on ZDR for every model group at https://openrouter.ai/settings/privacy.")
    return passed


def check_safety_retention(key, models, with_zdr, strict_zdr):
    """The ZDR flag alone allows providers that keep prompts to look for abuse. "ZDR only" rules them out."""
    print("\nDoes OpenRouter refuse providers that keep prompts for abuse checks (Safety Retention)?")
    passed = True
    for label, is_google in (("Google", True), (OTHER, False)):
        candidates = [
            model for model in models
            if model in with_zdr - strict_zdr and (group_of(model) == "Google") == is_google
        ]
        words = (*ZDR_WORDS, "safety retention")
        passed &= check_refusal(key, label, candidates, {"zdr": True, "data_collection": "deny"}, words)
    if not passed:
        print('         Choose "ZDR only" for Google and for all other models on the same page.')
    return passed


def check_app_model(key, endpoints):
    print("\nDoes the app's model answer with ZDR required?")
    status, answer = ask(key, APP_MODEL, {"zdr": True, "data_collection": "deny"})
    if status != 200 or not answer.get("choices"):
        print(f"FAILED   {APP_MODEL} did not answer ({status}): {message_in(answer)}")
        return False
    served_by = answer.get("provider")
    keeps_prompts = {
        endpoint["provider_name"] for endpoint in endpoints
        if endpoint["model_id"] == APP_MODEL and endpoint["safety_retention"]
    }
    if served_by in keeps_prompts:
        print(f"FAILED   {APP_MODEL} answered through {served_by}, which may keep prompts (Safety Retention).")
        return False
    cost = (answer.get("usage") or {}).get("cost") or 0
    print(f"PASSED   {APP_MODEL} answered through {served_by} (${cost:.6f}).")
    return True


def report_details(key, info, strict_zdr):
    """Prints more about the key and the models. Nothing in here can fail the check."""
    print("\nGood to know:")
    fields = {name: value for name, value in info.items() if "zdr" in name.lower()}
    print(f"- ZDR fields in GET /key: {fields or 'none'}")
    status, answer = call("models/user", key)
    if status == 200:
        allowed = {model["id"] for model in answer["data"]}
        extra = sorted(allowed - strict_zdr)
        print(f"- Models this key may use: {len(allowed)}, without a strict ZDR provider: {len(extra)} {extra[:5]}")
    else:
        print(f"- The models that this key may use could not be read ({status}: {message_in(answer)})")
    for name, prefix in (("Claude", "anthropic/"), ("Gemini", "google/gemini")):
        found = sorted(model for model in strict_zdr if model.startswith(prefix))
        print(f"- {name} models with a strict ZDR provider: {', '.join(found) or 'none'}")


def main():
    key = getpass.getpass("OpenRouter key (stays hidden): ").strip()
    try:
        info = check_key(key)
        endpoints = call("endpoints/zdr")[1]["data"]
        with_zdr = {endpoint["model_id"] for endpoint in endpoints}
        strict_zdr = {endpoint["model_id"] for endpoint in endpoints if not endpoint["safety_retention"]}
        models = paid_text_models()
        passed = [
            check_zdr_enforced(key, models, with_zdr),
            check_safety_retention(key, models, with_zdr, strict_zdr),
            check_app_model(key, endpoints),
        ]
        report_details(key, info, strict_zdr)
    except OSError as error:
        sys.exit(f"STOP     OpenRouter could not be reached: {error}")
    print("\nRESULT   " + ("ALL PASSED" if all(passed) else "NOT PASSED YET. Fix the FAILED and UNCLEAR lines above."))
    sys.exit(0 if all(passed) else 1)


if __name__ == "__main__":
    main()
