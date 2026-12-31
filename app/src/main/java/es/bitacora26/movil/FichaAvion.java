package es.bitacora26.movil;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.util.*;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 0.55: lo que se busca de un avión al elegirlo, como en el PC (FichaAvion): de dónde viene y adónde va, la compañía, el modelo, el número de serie y una
 * foto. De adsbdb.com (rutas y aviones) y airport-data.com (fotos, cada una con su autor). Solo se pregunta por el elegido, y se recuerda.
 */
final class FichaAvion {
    record Lugar(String iata, String oaci, String ciudad, String nombre, String iso, double lat, double lon) { }
    private static final String P_DB = System.getProperty("b26.adsbdb", "https://api.adsbdb.com"), P_FOTO = System.getProperty("b26.fotosavion", "https://airport-data.com");

    final int hex;
    final String vuelo;
    volatile String matricula = "", modelo = "", dueno = "", serie = "", compania = "", vueloIata = "", autor = "", enlace = "";
    volatile Lugar origen, destino;
    volatile Bitmap foto;
    /** Está buscándolo; «mal» = no ha podido preguntar (sin internet). */
    volatile boolean buscando = true, mal = false;

    private static final Map<String, FichaAvion> hechas = new LinkedHashMap<String, FichaAvion>(64, 0.75f, true) { @Override protected boolean removeEldestEntry(Map.Entry<String, FichaAvion> e) { return size() > 40; } };
    private static final ExecutorService HILO = Executors.newFixedThreadPool(2, r -> { Thread t = new Thread(r, "FichaAvion"); t.setDaemon(true); return t; });

    private FichaAvion(int hex, String vuelo) { this.hex = hex; this.vuelo = vuelo; }
    /** La ficha de ese avión con ese vuelo; se va rellenando y avisa cada vez. En el hilo de la pantalla. */
    static FichaAvion de(Avion a, Executor pantalla, Runnable alCambiar) {
        String k = a.hex + "|" + a.vuelo;
        FichaAvion f = hechas.get(k);
        if (f != null && !f.mal) return f;
        FichaAvion n = new FichaAvion(a.hex, a.vuelo);
        hechas.put(k, n);
        HILO.execute(() -> { n.buscar(); n.buscando = false; pantalla.execute(alCambiar); });
        if (a.hex < 1 << 24) HILO.execute(() -> { n.laFoto(); pantalla.execute(alCambiar); });
        return n;
    }

    private static Map<?, ?> pide(String url) throws Exception { return Satelites.leeJson(Trafico.bajar(url)) instanceof Map<?, ?> m ? m : Collections.emptyMap(); }
    private static Map<?, ?> en(Map<?, ?> m, String k) { return m != null && m.get(k) instanceof Map<?, ?> x ? x : null; }
    private static boolean noEsta(Trafico.Contesta e) { return e.codigo == 404 || e.codigo == 400; }
    private void buscar() {
        String v = vuelo.matches("[A-Z0-9]{3,8}") ? vuelo : "";
        try {
            Map<?, ?> r = null;
            if (hex < 1 << 24) try { r = en(pide(P_DB + "/v0/aircraft/" + String.format(Locale.ROOT, "%06X", hex) + (v.isEmpty() ? "" : "?callsign=" + v)), "response"); } catch (Trafico.Contesta e) { if (!noEsta(e)) throw e; }
            Map<?, ?> a = en(r, "aircraft"), f = en(r, "flightroute");
            if (a != null) {
                matricula = Trafico.txt(a, "registration");
                String de = Trafico.txt(a, "manufacturer"), t = Trafico.txt(a, "type");
                modelo = (t.toLowerCase(Locale.ROOT).startsWith(de.toLowerCase(Locale.ROOT)) ? t : de + " " + t).trim().replaceFirst("\\b(A?\\d{3}) (?=[0-9A-Z]{2,6}$)", "$1-");
                dueno = Trafico.txt(a, "registered_owner");
            }
            if (f == null && !v.isEmpty() && a == null) try { f = en(en(pide(P_DB + "/v0/callsign/" + v), "response"), "flightroute"); } catch (Trafico.Contesta e) { if (!noEsta(e)) throw e; }
            if (f != null) {
                origen = lugar(en(f, "origin"));
                destino = lugar(en(f, "destination"));
                vueloIata = Trafico.txt(f, "callsign_iata");
                if (en(f, "airline") != null) compania = Trafico.txt(en(f, "airline"), "name");
            }
        } catch (Exception e) { mal = true; }
    }
    private static Lugar lugar(Map<?, ?> m) {
        return m == null ? null : new Lugar(Trafico.txt(m, "iata_code"), Trafico.txt(m, "icao_code"), Trafico.txt(m, "municipality"), Trafico.txt(m, "name"), Trafico.txt(m, "country_iso_name"), Trafico.num(m, "latitude"), Trafico.num(m, "longitude"));
    }
    private void laFoto() {
        String h = String.format(Locale.ROOT, "%06X", hex);
        try {
            if (pide(P_FOTO + "/api/ac_thumb.json?m=" + h + "&n=1").get("data") instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof Map<?, ?> m) {
                String u = Trafico.txt(m, "image");
                if (u.startsWith("//")) u = "https:" + u;
                if (u.matches("(?i)https?://.+")) {
                    byte[] b = Trafico.bytes(u.startsWith("http://") && P_FOTO.startsWith("https") ? "https" + u.substring(4) : u);
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(b, 0, b.length, o);
                    o.inSampleSize = 1;
                    while (o.outWidth / o.inSampleSize > 1600) o.inSampleSize *= 2;
                    o.inJustDecodeBounds = false;
                    autor = Trafico.txt(m, "photographer");
                    enlace = Trafico.txt(m, "link");
                    foto = BitmapFactory.decodeByteArray(b, 0, b.length, o);
                }
            }
        } catch (Exception e) { /* no hay foto de ese */ }
        try { Map<?, ?> m = pide(P_FOTO + "/api/ac_info.json?m=" + h); serie = Trafico.txt(m, "cn"); if (matricula.isEmpty()) matricula = Trafico.txt(m, "reg"); if (modelo.isEmpty()) modelo = Trafico.txt(m, "model"); }
        catch (Exception e) { /* no lo tiene */ }
    }

    /** Si la ruta que consta puede ser la de hoy, según dónde está. */
    boolean cuadra(Avion a) {
        if (origen == null || destino == null || !a.hayPosicion()) return true;
        double t = Avion.distancia(origen.lat(), origen.lon(), destino.lat(), destino.lon());
        return Avion.distancia(origen.lat(), origen.lon(), a.lat, a.lon) + Avion.distancia(a.lat, a.lon, destino.lat(), destino.lon()) < t * 1.25 + 150;
    }
}
