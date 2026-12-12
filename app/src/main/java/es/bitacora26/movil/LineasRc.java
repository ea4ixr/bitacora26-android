package es.bitacora26.movil;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Las líneas de los archivos del radioclub («disp_XXXXXXXXXXXXXXXX.txt»), tal como las escribe el PC
 * (Radioclub.java: v, t, k, f, del, d, dev, adm, s). Aquí solo se LEEN: el móvil todavía no escribe en el radioclub.
 *
 * Cada ordenador solo puede escribir en su propio archivo (lo comprueba el servidor), y el nombre del archivo
 * son las 16 primeras cifras del SHA-256 de su llave. Por eso una línea solo vale si su «dev» corresponde
 * al archivo donde está: así nadie puede hacerse pasar por otro.
 */
final class LineasRc {

    private LineasRc() { }

    /** Una línea ya leída. */
    static final class Linea {
        String tipo, clave, datos, dev;
        long f;
        boolean borrar;
    }

    /** Las 16 cifras del archivo que le toca a una llave: «disp_» + esto + «.txt». */
    static String huellaDe(String pub) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(pub.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", h[i] & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** «disp_0123456789abcdef.txt» → «0123456789abcdef» (o null si el nombre no es de un ordenador). */
    static String huellaDeArchivo(String nombre) {
        if (nombre == null || !nombre.startsWith("disp_") || !nombre.endsWith(".txt")) return null;
        String h = nombre.substring(5, nombre.length() - 4);
        return h.matches("[0-9a-f]{16}") ? h : null;
    }

    /**
     * Lee una línea del archivo «nombre». Devuelve null si no vale (vacía, rota, o escrita en el archivo de otro).
     * Solo se quedan los tipos que hacen falta aquí (los demás también devuelven null).
     */
    static Linea leer(String nombreArchivo, String texto, java.util.Set<String> tipos) {
        try {
            if (texto == null) return null;
            texto = texto.trim();
            if (texto.isEmpty()) return null;
            // Mirar el tipo antes de decodificar todo (el logo, por ejemplo, ocupa mucho)
            String t = valorRapido(texto, "t");
            if (t == null || !tipos.contains(t)) return null;
            SortedMap<String, String> m = decodificar(texto);
            Linea l = new Linea();
            l.tipo = m.get("t");
            l.clave = m.get("k");
            l.dev = m.get("dev");
            l.datos = m.get("d") == null ? "" : m.get("d");
            l.borrar = "1".equals(m.get("del"));
            l.f = Long.parseLong(m.get("f") == null ? "0" : m.get("f"));
            if (l.tipo == null || l.clave == null || l.clave.isEmpty() || l.dev == null || l.dev.isEmpty() || m.get("s") == null) return null;
            String h = huellaDeArchivo(nombreArchivo);
            if (h == null || !h.equals(huellaDe(l.dev))) return null;   // no es de quien escribe ese archivo
            return l;
        } catch (Exception e) {
            return null;
        }
    }

    private static String valorRapido(String linea, String k) throws Exception {
        String buscar = k + "=";
        int i = 0;
        while (i <= linea.length()) {
            int fin = linea.indexOf('&', i);
            if (fin < 0) fin = linea.length();
            if (linea.startsWith(buscar, i)) return URLDecoder.decode(linea.substring(i + buscar.length(), fin), "UTF-8");
            i = fin + 1;
        }
        return null;
    }

    /** Lo contrario de decodificar, igual que el PC (Radioclub.codificar): ordenado y con URLEncoder. */
    static String codificar(SortedMap<String, String> m) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : m.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(java.net.URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
                    .append(java.net.URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), "UTF-8"));
        }
        return sb.toString();
    }

    /** «clave=valor&clave=valor» (como el PC, con URLEncoder). */
    static SortedMap<String, String> decodificar(String s) throws Exception {
        SortedMap<String, String> m = new TreeMap<>();
        if (s == null || s.isEmpty()) return m;
        for (String par : s.split("&")) {
            int k = par.indexOf('=');
            if (k < 0) continue;
            m.put(URLDecoder.decode(par.substring(0, k), "UTF-8"), URLDecoder.decode(par.substring(k + 1), "UTF-8"));
        }
        return m;
    }

    /** Qué hacer con una línea que llega, sabiendo la hora de lo que ya hay de esa misma cosa (0 si no hay nada): como el PC, gana lo más nuevo. */
    static boolean sustituye(long fGuardada, long fNueva) {
        return fGuardada == 0 || fNueva >= fGuardada;
    }
}
