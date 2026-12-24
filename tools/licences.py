#!/usr/bin/env python3
"""Collects the licences of everything in the app for the page Settings > Licences.

Run it again after a library has changed:

    export JAVA_HOME=~/sdks/jdk
    python3 tools/licences.py

It asks Gradle which libraries are in the release build and reads their licences from Gradle's cache. The checker in
Tinfoil's library is written in Go and names its modules itself. Their texts come from Go's public server.
"""

import collections
import concurrent.futures
import io
import json
import pathlib
import re
import subprocess
import sys
import urllib.request
import zipfile

PROJECT = pathlib.Path(__file__).resolve().parent.parent
CACHE = pathlib.Path.home() / ".gradle/caches/modules-2/files-2.1"
RESULT = PROJECT / "app/src/main/assets/licences.json"

GITHUB = "https://raw.githubusercontent.com/"
APACHE = "https://www.apache.org/licenses/LICENSE-2.0.txt"
IS_APACHE = re.compile(r"Apache( Software)? License,? Version 2\.0|Apache-2\.0", re.IGNORECASE)

# Libraries whose files do not contain their licence: the name on the page and the address of the text.
TEXTS = {
    "androidx.datastore:datastore-preferences-external-protobuf":
        ("Protocol Buffers", GITHUB + "protocolbuffers/protobuf/main/LICENSE"),
    "com.github.tinfoilsh:encrypted-http-body-protocol":
        ("encrypted-http-body-protocol", GITHUB + "tinfoilsh/encrypted-http-body-protocol/main/LICENSE"),
    "net.zetetic:sqlcipher-android": ("SQLCipher for Android", GITHUB + "sqlcipher/sqlcipher-android/master/LICENSE"),
    "org.bouncycastle:bcprov-jdk18on": ("Bouncy Castle", GITHUB + "bcgit/bc-java/main/LICENSE.md"),
}

# Parts inside other libraries, which Gradle does not know.
INSIDE = [
    ("SQLCipher", GITHUB + "sqlcipher/sqlcipher/master/LICENSE.txt"),
    ("LibTomCrypt", GITHUB + "libtom/libtomcrypt/develop/LICENSE"),
    ("Go", GITHUB + "golang/go/master/LICENSE"),
    ("Public Suffix List", GITHUB + "publicsuffix/list/main/LICENSE"),
]
SQLITE = "SQLite is in the public domain. Its authors have given up all rights to the code: https://sqlite.org/copyright.html"

# Many small libraries of one family become one entry.
FAMILIES = [
    ("androidx.", "Android Jetpack"), ("org.jetbrains.kotlinx:kotlinx-coroutines", "Kotlin coroutines"),
    ("org.jetbrains.kotlinx:kotlinx-serialization", "Kotlin serialization"), ("org.jetbrains.kotlinx:atomicfu", "AtomicFU"),
    ("org.jetbrains.kotlin:", "Kotlin"), ("org.jetbrains:annotations", "JetBrains annotations"),
    ("com.squareup.okhttp3:", "OkHttp"), ("com.squareup.okio:", "Okio"), ("com.google.guava:", "Guava"),
    ("org.jspecify:", "JSpecify"), ("com.github.tinfoilsh.tinfoil-kotlin:", "Tinfoil"),
    ("github.com/go-openapi/", "go-openapi"), ("go.opentelemetry.io/", "OpenTelemetry for Go"),
    ("google.golang.org/genproto/", "Google APIs for Go"), ("golang.org/x/", "Go"),
]

NOTICE = "Notice from the authors"  # in front of the text of a NOTICE file, which is not a licence itself
LICENCE_FILE = re.compile(r"(LICENSE|COPYING|NOTICE|PATENTS)(\.txt|\.md)?", re.IGNORECASE)


def fetch(address):
    for attempt in range(3):
        try:
            with urllib.request.urlopen(address, timeout=30) as answer:
                return answer.read()
        except OSError as error:
            problem = error
    sys.exit(f"{address} could not be loaded: {problem}")


def family(name):
    return next((title for start, title in FAMILIES if name.startswith(start)), name)


def android_libraries():
    """The libraries of the release build as (group:name, version)."""
    command = ["./gradlew", "-q", ":app:dependencies", "--configuration", "releaseRuntimeClasspath", "--console=plain"]
    lines = subprocess.run(command, cwd=PROJECT, check=True, capture_output=True, text=True).stdout.splitlines()
    found = set()
    for line in lines:
        match = re.search(r"--- ([\w.-]+:[\w.-]+)(?::(\{[^}]*\}|[\w.-]+))?(?: -> (?:[\w.-]+:[\w.-]+:)?([\w.-]+))?", line)
        version = match and (match[3] or match[2])
        if version:
            found.add((match[1], version.split()[-1].strip("{}")))
    return sorted(found)


def go_modules():
    """The Go modules in Tinfoil's checker as (name, version, address of the replacement or None)."""
    library = next(CACHE.glob("com.github.tinfoilsh.tinfoil-kotlin/tinfoil/*/*/*.aar"))
    code = zipfile.ZipFile(library).read("jni/arm64-v8a/libgojni.so")
    modules = []
    for kind, name, version in re.findall(rb"\n(dep|=>)\t([^\t\n]+)\t([^\t\n]+)", code):
        name, version = name.decode(), version.decode()
        if kind == b"dep":
            modules.append((name, version))
        elif not name.startswith("/"):
            modules[-1] = (name, version)
    return sorted(set(modules))


def go_licence(module):
    name, version = module
    if name == "github.com/tinfoilsh/tinfoil-go":  # built from a folder, so it has no version
        return [fetch(GITHUB + "tinfoilsh/tinfoil-go/main/LICENSE").decode()]
    archive = zipfile.ZipFile(io.BytesIO(fetch(f"https://proxy.golang.org/{name}/@v/{version}.zip")))
    top = f"{name}@{version}/"
    files = [entry for entry in archive.namelist() if entry.startswith(top) and LICENCE_FILE.fullmatch(entry[len(top):])]
    if not files:
        sys.exit(f"{name} has no licence file")
    texts = {entry[len(top):]: archive.read(entry).decode() for entry in sorted(files)}
    return [f"{NOTICE}\n\n{text}" if file.upper().startswith("NOTICE") else text for file, text in texts.items()]


def title_of(text):
    """The common name of a licence text."""
    start = " ".join(text.split())
    if text.startswith(NOTICE):
        return "Notice"
    for sign, title in [
        ("Additional IP Rights Grant", "Patent grant"), ("Mozilla Public License", "Mozilla Public License 2.0"), ("two different licenses", "MIT License and Apache License 2.0"),
        ("Apache License", "Apache License 2.0"), ("public domain", "Public domain"),
        ("Permission is hereby granted, free of charge", "MIT License"), ("Neither the name", "BSD License (3 clauses)"),
        ("names of its contributors", "BSD License (3 clauses)"), ("Redistribution and use", "BSD License (2 clauses)"),
    ]:
        if sign in start[:20_000]:
            return title
    sys.exit(f"Unknown licence: {start[:200]}")


def tidy(text):
    """Joins the lines of a paragraph, because a phone is narrower than the lines are long."""
    paragraphs = re.split(r"\n\s*\n", text.replace("\r", "").strip())
    return "\n\n".join(" ".join(paragraph.split()) for paragraph in paragraphs)


def main():
    apache = tidy(fetch(APACHE).decode())
    parts = collections.defaultdict(set)  # licence text -> names of the parts

    for name, version in android_libraries():
        if name in TEXTS:
            title, address = TEXTS[name]
            parts[tidy(fetch(address).decode())].add(title)
            continue
        group, artifact = name.split(":")
        poms = list((CACHE / group / artifact / version).glob("*/*.pom"))
        if not poms:
            sys.exit(f"{name} {version} is not in Gradle's cache")
        licence = " ".join(re.findall(r"<license>(.*?)</license>", poms[0].read_text(), re.DOTALL))
        if not (IS_APACHE.search(licence) or name == "com.google.guava:listenablefuture"):
            sys.exit(f"{name} has another licence, so add it to TEXTS: {licence.strip()}")
        parts[apache].add(family(name))

    for title, address in INSIDE:
        parts[tidy(fetch(address).decode())].add(title)
    parts[SQLITE].add("SQLite")

    modules = go_modules()
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        for (name, _), texts in zip(modules, pool.map(go_licence, modules)):
            for text in texts:
                # The Apache licence is the same everywhere. Some copies leave out the appendix.
                is_whole = "TERMS AND CONDITIONS FOR USE" in text and "Apache License" in text[:200]
                parts[apache if is_whole else tidy(text)].add(family(name))

    def order(name):  # names that people know come before the addresses of Go modules
        return "/" in name, name.lower()

    entries = [{"name": title_of(text), "parts": sorted(names, key=order), "text": text} for text, names in parts.items()]
    entries.sort(key=lambda entry: (-len(entry["parts"]), order(entry["parts"][0]), entry["name"]))
    own = tidy((PROJECT / "LICENSE").read_text())
    entries.insert(0, {"name": "GNU General Public License, version 3", "parts": ["Tacet"], "text": own})
    RESULT.parent.mkdir(exist_ok=True)
    RESULT.write_text(json.dumps({"data": entries}, ensure_ascii=False, indent=1) + "\n")
    print(f"{len(entries)} licence texts for {sum(len(entry['parts']) for entry in entries)} parts")


if __name__ == "__main__":
    main()
