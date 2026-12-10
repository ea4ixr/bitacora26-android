package es.bitacora26.movil;

import android.content.SharedPreferences;
import android.os.Build;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Sincronizar con el PC por el WiFi de casa, sin servidor (lo atiende SyncWifi en el programa del PC).
 * Emparejar una vez con el código que enseña el PC; después todo va cifrado con la clave que dio el PC (AES-GCM).
 * Se pueden emparejar varios PC (el de casa y el portátil): se sincroniza con el que esté en la red.
 */
final class Wifi {

    static final int PUERTO = 26026, PUERTO_BUSCAR = 26027;
    private static final SecureRandom AZAR = new SecureRandom();
    private final SharedPreferences prefs;
    private final Db db;
    private final Nube nube;   // solo para la marca de este móvil (la misma en todas las líneas)

    Wifi(SharedPreferences prefs, Db db, Nube nube) { this.prefs = prefs; this.db = db; this.nube = nube; }

    // ------------------------------------------------------------------ PC emparejados: "pcs" = JSON {equipo: {secreto, ip, op, cursor}}

    JSONObject pcs() {
        try { return new JSONObject(prefs.getString("wifiPcs", "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    private void guardarPcs(JSONObject p) { prefs.edit().putString("wifiPcs", p.toString()).apply(); }

    /** En la próxima sincronización se trae otra vez todo el LOG de cada PC (para tener los datos completos de las actividades). */
    void traerTodoOtraVez() {
        try {
            JSONObject t = pcs();
            for (java.util.Iterator<String> it = t.keys(); it.hasNext(); ) t.getJSONObject(it.next()).put("completo", true);
            guardarPcs(t);
        } catch (Exception ignored) { }
    }

    boolean emparejado() { return pcs().length() > 0; }

    void olvidar(String equipo) {
        JSONObject p = pcs();
        p.remove(equipo);
        guardarPcs(p);
    }

    // ------------------------------------------------------------------ buscar el PC en la red

    /** Pregunta a toda la red de casa «¿hay algún Bitácora 26?». Devuelve las direcciones que contestan (ip|equipo). */
    static List<String> buscar() {
        List<String> r = new ArrayList<>();
        try (DatagramSocket ds = new DatagramSocket()) {
            ds.setBroadcast(true);
            ds.setSoTimeout(700);
            byte[] q = "B26?".getBytes(StandardCharsets.UTF_8);
            for (int vez = 0; vez < 2 && r.isEmpty(); vez++) {
                ds.send(new DatagramPacket(q, q.length, InetAddress.getByName("255.255.255.255"), PUERTO_BUSCAR));
                long hasta = System.currentTimeMillis() + 1500;
                while (System.currentTimeMillis() < hasta) {
                    try {
                        byte[] buf = new byte[256];
                        DatagramPacket p = new DatagramPacket(buf, buf.length);
                        ds.receive(p);
                        String m = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
                        if (!m.startsWith("B26!")) continue;
                        String eq = m.contains("|") ? m.substring(m.indexOf('|') + 1) : "PC";
                        String x = p.getAddress().getHostAddress() + "|" + eq;
                        if (!r.contains(x)) r.add(x);
                    } catch (java.net.SocketTimeoutException t) { break; }
                }
            }
        } catch (Exception ignored) { }
        return r;
    }

    // ------------------------------------------------------------------ cifrado (igual que el PC)

    static byte[] claveDeCodigo(String cod, byte[] sal) throws Exception {
        String c = cod.toUpperCase().replaceAll("[^A-Z0-9]", "");
        SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        return f.generateSecret(new PBEKeySpec(c.toCharArray(), sal, 120_000, 256)).getEncoded();
    }

    static String cifrar(byte[] clave, String texto) throws Exception {
        byte[] iv = new byte[12];
        AZAR.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(clave, "AES"), new GCMParameterSpec(128, iv));
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bo)) { gz.write(texto.getBytes(StandardCharsets.UTF_8)); }
        byte[] ct = c.doFinal(bo.toByteArray());
        byte[] todo = new byte[12 + ct.length];
        System.arraycopy(iv, 0, todo, 0, 12);
        System.arraycopy(ct, 0, todo, 12, ct.length);
        return Base64.encodeToString(todo, Base64.NO_WRAP);
    }

    static String descifrar(byte[] clave, String b64) throws Exception {
        byte[] todo = Base64.decode(b64, Base64.DEFAULT);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(clave, "AES"), new GCMParameterSpec(128, todo, 0, 12));
        byte[] gz = c.doFinal(todo, 12, todo.length - 12);
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz))) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static JSONObject post(String ip, String ruta, JSONObject cuerpo, int espera) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://" + ip + ":" + PUERTO + ruta).openConnection();
        c.setConnectTimeout(3000);
        c.setReadTimeout(espera);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try (OutputStream o = c.getOutputStream()) { o.write(cuerpo.toString().getBytes(StandardCharsets.UTF_8)); }
        int codigo = c.getResponseCode();
        InputStream in = codigo >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        if (in != null) { byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) bo.write(buf, 0, n); in.close(); }
        JSONObject r;
        try { r = new JSONObject(new String(bo.toByteArray(), StandardCharsets.UTF_8)); } catch (Exception e) { r = new JSONObject(); }
        r.put("_codigo", codigo);
        return r;
    }

    // ------------------------------------------------------------------ emparejar

    /** Empareja con el PC de esa dirección usando el código de su pantalla. Devuelve el nombre del PC o lanza el error. */
    String emparejar(String ip, String codigo) throws Exception {
        byte[] sal = new byte[16];
        AZAR.nextBytes(sal);
        byte[] kc = claveDeCodigo(codigo, sal);
        JSONObject d = new JSONObject();
        d.put("nombre", "MÓVIL " + Build.MANUFACTURER.toUpperCase() + " " + Build.MODEL.toUpperCase());
        d.put("t", System.currentTimeMillis());
        JSONObject p = new JSONObject();
        p.put("id", nube.marca());
        p.put("sal", Base64.encodeToString(sal, Base64.NO_WRAP));
        p.put("c", cifrar(kc, d.toString()));
        JSONObject r = post(ip, "/b26/emparejar", p, 20000);
        if (r.getInt("_codigo") != 200) throw new Exception(r.optString("error", "El PC no contesta"));
        JSONObject x = new JSONObject(descifrar(kc, r.getString("c")));
        String equipo = x.optString("equipo", "PC");
        JSONObject pc = new JSONObject();
        pc.put("secreto", x.getString("secreto"));
        pc.put("ip", ip);
        pc.put("op", x.optString("op", ""));
        pc.put("cursor", 0);
        pc.put("completo", true);   // la primera vez se trae todo el LOG
        JSONObject todos = pcs();
        todos.put(equipo, pc);
        guardarPcs(todos);
        return equipo;
    }

    // ------------------------------------------------------------------ sincronizar

    /** Resultado de una sincronización: con qué PC, enviados y recibidos. null en pc = no se ha encontrado ninguno. */
    static final class Resultado { String pc; int enviados, recibidos; }

    /** Busca un PC emparejado en la red y se pone al día con él. Fuera del hilo de la pantalla. */
    Resultado sincronizar(String op) throws Exception {
        Resultado res = new Resultado();
        JSONObject todos = pcs();
        if (todos.length() == 0) return res;
        // Primero en la dirección de la última vez; si no contesta, se busca en la red
        List<String[]> candidatos = new ArrayList<>();
        for (Iterator<String> it = todos.keys(); it.hasNext(); ) {
            String eq = it.next();
            candidatos.add(new String[]{eq, todos.getJSONObject(eq).optString("ip", "")});
        }
        boolean buscado = false;
        for (int vuelta = 0; vuelta < 2; vuelta++) {
            for (String[] c : candidatos) {
                if (c[1].isEmpty()) continue;
                try {
                    if (sincronizarCon(c[0], c[1], op, res)) { res.pc = c[0]; return res; }
                } catch (java.net.ConnectException | java.net.SocketTimeoutException | java.net.NoRouteToHostException e) {
                    // no está en esa dirección
                }
            }
            if (buscado) break;
            buscado = true;
            List<String> vistos = buscar();
            if (vistos.isEmpty()) return res;
            for (String v : vistos) {
                String ip = v.substring(0, v.indexOf('|')), eq = v.substring(v.indexOf('|') + 1);
                for (String[] c : candidatos) if (c[0].equals(eq)) c[1] = ip;   // el PC ha cambiado de dirección
            }
        }
        return res;
    }

    private boolean sincronizarCon(String equipo, String ip, String op, Resultado res) throws Exception {
        JSONObject todos = pcs();
        JSONObject pc = todos.getJSONObject(equipo);
        byte[] clave = Base64.decode(pc.getString("secreto"), Base64.DEFAULT);
        boolean completo = pc.optBoolean("completo", false);
        long ack = pc.optLong("cursor", 0);
        for (int vuelta = 0; vuelta < 30; vuelta++) {
            List<Object[]> pend = db.pendientes();
            JSONArray lineas = new JSONArray();
            List<Long> ids = new ArrayList<>();
            for (Object[] p : pend) { lineas.put(p[1]); ids.add((Long) p[0]); }
            JSONObject d = new JSONObject();
            d.put("t", siguienteT());
            d.put("ack", ack);
            d.put("lineas", lineas);
            d.put("completo", completo);
            d.put("hashcb", prefs.getString("hashCb", ""));
            JSONObject cambios = new Servicios(prefs).cambiosPendientes();
            if (cambios.length() > 0) d.put("cambios", cambios);   // cuentas cambiadas en este aparato
            JSONObject p = new JSONObject();
            p.put("id", nube.marca());
            p.put("c", cifrar(clave, d.toString()));
            JSONObject r = post(ip, "/b26/sync", p, 60000);
            int cod = r.getInt("_codigo");
            if (cod == 403 && r.optBoolean("desemparejado")) { olvidar(equipo); throw new Exception("El PC " + equipo + " ya no tiene emparejado este móvil: vuelve a emparejarlo"); }
            if (cod != 200) throw new Exception(r.optString("error", "El PC no contesta bien (" + cod + ")"));
            JSONObject x = new JSONObject(descifrar(clave, r.getString("c")));
            db.quitarPendientes(ids);   // ya están en el PC
            if (cambios.length() > 0) new Servicios(prefs).cambiosEntregados();
            res.enviados += ids.size();
            // Lo que trae el PC: contactos, actividades y confirmaciones
            JSONArray ls = x.optJSONArray("lineas");
            List<String> lista = new ArrayList<>();
            if (ls != null) for (int i = 0; i < ls.length(); i++) lista.add(ls.getString(i));
            if (!lista.isEmpty()) res.recibidos += db.aplicarLineas(lista, op, nube.marca());
            // Las cuentas de los servicios (menos LoTW), la ficha del operador y la lista CB
            JSONObject serv = x.optJSONObject("servicios");
            if (serv != null) prefs.edit().putString("servicios", serv.toString()).apply();
            JSONObject f = x.optJSONObject("operador");
            if (f != null) prefs.edit().putString("indHf", f.optString("hf", "").toUpperCase()).putString("indCb", f.optString("cb", "").toUpperCase())
                    .putString("gridCuenta", f.optString("grid", "").toUpperCase()).putString("nombreOp", f.optString("nombre", "")).apply();
            JSONArray cb = x.optJSONArray("listacb");
            if (cb != null) { db.guardarListaCb(cb); prefs.edit().putString("hashCb", x.optString("hashcb", "")).apply(); }
            ack = x.optLong("cursor", ack);
            completo = false;
            pc.put("ip", ip);
            pc.put("cursor", ack);
            pc.put("completo", false);
            todos.put(equipo, pc);
            guardarPcs(todos);
            if (x.optLong("quedan", 0) <= 0 && db.numPendientes() == 0) break;
        }
        prefs.edit().putLong("ultimaSync", System.currentTimeMillis()).putString("ultimoPc", equipo).apply();
        return true;
    }

    private synchronized long siguienteT() {
        long t = Math.max(System.currentTimeMillis(), prefs.getLong("wifiT", 0) + 1);
        prefs.edit().putLong("wifiT", t).apply();
        return t;
    }
}
