package es.bitacora26.movil;

import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Búsqueda en QRZ.com (XML), igual que en el PC, con la cuenta de QRZ del usuario. Nunca para banda CB. */
final class Qrz {

    private final SharedPreferences prefs;
    private String sesion;

    Qrz(SharedPreferences prefs) { this.prefs = prefs; }

    /** La cuenta de QRZ.com del PC (llega por el WiFi); si no, la que se haya escrito en el móvil. */
    // Como el PC: se busca con la cuenta general de QRZ.com (Servicios online → QRZ.com), que llega del PC por el WiFi
    String usuario() {
        String u = prefs.getString("qrzUsuario", "");
        Servicios s = new Servicios(prefs);
        if (u.isEmpty()) u = s.s("BUSCAR_QRZ_USER");
        return u.isEmpty() ? s.s("QRZ_USER") : u;
    }
    private String clave() {
        String c = prefs.getString("qrzClave", "");
        Servicios s = new Servicios(prefs);
        if (c.isEmpty()) c = s.s("BUSCAR_QRZ_PWD");
        return c.isEmpty() ? s.s("QRZ_PWD") : c;
    }

    /** Por qué no ha encontrado nada la última vez ("" si ha ido bien o simplemente no está). */
    volatile String ultimoError = "";

    /** 0.52: el país de un indicativo (lo pone la pantalla): para saber si un portable está fuera de su casa. */
    java.util.function.Function<String, String> pais = c -> "";

    boolean configurado() { return !usuario().isEmpty() && !clave().isEmpty(); }

    /** {nombre, qth, grid} si el indicativo está en QRZ.com; null si no está (o no se ha podido consultar). Fuera del hilo de la pantalla. */
    String[] buscar(String call) {
        ultimoError = "";
        if (call == null || call.trim().isEmpty()) return null;
        if (!configurado()) {   // sin QRZ.com: HamQTH, como el PC
            String[] h = buscarHamQth(call);
            if (h == null && ultimoError.isEmpty()) ultimoError = "no hay cuenta de QRZ.com ni de HamQTH (llegan del PC al sincronizar)";
            return h;
        }
        try {
            for (int intento = 0; intento < 2; intento++) {
                if (sesion == null || sesion.isEmpty()) {
                    String xml = get(servidorQrz + "/xml/current/?username=" + URLEncoder.encode(usuario(), "UTF-8")
                            + ";password=" + URLEncoder.encode(clave(), "UTF-8") + ";agent=Bitacora26-movil");
                    sesion = etiqueta(xml, "Key");
                    if (sesion.isEmpty()) { String e = etiqueta(xml, "Error"); ultimoError = "QRZ.com: " + (e.isEmpty() ? "no contesta" : e); return null; }
                }
                String xml = get(servidorQrz + "/xml/current/?s=" + sesion + ";callsign=" + URLEncoder.encode(call.trim(), "UTF-8"));
                if (xml.contains("Session Timeout") || xml.contains("Invalid session key")) { sesion = null; continue; }
                // 0.52, como el PC (2.64): la ficha de un portable (EA1QAB/P) viene a nombre del indicativo de casa; y si no viene, se pide la de casa
                String casa = Portable.casa(call), devuelto = etiqueta(xml, "call");
                if (!devuelto.equalsIgnoreCase(call.trim()) && (casa.isEmpty() || !devuelto.equalsIgnoreCase(casa)))
                    return casa.isEmpty() ? null : Portable.recorta(call, buscar(casa), pais);
                String nombre = (etiqueta(xml, "fname") + " " + etiqueta(xml, "name")).trim();
                String qth = etiqueta(xml, "qth");
                if (qth.isEmpty()) qth = etiqueta(xml, "addr2");
                return Portable.recorta(call, new String[]{nombre, qth, etiqueta(xml, "grid")}, pais);
            }
        } catch (Exception e) { ultimoError = "sin conexión con QRZ.com"; }
        return null;
    }

    /** HamQTH (gratis), con la cuenta de HamQTH del operador que llega del PC. */
    private String hamqthSesion;

    String[] buscarHamQth(String call) {
        Servicios s = new Servicios(prefs);
        String u = s.s("HAMQTH_USER"), p = s.s("HAMQTH_PWD");
        if (u.isEmpty() || p.isEmpty()) return null;
        try {
            for (int intento = 0; intento < 2; intento++) {
                if (hamqthSesion == null || hamqthSesion.isEmpty()) {
                    String xml = get(servidorHamQth + "/xml.php?u=" + URLEncoder.encode(u, "UTF-8") + "&p=" + URLEncoder.encode(p, "UTF-8"));
                    hamqthSesion = etiqueta(xml, "session_id");
                    if (hamqthSesion.isEmpty()) { ultimoError = "HamQTH: usuario o contraseña incorrectos"; return null; }
                }
                String xml = get(servidorHamQth + "/xml.php?id=" + URLEncoder.encode(hamqthSesion, "UTF-8") + "&callsign=" + URLEncoder.encode(call.trim(), "UTF-8") + "&prg=Bitacora26");
                String error = etiqueta(xml, "error");
                if (error.toLowerCase(java.util.Locale.ROOT).contains("session")) { hamqthSesion = null; continue; }
                if (!error.isEmpty() || !xml.contains("<search")) {
                    String casa = Portable.casa(call);      // 0.52
                    return casa.isEmpty() ? null : Portable.recorta(call, buscarHamQth(casa), pais);
                }
                String nombre = etiqueta(xml, "adr_name");
                if (nombre.isEmpty()) nombre = etiqueta(xml, "nick");
                String qth = etiqueta(xml, "qth");
                if (qth.isEmpty()) qth = etiqueta(xml, "adr_city");
                return Portable.recorta(call, new String[]{nombre, qth, etiqueta(xml, "grid")}, pais);
            }
        } catch (Exception e) { ultimoError = "sin conexión con HamQTH"; }
        return null;
    }

    /** Comprueba el usuario y la contraseña de QRZ.com. Devuelve null si valen, o el motivo. */
    String probar() {
        sesion = null;
        try {
            String xml = get(servidorQrz + "/xml/current/?username=" + URLEncoder.encode(usuario(), "UTF-8")
                    + ";password=" + URLEncoder.encode(clave(), "UTF-8") + ";agent=Bitacora26-movil");
            sesion = etiqueta(xml, "Key");
            if (!sesion.isEmpty()) return null;
            String e = etiqueta(xml, "Error");
            return e.isEmpty() ? "QRZ.com no ha contestado" : e;
        } catch (Exception e) {
            return "Sin conexión con QRZ.com";
        }
    }

    /** Solo para las pruebas: otra dirección en vez de las de verdad. */
    static String servidorQrz = "https://xmldata.qrz.com", servidorHamQth = "https://www.hamqth.com";

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "Bitacora26-movil/" + MainActivity.VERSION);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String etiqueta(String xml, String tag) {
        Matcher m = Pattern.compile("<" + tag + ">(.*?)</" + tag + ">", Pattern.DOTALL).matcher(xml);
        return m.find() ? m.group(1).trim() : "";
    }
}
