package es.bitacora26.movil;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bajar las confirmaciones de eQSL, LoTW y QRZ.com directamente desde el móvil, como ConfirmacionesOnline del PC
 * (mismas direcciones y mismas reglas), pero SOLO la confirmación: no se bajan tarjetas QSL (Javier, 10-dic-2026).
 * No pasa por bitacora26.es. Sin nada de Android: se puede probar en el ordenador.
 */
final class Confirmar {
    private Confirmar() { }

    static String agente = "Bitacora26-movil";

    /** Una confirmación: indicativo (parte principal), banda en minúsculas y minuto UTC del contacto. */
    static final class Conf {
        final String call, banda;
        final long minuto;
        Conf(String call, String banda, long minuto) { this.call = call; this.banda = banda; this.minuto = minuto; }
    }

    /** eQSL: las QSL recibidas desde esa fecha (aaaammdd). */
    static List<Conf> eqsl(String usr, String pwd, String nick, String desde) throws Exception {
        String url = "https://www.eqsl.cc/qslcard/DownloadInBox.cfm?UserName=" + enc(usr) + "&Password=" + enc(pwd)
                + "&RcvdSince=" + desde + (nick == null || nick.isEmpty() ? "" : "&QTHNickname=" + enc(nick));
        String html = get(url);
        String l = html.toLowerCase(Locale.ROOT);
        if (l.contains("no such username") || l.contains("password incorrect")) throw new Exception("el usuario o la contraseña no coinciden");
        Matcher a = Pattern.compile("(?i)href=\"?([^\" >]+\\.adi)").matcher(html);
        if (a.find()) {
            String enlace = a.group(1);
            return confs(leerAdif(get(enlace.startsWith("http") ? enlace : "https://www.eqsl.cc/qslcard/" + enlace.replaceFirst("^\\.?/", ""))), false);
        }
        if (l.contains("no log entries") || l.contains("you have no")) return new ArrayList<>();
        throw new Exception("eQSL no ha dado la lista");
    }

    /** LoTW: las confirmaciones desde esa fecha (aaaa-mm-dd). Solo hace falta el usuario y la contraseña de la web, no TQSL. */
    static List<Conf> lotw(String usr, String pwd, String desde) throws Exception {
        String adi = get("https://lotw.arrl.org/lotwuser/lotwreport.adi?login=" + enc(usr) + "&password=" + enc(pwd)
                + "&qso_query=1&qso_qsl=yes&qso_qsldetail=no&qso_qslsince=" + desde);
        if (!adi.toLowerCase(Locale.ROOT).contains("<eoh>")) throw new Exception("LoTW no ha aceptado el usuario o la contraseña");
        return confs(leerAdif(adi), true);
    }

    /** Para «Probar» la cuenta de LoTW: null = bien. */
    static String probarLotw(String usr, String pwd) {
        if (usr.isEmpty() || pwd.isEmpty()) return "faltan el usuario o la contraseña";
        try {
            String r = get("https://lotw.arrl.org/lotwuser/lotwreport.adi?login=" + enc(usr) + "&password=" + enc(pwd)
                    + "&qso_query=1&qso_qsl=yes&qso_qslsince=2999-01-01");
            if (r.contains("<eoh>") || r.toLowerCase(Locale.ROOT).contains("arrl logbook of the world")) return null;
            return "el usuario o la contraseña no coinciden";
        } catch (Exception e) {
            return "sin conexión con LoTW";
        }
    }

    /** QRZ.com: los contactos que el logbook da por confirmados, hechos entre esas fechas (aaaa-mm-dd), de 250 en 250. */
    static List<Conf> qrz(String key, String desde, String hasta) throws Exception {
        List<Conf> r = new ArrayList<>();
        long despuesDe = 0;
        String entre = desde == null ? "" : ",BETWEEN:" + desde + "+" + hasta;
        for (int vuelta = 0; vuelta < 40; vuelta++) {
            String resp = post("https://logbook.qrz.com/api", "KEY=" + enc(key) + "&ACTION=FETCH&OPTION=" + enc("STATUS:CONFIRMED,MAX:250,AFTERLOGID:" + despuesDe + entre));
            Map<String, String> res = new HashMap<>();
            for (String par : resp.split("&(?=[A-Z_]+=)")) {
                int i = par.indexOf('=');
                if (i > 0) res.put(par.substring(0, i), URLDecoder.decode(par.substring(i + 1), "UTF-8"));
            }
            if (!"OK".equals(res.get("RESULT"))) {
                String razon = res.containsKey("REASON") ? res.get("REASON") : "";
                if (razon.toLowerCase(Locale.ROOT).contains("no log entries") || "0".equals(res.get("COUNT"))) break;
                throw new Exception(razon.isEmpty() ? "QRZ.com no ha contestado bien" : razon);
            }
            String adif = (res.containsKey("ADIF") ? res.get("ADIF") : "").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
            List<Map<String, String>> regs = leerAdif(adif);
            if (regs.isEmpty()) break;
            for (Map<String, String> reg : regs) {
                try { despuesDe = Math.max(despuesDe, Long.parseLong(valor(reg, "app_qrzlog_logid", "0").trim())); } catch (Exception ignored) { }
                Conf c = conf(reg);
                if (c != null) r.add(c);
            }
            if (regs.size() < 250 || despuesDe == 0) break;
        }
        return r;
    }

    // ------------------------------------------------------------------ piezas (copiadas del PC)

    private static List<Conf> confs(List<Map<String, String>> regs, boolean soloRecibidas) {
        List<Conf> r = new ArrayList<>();
        for (Map<String, String> reg : regs) {
            if (soloRecibidas && !"Y".equalsIgnoreCase(valor(reg, "qsl_rcvd", "Y"))) continue;
            Conf c = conf(reg);
            if (c != null) r.add(c);
        }
        return r;
    }

    private static String valor(Map<String, String> m, String k, String porDefecto) { return m.containsKey(k) ? m.get(k) : porDefecto; }

    static Conf conf(Map<String, String> r) {
        String call = baseIndicativo(valor(r, "call", "").trim().toUpperCase(Locale.ROOT));
        String banda = valor(r, "band", "").trim().toLowerCase(Locale.ROOT);
        String fecha = valor(r, "qso_date", "").trim(), hora = valor(r, "time_on", "").trim();
        if (call.isEmpty() || banda.isEmpty() || fecha.length() < 8 || hora.length() < 4) return null;
        try {
            return new Conf(call, banda, minutoUtc(Integer.parseInt(fecha.substring(0, 4)), Integer.parseInt(fecha.substring(4, 6)),
                    Integer.parseInt(fecha.substring(6, 8)), Integer.parseInt(hora.substring(0, 2)), Integer.parseInt(hora.substring(2, 4))));
        } catch (Exception e) {
            return null;
        }
    }

    static long minutoUtc(int an, int mes, int dia, int h, int min) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        c.clear();
        c.set(an, mes - 1, dia, h, min, 0);
        return c.getTimeInMillis() / 60000;
    }

    /** Minuto UTC de un contacto del móvil (fecha dd/MM/aaaa, hora HH:mm), o -1. */
    static long minutoDe(String fecha, String hora) {
        try {
            return minutoUtc(Integer.parseInt(fecha.substring(6, 10)), Integer.parseInt(fecha.substring(3, 5)), Integer.parseInt(fecha.substring(0, 2)),
                    Integer.parseInt(hora.substring(0, 2)), Integer.parseInt(hora.substring(3, 5)));
        } catch (Exception e) {
            return -1;
        }
    }

    /** La parte principal del indicativo (EA8/DL1ABC/P → DL1ABC), como baseIndicativo del PC. */
    static String baseIndicativo(String ind) {
        String r = "";
        if (ind == null) return r;
        String t = java.text.Normalizer.normalize(ind, java.text.Normalizer.Form.NFD).replaceAll("[^\\p{ASCII}]", "").toUpperCase(Locale.ROOT)
                .replaceAll("[^A-Z0-9/]", "");
        for (String p : t.split("/")) if (p.length() > r.length()) r = p;
        return r;
    }

    /** Registros de un texto ADIF, con los nombres de campo en minúsculas. */
    static List<Map<String, String>> leerAdif(String adi) {
        List<Map<String, String>> regs = new ArrayList<>();
        int i = adi.toLowerCase(Locale.ROOT).indexOf("<eoh>");
        i = i < 0 ? 0 : i + 5;
        Map<String, String> actual = new HashMap<>();
        Matcher m = Pattern.compile("<([A-Za-z0-9_]+)(?::(\\d+)(?::[A-Za-z])?)?>").matcher(adi);
        while (m.find(i)) {
            String campo = m.group(1).toLowerCase(Locale.ROOT);
            i = m.end();
            if (campo.equals("eor")) { if (!actual.isEmpty()) regs.add(actual); actual = new HashMap<>(); continue; }
            if (m.group(2) == null) continue;
            int n = Integer.parseInt(m.group(2));
            int fin = Math.min(adi.length(), i + n);
            actual.put(campo, adi.substring(i, fin));
            i = fin;
        }
        return regs;
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(90000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", agente);
        return leer(c);
    }

    private static String post(String url, String cuerpo) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("User-Agent", agente);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream o = c.getOutputStream()) { o.write(cuerpo.getBytes(StandardCharsets.UTF_8)); }
        return leer(c);
    }

    private static String leer(HttpURLConnection c) throws Exception {
        int codigo = c.getResponseCode();
        InputStream in = codigo >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (in != null) { byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0) bo.write(b, 0, n); in.close(); }
        return new String(bo.toByteArray(), StandardCharsets.ISO_8859_1);
    }
}
