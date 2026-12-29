#!/bin/sh
# Builds the widget app (also an LSPosed module). No Gradle: JDK 17+, aapt2, d8, zipalign, apksigner.
#   ANDROID_JAR  platform android.jar for javac/d8 (API 34+)
#   AAPT_JAR     android.jar for aapt2 linking (Debian's aapt2 cannot parse the API 36 one, 37 works)
#   D8_JAR       d8.jar from build-tools
#   KEYSTORE     signing key (generated on first build); keep it, updates must use the same key
set -eu
cd "$(dirname "$0")"
ANDROID_JAR=${ANDROID_JAR:-/opt/android-sdk/android-36/android.jar}
AAPT_JAR=${AAPT_JAR:-/opt/android-sdk/platforms/android-37.0/android.jar}
D8_JAR=${D8_JAR:-/opt/android-sdk/android-16/lib/d8.jar}
KEYSTORE=${KEYSTORE:-$HOME/.android/glance.jks}
OUT=build
rm -rf "$OUT"; mkdir -p "$OUT/stubs" "$OUT/classes" "$OUT/dex" "$OUT/gen"
if [ ! -f "$KEYSTORE" ]; then
    mkdir -p "$(dirname "$KEYSTORE")"
    keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android -alias key \
        -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Trydent Glance" >/dev/null 2>&1
fi
# The clock in 22 widths, then 6 with more letter spacing: a widget cannot change font settings at run time, but it can
# pick a layout.
mkdir -p "$OUT/res/layout"
i=0
while [ $i -le 27 ]; do
    if [ $i -le 21 ]; then w=$((88 + 3 * i)); g=-0.02; else w=151; g=0.$(printf %02d $((3 * (i - 21)))); fi
    for d in "" _dark; do
        [ -n "$d" ] && st=TxtDark || st=Txt
        sed "s/STYLE/$st/; s/WDTH/$w/; s/GAP/$g/" app/clock.xml.in > "$OUT/res/layout/w_clock_$i$d.xml"
    done
    i=$((i + 1))
done
# For Motorola's clock digits, which the hook puts on: they have one width.
sed "s/STYLE/Txt/" app/clock_moto.xml.in > "$OUT/res/layout/w_clock_moto.xml"
sed "s/STYLE/TxtDark/" app/clock_moto.xml.in > "$OUT/res/layout/w_clock_moto_dark.xml"
aapt2 compile --dir app/res -o "$OUT/app-res.zip"
aapt2 compile --dir "$OUT/res" -o "$OUT/clock-res.zip"
aapt2 link -A app/assets -0 ttf -I "$AAPT_JAR" --manifest app/AndroidManifest.xml --java "$OUT/gen" -o "$OUT/app.apk" "$OUT/app-res.zip" "$OUT/clock-res.zip"
javac -nowarn --release 17 -cp "$ANDROID_JAR" -d "$OUT/stubs" $(find app/stubs app/libxposed-api -name '*.java')
javac -Xlint:-options --release 17 -cp "$ANDROID_JAR:$OUT/stubs" -d "$OUT/classes" \
    $(find app/src "$OUT/gen" -name '*.java')
java -cp "$D8_JAR" com.android.tools.r8.D8 --release --min-api 34 --lib "$ANDROID_JAR" --classpath "$OUT/stubs" \
    --output "$OUT/dex" $(find "$OUT/classes" -name '*.class')
(cd "$OUT/dex" && zip -q ../app.apk classes.dex)
(cd app/meta && zip -qr ../../"$OUT"/app.apk META-INF)
zipalign -f -p 4 "$OUT/app.apk" "$OUT/aligned.apk"
apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --ks-key-alias key --v4-signing-enabled false \
    --out "$OUT/Glance.apk" "$OUT/aligned.apk"
echo "Built $OUT/Glance.apk"
