#!/usr/bin/env bash
# The speech model for sharp_trailers.py into $1 (kept there when it is whole), and the Python that runs it into $2.
set -euo pipefail
command -v ffmpeg >/dev/null || { sudo apt-get update -qq && sudo apt-get install -y -qq ffmpeg >/dev/null; }
mkdir -p "$1"
for f in config.json preprocessor_config.json tokenizer.json vocabulary.json model.bin; do
  [ -s "$1/$f" ] && continue
  curl -sSfL --retry 4 --retry-all-errors -o "$1/$f.part" \
    "https://huggingface.co/mobiuslabsgmbh/faster-whisper-large-v3-turbo/resolve/0a363e9161cbc7ed1431c9597a8ceaf0c4f78fcf/$f"
  mv "$1/$f.part" "$1/$f"
done
python3 -m venv "$2"
"$2/bin/pip" install -q faster-whisper==1.2.1 ctranslate2==4.9.5
