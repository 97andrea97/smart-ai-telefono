# Stato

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
