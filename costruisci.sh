#!/usr/bin/env bash
# Costruisce un apk con i soli attrezzi dell'SDK di Android, senza Gradle: niente da scaricare oltre all'SDK.
# Uso: bash costruisci.sh <numero versione> <nome versione> <file delle chiavi di firma> [v|c]
# Serve: ANDROID_HOME con platforms;android-35 e build-tools;35.0.0, Java 17.
# Tre app (29/12/2026), stessa chiave, si installano insieme:
#   (niente) "smart-AI smartwatch A", pacchetto app.smartai.telefono, codice in src/  -> fuori/smart-ai-smartwatch-a.apk
#   v        "smart-AI smartwatch V", pacchetto app.smartai.telefono.v, stesso codice -> fuori/smart-ai-smartwatch-v.apk
#   c        "smart-AI cuffiette", pacchetto app.smartai.cuffiette, codice e manifesto suoi in cuffiette/
#            (solo voce dalle cuffiette: niente orologio ne' ponte)                    -> fuori/smart-ai-cuffiette.apk
# I blocchi "solo V" del manifesto (notifiche dei promemoria) restano solo nella V.
set -euo pipefail
NUMERO="$1"; NOME="$2"; CHIAVI="$3"; VARIANTE="${4:-}"
ATTREZZI="$ANDROID_HOME/build-tools/35.0.0"
ANDROID="$ANDROID_HOME/platforms/android-35/android.jar"

case "$VARIANTE" in
  "") NOME_APK="smart-ai-smartwatch-a"; SORGENTI="src" ;;
  v) NOME_APK="smart-ai-smartwatch-v"; SORGENTI="src" ;;
  c) NOME_APK="smart-ai-cuffiette"; SORGENTI="cuffiette/src" ;;
  *) echo "variante sconosciuta: $VARIANTE" >&2; exit 2 ;;
esac
L="fuori/lavoro-$NOME_APK"
APK="fuori/$NOME_APK.apk"
rm -rf "$L" "$APK"
mkdir -p "$L/classi"

MANIFESTO="$L/AndroidManifest.xml"
case "$VARIANTE" in
  "")
    # L'app A non ha i blocchi "solo V" (notifiche dei promemoria della V).
    sed -e '/solo V: inizio/,/solo V: fine/d' AndroidManifest.xml > "$MANIFESTO"
    grep -q 'package="app.smartai.telefono"' "$MANIFESTO"
    grep -q 'android:label="smart-AI smartwatch A"' "$MANIFESTO"
    if grep -q 'Promemoria\|EXACT_ALARM' "$MANIFESTO"; then echo "manifesto A con parti della V" >&2; exit 1; fi
    ;;
  v)
    sed -e 's/package="app\.smartai\.telefono"/package="app.smartai.telefono.v"/' \
        -e 's/android:label="smart-AI smartwatch A"/android:label="smart-AI smartwatch V"/' AndroidManifest.xml > "$MANIFESTO"
    grep -q 'package="app.smartai.telefono.v"' "$MANIFESTO"
    grep -q 'android:label="smart-AI smartwatch V"' "$MANIFESTO"
    grep -q 'telefono.Promemoria' "$MANIFESTO"
    ;;
  c)
    cp cuffiette/AndroidManifest.xml "$MANIFESTO"
    grep -q 'package="app.smartai.cuffiette"' "$MANIFESTO"
    grep -q 'android:label="smart-AI cuffiette"' "$MANIFESTO"
    grep -q 'cuffiette.Registra' "$MANIFESTO"
    grep -q 'cuffiette.Ascolto' "$MANIFESTO"
    grep -q 'cuffiette.Tasti' "$MANIFESTO"
    # Niente orologio: ne' ricerca e collegamento Bluetooth del ponte, ne' il suo servizio, ne' classi dell'app A.
    if grep -q 'BLUETOOTH_SCAN\|BLUETOOTH_CONNECT\|connectedDevice\|bluetooth_le\|telefono\.' "$MANIFESTO"; then
      echo "manifesto cuffiette con parti dell'orologio" >&2; exit 1
    fi
    ;;
esac
# Le app dell'orologio non hanno piu' la voce dalle cuffiette (29/12/2026: e' passata nell'app cuffiette).
if [ "$VARIANTE" != c ] && grep -q 'Cuffietta\|RECORD_AUDIO\|VOICE_COMMAND' "$MANIFESTO"; then
  echo "manifesto dell'orologio con parti delle cuffiette" >&2; exit 1
fi

# 1. Manifesto (risorse XML solo per la variante c: configurazione del servizio di accessibilita' Tasti).
RISORSE=()
if [ "$VARIANTE" = c ] && [ -d cuffiette/res ]; then
  "$ATTREZZI/aapt2" compile --dir cuffiette/res -o "$L/res.zip"
  RISORSE=("$L/res.zip")
fi
"$ATTREZZI/aapt2" link -o "$L/base.apk" -I "$ANDROID" --manifest "$MANIFESTO" \
  --min-sdk-version 26 --target-sdk-version 35 --version-code "$NUMERO" --version-name "$NOME" \
  "${RISORSE[@]}"

# 2. Codice Java, poi in formato Android (dex).
javac -source 8 -target 8 -bootclasspath "$ANDROID" -encoding UTF-8 -Xlint:-options -d "$L/classi" \
  $(find "$SORGENTI" -name '*.java')
"$ATTREZZI/d8" --release --min-api 26 --lib "$ANDROID" --output "$L" $(find "$L/classi" -name '*.class')

# 3. Insieme, allineato e firmato.
(cd "$L" && zip -q base.apk classes.dex)
"$ATTREZZI/zipalign" -p -f 4 "$L/base.apk" "$L/allineato.apk"
"$ATTREZZI/apksigner" sign --ks "$CHIAVI" --ks-pass pass:android --out "$APK" "$L/allineato.apk"
"$ATTREZZI/apksigner" verify --print-certs "$APK"
"$ATTREZZI/aapt2" dump badging "$APK" > "$L/badging.txt"
head -n 3 "$L/badging.txt"
ls -l "$APK"
