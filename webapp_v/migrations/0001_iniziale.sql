-- Lista della V: gli stessi campi dell'app (Lista.java) piu' tolta e aggiornato_il per la sincronizzazione.
CREATE TABLE voci (
  id TEXT PRIMARY KEY,
  testo TEXT NOT NULL,
  tipo TEXT NOT NULL CHECK (tipo IN ('spesa', 'cosa')),
  scadenza TEXT,
  ora TEXT,
  fatta INTEGER NOT NULL DEFAULT 0,
  tolta INTEGER NOT NULL DEFAULT 0,
  aggiornato_il INTEGER NOT NULL
);

-- 'password': solo l'impronta PBKDF2 (JSON con sale e iterazioni), scritta una volta sola.
CREATE TABLE impostazioni (
  chiave TEXT PRIMARY KEY,
  valore TEXT NOT NULL
);

-- Sessioni della pagina e token dei dispositivi: solo l'hash SHA-256 del segreto.
CREATE TABLE accessi (
  impronta TEXT PRIMARY KEY,
  tipo TEXT NOT NULL CHECK (tipo IN ('pagina', 'dispositivo')),
  nome TEXT NOT NULL DEFAULT '',
  creato INTEGER NOT NULL,
  scade INTEGER
);

-- Tentativi di accesso falliti, per indirizzo e in totale ('tutti').
CREATE TABLE tentativi (
  chi TEXT PRIMARY KEY,
  conta INTEGER NOT NULL,
  dal INTEGER NOT NULL
);
