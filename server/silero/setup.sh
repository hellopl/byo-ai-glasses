#!/usr/bin/env bash
# Silero natural Russian voice: ~1 GB on disk (Python packages and the model). Safe to run again.
set -euo pipefail
cd "$(dirname "$0")"
MODEL_URL=https://models.silero.ai/models/tts/ru/v5_3_ru.pt

if [ ! -x .venv/bin/python ]; then
  py=""
  for c in python3.12 python3.13 python3.11 python3.10 python3; do
    if command -v "$c" >/dev/null && "$c" -c 'import sys; sys.exit(not (3,10) <= sys.version_info[:2] <= (3,13))'; then py=$c; break; fi
  done
  [ -n "$py" ] || { echo "Python 3.10–3.13 (python3) is required"; exit 1; }
  "$py" -m venv .venv || { rm -rf .venv; echo "Cannot create a venv. Debian/Ubuntu: sudo apt install python3-venv"; exit 1; }
fi
if ! .venv/bin/python -c 'import torch, numpy, num2words' 2>/dev/null; then
  .venv/bin/python -m pip install -q --upgrade pip
  if [ "$(uname -s)" = Linux ]; then
    .venv/bin/python -m pip install -q torch --index-url https://download.pytorch.org/whl/cpu
  else
    .venv/bin/python -m pip install -q torch
  fi
  .venv/bin/python -m pip install -q numpy num2words
fi
mkdir -p model
if [ ! -s model/v5_3_ru.pt ]; then
  curl -fL --progress-bar -o model/v5_3_ru.pt.part "$MODEL_URL"
  mv model/v5_3_ru.pt.part model/v5_3_ru.pt
fi
echo "Silero is ready"
