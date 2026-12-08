# Agent Studio release readiness

Agent Studio imports the complete Mobile Harness v1.0.11 source at `6639374f937e685b5efd293058d49ce27f221652`. The independent application ID is `io.github.mtzallqmy.agentstudio`. The current Android minimum is API 28, and runtime binaries are ARM64.

## Evidence

- The [import workflow](https://github.com/Mtzallqmy/Agent-/actions/runs/48121463470) verified the upstream tag's commit and tree and pushed them with the upstream history.
- The upstream online APK matched SHA-256 `5edd756432888c1815e8a36921cb755590763ba81778157ee4a8d03c036f882a`. Android Build Tools verified its signature and identified its minimum SDK and ABI.
- The [foundation CI run](https://github.com/Mtzallqmy/Agent-/actions/runs/48123304669) passed the online debug unit tests, assembled the ARM64 APK and verified its package identity, minimum SDK, ABI and debug signature.
- A local build of the integration milestone passed 168 unit tests across 28 suites with zero failures or skips. Android Build Tools verified its ARM64 debug APK and API 28 minimum.
- The official Antigravity Linux ARM64 archive pinned by upstream was fetched from Google's distribution and matched the installer SHA-512. The installer keeps the CLI external and checks its version before activating it. Google OAuth and Android runtime execution still require live device tests.

## Security review

- The integrated Antigravity chat applies the CLI permission policy. Its interactive setup presents license selection, terms and folder trust for confirmation. Interactive tool approval is available from the official terminal client.
- The updater requires an APK size and SHA-256. It validates the content range after a resumed download and verifies the package, version and signing certificate before replacing the staged APK.
- OSV reported [CVE-2025-48924](https://osv.dev/vulnerability/GHSA-j288-q9x7-2f5v) against the upstream Maven graph's Commons Lang 3.16.0. The release preparation pins the fixed 3.18.0 version.
- Android Keystore protects app-managed API keys. GitHub CLI and Antigravity keep their native credentials in the app-private guest home. Backup excludes their credential locations. Multi-account encrypted isolation and automatic account transfer still require implementation.
- PRoot and the provider processes run under the app's Android UID. A production threat model must account for code in one worktree accessing the shared guest environment. Dependency reporting covers resolved Maven artifacts. Native submodules, runtime bundles and separately installed CLIs need separate advisory review.

## Signed candidate

The manual **Package signed APK candidate** workflow on the default branch runs the unit suite and verifies the APK against the configured release certificate. The build inherits the upstream release signing hook and emits the APK, SHA-256, package metadata, signature report and updater manifest as a CI artifact.

Configure these as GitHub Actions secrets using the permanent release signing store:

- `AGENT_STUDIO_SIGNING_STORE_B64`
- `AGENT_STUDIO_SIGNING_STORE_PASSWORD`
- `AGENT_STUDIO_SIGNING_KEY_ALIAS`
- `AGENT_STUDIO_SIGNING_KEY_PASSWORD`

Set the repository Actions variable `AGENT_STUDIO_SIGNER_SHA256` to the expected certificate SHA-256 in hexadecimal. Keep the private signing store outside the repository. Retain its identity for future APK updates.

Before publishing, test the candidate on ARM64 Android devices, including API 28 and representative low-end and mid-range hardware. Verify first startup, PRoot provisioning, Antigravity setup and OAuth, private GitHub access, backup and restore, interrupted update recovery and update installation with the same signer. Android 8 support requires a separate compatibility pass. Upload the verified signed APK, checksum, bilingual release notes, screenshots and `agent-studio-update.json` together under the matching stable GitHub tag.
