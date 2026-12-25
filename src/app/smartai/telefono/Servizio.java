package app.smartai.telefono;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.ParcelUuid;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ponte Bluetooth fra l'orologio e la rete. Cerca l'orologio (servizio f590f63f-...), si abbina una volta senza codice
 * (poi Android lo ricollega da solo), riceve le buste e le porta al ponte (Ponte.java), poi rimanda la risposta.
 * Tutto il Bluetooth gira su un solo filo (`h`): nessun blocco serve.
 */
public final class Servizio extends Service {
    static final UUID SERVIZIO = UUID.fromString("f590f63f-97b2-4f39-b134-797226477057");
    static final UUID ENTRATA = UUID.fromString("f590f640-97b2-4f39-b134-797226477057");
    static final UUID USCITA = UUID.fromString("f590f641-97b2-4f39-b134-797226477057");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private static final String CANALE = "ponte";
    private static final int NOTIFICA = 1;
    private static final int RICERCA_MS = 30000, PAUSA_RICERCA_MS = 60000, RICOLLEGA_MS = 2000;
    private static final int PROVE_ISCRIZIONE = 5, PROVE_SCRITTURA = 100;

    // ---- stato e registro, letti dalla schermata --------------------------------------------------
    static volatile String stato = "spento";
    private static final ArrayDeque<String> REGISTRO = new ArrayDeque<>();

    static void scrivi(String riga) {
        String t = new SimpleDateFormat("HH:mm:ss", Locale.ITALY).format(new Date());
        synchronized (REGISTRO) {
            REGISTRO.addLast(t + "  " + riga);
            while (REGISTRO.size() > 40) REGISTRO.removeFirst();
        }
        Log.i("smartai", riga);
    }

    // Scatola nera: un errore non gestito si salva prima che Android chiuda l'app, e al giro dopo finisce nel registro.
    // Serve perche' senza cavo e adb non c'e' altro modo di leggere la causa di "smart-ai telefono si e' interrotta".
    static void scatolaNera(final Context c) {
        final Context app = c.getApplicationContext();
        final Thread.UncaughtExceptionHandler prima = Thread.getDefaultUncaughtExceptionHandler();
        if (prima instanceof ScatolaNera) return;
        Thread.setDefaultUncaughtExceptionHandler(new ScatolaNera(app, prima));
        String e = preferenze(app).getString("ultimo_errore", null);
        if (e != null) {
            scrivi("ULTIMA CHIUSURA IMPROVVISA:\n" + e);
            preferenze(app).edit().remove("ultimo_errore").apply();
        }
    }

    private static final class ScatolaNera implements Thread.UncaughtExceptionHandler {
        private final Context app;
        private final Thread.UncaughtExceptionHandler prima;
        ScatolaNera(Context app, Thread.UncaughtExceptionHandler prima) { this.app = app; this.prima = prima; }
        @Override
        public void uncaughtException(Thread t, Throwable e) {
            try {
                java.io.StringWriter w = new java.io.StringWriter();
                e.printStackTrace(new java.io.PrintWriter(w));
                String testo = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.ITALY).format(new Date()) + " filo " + t.getName() + "\n" + w;
                if (testo.length() > 3000) testo = testo.substring(0, 3000);
                preferenze(app).edit().putString("ultimo_errore", testo).commit();
            } catch (Throwable ignorato) { }
            if (prima != null) prima.uncaughtException(t, e);
        }
    }

    static String registro() {
        StringBuilder s = new StringBuilder();
        synchronized (REGISTRO) {
            for (java.util.Iterator<String> i = REGISTRO.descendingIterator(); i.hasNext(); ) s.append(i.next()).append('\n');
        }
        return s.toString();
    }

    static SharedPreferences preferenze(Context c) { return c.getSharedPreferences("smartai", MODE_PRIVATE); }

    static boolean permessi(Context c) {
        if (Build.VERSION.SDK_INT >= 31)
            return c.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    static void avvia(Context c) {
        if (!permessi(c)) { scrivi("mancano i permessi: apri l'app e premi Avvia"); return; }
        try {
            c.startForegroundService(new Intent(c, Servizio.class));
        } catch (RuntimeException e) {
            scrivi("il servizio non parte: " + e.getClass().getSimpleName());
        }
    }

    // ---- campi del filo del Bluetooth ---------------------------------------------------------------
    private HandlerThread filo;
    private Handler h;
    private boolean vivo;
    private BluetoothAdapter adattatore;
    private BluetoothLeScanner cercatore;
    private boolean cercando;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic entrata, uscita;
    private int mtu = 23, proveIscrizione, proveScrittura, generazione;
    private boolean pronto, scrivendo, veloce;
    // iscritto: notifiche accese ma abbinamento non ancora finito. fermo: abbinamento fallito, niente ricollegamenti
    // finche' Andrea non riapre l'app (ogni tentativo farebbe comparire un'altra richiesta di abbinamento).
    // sondando: e' in viaggio la scrittura con risposta che fa partire l'abbinamento (vedi onDescriptorWrite).
    private boolean iscritto, fermo, sondando;
    private BluetoothDevice ultimo;
    private static final int ATTESA_ABBINAMENTO_MS = 60000;
    private static final String IN_ABBINAMENTO = "abbinamento in corso: se Android chiede, tocca Associa (nessun codice)";
    private static final String RIMEDIO = "togli 'orologio' dai dispositivi Bluetooth del telefono, poi Avvia";
    private final ArrayDeque<byte[]> coda = new ArrayDeque<>();
    private final Pacchetti arrivo = new Pacchetti();
    // Niente lambda: l'android.jar usato per compilare senza Gradle non ha LambdaMetafactory.
    private final Runnable rCollega = new Runnable() { @Override public void run() { collega(); } };
    private final Runnable rIscriviti = new Runnable() { @Override public void run() { iscriviti(); } };
    private final Runnable rManda = new Runnable() { @Override public void run() { mandaProssimo(); } };
    private final Runnable rLento = new Runnable() { @Override public void run() { lento(); } };
    private final Runnable rRiparti = new Runnable() { @Override public void run() { fermo = false; collega(); } };
    private final Runnable rAbbinamentoScaduto = new Runnable() {
        @Override public void run() { abbandona("abbinamento non finito: " + RIMEDIO); }
    };
    // Solo app V: rilegge la lista dei promemoria ogni 15 minuti finche' il ponte e' acceso (Promemoria.java).
    private final Runnable rPromemoria = new Runnable() {
        @Override public void run() { if (!vivo) return; Promemoria.aggiorna(Servizio.this); h.postDelayed(this, Promemoria.OGNI_MS); }
    };
    private final ExecutorService lavoro = Executors.newSingleThreadExecutor();
    private PowerManager.WakeLock sveglia;

    @Override
    public void onCreate() {
        super.onCreate();
        scatolaNera(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CANALE, "Ponte con l'orologio", NotificationManager.IMPORTANCE_LOW));
        try {
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(NOTIFICA, notifica("avvio"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            else
                startForeground(NOTIFICA, notifica("avvio"));
        } catch (RuntimeException e) {
            scrivi("il servizio non parte: " + e.getClass().getSimpleName());
            stopSelf();
            return;
        }
        vivo = true;
        filo = new HandlerThread("bluetooth");
        filo.start();
        h = new Handler(filo.getLooper());
        adattatore = getSystemService(BluetoothManager.class).getAdapter();
        sveglia = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "smartai:ponte");
        sveglia.setReferenceCounted(false);
        IntentFilter f = new IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(eventi, f, null, h, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(eventi, f, null, h);
        if (Variante.v(this)) h.post(rPromemoria);
        scrivi("servizio avviato");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (vivo) h.post(rRiparti);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (vivo) {
            vivo = false;
            unregisterReceiver(eventi);
            h.post(new Runnable() { @Override public void run() { fermaRicerca(); chiudi(); filo.quitSafely(); } });
            lavoro.shutdownNow();
            if (sveglia.isHeld()) sveglia.release();
        }
        imposta("spento");
        scrivi("servizio fermato");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private Notification notifica(String testo) {
        PendingIntent apri = PendingIntent.getActivity(this, 0, new Intent(this, Principale.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CANALE)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("Ponte con l'orologio")
                .setContentText(testo)
                .setContentIntent(apri)
                .setOngoing(true)
                .build();
    }

    private void imposta(String s) {
        if (s.equals(stato)) return;
        stato = s;
        scrivi(s);
        if (vivo) getSystemService(NotificationManager.class).notify(NOTIFICA, notifica(s));
    }

    // ---- ricerca e collegamento -----------------------------------------------------------------------
    private void collega() {
        if (!vivo || fermo || gatt != null || cercando) return;
        try {
            if (adattatore == null || !adattatore.isEnabled()) { imposta("Bluetooth spento"); return; }
            String indirizzo = preferenze(this).getString("indirizzo", null);
            if (indirizzo != null) {
                for (BluetoothDevice d : adattatore.getBondedDevices()) {
                    if (d.getAddress().equals(indirizzo)) {
                        // Orologio gia' abbinato: Android lo ricollega da solo quando torna vicino, senza cercare.
                        apri(d, true);
                        imposta("in attesa dell'orologio");
                        return;
                    }
                }
                preferenze(this).edit().remove("indirizzo").apply();
                scrivi("abbinamento perso: cerco di nuovo l'orologio");
            }
            cerca();
        } catch (SecurityException e) {
            imposta("mancano i permessi");
        }
    }

    private void cerca() {
        cercatore = adattatore.getBluetoothLeScanner();
        if (cercatore == null) { imposta("Bluetooth spento"); return; }
        ScanFilter filtro = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVIZIO)).build();
        ScanSettings imp = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        cercatore.startScan(Collections.singletonList(filtro), imp, trovato);
        cercando = true;
        imposta("cerco l'orologio");
        h.postDelayed(scadenzaRicerca, RICERCA_MS);
    }

    private final Runnable scadenzaRicerca = new Runnable() {
        @Override
        public void run() {
            fermaRicerca();
            if (gatt == null) {
                imposta("orologio non trovato, riprovo fra un minuto");
                h.postDelayed(rCollega, PAUSA_RICERCA_MS);
            }
        }
    };

    private static String nome(ScanResult r) {
        String n = r.getScanRecord() != null ? r.getScanRecord().getDeviceName() : null;
        if (n != null) return n;
        try { return r.getDevice().getName(); } catch (SecurityException x) { return null; }
    }

    private void fermaRicerca() {
        h.removeCallbacks(scadenzaRicerca);
        if (!cercando) return;
        cercando = false;
        try {
            if (cercatore != null && adattatore.isEnabled()) cercatore.stopScan(trovato);
        } catch (RuntimeException ignorato) { }
    }

    private final ScanCallback trovato = new ScanCallback() {
        @Override
        public void onScanResult(int tipo, final ScanResult r) {
            h.post(new Runnable() {
                @Override
                public void run() {
                    if (!cercando || gatt != null) return;
                    // Il Watcher ha lo stesso servizio: si prende solo l'orologio, riconosciuto dal nome (nella risposta
                    // alla ricerca; finche' non arriva si aspetta il prossimo risultato). Scelta di Andrea, 12/12/2026.
                    // Nome esatto: l'app A non prende la V ("smart-ai orologio V") e l'app V non prende la A (Variante).
                    if (!Variante.nomeOrologio(Servizio.this).equals(nome(r))) return;
                    fermaRicerca();
                    scrivi("orologio trovato");
                    apri(r.getDevice(), false);
                }
            });
        }

        @Override
        public void onScanFailed(final int codice) {
            h.post(new Runnable() { @Override public void run() { cercando = false; scrivi("ricerca fallita (" + codice + ")"); } });
        }
    };

    private void apri(BluetoothDevice d, boolean automatico) {
        generazione++;
        ultimo = d;
        try {
            gatt = d.connectGatt(this, automatico, cb, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, h);
        } catch (SecurityException e) {
            imposta("mancano i permessi");
            return;
        }
        if (gatt == null) h.postDelayed(rCollega, RICOLLEGA_MS);
    }

    private void chiudi() {
        perso();
        if (gatt != null) {
            try { gatt.disconnect(); gatt.close(); } catch (RuntimeException ignorato) { }
            gatt = null;
        }
    }

    // Collegamento finito: cio' che era in viaggio non vale piu'.
    private void perso() {
        generazione++;
        pronto = false;
        iscritto = false;
        sondando = false;
        scrivendo = false;
        veloce = false;
        h.removeCallbacks(rLento);
        h.removeCallbacks(rAbbinamentoScaduto);
        entrata = uscita = null;
        coda.clear();
        arrivo.azzera();
        mtu = 23;
    }

    private void ricordaSeAbbinato(BluetoothDevice d) {
        try {
            if (d.getBondState() == BluetoothDevice.BOND_BONDED
                    && !d.getAddress().equals(preferenze(this).getString("indirizzo", null))) {
                preferenze(this).edit().putString("indirizzo", d.getAddress()).apply();
                scrivi("orologio abbinato e ricordato");
            }
        } catch (SecurityException ignorato) { }
    }

    // Abbinamento non riuscito: si chiude e si aspetta che Andrea riapra l'app, invece di ricollegarsi in ciclo.
    private void abbandona(String motivo) {
        fermo = true;
        chiudi();
        imposta(motivo);
    }

    private static boolean abbinato(BluetoothDevice d) {
        try { return d.getBondState() == BluetoothDevice.BOND_BONDED; } catch (SecurityException e) { return false; }
    }

    // "pronto" solo con l'orologio abbinato: senza, l'orologio rifiuta i messaggi (il collegamento non e' cifrato)
    // anche se le notifiche sono accese, e l'app diceva "pronto" mentre l'orologio diceva "telefono non collegato".
    private void diventaPronto(BluetoothGatt g) {
        h.removeCallbacks(rAbbinamentoScaduto);
        pronto = true;
        imposta("pronto");
        // 2M raddoppia la velocita' dove orologio e telefono la reggono; a riposo collegamento lento per la batteria.
        g.setPreferredPhy(BluetoothDevice.PHY_LE_2M_MASK, BluetoothDevice.PHY_LE_2M_MASK, BluetoothDevice.PHY_OPTION_NO_PREFERRED);
        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER);
        scrivi("collegato all'orologio (MTU " + mtu + ")");
        ricordaSeAbbinato(g.getDevice());
        mandaOra();
        mandaProssimo();
    }

    private final BroadcastReceiver eventi = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(i.getAction())) {
                int s = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1);
                if (s == BluetoothAdapter.STATE_ON) {
                    scrivi("Bluetooth acceso");
                    collega();
                } else if (s == BluetoothAdapter.STATE_TURNING_OFF || s == BluetoothAdapter.STATE_OFF) {
                    fermaRicerca();
                    h.removeCallbacksAndMessages(null);
                    chiudi();
                    imposta("Bluetooth spento");
                }
            } else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(i.getAction())) {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                // Si confronta con l'ultimo orologio aperto, non con gatt: un rifiuto puo' arrivare a collegamento gia' chiuso.
                if (d == null || ultimo == null || !d.equals(ultimo)) return;
                int s = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1);
                if (s == BluetoothDevice.BOND_BONDED) {
                    scrivi("abbinamento riuscito");
                    // Con la sonda in viaggio decide la sua risposta (onCharacteristicWrite), che arriva dopo.
                    if (gatt != null && iscritto && !pronto && !sondando) diventaPronto(gatt);
                    else ricordaSeAbbinato(d);
                } else if (s == BluetoothDevice.BOND_BONDING) {
                    // Da qui Android chiude da solo con BONDED o NONE: la nostra scadenza non serve piu'.
                    h.removeCallbacks(rAbbinamentoScaduto);
                    imposta(IN_ABBINAMENTO);
                } else if (s == BluetoothDevice.BOND_NONE) {
                    // Il motivo e' un campo non pubblico di Android: si mostra per capire cosa e' successo.
                    int motivo = i.getIntExtra("android.bluetooth.device.extra.REASON", -1);
                    scrivi("abbinamento rifiutato (motivo " + motivo + ")");
                    abbandona("abbinamento non riuscito (motivo " + motivo + "): " + RIMEDIO);
                }
            }
        }
    };

    // ---- eventi del collegamento (tutti sul filo h) --------------------------------------------------
    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int nuovo) {
            if (g != gatt) { g.close(); return; }
            if (nuovo == BluetoothProfile.STATE_CONNECTED) {
                imposta("collegato");
                g.requestMtu(517);
            } else if (nuovo == BluetoothProfile.STATE_DISCONNECTED) {
                // Il codice dice perche': 8 orologio lontano o spento, 19 chiuso dall'orologio, 22 chiuso dal telefono, 133 errore generico.
                scrivi((pronto ? "orologio scollegato" : "collegamento non riuscito") + " (" + status + ")");
                chiudi();
                imposta("scollegato, riprovo");
                h.postDelayed(rCollega, RICOLLEGA_MS);
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int m, int status) {
            if (g != gatt) return;
            mtu = status == BluetoothGatt.GATT_SUCCESS ? m : 23;
            g.discoverServices();
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (g != gatt) return;
            BluetoothGattService s = g.getService(SERVIZIO);
            if (s != null) { entrata = s.getCharacteristic(ENTRATA); uscita = s.getCharacteristic(USCITA); }
            if (entrata == null || uscita == null || uscita.getDescriptor(CCCD) == null) {
                scrivi("servizio dell'orologio non trovato");
                g.disconnect();
                return;
            }
            g.setCharacteristicNotification(uscita, true);
            proveIscrizione = 0;
            iscriviti();
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            if (g != gatt) return;
            if (status == BluetoothGatt.GATT_SUCCESS) {
                if (pronto) return;
                BluetoothDevice dev = g.getDevice();
                if (abbinato(dev)) { diventaPronto(g); return; }
                // Notifiche accese ma orologio non abbinato. Niente createBond(): senza trasporto puo' scegliere il
                // Bluetooth classico, che l'orologio non ha, e Android chiedeva un codice che non esiste. Si scrive
                // invece l'ora CON risposta: l'orologio la rifiuta finche' il collegamento non e' cifrato, Android
                // allora si abbina da solo su questo stesso collegamento (senza codice) e ripete la scrittura.
                iscritto = true;
                imposta(IN_ABBINAMENTO);
                h.removeCallbacks(rAbbinamentoScaduto);
                h.postDelayed(rAbbinamentoScaduto, ATTESA_ABBINAMENTO_MS);
                sonda(g);
            } else if (++proveIscrizione < PROVE_ISCRIZIONE) {
                // Di solito l'abbinamento non e' ancora finito: si riprova.
                h.postDelayed(rIscriviti, 2000);
            } else {
                scrivi("iscrizione rifiutata (" + status + ")");
                g.disconnect();
            }
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            if (g != gatt) return;
            if (sondando) {
                sondando = false;
                if (status == BluetoothGatt.GATT_SUCCESS || abbinato(g.getDevice())) {
                    scrivi("abbinamento verificato dall'orologio");
                    if (abbinato(g.getDevice())) diventaPronto(g);
                    // altrimenti si aspetta BOND_BONDED (ricevitore sopra) o la scadenza
                } else {
                    scrivi("prova di abbinamento rifiutata (" + status + ")");
                    abbandona("abbinamento non riuscito (errore " + status + "): " + RIMEDIO);
                }
                return;
            }
            scrivendo = false;
            if (status == BluetoothGatt.GATT_SUCCESS) {
                coda.poll();
                mandaProssimo();
            } else {
                scrivi("scrittura rifiutata (" + status + "), messaggio perso");
                coda.clear();
            }
        }

        // Android 13 e dopo usa questa; prima, quella sotto.
        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] valore) {
            if (g == gatt && USCITA.equals(c.getUuid())) ricevuto(valore);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            if (Build.VERSION.SDK_INT < 33 && g == gatt && USCITA.equals(c.getUuid())) ricevuto(c.getValue());
        }
    };

    @SuppressWarnings("deprecation")
    private void iscriviti() {
        if (gatt == null || uscita == null) return;
        BluetoothGattDescriptor d = uscita.getDescriptor(CCCD);
        boolean ok;
        if (Build.VERSION.SDK_INT >= 33) {
            ok = gatt.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == 0;
        } else {
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            ok = gatt.writeDescriptor(d);
        }
        if (!ok && ++proveIscrizione < PROVE_ISCRIZIONE) h.postDelayed(rIscriviti, 2000);
    }

    // Scrittura dell'ora con risposta, fuori dalla coda. Sempre con setValue (deprecato): la ripetizione dopo
    // l'abbinamento, dentro Android, rilegge valore e tipo dalla caratteristica.
    @SuppressWarnings("deprecation")
    private void sonda(BluetoothGatt g) {
        boolean ok;
        try {
            entrata.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            entrata.setValue(Pacchetti.dividi(messaggioOra(), mtu).get(0));
            ok = g.writeCharacteristic(entrata);
        } catch (RuntimeException x) { ok = false; }
        sondando = ok;
        if (!ok) abbandona("abbinamento non partito: " + RIMEDIO);
    }

    // ---- velocita' del collegamento --------------------------------------------------------------------
    // A riposo l'intervallo e' lungo (100-125 ms, poca batteria); appena passano dati si chiede quello corto (11-15 ms):
    // con l'intervallo di riposo un audio di 5 secondi impiegava decine di secondi. Si torna lenti dopo 2 s di silenzio.
    private void veloce() {
        if (gatt == null || !pronto) return;
        if (!veloce) veloce = gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
        h.removeCallbacks(rLento);
        h.postDelayed(rLento, 2000);
    }

    private void lento() {
        if (gatt == null || !veloce) return;
        if (!coda.isEmpty()) { h.postDelayed(rLento, 2000); return; }
        if (gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_LOW_POWER)) veloce = false;
        else h.postDelayed(rLento, 2000);
    }

    // ---- messaggi -------------------------------------------------------------------------------------
    // 'T' + secondi dal 1970 (u32 little endian): l'orologio rimette l'ora a ogni collegamento, senza internet ne' PC.
    private void mandaOra() { manda(messaggioOra()); }

    private static byte[] messaggioOra() {
        long s = System.currentTimeMillis() / 1000;
        byte[] m = new byte[5];
        m[0] = 'T';
        for (int k = 0; k < 4; k++) m[1 + k] = (byte) (s >>> (8 * k));
        return m;
    }

    private void manda(byte[] msg) {
        coda.addAll(Pacchetti.dividi(msg, mtu));
        mandaProssimo();
    }

    @SuppressWarnings("deprecation")
    private void mandaProssimo() {
        if (scrivendo || coda.isEmpty() || !pronto || gatt == null || entrata == null) return;
        byte[] p = coda.peek();
        veloce();
        // Senza risposta: piu' pacchetti per intervallo. Android richiama onCharacteristicWrite quando ne accetta un altro.
        boolean ok;
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                ok = gatt.writeCharacteristic(entrata, p, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == 0;
            } else {
                entrata.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
                entrata.setValue(p);
                ok = gatt.writeCharacteristic(entrata);
            }
        } catch (RuntimeException x) {
            // Un pacchetto rifiutato da Android chiudeva l'intera app: ora si perde solo il messaggio e si dice perche'.
            scrivi("scrittura rifiutata (" + x.getClass().getSimpleName() + "), messaggio perso");
            coda.clear();
            proveScrittura = 0;
            return;
        }
        if (ok) { scrivendo = true; proveScrittura = 0; return; }
        // Pila del Bluetooth occupata: si riprova fra poco.
        if (++proveScrittura < PROVE_SCRITTURA) h.postDelayed(rManda, 20);
        else { scrivi("scrittura impossibile, messaggio perso"); coda.clear(); proveScrittura = 0; }
    }

    private static long u32(byte[] b, int i) {
        return (b[i] & 255L) | (b[i + 1] & 255L) << 8 | (b[i + 2] & 255L) << 16 | (b[i + 3] & 255L) << 24;
    }

    // 'S', id, attendi, attesa_ms (4 byte), lb, base, lg, gettone, busta
    private void ricevuto(byte[] pacchetto) {
        veloce();
        byte[] m = arrivo.arriva(pacchetto);
        if (m == null) return;
        if (m.length < 9 || m[0] != 'S') { scrivi("messaggio sconosciuto dall'orologio"); return; }
        final byte id = m[1];
        final boolean attendi = m[2] != 0;
        final long attesa = u32(m, 3);
        int lb = m[7] & 255;
        if (8 + lb >= m.length) return;
        int lg = m[8 + lb] & 255;
        int inizioBusta = 9 + lb + lg;
        if (inizioBusta > m.length) return;
        final String base = new String(m, 8, lb, java.nio.charset.StandardCharsets.UTF_8);
        final String gettone = new String(m, 9 + lb, lg, java.nio.charset.StandardCharsets.UTF_8);
        final byte[] busta = java.util.Arrays.copyOfRange(m, inizioBusta, m.length);

        manda(new byte[] {'K', id});
        final long inizio = System.currentTimeMillis();
        final int gen = generazione;
        if (!vivo || lavoro.isShutdown()) return;
        try { lavoro.execute(new Runnable() { @Override public void run() {
            long t0 = SystemClock.elapsedRealtime();
            sveglia.acquire(attesa + 60000);
            int st;
            byte[] corpo;
            try {
                // Motore nel telefono (25/12/2026, solo V, spento di serie): la busta la apre e la risponde il telefono.
                Ponte.Esito e = Motore.acceso(Servizio.this) ? Motore.invia(Servizio.this, busta, attendi)
                        : Ponte.invia(base, gettone, busta, attendi, attesa, inizio);
                st = e.stato;
                corpo = e.corpo;
            } catch (Throwable x) {
                // Un errore qui chiudeva l'intera app (il filo di lavoro non lo raccoglie nessuno). Ora si scrive e
                // l'orologio riceve comunque una risposta (errore dopo l'invio), invece di aspettare fino al suo tetto.
                scrivi("ponte: errore " + x.getClass().getSimpleName());
                st = Ponte.ERRORE_DOPO;
                corpo = new byte[0];
            } finally {
                if (sveglia.isHeld()) sveglia.release();
            }
            final long ms = SystemClock.elapsedRealtime() - t0;
            final byte[] r = new byte[4 + corpo.length];
            r[0] = 'R';
            r[1] = id;
            r[2] = (byte) st;
            r[3] = (byte) (st >> 8);
            System.arraycopy(corpo, 0, r, 4, corpo.length);
            final int stato = st;
            if (!vivo) return;
            h.post(new Runnable() { @Override public void run() {
                if (gen != generazione || !pronto) { scrivi("risposta persa: collegamento cambiato"); return; }
                manda(r);
                scrivi("busta " + busta.length + " B, ponte " + stato + " in " + ms + " ms, risposta " + (r.length - 4) + " B");
            } });
        } }); } catch (java.util.concurrent.RejectedExecutionException x) { scrivi("servizio in chiusura: busta non inoltrata"); }
    }
}
