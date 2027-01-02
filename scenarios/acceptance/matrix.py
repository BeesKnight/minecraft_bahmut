"""Create a blank, candidate-specific Markdown ledger from the 05 requirement index."""

import argparse
from pathlib import Path
import re
import subprocess
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
QA = ROOT / "docs/spec/qa"
REFERENCE = "dde693e992bd28bce5065179dd0a5cdeb26f3587"
SHEETS = ("01-terrain", "02-arrival", "03-player", "04-campaign", "06-integration")
SOURCES = [f"docs/spec/{sheet}.md" for sheet in SHEETS] + [
    "docs/spec/05-acceptance.md", "docs/spec/README.md", "docs/spec/interfaces.md",
    "docs/gameplay.md", "docs/withdrawal.md",
]
ROUTES = dict(zip("ABCDEFGH", (
    "build", "entry", "terrain", "usability", "campaign", "voice", "recovery", "performance"
)))


def git(root, *args):
    return subprocess.check_output(["git", *args], cwd=root, text=True).strip()


def require_current_sources(root):
    # A moved source line can silently attach an old observation to a different requirement.
    changed = git(root, "diff", "--name-only", REFERENCE, "--", *SOURCES)
    if changed:
        raise ValueError(f"Сначала сверить изменившиеся требования и обновить ссылки:\n{changed}")
    if git(root, "status", "--porcelain", "--untracked-files=normal"):
        raise ValueError("Нужна чистая рабочая копия кандидата")


def rows():
    ids = set()
    index = QA / "b572b90/coverage.md"
    for line in index.read_text(encoding="utf-8").splitlines():
        if not line.startswith("| ["):
            continue
        reference, case, method, expected, *_ = (cell.strip() for cell in line[1:].split("|"))
        match = re.fullmatch(r"\[([^]]+)\]\(([^)]+)#L(\d+)\)", reference)
        if not match:
            raise ValueError(f"Некорректная ссылка {reference}")
        key, path, number = match.groups()
        if key in ids:
            raise ValueError(f"Повтор требования {key}")
        ids.add(key)
        source = (index.parent / path).resolve()
        source_line = source.read_text(encoding="utf-8").splitlines()[int(number) - 1]
        if key.startswith("GP"):
            # Keep the technical markers and the human observation from the current sheet.
            fields = source_line.split("|")
            bounds = [int(n) for n in fields[1].split("–")]
            if not bounds[0] <= int(key[2:]) <= bounds[-1]:
                raise ValueError(f"Неверный номер проверки {key}")
            expected = " · ".join(field.strip() for field in fields[2:4])
        else:
            if key != f"{source.name[:2]}.{number}" or not source_line.strip():
                raise ValueError(f"Неверная ссылка {key}")
        folder = ROUTES[case[0]]
        yield f"| {reference} | [{case}](../{folder}/Final.md) | {method} | {expected} | не проверено | — | — |"
    required = {f"GP{i:02d}" for i in range(1, 39)}
    if {key for key in ids if key.startswith("GP")} != required:
        raise ValueError("Неполный набор GP01–GP38")
    if not all(any(key.startswith(sheet[:2] + ".") for key in ids) for sheet in SHEETS):
        raise ValueError("Пропущен лист требований")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path("."), help="Чистая копия кандидата 06")
    parser.add_argument("--jar", type=Path, required=True, help="Путь к JAR относительно --root")
    parser.add_argument("--identity", required=True, help="Содержимое lastbahmut-build.txt из JAR")
    args = parser.parse_args()
    require_current_sources(args.root)
    if args.root.resolve() != ROOT:
        require_current_sources(ROOT)
    if not re.fullmatch("[0-9a-f]{64}", args.identity):
        parser.error("Нужен полный BuildIdentity")
    with ZipFile(args.root / args.jar) as archive:
        identity = archive.read("lastbahmut-build.txt").decode("ascii")
    if identity != args.identity:
        parser.error("BuildIdentity JAR отличается от переданного 06")
    head = git(args.root, "rev-parse", "HEAD")
    directory = QA / args.identity
    target = directory / "coverage.md"
    if target.exists():
        raise ValueError(f"Матрица уже существует: {target}")
    body = [
        f"# {head} · {args.identity}", "",
        "Все строки открыты до проверки на этом кандидате. Метод в таблице плановый.",
        "В доказательстве указывать фактический метод, профиль, зерно и ссылку на эпизод.",
        "Для открытых пунктов уточнять причину. Порядок работы — [приёмка](../final.md).", "",
        "| ID | Сценарий | Исполнитель и метод | Ожидание | Статус | Доказательство | Дефект |",
        "|---|---|---|---|---|---|---|",
        *rows(), "",
    ]
    directory.mkdir(exist_ok=True)
    with target.open("x", encoding="utf-8") as output:
        output.write("\n".join(body))
    print(target)


if __name__ == "__main__":
    main()
