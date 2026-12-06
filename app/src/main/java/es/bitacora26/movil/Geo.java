package es.bitacora26.movil;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Posición de un contacto en el mapa, como en el PC: primero su locator; si no tiene,
 * su QTH buscado en OpenStreetMap (solo una vez: se guarda en la tabla geo_cache).
 */
final class Geo {

    private Geo() { }

    /** Locator (IN80, IN80DG...) a {lat, lon} del centro de la cuadrícula, o null. Igual que gridALatLon del PC. */
    static double[] grid(String grid) {
        if (grid == null) return null;
        String g = grid.trim().toUpperCase(Locale.ROOT);
        if (!g.matches("[A-R]{2}[0-9]{2}([A-X]{2}([0-9]{2})?)?")) return null;
        double lon = (g.charAt(0) - 'A') * 20 - 180;
        double lat = (g.charAt(1) - 'A') * 10 - 90;
        lon += (g.charAt(2) - '0') * 2;
        lat += (g.charAt(3) - '0');
        double tamLon = 2, tamLat = 1;
        if (g.length() >= 6) {
            lon += (g.charAt(4) - 'A') * (2.0 / 24);
            lat += (g.charAt(5) - 'A') * (1.0 / 24);
            tamLon = 2.0 / 24;
            tamLat = 1.0 / 24;
        }
        if (g.length() >= 8) {
            lon += (g.charAt(6) - '0') * (2.0 / 240);
            lat += (g.charAt(7) - '0') * (1.0 / 240);
            tamLon = 2.0 / 240;
            tamLat = 1.0 / 240;
        }
        return new double[]{lat + tamLat / 2, lon + tamLon / 2};
    }

    /** Distancia en km entre dos puntos. */
    static int km(double[] a, double[] b) {
        double r = 6371, dLat = Math.toRadians(b[0] - a[0]), dLon = Math.toRadians(b[1] - a[1]);
        double x = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(a[0])) * Math.cos(Math.toRadians(b[0])) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return (int) Math.round(r * 2 * Math.atan2(Math.sqrt(x), Math.sqrt(1 - x)));
    }

    /** Lo ya buscado: {lat, lon}, NO_ENCONTRADO o null si no se ha buscado nunca. */
    static final double[] NO_ENCONTRADO = new double[0];

    static double[] guardado(SQLiteDatabase db, String qth, String iso) {
        String clave = clave(qth, iso);
        try (Cursor c = db.rawQuery("SELECT lat, lon, encontrado FROM geo_cache WHERE clave = ?", new String[]{clave})) {
            if (!c.moveToFirst()) return null;
            return c.getInt(2) == 1 ? new double[]{c.getDouble(0), c.getDouble(1)} : NO_ENCONTRADO;
        }
    }

    private static String clave(String qth, String iso) {
        return (iso == null ? "" : iso.toUpperCase(Locale.ROOT)) + "|" + qth.trim().toUpperCase(Locale.ROOT);
    }

    /** Busca el QTH en OpenStreetMap y lo guarda. Lento: fuera del hilo de la pantalla y como mucho una por segundo. */
    static double[] buscar(SQLiteDatabase db, String qth, String iso) {
        if (qth == null || qth.trim().length() < 2) return null;
        double[] ya = guardado(db, qth, iso);
        if (ya != null) return ya == NO_ENCONTRADO ? null : ya;
        double[] r = null;
        boolean contesto = false;
        try {
            String url = "https://nominatim.openstreetmap.org/search?format=json&limit=1&q=" + URLEncoder.encode(qth.trim(), "UTF-8")
                    + (iso != null && iso.length() == 2 ? "&countrycodes=" + iso.toLowerCase(Locale.ROOT) : "");
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", "Bitacora26-movil/" + MainActivity.VERSION + " (bitacora26.es)");
            if (c.getResponseCode() == 200) {
                contesto = true;
                JSONArray a = new JSONArray(leer(c.getInputStream()));
                if (a.length() > 0) {
                    JSONObject o = a.getJSONObject(0);
                    r = new double[]{Double.parseDouble(o.getString("lat")), Double.parseDouble(o.getString("lon"))};
                }
            }
        } catch (Exception ignored) { }
        if (contesto) {   // sin internet no se guarda nada: se buscará otro día
            ContentValues v = new ContentValues();
            v.put("clave", clave(qth, iso));
            v.put("lat", r == null ? 0 : r[0]);
            v.put("lon", r == null ? 0 : r[1]);
            v.put("encontrado", r == null ? 0 : 1);
            db.insertWithOnConflict("geo_cache", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        }
        try { Thread.sleep(1100); } catch (InterruptedException ignored) { }   // norma de OpenStreetMap: una por segundo
        return r;
    }

    private static String leer(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }
}
