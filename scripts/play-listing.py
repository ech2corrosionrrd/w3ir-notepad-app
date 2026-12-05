"""Google Play listing: length check and fastlane metadata export.

Reads docs/play-store/listing-<version>-all-languages.md (sections "## <locale>" with
**Title:**, **Short:** and two ```text blocks: full description, then "What's new").

  python scripts/play-listing.py            # check Play limits only
  python scripts/play-listing.py --write    # + write fastlane/metadata/android/<locale>/

Exit code 1 if any text is over its limit or a section is malformed.
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
DOCS = ROOT / "docs" / "play-store"
LIMITS = {"title": 30, "short": 80, "full": 4000, "whats_new": 500}


def latest_listing() -> pathlib.Path:
    files = sorted(DOCS.glob("listing-*-all-languages.md"),
                   key=lambda p: [int(x) for x in re.findall(r"\d+", p.name)])
    if not files:
        sys.exit("no docs/play-store/listing-*-all-languages.md")
    return files[-1]


def version_code() -> str:
    gradle = (ROOT / "app" / "build.gradle.kts").read_text(encoding="utf-8")
    return re.search(r"versionCode\s*=\s*(\d+)", gradle).group(1)


def parse(path: pathlib.Path) -> dict:
    text = path.read_text(encoding="utf-8")
    out = {}
    for section in re.split(r"\n## ", text)[1:]:
        locale = section.split("\n", 1)[0].strip()
        title = re.search(r"^\*\*Title:\*\* (.+)$", section, re.M)
        short = re.search(r"^\*\*Short:\*\* (.+)$", section, re.M)
        blocks = re.findall(r"```text\n(.*?)\n```", section, re.S)
        if not (title and short and len(blocks) == 2):
            print(f"{locale}: malformed section (need Title, Short and 2 text blocks)")
            out[locale] = None
            continue
        out[locale] = {"title": title.group(1).strip(), "short": short.group(1).strip(),
                       "full": blocks[0], "whats_new": blocks[1]}
    return out


def main() -> int:
    path = latest_listing()
    listing = parse(path)
    ok = True
    print(path.relative_to(ROOT))
    for locale, fields in listing.items():
        if fields is None:
            ok = False
            continue
        report = []
        for key, limit in LIMITS.items():
            n = len(fields[key])
            over = n > limit
            ok &= not over
            report.append(f"{key}={n}/{limit}{' <-- OVER' if over else ''}")
        print(f"  {locale:6} " + "  ".join(report))

    if "--write" in sys.argv:
        if not ok:
            print("not writing fastlane metadata: fix the errors first")
            return 1
        code = version_code()
        for locale, f in listing.items():
            d = ROOT / "fastlane" / "metadata" / "android" / locale
            (d / "changelogs").mkdir(parents=True, exist_ok=True)
            for name, value in [("title.txt", f["title"]), ("short_description.txt", f["short"]),
                                ("full_description.txt", f["full"]),
                                (f"changelogs/{code}.txt", f["whats_new"])]:
                (d / name).write_text(value + "\n", encoding="utf-8", newline="\n")
        print(f"fastlane metadata written ({len(listing)} locales, changelog {code}.txt)")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
