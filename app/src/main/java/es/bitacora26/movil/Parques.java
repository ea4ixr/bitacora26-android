package es.bitacora26.movil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 0.52: POTA (parques) y SOTA (cimas) en el Clúster, copiado de SpotsParques del programa del PC.
 * Los avisos salen de las listas públicas de cada programa (las mismas que se ven en pota.app y en sotawatch), sin cuenta y sin pasar por ningún
 * servidor nuestro. Son servicios de voluntarios: solo se preguntan con el Clúster a la vista y, como mucho, una vez por minuto.
 * Sin nada de Android: así se puede probar en el ordenador.
 */
final class Parques {
    static final String[] IDS = {"POTA", "SOTA"};
    static boolean es(String id) { return "POTA".equals(id) || "SOTA".equals(id); }
    private static final int CADA_MS = 60_000;
    /** Solo para las pruebas: otra dirección en vez de las de verdad. */
    static String pruebas = "";

    private static String url(String que) {
        switch (que) {
            case "POTA": return pruebas.isEmpty() ? "https://api.pota.app/spot/activator" : pruebas + "/pota";
            case "CIMA": return pruebas.isEmpty() ? "https://api-db2.sota.org.uk/api/summits/" : pruebas + "/cima/";
            case "SOTA": return pruebas.isEmpty() ? "https://api-db2.sota.org.uk/api/spots/-1/all/all" : pruebas + "/sota";
            default: return pruebas.isEmpty() ? "https://api-db2.sota.org.uk/api/spots/epoch" : pruebas + "/sota_epoch";      // cambia cuando hay avisos nuevos
        }
    }

    private final ClusterDx.Oyente oyente;
    private final ClusterDx.Paises paises;
    private final Map<String, List<ClusterDx.Aviso>> avisos = new ConcurrentHashMap<>();
    private final Map<String, Long> pedido = new ConcurrentHashMap<>();
    private String marcaSota = "";

    Parques(ClusterDx.Oyente oyente, ClusterDx.Paises paises) { this.oyente = oyente; this.paises = paises; }

    List<ClusterDx.Aviso> avisos() {
        List<ClusterDx.Aviso> l = new ArrayList<>();
        for (String id : IDS) { List<ClusterDx.Aviso> x = avisos.get(id); if (x != null) l.addAll(x); }
        return l;
    }

    /** Se llama cada poco mientras se ve el Clúster: pregunta solo si ha pasado un minuto. Fuera del hilo de la pantalla. */
    void mirar(String id) {
        Long antes = pedido.get(id);
        long ahora = System.currentTimeMillis();
        if (antes != null && ahora - antes < CADA_MS) return;
        pedido.put(id, ahora);
        try {
            if (id.equals("SOTA")) {
                String marca = "";
                try { marca = leer(url("marca")).trim(); } catch (IOException noHay) { /* sin ella se piden los avisos, y ya está */ }
                if (!marca.isEmpty() && marca.length() < 200 && marca.equals(marcaSota) && avisos.containsKey(id)) { oyente.estado(id, true, "sin avisos nuevos"); return; }
                List<ClusterDx.Aviso> l = deSota(leer(url(id)), paises);
                avisos.put(id, l);
                marcaSota = marca;
                oyente.estado(id, true, l.size() + (l.size() == 1 ? " cima" : " cimas") + " en la última hora");
            } else {
                List<ClusterDx.Aviso> l = dePota(leer(url(id)), paises);
                avisos.put(id, l);
                oyente.estado(id, true, l.size() + (l.size() == 1 ? " parque" : " parques") + " en el aire");
            }
        } catch (Exception e) {
            oyente.estado(id, false, "sin conexión · se vuelve a probar en un minuto");
        }
    }

    private static final Map<String, String> CIMAS = new ConcurrentHashMap<>();

    /** El locator de una cima («HB/BE-123»): el aviso no lo trae. «» si no se sabe. Fuera del hilo de la pantalla. */
    static String locatorDeCima(String ref) {
        if (!ref.matches("[A-Z0-9]{1,4}/[A-Z0-9]{2}-[0-9]{3}")) return "";
        String g = CIMAS.get(ref);
        if (g != null) return g;
        try {
            String o = leer(url("CIMA") + ref);
            double la = numero(o, "latitude"), lo = numero(o, "longitude");
            g = campo(o, "locator");
            if (!g.matches("(?i)[A-R]{2}[0-9]{2}[A-X]{2}")) g = Double.isNaN(la) || Double.isNaN(lo) || Math.abs(la) >= 90 || Math.abs(lo) >= 180 ? "" : grid(la, lo);
            g = g.toUpperCase(Locale.ROOT);
            CIMAS.put(ref, g);
            return g;
        } catch (Exception e) { return ""; }
    }

    static String grid(double la, double lo) {
        double x = lo + 180, y = la + 90;
        int a = (int) (x / 20), b = (int) (y / 10), c = (int) (x % 20 / 2), d = (int) (y % 10), e = (int) (x % 2 * 12), f = (int) (y % 1 * 24);
        return "" + (char) ('A' + a) + (char) ('A' + b) + c + d + (char) ('A' + e) + (char) ('A' + f);
    }

    private static String leer(String donde) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(donde).openConnection();      // Android la pide comprimida: gasta pocos datos
        c.setConnectTimeout(12000);
        c.setReadTimeout(25000);
        c.setRequestProperty("Accept", "application/json");
        c.setRequestProperty("User-Agent", "Bitacora26-movil/" + MainActivity.VERSION + " (+https://bitacora26.es)");
        if (c.getResponseCode() != 200) throw new IOException("contesta " + c.getResponseCode());
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        } finally { c.disconnect(); }
    }

    // ------------------------------------------------------------------ leer cada lista
    private static final Pattern OBJETO = Pattern.compile("\\{[^{}]*\\}");

    /** El texto de un campo («» si no está o es null), con las letras escapadas (\\u00e9, \\n…) puestas bien. */
    static String campo(String o, String k) {
        Matcher m = Pattern.compile("\"" + k + "\"\\s*:\\s*\"").matcher(o);
        if (!m.find()) return "";
        StringBuilder r = new StringBuilder();
        for (int i = m.end(); i < o.length() && o.charAt(i) != '"'; i++) {      // a mano: con textos largos, la expresión regular puede agotar la memoria
            char c = o.charAt(i);
            if (c != '\\' || i + 1 >= o.length()) { r.append(c); continue; }
            char d = o.charAt(++i);
            if (d == 'u' && i + 4 < o.length()) { try { r.append((char) Integer.parseInt(o.substring(i + 1, i + 5), 16)); i += 4; } catch (NumberFormatException e) { r.append(d); } }
            else r.append(d == 'n' || d == 'r' || d == 't' ? ' ' : d);
        }
        return r.toString().replaceAll("\\s+", " ").trim();
    }

    /** Un número con o sin decimales, venga entre comillas o no; NaN = no está. */
    private static double numero(String o, String k) {
        Matcher m = Pattern.compile("\"" + k + "\"\\s*:\\s*\"?\\s*(-?\\d+(?:[.,]\\d+)?)").matcher(o);
        return m.find() ? Double.parseDouble(m.group(1).replace(',', '.')) : Double.NaN;
    }

    /** «2026-12-29T17:05:12», con o sin decimales, con Z, con +01:00 o sin nada (UTC). */
    static long hora(String t) {
        Matcher m = Pattern.compile("^(\\d{4}-\\d{2}-\\d{2})[T ](\\d{2}:\\d{2}(?::\\d{2})?)(?:\\.\\d+)?(Z|[+-]\\d{2}:?\\d{2})?$").matcher(t.trim());
        if (!m.find()) return 0;
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            long ms = f.parse(m.group(1) + " " + (m.group(2).length() == 5 ? m.group(2) + ":00" : m.group(2))).getTime();
            String z = m.group(3);
            if (z == null || z.equals("Z")) return ms;
            String n = z.replace(":", "");
            long min = Integer.parseInt(n.substring(1, 3)) * 60L + Integer.parseInt(n.substring(3, 5));
            return ms - (n.charAt(0) == '-' ? -min : min) * 60_000;
        } catch (Exception e) { return 0; }
    }

    static List<ClusterDx.Aviso> dePota(String json, ClusterDx.Paises paises) {
        List<ClusterDx.Aviso> l = new ArrayList<>();
        for (Matcher m = OBJETO.matcher(json); m.find(); ) {
            String o = m.group();
            String nombre = campo(o, "name").isEmpty() ? campo(o, "parkName") : campo(o, "name");
            nuevo(l, paises, campo(o, "activator"), numero(o, "frequency") * 1000, campo(o, "mode"), campo(o, "comments"), campo(o, "spotter"), "POTA", hora(campo(o, "spotTime")), campo(o, "reference"), nombre,
                    campo(o, "grid6").isEmpty() ? campo(o, "grid4") : campo(o, "grid6"));
        }
        return limpiar(l);
    }

    static List<ClusterDx.Aviso> deSota(String json, ClusterDx.Paises paises) {
        List<ClusterDx.Aviso> l = new ArrayList<>();
        for (Matcher m = OBJETO.matcher(json); m.find(); ) {
            String o = m.group(), ref = campo(o, "summitCode"), as = campo(o, "associationCode");
            if (!ref.contains("/") && !as.isEmpty()) ref = as + "/" + ref;      // hay listas que lo dan en dos trozos
            nuevo(l, paises, campo(o, "activatorCallsign"), numero(o, "frequency") * 1_000_000, campo(o, "mode"), campo(o, "comments"), campo(o, "callsign"), "SOTA", hora(campo(o, "timeStamp")), ref,
                    campo(o, "summitName").isEmpty() ? campo(o, "summitDetails") : campo(o, "summitName"), "");
        }
        return limpiar(l);
    }

    private static void nuevo(List<ClusterDx.Aviso> l, ClusterDx.Paises paises, String dx, double hz, String modo, String comentario, String avisa, String fuente, long ms, String ref, String lugar, String grid) {
        dx = dx.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9/]", "");
        if (dx.length() < 3 || ref.isEmpty() || ms <= 0) return;
        long f = Double.isNaN(hz) || hz < 100_000 ? 0 : Math.round(hz / 10) * 10;
        String banda = ClusterDx.banda(f);
        String[] pais = paises == null ? null : paises.de(dx, banda);
        String entidad = pais == null ? "" : pais[1];
        ClusterDx.Aviso a = new ClusterDx.Aviso(ms, f, dx, modo(modo, f, comentario), comentario, avisa.toUpperCase(Locale.ROOT), fuente, pais == null ? "" : pais[0], entidad,
                paises == null ? "" : paises.continente(entidad), banda);
        a.ref = ref.toUpperCase(Locale.ROOT);
        a.lugar = lugar;
        a.grid = grid.matches("(?i)[A-R]{2}[0-9]{2}([A-X]{2})?") ? grid.toUpperCase(Locale.ROOT) : "";
        l.add(a);
    }

    private static String modo(String m, long hz, String comentario) {
        m = m.toUpperCase(Locale.ROOT).trim();
        switch (m) {
            case "SSB": case "USB": case "LSB": case "PHONE": return "SSB";
            case "CW": case "FT8": case "FT4": case "RTTY": case "FM": case "AM": return m;
            case "": case "OTHER": case "DATA": case "DIGITAL": return ClusterDx.modo(hz, comentario);
            default: return "Otros digitales";      // PSK31, JS8, DV…
        }
    }

    private static final Pattern QRT = Pattern.compile("(?i)\\bqrt\\b");

    /** De cada estación en cada banda, lo último; y si lo último es que ha acabado (QRT), nada. */
    private static List<ClusterDx.Aviso> limpiar(List<ClusterDx.Aviso> l) {
        l.sort((x, y) -> Long.compare(y.ms, x.ms));
        Map<String, ClusterDx.Aviso> uno = new LinkedHashMap<>();
        Map<String, Long> acaba = new HashMap<>();
        for (ClusterDx.Aviso a : l) if (QRT.matcher(a.comentario).find()) { Long v = acaba.get(a.dx + "|" + a.ref); if (v == null || v < a.ms) acaba.put(a.dx + "|" + a.ref, a.ms); }
        for (ClusterDx.Aviso a : l) {
            Long fin = acaba.get(a.dx + "|" + a.ref);
            if (a.hz > 0 && (fin == null || a.ms > fin) && !uno.containsKey(a.dx + "|" + a.banda)) uno.put(a.dx + "|" + a.banda, a);
        }
        return new ArrayList<>(uno.values());
    }
}
