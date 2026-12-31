# OpenPlay Local ComfyUI + MiniMax Audio MCP Soundtrack Generator

Generate or regenerate all **10 high-BPM stereo `.ogg` tracks** for **Beat Slasher 3D**, **Dance Party!**, and **Turbo Kart 3D** right on your PC using your local **ComfyUI + MiniMax Music 3** MCP server (Streamable HTTP / SSE) — with automatic fallback to ComfyUI's direct REST API (`http://127.0.0.1:8188`).

## Turnkey Docker Setup (From Scratch)

Everything needed to run **ComfyUI (NVIDIA GPU) + MiniMax Music 3 + Streamable HTTP MCP (`:8766/mcp` by default; override with `COMFY_MCP_HOST_PORT`)** in Docker is ready in [`tools/music/docker/`](docker/):

```bash
# 1. Start ComfyUI (:8188) + Streamable HTTP MCP (:8766/mcp)
docker compose -f tools/music/docker/docker-compose.yml up -d --build

# 2. Download MiniMax Music 3 weights (use `fp16` on 24+ GB GPUs; default `int8` fits 12-16 GB VRAM)
./tools/music/docker/download_models.sh          # or: ./tools/music/docker/download_models.sh fp16

# 3. Verify MCP is reachable
python3 tools/music/generate_comfy_minimax.py --mcp-url http://127.0.0.1:8766/mcp --inspect

# Optional: expose a temporary HTTPS URL via Cloudflare Quick Tunnel
docker compose -f tools/music/docker/docker-compose.yml --profile tunnel up -d
docker logs openplay-mcp-tunnel
```

## Prerequisites (on your local PC)

1. **ComfyUI** running locally with your **MiniMax Music 3** model installed (default port `8188`, or `8000` for ComfyUI Desktop).
2. Your local **ComfyUI MCP server** running over Streamable HTTP / SSE (default `http://127.0.0.1:8766/mcp` with `comfy-mcp` — optional, as the script falls back automatically to ComfyUI REST if MCP is off or exposes path-only workflow tools).
3. **Python 3.9+** (zero `pip install` needed — uses Python standard library only) and **`ffmpeg`** on your `PATH` (for `-13 LUFS` loudness normalization + 44.1 kHz stereo OGG Vorbis encoding).

## Quick Start

### 1. Inspect your local MCP server tools
```bash
python3 tools/music/generate_comfy_minimax.py \
  --mcp-url http://127.0.0.1:8766/mcp \
  --inspect
```
This prints every tool exposed by your local MCP server and shows which tool + parameters will be auto-selected.

### 2. Generate all 10 MiniMax tracks & replace `app/src/main/assets/music/*.ogg`
```bash
python3 tools/music/generate_comfy_minimax.py \
  --mcp-url http://127.0.0.1:8766/mcp \
  --comfy-url http://127.0.0.1:8188
```
Then rebuild the APK:
```bash
./gradlew :core:test assembleDebug
```

### 3. Useful Options

- **Generate only specific tracks** (fast iteration):
  ```bash
  python3 tools/music/generate_comfy_minimax.py --tracks saber_cyber,dance_disco,racer_tokyo
  ```
- **Pure instrumental versions** (strips `[Verse]` / `[Chorus]` lyrics so MiniMax generates instrumentals):
  ```bash
  python3 tools/music/generate_comfy_minimax.py --instrumental
  ```
- **Use your own exported ComfyUI MiniMax workflow** (*File → Export (API)* in ComfyUI — no manual editing needed; `caption`, `lyrics`, `duration`, `bpm`, `seed`, and `SaveAudio` `filename_prefix` are auto-patched!):
  ```bash
  python3 tools/music/generate_comfy_minimax.py \
    --mode comfy \
    --comfy-url http://127.0.0.1:8188 \
    --workflow path/to/your_minimax_api_workflow.json
  ```
- **Explicit MCP tool name / custom args / auth header**:
  ```bash
  python3 tools/music/generate_comfy_minimax.py \
    --mcp-url http://127.0.0.1:8080/mcp \
    --mcp-tool minimax_generate_music \
    --extra-arg steps=40 \
    --mcp-header "Authorization: Bearer YOUR_TOKEN" \
    --keep-raw tools/music/raw
  ```
- **Preview resolved prompts without running anything**:
  ```bash
  python3 tools/music/generate_comfy_minimax.py --dry-run
  ```

## Files in `tools/music/`

- [`tracks.json`](tracks.json) — All 10 OpenPlay tracks with 3-section MiniMax Music 3 captions (Global Metadata, Vocal/Lead Details, Arrangement), structured lyrics, exact BPMs (`128–174 BPM`), durations, and seeds. Edit any track's prompt or lyrics here to customize your soundtrack!
- [`comfyui_minimax_workflow.json`](comfyui_minimax_workflow.json) — Default ComfyUI API workflow template (replace with your own *Export (API)* MiniMax Music 3 workflow if your custom node class name differs).
- [`generate_comfy_minimax.py`](generate_comfy_minimax.py) — Zero-dependency MCP Streamable HTTP / SSE + ComfyUI REST soundtrack generator CLI.
- [`test_generate_comfy_minimax.py`](test_generate_comfy_minimax.py) — Offline integration tests (`python3 tools/music/test_generate_comfy_minimax.py`).
