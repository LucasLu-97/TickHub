# TickHub

Turn your phone into a scheduler for GitHub Actions.

[简体中文](README.md) · English

GitHub's `on.schedule` can be delayed or skipped during busy periods. For daily check-ins, syncs, or scheduled pulls, one missed run is already too many.

TickHub is an Android app that puts the timing on your device. When a rule is due, it calls GitHub's `workflow_dispatch` API. Your workflows stay in GitHub unchanged; your phone decides when to start them. If the network is down, TickHub waits. If a request fails, it retries. If the phone was off or offline when a run was due, it catches up once the device is back.

## Why TickHub

- **Local scheduling**: daily, weekly, every N days, or one-time rules, with multiple time slots, randomized drift, and statutory holidays.
- **No lost triggers offline**: a network outage doesn't immediately turn a run into a failure; TickHub continues once the network is back.
- **Trackable retries**: request failures and workflow failures are handled separately, so the retry chain stays visible.
- **Catch-up runs**: triggers missed while the phone was off or offline are made up after it recovers.
- **Results you can review**: trigger time, HTTP status, workflow duration, and final result are recorded; result tracking can be turned on as needed.
- **One trigger source**: once `on.schedule` is disabled, TickHub is the only scheduled entry point.
- **Debugging on demand**: debug logging is off by default and only enabled when you need it.

## Quick start

### 1. Disable `on.schedule` in your repository

If you forked a template or your repository already has `on.schedule`, turn it off first. Otherwise GitHub and TickHub will both trigger the same workflow — two runs a day. For check-in workflows, duplicate runs can easily get flagged.

```yaml
on:
  # schedule:
  #   - cron: '0 0 * * *'   # comment out, or delete the block
  workflow_dispatch:
```

Check it again after syncing from upstream: a merge can bring `schedule` back.

<details>
<summary>Let an agent do it</summary>

Paste this into Claude, Codex, Cursor, or another coding agent:

```text
Check all workflow files in this GitHub repository, disable on.schedule (including cron), and keep only workflow_dispatch. Add a separate workflow whose only job is to check upstream for updates. When it finds one, merge it into the current branch, then disable any schedule the merge brought back. Use this standalone workflow as the single entry point to trigger the workflows that were previously scheduled, following their original timings via workflow_dispatch or workflow_call. Show me the diff before committing.
```

</details>

### 2. Install the APK

Download the latest build from [Releases](https://github.com/luxxcas/TickHub/releases). Android 8.0 or newer is required. See [CHANGELOG.md](CHANGELOG.md) for version history.

> From 1.0.9 the package name is `com.luxxcas.tickhub`; the current 1.0.11 was signed with a newly generated release key. If you have 1.0.10 or an older 1.0.11 installed, uninstall it before installing this 1.0.11 (the signature changed, so an in-place upgrade is not possible; uninstalling clears local rules and sign-in state). From this new 1.0.11 onward, normal in-place upgrades work again.

### 3. Sign in with GitHub

Open the app and tap "Sign in with GitHub". A device code will appear in your browser; enter it on GitHub's official page, authorize the app, then switch back.

Seeing "GitHub CLI" as the app name is expected — the app uses GitHub's public client ID.

### 4. Grant the required permissions

In Settings, enable:

- Ignore battery optimizations / unrestricted battery usage
- Auto-start
- Allow setting exact alarms

These matter on Chinese ROMs. Without them, alarms may not fire after the app is swiped from the background.

### 5. Pick workflows and create rules

Scan repositories on the Repos tab, expand a repository, and select the workflows you want to manage. You can tap "Run now" first to check the connection.

On the Rules tab, create a rule, choose workflows, set the time and repeat pattern, and add drift if needed. One rule can contain several time slots.

### 6. Check the results

The History tab shows the status, HTTP result, and duration of each trigger. When result tracking is enabled, you can also review whether the workflow itself finished successfully.

## A run didn't fire?

Turn on "Debug log" in Settings, reproduce the issue, then export the log from the log screen.

The log records alarm registration and firing, network waiting, and the HTTP status of each attempt. It contains no token or device code, but it may include your GitHub username, repository names, and workflow names — check before sharing.

Debug logging is off by default and writes nothing until you enable it.

## Card gestures

- Swipe a card left to reveal the delete icon. Tap the icon to delete, or tap the card to cancel.
- Long-press a card to enter multi-select; a select-all / delete / cancel bar appears.
- Long-press the drag handle to reorder. The order is saved.

## Privacy and security

The token is stored in Android Keystore — never in logs, never uploaded. The app only makes HTTPS calls to GitHub when a rule fires. Notifications about the actual check-in or task still come from your repository's own workflow.

The OAuth client ID is GitHub's public value, not a secret.

## Build it yourself

Push a tag and GitHub Actions will run the tests, check the R8 keep rules, sign the build, and publish the APK. The signing key lives in repository Secrets.

```bash
git tag v1.0.11 && git push origin v1.0.11
```

You can also trigger the workflow manually for a test artifact. Manual runs take the dev path: the release variant is signed with the debug key (the production key is never used), the version carries a `-dev` marker and a very low versionCode, and the artifact name contains `dev` too — for debugging only. Its signature differs from the stable build, so uninstall the current version before installing it (it cannot overwrite a stable install).

Local build (needs Android SDK). A production-signed build requires four environment variables (keep the key local / in CI Secrets, never commit it):

| Variable | Description |
| --- | --- |
| `KEYSTORE_BASE64` | Base64 of the production keystore; decoded into `app/build/tickhub-release.p12` before signing |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_PASSWORD` | Private key password |
| `KEY_ALIAS` | Private key alias |

`KEYSTORE_TYPE` is optional and defaults to `PKCS12`. If signing variables are missing, artifact tasks fail immediately instead of producing a wrongly signed APK; non-artifact tasks such as `./gradlew test` do not require the key.

```bash
export KEYSTORE_BASE64='<base64 of production keystore>'
export KEYSTORE_PASSWORD='<keystore password>'
export KEY_PASSWORD='<private key password>'
export KEY_ALIAS='<private key alias>'
./gradlew assembleRelease \
  -PversionName=1.0.11 -PversionCode=1001200 \
  -PgithubClientId=<your GitHub OAuth Client ID>
```

For local debugging, add `-PtickhubDevBuild=true`: the release variant switches to the debug signing key and never touches the production key. The version carries a `-dev` marker with a very low versionCode — for debugging only. Its signature differs from the stable build, so uninstall the current version before installing it.

```bash
./gradlew assembleRelease -PtickhubDevBuild=true \
  -PversionName=1.0.11-dev-local -PversionCode=1 \
  -PgithubClientId=<your GitHub OAuth Client ID>
```

## Docs

Requirements, architecture, data model, API contract, and migration notes are in [`docs/TickHub-开发需求文档.md`](docs/TickHub-开发需求文档.md).

## License

Licensed under [Apache License 2.0](LICENSE).
