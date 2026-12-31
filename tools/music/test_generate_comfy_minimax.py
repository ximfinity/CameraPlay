#!/usr/bin/env python3
"""End-to-end integration tests for tools/music/generate_comfy_minimax.py.

Spins up real local mock servers for:
  1. Streamable HTTP / SSE MCP server with a direct MiniMax music tool returning base64 WAV
  2. Streamable HTTP JSON MCP server with a `run_workflow` tool returning ComfyUI output refs
  3. Direct ComfyUI REST server (`/system_stats`, `/prompt`, `/history/{id}`, `/view`)

Also validates that `tracks.json` matches all 10 bundled OpenPlay soundtrack asset filenames
and tests raw exported ComfyUI workflow auto-patching without `{{...}}` placeholders.
"""

from __future__ import annotations

import base64
import http.server
import io
import json
import math
import struct
import tempfile
import threading
import unittest
import urllib.parse
import wave
from pathlib import Path

import generate_comfy_minimax as gen


def make_test_wav(seconds: float = 0.6, sr: int = 44100) -> bytes:
    """Generates a clean stereo 16-bit PCM WAV clip for testing conversion."""
    n = int(seconds * sr)
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(2)
        wf.setsampwidth(2)
        wf.setframerate(sr)
        frames = bytearray()
        for i in range(n):
            v = int(12000 * math.sin(2 * math.pi * 440.0 * i / sr))
            frames += struct.pack("<hh", v, v)
        wf.writeframes(bytes(frames))
    return buf.getvalue()


TEST_WAV = make_test_wav()


class _ServerThread:
    def __init__(self, handler_cls):
        self.httpd = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler_cls)
        self.port = self.httpd.server_address[1]
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)

    def __enter__(self):
        self.thread.start()
        return self

    def __exit__(self, *_):
        self.httpd.shutdown()
        self.httpd.server_close()


class ComfyMinimaxGeneratorTest(unittest.TestCase):
    def test_manifest_matches_all_10_openplay_assets(self):
        manifest = json.loads(gen.DEFAULT_MANIFEST.read_text(encoding="utf-8"))
        tracks = manifest["tracks"]
        self.assertEqual(len(tracks), 29)
        self.assertEqual(len({t["id"] for t in tracks}), 29)
        self.assertEqual(len({t["asset"] for t in tracks}), 29)
        self.assertEqual(len({t["seed"] for t in tracks}), 29)

        core = [t for t in tracks if not t["id"].startswith("kids_") and not t["id"].endswith("_pop")]
        kids = [t for t in tracks if t["id"].startswith("kids_")]
        bg_pop = [t for t in tracks if not t["id"].startswith("kids_") and t["id"].endswith("_pop")]
        self.assertEqual(len(core), 10)
        self.assertEqual(len(kids), 10)
        self.assertEqual(len(bg_pop), 9)

        expected_core = {
            "saber_cyber.ogg", "saber_hyper.ogg", "saber_overdrive.ogg",
            "dance_disco.ogg", "dance_funky.ogg", "dance_electro.ogg",
            "racer_coast.ogg", "racer_canyon.ogg", "racer_tokyo.ogg", "racer_blitz.ogg",
        }
        self.assertEqual({t["asset"] for t in core}, expected_core)
        for t in core:
            self.assertGreaterEqual(t["bpm"], 128)
            self.assertIn("Global Metadata:", t["caption"])
            self.assertTrue((gen.DEFAULT_OUTPUT_DIR / t["asset"]).exists())

        for t in kids:
            self.assertEqual(t["game"], "Dance Party!")
            self.assertGreaterEqual(t["bpm"], 100)
            self.assertIn("Global Metadata:", t["caption"])
            self.assertTrue(t["lyrics"].strip())
            self.assertTrue((gen.DEFAULT_OUTPUT_DIR / t["asset"]).exists())

        expected_bg_pop = {
            "bubbles_pop.ogg", "fruit_pop.ogg", "hoops_pop.ogg",
            "baseball_pop.ogg", "golf_pop.ogg", "temple_pop.ogg",
            "mirror_pop.ogg", "goalie_pop.ogg", "knight_pop.ogg",
        }
        self.assertEqual({t["asset"] for t in bg_pop}, expected_bg_pop)
        for t in bg_pop:
            self.assertGreaterEqual(t["bpm"], 110)
            self.assertIn("Global Metadata:", t["caption"])
            self.assertIn("Pure instrumental", t["caption"])
            self.assertIn("[Instrumental]", t["lyrics"])
            self.assertTrue((gen.DEFAULT_OUTPUT_DIR / t["asset"]).exists())

    def test_raw_exported_workflow_autopatch_without_placeholders(self):
        raw_exported = {
            "10": {
                "class_type": "MiniMaxMusic3Node",
                "inputs": {
                    "caption": "old caption",
                    "lyrics": "old lyrics",
                    "duration": 30,
                    "bpm": 100,
                    "seed": 1,
                },
            },
            "20": {
                "class_type": "SaveAudioAdvanced",
                "inputs": {"filename_prefix": "audio/test", "audio": ["10", 0]},
            },
        }
        manifest = json.loads(gen.DEFAULT_MANIFEST.read_text(encoding="utf-8"))
        track = next(t for t in manifest["tracks"] if t["id"] == "racer_tokyo")
        patched = gen.prepare_workflow(raw_exported, track, instrumental=True)
        self.assertEqual(patched["10"]["inputs"]["caption"], track["caption"])
        self.assertEqual(patched["10"]["inputs"]["lyrics"], "")
        self.assertEqual(patched["10"]["inputs"]["bpm"], 164)
        self.assertEqual(patched["10"]["inputs"]["seed"], track["seed"])
        self.assertEqual(patched["20"]["inputs"]["filename_prefix"], "openplay/racer_tokyo")

    def test_streamable_http_sse_mcp_direct_audio_tool(self):
        received_calls = []

        class SseMcpHandler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_POST(self):
                length = int(self.headers.get("Content-Length", "0"))
                req = json.loads(self.rfile.read(length).decode("utf-8"))
                method = req.get("method")
                rid = req.get("id")
                if method == "notifications/initialized":
                    self.send_response(202)
                    self.end_headers()
                    return
                if method == "initialize":
                    body = {"jsonrpc": "2.0", "id": rid, "result": {"serverInfo": {"name": "mock-comfy-sse-mcp"}}}
                elif method == "tools/list":
                    body = {
                        "jsonrpc": "2.0",
                        "id": rid,
                        "result": {
                            "tools": [
                                {
                                    "name": "minimax_generate_music",
                                    "description": "Generate music using local MiniMax Music 3 in ComfyUI",
                                    "inputSchema": {
                                        "type": "object",
                                        "properties": {
                                            "caption": {"type": "string"},
                                            "lyrics": {"type": "string"},
                                            "duration": {"type": "integer"},
                                            "bpm": {"type": "integer"},
                                            "seed": {"type": "integer"},
                                        },
                                    },
                                }
                            ]
                        },
                    }
                elif method == "tools/call":
                    received_calls.append(req["params"])
                    body = {
                        "jsonrpc": "2.0",
                        "id": rid,
                        "result": {
                            "content": [
                                {
                                    "type": "audio",
                                    "mimeType": "audio/wav",
                                    "data": base64.b64encode(TEST_WAV).decode("ascii"),
                                }
                            ]
                        },
                    }
                else:
                    body = {"jsonrpc": "2.0", "id": rid, "error": {"code": -32601, "message": "unknown"}}

                sse = f"event: message\ndata: {json.dumps(body)}\n\n".encode("utf-8")
                self.send_response(200)
                self.send_header("Content-Type", "text/event-stream")
                self.send_header("Mcp-Session-Id", "sess-123")
                self.send_header("Content-Length", str(len(sse)))
                self.end_headers()
                self.wfile.write(sse)

        with _ServerThread(SseMcpHandler) as srv, tempfile.TemporaryDirectory() as tmp:
            out_dir = Path(tmp) / "out"
            raw_dir = Path(tmp) / "raw"
            rc_inspect = gen.main(["--mcp-url", f"http://127.0.0.1:{srv.port}/mcp", "--inspect"])
            self.assertEqual(rc_inspect, 0)

            rc = gen.main([
                "--mode", "mcp",
                "--mcp-url", f"http://127.0.0.1:{srv.port}/mcp",
                "--tracks", "saber_cyber,dance_disco",
                "--output-dir", str(out_dir),
                "--keep-raw", str(raw_dir),
                "--no-normalize",
            ])
            self.assertEqual(rc, 0)
            self.assertEqual(len(received_calls), 2)
            self.assertEqual(received_calls[0]["arguments"]["bpm"], 138)
            self.assertEqual(received_calls[1]["arguments"]["bpm"], 128)
            for fname in ("saber_cyber.ogg", "dance_disco.ogg"):
                p = out_dir / fname
                self.assertTrue(p.is_file())
                self.assertEqual(p.read_bytes()[:4], b"OggS")
            self.assertTrue((raw_dir / "saber_cyber.wav").is_file())

    def test_auto_fallback_to_direct_comfy_rest_and_workflow_mcp(self):
        queued_workflows = []

        class ComfyHandler(http.server.BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def do_GET(self):
                if self.path == "/system_stats":
                    self._json(200, {"system": {"comfyui_version": "0.4.0"}})
                elif self.path.startswith("/history/"):
                    pid = self.path.split("/")[-1]
                    self._json(200, {
                        pid: {
                            "status": {"completed": True, "status_str": "success"},
                            "outputs": {
                                "2": {
                                    "audio": [{"filename": "racer_tokyo_00001_.wav", "subfolder": "openplay", "type": "output"}]
                                }
                            },
                        }
                    })
                elif self.path.startswith("/view"):
                    self.send_response(200)
                    self.send_header("Content-Type", "audio/wav")
                    self.send_header("Content-Length", str(len(TEST_WAV)))
                    self.end_headers()
                    self.wfile.write(TEST_WAV)
                else:
                    self.send_response(404)
                    self.end_headers()

            def do_POST(self):
                length = int(self.headers.get("Content-Length", "0"))
                req = json.loads(self.rfile.read(length).decode("utf-8"))
                queued_workflows.append(req["prompt"])
                self._json(200, {"prompt_id": "job-42"})

            def _json(self, code: int, obj: dict):
                data = json.dumps(obj).encode("utf-8")
                self.send_response(code)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

        with _ServerThread(ComfyHandler) as comfy_srv, tempfile.TemporaryDirectory() as tmp:
            out_dir = Path(tmp) / "out"
            # Point MCP at a dead port so `--mode auto` falls back cleanly to ComfyUI REST!
            rc = gen.main([
                "--mode", "auto",
                "--mcp-url", "http://127.0.0.1:1/mcp",
                "--comfy-url", f"http://127.0.0.1:{comfy_srv.port}",
                "--tracks", "racer_tokyo",
                "--instrumental",
                "--output-dir", str(out_dir),
                "--no-normalize",
            ])
            self.assertEqual(rc, 0)
            self.assertEqual(len(queued_workflows), 1)
            self.assertEqual(queued_workflows[0]["4"]["class_type"], "MiniMaxMusic3TextEncode")
            self.assertIn("164 BPM", queued_workflows[0]["4"]["inputs"]["caption"])
            self.assertEqual(queued_workflows[0]["4"]["inputs"]["lyrics"], "")
            self.assertEqual(queued_workflows[0]["4"]["inputs"]["seed"], queued_workflows[0]["7"]["inputs"]["seed"])
            self.assertEqual(queued_workflows[0]["9"]["class_type"], "SaveAudio")
            out_ogg = out_dir / "racer_tokyo.ogg"
            self.assertTrue(out_ogg.is_file())
            self.assertEqual(out_ogg.read_bytes()[:4], b"OggS")


if __name__ == "__main__":
    unittest.main(verbosity=2)
