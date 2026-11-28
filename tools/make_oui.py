"""Builds app/src/main/assets/oui.tsv from the npm package "oui-data" (IEEE MA-L registry).

Usage: python3 tools/make_oui.py path/to/oui-data/index.json
Output: one "AABBCC<TAB>Organisation" line per entry, sorted. Stored uncompressed on purpose:
AGP silently un-gzips .gz assets when packaging, and the APK zip compresses it anyway.
"""
import json
import sys

src = sys.argv[1]
with open(src, encoding="utf-8") as f:
    data = json.load(f)
lines = []
for oui, text in data.items():
    if len(oui) != 6:
        continue
    name = text.split("\n", 1)[0].strip().replace("\t", " ")
    if name:
        lines.append(f"{oui.upper()}\t{name}")
lines.sort()
payload = ("\n".join(lines) + "\n").encode("utf-8")
with open("app/src/main/assets/oui.tsv", "wb") as out:
    out.write(payload)
print(f"{len(lines)} entries, {len(payload)} bytes raw")
