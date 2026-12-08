#!/usr/bin/env bash
# Costruisce l'apk con i soli attrezzi dell'SDK di Android, senza Gradle: niente da scaricare oltre all'SDK.
# Uso: bash costruisci.sh <numero versione> <nome versione> <file delle chiavi di firma>
# Serve: ANDROID_HOME con platforms;android-35 e build-tools;35.0.0, Java 17. Risultato: fuori/smart-ai-telefono.apk
set -euo pipefail
NUMERO="$1"; NOME="$2"; CHIAVI="$3"
ATTREZZI="$ANDROID_HOME/build-tools/35.0.0"
ANDROID="$ANDROID_HOME/platforms/android-35/android.jar"

rm -rf fuori
mkdir -p fuori/classi

# 1. Manifesto (nessuna risorsa: la schermata e' fatta nel codice, l'icona e' di Android).
"$ATTREZZI/aapt2" link -o fuori/base.apk -I "$ANDROID" --manifest AndroidManifest.xml \
  --min-sdk-version 26 --target-sdk-version 35 --version-code "$NUMERO" --version-name "$NOME"

# 2. Codice Java, poi in formato Android (dex).
javac -source 8 -target 8 -bootclasspath "$ANDROID" -encoding UTF-8 -Xlint:-options -d fuori/classi \
  $(find src -name '*.java')
"$ATTREZZI/d8" --release --min-api 26 --lib "$ANDROID" --output fuori $(find fuori/classi -name '*.class')

# 3. Insieme, allineato e firmato.
(cd fuori && zip -q base.apk classes.dex)
"$ATTREZZI/zipalign" -p -f 4 fuori/base.apk fuori/allineato.apk
"$ATTREZZI/apksigner" sign --ks "$CHIAVI" --ks-pass pass:android --out fuori/smart-ai-telefono.apk fuori/allineato.apk
"$ATTREZZI/apksigner" verify --print-certs fuori/smart-ai-telefono.apk
ls -l fuori/smart-ai-telefono.apk
