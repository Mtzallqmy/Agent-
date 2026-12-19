"""Real Codex App Server and TLS. Only model output is a deterministic fixture."""
import json
import secrets
import ssl
import subprocess
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from codex_host import Session, listener


class Model(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_POST(self):
        self.rfile.read(int(self.headers["Content-Length"]))
        self.server.calls += 1
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()

        def emit(name, **fields):
            payload = json.dumps(dict(type=name, **fields))
            self.wfile.write(f"event: {name}\ndata: {payload}\n\n".encode())

        emit("response.created", response={"id": "resp1"})
        if self.server.calls % 2:
            command = "apply_patch <<'PATCH'\n*** Begin Patch\n*** Add File: demo.txt\n+hello\n*** End Patch\nPATCH"
            item = dict(type="function_call", name="exec_command", arguments=json.dumps({"cmd": command}),
                        id="fc_1", call_id=f"call_{self.server.calls}")
        else:
            item = dict(type="message", role="assistant", id="msg_1", content=[{"type": "output_text", "text": "Done"}])
            emit("response.output_item.added", item=dict(item, content=[]))
            emit("response.output_text.delta", delta="Done")
        emit("response.output_item.done", item=item)
        emit("response.completed", response={"id": "resp1", "status": "completed", "output": []})


class HostTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        base = Path(temp.name)
        self.root, self.home = base / "project", base / "account"
        self.root.mkdir()
        self.home.mkdir()
        self.model = ThreadingHTTPServer(("127.0.0.1", 0), Model)
        self.model.calls = 0
        threading.Thread(target=self.model.serve_forever, daemon=True).start()
        self.addCleanup(self.model.server_close)
        self.addCleanup(self.model.shutdown)
        (self.home / "config.toml").write_text(f"""model="gpt-5.4"
model_provider="fixture"
[model_providers.fixture]
name="fixture"
base_url="http://127.0.0.1:{self.model.server_port}/v1"
wire_api="responses"
""")
        self.key, self.cert = base / "key", base / "cert"
        subprocess.run(["openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
                        "-keyout", self.key, "-out", self.cert, "-subj", "/CN=localhost",
                        "-addext", "subjectAltName=IP:127.0.0.1"], check=True, stderr=subprocess.DEVNULL)
        self.token = secrets.token_urlsafe(32)
        self.client = urllib.request.build_opener(urllib.request.ProxyHandler({}),
            urllib.request.HTTPSHandler(context=ssl.create_default_context(cafile=str(self.cert))))
        self.connect()
        self.addCleanup(self.close)

    def connect(self):
        self.session = Session("demo", self.root, self.home)
        self.host = listener(self.session, ("127.0.0.1", 0), self.cert, self.key, self.token)
        threading.Thread(target=self.host.serve_forever, daemon=True).start()

    def close(self):
        self.host.shutdown()
        self.host.server_close()
        self.session.close()

    def post(self, action, project="demo", token=None, **fields):
        req = urllib.request.Request(f"https://127.0.0.1:{self.host.server_port}/{action}",
                                     json.dumps(fields).encode(),
                                     {"Authorization": "Bearer " + (token or self.token),
                                      "Content-Type": "application/json", "X-Agent-Project": project})
        with self.client.open(req, timeout=12) as reply:
            return json.load(reply)

    def wait(self, status):
        state = self.post("state")
        until = time.monotonic() + 15
        while state["status"] != status and time.monotonic() < until:
            state = self.post("state", after=state["revision"])
        self.assertEqual(status, state["status"], state)
        return state

    def start(self):
        revision = self.wait("ready")["revision"]
        self.post("start", prompt="Create demo.txt", revision=revision)
        return self.wait("approval")

    def test_decline_resume_accept_and_prevent_replay(self):
        pending = self.start()
        self.assertIn("demo.txt", pending["diff"])
        self.assertIn("hello", pending["diff"])
        self.assertFalse((self.root / "demo.txt").exists())
        self.post("decline", approval=pending["approval"])
        result = self.wait("completed")
        self.assertEqual("declined", result["result"])
        self.assertEqual("Done", result["text"])
        self.assertFalse((self.root / "demo.txt").exists())
        self.close()
        self.connect()
        resumed = self.wait("completed")
        self.assertEqual(result["thread"], resumed["thread"])
        self.assertEqual(2, self.model.calls)
        self.post("start", prompt="Create demo.txt", revision=resumed["revision"])
        pending = self.wait("approval")
        with self.assertRaises(urllib.error.HTTPError):
            self.post("start", prompt="Duplicate", revision=resumed["revision"])
        self.post("accept", approval=pending["approval"])
        result = self.wait("completed")
        self.assertEqual("completed", result["result"])
        self.assertEqual("hello\n", (self.root / "demo.txt").read_text())
        with self.assertRaises(urllib.error.HTTPError):
            self.post("accept", approval=pending["approval"])

    def test_disconnect_cancel_and_project_boundaries(self):
        for fields in ({"token": "wrong"}, {"project": "other"}):
            with self.assertRaises(urllib.error.HTTPError) as e:
                self.post("state", **fields)
            self.assertEqual(403, e.exception.code)
        self.assertIsNone(self.session.review([dict(path="../other", kind={"type": "add"}, diff="x")]))
        pending = self.start()
        # Drop the response after transmitting a complete cancellation.
        import http.client
        c = http.client.HTTPSConnection("127.0.0.1", self.host.server_port,
                                       context=ssl.create_default_context(cafile=str(self.cert)))
        c.request("POST", "/cancel", json.dumps(dict(turn=pending["turn"])), {
            "Content-Type": "application/json", "Authorization": "Bearer " + self.token,
            "X-Agent-Project": "demo"})
        c.close()
        self.wait("interrupted")
        self.assertFalse((self.root / "demo.txt").exists())
        self.assertEqual(1, self.model.calls)
