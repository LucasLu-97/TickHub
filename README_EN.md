# TickHub

Run your GitHub Actions on a schedule that lives on your phone.

[简体中文](README.md) · English

## What it solves

GitHub's `on.schedule` gets delayed or skipped during peak hours. If you use it for daily check-ins or scheduled pulls, you occasionally miss a run.

TickHub moves the clock to your phone. A system alarm wakes the device at the set time and calls GitHub's `workflow_dispatch` API. If the network is down it waits; if the request fails it retries; if the phone was off it catches up. When the run finishes, you can see how long it took and whether it succeeded.

Your workflows stay exactly as they are. Only the question of *when they run* moves to your phone.

## Do this first: turn off the schedule in your repo

If you forked or cloned this setup, or your own repo already has an `on.schedule`, turn it off:

```yaml
on:
  # schedule:
  #   - cron: '0 0 * * *'   # comment out, or delete the block
  workflow_dispatch:
```

Otherwise GitHub's cloud and your phone will both trigger the same workflow — two runs a day. For check-in workflows, duplicate runs can get your account flagged.

After syncing from upstream, check again: a merge can bring `schedule` back.

**Don't want to do it by hand?** Paste this into Claude, Codex, Cursor, or any coding agent:

> In this GitHub repo, disable every `on.schedule` (including `cron`) in all workflow files, keeping only `workflow_dispatch`. Then add a separate workflow that checks upstream for updates on a schedule. When it finds an update, merge it into my current branch, check again and disable any `schedule` the merge brought back, and finally use this standalone workflow as the single entry point to trigger the repo's original scheduled workflows in order via `workflow_dispatch` or `workflow_call`, following their original timings. Show me the diff before committing.

With that in place, TickHub on your phone is the only thing firing your workflows. The upstream-check workflow updates code but never triggers a run itself.

## Install

Download the latest APK from [Releases](https://github.com/LucasLu-97/TickHub/releases). Android 8.0 or newer.

If you installed an older build (package `com.lucaslu.tickhub`), uninstall it first. Running both packages at once means two check-ins per day.

## Getting started

1. **Sign in**: open the app, tap "Sign in with GitHub", enter the device code on GitHub's official page, then come back. Seeing "GitHub CLI" as the app name is expected — it uses GitHub's public client ID.
2. **Grant permissions**: in Settings, enable "Ignore battery optimizations", "Auto-start", and "Exact alarms". On Chinese ROMs, skipping these means alarms won't fire once the app is swiped away.
3. **Pick workflows**: scan repos on the Repos tab, expand one, and select the workflows to manage. Tap "Run now" on a workflow to check the link works.
4. **Create a rule**: on the Rules tab, choose workflows, set a time and repeat, and optionally add drift. One rule can hold several time slots.
5. **Check results**: the History tab shows status and duration for each trigger.

If a scheduled run doesn't fire, turn on "Debug log" in Settings, reproduce it, then export from the log screen. The log records alarm registration and firing, network waiting, and the HTTP code of each attempt. It contains no token or device code, but it may include your username and repo names — check before sharing.

Debug logging is off by default and writes nothing unless you enable it.

## Card gestures

- Swipe a card left to reveal the delete icon. Tap the icon to delete, tap the card to cancel.
- Long-press to enter multi-select; a select-all / delete / cancel bar appears.
- Long-press the drag handle to reorder. Order is saved.

## Privacy

The token is stored in Android Keystore — never in logs, never uploaded. The app only makes HTTPS calls to GitHub when a rule fires. Results of the check-in itself still go through whatever notification your repo already uses.

Debug logs contain no token or device code, but may include your GitHub username, repo names, and workflow names. Know who you're sharing them with.

Licensed under [Apache License 2.0](LICENSE). The OAuth client ID is GitHub's public value, not a secret.

## Build it yourself

```bash
git tag v1.0.0 && git push origin v1.0.0
```

GitHub Actions runs the tests, checks the R8 keep rules, signs the build, and publishes the APK. The signing key lives in repository Secrets.

You can also trigger the workflow manually for a test artifact. Those builds have a low version code — if you already have a release installed, use `adb install -r -d <apk>` to allow the downgrade, or uninstall first.

Local build (needs Android SDK):

```bash
./gradlew assembleRelease \
  -PversionName=1.0.0 -PversionCode=1000100 \
  -PgithubClientId=<your GitHub OAuth Client ID>
```

## Docs

Requirements, architecture, data model, API contract, and migration notes are in [`docs/TickHub-开发需求文档.md`](docs/TickHub-开发需求文档.md).
