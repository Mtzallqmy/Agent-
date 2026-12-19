# Codex for a trusted Linux checkout

Agent Studio connects to the official Codex App Server over a small HTTPS bridge. The phone does not run Codex or upload the local workspace. Changes and session history live on the host. The remote project must already be checked out there. No push operation is exposed.

## Set up one instance per project

Use a dedicated Linux user or VM with access only to this trusted checkout and a separate Codex account home. Restrict ingress to a private network or VPN. Do not expose other checkouts, SSH agents, Git upload credentials, or sensitive environment files to the account. The read-only sandbox does not provide account isolation on its own.

1. Install the official [Codex CLI](https://developers.openai.com/codex/cli/) on Linux. The integration suite used the app-server protocol shipped with CLI 0.172.0-alpha.2. Validate the suite before adopting a different version.
2. Set `STUDIO_ROOT` to the absolute checkout path and `CODEX_HOME` to a separate, private directory outside it. Use `HOME="$CODEX_HOME" codex login` on the host. Use a fresh home and project binding if the account changes. No sign-in data belongs on the phone.
3. Open the project's Codex tab and copy its displayed ID into `STUDIO_PROJECT`. Set `STUDIO_BIND` to a private interface address (defaults to loopback) and `STUDIO_PORT` (default 8443). Set `TLS_CERT` and `TLS_KEY` to the full chain and key paths. The certificate must be trusted by Android and match the hostname.
4. Inject a unique random 32-byte base64url `STUDIO_TOKEN` through your service's secret manager. Supply the same token to the phone privately. Keep it out of command lines, logs and source control. Start `python3 backend/codex_host.py` with Python 3.11 or newer. Configure the TLS listener behind a private, hardened ingress with rate and connection limits.
5. On the phone enter the HTTPS origin and token. Confirm the displayed remote root before sending a prompt. The connection is disabled until configured. Credentials are stored in a separate Android Keystore-backed vault. Forgetting the connection clears local credentials and leaves the host task running. To stop the task use Cancel first.

The bridge starts Codex over stdio in read-only mode with network disabled and checks the negotiated policy. It accepts only a single-use file decision after a reviewable in-root diff. It denies elevated shell commands, persistent grants, moves, network permission requests and unsupported calls. App Server reports the result independently of the user's decision. Reconnection only reads state. Interrupted edits require review before manually starting a new turn. Restarting the host resumes the saved thread without replaying a prompt.

## Integration tests

Run `cd backend && python3 -m unittest -v` with OpenSSL and Codex on PATH. Tests create an isolated temporary checkout and TLS listener. A loopback Responses fixture supplies model events to the real Codex process. No real account, device, or external model is involved.
