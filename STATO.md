# Stato

## Motore nel telefono, fase 1 (25/12/2026, release app-f192c56)

Decisione di Andrea: la V deve funzionare tutta nell'app del telefono, senza PC, senza smart-AI ne' Claude, con un altro account Google e Gemini.

- Cosa fa: solo app V, spento di serie. Acceso, il telefono risponde all'orologio V con lo stesso protocollo del PC (firmware invariato): apre e sigilla le buste AES-GCM, controlla il PIN (scrypt come il PC), tiene i contatori, raccoglie la voce (PCM o IMA ADPCM), manda l'audio a Gemini (generateContent, trascrizione e risposta in una chiamata), legge la risposta con la sintesi vocale di Android a 24 kHz e la manda a pezzi ADPCM. Lista (spesa e cose con giorno e ora) nel telefono, gestita a voce con le funzioni di Gemini (aggiungi, fatto, togli, leggi); le sveglie dei promemoria leggono questa lista. Schermate Lista e Oggi dall'orologio: lista locale e calendario del telefono (READ_CALENDAR). Ricerca Google facoltativa (se il modello la rifiuta insieme alle funzioni, si riprova senza). File: `Motore.java`, `Gemini.java`, `Lista.java`, `Calendario.java`, `Cassaforte.java`, `Scrypt.java`, `Adpcm.java`, `Impostazioni.java`.
- Come si accende (app V, riga "Motore nel telefono" sotto l'interruttore): 1) incollare nel campo "Dati dell'orologio V" il contenuto del file del dispositivo V del PC (`C:\Users\97and\AppData\Local\smart-AI\dispositivo_vido.json`: contiene la chiave dell'orologio, quindi va passato senza file ne' chat; meglio la fase 2, abbinamento fatto dal telefono con una chiave sua) e Salva; 2) digitare la chiave Gemini e Salva (tutte e due cifrate con Android Keystore, mai nel repo ne' nel registro); 3) controllare il nome del modello (di serie `gemini-flash-latest`, il nome che Google tiene sempre sul Flash piu' recente, documentato in https://ai.google.dev/gemini-api/docs/models, verificato il 25/12/2026); 4) "Consenti il calendario" e scegliere il calendario; 5) toccare "Spento" per accendere.
- Contatori: salvando i dati, il contatore delle risposte del telefono parte da quello del PC + 1000. Per tornare al PC va alzato il `contatorePc` del file del PC sopra quello mostrato nell'app, altrimenti l'orologio scarta le risposte del PC.
- Resta da fare: prova vera su telefono e orologio (niente provato fuori dalla compilazione); mail (fase 2: proposta lettore delle notifiche di Gmail, senza OAuth); abbinamento dell'orologio fatto dal telefono (chiave propria, senza il file del PC); la schermata "punto" risponde vuota (mv e ef vuoti: da controllare che il firmware lo accetti); la frase di sblocco a voce non c'e' (la V si sblocca col gesto); con le impostazioni aperte su un telefono piccolo la schermata non scorre.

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
