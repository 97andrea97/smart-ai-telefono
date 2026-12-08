package app.smartai.telefono;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Riaccende il ponte all'avvio del telefono e dopo un aggiornamento dell'app, se era acceso. */
public final class Avvio extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) return;
        if (Servizio.preferenze(c).getBoolean("acceso", false)) Servizio.avvia(c);
    }
}
