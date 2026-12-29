#!/usr/bin/env bash
# Costruisce l'apk con i soli attrezzi dell'SDK di Android, senza Gradle: niente da scaricare oltre all'SDK.
# Uso: bash costruisci.sh <numero versione> <nome versione> <file delle chiavi di firma> [v]
# Serve: ANDROID_HOME con platforms;android-35 e build-tools;35.0.0, Java 17. Risultato: fuori/smart-ai-telefono.apk
# Con "v" (23/12/2026) l'app per l'orologio V: stesso codice, pacchetto app.smartai.telefono.v ed etichetta "smart-ai V",
# cosi' si installa accanto all'altra con abbinamento suo. Risultato: fuori/smart-ai-telefono-v.apk
# I blocchi "solo V" del manifesto (notifiche dei promemoria) restano solo nella V, i "solo A" (cuffiette) solo nella A.
set -euo pipefail
NUMERO="$1"; NOME="$2"; CHIAVI="$3"; VARIANTE="${4:-}"
ATTREZZI="$ANDROID_HOME/build-tools/35.0.0"
ANDROID="$ANDROID_HOME/platforms/android-35/android.jar"

case "$VARIANTE" in
  "") SUFFISSO="" ;;
  v) SUFFISSO="-v" ;;
  *) echo "variante sconosciuta: $VARIANTE" >&2; exit 2 ;;
esac
L="fuori/lavoro$SUFFISSO"
APK="fuori/smart-ai-telefono$SUFFISSO.apk"
rm -rf "$L" "$APK"
mkdir -p "$L/classi"

MANIFESTO="$L/AndroidManifest.xml"
if [ "$VARIANTE" != v ]; then
  # L'app A non ha i blocchi "solo V" (notifiche dei promemoria della V).
  sed -e '/solo V: inizio/,/solo V: fine/d' AndroidManifest.xml > "$MANIFESTO"
  if grep -q 'Promemoria\|EXACT_ALARM' "$MANIFESTO"; then echo "manifesto A con parti della V" >&2; exit 1; fi
  grep -q 'telefono.Cuffietta' "$MANIFESTO"
else
  # La V non ha i blocchi "solo A" (voce dalle cuffiette, 29/12/2026).
  sed -e '/solo A: inizio/,/solo A: fine/d' \
      -e 's/package="app\.smartai\.telefono"/package="app.smartai.telefono.v"/' \
      -e 's/android:label="smart-ai telefono"/android:label="smart-ai V"/' AndroidManifest.xml > "$MANIFESTO"
  grep -q 'package="app.smartai.telefono.v"' "$MANIFESTO"
  grep -q 'android:label="smart-ai V"' "$MANIFESTO"
  grep -q 'telefono.Promemoria' "$MANIFESTO"
  if grep -q 'Cuffietta\|RECORD_AUDIO' "$MANIFESTO"; then echo "manifesto V con parti della A" >&2; exit 1; fi
fi

# 1. Manifesto (nessuna risorsa: la schermata e' fatta nel codice, l'icona e' di Android).
"$ATTREZZI/aapt2" link -o "$L/base.apk" -I "$ANDROID" --manifest "$MANIFESTO" \
  --min-sdk-version 26 --target-sdk-version 35 --version-code "$NUMERO" --version-name "$NOME"

# 2. Codice Java, poi in formato Android (dex).
javac -source 8 -target 8 -bootclasspath "$ANDROID" -encoding UTF-8 -Xlint:-options -d "$L/classi" \
  $(find src -name '*.java')
"$ATTREZZI/d8" --release --min-api 26 --lib "$ANDROID" --output "$L" $(find "$L/classi" -name '*.class')

# 3. Insieme, allineato e firmato.
(cd "$L" && zip -q base.apk classes.dex)
"$ATTREZZI/zipalign" -p -f 4 "$L/base.apk" "$L/allineato.apk"
"$ATTREZZI/apksigner" sign --ks "$CHIAVI" --ks-pass pass:android --out "$APK" "$L/allineato.apk"
"$ATTREZZI/apksigner" verify --print-certs "$APK"
"$ATTREZZI/aapt2" dump badging "$APK" > "$L/badging.txt"
head -n 3 "$L/badging.txt"
ls -l "$APK"
