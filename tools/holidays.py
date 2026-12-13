"""Bundle Sri Lankan holidays into the launcher at build time.

Downloads the yearly calendar files from github.com/Dilshan-H/srilanka-holidays
(last year, this year and next year) and writes a small JSON list the launcher
reads:  [{"date": "2026-05-01", "name": "Vesak Full Moon Poya Day"}, ...]

Missing years are skipped; the build never fails because of this step.
Usage: python3 tools/holidays.py app/src/main/assets/holidays.json
"""
import datetime
import json
import os
import sys
import urllib.request

SOURCE = "https://raw.githubusercontent.com/Dilshan-H/srilanka-holidays/main/ics/{year}.ics"


def parse_ics(text):
    out = []
    date = name = None
    for raw in text.splitlines():
        line = raw.strip()
        if line == "BEGIN:VEVENT":
            date = name = None
        elif line.startswith("DTSTART"):
            value = line.split(":", 1)[1][:8]
            if value.isdigit():
                date = f"{value[0:4]}-{value[4:6]}-{value[6:8]}"
        elif line.startswith("SUMMARY"):
            name = line.split(":", 1)[1].replace("\\,", ",").strip()
        elif line == "END:VEVENT" and date and name:
            out.append({"date": date, "name": name})
    return out


def main(path):
    this_year = datetime.date.today().year
    holidays = []
    for year in (this_year - 1, this_year, this_year + 1, this_year + 2):
        try:
            with urllib.request.urlopen(SOURCE.format(year=year), timeout=20) as r:
                found = parse_ics(r.read().decode("utf-8", "replace"))
            print(f"{year}: {len(found)} holidays")
            holidays.extend(found)
        except Exception as e:  # missing year or no network: skip it
            print(f"{year}: skipped ({e})")
    seen = set()
    unique = []
    for h in sorted(holidays, key=lambda h: h["date"]):
        key = (h["date"], h["name"])
        if key not in seen:
            seen.add(key)
            unique.append(h)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(unique, f, ensure_ascii=False)
    print(f"wrote {len(unique)} holidays to {path}")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "holidays.json")
