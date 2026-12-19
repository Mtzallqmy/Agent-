# Agent Studio upgrade verification

## Starting point

The branch starts at `850a8f7f5c947fc67318c1f24e217b6eee507651` on main. [Android CI](https://github.com/Mtzallqmy/Agent-/actions/runs/48127033281) passed. The isolated main checkout passed 168 JVM tests and debug assembly. Android Lint reported 44 missing translations, 148 warnings and one hint. There was no published stable release when the update check was reviewed.

## Branch verification

- JDK 17, SDK 36, NDK 28.2.13676358 and CMake 3.22.1. The online debug suite passed 181 JVM tests. Android Lint passed with 154 warnings and one hint. The CI artifact includes the report, debug APK, SHA-256, debug certificate verification, package metadata and test results. A modified copy must fail signature verification.
- The updater tests exercise local HTTP interruption, range resume, malformed data and rejection before promotion. On Android, PackageManager still checks package name, version and signer against the installed app. Installing over an existing signed app remains a device test.
- [The Google Linux ARM64 probe](https://github.com/Mtzallqmy/Agent-/actions/runs/50538883766/job/155942029243) checked the official [Google CLI distribution](https://antigravity.google/docs/cli), SHA-512, CLI version 1.6.1 and ACP version 1 negotiation including load and resume capabilities. The APK does not contain the Google binary. Fresh activation, upgrade, rollback and ACP permission choices used fixtures. Live Google OAuth, resumption and cancellation still need an authenticated Android test.
- Two [Linux integration tests](../backend/test_codex_host.py) ran against the official Codex App Server, using a deterministic loopback model, temporary checkout and HTTPS. They covered authentication, project binding, streamed text, a proposed file diff, rejection, approved write, cancellation with a dropped response and persisted thread resume. The Android client adds tests for connection validation, approval handles, cancellation and reconnect payloads. A live account and end-to-end phone session remain unverified.

## Acceptance still open

No ARM64 phone or Android emulator was attached. Test on Android 9 and a recent ARM64 phone, including large text, TalkBack, RTL, offline recovery, provider sign-in, interruption, same-signer upgrades and preservation of projects. PRoot shares the Android UID. Use trusted worktrees only. The original manual signing workflow is restricted to main. No permanent signing material was changed or accessed. Debug certificates can differ between machines. Do not use this debug build to replace a permanently signed installation. Assign a higher versionCode through the existing release version properties before a future signed upgrade.

This branch is for testing. It has no public release.
