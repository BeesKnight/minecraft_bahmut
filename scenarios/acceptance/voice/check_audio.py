"""Offline F1/F2 resource checks. No playback and no voice recording."""
import argparse
from array import array
from collections import Counter
import json
from pathlib import Path
import re
import subprocess
import sys
from zipfile import ZipFile

ROOT = "assets/lastbahmut/"
ORDERS = {
    "ru_ru": (
        "Подкрепление, это штаб крепости.",
        "Нам удалось отбросить натиск врага, но скоро они снова нападут.",
        "Быстрее занимайте позиции!",
        "Конец связи.",
    ),
    "en_us": (
        "Reinforcements, this is fortress command.",
        "We held off the enemy, but they’ll attack again soon.",
        "Get into position, quickly!",
        "Out.",
    ),
}


def unique(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError("Duplicate JSON key")
    return result


def signatures(value):
    # Minecraft supports %s, indexed %1$s and escaped %%.
    position = 0
    arguments = Counter()
    for token in re.finditer(r"%%|%(?:(\d+)\$)?s|%", value):
        if token[0] == "%%":
            continue
        if token[0] == "%":
            raise ValueError(f"Unescaped percent in {value!r}")
        if token[1]:
            index = int(token[1])
        else:
            position += 1
            index = position
        arguments[index] += 1
    return arguments


def inspect_sound(name, data):
    if not data.startswith(b"OggS"):
        raise ValueError(f"{name}: expected Ogg")
    audio = subprocess.run(
        ["ffmpeg", "-v", "error", "-xerror", "-i", "pipe:0",
         "-map", "0:a:0", "-ar", "48000", "-f", "f32le", "pipe:1"],
        input=data, capture_output=True, check=True,
    )
    samples = array("f", audio.stdout)
    if sys.byteorder != "little":
        samples.byteswap()
    peak = max(abs(s) for s in samples)
    # Require mono for positioning. Count samples at the decoder's output rate.
    probe = subprocess.run(
        ["ffprobe", "-v", "error", "-select_streams", "a:0", "-show_entries",
         "stream=codec_name,channels", "-of", "json", "pipe:0"],
        input=data, capture_output=True, check=True,
    )
    stream = json.loads(probe.stdout)["streams"][0]
    duration = len(samples) / (48000 * stream["channels"])
    print(f"{name}: {duration:.3f}s peak={peak:.5f} channels={stream['channels']}")
    if stream["codec_name"] != "vorbis" or stream["channels"] != 1 or not 0 < peak < 1:
        raise ValueError(f"{name}: invalid format, silence or full-scale peak")
    if name.startswith("intro/order_") and duration > 15:
        raise ValueError(f"{name}: exceeds 45–60s scene window")


def check(read, names):
    print(read("lastbahmut-build.txt").decode().strip())
    paths = {ROOT + "lang/" + locale + ".json" for locale in ORDERS}
    if {name for name in names if name.startswith(ROOT + "lang/") and not name.endswith("/")} != paths:
        raise ValueError("Expected exactly ru_ru and en_us")
    dictionaries = {}
    for locale, sentences in ORDERS.items():
        language = json.loads(read(ROOT + "lang/" + locale + ".json"), object_pairs_hook=unique)
        for index, sentence in enumerate(sentences, 1):
            if language[f"lastbahmut.06.intro.order.{index}"] != sentence:
                raise ValueError(f"{locale}: unexpected order subtitle {index}")
        dictionaries[locale] = {}
        for key, value in language.items():
            if not value.strip() or locale == "en_us" and re.search("[А-Яа-яЁё]", value):
                raise ValueError(f"{locale}: blank or mixed-language key {key}")
            dictionaries[locale][key] = signatures(value)
    if dictionaries["ru_ru"] != dictionaries["en_us"]:
        raise ValueError("Different translation keys or arguments")
    print(f"Keys per language: {len(dictionaries['ru_ru'])}")
    sounds = json.loads(read(ROOT + "sounds.json"), object_pairs_hook=unique)
    required = {"intro.order_ru", "intro.order_en", "intro.carriage", "battle.impact", "battle.distant"}
    if missing := required - sounds.keys():
        raise ValueError(f"Missing events: {missing}")
    checked = set()
    for event, spec in sounds.items():
        if event in required:
            if "subtitle" not in spec:
                raise ValueError(f"{event}: missing subtitle")
            first = spec["sounds"][0]
            path = first if isinstance(first, str) else first["name"]
            if path != "lastbahmut:" + event.replace(".", "/"):
                raise ValueError(f"{event}: wrong audio file {path}")
        if "subtitle" in spec and spec["subtitle"] not in dictionaries["en_us"]:
            raise ValueError(f"{event}: unresolved subtitle")
        for entry in spec["sounds"]:
            name = entry if isinstance(entry, str) else entry["name"]
            if not name.startswith("lastbahmut:") or name in checked:
                continue
            if isinstance(entry, dict) and entry.get("type") == "event":
                continue
            checked.add(name)
            path = name.split(":", 1)[1]
            inspect_sound(path, read(ROOT + "sounds/" + path + ".ogg"))
    print("Resource checks passed")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("artifact", type=Path, help="Game JAR or processed resources directory")
    path = parser.parse_args().artifact
    if path.is_dir():
        check(lambda name: (path / name).read_bytes(),
              [p.relative_to(path).as_posix() for p in path.rglob("*") if p.is_file()])
    else:
        with ZipFile(path) as jar:
            check(jar.read, jar.namelist())


if __name__ == "__main__":
    main()
