"""Fails when the code in an APK contains or mentions Google Play services, Cast or Firebase.

Give it a debug build, because R8 renames classes: python3 .github/check_foss_apk.py app/build/outputs/apk/foss/debug/app-foss-debug.apk
"""
import re
import sys
import zipfile

REFUSED = rb"L((?:com/google/android/(?:gms|play|datatransport)|com/google/firebase|androidx/media3/cast)/[\w/$]+);"

with zipfile.ZipFile(sys.argv[1]) as apk:
    code = [apk.read(name) for name in apk.namelist() if name.endswith(".dex")]


def types(pattern):
    return sorted({match.decode() for dex in code for match in re.findall(pattern, dex)})


if len(types(rb"L(com/wittrplayer/app/[\w/$]+);")) < 100:
    sys.exit("The app's own classes were not found, so this check does not work on this file")
refused = types(REFUSED)
if refused:
    sys.exit("\n".join(refused[:20]) + f"\n{len(refused)} classes that do not belong in the foss build")
print("Nothing of Google Play services, Cast or Firebase in this APK")
