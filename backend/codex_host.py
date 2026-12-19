"""One trusted Linux user, project, Codex account and TLS listener per instance."""
import fcntl
import hmac
import json
import os
import re
import secrets
import ssl
import subprocess
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ACTIVE = {"starting", "running", "approval", "deciding", "cancelling"}
MAX_TEXT = 128 * 1024


class Session:
    def __init__(self, project, root, home):
        self.root, self.home = root.resolve(strict=True), home.resolve(strict=True)
        if (self.root.is_relative_to(self.home) or self.home.is_relative_to(self.root)
                or not re.fullmatch(r"[a-zA-Z0-9_.-]{1,128}", project)):
            raise ValueError("Use distinct project and account directories and a valid project id")
        self.root_lock = os.open(self.root, os.O_RDONLY | os.O_DIRECTORY)
        fcntl.flock(self.root_lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        self.state_file = self.home / "agent-studio.json"
        self.lockfile = (self.home / "agent-studio.lock").open("a")
        fcntl.flock(self.lockfile, fcntl.LOCK_EX | fcntl.LOCK_NB)
        self.condition = threading.Condition()
        self.changes = {}
        self.pending = None
        self.state = dict(project=project, root=str(self.root), revision=0, thread="", turn="",
                          status="connecting", text="", diff="", approval="", result="")
        if self.state_file.exists():
            saved = json.loads(self.state_file.read_text())
            if saved["project"] != project or saved["root"] != str(self.root):
                raise ValueError("Account home already belongs to a different project")
            self.state.update(saved)
        self.restore = "interrupted" if self.state["status"] in ACTIVE else self.state["status"]
        # Never pass bearer credentials, TLS keys or shell secrets to the agent.
        self.proc = subprocess.Popen(
            ["codex", "app-server", "--listen", "stdio://"], cwd=self.root,
            env={"PATH": os.environ["PATH"], "HOME": str(self.home), "CODEX_HOME": str(self.home)},
            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
            text=True, encoding="utf-8",
        )
        with self.condition:
            self.update(status="connecting", approval="")
            self.rpc("initialize", 1, clientInfo={"name": "agent_studio", "version": "1.0"})
        self.reader = threading.Thread(target=self.read, daemon=True)
        self.reader.start()

    def close(self):
        self.proc.terminate()
        try:
            self.proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            self.proc.kill()
            self.proc.wait()
        self.reader.join(5)
        self.proc.stdout.close()
        self.proc.stdin.close()
        self.lockfile.close()
        os.close(self.root_lock)

    def update(self, **fields):
        self.state.update(fields)
        self.state["revision"] += 1
        # Stream in memory. Persist the last complete snapshot and every control transition.
        if "status" in fields or "result" in fields:
            tmp = self.state_file.with_suffix(".tmp")
            tmp.write_text(json.dumps(self.state))
            tmp.replace(self.state_file)
        self.condition.notify_all()

    def send(self, **message):
        print(json.dumps(message), file=self.proc.stdin, flush=True)

    def rpc(self, method, request_id, **params):
        self.send(method=method, id=request_id, params=params)

    def read(self):
        try:
            for line in self.proc.stdout:
                with self.condition:
                    self.receive(json.loads(line))
        except (OSError, KeyError, ValueError, TypeError):
            pass  # Raw RPC errors can include credentials and project data.
        finally:
            with self.condition:
                if self.state["status"] in ACTIVE | {"connecting"}:
                    self.update(status="disconnected", approval="")
                self.proc.terminate()

    def receive(self, msg):
        method, rid = msg.get("method"), msg.get("id")
        p = msg.get("params", {})
        s = self.state
        if not method:
            if "error" in msg:
                if rid in (1, 2):
                    raise ValueError("Cannot open Codex session")
                self.update(status="failed" if rid == 3 else "running", approval="")
            elif rid == 1:
                self.send(method="initialized")
                options = dict(cwd=str(self.root), approvalPolicy="on-request",
                               approvalsReviewer="user", sandbox="read-only")
                if s["thread"]:
                    self.rpc("thread/resume", 2, threadId=s["thread"], **options)
                else:
                    self.rpc("thread/start", 2, **options)
            elif rid == 2:
                r = msg["result"]
                thread = r["thread"]["id"]
                if (r["cwd"] != str(self.root) or r["approvalPolicy"] != "on-request"
                        or r["approvalsReviewer"] != "user" or r["sandbox"]["type"] != "readOnly"
                        or r["sandbox"]["networkAccess"] or (s["thread"] and s["thread"] != thread)
                        or r.get("runtimeWorkspaceRoots", [r["cwd"]]) != [r["cwd"]]):
                    raise ValueError("Server did not enforce the project policy")
                self.update(thread=thread, status="ready" if self.restore in ("connecting", "disconnected") else self.restore)
            elif rid == 3 and s["status"] == "starting":
                self.update(turn=msg["result"]["turn"]["id"], status="running")
            return

        if rid is not None:
            # Only single-use file decisions are accepted. Never grant a root,
            # execute elevated commands, authorize network access or push.
            item = p.get("itemId")
            if (method == "item/fileChange/requestApproval" and p.get("threadId") == s["thread"]
                    and p.get("turnId") == s["turn"] and s["status"] == "running"
                    and item in self.changes and not p.get("grantRoot")):
                self.pending = (rid, item)
                self.update(status="approval", approval=secrets.token_hex(16), diff=self.changes[item])
            elif method in ("item/commandExecution/requestApproval", "item/fileChange/requestApproval"):
                self.send(id=rid, result={"decision": "decline"})
                self.update(result="declined")
            elif method == "item/permissions/requestApproval":
                self.send(id=rid, result={"permissions": {}, "scope": "turn"})
            else:
                self.send(id=rid, error={"code": -32601, "message": "Unsupported request"})
            return

        if p.get("threadId") != s["thread"] or s["status"] not in ACTIVE:
            return
        if method == "turn/started" and s["status"] == "starting":
            self.update(turn=p["turn"]["id"], status="running")
        elif method == "turn/completed" and p["turn"]["id"] == s["turn"]:
            self.pending = None
            status = p["turn"]["status"]
            self.update(status=status if status in ("completed", "interrupted") else "failed", approval="")
        elif p.get("turnId") == s["turn"]:
            if method == "item/agentMessage/delta":
                self.update(text=(s["text"] + p["delta"])[-MAX_TEXT:])
            elif method == "turn/diff/updated" and not self.pending:
                self.update(diff=p["diff"][:MAX_TEXT])
            elif method in ("item/started", "item/completed") and p["item"]["type"] == "fileChange":
                item = p["item"]
                if method == "item/started":
                    patch = self.review(item["changes"])
                    if patch:
                        self.changes[item["id"]] = patch
                elif self.pending and item["id"] == self.pending[1]:
                    self.pending = None
                    self.update(status="running" if s["status"] != "cancelling" else "cancelling",
                                result=item["status"], approval="")
            elif method == "item/fileChange/patchUpdated":
                # A changed preview invalidates any previous consent.
                item = p["itemId"]
                self.changes.pop(item, None)
                if self.pending and self.pending[1] == item and s["status"] == "approval":
                    self.send(id=self.pending[0], result={"decision": "decline"})
                    self.update(status="deciding", approval="")

    def review(self, changes):
        lines = []
        for change in changes:
            path = self.root / change["path"]
            kind = change["kind"]
            if (path.resolve() != path or not path.is_relative_to(self.root)
                    or ".git" in path.parts or kind.get("move_path") or kind.get("movePath")
                    or kind["type"] not in ("add", "update", "delete")):
                return None
            lines.append(f'{kind["type"]} {path.relative_to(self.root)}\n{change["diff"]}')
        patch = "\n".join(lines)
        return patch if len(patch) <= MAX_TEXT else None

    def perform(self, action, body):
        with self.condition:
            s = self.state
            if action == "state":
                if body.get("after") == s["revision"]:
                    self.condition.wait_for(lambda: body["after"] != s["revision"], timeout=8)
            elif self.proc.poll() is not None:
                raise ValueError("Host unavailable")
            elif (action == "start" and s["status"] in {"ready", "completed", "failed", "interrupted"}
                  and body.get("revision") == s["revision"]):
                prompt = body["prompt"].strip()
                if not prompt or len(prompt) > 16000:
                    raise ValueError("Invalid prompt")
                self.changes.clear()
                self.update(status="starting", turn="", text="", diff="", approval="", result="")
                self.rpc("turn/start", 3, threadId=s["thread"], input=[{"type": "text", "text": prompt}])
            elif (action in ("accept", "decline") and s["status"] == "approval" and self.pending
                  and body.get("approval") == s["approval"]):
                self.update(status="deciding", approval="")
                self.send(id=self.pending[0], result={"decision": action})
            elif (action == "cancel" and s["status"] in {"running", "approval", "deciding"}
                  and body.get("turn") == s["turn"]):
                self.update(status="cancelling", approval="")
                self.rpc("turn/interrupt", 4, threadId=s["thread"], turnId=s["turn"])
            else:
                raise ValueError("Stale or unsupported operation")
            return dict(s)


class Handler(BaseHTTPRequestHandler):
    timeout = 20

    def handle(self):
        try:
            super().handle()
        except (ConnectionError, ssl.SSLError, TimeoutError):
            # A dropped reply never retries or rolls back an accepted RPC.
            pass

    def log_message(self, *args):
        pass

    def do_POST(self):
        auth = self.headers.get("Authorization", "")
        if (not auth.isascii() or not hmac.compare_digest(auth, "Bearer " + self.server.token)
                or self.headers.get("X-Agent-Project") != self.server.session.state["project"]):
            self.send_error(403)
            return
        try:
            size = int(self.headers.get("Content-Length", "0"))
            if not 0 < size <= 128 * 1024 or self.headers.get_content_type() != "application/json":
                raise ValueError("Invalid body")
            body = json.loads(self.rfile.read(size))
            if not isinstance(body, dict):
                raise ValueError("Invalid command")
            result = self.server.session.perform(self.path.removeprefix("/"), body)
        except (ValueError, KeyError, TypeError, AttributeError, OSError):
            self.send_error(409)
            return
        data = json.dumps(result, ensure_ascii=False).encode()
        self.send_response(200)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


def listener(session, address, cert, key, token):
    if not re.fullmatch(r"[A-Za-z0-9_-]{43,128}", token):
        raise ValueError("Provide a distinct 32-byte or longer base64url bearer token")
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(cert, key)
    server = ThreadingHTTPServer(address, Handler)
    server.session = session
    server.token = token
    server.socket = ctx.wrap_socket(server.socket, server_side=True)
    return server


if __name__ == "__main__":
    os.umask(0o077)
    env = os.environ
    session = Session(env["STUDIO_PROJECT"], Path(env["STUDIO_ROOT"]), Path(env["CODEX_HOME"]))
    try:
        with listener(session, (env.get("STUDIO_BIND", "127.0.0.1"), int(env.get("STUDIO_PORT", "8443"))),
                      env["TLS_CERT"], env["TLS_KEY"], env["STUDIO_TOKEN"]) as server:
            server.serve_forever()
    finally:
        session.close()
