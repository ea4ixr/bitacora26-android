package es.bitacora26.movil;

import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Subir cada contacto a los servicios online con las cuentas que pasa el PC (las mismas que en Mi Estación → Servicios online),
 * exactamente como lo hace el PC: QRZ.com, eQSL, Club Log, HRDLog y HamQTH. LoTW no: lo firma TQSL en el PC.
 * En CB no se sube nada (no hay logbook online de CB y QRZ.com no se usa en CB).
 */
final class Servicios {

    private final SharedPreferences prefs;

    Servicios(SharedPreferences prefs) { this.prefs = prefs; }

    /** Si el móvil está emparejado con un PC, las cuentas son las del PC (llegan al sincronizar); si no, las puestas en el móvil. */
    boolean delPc() {
        try { return new JSONObject(prefs.getString("wifiPcs", "{}")).length() > 0; } catch (Exception e) { return false; }
    }

    JSONObject datos() {
        try { return new JSONObject(prefs.getString(delPc() ? "servicios" : "serviciosMovil", "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    /**
     * Guarda lo cambiado aquí. Sin PC (ni tablet que haga de PC): solo en este aparato. Emparejado: se usa ya aquí y se
     * manda al PC en la siguiente sincronización (y del PC a sus otros ordenadores).
     */
    void guardar(JSONObject nuevos) {
        try {
            if (!delPc()) { prefs.edit().putString("serviciosMovil", nuevos.toString()).apply(); return; }
            JSONObject actual = datos(), cambios = new JSONObject(prefs.getString("serviciosCambios", "{}"));
            for (java.util.Iterator<String> it = nuevos.keys(); it.hasNext(); ) {
                String k = it.next(), v = nuevos.optString(k, "");
                if (v.equals(actual.optString(k, ""))) continue;
                actual.put(k, v);
                cambios.put(k, v);
            }
            prefs.edit().putString("servicios", actual.toString()).putString("serviciosCambios", cambios.toString()).apply();
        } catch (Exception ignored) { }
    }

    /** Lo cambiado aquí que aún no ha llegado al PC (o al aparato que hace de PC). */
    JSONObject cambiosPendientes() {
        try { return new JSONObject(prefs.getString("serviciosCambios", "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    void cambiosEntregados() { prefs.edit().putString("serviciosCambios", "{}").apply(); }

    // ------------------------------------------------------------------ probar cada cuenta (null = funciona)

    String probarQrzApi() {
        String key = s("QRZ_API_KEY");
        if (key.isEmpty()) return "falta la API Key";
        try {
            String b = enviar("https://logbook.qrz.com/api", formulario("KEY", key, "ACTION", "STATUS"))[1];
            if (b.contains("RESULT=OK")) return null;
            Matcher m = Pattern.compile("REASON=([^&]*)").matcher(b);
            return m.find() ? URLDecoder.decode(m.group(1), "UTF-8") : recorta(b);
        } catch (Exception e) { return "sin conexión con QRZ.com"; }
    }

    String probarEqsl() {
        String usr = s("EQSL_USER"), pwd = datos().optString("EQSL_PWD", "");
        if (usr.isEmpty() || pwd.isEmpty()) return "faltan el usuario o la contraseña";
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("https://www.eqsl.cc/qslcard/DownloadInBox.cfm?UserName=" + URLEncoder.encode(usr, "UTF-8")
                    + "&Password=" + URLEncoder.encode(pwd, "UTF-8") + "&RcvdSince=21000101").openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) { byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0) bo.write(b, 0, n); }
            String b = new String(bo.toByteArray(), StandardCharsets.UTF_8);
            if (b.contains("No such Username/Password") || b.contains("Password incorrect")) return "usuario o contraseña incorrectos";
            return null;
        } catch (Exception e) { return "sin conexión con eQSL"; }
    }

    String probarHamQth() {
        String u = s("HAMQTH_USER"), p = s("HAMQTH_PWD");
        if (u.isEmpty() || p.isEmpty()) return "faltan el usuario o la contraseña";
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("https://www.hamqth.com/xml.php?u=" + URLEncoder.encode(u, "UTF-8") + "&p=" + URLEncoder.encode(p, "UTF-8")).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) { byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0) bo.write(b, 0, n); }
            return new String(bo.toByteArray(), StandardCharsets.UTF_8).contains("<session_id>") ? null : "usuario o contraseña incorrectos";
        } catch (Exception e) { return "sin conexión con HamQTH"; }
    }

    String s(String clave) { return datos().optString(clave, "").trim(); }

    private boolean activo(String clave) { return "1".equals(s(clave)); }

    /** Qué servicios suben solos (para enseñarlo en Más). */
    List<String> activos() {
        List<String> r = new ArrayList<>();
        if (activo("QRZ_SUBIR_AUTO")) r.add("QRZ.com");
        if (activo("EQSL_SUBIR_AUTO")) r.add("eQSL");
        if (activo("CLUBLOG_SUBIR_AUTO")) r.add("Club Log");
        if (activo("HRDLOG_SUBIR_AUTO")) r.add("HRDLog");
        if (activo("HAMQTH_SUBIR_AUTO")) r.add("HamQTH");
        return r;
    }

    /**
     * Sube el contacto a los servicios activos. Devuelve {lo subido bien separado por comas, errores (o "")}.
     * Si alguno falla, el PC lo subirá con «Actualizar contactos» (los servicios no duplican).
     */
    String[] subir(Db.Qso q, String miGrid) {
        List<String> bien = new ArrayList<>(), mal = new ArrayList<>();
        if ("CB".equalsIgnoreCase(q.banda)) return new String[]{"", ""};
        String est = q.operador == null ? "" : q.operador;
        intentar("QRZ_SUBIR_AUTO", "QRZ", () -> subirQrz(q, est, miGrid), bien, mal);
        intentar("EQSL_SUBIR_AUTO", "EQSL", () -> subirEqsl(q, miGrid), bien, mal);
        intentar("CLUBLOG_SUBIR_AUTO", "CLUBLOG", () -> subirClubLog(q, est, miGrid), bien, mal);
        intentar("HRDLOG_SUBIR_AUTO", "HRDLOG", () -> subirHrdLog(q, miGrid), bien, mal);
        intentar("HAMQTH_SUBIR_AUTO", "HAMQTH", () -> subirHamQth(q, est, miGrid), bien, mal);
        return new String[]{mal.isEmpty() ? String.join(",", bien) : "", String.join(" · ", mal)};
    }

    private interface Subida { String hacer() throws Exception; }

    private void intentar(String clave, String nombre, Subida s, List<String> bien, List<String> mal) {
        if (!activo(clave)) return;
        String e;
        try { e = s.hacer(); } catch (Exception ex) { e = "sin conexión"; }
        if (e == null) bien.add(nombre); else mal.add(nombre + ": " + e);
    }

    // ------------------------------------------------------------------ el contacto en ADIF (igual que registroAdif del PC)

    static String sinTildes(String t) {
        return Normalizer.normalize(t == null ? "" : t, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    static String registroAdif(Db.Qso q, String estacion, String extra, String miGrid) {
        StringBuilder sb = new StringBuilder();
        java.util.function.BiConsumer<String, String> campo = (n, v) -> {
            if (v == null) return;
            v = sinTildes(v).trim();
            if (v.isEmpty()) return;
            sb.append('<').append(n).append(':').append(v.length()).append('>').append(v).append(' ');
        };
        campo.accept("CALL", q.indicativo);
        String[] f = q.fecha.split("/");
        if (f.length == 3) campo.accept("QSO_DATE", f[2] + f[1] + f[0]);
        String h = q.hora.replace(":", "");
        if (h.length() == 4) h += "00";
        campo.accept("TIME_ON", h);
        campo.accept("BAND", q.banda.toLowerCase(Locale.ROOT));
        campo.accept("FREQ", Frecuencia.adif(q.freq));
        String modo = q.modo.toUpperCase(Locale.ROOT);
        if (modo.equals("LSB") || modo.equals("USB")) { campo.accept("MODE", "SSB"); campo.accept("SUBMODE", modo); }
        else if (modo.equals("FT4")) { campo.accept("MODE", "MFSK"); campo.accept("SUBMODE", "FT4"); }
        else campo.accept("MODE", modo);
        campo.accept("RST_SENT", q.rstS);
        campo.accept("RST_RCVD", q.rstR);
        campo.accept("NAME", q.nombre);
        campo.accept("QTH", q.qth);
        campo.accept("GRIDSQUARE", q.grid);
        campo.accept("STATION_CALLSIGN", estacion);
        if (q.operador != null && !q.operador.isEmpty() && !q.operador.equals(estacion)) campo.accept("OPERATOR", q.operador);
        campo.accept("MY_GRIDSQUARE", miGrid);
        if (extra != null) sb.append(extra);
        return sb.toString();
    }

    // ------------------------------------------------------------------ cada servicio (copiado del PC)

    private static String formulario(String... pares) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i + 1 < pares.length; i += 2) {
            if (sb.length() > 0) sb.append('&');
            sb.append(URLEncoder.encode(pares[i], "UTF-8")).append('=').append(URLEncoder.encode(pares[i + 1], "UTF-8"));
        }
        return sb.toString();
    }

    private static String[] enviar(String url, String cuerpo) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
        c.setRequestProperty("User-Agent", "Bitacora26-movil/" + MainActivity.VERSION);
        try (OutputStream o = c.getOutputStream()) { o.write(cuerpo.getBytes(StandardCharsets.UTF_8)); }
        int codigo = c.getResponseCode();
        InputStream in = codigo >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (in != null) { byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0) bo.write(b, 0, n); in.close(); }
        return new String[]{String.valueOf(codigo), new String(bo.toByteArray(), StandardCharsets.UTF_8)};
    }

    private static String recorta(String t) {
        t = t == null ? "" : t.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
        return t.length() > 120 ? t.substring(0, 120) + "…" : t;
    }

    private String subirQrz(Db.Qso q, String est, String miGrid) throws Exception {
        String key = s("QRZ_API_KEY"), forzado = s("QRZ_FORZAR_INDICATIVO");
        if (key.isEmpty()) return "falta la API Key";
        String estacion = forzado.isEmpty() ? est : forzado;
        String b = enviar("https://logbook.qrz.com/api", formulario("KEY", key, "ACTION", "INSERT", "ADIF", registroAdif(q, estacion, null, miGrid)))[1];
        if (b.contains("RESULT=OK") || b.contains("RESULT=REPLACE")) return null;
        Matcher m = Pattern.compile("REASON=([^&]*)").matcher(b);
        String motivo = m.find() ? URLDecoder.decode(m.group(1), "UTF-8") : recorta(b);
        return motivo.toLowerCase(Locale.ROOT).contains("duplicate") ? null : motivo;
    }

    private String subirEqsl(Db.Qso q, String miGrid) throws Exception {
        String usr = s("EQSL_USER"), pwd = datos().optString("EQSL_PWD", "");
        if (usr.isEmpty() || pwd.isEmpty()) return "faltan el usuario o la contraseña";
        String nick = s("EQSL_QTH_NICK");
        String extra = "<EQSL_USER:" + usr.length() + ">" + usr + " <EQSL_PSWD:" + pwd.length() + ">" + pwd + " "
                + (nick.isEmpty() ? "" : "<APP_EQSL_QTH_NICKNAME:" + nick.length() + ">" + nick + " ");
        String adif = "Bitacora 26 <ADIF_VER:5>3.1.4 <EOH> " + registroAdif(q, usr, extra, miGrid);
        String b = enviar("https://www.eqsl.cc/qslcard/importADIF.cfm", formulario("ADIFData", adif))[1];
        if (b.contains("1 out of 1 records added") || b.toLowerCase(Locale.ROOT).contains("duplicate")) return null;
        Matcher m = Pattern.compile("(Error:[^<]*|Warning:[^<]*)").matcher(b);
        return m.find() ? recorta(m.group(1)) : recorta(b);
    }

    /** Club Log: como en el PC, a través de la pasarela de bitacora26.es (la clave de programa no va dentro de la app). */
    private String subirClubLog(Db.Qso q, String est, String miGrid) throws Exception {
        String mail = s("CLUBLOG_EMAIL"), pwd = datos().optString("CLUBLOG_PWD", ""), call = s("CLUBLOG_CALL");
        if (mail.isEmpty() || pwd.isEmpty()) return "faltan el e-mail o la contraseña";
        if (call.isEmpty()) call = est;
        String[] r = enviar("https://bitacora26.es/api/clublog", formulario("email", mail, "password", pwd, "callsign", call, "adif", registroAdif(q, call, null, miGrid)));
        if (r[0].equals("200")) return null;
        if (r[0].equals("502") || r[0].equals("503")) return "no se puede llegar a Club Log ahora mismo";
        return recorta(r[1]);
    }

    private String subirHrdLog(Db.Qso q, String miGrid) throws Exception {
        String usr = s("HRDLOG_USER"), code = s("HRDLOG_CODE");
        if (usr.isEmpty() || code.isEmpty()) return "faltan el usuario o el código de subida";
        String b = enviar("https://robot.hrdlog.net/NewEntry.aspx", formulario("Callsign", usr, "Code", code, "App", "Bitacora 26", "ADIFData", registroAdif(q, usr, null, miGrid)))[1];
        if (b.contains("<insert>1</insert>") || b.contains("<insert>0")) return null;
        Matcher m = Pattern.compile("<error>(.*?)</error>", Pattern.DOTALL).matcher(b);
        if (m.find()) { String e = recorta(m.group(1)); return e.toLowerCase(Locale.ROOT).contains("duplicat") ? null : e; }
        return recorta(b);
    }

    private String subirHamQth(Db.Qso q, String est, String miGrid) throws Exception {
        String usr = s("HAMQTH_USER"), pwd = s("HAMQTH_PWD"), call = s("HAMQTH_CALL");
        if (usr.isEmpty() || pwd.isEmpty()) return "faltan el usuario o la contraseña";
        if (call.isEmpty()) call = est;
        String[] r = enviar("https://www.hamqth.com/qso_realtime.php",
                formulario("u", usr, "p", pwd, "c", call, "prg", "Bitacora26", "cmd", "insert", "adif", registroAdif(q, call, null, miGrid)));
        if (r[0].equals("200")) return null;
        String b = recorta(r[1]);
        return b.toLowerCase(Locale.ROOT).contains("already") || b.toLowerCase(Locale.ROOT).contains("duplicate") ? null : b;
    }
}
