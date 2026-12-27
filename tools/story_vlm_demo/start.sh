#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/../.."
root="$HOME/.cache/memory-card-vlm"
runtime=$(find -L "$root/runtime" -type f -name llama-server | head -1)
"$runtime" -m "$root/Qwen3VL-2B-Instruct-Q4_K_M.gguf" --mmproj "$root/mmproj-Qwen3VL-2B-Instruct-Q8_0.gguf" --host 127.0.0.1 --port 8089 -c 8192 -np 1 -ngl 99 > /tmp/memory-qwen-runtime.log 2>&1 &
pid=$!
python3 tools/story_vlm_demo/server.py &
webpid=$!
trap 'kill "$pid" "$webpid" 2>/dev/null || true' EXIT INT TERM
wait "$webpid"
