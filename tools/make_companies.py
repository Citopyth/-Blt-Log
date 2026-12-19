"""Builds ios/BltCore/Sources/BltCore/Resources/companies.tsv from the PyPI package
"bluetooth-numbers" (MIT, data from the Bluetooth SIG assigned numbers).

Usage: python3 -I tools/make_companies.py path/to/bluetooth_numbers/_companies.py
The module is parsed as text with a regex, never imported or executed.
Output: "XXXX<TAB>Company" per line (16-bit company identifier, uppercase hex), sorted.
"""
import re
import sys

text = open(sys.argv[1], encoding="utf-8").read()
pairs = re.findall(r'^\s*0x([0-9A-Fa-f]{4}):\s*"((?:[^"\\]|\\.)*)",?\s*$', text, re.MULTILINE)
lines = sorted({f"{k.upper()}\t{v.replace(chr(92) + chr(34), chr(34)).strip()}" for k, v in pairs if v.strip()})
with open("ios/BltCore/Sources/BltCore/Resources/companies.tsv", "w", encoding="utf-8") as out:
    out.write("\n".join(lines) + "\n")
print(f"{len(lines)} companies")
