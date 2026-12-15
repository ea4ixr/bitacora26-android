package es.bitacora26.movil;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * Al enchufar el cable de la emisora, Android pregunta qué app lo usa. Si se elige Bitácora 26, se abre la app
 * (la que ya estaba abierta, sin empezar otra) y Android le da el permiso del cable sin volver a preguntar.
 */
public class UsbConectado extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        CatMovil.registro("Cable de la emisora enchufado");
        Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
        }
        finish();
    }
}
