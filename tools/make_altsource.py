"""Writes the SideStore/AltStore source (source.json) for the iPhone app.

Format: https://faq.altstore.io/developers/make-a-source (AltStore Classic, which
SideStore uses). Every value that SideStore checks against the .ipa (bundle id,
version, build, usage descriptions, entitlements) is read from the built app,
so source and app can never disagree.

Usage: python3 -I tools/make_altsource.py <BltLogger.app> <ipa file> <download url> <out.json>
"""
import datetime
import json
import os
import plistlib
import subprocess
import sys

app, ipa, download_url, out = sys.argv[1:5]
info = plistlib.load(open(os.path.join(app, "Info.plist"), "rb"))

# Entitlements embedded in the binary (none for an unsigned CI build); the two
# always-present ones must not be listed according to the docs.
entitlements = []
try:
    raw = subprocess.run(["codesign", "-d", "--entitlements", ":-", app],
                         capture_output=True, check=True).stdout
    if raw.strip():
        entitlements = sorted(k for k in plistlib.loads(raw)
                              if k not in ("application-identifier", "com.apple.developer.team-identifier"))
except (OSError, subprocess.CalledProcessError, plistlib.InvalidFileException):
    pass

privacy = {k: v for k, v in info.items() if k.startswith("NS") and k.endswith("UsageDescription")}
icon = "https://raw.githubusercontent.com/Citopyth/-Blt-Log/main/ios/BltLogger/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png"
description = ("Bluetooth-Falle und Radar: Dein iPhone gibt sich als verwundbares Gerät aus und protokolliert, "
               "wer es ausliest oder Daten sendet. Dazu ein BLE-Radar mit Heiß/Kalt-Suche und ein Logbuch. "
               "Alles bleibt auf dem iPhone.")

source = {
    "name": "Blt-Logger",
    "subtitle": "Bluetooth-Falle, Radar und Logbuch",
    "description": description,
    "iconURL": icon,
    "website": "https://github.com/Citopyth/-Blt-Log",
    "tintColor": "#38BDF8",
    "apps": [{
        "name": info.get("CFBundleDisplayName", "Blt-Logger"),
        "bundleIdentifier": info["CFBundleIdentifier"],
        "developerName": "Citopyth",
        "subtitle": "Wer schnüffelt per Bluetooth an deinem iPhone?",
        "localizedDescription": description,
        "iconURL": icon,
        "tintColor": "#38BDF8",
        "category": "utilities",
        "versions": [{
            "version": info["CFBundleShortVersionString"],
            "buildVersion": info["CFBundleVersion"],
            "date": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
            "localizedDescription": f"Build {info['CFBundleVersion']}",
            "downloadURL": download_url,
            "size": os.path.getsize(ipa),
            "minOSVersion": info.get("MinimumOSVersion", "16.0"),
        }],
        "appPermissions": {"entitlements": entitlements, "privacy": privacy},
    }],
    "news": [],
}
with open(out, "w", encoding="utf-8") as f:
    json.dump(source, f, ensure_ascii=False, indent=2)
print(json.dumps(source["apps"][0]["versions"][0], ensure_ascii=False), "| entitlements:", entitlements, "| privacy:", list(privacy))
