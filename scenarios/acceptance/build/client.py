#!/usr/bin/env python3
"""Run one guarded smoke profile in the current, already built checkout."""

import argparse
from pathlib import Path
import re
import subprocess
import sys
import tempfile

from check import CLIENTS, archive, client


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profile", choices=CLIENTS)
    parser.add_argument("test_id")
    parser.add_argument("--expected", required=True, help="BuildIdentity")
    parser.add_argument("--fast", action="store_true")
    parser.add_argument("--metrics", action="store_true")
    args = parser.parse_args()
    if not re.fullmatch(r"5[0-9]{1,19}", args.test_id):
        parser.error("Use a fresh numeric ID starting with 5")
    if args.profile == "assault" and (args.fast or args.metrics):
        parser.error("Use the native assault CSV without acceleration or extra logging")
    root = Path.cwd()
    if (root / "run" / f"check-client-{args.test_id}").exists():
        parser.error("Profile already exists")
    archive(root, args.expected)
    wrapper = "gradlew.bat" if sys.platform == "win32" else "./gradlew"
    command = [wrapper, "runClient", "--offline", "--console=plain",
               f"-PlbTestId={args.test_id}", f"-Psmoke={args.profile}"]
    if args.fast:
        command.append("-PfastCheck")
    if args.metrics:
        command.append("-Dlastbahmut.acceptance.metrics=true")
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", prefix="lb05-", delete=False) as log:
        print(log.name, flush=True)
        with subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                              text=True, errors="replace") as process:
            for line in process.stdout:
                log.write(line)
                if "OpenAL initialized on device " in line:
                    if not line.rstrip().endswith("OpenAL initialized on device No Output"):
                        process.terminate()
                        raise SystemExit("Unexpected audio output")
                if any(marker in line for marker in ("OpenAL initialized", "PASS", "TIMEOUT", "BUILD ")):
                    print(line.rstrip(), flush=True)
            if process.wait():
                raise SystemExit(process.returncode)
    print(client(root, args.profile, args.test_id, Path(log.name), None))


if __name__ == "__main__":
    main()
