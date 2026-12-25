# Webapp della lista V (v-lista)

La lista della V (spesa e cose con giorno e ora) vista e modificata da qualunque dispositivo. Worker Cloudflare con database D1; l'app V del telefono si sincronizza con lo stesso database.

- `worker/index.js`: rotte e accesso. `worker/pagina.html`: la pagina (una sola, scura, nessuna risorsa esterna, CSP con l'hash dello script e dello stile).
- `worker/fusione.js`: regola di sincronizzazione, uguale in `src/app/smartai/telefono/Lista.java`. Vince l'ultima modifica (`aggiornato_il`, millisecondi); una voce tolta resta come segno `tolta` e non torna indietro; a pari tempo vince la chiave piu' grande, con `tolta` in testa.
- `worker/password.js`: impronta PBKDF2-SHA256 (100000 giri, sale casuale di 16 byte) e hash SHA-256 dei token.
- `migrations/0001_iniziale.sql`: tabelle `voci`, `impostazioni`, `accessi`, `tentativi`.

## Accesso

- Primo avvio: la pagina chiede la password e la manda a `/api/imposta`, che la accetta una volta sola (se l'impronta c'e' gia' risponde 403). Si salva solo l'impronta. Va fatto subito dopo la pubblicazione: finche' non e' impostata, chiunque apra l'indirizzo potrebbe sceglierla.
- Entrata: cookie `__Host-v_sessione` HttpOnly, Secure, SameSite=Strict, 14 giorni; le richieste col cookie devono venire dalla pagina stessa (controllo di Origin). Dopo 5 password sbagliate da uno stesso indirizzo (20 in tutto) si aspetta 15 minuti.
- Telefono: nella pagina, "Dispositivi", "Crea token". Il token si vede una volta sola e si incolla nell'app V (Impostazioni del motore, "Token del dispositivo"); qui se ne tiene solo l'hash. "Revoca" lo spegne.
- Password dimenticata: cancellare la riga con `wrangler d1 execute v-lista-db --remote --command "DELETE FROM impostazioni WHERE chiave = 'password'"` e reimpostarla dalla pagina.

## Prove

```
cd C:\Users\97and\SMART\PROGETTI\PERSONALE\smart-AI\telefono\webapp_v
node prove/prova_fusione.mjs
node prove/prova_password.mjs
wrangler d1 migrations apply v-lista-db --local
wrangler dev --local --port 8799
node prove/prova_locale.mjs http://127.0.0.1:8799   (in un altro terminale, su database locale vuoto)
```

## Pubblicazione (quando c'e' l'account Cloudflare nuovo)

1. Nell'account nuovo: Workers e Pages, scegliere il sottodominio workers.dev.
2. Token API personalizzato (My Profile, API Tokens, Create Custom Token), limitato a quell'account: Account, Workers Scripts, Edit; Account, D1, Edit.
3. In `wrangler.jsonc` aggiungere `"account_id"` (dalla pagina iniziale dell'account; non e' un segreto).
4. `wrangler d1 create v-lista-db --location weur` e mettere l'id stampato al posto del segnaposto `00000000-0000-0000-0000-000000000000` in `database_id`.
5. `wrangler d1 migrations apply v-lista-db --remote`, poi `wrangler deploy`.
6. Aprire `https://v-lista.<sottodominio>.workers.dev`, impostare la password, creare il token del telefono.

Il token API si digita nel terminale (`$env:CLOUDFLARE_API_TOKEN`), mai in un file.
