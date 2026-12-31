# Stato

## Tasto Volume su x2 anche a schermo bloccato (31/12/2026)

- **smart-AI cuffiette** (`cuffiette/`): nuovo gesto `Volume su x2` (di serie: Registra e invia a smart-AI; configurabile come gli altri comandi e verificabile col tasto Prova).
- **Schermo acceso e schermata di blocco (consumo zero)**: `Tasti.java` (`AccessibilityService` minimo con `canRetrieveWindowContent="false"`, `res/xml/tasti.xml`, compilato da `costruisci.sh` con `aapt2 compile`). Un clic solo passa subito al sistema (volume normale e pressione prolungata invariati); due clic rapidi entro 450 ms consumano il secondo, riportano il volume al valore di prima e avviano la registrazione (o la chiudono se gia' in corso). Se `Modalita' comandi` e' spenta, apre `Registra` sopra il blocco schermo (`showWhenLocked` + `turnScreenOn`, cosi' Android 14/15 concede il microfono senza servizio continuo); se e' accesa col microfono, registra direttamente in background.
- **Schermo completamente spento (nero)**: `Ascolto.java` (con `Modalita' comandi` accesa) ascolta `VOLUME_CHANGED_ACTION` su `STREAM_MUSIC`, rileva il doppio aumento entro 600 ms, ripristina il volume e avvia la registrazione; debounce condiviso in `Comandi.accettaVolSu2()` contro doppi scatti.
- **Microfono telefono e vibrazione**: `Voce.java` usa `PARTIAL_WAKE_LOCK` (timeout 95 s, rilasciato nel `finally`), evita `MODE_IN_COMMUNICATION` quando non ci sono cuffiette SCO (usa `VOICE_RECOGNITION` con ripiego su `MIC`, bip su `STREAM_MUSIC` e vibrazione breve di inizio/fine). In `Principale.java`: stato del servizio `smart-AI tasto volume`, tasto per aprirlo in Accessibilita' e tasto `Batteria senza limiti`.
- Da provare sul Motorola di Andrea: sblocco "Impostazioni con limitazioni" (se richiesto da Android 13/14/15), attivazione `smart-AI tasto volume`, doppio clic Volume su da schermo bloccato e (con Modalita' comandi accesa) da schermo spento.

## App V sul servizio di Guido (30/12/2026, 9d86cf2)

- Variante.java: Cose da fare apre la pagina del servizio v-guido (rete privata, porta 8460) e i promemoria leggono la lista da li'. Apk nello Scambio del 30/12. Non provata sul telefono di Guido: serve prima Tailscale sul suo telefono (passi in v-guido\STATO.md, 3b).
- Resta: la voce dell'orologio V passa ancora dal ponte e da smart-AI di Andrea, non dal servizio di Guido (che riceve solo testo).

## Tre app: smart-AI smartwatch A, smart-AI smartwatch V, smart-AI cuffiette (29/12/2026)

- **smartwatch A** (`app.smartai.telefono`, `smart-ai-smartwatch-a.apk`) e **smartwatch V** (`app.smartai.telefono.v`, `smart-ai-smartwatch-v.apk`): solo orologio, si installano sopra le vecchie. Tolta dalla A la voce dalle cuffiette (Cuffietta.java, RECORD_AUDIO, riga in Principale). Aggiorna cerca i nomi nuovi; la release porta anche le copie `smart-ai-telefono.apk` e `smart-ai-telefono-v.apk` per le app gia' installate.
- **cuffiette** (`app.smartai.cuffiette`, `smart-ai-cuffiette.apk`, codice e manifesto in `cuffiette/`, variante `c` di `costruisci.sh`): niente orologio ne' ponte. Pressione lunga (VOICE_COMMAND, ASSIST) sempre attiva. Interruttore "Modalita' comandi": servizio in primo piano con MediaSession e silenzio in riproduzione continua per ricevere i tasti multimediali; conta Play/Pausa x1 x2 x3 entro 600 ms; spento, niente acceso. Per ogni segnale un menu: Niente, Registra e invia, Leggi l'ultima risposta, Annulla, Passa il tasto alla musica (preferenze, vale subito). Tasto Prova che mostra il segnale ricevuto.
- Leggi l'ultima risposta: `GET /api/voce` del PC (sola lettura, gia' esistente), prima `risposta` non vuota, sintesi vocale italiana con la musica abbassata.
- Costo: a Modalita' comandi accesa telefono e cuffiette restano in riproduzione (silenzio), consumo simile alla musica, non misurato; Spotify intanto non riceve i tasti. Dopo un riavvio del telefono la modalita' riparte solo aprendo l'app.
- 30/12/2026 (d4c812b): con Spotify acceso Avanti andava a Spotify. Ora la sessione passa da pausa a riproduzione ogni 1,2 secondi (battito in `Ascolto.java`) per tornare in cima ai tasti; fermo durante "Passa il tasto alla musica". Provato da Andrea il 30/12: Spotify vinceva ancora. Seconda prova d0d142d (compilata, apk nello Scambio del 30/12): a ogni battito anche il silenzio si ferma e riparte, perche' Android sceglie l'app il cui audio e' partito per ultimo; da provare. Se non basta: serve il permesso di leggere le notifiche per vedere quando Spotify ci supera.
- Da provare sul telefono (solo scritto, nemmeno compilato in locale): compilazione su GitHub, arrivo dei tasti con Spotify aperto, "Passa il tasto alla musica", registrazione a schermo spento dalla modalita' comandi, prova della pressione lunga con la schermata aperta.

## Voce dalle cuffiette Bluetooth, solo app A (29/12/2026)

- `Cuffietta.java`: pressione lunga sulle cuffiette (VOICE_COMMAND), ASSIST o VOICE_SEARCH_HANDS_FREE; registra dal microfono delle cuffiette (SCO), bip di inizio e fine, stop a pressione successiva, tocco, 2 s di silenzio o 60 s; manda il .wav a `POST https://nitrov16-andr.tail57d9c1.ts.net:8447/api/voce?veloce=1&modo=invia` (rotta della webapp, stesso `voce.ricevi` dell'orologio; accesso dal tailnet, quindi Tailscale acceso sul telefono). Esito in una notifica; la risposta si legge nell'app smart-AI.
- Manifesto: blocchi "solo A" (RECORD_AUDIO, MODIFY_AUDIO_SETTINGS, l'Activity), che `costruisci.sh` toglie per la V.
- Da provare sul telefono (solo compilato da GitHub): prima pressione lunga, scelta "smart-ai telefono" e "Sempre"; microfono delle cuffiette; arrivo del messaggio sul PC.

## La V e' per Guido (Andrea, 25/12/2026, regalo di compleanno)

- Orologio V collegato al telefono e al PC di Guido, dati suoi separati da smart-AI e dagli account di Andrea; il PC di Guido non resta acceso.
- Proposta (in attesa del si' di Andrea): orologio <-> app V sul telefono di Guido (unica app da installare, Bluetooth e Gemini); una sola webapp installabile dal browser sul PC (lista, conversazioni con l'assistente, link alle webapp di Alluminiotech, SoSeBi e Memoria Storica, Scambio file con Andrea), sui servizi online di un account Cloudflare creato con il Google di Guido; dati online, quindi niente PC acceso. Base: `webapp_v` gia' scritta.
- Gemini: l'abbonamento di Guido NON copre la chiave per le app (fatturata a parte, livello gratuito senza carta); fonte https://ai.google.dev/gemini-api/docs/google-ai-plans, verificata il 25/12/2026.
- Andrea (25/12/2026): niente chiave a pagamento separata, solo l'abbonamento di Guido. Proposta: Gemini CLI ufficiale (login Google, abbonamento AI Pro: 1500 richieste al giorno, https://geminicli.com/docs/resources/quota-and-pricing, verificata il 25/12/2026) dentro Termux sul telefono di Guido, chiamata dall'app V; Antigravity non gira su Android. Attende il si' di Andrea (Termux e' un'app in piu').
- Andrea (25/12/2026 17:17): Termux come passo dopo; prima valutare il Nitro come server isolato. Proposta: utente Windows locale "guido" standard (non amministratore; il profilo di Andrea e' gia' chiuso agli altri utenti, verificato con icacls il 25/12/2026), servizio e Gemini CLI col login di Guido nel suo profilo (i due account Gemini in parallelo), CLI senza strumenti, accesso dal telefono con un tunnel Cloudflare sull'account di Guido. Windows 11 Home: niente Sandbox ne' Hyper-V. Da controllare le cartelle leggibili da tutti fuori dai profili e l'unita' G:. Attende il si' (utente nuovo e processo sempre acceso).
- Si' di Andrea (25/12/2026 17:41). Controllo fatto: leggibili da ogni utente C:\AnagraficoPF, C:\CNR, C:\temp, C:\tmp, C:\mnt, C:\temp_docx_extract, C:\OneDriveTemp, C:\inetpub, C:\found.000-002; G: (Google Drive) solo di Andrea. Script pronto `C:\Users\97and\BANCO\guido_nitro\crea_utente_guido.ps1` (utente standard, password digitata da Andrea, divieto esplicito a guido su quelle cartelle, su Public e sul profilo di Andrea; log `log.txt` accanto). Gemini CLI `@google/gemini-cli` 0.73.0 (Google, 08/12/2026) installato col si' di Andrea in `C:\ProgramData\GuidoV\programmi` (versione esatta, file di blocco, senza script d'installazione; si lancia con `node ...\node_modules\@google\gemini-cli\bundle\gemini.js`, risponde 0.73.0); cartella in sola lettura per gli utenti, scrivibile solo da Andrea, amministratori e sistema. Poi: servizio di Guido e tunnel. Da sapere: i servizi del Nitro in ascolto in locale li raggiunge ogni utente, restano protetti solo dal loro accesso.

## Webapp della lista V e sincronizzazione (25/12/2026)

- Cosa c'e': `webapp_v/` (Worker Cloudflare "v-lista" su workers.dev con database D1 "v-lista-db"; istruzioni in `webapp_v/README.md`). Pagina scura in italiano: gruppi Spesa, Con data, Altre, Fatte; aggiungi, spunta, modifica testo giorno ora, togli. Accesso con la password di Andrea (impostata una volta sola dalla pagina, si salva solo l'impronta PBKDF2), cookie HttpOnly Secure SameSite=Strict, 5 tentativi sbagliati poi 15 minuti di attesa. Token del dispositivo creati e revocati dalla pagina, mostrati una volta, salvati solo come hash.
- Sincronizzazione: ogni voce ha `id`, `aggiornato_il` e `tolta` (una voce tolta resta come segno); vince l'ultima modifica. Regola uguale in `webapp_v/worker/fusione.js` e `Lista.java`.
- App V, pannello Motore: "Indirizzo della webapp", "Token del dispositivo" (Cassaforte), "Sincronizza ora"; sincronizza da sola a ogni modifica della lista e all'apertura. Senza indirizzo, token o rete tutto come prima. Tolti "Esporta i dati", `Esporta.java` e `pc_visualizza/`.
- Prove: `node webapp_v/prove/prova_fusione.mjs`, `node webapp_v/prove/prova_password.mjs` e `webapp_v/prove/prova_locale.mjs` col Worker in locale (`wrangler dev --local`): passate il 25/12/2026.
- Resta (Andrea): 1) creare l'account Cloudflare nuovo e il sottodominio workers.dev; 2) token API personalizzato su quell'account con Account, Workers Scripts, Edit e Account, D1, Edit; 3) `account_id` in `webapp_v/wrangler.jsonc`, creare il database e mettere il suo id al posto del segnaposto, migrazione, deploy (passi nel README); 4) subito dopo il deploy aprire la pagina e impostare la password; 5) creare il token del telefono e incollarlo nell'app con l'indirizzo. Poi provare la sincronizzazione vera telefono e webapp (non provata: la parte Java e' solo compilata).
- Note: le voci tolte restano nel database e nel telefono (nessuna pulizia automatica); la lista accetta al massimo 1000 voci in tutto nella webapp e 300 vive nel telefono.

## Esporta i dati (25/12/2026, superato: tolto il 25/12/2026)

- Pannello Motore nel telefono, tasto "Esporta i dati": Esporta.java costruisce un JSON con elenco esplicito di campi (lista: testo, tipo, scadenza, ora, fatta; impostazioni: modello, ricerca Google, calendario; ultime 40 righe del registro) e Android chiede dove salvarlo (ACTION_CREATE_DOCUMENT, nessun FileProvider: l'app non ha librerie ne' risorse). Mai chiavi, gettone, gesto, impronta. Conversazioni: l'app non le conserva, c'e' solo il registro.
- PC: pc_visualizza/visualizza_dati_v.html (una pagina, nessuna rete) mostra lista a gruppi, promemoria, registro. Prova: 
ode pc_visualizza/prova_esporta.mjs (controlla l'elenco dei campi nel sorgente; Java non eseguibile qui). Esempio: pc_visualizza/esempio_dati_v.json.
- Da provare su telefono: Salva con nome, poi aprire il file nella pagina.

## Motore nel telefono, fase 1 (25/12/2026, release app-f192c56)

Decisione di Andrea: la V deve funzionare tutta nell'app del telefono, senza PC, senza smart-AI ne' Claude, con un altro account Google e Gemini.

- Cosa fa: solo app V, spento di serie. Acceso, il telefono risponde all'orologio V con lo stesso protocollo del PC (firmware invariato): apre e sigilla le buste AES-GCM, controlla il PIN (scrypt come il PC), tiene i contatori, raccoglie la voce (PCM o IMA ADPCM), manda l'audio a Gemini (generateContent, trascrizione e risposta in una chiamata), legge la risposta con la sintesi vocale di Android a 24 kHz e la manda a pezzi ADPCM. Lista (spesa e cose con giorno e ora) nel telefono, gestita a voce con le funzioni di Gemini (aggiungi, fatto, togli, leggi); le sveglie dei promemoria leggono questa lista. Schermate Lista e Oggi dall'orologio: lista locale e calendario del telefono (READ_CALENDAR). Ricerca Google facoltativa (se il modello la rifiuta insieme alle funzioni, si riprova senza). File: `Motore.java`, `Gemini.java`, `Lista.java`, `Calendario.java`, `Cassaforte.java`, `Scrypt.java`, `Adpcm.java`, `Impostazioni.java`.
- Abbinamento dal telefono (25/12/2026, `Abbinamento.java`, firmware invariato): stesso procedimento della pagina Orologio del PC. Col cavo USB (telefono host, OTG) l'app manda all'orologio `{"cmd":"info"}` (controlla che sia la V) e poi `{"cmd":"abbina","ponte","gettone","chiave"}` (orologio\main\seriale.c). Chiave e gettone li genera il telefono (SecureRandom); del gesto resta l'impronta scrypt; tutto nella Cassaforte, contatori da zero. Sostituisce l'abbinamento del PC: dopo, il PC non apre piu' le buste della V; la wifi della V verso il ponte e' rifiutata (gettone nuovo, il ponte non lo conosce). Il campo "Dati dell'orologio V" e il file del PC non servono piu'.
- Come si accende (app V, riga "Motore nel telefono" sotto l'interruttore): 1) collegare l'orologio V al telefono col cavo USB, digitare il gesto di sblocco come numeri dei punti (1 2 3 in alto, 7 8 9 in basso, da 4 a 16 punti) e toccare "Abbina l'orologio (col cavo USB)"; al primo tocco Android chiede l'accesso: consentire e toccare di nuovo; attendere "Orologio abbinato al telefono: scollega il cavo"; 2) digitare la chiave Gemini e Salva (cifrata con Android Keystore, mai nel repo ne' nel registro); 3) controllare il nome del modello (di serie `gemini-flash-latest`, il nome che Google tiene sempre sul Flash piu' recente, documentato in https://ai.google.dev/gemini-api/docs/models, verificato il 25/12/2026); 4) "Consenti il calendario" e scegliere il calendario; 5) toccare "Spento" per accendere.
- Per tornare al PC: riabbinare la V col cavo dalla pagina Orologio del PC (chiave nuova del PC).
- Resta da fare: prova vera su telefono e orologio, abbinamento compreso (niente provato fuori dalla compilazione; da vedere se la porta USB dell'orologio risponde senza toccare DTR/RTS); mail (fase 2: proposta lettore delle notifiche di Gmail, senza OAuth); la schermata "punto" risponde vuota (mv e ef vuoti: da controllare che il firmware lo accetti); la frase di sblocco a voce non c'e' (la V si sblocca col gesto); con le impostazioni aperte su un telefono piccolo la schermata non scorre.

## Icone e Cose da fare dentro Vido (24/12/2026, release app-3e5b922)

- Riquadri con icona: volto di Vido (`Icone.java`, png nel codice) e elenco con spunte disegnato. "ToDo" diventa "Cose da fare" e apre https://esperto.gaespis.it/cose.html (lista indipendente dal PC, repo esperto-gestione, NON attiva finche' Andrea non dice si' al riavvio di Vido con la migrazione 0007).
- Da fare: le notifiche dei promemoria (`Promemoria.java`, `Variante.LISTA`) leggono ancora la lista del PC: vanno spostate sulla lista nuova dopo l'attivazione.
- Apk nello Scambio del 24/12; quello del 23/12 e' superato.

## Schermata nuova (23/12/2026, release app-ec57d30)

- Scura a riquadri per entrambe le app: stato dell'orologio col pallino (verde collegato, giallo in corso, rosso spento), riquadri grandi Vido e ToDo (solo V), un solo interruttore Avvia/Ferma, avviso batteria visibile solo finche' l'app non e' esclusa dal risparmio, registro nascosto sotto "Dettagli".
- Da provare sul telefono (Andrea): installare la V sopra quella di prima.

## App V ridotta all'essenziale (23/12/2026)

- Contiene solo: ponte Bluetooth per l'orologio V (Avvia, Ferma, permessi, Batteria senza limiti), tasto Vido (https://esperto.gaespis.it/), tasto ToDo e notifiche dei promemoria.
- Tolto dalla V: tasto "Aggiorna app" (scarico dell'apk). Nell'app A non cambia nulla.
- Nuovo indirizzo ToDo: https://nitrov16-andr.tail57d9c1.ts.net:8447/todo_v.html (era orologio_v.html).
- Release: app-acb8740.
## App V per l'orologio V (23/12/2026)

- Fatto: seconda app dallo stesso codice, `smart-ai-telefono-v.apk` (pacchetto `app.smartai.telefono.v`, nome "smart-ai V"). Cerca solo "smart-ai orologio V", abbinamento suo; tasti Vido e To do aperti nel browser. L'app A resta com'era. Aggiorna scarica l'apk della propria app.
- Da fare (Andrea): installare `smart-ai-telefono-v.apk` dall'ultima release, Avvia, permessi, Batteria senza limiti, abbinare la V.
- Fatto (release app-67ba6ea): notifica sul telefono all'ora di ogni promemoria aperto della lista di V (`Promemoria.java`). Sveglie esatte di Android; voce col solo giorno: alle 9:00; senza giorno: niente. Lista letta da `/api/orologio_v/todo` (serve Tailscale acceso sul telefono) all'apertura dell'app e ogni 15 minuti col ponte acceso; dopo un riavvio del telefono le sveglie tornano dalla copia salvata. Fatte, tolte o cambiate: la sveglia si toglie o si sposta al primo rilevamento. Nell'app A niente di tutto questo.
- Da provare (Andrea): installare la V nuova, consentire le notifiche, aggiungere un promemoria fra qualche minuto, aprire l'app V e aspettare la notifica. Se il registro dice "sveglie non esatte": consentire "Sveglie e promemoria" nelle Impostazioni dell'app.
- Limiti: un promemoria cambiato sul PC mentre l'app e' chiusa e il ponte spento suona all'ora vecchia; uno la cui ora passa a telefono spento non suona.
- Da valutare: il firmware della V tiene la wifi accesa di serie; per usare il telefono come ponte potrebbe servire cambiarlo.
