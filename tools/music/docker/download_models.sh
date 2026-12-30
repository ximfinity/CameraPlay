#!/usr/bin/env bash
# Downloads the official ComfyUI-repacked MiniMax Music 3 weights into ./data/models/
# Usage:
#   ./download_models.sh          # INT8 ConvRot (recommended for 12-16 GB VRAM)
#   ./download_models.sh fp16     # Full FP16 / BF16 (recommended for 24+ GB VRAM)
set -euo pipefail

VARIANT="${1:-int8}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MODELS_DIR="$SCRIPT_DIR/data/models"

mkdir -p "$MODELS_DIR/diffusion_models" "$MODELS_DIR/text_encoders" "$MODELS_DIR/vae"

if [ "$VARIANT" = "fp16" ]; then
  DIT_FILE="diffusion_models/minimax_music3_dit_fp16.safetensors"
  ENC_FILE="text_encoders/minimax_music3_text_encoder_bf16.safetensors"
else
  DIT_FILE="diffusion_models/minimax_music3_dit_int8_convrot.safetensors"
  ENC_FILE="text_encoders/minimax_music3_text_encoder_pruned_int8_convrot.safetensors"
fi
VAE_FILE="vae/minimax_music3_dav.safetensors"

echo "Downloading MiniMax Music 3 ($VARIANT) weights into $MODELS_DIR ..."
docker exec openplay-comfyui sh -lc '
  if command -v hf >/dev/null 2>&1; then
    exec hf download Comfy-Org/MiniMax-Music-3 "$1" "$2" "$3" --local-dir /opt/ComfyUI/models
  else
    exec huggingface-cli download Comfy-Org/MiniMax-Music-3 "$1" "$2" "$3" --local-dir /opt/ComfyUI/models
  fi
' _ "$DIT_FILE" "$ENC_FILE" "$VAE_FILE"

echo "Done! Weights are ready in:"
echo "  $MODELS_DIR/$DIT_FILE"
echo "  $MODELS_DIR/$ENC_FILE"
echo "  $MODELS_DIR/$VAE_FILE"
