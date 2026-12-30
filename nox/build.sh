#!/bin/bash
# Builds Nox.apk with the same plain toolchain as Sumi (no Gradle).
set -e
cd "$(dirname "$0")"
AJ=/usr/lib/android-sdk/platforms/android-23/android.jar
rm -rf build; mkdir -p build/gen build/classes
aapt2 compile --dir res -o build/res.zip
aapt2 link -I $AJ --manifest AndroidManifest.xml -A assets --java build/gen --min-sdk-version 26 --target-sdk-version 35 \
  --version-code ${VC:-1} --version-name ${VN:-1.0} --no-compress-regex '\.(woff2|mp4)$' -o build/base.apk build/res.zip
javac -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath $AJ -d build/classes $(find build/gen src -name '*.java') > build/javac.log 2>&1 || { grep -v "^Picked up" build/javac.log; exit 1; }
dalvik-exchange --dex --min-sdk-version=26 --output=build/classes.dex build/classes 2>&1 | grep -v "^Picked up" || true
cp build/base.apk build/unsigned.apk
(cd build && zip -q -j unsigned.apk classes.dex)
zipalign -f -p 4 build/unsigned.apk build/aligned.apk
[ -f nox.keystore ] || keytool -genkeypair -keystore nox.keystore -storepass noxpass -keypass noxpass -alias nox -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Nox" 2>/dev/null
apksigner sign --ks nox.keystore --ks-pass pass:noxpass --key-pass pass:noxpass --ks-key-alias nox --out build/Nox.apk build/aligned.apk
apksigner verify build/Nox.apk && ls -la build/Nox.apk
