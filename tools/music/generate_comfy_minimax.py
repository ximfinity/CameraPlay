#!/usr/bin/env python3
"""OpenPlay Build-Time Soundtrack Generator for Local ComfyUI + MiniMax Audio MCP.

Generates high-BPM stereo `.ogg` tracks for Beat Slasher 3D, Dance Party!, and
Turbo Kart 3D using either:
  1. A local Streamable HTTP / SSE ComfyUI MCP server (default, auto-discovers
     MiniMax / music / workflow tools via `tools/list`), OR
  2. Direct ComfyUI REST API fallback (`http://127.0.0.1:8188/prompt`, `/history`, `/view`)
     using an editable or freshly exported ComfyUI API workflow JSON.

Zero external Python dependencies (uses Python 3.9+ standard library only).
Uses `ffmpeg` (preferred, with -13 LUFS loudness normalization) or `libsndfile`
to convert generated WAV/FLAC/MP3 audio into 44.1 kHz stereo OGG Vorbis assets
dropped straight into `app/src/main/assets/music/`.

Quick examples:
  # 1. Inspect tools exposed by your local ComfyUI MCP server:
  python3 tools/music/generate_comfy_minimax.py --mcp-url http://127.0.0.1:8080/mcp --inspect

  # 2. Generate all 10 tracks via local MCP (with automatic ComfyUI :8188 fallback):
  python3 tools/music/generate_comfy_minimax.py --mcp-url http://127.0.0.1:8080/mcp

  # 3. Generate specific tracks purely instrumental:
  python3 tools/music/generate_comfy_minimax.py --tracks saber_cyber,racer_tokyo --instrumental

  # 4. Run directly against ComfyUI using your own exported API workflow:
  python3 tools/music/generate_comfy_minimax.py --mode comfy --comfy-url http://127.0.0.1:8188 \\
      --workflow my_minimax_api_workflow.json
"""

from __future__ import annotations

import argparse
import base64
import copy
import ctypes
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path
from typing import Any


REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_MANIFEST = Path(__file__).resolve().parent / "tracks.json"
DEFAULT_WORKFLOW = Path(__file__).resolve().parent / "comfyui_minimax_workflow.json"
DEFAULT_OUTPUT_DIR = REPO_ROOT / "app" / "src" / "main" / "assets" / "music"


# ---------------------------------------------------------------------------
# Streamable HTTP / SSE MCP Client (JSON-RPC 2.0)
# ---------------------------------------------------------------------------

class McpError(RuntimeError):
    """Raised when an MCP endpoint is unreachable or returns a JSON-RPC error."""


class McpHttpClient:
    """Minimal zero-dependency MCP client supporting Streamable HTTP + SSE responses."""

    def __init__(self, url: str, headers: dict[str, str] | None = None, timeout: float = 600.0):
        self.url = url.rstrip("/")
        self.extra_headers = dict(headers or {})
        self.timeout = timeout
        self.session_id: str | None = None
        self._next_id = 1

    def _rpc(self, method: str, params: dict[str, Any] | None = None, notify: bool = False) -> Any:
        payload: dict[str, Any] = {"jsonrpc": "2.0", "method": method}
        req_id: int | None = None
        if not notify:
            req_id = self._next_id
            self._next_id += 1
            payload["id"] = req_id
        if params is not None:
            payload["params"] = params

        hdrs = {
            "Content-Type": "application/json",
            "Accept": "application/json, text/event-stream",
            "MCP-Protocol-Version": "2025-03-26",
        }
        if self.session_id:
            hdrs["Mcp-Session-Id"] = self.session_id
        hdrs.update(self.extra_headers)

        req = urllib.request.Request(
            self.url,
            data=json.dumps(payload).encode("utf-8"),
            headers=hdrs,
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=self.timeout) as resp:
                sid = resp.headers.get("Mcp-Session-Id") or resp.headers.get("mcp-session-id")
                if sid:
                    self.session_id = sid
                if notify or resp.status == 202:
                    return None
                ctype = (resp.headers.get("Content-Type") or "").lower()
                raw = resp.read().decode("utf-8", errors="replace")
        except urllib.error.HTTPError as exc:
            body = exc.read().decode("utf-8", errors="replace")[:500]
            raise McpError(f"HTTP {exc.code} from MCP {self.url}: {body}") from exc
        except urllib.error.URLError as exc:
            raise McpError(f"Cannot reach MCP server at {self.url}: {exc.reason}") from exc

        if "text/event-stream" in ctype:
            msg = self._parse_sse(raw, req_id)
        else:
            msg = json.loads(raw) if raw.strip() else {}

        if isinstance(msg, dict) and "error" in msg and msg["error"]:
            raise McpError(f"MCP error in {method}: {msg['error']}")
        return msg.get("result") if isinstance(msg, dict) else msg

    @staticmethod
    def _parse_sse(raw: str, req_id: int | None) -> dict[str, Any]:
        last_msg: dict[str, Any] = {}
        data_lines: list[str] = []

        def flush() -> dict[str, Any] | None:
            nonlocal data_lines, last_msg
            if not data_lines:
                return None
            joined = "\n".join(data_lines).strip()
            data_lines = []
            if not joined or joined == "[DONE]":
                return None
            try:
                parsed = json.loads(joined)
            except json.JSONDecodeError:
                return None
            if isinstance(parsed, dict):
                last_msg = parsed
                if req_id is not None and parsed.get("id") == req_id:
                    return parsed
            return None

        for line in raw.splitlines():
            if line.startswith("data:"):
                data_lines.append(line[5:].lstrip())
            elif line.strip() == "":
                hit = flush()
                if hit is not None:
                    return hit
        hit = flush()
        return hit if hit is not None else last_msg

    def initialize(self) -> dict[str, Any]:
        res = self._rpc(
            "initialize",
            {
                "protocolVersion": "2025-03-26",
                "capabilities": {},
                "clientInfo": {"name": "openplay-music-gen", "version": "1.0.0"},
            },
        )
        try:
            self._rpc("notifications/initialized", {}, notify=True)
        except McpError:
            # Some lightweight stateless MCP servers skip notification endpoints.
            pass
        return res or {}

    def list_tools(self) -> list[dict[str, Any]]:
        res = self._rpc("tools/list", {})
        if isinstance(res, dict) and isinstance(res.get("tools"), list):
            return res["tools"]
        return []

    def call_tool(self, name: str, arguments: dict[str, Any]) -> dict[str, Any]:
        res = self._rpc("tools/call", {"name": name, "arguments": arguments})
        if isinstance(res, dict) and res.get("isError"):
            raise McpError(f"MCP tool '{name}' returned error: {res.get('content')}")
        return res if isinstance(res, dict) else {"content": [{"type": "text", "text": str(res)}]}

    def close(self) -> None:
        """Closes stateful Streamable HTTP sessions cleanly (important for single-session servers like comfy-mcp)."""
        if not self.session_id:
            return
        hdrs = {
            "MCP-Protocol-Version": "2025-03-26",
            "Mcp-Session-Id": self.session_id,
        }
        hdrs.update(self.extra_headers)
        req = urllib.request.Request(self.url, headers=hdrs, method="DELETE")
        try:
            with urllib.request.urlopen(req, timeout=5.0):
                pass
        except urllib.error.HTTPError as exc:
            exc.close()
        except Exception:
            pass
        finally:
            self.session_id = None


# ---------------------------------------------------------------------------
# Direct ComfyUI REST Client (Fallback / Standalone Mode)
# ---------------------------------------------------------------------------

class ComfyRestClient:
    """Direct ComfyUI REST client (`/prompt`, `/history`, `/view`)."""

    def __init__(self, base_url: str, timeout: float = 900.0):
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.client_id = f"openplay-{uuid.uuid4().hex[:8]}"

    def is_reachable(self) -> bool:
        try:
            with urllib.request.urlopen(f"{self.base_url}/system_stats", timeout=4.0) as r:
                return r.status == 200
        except Exception:
            return False

    def queue_and_fetch_audio(self, workflow: dict[str, Any], dest_dir: Path) -> Path:
        payload = json.dumps({"prompt": workflow, "client_id": self.client_id}).encode("utf-8")
        req = urllib.request.Request(
            f"{self.base_url}/prompt",
            data=payload,
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=30.0) as resp:
                data = json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as exc:
            body = exc.read().decode("utf-8", errors="replace")[:600]
            raise RuntimeError(f"ComfyUI /prompt rejected workflow (HTTP {exc.code}): {body}") from exc
        except urllib.error.URLError as exc:
            raise RuntimeError(f"Cannot reach ComfyUI at {self.base_url}: {exc.reason}") from exc

        prompt_id = data.get("prompt_id")
        if not prompt_id:
            raise RuntimeError(f"ComfyUI /prompt returned no prompt_id: {data}")

        deadline = time.time() + self.timeout
        while time.time() < deadline:
            time.sleep(1.5)
            with urllib.request.urlopen(f"{self.base_url}/history/{prompt_id}", timeout=20.0) as resp:
                hist = json.loads(resp.read().decode("utf-8"))
            entry = hist.get(prompt_id)
            if not entry:
                continue
            status = entry.get("status") or {}
            if status.get("status_str") == "error":
                raise RuntimeError(f"ComfyUI execution error for {prompt_id}: {status.get('messages')}")
            outputs = entry.get("outputs") or {}
            audio_item = find_audio_output(outputs)
            if audio_item:
                return self.download_view(audio_item, dest_dir)
            if status.get("completed"):
                raise RuntimeError(f"ComfyUI job {prompt_id} finished without an audio output: {outputs}")
        raise TimeoutError(f"Timed out waiting for ComfyUI job {prompt_id} after {self.timeout:.0f}s")

    def download_view(self, item: dict[str, Any], dest_dir: Path) -> Path:
        filename = item["filename"]
        params = urllib.parse.urlencode({
            "filename": filename,
            "subfolder": item.get("subfolder", ""),
            "type": item.get("type", "output"),
        })
        url = f"{self.base_url}/view?{params}"
        out = dest_dir / Path(filename).name
        urllib.request.urlretrieve(url, out)
        return out


def find_audio_output(obj: Any) -> dict[str, Any] | None:
    """Recursively locates the first ComfyUI audio output dict `{filename, subfolder?, type?}`."""
    if isinstance(obj, dict):
        for key in ("audio", "audios", "flac", "wav", "mp3", "ogg"):
            val = obj.get(key)
            if isinstance(val, list) and val and isinstance(val[0], dict) and "filename" in val[0]:
                return val[0]
        if "filename" in obj and isinstance(obj["filename"], str):
            ext = Path(obj["filename"]).suffix.lower()
            if ext in (".wav", ".flac", ".ogg", ".mp3", ".m4a", ".opus"):
                return obj
        for v in obj.values():
            found = find_audio_output(v)
            if found:
                return found
    elif isinstance(obj, list):
        for v in obj:
            found = find_audio_output(v)
            if found:
                return found
    return None


# ---------------------------------------------------------------------------
# Workflow & MCP Tool Auto-Mapping
# ---------------------------------------------------------------------------

def prepare_workflow(template: dict[str, Any], track: dict[str, Any], instrumental: bool) -> dict[str, Any]:
    """Populates placeholders OR auto-patches an exported ComfyUI API workflow for MiniMax Music."""
    caption = track["caption"]
    lyrics = "" if instrumental else track.get("lyrics", "")
    duration = int(track.get("duration", 60))
    bpm = int(track.get("bpm", 140))
    seed = int(track.get("seed", 42))
    prefix = f"openplay/{track['id']}"

    replacements = {
        "{{CAPTION}}": caption,
        "{{PROMPT}}": caption,
        "{{LYRICS}}": lyrics,
        "{{DURATION}}": duration,
        "{{BPM}}": bpm,
        "{{SEED}}": seed,
        "{{TITLE}}": track["title"],
        "{{FILENAME_PREFIX}}": prefix,
    }

    had_placeholders = False

    def subst(node: Any) -> Any:
        nonlocal had_placeholders
        if isinstance(node, str):
            if node in replacements:
                had_placeholders = True
                return replacements[node]
            out = node
            for k, v in replacements.items():
                if k in out:
                    had_placeholders = True
                    out = out.replace(k, str(v))
            return out
        if isinstance(node, list):
            return [subst(x) for x in node]
        if isinstance(node, dict):
            return {k: subst(v) for k, v in node.items()}
        return node

    wf = subst(copy.deepcopy(template))
    if had_placeholders:
        return wf

    # Smart auto-patching for raw workflows exported via ComfyUI "File -> Export (API)":
    for node in wf.values():
        if not isinstance(node, dict):
            continue
        ctype = str(node.get("class_type", "")).lower()
        inputs = node.get("inputs")
        if not isinstance(inputs, dict):
            continue

        is_audio_gen = any(k in ctype for k in ("minimax", "music", "audio", "song"))
        is_save = "saveaudio" in ctype or ("save" in ctype and "audio" in ctype)

        if is_audio_gen:
            for k in ("caption", "prompt", "music_prompt", "style_prompt", "description", "tags"):
                if k in inputs and isinstance(inputs[k], str):
                    inputs[k] = caption
            for k in ("lyrics", "lyric", "text"):
                if k in inputs and isinstance(inputs[k], str):
                    inputs[k] = lyrics
            for k in ("duration", "seconds", "audio_duration", "target_duration_seconds", "length"):
                if k in inputs and isinstance(inputs[k], (int, float)):
                    inputs[k] = duration
            for k in ("bpm", "fixed_bpm", "tempo"):
                if k in inputs and isinstance(inputs[k], (int, float)):
                    inputs[k] = bpm
            for k in ("seed", "noise_seed"):
                if k in inputs and isinstance(inputs[k], int):
                    inputs[k] = seed
            if "title" in inputs and isinstance(inputs["title"], str):
                inputs["title"] = track["title"]

        if is_save and "filename_prefix" in inputs and isinstance(inputs["filename_prefix"], str):
            inputs["filename_prefix"] = prefix

    return wf


def select_mcp_tool(tools: list[dict[str, Any]], explicit_name: str | None) -> tuple[dict[str, Any], str]:
    """Selects the best MCP tool and mode ('direct' or 'workflow')."""
    if explicit_name:
        for t in tools:
            if t.get("name") == explicit_name:
                mode = _classify_tool(t)
                return t, mode
        names = [t.get("name", "?") for t in tools]
        raise McpError(f"Requested --mcp-tool '{explicit_name}' not found. Available: {names}")

    readonly_prefixes = ("list_", "get_", "search_", "check_", "validate_", "fetch_", "preview_", "describe_")

    # Priority 1: dedicated MiniMax / music / audio generation tool
    for keyword in ("minimax", "music", "song", "audio"):
        for t in tools:
            name = str(t.get("name", "")).lower()
            if name.startswith(readonly_prefixes):
                continue
            desc = str(t.get("description", "")).lower()
            if keyword in name or (keyword == "minimax" and keyword in desc):
                return t, _classify_tool(t)

    # Priority 2: inline workflow execution tool (run_workflow / execute_workflow / queue_prompt)
    path_only_workflow_tools: list[str] = []
    for keyword in ("run_workflow", "execute_workflow", "queue_prompt", "workflow"):
        for t in tools:
            name = str(t.get("name", "")).lower()
            if name.startswith(readonly_prefixes):
                continue
            if keyword in name and "list" not in name and "get" not in name and "search" not in name:
                props = {k.lower() for k in ((t.get("inputSchema") or {}).get("properties") or {})}
                if props & {"workflow", "workflow_json", "prompt", "graph", "comfy_workflow"} or not props:
                    return t, "workflow"
                if "workflow_path" in props:
                    tname = str(t.get("name", "?"))
                    if tname not in path_only_workflow_tools:
                        path_only_workflow_tools.append(tname)

    if path_only_workflow_tools:
        raise McpError(
            f"MCP workflow tool(s) {path_only_workflow_tools} require a server-side 'workflow_path' "
            "instead of inline workflow JSON; use --mode comfy (or --mode auto fallback) against ComfyUI REST."
        )

    names = [t.get("name", "?") for t in tools]
    raise McpError(
        f"Could not auto-detect a MiniMax audio or ComfyUI workflow tool in MCP tools: {names}. "
        "Re-run with --inspect to see schemas and pass --mcp-tool <name>."
    )


def _classify_tool(tool: dict[str, Any]) -> str:
    props = (tool.get("inputSchema") or {}).get("properties") or {}
    prop_names = {k.lower() for k in props}
    if prop_names & {"workflow", "workflow_json", "graph", "comfy_workflow"}:
        return "workflow"
    return "direct"


def build_mcp_arguments(
    tool: dict[str, Any],
    tool_mode: str,
    track: dict[str, Any],
    workflow_template: dict[str, Any],
    instrumental: bool,
    extra_args: dict[str, Any],
) -> dict[str, Any]:
    """Maps OpenPlay track metadata onto the discovered MCP tool's JSON schema."""
    props = (tool.get("inputSchema") or {}).get("properties") or {}
    args: dict[str, Any] = {}

    if tool_mode == "workflow":
        wf = prepare_workflow(workflow_template, track, instrumental)
        wf_key = next(
            (k for k in props if k.lower() in ("workflow", "workflow_json", "prompt", "graph", "comfy_workflow")),
            "workflow",
        )
        schema_type = (props.get(wf_key) or {}).get("type", "object")
        args[wf_key] = json.dumps(wf) if schema_type == "string" else wf
    else:
        caption = track["caption"]
        lyrics = "" if instrumental else track.get("lyrics", "")
        mapping = {
            "caption": caption,
            "prompt": caption,
            "music_prompt": caption,
            "style": caption,
            "description": caption,
            "lyrics": lyrics,
            "lyric": lyrics,
            "duration": int(track["duration"]),
            "duration_seconds": int(track["duration"]),
            "seconds": int(track["duration"]),
            "length": int(track["duration"]),
            "bpm": int(track["bpm"]),
            "tempo": int(track["bpm"]),
            "seed": int(track["seed"]),
            "title": track["title"],
            "filename": track["id"],
            "filename_prefix": f"openplay/{track['id']}",
            "instrumental": bool(instrumental),
        }
        if props:
            for pname in props:
                low = pname.lower()
                if low in mapping:
                    args[pname] = mapping[low]
        else:
            # Tool did not declare explicit properties: send standard MiniMax Music 3 keys.
            args = {
                "caption": caption,
                "lyrics": lyrics,
                "duration": int(track["duration"]),
                "bpm": int(track["bpm"]),
                "seed": int(track["seed"]),
                "filename_prefix": f"openplay/{track['id']}",
            }

    args.update(extra_args)
    return args


def extract_audio_from_mcp_result(
    result: dict[str, Any],
    dest_dir: Path,
    track_id: str,
    comfy_client: ComfyRestClient | None,
) -> Path:
    """Extracts generated audio from MCP content blocks (base64, URL, ComfyUI output dict, or local path)."""
    blocks = result.get("content") if isinstance(result, dict) else None
    if not isinstance(blocks, list):
        blocks = [result]

    # 1. Binary base64 audio / resource blocks
    for blk in blocks:
        if not isinstance(blk, dict):
            continue
        btype = blk.get("type")
        if btype == "audio" and isinstance(blk.get("data"), str):
            ext = _ext_from_mime(blk.get("mimeType", "audio/wav"))
            out = dest_dir / f"{track_id}{ext}"
            out.write_bytes(base64.b64decode(blk["data"]))
            return out
        if btype == "resource" and isinstance(blk.get("resource"), dict):
            res = blk["resource"]
            if isinstance(res.get("blob"), str):
                ext = _ext_from_mime(res.get("mimeType", "audio/wav"))
                out = dest_dir / f"{track_id}{ext}"
                out.write_bytes(base64.b64decode(res["blob"]))
                return out

    # 2. Text / JSON blocks containing a ComfyUI output object, HTTP URL, or local file path
    text_chunks: list[str] = []
    for blk in blocks:
        if isinstance(blk, dict) and isinstance(blk.get("text"), str):
            text_chunks.append(blk["text"])
        elif isinstance(blk, str):
            text_chunks.append(blk)

    for chunk in text_chunks:
        chunk_s = chunk.strip()
        if chunk_s.startswith("{") or chunk_s.startswith("["):
            try:
                parsed = json.loads(chunk_s)
                audio_item = find_audio_output(parsed)
                if audio_item and comfy_client:
                    return comfy_client.download_view(audio_item, dest_dir)
                # Check direct base64 or path keys inside JSON payload
                if isinstance(parsed, dict):
                    for k in ("audio_path", "file_path", "path", "output_path", "file"):
                        p = parsed.get(k)
                        if isinstance(p, str) and Path(p).is_file():
                            dst = dest_dir / Path(p).name
                            shutil.copy2(p, dst)
                            return dst
                    for k in ("audio_url", "url", "download_url"):
                        u = parsed.get(k)
                        if isinstance(u, str) and u.startswith(("http://", "https://")):
                            return _download_url(u, dest_dir, track_id)
            except json.JSONDecodeError:
                pass

        # Regex search for an audio URL
        m_url = re.search(r"https?://[^\s\"'<>]+", chunk_s)
        if m_url:
            url = m_url.group(0).rstrip(".,);]")
            return _download_url(url, dest_dir, track_id)

        # Regex search for a local audio file path (POSIX or Windows)
        for m_path in re.finditer(r"((?:[A-Za-z]:\\|/)[^\s\"'<>]+\.(?:wav|flac|ogg|mp3|m4a|opus))", chunk_s, re.I):
            p = Path(m_path.group(1))
            if p.is_file():
                dst = dest_dir / p.name
                shutil.copy2(p, dst)
                return dst

    raise McpError(f"MCP tool returned no recognizable audio payload: {str(result)[:500]}")


def _ext_from_mime(mime: str) -> str:
    m = mime.lower()
    if "ogg" in m or "vorbis" in m:
        return ".ogg"
    if "flac" in m:
        return ".flac"
    if "mpeg" in m or "mp3" in m:
        return ".mp3"
    return ".wav"


def _download_url(url: str, dest_dir: Path, track_id: str) -> Path:
    parsed = urllib.parse.urlparse(url)
    qs = urllib.parse.parse_qs(parsed.query)
    fname = (qs.get("filename") or [Path(parsed.path).name or f"{track_id}.wav"])[0]
    if not Path(fname).suffix:
        fname = f"{track_id}.wav"
    out = dest_dir / Path(fname).name
    urllib.request.urlretrieve(url, out)
    return out


# ---------------------------------------------------------------------------
# Audio Normalization & OGG Vorbis Conversion
# ---------------------------------------------------------------------------

def convert_to_ogg(src: Path, dst: Path, normalize: bool = True) -> None:
    """Converts WAV/FLAC/MP3/OGG audio into 44.1 kHz stereo OGG Vorbis for OpenPlay Android."""
    dst.parent.mkdir(parents=True, exist_ok=True)
    tmp_out = dst.with_suffix(".ogg.tmp")

    ffmpeg = shutil.which("ffmpeg")
    if ffmpeg:
        cmd = [ffmpeg, "-y", "-hide_banner", "-loglevel", "error", "-i", str(src)]
        if normalize:
            cmd += ["-af", "loudnorm=I=-13:TP=-1.0:LRA=9"]
        cmd += ["-ar", "44100", "-ac", "2", "-c:a", "libvorbis", "-q:a", "5", "-f", "ogg", str(tmp_out)]
        subprocess.run(cmd, check=True)
        _verify_ogg(tmp_out)
        tmp_out.replace(dst)
        return

    # Fallback 1: already a valid OGG file
    if src.suffix.lower() == ".ogg" and src.read_bytes()[:4] == b"OggS":
        shutil.copy2(src, tmp_out)
        tmp_out.replace(dst)
        return

    # Fallback 2: libsndfile (present on many Linux distros without ffmpeg)
    if _convert_with_libsndfile(src, tmp_out):
        _verify_ogg(tmp_out)
        tmp_out.replace(dst)
        return

    raise RuntimeError(
        f"Cannot convert {src.name} to .ogg: neither `ffmpeg` nor `libsndfile` was found. "
        "Install ffmpeg (https://ffmpeg.org) and re-run."
    )


def probe_duration(path: Path) -> float | None:
    """Returns audio duration in seconds via ffprobe, or None if ffprobe is unavailable."""
    ffprobe = shutil.which("ffprobe")
    if not ffprobe:
        return None
    try:
        out = subprocess.check_output(
            [
                ffprobe, "-hide_banner", "-v", "error",
                "-show_entries", "format=duration",
                "-of", "default=noprint_wrappers=1:nokey=1",
                str(path),
            ],
            text=True,
            timeout=15,
        ).strip()
        return float(out)
    except Exception:
        return None


def _verify_ogg(path: Path) -> None:
    hdr = path.read_bytes()[:4]
    if hdr != b"OggS" or path.stat().st_size < 4096:
        raise RuntimeError(f"Output {path} is not a valid OGG Vorbis file (header={hdr!r})")


def _convert_with_libsndfile(src: Path, dst: Path) -> bool:
    for libname in ("/usr/lib/x86_64-linux-gnu/libsndfile.so.1", "libsndfile.so.1", "libsndfile.dylib"):
        try:
            sf = ctypes.CDLL(libname)
            break
        except OSError:
            sf = None
    if sf is None:
        return False

    class SF_INFO(ctypes.Structure):
        _fields_ = [
            ("frames", ctypes.c_int64),
            ("samplerate", ctypes.c_int),
            ("channels", ctypes.c_int),
            ("format", ctypes.c_int),
            ("sections", ctypes.c_int),
            ("seekable", ctypes.c_int),
        ]

    SFM_READ, SFM_WRITE = 0x10, 0x20
    SF_FORMAT_OGG, SF_FORMAT_VORBIS = 0x200000, 0x0060
    SFC_SET_VBR_ENCODING_QUALITY = 0x1300

    sf.sf_open.argtypes = [ctypes.c_char_p, ctypes.c_int, ctypes.POINTER(SF_INFO)]
    sf.sf_open.restype = ctypes.c_void_p
    sf.sf_readf_float.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_float), ctypes.c_int64]
    sf.sf_readf_float.restype = ctypes.c_int64
    sf.sf_writef_float.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_float), ctypes.c_int64]
    sf.sf_writef_float.restype = ctypes.c_int64
    sf.sf_command.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_void_p, ctypes.c_int]
    sf.sf_command.restype = ctypes.c_int
    sf.sf_close.argtypes = [ctypes.c_void_p]
    sf.sf_close.restype = ctypes.c_int

    in_info = SF_INFO()
    in_h = sf.sf_open(str(src).encode(), SFM_READ, ctypes.byref(in_info))
    if not in_h:
        return False
    try:
        out_info = SF_INFO(0, in_info.samplerate, in_info.channels, SF_FORMAT_OGG | SF_FORMAT_VORBIS, 0, 0)
        out_h = sf.sf_open(str(dst).encode(), SFM_WRITE, ctypes.byref(out_info))
        if not out_h:
            return False
        try:
            q = ctypes.c_double(0.55)
            sf.sf_command(out_h, SFC_SET_VBR_ENCODING_QUALITY, ctypes.byref(q), ctypes.sizeof(q))
            chunk = 4096
            buf = (ctypes.c_float * (chunk * in_info.channels))()
            while True:
                got = sf.sf_readf_float(in_h, buf, chunk)
                if got <= 0:
                    break
                sf.sf_writef_float(out_h, buf, got)
            return True
        finally:
            sf.sf_close(out_h)
    finally:
        sf.sf_close(in_h)


# ---------------------------------------------------------------------------
# CLI Entrypoint
# ---------------------------------------------------------------------------

def parse_kv_pairs(items: list[str]) -> dict[str, Any]:
    out: dict[str, Any] = {}
    for item in items:
        if "=" not in item:
            raise ValueError(f"Expected key=value, got: {item}")
        k, v = item.split("=", 1)
        try:
            out[k.strip()] = json.loads(v)
        except json.JSONDecodeError:
            out[k.strip()] = v
    return out


def parse_headers(items: list[str]) -> dict[str, str]:
    out: dict[str, str] = {}
    for item in items:
        if ":" not in item:
            raise ValueError(f"Expected 'Header: Value', got: {item}")
        k, v = item.split(":", 1)
        out[k.strip()] = v.strip()
    return out


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(
        description="Generate OpenPlay high-BPM soundtracks via local ComfyUI + MiniMax Audio MCP."
    )
    ap.add_argument(
        "--mode",
        choices=("auto", "mcp", "comfy"),
        default="auto",
        help="Transport: 'mcp' (Streamable HTTP/SSE MCP only), 'comfy' (direct ComfyUI REST), or 'auto' (try MCP, fallback to ComfyUI).",
    )
    ap.add_argument(
        "--mcp-url",
        default=os.environ.get("COMFY_MCP_URL", "http://127.0.0.1:8766/mcp"),
        help="Local ComfyUI Streamable HTTP / SSE MCP endpoint URL (env: COMFY_MCP_URL).",
    )
    ap.add_argument(
        "--mcp-tool",
        default=os.environ.get("COMFY_MCP_TOOL"),
        help="Explicit MCP tool name to invoke (otherwise auto-detected from tools/list).",
    )
    ap.add_argument(
        "--mcp-header",
        action="append",
        default=[],
        help="Optional HTTP header for MCP requests, e.g. 'Authorization: Bearer ...' (repeatable).",
    )
    ap.add_argument(
        "--comfy-url",
        default=os.environ.get("COMFYUI_URL", "http://127.0.0.1:8188"),
        help="Local ComfyUI REST base URL for fallback or /view downloads (env: COMFYUI_URL, default: http://127.0.0.1:8188).",
    )
    ap.add_argument("--manifest", type=Path, default=DEFAULT_MANIFEST, help="Path to tracks.json manifest.")
    ap.add_argument("--workflow", type=Path, default=DEFAULT_WORKFLOW, help="ComfyUI API workflow JSON template.")
    ap.add_argument("--output-dir", type=Path, default=DEFAULT_OUTPUT_DIR, help="Destination directory for .ogg assets.")
    ap.add_argument("--tracks", default="", help="Comma-separated track IDs to generate (default: all 10).")
    ap.add_argument("--instrumental", action="store_true", help="Strip lyrics so MiniMax generates pure instrumentals.")
    ap.add_argument("--no-normalize", action="store_true", help="Skip ffmpeg -13 LUFS loudness normalization.")
    ap.add_argument("--keep-raw", type=Path, default=None, help="Optional directory to keep raw MiniMax WAV outputs.")
    ap.add_argument("--extra-arg", action="append", default=[], help="Extra key=value arg for MCP tool calls (repeatable).")
    ap.add_argument("--timeout", type=float, default=900.0, help="Per-track generation timeout in seconds (default: 900).")
    ap.add_argument("--min-duration", type=float, default=0.0, help="Retry with a new seed if generated audio is shorter than this many seconds (0 disables).")
    ap.add_argument("--require-natural-end", action="store_true", help="Retry with a new seed if audio hits the track's max_duration ceiling instead of ending naturally.")
    ap.add_argument("--max-retries", type=int, default=3, help="Max attempts per track when --min-duration or --require-natural-end triggers (default: 3).")
    ap.add_argument("--inspect", action="store_true", help="Connect to MCP server, list tools & schemas, and exit.")
    ap.add_argument("--dry-run", action="store_true", help="Print resolved track prompts/workflows without calling any server.")
    args = ap.parse_args(argv)

    manifest = json.loads(args.manifest.read_text(encoding="utf-8"))
    tracks: list[dict[str, Any]] = manifest["tracks"]
    if args.tracks:
        wanted = {t.strip() for t in args.tracks.split(",") if t.strip()}
        tracks = [t for t in tracks if t["id"] in wanted]
        if not tracks:
            print(f"ERROR: None of {sorted(wanted)} matched tracks in {args.manifest}", file=sys.stderr)
            return 2

    workflow_template = json.loads(args.workflow.read_text(encoding="utf-8"))
    extra_args = parse_kv_pairs(args.extra_arg)
    mcp_headers = parse_headers(args.mcp_header)

    if args.dry_run:
        print(f"Dry run: {len(tracks)} track(s) -> {args.output_dir}")
        for t in tracks:
            wf = prepare_workflow(workflow_template, t, args.instrumental)
            print(f"\n=== {t['id']} ({t['game']} · {t['title']} · {t['bpm']} BPM) ===")
            print(f"Asset:   {args.output_dir / t['asset']}")
            print(f"Caption: {t['caption'][:140]}...")
            print(f"Lyrics:  {'<instrumental>' if args.instrumental else (t.get('lyrics', '').splitlines()[0] if t.get('lyrics') else '<empty>')}")
            print(f"Workflow nodes: {list(wf.keys())}")
        return 0

    comfy = ComfyRestClient(args.comfy_url, timeout=args.timeout)
    mcp: McpHttpClient | None = None
    selected_tool: dict[str, Any] | None = None
    tool_mode = "direct"

    try:
        if args.mode in ("auto", "mcp"):
            try:
                mcp = McpHttpClient(args.mcp_url, headers=mcp_headers, timeout=args.timeout)
                info = mcp.initialize()
                tools = mcp.list_tools()
                server_name = ((info.get("serverInfo") or {}).get("name")) or args.mcp_url
                print(f"[MCP] Connected to {server_name} ({len(tools)} tools)")
                if args.inspect:
                    for t in tools:
                        props = list(((t.get("inputSchema") or {}).get("properties") or {}).keys())
                        print(f"  - {t.get('name')}: {t.get('description', '').strip()[:90]}")
                        if props:
                            print(f"      params: {', '.join(props)}")
                    try:
                        best, bmode = select_mcp_tool(tools, args.mcp_tool)
                        print(f"\n[MCP] Auto-selected tool: {best.get('name')} (mode={bmode})")
                    except McpError as exc:
                        print(f"\n[MCP] {exc}")
                    return 0
                selected_tool, tool_mode = select_mcp_tool(tools, args.mcp_tool)
                print(f"[MCP] Using tool '{selected_tool['name']}' (mode={tool_mode})")
            except McpError as exc:
                if mcp is not None:
                    mcp.close()
                    mcp = None
                if args.mode == "mcp" or args.inspect:
                    print(f"ERROR: {exc}", file=sys.stderr)
                    return 1
                print(f"[MCP] Unavailable ({exc}); falling back to direct ComfyUI REST at {args.comfy_url}")

        if mcp is None:
            if not comfy.is_reachable():
                print(
                    f"ERROR: Neither MCP ({args.mcp_url}) nor ComfyUI REST ({args.comfy_url}) is reachable.\n"
                    "Start your local ComfyUI + MiniMax MCP server and re-run.",
                    file=sys.stderr,
                )
                return 1
            print(f"[ComfyUI] Connected directly to {args.comfy_url}")

        if args.keep_raw:
            args.keep_raw.mkdir(parents=True, exist_ok=True)

        with tempfile.TemporaryDirectory(prefix="openplay_music_") as tmp_str:
            tmp_dir = Path(tmp_str)
            for idx, track in enumerate(tracks, 1):
                tid = track["id"]
                max_dur = float(track.get("duration", 60))
                max_attempts = max(1, args.max_retries) if (args.min_duration > 0 or args.require_natural_end) else 1
                raw_audio: Path | None = None
                actual_dur: float | None = None
                t0 = time.time()
                for attempt in range(1, max_attempts + 1):
                    attempt_track = dict(track)
                    if attempt > 1:
                        attempt_track["seed"] = int(track.get("seed", 42)) + (attempt - 1) * 1009
                    suffix = f" (attempt {attempt}/{max_attempts}, seed={attempt_track['seed']})" if max_attempts > 1 else ""
                    print(f"\n[{idx}/{len(tracks)}] Generating {track['title']} ({track['game']}, {track['bpm']} BPM){suffix} ...")
                    if mcp is not None and selected_tool is not None:
                        tool_args = build_mcp_arguments(
                            selected_tool, tool_mode, attempt_track, workflow_template, args.instrumental, extra_args
                        )
                        result = mcp.call_tool(selected_tool["name"], tool_args)
                        raw_audio = extract_audio_from_mcp_result(result, tmp_dir, tid, comfy)
                    else:
                        wf = prepare_workflow(workflow_template, attempt_track, args.instrumental)
                        raw_audio = comfy.queue_and_fetch_audio(wf, tmp_dir)

                    actual_dur = probe_duration(raw_audio)
                    too_short = args.min_duration > 0 and actual_dur is not None and actual_dur < args.min_duration
                    hit_ceiling = args.require_natural_end and actual_dur is not None and actual_dur >= (max_dur - 0.5)
                    if (too_short or hit_ceiling) and attempt < max_attempts:
                        reason = (
                            f"too short ({actual_dur:.1f}s < {args.min_duration:.0f}s)"
                            if too_short
                            else f"hit max_duration ceiling ({actual_dur:.1f}s / {max_dur:.0f}s)"
                        )
                        print(f"  [RETRY] {tid} {reason}; retrying with a new seed ...")
                        continue
                    break

                assert raw_audio is not None
                if args.keep_raw:
                    shutil.copy2(raw_audio, args.keep_raw / f"{tid}{raw_audio.suffix}")

                dest_ogg = args.output_dir / track["asset"]
                convert_to_ogg(raw_audio, dest_ogg, normalize=not args.no_normalize)
                kb = dest_ogg.stat().st_size // 1024
                dur_str = f", {actual_dur:.1f}s audio" if actual_dur is not None else ""
                print(f"  [OK] Saved {dest_ogg.relative_to(REPO_ROOT) if dest_ogg.is_relative_to(REPO_ROOT) else dest_ogg} ({kb} KB{dur_str}, {time.time() - t0:.1f}s)")

        print("\nAll requested MiniMax tracks generated! Rebuild the APK with: ./gradlew assembleDebug")
        return 0
    finally:
        if mcp is not None:
            mcp.close()


if __name__ == "__main__":
    raise SystemExit(main())
