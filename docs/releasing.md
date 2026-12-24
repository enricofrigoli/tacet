# Releases

GitHub builds, signs and publishes every version (`.github/workflows/release.yml`). Nobody signs on their own computer.

- [Check a download](#check-a-download)
- [Publish a version](#publish-a-version)
- [What the workflow does](#what-the-workflow-does)
- [Set it up once](#set-it-up-once)
- [If something goes wrong](#if-something-goes-wrong)

## Check a download

Android itself refuses an update that was signed with another key. So it is enough to check the first file that you install. All of this is optional.

**Was it signed with Tacet's key?** With the Android SDK on a computer:

```
apksigner verify --print-certs tacet-0.9.1.apk
```

The SHA-256 digest of the certificate has to be

```
105bc107b3c45c8375e82140e3cac5b12ee1ddd4788c4d0d2a7be18f855acbdd
```

An app such as AppVerifier shows the same number on the phone.

**Was it built from this source by GitHub?** GitHub signs a statement about where each file comes from. With [GitHub's command line
tool](https://cli.github.com), and the owner and name of this repository in the place of `OWNER/tacet`:

```
gh attestation verify tacet-0.9.1.apk --repo OWNER/tacet
```

**Did it arrive in one piece?** `SHA256SUMS` on the release page has the checksum of the file:

```
sha256sum --check SHA256SUMS
```

**Does this source really give this app?** The build is reproducible: the same commit gives exactly the same file, also on your computer. It helps to
use Java 17 from [Temurin](https://adoptium.net), like GitHub does.

```
git checkout v0.9.1
./gradlew assembleRelease
sha256sum app/build/outputs/apk/release/app-release-unsigned.apk
```

The log of the workflow shows the same number at the end of the job "Test and build". The published file differs from this one only by the signature in it.
To compare the two, list the checksums of their contents. Only `META-INF/` may differ:

```
diff <(unzip -lv app-release-unsigned.apk | awk '{print $7, $8}') <(unzip -lv tacet-0.9.1.apk | awk '{print $7, $8}')
```

## Publish a version

1. In `app/build.gradle.kts`, raise `versionCode` by one and set `versionName`. Android refuses updates whose `versionCode` is not higher.
2. In `CHANGELOG.md`, add a part that begins with `## <version>`. It becomes the text of the release.
3. Test the [release build](building.md#the-release-build) and an update over the last version on an emulator, and run the
   [emulator tests](building.md#tests-on-an-emulator). GitHub does neither.
4. Commit, push, and wait until the check is green.
5. Create the tag and push it:

   ```
   git tag v0.10
   git push origin v0.10
   ```

6. The workflow tests, builds, signs and publishes without asking again, so push a tag only when the version is ready. A few minutes later, the
   release is there. Install it on a phone as an update.

Versions that begin with 0 are published as pre-releases. The app finds them all the same.

Versions are compared number by number: 0.10 comes after 0.9, and 0.9 is the same as 0.9.0. Use only digits and dots.

## What the workflow does

Three jobs keep the signing key away from everything else:

| Job | What it does | Knows the key | May write to the repository |
| --- | --- | --- | --- |
| Build | Compares the tag with the version, reads the changelog, runs the unit tests and lint, builds the app | No | No |
| Sign | Signs the file with Android's `apksigner` and compares the certificate | Yes | No |
| Publish | Lets GitHub record where the file comes from, and creates the release | No | Yes |

The first job runs the code of all libraries and of Gradle, so it must never see the key. The second one runs no code of this project at all, only the
commands in the workflow file.

All actions are pinned to an exact commit. A release is built without a cache from other runs.

## Set it up once

This is for the maintainer, or for your own copy of the project.

1. **Create the key**, if there is none. `tools/sign_release.sh` does that, or:

   ```
   keytool -genkeypair -keystore release.p12 -storetype PKCS12 -alias tacet -keyalg RSA -keysize 4096 -validity 18000 -dname "CN=Tacet"
   ```

   The workflow expects the alias `tacet` and one password for the file and the key.

2. **Create the environment.** Under **Settings > Environments**, add `release` and allow only tags that match `v*`. No other run can then read the
   secrets. You can also require a review by yourself, and every release waits for your approval. On GitHub's free plan, both work only in public
   repositories.

3. **Add the secrets** to this environment, in your own terminal. The second command asks for the password without showing it.

   ```
   base64 -w0 release.p12 | gh secret set SIGNING_KEY --env release
   gh secret set SIGNING_PASSWORD --env release
   ```

4. **Add the certificate.** It is not a secret. The workflow stops when a file was signed with another one.

   ```
   gh variable set SIGNING_CERTIFICATE --env release --body <SHA-256 in small letters, without colons>
   ```

5. **Keep a copy of the key and the password** in a safe place outside of GitHub. GitHub never shows a secret again. Without the key, there can be no
   update, and everyone would have to install a new app and import a backup.

For your own copy, also change the number in `Releases.kt`, or the app looks for updates of this project. `gh api repos/OWNER/NAME --jq .id` shows the
number of yours. Please also choose another package name, so that both apps can be installed.

## If something goes wrong

- **The tag does not match the version, or the changelog is empty.** Delete the tag (`git push --delete origin v0.10`, `git tag -d v0.10`), fix it and
  tag again. Nothing was published.
- **A published version is broken.** Do not replace its file. Publish a new version with a higher `versionCode`. The app offers the newest one, and Android
  does not install an older one over a newer one.
- **The key may have been stolen.** Delete the secrets, take the releases off the page and tell the users. Someone with the key could make an update that
  Android accepts, but they would still have to bring it to the phones: the app opens only downloads of this repository.
