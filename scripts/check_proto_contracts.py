#!/usr/bin/env python3
"""Validate pinned proto bytes, and canonical sibling contracts when available."""

import hashlib
import json
from pathlib import Path

root = Path(__file__).resolve().parents[1]
for name, contract in json.loads(
    (root / "src/main/proto/contracts.json").read_text()
).items():
    local = (root / "src/main/proto" / name).read_bytes()
    if hashlib.sha256(local).hexdigest() != contract["sha256"]:
        raise SystemExit(f"Pinned contract changed: {name}")
    source = root.parent / contract["source"]
    if source.exists() and source.read_bytes() != local:
        raise SystemExit(f"Canonical contract differs: {name}")
print("Proto contract pins verified")
