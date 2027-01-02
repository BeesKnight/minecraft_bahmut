"""D2/D3 evidence checks. Run with Python 3.9+ on local, untracked data."""

import argparse
import collections
import itertools
from pathlib import Path
import re
import struct
import sys
import zlib


# Use the actual framebuffer dimensions, not the OS window size in points.
SCREENS = {(854, 480): 2, (1280, 720): 3, (1920, 1080): 4}
SCENES = ("lobby", "intro", "storm", "ride", "battle", "wounded", "depot", "result")
VARIANTS = ("normal", "no-map", "minimal", "notice")
LANGUAGES = ("ru_ru", "en_us")
PLAY = re.compile(
    r"\bLB-PLAY tick=(\d+) participant=(\d+) role=\S+ mode=\S+ "
    r"event=(\w+) target=\S+ answer=(\w+) reason=(\S+) ms=\d+\b"
)


def png_size(path):
    # Minecraft screenshots are PNG. Check chunk checksums to catch truncated captures.
    data = path.read_bytes()
    if not data.startswith(b"\x89PNG\r\n\x1a\n"):
        raise ValueError("PNG signature")
    pos = 8
    size = None
    image = False
    while pos + 12 <= len(data):
        length, kind = struct.unpack_from(">I4s", data, pos)
        end = pos + 8 + length
        if end + 4 > len(data):
            break
        if zlib.crc32(data[pos + 4:end]) != struct.unpack_from(">I", data, end)[0]:
            raise ValueError("PNG CRC")
        if pos == 8:
            if kind != b"IHDR" or length != 13:
                raise ValueError("IHDR")
            size = struct.unpack_from(">II", data, pos + 8)
        if kind == b"IDAT" and length:
            image = True
        pos = end + 4
        if kind == b"IEND" and image and pos == len(data):
            return size
    raise ValueError("incomplete PNG")


def frames(directory):
    total = pairs = 0
    missing = collections.Counter()
    for (width, height), maximum in SCREENS.items():
        for scale, scene, variant in itertools.product((1, maximum), SCENES, VARIANTS):
            total += 1
            base = f"{width}x{height}-g{scale}-{scene}-{variant}"
            complete = True
            for lang in LANGUAGES:
                path = directory / f"{base}-{lang}.png"
                if not path.is_file():
                    missing[lang] += 1
                    complete = False
                    continue
                try:
                    size = png_size(path)
                    if size != (width, height):
                        raise ValueError(f"{size} != {(width, height)}")
                except (OSError, ValueError) as error:
                    print(f"{path.name}: {error}")
                    complete = False
            if complete:
                pairs += 1
    print(f"D3 pairs={pairs}/{total} missing_ru={missing['ru_ru']} "
          f"missing_en={missing['en_us']} visual_review=required")
    return pairs == total


def events(path, args):
    with path.open(encoding="utf-8", errors="replace") as log:
        for line in log:
            if "LB-PLAY " not in line:
                continue
            match = PLAY.search(line)
            if not match:
                raise ValueError("unknown LB-PLAY format")
            tick, actor, event, answer, reason = match.groups()
            if int(actor) == args.actor:
                yield int(tick), event, answer, reason


def wheel(args):
    # Client timestamps are the OPENING ticks. Use a single isolated gesture
    # and keep the interval open until the server has processed the input.
    gestures = [(answer, reason) for tick, event, answer, reason in events(args.client, args)
                if event == "wheel" and args.start <= tick <= args.end]
    server = [(tick, event, answer) for tick, event, answer, _ in events(args.server, args)
              if event not in {"wheel", "interval", "return", "forecast"}]
    actions = [(event, answer) for tick, event, answer in server if args.start <= tick <= args.end]
    before = any(tick < args.start for tick, _, _ in server)
    after = any(tick > args.end for tick, _, _ in server)
    print(f"D2 gestures={gestures} actions={actions} server_before={before} server_after={after}")
    if gestures != [("client", args.expected)]:
        return False
    if args.expected == "cancelled":
        return before and after and not actions
    return actions == [("command", "accepted")]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="check", required=True)
    capture = commands.add_parser("frames")
    capture.add_argument("directory", type=Path)
    gesture = commands.add_parser("wheel")
    gesture.add_argument("client", type=Path)
    gesture.add_argument("server", type=Path)
    gesture.add_argument("actor", type=int)
    gesture.add_argument("start", type=int)
    gesture.add_argument("end", type=int)
    gesture.add_argument("expected", choices=("submitted", "cancelled"))
    args = parser.parse_args()
    if args.check == "frames":
        if not args.directory.is_dir():
            parser.error("capture directory is missing")
        return frames(args.directory)
    if args.start < 0 or args.start > args.end or args.actor < 1:
        parser.error("invalid tick range or participant")
    try:
        return wheel(args)
    except (OSError, ValueError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    sys.exit(0 if main() else 1)
