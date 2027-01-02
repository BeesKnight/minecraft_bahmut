#!/usr/bin/env python3
"""Verify local build evidence without launching Gradle or modifying profiles."""

import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from zipfile import BadZipFile, ZipFile


CLIENTS = ("audio-ru", "audio-en", "long", "blitz", "normal", "mill", "assault")
SERVER_PHASES = {
    "company": ("CHECKPOINT", "RESUMED"),
    "dedicated": ("CHECKPOINT", "RESTORED"),
    "winter-server": ("CHECKPOINT", "RESTORED"),
}
FORBIDDEN_PATH = re.compile(
    r"(^|/)(acceptance|saves|world|logs|crash-reports|playerdata|region|\.git)(/|$)"
    r"|(^|/)(Smoke\w*|WorldTests\w*|\w*GameTest\w*)[\w$]*\.class$"
    r"|(^|/)(\.env(?:\..*)?|options\.txt|server\.properties|eula\.txt|level\.dat"
    r"|[^/]*(?:secret|token|password|credential)[^/]*\.(?:json|txt|properties|yml))$"
    r"|\.(?:log|mca|mcr|jks|p12|pem|key)$", re.IGNORECASE
)
SECRET = re.compile(
    rb"-----BEGIN (?:[A-Z ]+ )?PRIVATE KEY-----|github_pat_[A-Za-z0-9_]{20,}"
    rb"|gh[pousr]_[A-Za-z0-9]{36,}|AKIA[A-Z0-9]{16}"
)


def git(root, *args):
    return subprocess.check_output(["git", *args], cwd=root, text=True).strip()


def checkout(root):
    changes = git(root, "status", "--porcelain", "--untracked-files=normal", "--",
                  "src", "build.gradle", "settings.gradle", "gradle.properties", "gradle")
    return {"head": git(root, "rev-parse", "HEAD"), "changes": changes.splitlines()}


def fresh(path, since):
    if since is not None and path.stat().st_mtime < since:
        raise ValueError(f"Устаревший результат {path.name}")


def tests(root, since):
    files = sorted((root / "build/test-results/test").glob("TEST-*.xml"))
    totals = Counter()
    names = Counter()
    for path in files:
        fresh(path, since)
        suite = ET.parse(path).getroot()
        cases = suite.findall("testcase")
        observed = {
            "tests": len(cases),
            "skipped": len(suite.findall("testcase/skipped")),
            "failures": len(suite.findall("testcase/failure")),
            "errors": len(suite.findall("testcase/error")),
        }
        if suite.tag != "testsuite" or any(
            int(suite.attrib[key]) != count for key, count in observed.items()
        ):
            raise ValueError(f"Счётчики XML расходятся с тестами в {path.name}")
        totals.update(observed)
        names.update(f"{case.attrib['classname']}#{case.attrib['name']}" for case in cases)
    if not names:
        raise ValueError("Нет выполненных тестов в build/test-results/test")
    return {"suites": len(files), **totals}, names


def source_identity(root, props):
    # Match the version prefix, relative paths and text normalization in generateBuildIdentity.
    prefix = "/".join(props[key] for key in ("mod_version", "minecraft_version", "neo_version"))
    digest = hashlib.sha256(prefix.encode())
    src = root / "src"
    groups = ("main/java", "main/resources", "modelgen/java", "locale")
    sources = (path for group in groups for path in (src / group).rglob("*") if path.is_file())
    for path in sorted(sources, key=lambda p: p.as_posix()):
        digest.update(path.relative_to(src).as_posix().encode() + b"\0")
        data = path.read_bytes()
        if path.suffix in (".java", ".json", ".toml", ".mcmeta", ".txt"):
            data = data.replace(b"\r\n", b"\n")
        digest.update(data)
    return digest.hexdigest()


def archive(root, expected):
    props = dict(line.split("=", 1) for line in (root / "gradle.properties").read_text().splitlines()
                 if "=" in line and not line.startswith("#"))
    jar = root / "build/libs" / f"lastbahmut-{props['mod_version']}.jar"
    with ZipFile(jar) as archive:
        names = archive.namelist()
        if len(set(names)) != len(names):
            raise ValueError("Повторяющиеся пути в JAR")
        required = ("META-INF/neoforge.mods.toml", "ru/lastbahmut/LastBahmut.class", "lastbahmut-build.txt")
        if not set(required).issubset(names):
            raise ValueError("Неполный JAR Last Bahmut")
        drivers = set()
        for folder in ("smoke/java", "test/gametest"):
            source = root / "src" / folder
            for path in source.rglob("*.java"):
                drivers.add(path.relative_to(source).with_suffix("").as_posix())
        for name in names:
            driver = name.endswith(".class") and name[:-6].split("$")[0] in drivers
            if FORBIDDEN_PATH.search(name) or driver:
                raise ValueError(f"В JAR найден служебный файл или тестовый класс: {name}")
            if SECRET.search(archive.read(name)):
                raise ValueError("В JAR обнаружен признак секрета")
        identity = archive.read("lastbahmut-build.txt").decode("ascii")
        if identity != source_identity(root, props) or (expected and identity != expected):
            raise ValueError(f"Несовпадение BuildIdentity, в JAR {identity}")
    return {"build_identity": identity, "sha256": hashlib.sha256(jar.read_bytes()).hexdigest(),
            "entries": len(names), "minecraft": props["minecraft_version"], "neoforge": props["neo_version"]}


def console(path, since):
    path = Path(path)
    fresh(path, since)
    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    if any(line.startswith("BUILD FAILED") for line in lines) or not any(
        line.startswith("BUILD SUCCESSFUL") for line in lines
    ):
        raise ValueError("Нет успешного завершения Gradle")
    return lines


def client(root, profile, test_id, path, since):
    if profile not in CLIENTS or not re.fullmatch(r"[0-9]{1,20}", test_id):
        raise ValueError("Неизвестный профиль клиента или неверный lbTestId")
    marker = root / "run" / f"check-client-{test_id}" / "lb-smoke-result.txt"
    fresh(marker, since)
    if marker.read_text() != f"PASS {profile}":
        raise ValueError(f"Неверный маркер результата {profile}")
    lines = console(path, since)
    devices = [line.split("OpenAL initialized on device ", 1)[1].strip()
               for line in lines if "OpenAL initialized on device " in line]
    if not devices or any(device != "No Output" for device in devices):
        raise ValueError("Отсутствует No Output или обнаружен физический аудиовыход")
    passed = "RAID CLIENT PASS" if profile == "assault" else f"LB-CHECK PASS {profile}"
    if lines.count(passed) != 1:
        raise ValueError(f"Ожидался один маркер {passed}")
    if profile.startswith("audio-"):
        order = f"LB-AUDIO PASS [intro.order_{profile[-2:]}, battle.impact, battle.distant]"
        if lines.count(order) != 1:
            raise ValueError("Неверная последовательность звуков")
    return {"profile": profile, "test_id": test_id, "openal": "No Output", "marker": passed}


def server(profile, phase, path, since):
    if phase not in SERVER_PHASES.get(profile, ()):
        raise ValueError("Неизвестная фаза серверного прогона")
    prefix = {"company": "LB-COMPANY", "dedicated": "LB-SERVER", "winter-server": "LB-WINTER-SERVER"}[profile]
    lines = console(path, since)
    markers = [phase]
    if profile == "company":
        markers.append("METRICS")
        if phase == "RESUMED":
            markers.insert(0, "RESTORED")
    positions = []
    for marker in markers:
        hits = [i for i, line in enumerate(lines) if line.startswith(f"{prefix} {marker} ")]
        if len(hits) != 1:
            raise ValueError(f"Ожидался один маркер {prefix} {marker}")
        positions.extend(hits)
    if positions != sorted(positions):
        raise ValueError(f"Неверная последовательность событий {profile}")
    return {"profile": profile, "markers": markers}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path("."))
    parser.add_argument("--baseline", type=Path)
    parser.add_argument("--replacement", nargs=2, action="append", default=[], metavar=("OLD", "NEW"),
                        help="Подтверждённая замена теста, оба имени в виде класс#тест")
    parser.add_argument("--expected", help="BuildIdentity переданного кандидата")
    parser.add_argument("--since", type=float, help="Unix-время до запуска test")
    parser.add_argument("--client", nargs=3, action="append", default=[], metavar=("PROFILE", "ID", "CONSOLE"))
    parser.add_argument("--server", nargs=3, action="append", default=[], metavar=("PROFILE", "PHASE", "CONSOLE"))
    args = parser.parse_args()
    root = args.root.resolve()
    summary, names = tests(root, args.since)
    report = {**checkout(root), "tests": summary, "jar": archive(root, args.expected)}
    problems = []
    if any(summary[key] for key in ("skipped", "errors", "failures")):
        problems.append("Есть пропуски или ошибки тестов")
    if args.replacement and not args.baseline:
        raise ValueError("Для замены нужен --baseline")
    if args.baseline:
        baseline, previous = tests(args.baseline, None)
        missing, added = previous - names, names - previous
        for old, new in args.replacement:
            if not missing[old] or not added[new]:
                raise ValueError("Замена не соответствует разнице XML")
            missing[old] -= 1
            added[new] -= 1
        report["baseline"] = {**checkout(args.baseline), "tests": baseline,
                              "replacements": args.replacement, "missing": sorted(missing.elements()),
                              "added": sorted(added.elements())}
        if sum(missing.values()):
            problems.append("Исчезли тесты, проверить замену")
    if len({item[1] for item in args.client}) != len(args.client):
        raise ValueError("Повторный lbTestId")
    report["clients"] = [client(root, *item, args.since) for item in args.client]
    report["servers"] = [server(*item, args.since) for item in args.server]
    report["problems"] = problems
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return int(bool(problems))


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, KeyError, ValueError, ET.ParseError, BadZipFile, subprocess.CalledProcessError) as error:
        sys.exit(f"Проверка прервана: {error}")
