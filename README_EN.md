# TickHub

[![CI](https://github.com/luxxcas/TickHub/actions/workflows/build-release.yml/badge.svg)](https://github.com/luxxcas/TickHub/actions/workflows/build-release.yml)
[![Release](https://img.shields.io/github/v/release/luxxcas/TickHub)](https://github.com/luxxcas/TickHub/releases)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android%208%2B-green.svg)](#quick-start)

[简体中文](README.md) · English

**Turn your phone into a local scheduler for GitHub Actions.**

GitHub's `on.schedule` can be delayed or skipped during busy periods. TickHub moves the "when" to your device: when a rule is due, it calls GitHub's `workflow_dispatch`. Your workflows stay in GitHub unchanged.

## Why TickHub

- **Local scheduling**: daily, weekly, every N days, or one-time rules, with multiple time slots, randomized drift, and statutory holidays.
- **Offline-safe**: a network outage doesn't immediately fail the trigger; TickHub waits and continues.
- **Catch-up runs**: triggers missed while the device was off or offline are made up after recovery.
- **Trackable failures**: request failures and workflow failures are handled separately; retries only cover workflows that actually failed.
- **Reviewable results**: trigger time, HTTP status, duration, and final state are recorded.
- **One trigger source**: once `on.schedule` is disabled, TickHub is the only scheduled entry point.
- **Low overhead by default**: no always-on polling; debug logging is off unless you enable it.

## Quick start

### 1. Disable `on.schedule` in your repository

If your repository already has `on.schedule`, comment it out or delete it. Otherwise GitHub and TickHub will both trigger the same workflow.

```yaml
on:
  # schedule:
  #   - cron: '0 0 * * *'
  workflow_dispatch:
```

Check again after syncing from upstream: a merge can bring `schedule` back.

<details>
<summary>Let a coding agent do it</summary>

```text
Check all workflow files in this GitHub repository, disable on.schedule (including cron), and keep only workflow_dispatch. Add a separate workflow whose only job is to check upstream for updates. When it finds one, merge it into the current branch, then disable any schedule the merge brought back. Use this standalone workflow as the single entry point to trigger the workflows that were previously scheduled, following their original timings via workflow_dispatch or workflow_call. Show me the diff before committing.
```

</details>

### 2. Install

Download the latest APK from [Releases](https://github.com/luxxcas/TickHub/releases). Android 8.0 or newer is required.

> 1.0.11 changed the signing key: uninstall 1.0.10 or older before installing. Versions from 1.0.11 onward can upgrade in place. Uninstalling clears local rules and sign-in state.

### 3. Sign in with GitHub

Open the app, tap "Sign in with GitHub", enter the device code on GitHub's official page, authorize, and return to the app.

Seeing "GitHub CLI" as the app name is expected: TickHub uses GitHub's public OAuth client ID.

### 4. Grant required permissions

In Settings, enable:

- Ignore battery optimizations / unrestricted battery usage
- Auto-start
- Allow setting exact alarms

These matter on Chinese ROMs. Without them, alarms may not fire after the app is swiped from the background.

### 5. Pick workflows and create rules

On the Repos tab, scan and select the workflows you want to manage. You can tap "Run now" first to verify the connection.

On the Rules tab, create a rule, choose workflows, set the time and repeat pattern, and add drift if needed. One rule can contain several time slots.

### 6. Check results

The History tab records the status, HTTP result, and duration of each trigger. With result tracking enabled, you can also review the final GitHub Actions run state.

## How it works

```mermaid
flowchart LR
    A[AlarmManager / manual trigger] --> B[WorkManager]
    B --> C[DispatchEngine]
    C --> D[GitHub workflow_dispatch API]
    D --> E[RunTracker]
    E --> F[History & notifications]
    G[(DataStore)] <--> C
    G <--> F
```

- **DataStore is the source of truth**: rules, trigger logs, scan results, and settings are persisted locally.
- **AlarmManager only wakes the app**: lost alarms are repaired on app start, boot, or timezone changes.
- **WorkManager handles background execution**: network constraints, retries, and process-death recovery are built in.
- **State transitions are centralized**: scheduling, retries, catch-up, and manual triggers cannot overwrite each other.
- **One UI kit**: built entirely with [Miuix](https://github.com/compose-miuix-ui/miuix) components for navigation, switches, cards, dialogs and pull-to-refresh.

## Scope and limits

- Requires an Android 8.0+ device with exact alarms and background execution allowed.
- Data stays on the device; there is no cloud sync. Uninstalling clears local rules and sign-in state.
- Tasks still run on GitHub Actions; TickHub only triggers and tracks them.
- For second-level precision or high-availability scheduling, use GitHub's native `on.schedule` or your own scheduler.

## Troubleshooting

Turn on "Debug log" in Settings, reproduce the issue, then export the log from the log screen.

The log records alarm registration and firing, network waiting, and the HTTP status of each attempt. It contains no token or device code, but it may include your GitHub username, repository names, and workflow names — check before sharing. Debug logging is off by default and writes nothing until enabled.

## Card gestures

- Swipe a card left to reveal the delete icon. Tap the icon to delete, or tap the card to cancel.
- Long-press a card to enter multi-select; a select-all / delete / cancel bar appears.
- Long-press the drag handle to reorder. The order is saved.

## Privacy and security

- The token is stored in Android Keystore — never in logs, never uploaded.
- The app only makes HTTPS calls to GitHub when a rule fires.
- The OAuth client ID is GitHub's public value, not a secret.
- Debug logging is off by default and can be exported and reviewed manually.

## Project layout

```text
app/src/main/java/com/luxxcas/tickhub/
├── data/        models, DataStore, TokenStore
├── di/          dependency graph and process services
├── domain/      pure rule engine and holiday rules
├── network/     GitHub OAuth and REST API
├── repository/  state aggregation, caches, transitions
├── scheduler/   alarms, WorkManager, dispatch, run tracking
├── ui/          Compose screens, ViewModels, UI state
└── util/        logging, notifications, localization
```

`domain` has no Android dependency and is directly unit-testable on the JVM; key state transitions in `scheduler` and `repository` are also extracted into pure functions or testable policies.

## Contributing

JDK 21 and Android SDK are required.

```bash
./gradlew :app:test
./gradlew :app:assembleRelease -PtickhubDevBuild=true \
  -PversionName=1.0.12-dev-local -PversionCode=1
```

`-PtickhubDevBuild=true` uses the debug signing key and never touches the production key; it is for local debugging only. Official releases are produced by pushing a tag, which triggers GitHub Actions to run tests, verify critical R8 keep rules, sign, and publish.

Design notes, data model, and release details are in [`docs/TickHub-开发需求文档.md`](docs/TickHub-开发需求文档.md).

## License

Licensed under [Apache License 2.0](LICENSE). Third-party notices are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
