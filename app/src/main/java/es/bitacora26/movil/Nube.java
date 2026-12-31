package es.bitacora26.movil;

import android.content.SharedPreferences;
import android.os.Build;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Conexión con la cuenta de Bitácora 26 (bitacora26.es) y el «buzón» con el PC.
 * El buzón solo guarda lo que está en camino: el servidor lo borra en cuanto el otro lo recoge (o a los 30 días).
 * Las líneas son las mismas que usa el PC entre sus ordenadores (clave=valor&clave=valor).
 */
final class Nube {

    static final String SERVIDOR = "https://bitacora26.es/api/cuentas";
    private static final String ALIAS = "bitacora26_movil";

    private final SharedPreferences prefs;
    private final Db db;

    Nube(SharedPreferences prefs, Db db) { this.prefs = prefs; this.db = db; }

    String cuenta() { return prefs.getString("cuenta", ""); }
    boolean conectada() { return !cuenta().isEmpty(); }

    /** Marca de este móvil en las líneas (como la de cada ordenador en el PC). */
    String marca() {
        String m = prefs.getString("marca", "");
        if (m.isEmpty()) {
            m = "movil" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 11);
            prefs.edit().putString("marca", m).apply();
        }
        return m;
    }

    // ------------------------------------------------------------------ llave del móvil (no sale nunca del móvil)

    private KeyStore almacen() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            g.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256).build());
            g.generateKeyPair();
        }
        return ks;
    }

    String pub() throws Exception {
        PublicKey k = almacen().getCertificate(ALIAS).getPublicKey();
        return Base64.encodeToString(k.getEncoded(), Base64.NO_WRAP);
    }

    String firmar(String texto) throws Exception {
        PrivateKey k = (PrivateKey) almacen().getKey(ALIAS, null);
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(k);
        s.update(texto.getBytes(StandardCharsets.UTF_8));
        return Base64.encodeToString(s.sign(), Base64.NO_WRAP);
    }

    private long ultimoT = 0;

    private synchronized long t() {
        ultimoT = Math.max(System.currentTimeMillis(), Math.max(ultimoT + 1, prefs.getLong("ultimoT", 0) + 1));
        prefs.edit().putLong("ultimoT", ultimoT).apply();
        return ultimoT;
    }

    // ------------------------------------------------------------------ peticiones

    static JSONObject post(String ruta, JSONObject cuerpo) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(SERVIDOR + ruta).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("User-Agent", "Bitacora26-movil/" + MainActivity.VERSION);
        try (OutputStream o = c.getOutputStream()) { o.write(cuerpo.toString().getBytes(StandardCharsets.UTF_8)); }
        int codigo = c.getResponseCode();
        InputStream in = codigo >= 400 ? c.getErrorStream() : c.getInputStream();
        String txt = in == null ? "{}" : new String(leerTodo(in), StandardCharsets.UTF_8);
        JSONObject r;
        try { r = new JSONObject(txt); } catch (Exception e) { r = new JSONObject(); }
        r.put("_codigo", codigo);
        return r;
    }

    private static byte[] leerTodo(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return b.toByteArray();
    }

    /**
     * Manda un informe anónimo al servidor (el mismo buzón que el informe del CAT del PC): sin cuenta, sin indicativo.
     * Devuelve el número del informe (8 cifras) para decírselo a quien lo revisa.
     */
    static String enviarInforme(String texto, String nota) throws Exception {
        byte[] b = new byte[4];
        new java.security.SecureRandom().nextBytes(b);
        StringBuilder id = new StringBuilder();
        for (byte x : b) id.append(String.format("%02x", x & 0xff));
        JSONObject p = new JSONObject();
        p.put("i", id.toString());
        p.put("v", "Móvil " + MainActivity.VERSION);
        p.put("m", Build.MANUFACTURER + " " + Build.MODEL);
        p.put("c", "radioclub");
        p.put("s", "Android " + Build.VERSION.RELEASE);
        p.put("n", nota);
        p.put("t", texto);
        JSONObject r = post("/informe_cat", p);
        if (r.getInt("_codigo") != 200) throw new Exception(error(r));
        return id.toString();
    }

    static String error(JSONObject r) {
        String e = r.optString("error", "");
        return e.isEmpty() ? "No hay conexión con bitacora26.es" : e;
    }

    private JSONObject firmado(String accion, JSONObject datos) throws Exception {
        return firmado(cuenta(), accion, datos);
    }

    /** Petición firmada con la llave del móvil en nombre de una de las cuentas de la persona (la de HF o la de CB). */
    JSONObject firmado(String ind, String accion, JSONObject datos) throws Exception {
        long t = t();
        String d = datos.toString();
        JSONObject p = new JSONObject();
        p.put("ind", ind);
        p.put("pub", pub());
        p.put("t", t);
        p.put("accion", accion);
        p.put("datos", d);
        p.put("s", firmar("B26\n" + accion + "\n" + ind + "\n" + t + "\n" + d));
        return post("/firmado", p);
    }

    // ------------------------------------------------------------------ conectar el móvil a la cuenta (como vincular un ordenador)

    /** Paso 1: indicativo y contraseña. El servidor manda un código al correo de la cuenta. Devuelve el correo (oculto) o lanza el error. */
    String vincular(String quien, String clave) throws Exception {
        long t = t();
        JSONObject p = new JSONObject();
        p.put("ind", quien);
        p.put("clave", clave);
        p.put("pub", pub());
        p.put("equipo", "MOVIL Android " + Build.MANUFACTURER + " " + Build.MODEL);
        p.put("t", t);
        p.put("s", firmar("VINCULAR\n" + quien + "\n" + t));
        JSONObject r = post("/vincular", p);
        if (r.getInt("_codigo") != 200) throw new Exception(error(r));
        return r.optString("correo", "tu correo");
    }

    /** Paso 2: el código del correo. Queda conectado y pide al PC el LOG entero. Devuelve el indicativo de la cuenta. */
    String vincularCodigo(String quien, String codigo) throws Exception {
        long t = t();
        JSONObject p = new JSONObject();
        p.put("ind", quien);
        p.put("pub", pub());
        p.put("codigo", codigo);
        p.put("t", t);
        p.put("s", firmar("VINCULAR_CODIGO\n" + quien + "\n" + codigo + "\n" + t));
        JSONObject r = post("/vincular_codigo", p);
        if (r.getInt("_codigo") != 200) throw new Exception(error(r));
        JSONObject per = r.getJSONObject("perfil");
        String id = per.optString("hf_id", "");
        String ind = per.optString("hf", "");
        if (id.isEmpty()) { id = per.optString("cb_id", ""); ind = per.optString("cb", ""); }
        prefs.edit().putString("cuenta", id).apply();
        guardarPerfil(per);
        firmado("buzon_pedir_completo", new JSONObject());
        return ind.toUpperCase();
    }

    /** Cuentas de HF y de CB y mi locator, tal como están en la ficha de la cuenta. */
    void guardarPerfil(JSONObject per) {
        prefs.edit().putString("cuentaHf", per.optString("hf_id", "")).putString("cuentaCb", per.optString("cb_id", ""))
                .putString("indHf", per.optString("hf", "").toUpperCase()).putString("indCb", per.optString("cb", "").toUpperCase())
                .putString("gridCuenta", per.optString("grid", "").toUpperCase()).putLong("perfilLeido", System.currentTimeMillis()).apply();
    }

    /** Vuelve a leer la ficha de la cuenta (para los móviles conectados antes de esta versión). */
    void leerPerfil() throws Exception {
        if (!conectada()) return;
        JSONObject r = firmado("perfil", new JSONObject());
        if (r.getInt("_codigo") == 200) guardarPerfil(r);
    }

    /** La cuenta con la que sale en el Cluster: en CB la de CB (si la tiene); si no, la de HF. */
    String cuentaPara(String banda) {
        String cb = prefs.getString("cuentaCb", ""), hf = prefs.getString("cuentaHf", "");
        if ("CB".equals(banda) && !cb.isEmpty()) return cb;
        if (!"CB".equals(banda) && !hf.isEmpty()) return hf;
        return cuenta();
    }

    /** ON AIR: avisa al Cluster de Bitácora 26 (igual que el PC; hay que repetirlo cada minuto). Devuelve null o el error. */
    String onAir(String cuenta, String op, String banda, String modo, String pais) {
        try {
            JSONObject d = new JSONObject();
            d.put("op", op); d.put("tx", 0); d.put("rx", 0); d.put("banda", banda); d.put("modo", modo);
            d.put("pais", pais == null ? "" : pais); d.put("info", ""); d.put("operador", op);
            JSONObject r = firmado(cuenta, "cluster_on", d);
            return r.getInt("_codigo") == 200 ? null : error(r);
        } catch (Exception e) {
            return "No hay conexión con bitacora26.es";
        }
    }

    void offAir(String cuenta) {
        try { firmado(cuenta, "cluster_off", new JSONObject()); } catch (Exception ignored) { }
    }

    /**
     * Las listas del Cluster de Bitácora 26, igual que las pide el PC: «cluster_ver» (operadores con ON AIR),
     * «cb_ver» (Cluster CB) y «dx_ver» (anuncios DX de los usuarios). Devuelve la respuesta (con _codigo) o null sin conexión.
     */
    JSONObject verCluster(String accion) {
        try { return firmado(cuenta(), accion, new JSONObject()); } catch (Exception e) { return null; }
    }

    void desconectar() { prefs.edit().remove("cuenta").apply(); }

    // ------------------------------------------------------------------ líneas (mismo formato que el PC)

    static String codificar(SortedMap<String, String> m) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : m.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=').append(URLEncoder.encode(e.getValue() == null ? "" : e.getValue(), "UTF-8"));
        }
        return sb.toString();
    }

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

    private String linea(String tipo, String clave, String datos, String op) throws Exception {
        SortedMap<String, String> l = new TreeMap<>();
        l.put("v", "1"); l.put("t", tipo); l.put("k", clave); l.put("f", String.valueOf(System.currentTimeMillis()));
        l.put("del", datos == null ? "1" : "0"); l.put("d", datos == null ? "" : datos); l.put("dev", marca()); l.put("op", op);
        return codificar(l);
    }

    /** Apunta para mandar al PC un contacto nuevo (o borrado, con q.indicativo == null). */
    void encolarQso(Db.Qso q, String uuid, String op) { encolarQso(q, uuid, op, ""); }

    /** subm: servicios a los que ya lo ha subido este móvil (el PC solo tiene que subirlo a LoTW). Va siempre a la cola del PC. */
    void encolarQso(Db.Qso q, String uuid, String op, String subm) { encolarQso(q, uuid, op, subm, false); }

    /** Manda al PC un contacto corregido en el móvil: el PC solo cambia lo que aquí se deja corregir (indicativo,
     *  nombre, QTH, locator, RST y comentario); los puntos, frecuencias y confirmaciones de allí no se tocan. */
    void encolarCorreccion(Db.Qso q, String op) { encolarQso(q, q.uuid, op, "", true); }

    private void encolarQso(Db.Qso q, String uuid, String op, String subm, boolean correccion) {
        try {
            String datos = null;
            if (q != null) {
                SortedMap<String, String> m = new TreeMap<>();
                m.put("fecha", q.fecha); m.put("hora", q.hora); m.put("ind", q.indicativo); m.put("banda", q.banda); m.put("modo", q.modo);
                m.put("ftx", nz(q.freq)); m.put("frx", q.freqRx == null || q.freqRx.isEmpty() ? nz(q.freq) : q.freqRx); m.put("rsts", nz(q.rstS)); m.put("rstr", nz(q.rstR)); m.put("nom", nz(q.nombre));
                m.put("qth", nz(q.qth)); m.put("grid", nz(q.grid)); m.put("puntos", ""); m.put("num", ""); m.put("est", op);
                m.put("act", nz(db.uuidActividad(q.actividadNumeral))); m.put("sub", "0");
                if (q.comentario != null && !q.comentario.isEmpty()) m.put("com", q.comentario);
                if (!Via.limpia(q.via).isEmpty()) m.put("via", Via.limpia(q.via));   // 0.54: como el PC, solo si la hay
                if (subm != null && !subm.isEmpty()) m.put("subm", subm);
                if (correccion) m.put("corr", "1");
                datos = codificar(m);
            }
            db.encolar(linea("QSO", uuid, datos, op));
        } catch (Exception ignored) { }
    }

    /** Los datos de una actividad nueva hecha en el móvil (los mismos campos que el PC; SIMPLE). */
    static String datosNueva(String nombre, String op) {
        try {
            SortedMap<String, String> m = new TreeMap<>();
            m.put("nombre", nombre);
            for (String k : new String[]{"tipo", "creador", "bronce", "plata", "oro", "cat6", "cat6u", "fecha", "banda", "modo", "indrc", "puntos"}) m.put(k, "");
            m.put("tipo", "SIMPLE");
            m.put("creador", op);
            m.put("fecha", MainActivity.ahoraUtc("dd/MM/yyyy"));
            return codificar(m);
        } catch (Exception e) { return ""; }
    }

    /** Los mismos datos con otro nombre (todo lo demás se queda igual: tipo, puntos, umbrales...). */
    static String conNombre(String datos, String nombre) {
        try {
            SortedMap<String, String> m = decodificar(datos);
            m.put("nombre", nombre);
            return codificar(m);
        } catch (Exception e) { return ""; }
    }

    void encolarActividad(String uuid, String nombre, String op) {
        encolarActividadDatos(uuid, nombre == null ? null : datosNueva(nombre, op), op);
    }

    /** Manda al PC la actividad con estos datos (null = borrarla). */
    void encolarActividadDatos(String uuid, String datos, String op) {
        try { db.encolar(linea("ACT", uuid, datos, op)); } catch (Exception ignored) { }
    }

    private static String nz(String s) { return s == null ? "" : s; }

    // ------------------------------------------------------------------ sincronizar

    static String comprimir(String s) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bo)) { gz.write(s.getBytes(StandardCharsets.UTF_8)); }
        return Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
    }

    static String descomprimir(String b64) throws Exception {
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(Base64.decode(b64, Base64.DEFAULT)))) {
            return new String(leerTodo(gz), StandardCharsets.UTF_8);
        }
    }

    /** Manda lo pendiente y recoge lo que haya dejado el PC. Devuelve {enviados, recibidos}. */
    int[] sincronizar(String op) throws Exception {
        if (!conectada()) return new int[]{0, 0};
        int enviados = 0, recibidos = 0;
        // 1. Mandar
        List<Object[]> pend = db.pendientes();
        if (!pend.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            List<Long> ids = new ArrayList<>();
            for (Object[] p : pend) { sb.append((String) p[1]).append('\n'); ids.add((Long) p[0]); }
            JSONObject d = new JSONObject();
            d.put("lote", comprimir(sb.toString()));
            JSONObject r = firmado("buzon_enviar", d);
            if (r.getInt("_codigo") != 200) throw new Exception(error(r));
            db.quitarPendientes(ids);
            enviados = ids.size();
        }
        // 2. Recoger
        for (int vuelta = 0; vuelta < 50; vuelta++) {
            JSONObject r = firmado("buzon_recoger", new JSONObject());
            if (r.getInt("_codigo") != 200) throw new Exception(error(r));
            JSONArray lotes = r.optJSONArray("lotes"), ids = r.optJSONArray("ids");
            if (lotes == null || ids == null || lotes.length() == 0) break;
            List<String> lineas = new ArrayList<>();
            for (int i = 0; i < lotes.length(); i++)
                for (String l : descomprimir(lotes.getString(i)).split("\n")) if (!l.trim().isEmpty()) lineas.add(l);
            recibidos += db.aplicarLineas(lineas, op, marca());
            JSONObject b = new JSONObject();
            b.put("ids", ids);
            firmado("buzon_borrar", b);
            if (r.optInt("quedan", 0) <= 0) break;
        }
        prefs.edit().putLong("ultimaSync", System.currentTimeMillis()).apply();
        return new int[]{enviados, recibidos};
    }
}
