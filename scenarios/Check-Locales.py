"""Check LocaleCompiler in a temporary directory, optionally comparing the mod JAR.

python3 scenarios/Check-Locales.py [--gson path/to/gson.jar] [--jar build/libs/mod.jar]
Requires JDK 21. No Gradle invocation or Minecraft profile is needed.
"""

import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import zipfile


ROOT = Path(__file__).resolve().parents[1]
LANG = "assets/lastbahmut/lang/"
EN, RU = "en_us.json", "ru_ru.json"


def cached_gson():
    home = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle"))
    cache = home / "caches/modules-2/files-2.1/com.google.code.gson/gson/2.10.1"
    return next(cache.glob("*/gson-2.10.1.jar"), None)


def jdk(tool):
    home = os.environ.get("JAVA_HOME")
    return str(Path(home) / "bin" / tool) if home else tool


def run(command, failure=None):
    result = subprocess.run(command, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if failure is None:
        if result.returncode:
            raise ValueError(f"{command[0]} failed\n{result.stderr}")
    elif result.returncode != 1 or "IllegalArgumentException" not in result.stderr or failure not in result.stderr:
        raise ValueError(f"Expected a translation error mentioning {failure!r}, "
                         f"got exit {result.returncode}\n{result.stderr}")


def write(folder, name, data):
    folder.mkdir(parents=True, exist_ok=True)
    if isinstance(data, dict):
        data = json.dumps(data, ensure_ascii=False)
    (folder / name).write_text(data, encoding="utf-8")


def fixtures(tmp, compiler):
    base, teams, output = tmp / "base", tmp / "teams", tmp / "out"
    key = "lastbahmut.01.route"
    expected = {EN: {"base": "March"}, RU: {"base": "Марш"}}
    for name in (EN, RU):
        write(base, name, expected[name])

    def check(label):
        run([*compiler, base, teams, output])
        actual = {p.name: json.loads(p.read_text(encoding="utf-8")) for p in output.iterdir()}
        if actual != expected:
            raise ValueError(f"{label}: expected {expected}, got {actual}")

    check("base only")
    for name, route, order in [(EN, "%s to %s (50%%)", "Attack"),
                               (RU, "К %2$s идёт %1$s (50%%)", "В атаку")]:
        write(teams / "01", name, {key: route})
        write(teams / "02", name, {"lastbahmut.02.order": order})
        expected[name].update({key: route, "lastbahmut.02.order": order})
    check("two teams, reordered parameters and literal percent")
    (teams / "02").rename(tmp / "removed")
    for values in expected.values():
        del values["lastbahmut.02.order"]
    check("removed team on rebuild")

    # Each invalid case changes one input. Require a diagnostic for that specific input.
    cases = [
        (RU, None, RU),
        ("de_de.json", {}, "de_de.json"),
        (RU, {}, key),
        (EN, {}, key),
        (EN, '{"%s":"one","%s":"two"}' % (key, key), key),
        (EN, {key: " "}, key),
        (RU, {key: 7}, key),
        (RU, {key: "%s %d"}, key),
        (RU, {key: "%2$s %2$s"}, key),
        (RU, {key: "%s"}, key),
        (EN, "{} {}", EN),
    ]
    for name, data, error in cases:
        path = teams / "01" / name
        previous = path.read_bytes() if path.exists() else None
        if data is None:
            path.unlink()
        else:
            write(path.parent, name, data)
        run([*compiler, base, teams, output], error)
        if previous is None:
            path.unlink()
        else:
            path.write_bytes(previous)
    duplicate = teams / "02"
    for name in (EN, RU):
        write(duplicate, name, {key: "%s %s"})
    run([*compiler, base, teams, output], key)
    duplicate.rename(teams / "not-numbered")
    run([*compiler, base, teams, output], "not-numbered")
    print(f"PASS: 3 merge checks and {len(cases) + 2} expected rejections")


def check_jar(jar, output):
    with zipfile.ZipFile(jar) as archive:
        files = [p for p in archive.namelist() if p.startswith(LANG) and p.endswith(".json")]
        if sorted(files) != [LANG + EN, LANG + RU]:
            raise ValueError(f"{jar}: expected exactly one RU and one EN dictionary, found {files}")
        for name in (EN, RU):
            if archive.read(LANG + name) != (output / name).read_bytes():
                raise ValueError(f"{jar}: {name} differs from the current sources. Rebuild the mod.")
    print(f"PASS: both dictionaries match {jar}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--gson", type=Path, default=cached_gson(), help="Gson JAR (default: Gradle cache)")
    parser.add_argument("--jar", type=Path, help="check the two packaged dictionaries against sources")
    args = parser.parse_args()
    if not args.gson or not args.gson.is_file():
        parser.error("Gson 2.10.1 not found. Specify --gson path/to/gson-2.10.1.jar")
    with tempfile.TemporaryDirectory(prefix="lb-locales-") as directory:
        tmp = Path(directory)
        source = ROOT / "src/modelgen/java/LocaleCompiler.java"
        run([jdk("javac"), "-encoding", "UTF-8", "-cp", args.gson, "-d", tmp, source])
        compiler = [jdk("java"), "-cp", os.pathsep.join([str(tmp), str(args.gson)]), "LocaleCompiler"]
        fixtures(tmp, compiler)
        output = tmp / "project"
        run([*compiler, ROOT / "src/main/resources" / LANG, ROOT / "src/locale", output])
        count = len(json.loads((output / EN).read_text(encoding="utf-8")))
        print(f"PASS: {count} project keys in each language")
        if args.jar:
            check_jar(args.jar, output)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, zipfile.BadZipFile) as exc:
        sys.exit(f"FAIL: {exc}")
