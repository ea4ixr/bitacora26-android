package es.bitacora26.movil;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Este móvil o tablet hace de «PC» para otro móvil o tablet (para quien no tiene PC): el mismo idioma que SyncWifi del PC.
 * El otro aparato se empareja con el código que sale aquí y luego se sincroniza por el WiFi, sin servidor.
 * Lo que trae se aplica aquí y, si este aparato está emparejado con un PC, también va al PC.
 */
final class Central {

    private static final SecureRandom AZAR = new SecureRandom();
    private final Context ctx;
    private final SharedPreferences prefs;
    private final Db db;
    private final Nube nube;
    private ServerSocket servidor;
    private DatagramSocket buscador;
    private WifiManager.MulticastLock candado;
    volatile String codigo;          // solo mientras la ventana de emparejar está abierta
    private volatile int intentos;
    volatile Runnable alEmparejar;
    interface Operador { String op(); }
    private final Operador operador;

    Central(Context ctx, SharedPreferences prefs, Db db, Nube nube, Operador operador) {
        this.ctx = ctx.getApplicationContext();
        this.prefs = prefs;
        this.db = db;
        this.nube = nube;
        this.operador = operador;
        Db.hayPares = pares().length() > 0;
    }

    // ------------------------------------------------------------------ aparatos emparejados con este: {id: {clave, nombre, t, cursor}}

    JSONObject pares() {
        try { return new JSONObject(prefs.getString("pares", "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    private void guardarPares(JSONObject p) {
        prefs.edit().putString("pares", p.toString()).apply();
        Db.hayPares = p.length() > 0;
    }

    void quitar(String id) {
        JSONObject p = pares();
        p.remove(id);
        guardarPares(p);
        if (p.length() == 0) apagar();
    }

    static String nombreAparato() { return (Build.MANUFACTURER + " " + Build.MODEL).toUpperCase(); }

    synchronized boolean encendido() { return servidor != null; }

    /** Abre la puerta (26026) y contesta a quien busca (26027). Devuelve el error o null. */
    synchronized String encender() {
        if (servidor != null) return null;
        try {
            ServerSocket ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(Wifi.PUERTO), 4);
            servidor = ss;
        } catch (Exception e) {
            return "no se puede abrir la puerta " + Wifi.PUERTO + " (" + e.getMessage() + ")";
        }
        ServerSocket ss = servidor;
        Thread puerta = new Thread(() -> {
            while (!ss.isClosed()) {
                try {
                    Socket so = ss.accept();
                    new Thread(() -> atender(so), "B26Par").start();
                } catch (Exception e) {
                    if (ss.isClosed()) break;
                }
            }
        }, "B26Puerta");
        puerta.setDaemon(true);
        puerta.start();
        try {
            WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            candado = wm.createMulticastLock("b26");   // sin esto, algunos móviles no oyen a quien busca por la red
            candado.acquire();
        } catch (Exception ignored) { }
        Thread b = new Thread(this::atenderBusquedas, "B26Buscar");
        b.setDaemon(true);
        b.start();
        return null;
    }

    synchronized void apagar() {
        try { if (servidor != null) servidor.close(); } catch (Exception ignored) { }
        servidor = null;
        try { if (buscador != null) buscador.close(); } catch (Exception ignored) { }
        buscador = null;
        try { if (candado != null && candado.isHeld()) candado.release(); } catch (Exception ignored) { }
    }

    private void atenderBusquedas() {
        try (DatagramSocket ds = new DatagramSocket(null)) {
            ds.setReuseAddress(true);
            ds.bind(new InetSocketAddress(Wifi.PUERTO_BUSCAR));
            buscador = ds;
            byte[] buf = new byte[256];
            while (servidor != null) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                ds.receive(p);
                String m = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
                if (!m.startsWith("B26?")) continue;
                byte[] r = ("B26!" + Wifi.PUERTO + "|" + nombreAparato()).getBytes(StandardCharsets.UTF_8);
                ds.send(new DatagramPacket(r, r.length, p.getAddress(), p.getPort()));
            }
        } catch (Exception ignored) { }
    }

    /** Dirección de este aparato en la red (para escribirla a mano si el otro no lo encuentra solo). */
    String direccion() {
        try {
            WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            int ip = wm.getConnectionInfo().getIpAddress();
            if (ip == 0) return "";
            return (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "." + ((ip >> 16) & 0xff) + "." + ((ip >> 24) & 0xff);
        } catch (Exception e) { return ""; }
    }

    static String nuevoCodigo() {
        String letras = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 8; i++) { if (i == 4) b.append('-'); b.append(letras.charAt(AZAR.nextInt(letras.length()))); }
        return b.toString();
    }

    // ------------------------------------------------------------------ peticiones (como el PC)

    private void atender(Socket so) {
        try (Socket s = so) {
            s.setSoTimeout(60_000);
            InputStream in = s.getInputStream();
            String primera = leerLinea(in);
            if (primera == null) return;
            String[] partes = primera.split(" ");
            String ruta = partes.length > 1 ? partes[1] : "";
            int largo = 0;
            String l;
            while ((l = leerLinea(in)) != null && !l.isEmpty()) {
                int dp = l.indexOf(':');
                if (dp > 0 && l.substring(0, dp).trim().equalsIgnoreCase("Content-Length")) largo = Integer.parseInt(l.substring(dp + 1).trim());
            }
            if (largo < 0 || largo > 32 * 1024 * 1024) largo = 0;
            byte[] cuerpo = new byte[largo];
            int leido = 0;
            while (leido < largo) { int n = in.read(cuerpo, leido, largo - leido); if (n < 0) break; leido += n; }
            Object[] r;
            String c = new String(cuerpo, 0, leido, StandardCharsets.UTF_8);
            switch (ruta) {
                case "/b26/hola": r = new Object[]{200, "{\"b26\":1,\"equipo\":" + JSONObject.quote(nombreAparato()) + "}"}; break;
                case "/b26/emparejar": r = emparejar(c); break;
                case "/b26/sync": r = sync(c); break;
                default: r = new Object[]{404, "{\"error\":\"no existe\"}"};
            }
            byte[] b = ((String) r[1]).getBytes(StandardCharsets.UTF_8);
            OutputStream o = s.getOutputStream();
            o.write(("HTTP/1.1 " + r[0] + " X\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: " + b.length
                    + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            o.write(b);
            o.flush();
        } catch (Exception ignored) { }
    }

    private static String leerLinea(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > 8192) return null;
        }
        if (c < 0 && b.size() == 0) return null;
        return new String(b.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private Object[] emparejar(String cuerpo) {
        try {
            String cod = codigo;
            if (cod == null) return new Object[]{403, "{\"error\":\"En el otro aparato: Más → Emparejar otro móvil o tablet\"}"};
            if (++intentos > 10) { codigo = null; return new Object[]{429, "{\"error\":\"Demasiados intentos: vuelve a abrir la ventana del código\"}"}; }
            JSONObject p = new JSONObject(cuerpo);
            String id = p.getString("id");
            if (!id.matches("[a-z0-9]{6,40}")) return new Object[]{400, "{\"error\":\"datos no válidos\"}"};
            byte[] sal = Base64.decode(p.getString("sal"), Base64.DEFAULT);
            byte[] kc = Wifi.claveDeCodigo(cod, sal);
            JSONObject d;
            try { d = new JSONObject(Wifi.descifrar(kc, p.getString("c"))); } catch (Exception e) {
                return new Object[]{403, "{\"error\":\"El código no es correcto\"}"};
            }
            byte[] secreto = new byte[32];
            AZAR.nextBytes(secreto);
            JSONObject par = new JSONObject();
            par.put("clave", Base64.encodeToString(secreto, Base64.NO_WRAP));
            par.put("nombre", d.optString("nombre", "MÓVIL"));
            par.put("t", 0);
            JSONObject todos = pares();
            todos.put(id, par);
            guardarPares(todos);
            codigo = null;
            JSONObject r = new JSONObject();
            r.put("secreto", par.getString("clave"));
            r.put("op", operador.op());
            r.put("equipo", nombreAparato());
            Runnable av = alEmparejar;
            if (av != null) av.run();
            return new Object[]{200, "{\"c\":" + JSONObject.quote(Wifi.cifrar(kc, r.toString())) + "}"};
        } catch (Exception e) {
            return new Object[]{400, "{\"error\":\"datos no válidos\"}"};
        }
    }

    private synchronized Object[] sync(String cuerpo) {
        try {
            JSONObject p = new JSONObject(cuerpo);
            String id = p.optString("id", "");
            JSONObject todos = pares();
            JSONObject par = todos.optJSONObject(id);
            if (par == null) return new Object[]{403, "{\"error\":\"Este aparato no está emparejado\",\"desemparejado\":true}"};
            byte[] clave = Base64.decode(par.getString("clave"), Base64.DEFAULT);
            JSONObject d;
            try { d = new JSONObject(Wifi.descifrar(clave, p.getString("c"))); } catch (Exception e) { return new Object[]{403, "{\"error\":\"no válido\"}"}; }
            long t = d.optLong("t", 0);
            if (t <= par.optLong("t", 0)) return new Object[]{409, "{\"error\":\"petición repetida\"}"};
            par.put("t", t);
            String op = operador.op();
            // 1. Lo que trae el otro aparato: aquí, y al PC si este aparato está emparejado con uno
            JSONArray ls = d.optJSONArray("lineas");
            List<String> entran = new ArrayList<>();
            if (ls != null) for (int i = 0; i < ls.length(); i++) {
                String l = ls.getString(i);
                SortedMap<String, String> m = Nube.decodificar(l);
                if (!op.equalsIgnoreCase(m.getOrDefault("op", ""))) continue;
                String tipo = m.getOrDefault("t", "");
                if (!tipo.equals("QSO") && !tipo.equals("ACT")) continue;
                entran.add(l);
            }
            if (!entran.isEmpty()) {
                db.aplicarLineas(entran, op, nube.marca());
                if (new Wifi(prefs, db, nube).emparejado()) for (String l : entran) {   // a la cola del PC (sin repetir en la de los pares)
                    android.content.ContentValues v = new android.content.ContentValues();
                    v.put("linea", l);
                    db.getWritableDatabase().insert("pendientes", null, v);
                }
            }
            // 1b. Cuentas de los servicios cambiadas en el otro aparato: aquí (y al PC, si este tiene uno)
            JSONObject cam = d.optJSONObject("cambios");
            if (cam != null && cam.length() > 0) {
                Servicios sv = new Servicios(prefs);
                JSONObject nuevos = sv.datos();
                for (Iterator<String> it = cam.keys(); it.hasNext(); ) {
                    String k = it.next();
                    if (k.contains("LOTW")) continue;
                    nuevos.put(k, cam.optString(k, ""));
                }
                sv.guardar(nuevos);
            }
            // 2. Lo que se lleva: todo la primera vez; luego lo de la cola desde su último «recibido»
            long ack = d.optLong("ack", 0);
            if (ack > par.optLong("cursor", 0)) par.put("cursor", ack);
            JSONArray salida = new JSONArray();
            long cursor;
            if (d.optBoolean("completo", false)) {
                for (String l : lineasCompletas(op)) salida.put(l);
                cursor = db.maxColaPares();
            } else {
                cursor = ack;
                for (Object[] o : db.colaPares(ack, id, 400)) { salida.put(o[1]); cursor = (Long) o[0]; }
            }
            todos.put(id, par);
            guardarPares(todos);
            limpiarCola(todos);
            JSONObject r = new JSONObject();
            r.put("cursor", cursor);
            r.put("lineas", salida);
            r.put("quedan", db.colaPares(cursor, id, 1).size());
            r.put("servicios", new Servicios(prefs).datos());
            JSONObject f = new JSONObject();
            f.put("hf", prefs.getString("indHf", op)); f.put("cb", prefs.getString("indCb", "")); f.put("nombre", prefs.getString("nombreOp", ""));
            f.put("qth", ""); f.put("grid", prefs.getString("miLocator", "").isEmpty() ? prefs.getString("gridCuenta", "") : prefs.getString("miLocator", ""));
            r.put("operador", f);
            JSONArray cb = db.listaCb();
            String hash = Integer.toHexString(cb.toString().hashCode());
            r.put("hashcb", hash);
            if (!hash.equals(d.optString("hashcb", ""))) r.put("listacb", cb);
            r.put("equipo", nombreAparato());
            return new Object[]{200, "{\"c\":" + JSONObject.quote(Wifi.cifrar(clave, r.toString())) + "}"};
        } catch (Exception e) {
            return new Object[]{500, "{\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}"};
        }
    }

    /** Lo que ya han recibido todos los emparejados se borra de la cola. */
    private void limpiarCola(JSONObject todos) {
        long min = Long.MAX_VALUE;
        for (Iterator<String> it = todos.keys(); it.hasNext(); ) min = Math.min(min, todos.optJSONObject(it.next()).optLong("cursor", 0));
        if (min != Long.MAX_VALUE && min > 0) db.limpiarColaPares(min);
    }

    /** Todo el LOG de aquí (actividades y contactos, con sus confirmaciones), para la primera vez. */
    private List<String> lineasCompletas(String op) throws Exception {
        List<String> r = new ArrayList<>();
        for (Db.Actividad a : db.actividades()) {
            SortedMap<String, String> m = new TreeMap<>();
            m.put("nombre", a.nombre); m.put("tipo", "SIMPLE"); m.put("creador", op); m.put("fecha", "");
            r.add(linea("ACT", db.uuidActividad(a.numeral), Nube.codificar(m), op));
        }
        for (Db.Qso q : db.buscarLog("TODOS", "TODO", "", 0, "", 1_000_000)) {
            if (q.uuid == null) continue;
            SortedMap<String, String> m = new TreeMap<>();
            m.put("fecha", q.fecha); m.put("hora", q.hora); m.put("ind", q.indicativo); m.put("banda", q.banda); m.put("modo", q.modo);
            m.put("ftx", nz(q.freq)); m.put("frx", nz(q.freqRx).isEmpty() ? nz(q.freq) : q.freqRx); m.put("rsts", nz(q.rstS)); m.put("rstr", nz(q.rstR)); m.put("nom", nz(q.nombre));
            m.put("qth", nz(q.qth)); m.put("grid", nz(q.grid)); m.put("est", nz(q.operador));
            m.put("act", nz(db.uuidActividad(q.actividadNumeral)));
            if (q.comentario != null && !q.comentario.isEmpty()) m.put("com", q.comentario);
            if (!Via.limpia(q.via).isEmpty()) m.put("via", Via.limpia(q.via));      // 0.54
            if (q.qsl != 0) m.put("qsl", String.valueOf(q.qsl));
            if (q.conf != null && !q.conf.isEmpty()) m.put("conf", q.conf);
            r.add(linea("QSO", q.uuid, Nube.codificar(m), op));
        }
        return r;
    }

    private String linea(String tipo, String clave, String datos, String op) throws Exception {
        SortedMap<String, String> l = new TreeMap<>();
        l.put("v", "1"); l.put("t", tipo); l.put("k", clave); l.put("f", "1");   // f muy antigua: nunca pisa lo que el otro ya tenga
        l.put("del", "0"); l.put("d", datos); l.put("dev", nube.marca()); l.put("op", op);
        return Nube.codificar(l);
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
