#!/usr/bin/env python3
"""Apply the local-only Paddock source overlay to a clean base checkout."""
from hashlib import sha256
import json
from pathlib import Path
import shutil
import subprocess
import sys

def run():
    if len(sys.argv) != 2:
        raise SystemExit("Usage: python3 apply_overlay.py /path/to/a-clean-base-checkout")
    root = Path(__file__).resolve().parent
    dest = Path(sys.argv[1]).resolve()
    manifest = json.loads((root / "overlay.json").read_text(encoding="utf-8"))
    git = ["git", "-C", str(dest)]
    sha = subprocess.check_output(git + ["rev-parse", "HEAD"], text=True).strip()
    if sha != manifest["base"]:
        raise SystemExit("Wrong base revision. Check out the SHA shown in the README.")
    if subprocess.check_output(git + ["status", "--porcelain"], text=True).strip():
        raise SystemExit("Refusing to overwrite changes or untracked files: use a clean local checkout.")
    def safe(rel):
        path = dest / rel
        if not path.resolve().is_relative_to(dest) or path.is_symlink():
            raise SystemExit("Unexpected symlink outside target: " + rel)
        return path
    for rel, digest in manifest["replace"].items():
        source = root / "tree" / rel
        if sha256(source.read_bytes()).hexdigest() != digest:
            raise SystemExit("Overlay hash mismatch: " + rel)
        safe(rel)
    for rel in manifest["remove"]:
        safe(rel)
    for rel, digest in manifest["replace"].items():
        target = safe(rel)
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(root / "tree" / rel, target)
    for rel in manifest["remove"]:
        safe(rel).unlink(missing_ok=True)
    print("Applied the source overlay. No network request or APK installation performed.")

if __name__ == "__main__":
    run()
