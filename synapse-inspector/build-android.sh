#!/usr/bin/env bash
set -euo pipefail
umask 077
ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK_JAR="$HOME/android-sdk/platforms/android-35/android.jar"
if [[ -n "${ANDROID_JAR_OVERRIDE:-}" ]]; then SDK_JAR="$ANDROID_JAR_OVERRIDE"; fi
BUILD="$ROOT/native-build"
SIGNING="$ROOT/native-build/signing"
for tool in python javac java jar keytool aapt2 d8 apksigner; do
  if ! command -v "$tool" >/dev/null; then
    echo "Falta $tool. Ejecuta: pkg install openjdk-17 aapt2 d8 apksigner" >&2
    exit 1
  fi
done
if [[ ! -f "$SDK_JAR" ]]; then
  echo "Falta android.jar de API 35. Sigue android/README.md." >&2
  exit 1
fi
mkdir -p "$BUILD" "$SIGNING"
WORK="$(mktemp -d "$BUILD/work.XXXXXX")"
trap 'rm -rf -- "$WORK"' EXIT
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/generated"
SRC="$ROOT/app/src/main"
echo "[1/6] Manifest"
python - "$SRC/AndroidManifest.xml" "$WORK/AndroidManifest.xml" <<'PY'
import sys, xml.etree.ElementTree as ET
ET.register_namespace("android","http://schemas.android.com/apk/res/android")
tree=ET.parse(sys.argv[1])
tree.getroot().set("package","cl.local.synapse")
tree.write(sys.argv[2],encoding="utf-8",xml_declaration=True)
PY
echo "[2/6] AAPT2"
aapt2 compile --dir "$SRC/res" -o "$WORK/resources.zip"
aapt2 link --java "$WORK/generated" -o "$WORK/base.apk" -I "$SDK_JAR" --manifest "$WORK/AndroidManifest.xml" --min-sdk-version 26 --target-sdk-version 35 --version-code 20 --version-name 1.2.0 "$WORK/resources.zip"
echo "[3/6] Java"
find "$SRC/java" "$WORK/generated" -name '*.java' > "$WORK/sources.txt"
javac --release 17 -encoding UTF-8 -classpath "$SDK_JAR" -d "$WORK/classes" @"$WORK/sources.txt"
echo "[4/6] DEX"
(cd "$WORK/classes" && jar cf "$WORK/classes.jar" .)
d8 --min-api 26 --lib "$SDK_JAR" --output "$WORK/dex" "$WORK/classes.jar"
echo "[5/6] APK"
python - "$WORK/base.apk" "$WORK/dex" "$WORK/unsigned.apk" <<'PY'
import sys,zipfile,struct
from pathlib import Path
base,dex,out=sys.argv[1:]
with zipfile.ZipFile(base) as src,zipfile.ZipFile(out,'w') as dst:
    for entry in src.infolist():
        if entry.is_dir():
            continue
        info=zipfile.ZipInfo(entry.filename)
        info.compress_type=entry.compress_type
        if entry.filename=='resources.arsc':
            info.compress_type=zipfile.ZIP_STORED
        if info.compress_type==zipfile.ZIP_STORED:
            offset=dst.fp.tell()+30+len(info.filename.encode('utf-8'))
            if offset%4:
                pad=(-(offset+4))%4
                info.extra=struct.pack('<HH',0xffff,pad)+b'\0'*pad
        dst.writestr(info,src.read(entry))
    for path in sorted(Path(dex).glob('classes*.dex')):
        dst.write(path,path.name,compress_type=zipfile.ZIP_DEFLATED)
with zipfile.ZipFile(out) as z,open(out,'rb') as raw:
    assert 'classes.dex' in z.namelist()
    for info in z.infolist():
        if info.compress_type==zipfile.ZIP_STORED:
            raw.seek(info.header_offset+26)
            name,extra=struct.unpack('<HH',raw.read(4))
            assert (info.header_offset+30+name+extra)%4==0,info.filename
PY
echo "[6/6] Firma"
KEY="$SIGNING/debug.p12"
if [[ ! -f "$KEY" ]]; then
  keytool -genkeypair -keystore "$KEY" -storetype PKCS12 -storepass android -keypass android -alias synapse-debug -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Synapse Inspector Debug,O=Local Development,C=CL'
  chmod 600 "$KEY"
fi
apksigner sign --ks "$KEY" --ks-key-alias synapse-debug --ks-pass pass:android --key-pass pass:android --out "$WORK/Synapse-Inspector.apk" "$WORK/unsigned.apk"
apksigner verify --verbose "$WORK/Synapse-Inspector.apk"
mv "$WORK/Synapse-Inspector.apk" "$BUILD/Synapse-Inspector.apk"
echo "APK: $BUILD/Synapse-Inspector.apk"
