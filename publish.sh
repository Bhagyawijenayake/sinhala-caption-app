#!/bin/sh
# Builds the release APK and writes download/latest.json, which installed apps read to find updates.
# Usage: ./publish.sh "What is new in this version"   Raise versionCode in app/build.gradle.kts first.
set -e
[ -f keystore.properties ] || { echo "keystore.properties is missing: updates must be signed with the same key." >&2; exit 1; }
./gradlew -q :core:test :app:assembleRelease
cp app/build/outputs/apk/release/app-release.apk download/sinhala-captions.apk
python3 - "$1" <<'P'
import hashlib, json, sys
meta = json.load(open("app/build/outputs/apk/release/output-metadata.json"))["elements"][0]
old = json.load(open("download/latest.json"))["versionCode"] if __import__("os").path.exists("download/latest.json") else 1
assert meta["versionCode"] > old, "Raise versionCode in app/build.gradle.kts first"
apk = open("download/sinhala-captions.apk", "rb").read()
json.dump({"versionCode": meta["versionCode"], "versionName": meta["versionName"], "notes": sys.argv[1],
           "apk": f"sinhala-captions.apk?v={meta['versionCode']}", "sha256": hashlib.sha256(apk).hexdigest()},
          open("download/latest.json", "w"), indent=2, ensure_ascii=False)
print("Ready to commit: version", meta["versionName"])
P
