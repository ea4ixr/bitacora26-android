package es.bitacora26.movil;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Actualizar la app sola desde bitacora26.es (la copia del servidor de cada versión de GitHub).
 * Al abrirla, como mucho una vez cada 6 horas: si hay versión nueva, la baja y abre el instalador de Android
 * (Android siempre pide confirmar la instalación; la primera vez, además, permitir instalar apps de Bitácora 26).
 */
final class Actualizar {

    static final String WEB = "https://bitacora26.es/descargas/movil/";

    private Actualizar() { }

    /** 0.13 < 0.14 < 1.0 (por partes, como números). */
    static boolean esMasNueva(String nueva, String actual) {
        String[] a = nueva.split("\\."), b = actual.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? num(a[i]) : 0, y = i < b.length ? num(b[i]) : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    private static int num(String s) { try { return Integer.parseInt(s.replaceAll("[^0-9]", "")); } catch (Exception e) { return 0; } }

    /** Mira si hay versión nueva (fuera del hilo de la pantalla). Devuelve la versión o null. */
    static String hayNueva() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(WEB + "version.json?t=" + System.currentTimeMillis()).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setUseCaches(false);
            if (c.getResponseCode() != 200) return null;
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) { byte[] buf = new byte[4096]; int n; while ((n = in.read(buf)) > 0) b.write(buf, 0, n); }
            String v = new JSONObject(new String(b.toByteArray(), StandardCharsets.UTF_8)).optString("version", "");
            return !v.isEmpty() && esMasNueva(v, MainActivity.VERSION) ? v : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Baja el APK a la carpeta de la app. Devuelve el archivo o null. */
    static File bajar(Activity a) {
        try {
            File dir = new File(a.getCacheDir(), "exportar");
            dir.mkdirs();
            File f = new File(dir, "Bitacora26-movil.apk");
            HttpURLConnection c = (HttpURLConnection) new URL(WEB + "Bitacora26-movil.apk?t=" + System.currentTimeMillis()).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            if (c.getResponseCode() != 200) return null;
            try (InputStream in = c.getInputStream(); FileOutputStream o = new FileOutputStream(f)) {
                byte[] buf = new byte[16384]; int n;
                while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            }
            return f.length() > 100_000 ? f : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Abre el instalador de Android con el APK bajado. */
    static void instalar(Activity a, File apk) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(a).setTitle("Permitir actualizar")
                    .setMessage("Android pide permiso una sola vez: en la pantalla que se abre, activa «Permitir de esta fuente» para Bitácora 26 y vuelve atrás. Después pulsa otra vez Actualizar.")
                    .setPositiveButton("Abrir ajustes", (d, w) -> a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + a.getPackageName()))))
                    .setNegativeButton("Ahora no", null).show();
            return;
        }
        Uri u = FileProvider.getUriForFile(a, "es.bitacora26.movil.archivos", apk);
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(u, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try { a.startActivity(i); } catch (Exception e) { Toast.makeText(a, "No se ha podido abrir el instalador", Toast.LENGTH_LONG).show(); }
    }
}
