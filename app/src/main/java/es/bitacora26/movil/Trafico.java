package es.bitacora26.movil;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Executor;

/**
 * 0.55: los aviones que hay ahora mismo en la zona del mapa que se mira, como en el PC por internet (Trafico): adsb.lol y, si no contesta, adsb.fi. Los
 * llenan aficionados con sus receptores. La lista solo se toca en el hilo de la pantalla.
 */
final class Trafico {
    private static final String PRUEBAS = System.getProperty("b26.aviones", "");
    private static final int TOPE_NM = 250;

    final Map<Integer, Avion> aviones = new HashMap<>();
    private final Runnable alCambiar;
    private final Executor pantalla;
    /** Cada cuánto se pide, en milisegundos: con los datos del móvil, más despacio. */
    int cada = 5000;

    Trafico(Executor pantalla, Runnable alCambiar) { this.pantalla = pantalla; this.alCambiar = alCambiar; }

    private int vez = 0, mal = 0;
    private boolean pidiendo = false;
    private long pedidoMs = 0, cuando = 0;
    private String fallo = "", deQuien = "";
    private double[] zona = null;      // {lat, lon, radio en millas}
    String fallo() { return fallo; }
    /** De quién son los datos: «adsb.lol» o «adsb.fi». */
    String deQuien() { return deQuien; }
    /** Cuándo llegaron los últimos; 0 = aún ninguno. */
    long cuando() { return cuando; }
    /** La zona del mapa que se mira. */
    void zona(double lat, double lon, double km) {
        double nm = Math.max(20, Math.min(TOPE_NM, km / 1.852)), paso = nm > 60 ? 0.1 : 0.05;
        double[] z = {Math.round(lat / paso) * paso, Math.round(lon / paso) * paso, Math.ceil(nm / 5) * 5};      // redondeado: no hace falta decir más
        if (zona == null || Avion.distancia(zona[0], zona[1], z[0], z[1]) > zona[2] * 0.4 || z[2] > zona[2] * 1.3) pedidoMs = Math.min(pedidoMs, System.currentTimeMillis() - cada + 900);      // ha cambiado de sitio: pronto
        zona = z;
    }

    /** Cada poco, mientras se ve el mapa. */
    void latido() {
        long ya = System.currentTimeMillis();
        aviones.values().removeIf(a -> ya - a.visto > 60_000);
        if (zona != null && !pidiendo && ya - pedidoMs > (mal > 2 ? 20_000 : cada)) pedir(ya);
    }
    /** Al irse: lo que llegue ya no vale. */
    void dejar() { vez++; pidiendo = false; }

    private void pedir(long ya) {
        pidiendo = true;
        pedidoMs = ya;
        int v = vez;
        double[] z = zona;
        Thread t = new Thread(() -> {
            List<Map<?, ?>> l = null;
            String por = "", quien = "";
            for (String[] s : new String[][]{{"adsb.lol", (PRUEBAS.isEmpty() ? "https://api.adsb.lol" : PRUEBAS) + "/v2/lat/%s/lon/%s/dist/%d"}, {"adsb.fi", (PRUEBAS.isEmpty() ? "https://opendata.adsb.fi/api" : PRUEBAS + "/fi") + "/v3/lat/%s/lon/%s/dist/%d"}}) {
                try {
                    l = lista(bajar(String.format(Locale.ROOT, s[1], String.format(Locale.ROOT, "%.2f", z[0]), String.format(Locale.ROOT, "%.2f", z[1]), (int) z[2])));
                    quien = s[0];
                    break;
                } catch (Exception e) { por = OndaCorta.porque(e); }
            }
            List<Map<?, ?>> r = l;
            String p = por, q = quien;
            pantalla.execute(() -> {
                if (v != vez) return;
                pidiendo = false;
                if (r == null) { mal++; fallo = "No llegan los aviones por internet (" + p + ")"; }
                else { mal = 0; fallo = ""; deQuien = q; cuando = System.currentTimeMillis(); for (Map<?, ?> m : r) poner(m, cuando); }
                alCambiar.run();
            });
        }, "Aviones");
        t.setDaemon(true);
        t.start();
    }
    /** Android lo pide ya comprimido: se gastan muchos menos datos. */
    static String bajar(String url) throws IOException { return new String(bytes(url), StandardCharsets.UTF_8); }
    static byte[] bytes(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(6_000);
        c.setReadTimeout(12_000);
        c.setRequestProperty("User-Agent", "Bitacora26-movil/" + MainActivity.VERSION + " (https://bitacora26.es)");
        try {
            int k = c.getResponseCode();
            if (k != 200) { try (InputStream e = c.getErrorStream()) { if (e != null) OndaCorta.todo(e); } throw new Contesta(k); }
            return OndaCorta.todo(c.getInputStream());
        } finally { c.disconnect(); }
    }
    /** Contesta, pero que no. */
    static final class Contesta extends IOException { final int codigo; Contesta(int c) { super("contesta " + c); codigo = c; } }
    static List<Map<?, ?>> lista(String json) throws IOException {
        Object o;
        try { o = Satelites.leeJson(json); } catch (IllegalArgumentException e) { throw new IOException("no se entiende"); }
        if (!(o instanceof Map<?, ?> m)) throw new IOException("no se entiende");
        if (!((m.get("ac") != null ? m.get("ac") : m.get("aircraft")) instanceof List<?> l)) { if (m.containsKey("msg") || m.containsKey("total")) return Collections.emptyList(); throw new IOException("no se entiende"); }      // no hay ninguno
        List<Map<?, ?>> r = new ArrayList<>();
        for (Object x : l) if (x instanceof Map<?, ?> a) r.add(a);
        return r;
    }

    static String txt(Map<?, ?> m, String k) { return m.get(k) instanceof String s ? s.trim() : ""; }
    static double num(Map<?, ?> m, String k) { return m.get(k) instanceof Number n ? n.doubleValue() : Double.NaN; }
    void poner(Map<?, ?> m, long ya) {
        String h = txt(m, "hex");
        boolean raro = h.startsWith("~");      // un número que se ha inventado una estación de tierra
        if (raro) h = h.substring(1);
        if (!h.matches("[0-9a-fA-F]{6}")) return;
        double la = num(m, "lat"), lo = num(m, "lon"), hace = Math.max(0, num(m, "seen_pos"));
        if (Double.isNaN(la) || Double.isNaN(lo) || Double.isNaN(hace) || hace > 60) return;
        int n = Integer.parseInt(h, 16) + (raro ? 1 << 24 : 0);
        Avion a = aviones.get(n);
        if (a == null) aviones.put(n, a = new Avion(n));
        if (!txt(m, "flight").isEmpty()) a.vuelo = txt(m, "flight");
        if (!txt(m, "r").isEmpty()) a.matricula = txt(m, "r");
        if (!txt(m, "t").isEmpty()) a.tipo = txt(m, "t");
        if (!txt(m, "desc").isEmpty()) a.modelo = txt(m, "desc");
        if (txt(m, "year").matches("(19|20)\\d\\d")) a.fabricado = txt(m, "year");
        a.squawk = txt(m, "squawk");
        a.categoria = txt(m, "category");
        a.emergencia = switch (txt(m, "emergency")) { case "general" -> Avion.EMERGENCIAS[1]; case "lifeguard" -> Avion.EMERGENCIAS[2]; case "minfuel" -> Avion.EMERGENCIAS[3]; case "nordo" -> Avion.EMERGENCIAS[4]; case "unlawful" -> Avion.EMERGENCIAS[5]; case "downed" -> Avion.EMERGENCIAS[6]; default -> ""; };
        a.suelo = "ground".equals(m.get("alt_baro"));
        double al = Double.isNaN(num(m, "alt_baro")) ? num(m, "alt_geom") : num(m, "alt_baro"), v = num(m, "gs"), r = num(m, "track"), s = Double.isNaN(num(m, "baro_rate")) ? num(m, "geom_rate") : num(m, "baro_rate");
        a.altura = a.suelo ? 0 : Double.isNaN(al) ? Avion.NO_SE : (int) Math.round(al);
        a.velocidad = v;
        if (Double.isNaN(r)) r = num(m, "true_heading");
        if (!Double.isNaN(r)) a.rumbo = (r % 360 + 360) % 360;
        a.sube = Double.isNaN(s) || a.suelo ? Avion.NO_SE : (int) Math.round(s);
        a.militar = !Double.isNaN(num(m, "dbFlags")) && ((int) num(m, "dbFlags") & 1) != 0;
        a.visto = ya;
        long ms = ya - Math.round(hace * 1000);
        if (ms > a.vistoPos) a.enSitio(la, lo, ms);
    }
}
