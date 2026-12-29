# smart-AI smartwatch A e V, smart-AI cuffiette

App Android che fa da ponte Bluetooth fra l'orologio smart-ai e la rete: l'orologio manda le sue buste (già cifrate) al telefono, il telefono le porta al ponte su HTTPS e gli rimanda la risposta. L'orologio tiene spenta la wifi e consuma meno; se il telefono non c'è, usa la sua wifi.

- Protocollo: `PROTOCOLLO.md` del firmware (servizio Bluetooth `f590f63f-97b2-4f39-b134-797226477057`).
- Abbinamento: al primo collegamento, senza codice; se Android chiede conferma si tocca Associa.
- Il telefono vede l'indirizzo del ponte e il gettone, non il contenuto delle buste.

## Installazione

Dalla release più recente scaricare `smart-ai-smartwatch-a.apk` (app **smart-AI smartwatch A**, pacchetto `app.smartai.telefono`), aprirlo e consentire l'installazione. Nell'app: **Avvia**, consentire i permessi, toccare Associa se Android lo chiede (nessun codice), poi **Batteria senza limiti**.

## App V

Per l'orologio V c'è un'app a parte, **smart-AI smartwatch V** (`smart-ai-smartwatch-v.apk`, pacchetto `app.smartai.telefono.v`): stesso codice, si installa accanto all'altra, cerca solo "smart-ai orologio V" e ha abbinamento e impostazioni suoi. In più ha i tasti **Vido** (https://esperto.gaespis.it/) e **To do** (lista della V servita dal PC: spesa e promemoria con giorno e ora, anche a voce).

## App cuffiette

**smart-AI cuffiette** (`smart-ai-cuffiette.apk`, pacchetto `app.smartai.cuffiette`, codice in `cuffiette/`): solo la voce dalle cuffiette Bluetooth, niente orologio. Pressione lunga (gesto assistente) per registrare e mandare a smart-AI; con la Modalità comandi accesa anche i tasti multimediali, con azioni scelte nell'app.

## Costruzione

`.github/workflows/app.yml` a ogni push su `main`: `costruisci.sh` con i soli attrezzi dell'SDK di Android (senza Gradle), tre volte (A, `v`, `c`), stessa chiave; release `app-<commit>` con i tre apk e le loro sha256, più le copie coi nomi vecchi `smart-ai-telefono.apk` e `smart-ai-telefono-v.apk` per il tasto Aggiorna delle app già installate.
