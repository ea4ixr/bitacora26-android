package es.bitacora26.movil;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;

/**
 * El radioclub en el móvil (primera parte, SOLO VER): LOG Radioclub y actividades del radioclub.
 *
 * Lee los mismos archivos que los ordenadores del radioclub, con la cuenta de Bitácora 26 del móvil.
 * No escribe NADA en el radioclub: no puede estropear nada de lo que ya hay.
 * Va en su propia base de datos (radioclub.db), aparte del LOG del móvil.
 */
final class RadioclubMovil extends SQLiteOpenHelper {

    /** Igual que en el PC (Radioclub.java, CARPETA_SYNC). */
    static final String CARPETA_SYNC = "Bitacora 26 - radioclub";
    private static final Set<String> TIPOS = new HashSet<>(Arrays.asList("QSO", "ACT", "RC", "LOGO", "SOCIO", "HOLA", "CUOTA", "EXPUL"));
    /** Lo que se apunta en el registro de cambios (como el registro del PC; los contactos no, que son muchísimos). */
    private static final Set<String> TIPOS_REGISTRO = new HashSet<>(Arrays.asList("SOCIO", "CUOTA", "RC", "LOGO", "ACT", "PERM", "EXPUL", "CARGO",
            "CLAVETEMP", "RCCLAVE", "ROL", "ADMIN", "VINC", "HOLA"));
    private static final Set<String> TIPOS_LEER = new HashSet<>();
    static { TIPOS_LEER.addAll(TIPOS); TIPOS_LEER.addAll(TIPOS_REGISTRO); TIPOS_LEER.addAll(CargosCarpeta.TIPOS); }

    /** Cómo está el radioclub en este móvil. */
    static final String SIN_CUENTA = "SIN_CUENTA", SIN_RADIOCLUB = "SIN_RADIOCLUB", QUITADO = "QUITADO",
            OTRO = "OTRO", LISTO = "LISTO";

    private final Nube nube;

    // ---- Lo que se ve mientras trabaja (barra de progreso) y el informe para el servidor
    volatile String fase = "";
    volatile long bajado = 0, porBajar = 0;
    volatile int archivoN = 0, archivos = 0, cambios = 0;
    private final StringBuilder registro = new StringBuilder();
    private long inicio = 0;

    /** Apunta una línea en el informe (con los segundos desde que empezó). */
    synchronized void apuntar(String s) {
        long ms = inicio == 0 ? 0 : System.currentTimeMillis() - inicio;
        registro.append(String.format(java.util.Locale.ROOT, "[%6.1f s] ", ms / 1000.0)).append(s).append('\n');
        if (registro.length() > 300_000) registro.delete(0, registro.length() - 250_000);
    }

    /** El informe de la última vez (o de la que está en marcha). */
    synchronized String informe() { return registro.toString(); }

    RadioclubMovil(Context c, Nube nube) {
        super(c, "radioclub.db", null, 6);
        this.nube = nube;
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE conf (k TEXT PRIMARY KEY, v TEXT)");
        db.execSQL("CREATE TABLE leido (archivo TEXT PRIMARY KEY, pos INTEGER)");
        db.execSQL("CREATE TABLE qso (uuid TEXT PRIMARY KEY, f INTEGER, del INTEGER, orden TEXT, fecha TEXT, hora TEXT, ind TEXT, "
                + "banda TEXT, modo TEXT, op TEXT, est TEXT, act TEXT, freq TEXT, rsts TEXT, rstr TEXT, nom TEXT, qth TEXT, grid TEXT, puntos TEXT, com TEXT)");
        db.execSQL("CREATE INDEX qso_act ON qso (act)");
        db.execSQL("CREATE INDEX qso_orden ON qso (orden)");
        db.execSQL("CREATE TABLE act (uuid TEXT PRIMARY KEY, f INTEGER, del INTEGER, nombre TEXT, tipo TEXT, indrc TEXT, fecha TEXT, banda TEXT, modo TEXT, creador TEXT)");
        db.execSQL("CREATE TABLE rc (k TEXT PRIMARY KEY, f INTEGER, d TEXT)");
        crearTablas2(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int antes, int ahora) {
        if (antes < 2) {
            crearTablas2(db);
            db.delete("leido", null, null);   // se vuelve a leer todo una vez, para traer los socios (no se duplica nada)
        }
        if (antes < 3) {
            crearTablas2(db);
            db.delete("leido", null, null);   // y otra vez para traer las cuotas
        }
        if (antes < 4) {
            crearTablas2(db);
            db.delete("leido", null, null);   // y otra vez para el registro de cambios
        }
        if (antes < 5) {
            crearTablas2(db);
            db.delete("leido", null, null);   // y otra vez, aplicando los permisos de quien hizo cada cambio (como los PC)
        }
        if (antes < 6) crearTablas2(db);   // notas de cargos en la carpeta (los radioclubs sin servidor)
    }

    /** Versión 2: socios y ordenadores que se han presentado (HOLA). */
    private static void crearTablas2(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS socio (uuid TEXT PRIMARY KEY, f INTEGER, del INTEGER, num TEXT, hf TEXT, cb TEXT, nom TEXT, qth TEXT, cta TEXT, dev TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS hola (k TEXT PRIMARY KEY, f INTEGER, dev TEXT, op TEXT, soc TEXT, eq TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS cuota (k TEXT PRIMARY KEY, f INTEGER, del INTEGER, socio TEXT, anio INTEGER, fecha TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS registro (id TEXT PRIMARY KEY, f INTEGER, dev TEXT, tipo TEXT, clave TEXT, del INTEGER, d TEXT)");
        db.execSQL("CREATE INDEX IF NOT EXISTS registro_f ON registro (f)");
        db.execSQL("CREATE TABLE IF NOT EXISTS autor (k TEXT PRIMARY KEY, dev TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS actd (uuid TEXT PRIMARY KEY, d TEXT)");   // todos los datos de cada actividad (umbrales, puntos…)     // quién creó cada cosa (para «cambiar lo de otro»)
        db.execSQL("CREATE TABLE IF NOT EXISTS expul (dev TEXT PRIMARY KEY, f INTEGER, del INTEGER)");
        // Notas de cargos (PERS, LLAVE, PAPEL, NOTARIO, PERM) de los radioclubs que llevan los cargos en su carpeta
        db.execSQL("CREATE TABLE IF NOT EXISTS nota (id TEXT PRIMARY KEY, tipo TEXT, clave TEXT, f INTEGER, dev TEXT, d TEXT)");
    }

    // ------------------------------------------------------------------ configuración

    String conf(String k) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT v FROM conf WHERE k = ?", new String[]{k})) {
            return c.moveToFirst() ? c.getString(0) : "";
        }
    }

    private void ponerConf(SQLiteDatabase db, String k, String v) {
        ContentValues cv = new ContentValues();
        cv.put("k", k); cv.put("v", v == null ? "" : v);
        db.insertWithOnConflict("conf", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    String estado() { String e = conf("estado"); return e.isEmpty() ? SIN_RADIOCLUB : e; }

    /** Nombre del radioclub: el de sus datos (los que pone el PC Radioclub) o, si aún no han llegado, el de la invitación. */
    String nombre() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT d FROM rc WHERE k = 'RC'", null)) {
            if (c.moveToFirst()) {
                String n = LineasRc.decodificar(c.getString(0)).get("RADIOCLUB_NOMBRE");
                if (n != null && !n.trim().isEmpty()) return n.trim();
            }
        } catch (Exception ignored) { }
        String n = conf("nombre");
        return n.isEmpty() ? "Radioclub" : n;
    }

    // ------------------------------------------------------------------ traer lo nuevo

    /**
     * Mira con la cuenta en qué radioclub está la persona y trae lo nuevo. Devuelve un texto corto para enseñar.
     * Se llama desde un hilo aparte (hace peticiones a internet).
     */
    String actualizar() {
        synchronized (this) { registro.setLength(0); inicio = System.currentTimeMillis(); }
        fase = "Mirando tu radioclub…"; bajado = 0; porBajar = 0; archivoN = 0; archivos = 0; cambios = 0;
        apuntar("Empieza. App " + MainActivity.VERSION + ", Android " + android.os.Build.VERSION.RELEASE + ", " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
        apuntar("Base de datos: " + numContactos(null) + " contactos y " + actividades().size() + " actividades ya guardados; última vez: " + ultimaVez());
        String r = actualizarDentro();
        if (LISTO.equals(estado())) {
            if (porCarpeta()) prepararCargosCarpeta();
            else traerPapeles();
            presentarse();
        }
        ponerConf(getWritableDatabase(), "ultima", String.valueOf(System.currentTimeMillis()));
        apuntar("Termina: " + r + " (estado " + estado() + ", " + numContactos(null) + " contactos)");
        fase = "";
        return r;
    }

    private synchronized String actualizarDentro() {
        if (!nube.conectada()) { guardarEstado(SIN_CUENTA); return "Conecta tu cuenta de Bitácora 26 (Más → Cluster)."; }
        try {
            long t0 = System.currentTimeMillis();
            JSONObject r = nube.firmado(nube.cuenta(), "rc_leer", new JSONObject());
            apuntar("rc_leer: código " + r.optInt("_codigo") + " en " + (System.currentTimeMillis() - t0) + " ms; invitación " + (r.optString("inv", "").isEmpty() ? "vacía" : "sí") + (r.optBoolean("quitado") ? "; QUITADO" : ""));
            if (r.optInt("_codigo") != 200) return Nube.error(r);
            if (r.optBoolean("quitado")) { borrarTodo(); guardarEstado(QUITADO); return "El radioclub te ha quitado de socio."; }
            String inv = r.optString("inv", "");
            SortedMap<String, String> m = invitacion(inv);
            if (m == null) { guardarEstado(SIN_RADIOCLUB); return "Tu radioclub todavía no te ha añadido como socio."; }
            String pub = m.containsKey("pub") ? m.get("pub") : "";
            SQLiteDatabase db = getWritableDatabase();
            if (!pub.equals(conf("pub"))) { borrarTodo(); }   // otro radioclub: se empieza de cero
            // Ahora también se lee el logo: los archivos se vuelven a leer una vez desde el principio (gana lo más nuevo, no se duplica nada)
            if (!"2".equals(conf("lectura"))) {
                db.delete("leido", null, null);
                ponerConf(db, "lectura", "2");
                apuntar("Se vuelve a leer todo desde el principio (ahora también el logo)");
            }
            db.beginTransaction();
            try {
                ponerConf(db, "pub", pub);
                ponerConf(db, "nombre", m.containsKey("n") ? m.get("n") : "");
                ponerConf(db, "carpeta", m.containsKey("d") ? m.get("d") : "");
                ponerConf(db, "inv", inv);   // para escribir en el mismo sitio (se guarda en el móvil, como en los PC)
                db.setTransactionSuccessful();
            } finally { db.endTransaction(); }
            apuntar("Invitación: tipo " + m.get("tipo") + ", servidor «" + m.get("h") + "», puerto " + m.get("p") + ", propio " + esServidorPropio(m.get("h"))
                    + ", del radioclub " + r.optBoolean("por_radioclub") + ", campos " + m.keySet());
            if (!"FTP".equals(m.get("tipo"))) {   // carpeta de Google Drive: el móvil no puede leerla
                ponerConf(db, "modo", "CARPETA");
                guardarEstado(OTRO);
                return "";
            }
            guardarEstado(LISTO);
            // Papeles en el servidor (CHARLIE SIERRA 26: su FTP o el https están en bitacora26.es): se traen ANTES de leer,
            // para aplicar cada cambio solo si quien lo hizo tenía permiso (como los PC)
            boolean srv = v(m, "h").toLowerCase(java.util.Locale.ROOT).contains("bitacora26.es");
            ponerConf(db, "papelesSrv", srv ? "1" : "0");
            if (srv) traerPapeles();
            else if (!"1".equals(conf("notasLeidas"))) {
                // Desde la 0.32 también se leen las notas de cargos: los archivos se vuelven a leer una vez (no se duplica nada)
                db.delete("leido", null, null);
                ponerConf(db, "notasLeidas", "1");
                apuntar("Se vuelve a leer todo una vez, para leer los cargos del radioclub");
            }
            if (esServidorPropio(m.get("h"))) return traer(pub, carpeta(m.containsKey("d") ? m.get("d") : ""));
            return traerFtp(m);
        } catch (Throwable e) {
            apuntar("ERROR: " + e);
            for (StackTraceElement el : e.getStackTrace()) if (el.getClassName().startsWith("es.bitacora26")) apuntar("   en " + el);
            return "No se ha podido actualizar: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private void guardarEstado(String e) {
        SQLiteDatabase db = getWritableDatabase();
        ponerConf(db, "estado", e);
    }

    private void borrarTodo() {
        SQLiteDatabase db = getWritableDatabase();
        for (String t : new String[]{"leido", "qso", "act", "rc", "socio", "hola", "cuota", "registro", "autor", "expul", "actd", "nota"}) db.delete(t, null, null);
        // La llave del móvil para el radioclub se guarda (es del aparato, no del radioclub), y la llave personal (es de la persona)
        db.delete("conf", "k NOT IN ('llaveSemilla', 'llaveApuntada', 'persSemilla', 'persOp')", null);
    }

    static SortedMap<String, String> invitacion(String inv) {
        try {
            if (inv == null || !inv.startsWith("B26-")) return null;
            byte[] b = Base64.decode(inv.substring(4), Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            SortedMap<String, String> m = LineasRc.decodificar(new String(b, StandardCharsets.UTF_8));
            return m.containsKey("pub") && !m.get("pub").isEmpty() ? m : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean esServidorPropio(String h) {
        if (h == null) return false;
        String x = h.trim().toLowerCase(java.util.Locale.ROOT);
        while (x.endsWith("/")) x = x.substring(0, x.length() - 1);
        return x.equals("https://bitacora26.es") || x.equals("https://www.bitacora26.es");
    }

    /** La carpeta del radioclub + «Bitacora 26 - radioclub», como el PC (irACarpeta dos veces). */
    static String carpeta(String d) {
        StringBuilder sb = new StringBuilder();
        for (String ruta : new String[]{d, CARPETA_SYNC}) {
            for (String parte : (ruta == null ? "" : ruta.trim().replace('\\', '/')).split("/")) {
                if (parte.trim().isEmpty()) continue;
                if (sb.length() > 0) sb.append('/');
                sb.append(parte.trim());
            }
        }
        return sb.toString();
    }

    private JSONObject pedir(String accion, JSONObject d) throws Exception {
        JSONObject r = null;
        for (int i = 0; i < 2; i++) {
            r = nube.firmado(nube.cuenta(), accion, d);
            if (r.optInt("_codigo") != 409) break;   // dos peticiones a la vez: se repite una vez
        }
        if (r.optInt("_codigo") != 200) apuntar(accion + ": código " + r.optInt("_codigo") + " · " + r.optString("error", ""));
        if (r.optInt("_codigo") == 403) throw new Exception("tu cuenta no tiene acceso a los datos del radioclub (pide al radioclub que revise tu alta de socio)");
        if (r.optInt("_codigo") != 200) throw new Exception(Nube.error(r));
        return r;
    }

    private String traer(String club, String carpeta) throws Exception {
        JSONObject base = new JSONObject();
        base.put("club", club);
        base.put("carpeta", carpeta);
        long t0 = System.currentTimeMillis();
        JSONObject arch = pedir("rc_archivos", base).optJSONObject("archivos");
        apuntar("rc_archivos: " + (arch == null ? "sin lista" : arch.length() + " archivos") + " en " + (System.currentTimeMillis() - t0) + " ms");
        int nuevas = 0;
        if (arch != null) {
            // Primero se cuenta lo que hay que bajar (para la barra)
            List<String> nombres = new ArrayList<>();
            Iterator<String> it = arch.keys();
            long total = 0;
            while (it.hasNext()) {
                String n = it.next();
                if (LineasRc.huellaDeArchivo(n) == null) continue;
                long tam = arch.optLong(n, 0), pos = posLeida(n);
                apuntar("  " + n + ": " + tam + " bytes, leído hasta " + pos);
                if (tam <= pos) continue;
                nombres.add(n);
                total += tam - pos;
            }
            porBajar = total; archivos = nombres.size();
            apuntar("Hay que bajar " + total + " bytes de " + nombres.size() + " archivos");
            for (String n : nombres) {
                archivoN++;
                fase = "Bajando los datos del radioclub";
                nuevas += traerArchivo(club, carpeta, n, posLeida(n), arch.optLong(n, 0));
            }
        }
        ponerConf(getWritableDatabase(), "ultima", String.valueOf(System.currentTimeMillis()));
        return nuevas == 0 ? "Al día." : nuevas + " cambios nuevos.";
    }

    /** Por el FTP del radioclub, con los datos de la invitación (como un PC socio). Solo lee. */
    private String traerFtp(SortedMap<String, String> m) throws Exception {
        String host = v(m, "h"), carpeta = carpeta(v(m, "d"));
        int puerto = 21;
        try { puerto = Integer.parseInt(v(m, "p").trim()); } catch (Exception ignored) { }
        boolean seguro = "1".equals(v(m, "s"));
        apuntar("FTP: servidor «" + host + "», puerto " + puerto + ", seguro " + seguro + ", carpeta «" + carpeta + "»");
        fase = "Conectando con el FTP del radioclub…";
        long t0 = System.currentTimeMillis();
        FtpMovil.Huellas huellas = huellas();
        int nuevas = 0;
        try (FtpMovil f = new FtpMovil(host, puerto, seguro, huellas)) {
            f.entrar(v(m, "u"), v(m, "c"));
            apuntar("FTP: dentro en " + (System.currentTimeMillis() - t0) + " ms");
            f.irACarpeta(carpeta);
            java.util.Map<String, Long> arch = f.archivos();
            apuntar("FTP: " + arch.size() + " archivos en la carpeta");
            List<String> nombres = new ArrayList<>();
            long total = 0;
            for (java.util.Map.Entry<String, Long> e : arch.entrySet()) {
                String n = e.getKey();
                if (LineasRc.huellaDeArchivo(n) == null) continue;
                long tam = e.getValue(), pos = posLeida(n);
                apuntar("  " + n + ": " + tam + " bytes, leído hasta " + pos);
                if (tam >= 0 && tam <= pos) continue;
                nombres.add(n);
                if (tam > pos) total += tam - pos;
            }
            porBajar = total; archivos = nombres.size();
            apuntar("Hay que bajar " + total + " bytes de " + nombres.size() + " archivos");
            for (String n : nombres) {
                archivoN++;
                fase = "Bajando los datos del radioclub";
                long t1 = System.currentTimeMillis();
                Procesador pr = new Procesador(n, posLeida(n));
                f.bajar(n, pr.pos, pr::trozo);
                pr.vaciar();
                apuntar("  " + n + ": " + pr.recibido + " bytes y " + pr.aplicadas + " cambios en " + (System.currentTimeMillis() - t1) + " ms");
                nuevas += pr.aplicadas;
            }
        }
        return nuevas == 0 ? "Al día." : nuevas + " cambios nuevos.";
    }

    /** Va juntando lo que llega de un archivo y aplica las líneas enteras de 1 MB en 1 MB (lo que queda a medias, la próxima vez). */
    private final class Procesador {
        final String nombre;
        long pos, recibido = 0;
        int aplicadas = 0;
        final ByteArrayOutputStream resto = new ByteArrayOutputStream();

        Procesador(String nombre, long pos) { this.nombre = nombre; this.pos = pos; }

        void trozo(byte[] b, int n) {
            resto.write(b, 0, n);
            recibido += n;
            bajado += n;
            if (resto.size() >= 1024 * 1024) vaciar();
        }

        void vaciar() {
            byte[] todo = resto.toByteArray();
            int ultimo = -1;
            for (int i = todo.length - 1; i >= 0; i--) if (todo[i] == '\n') { ultimo = i; break; }
            if (ultimo < 0) return;
            int a = aplicar(nombre, new String(todo, 0, ultimo + 1, StandardCharsets.UTF_8), pos + ultimo + 1);
            aplicadas += a;
            cambios += a;
            pos += ultimo + 1;
            resto.reset();
            resto.write(todo, ultimo + 1, todo.length - ultimo - 1);
        }
    }

    private long posLeida(String archivo) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT pos FROM leido WHERE archivo = ?", new String[]{archivo})) {
            return c.moveToFirst() ? c.getLong(0) : 0;
        }
    }

    /** Baja la parte nueva de un archivo (por trozos) y aplica las líneas completas. Las líneas a medias se leen la próxima vez. */
    private int traerArchivo(String club, String carpeta, String nombre, long pos, long tam) throws Exception {
        ByteArrayOutputStream resto = new ByteArrayOutputStream();
        int aplicadas = 0;
        while (pos + resto.size() < tam) {
            JSONObject d = new JSONObject();
            d.put("club", club); d.put("carpeta", carpeta); d.put("nombre", nombre); d.put("desde", pos + resto.size());
            long t0 = System.currentTimeMillis();
            JSONObject r = pedir("rc_bajar", d);
            byte[] trozo = Base64.decode(r.optString("datos", ""), Base64.DEFAULT);
            long t1 = System.currentTimeMillis();
            apuntar("  rc_bajar " + nombre + " desde " + (pos + resto.size()) + ": " + trozo.length + " bytes en " + (t1 - t0) + " ms");
            if (trozo.length == 0) break;
            bajado += trozo.length;
            tam = Math.max(tam, r.optLong("tam", tam));
            resto.write(trozo);
            byte[] todo = resto.toByteArray();
            int ultimo = -1;
            for (int i = todo.length - 1; i >= 0; i--) if (todo[i] == '\n') { ultimo = i; break; }
            if (ultimo < 0) continue;   // aún no hay ninguna línea entera (una línea muy larga, como el logo)
            String texto = new String(todo, 0, ultimo + 1, StandardCharsets.UTF_8);
            int a = aplicar(nombre, texto, pos + ultimo + 1);
            aplicadas += a;
            cambios += a;
            apuntar("    aplicados " + a + " cambios en " + (System.currentTimeMillis() - t1) + " ms");
            pos += ultimo + 1;
            resto.reset();
            resto.write(todo, ultimo + 1, todo.length - ultimo - 1);
        }
        return aplicadas;
    }

    /** Aplica las líneas y apunta hasta dónde se ha leído, todo junto (si algo falla, se vuelve a leer la próxima vez). */
    private int aplicar(String archivo, String texto, long nuevaPos) {
        SQLiteDatabase db = getWritableDatabase();
        int n = 0;
        db.beginTransaction();
        try {
            for (String s : texto.split("\n")) {
                LineasRc.Linea l = LineasRc.leer(archivo, s, TIPOS_LEER);
                if (l == null) continue;
                if (TIPOS_REGISTRO.contains(l.tipo)) apuntarEnRegistro(db, archivo, l);
                if (CargosCarpeta.TIPOS.contains(l.tipo)) {
                    if (!"1".equals(conf("papelesSrv"))) guardarNota(db, archivo, l, s);
                    continue;
                }
                if (!TIPOS.contains(l.tipo)) continue;
                String no = sinPermiso(db, l);
                if (no != null) { apuntar("  no se aplica " + l.tipo + " " + l.clave + ": " + no); continue; }
                if (aplicarLinea(db, l)) n++;
            }
            ContentValues cv = new ContentValues();
            cv.put("archivo", archivo); cv.put("pos", nuevaPos);
            db.insertWithOnConflict("leido", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return n;
    }

    // ------------------------------------------------------------------ permisos al leer (las mismas reglas que Radioclub.permisoNecesario del PC)

    private JSONObject papelesGuardados;
    private String papelesGuardadosTxt = "";

    private JSONObject papeles() {
        String t = conf("papelesJson");
        if (!t.equals(papelesGuardadosTxt)) {
            papelesGuardadosTxt = t;
            try { papelesGuardados = t.isEmpty() ? null : new JSONObject(t); } catch (Exception e) { papelesGuardados = null; }
        }
        return papelesGuardados;
    }

    /** Papel que tenía un aparato en un momento: RC (el PC Radioclub), SUPER, ADMIN o SOCIO. */
    private String rolDe(String dev, long f) {
        if (dev.equals(conf("pub"))) return "RC";
        JSONObject p = papeles();
        if (p == null) return "SOCIO";
        long pid = -1;
        org.json.JSONArray disp = p.optJSONArray("disp");
        if (disp != null) for (int i = 0; i < disp.length(); i++) {
            org.json.JSONArray x = disp.optJSONArray(i);
            if (x != null && dev.equals(x.optString(0))) { pid = x.optLong(1); break; }
        }
        if (pid < 0) return "SOCIO";
        String r = "SOCIO";
        org.json.JSONArray l = p.optJSONArray("papeles");
        if (l != null) for (int i = 0; i < l.length(); i++) {
            JSONObject x = l.optJSONObject(i);
            if (x == null || x.optLong("pid") != pid || x.optLong("desde") > f || (x.optLong("hasta") != 0 && x.optLong("hasta") < f)) continue;
            if ("SUPER".equals(x.optString("papel"))) return "SUPER";
            if ("ADMIN".equals(x.optString("papel"))) r = "ADMIN";
        }
        return r;
    }

    private boolean rolTiene(String rol, String permiso) {
        if ("RC".equals(rol)) return true;
        if ("RC".equals(permiso)) return false;
        if ("PERMISOS".equals(permiso)) return "SUPER".equals(rol);
        JSONObject p = papeles();
        JSONObject perm = p == null ? null : p.optJSONObject("permisos");
        String lista = perm == null ? "" : perm.optString(rol, "");
        for (String x : lista.split(",")) if (x.trim().equals(permiso)) return true;
        return false;
    }

    /**
     * ¿Se puede aplicar este cambio? null = sí; si no, el motivo. Solo se comprueba cuando los papeles van por el servidor
     * (CHARLIE SIERRA 26) y ya se tienen; si no, se aplica todo, como antes.
     */
    private String sinPermiso(SQLiteDatabase db, LineasRc.Linea l) {
        if (!"1".equals(conf("papelesSrv")) || papeles() == null) return null;
        if (!l.dev.equals(conf("pub"))) {
            try (Cursor c = db.rawQuery("SELECT 1 FROM expul WHERE dev = ? AND del = 0", new String[]{l.dev})) {
                if (c.moveToFirst()) return "viene de un aparato expulsado";
            }
        }
        String autor = null;
        try (Cursor c = db.rawQuery("SELECT dev FROM autor WHERE k = ?", new String[]{l.tipo + "|" + l.clave})) {
            if (c.moveToFirst()) autor = c.getString(0);
        }
        boolean deOtro = autor != null && !autor.equals(l.dev);
        String permiso;
        switch (l.tipo) {
            case "RC": case "LOGO": permiso = "DATOS"; break;
            case "SOCIO": permiso = "SOCIOS"; break;
            case "CUOTA": permiso = "CUOTAS"; break;
            case "EXPUL": permiso = "EXPULSAR"; break;
            case "ACT": permiso = l.borrar ? "PERMISOS" : deOtro ? "ACTIVIDADES" : null; break;
            case "QSO": permiso = deOtro ? "CONTACTOS" : null; break;
            default: permiso = null;
        }
        if (permiso == null) return null;
        String rol = rolDe(l.dev, l.f);
        return rolTiene(rol, permiso) ? null : "quien lo hizo no tenía el permiso «" + permiso + "»";
    }

    private void apuntarEnRegistro(SQLiteDatabase db, String archivo, LineasRc.Linea l) {
        ContentValues cv = new ContentValues();
        cv.put("id", archivo + ":" + l.f + ":" + l.tipo + ":" + l.clave + ":" + (l.borrar ? 1 : 0));
        cv.put("f", l.f);
        cv.put("dev", l.dev);
        cv.put("tipo", l.tipo);
        cv.put("clave", l.clave);
        cv.put("del", l.borrar ? 1 : 0);
        cv.put("d", "LOGO".equals(l.tipo) ? "" : l.datos);   // el logo ocupa mucho: no hace falta para el registro
        db.insertWithOnConflict("registro", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
    }

    /** Una anotación del registro de cambios. */
    static final class Cambio {
        long f;
        String quien, que, tipo, clave, d;
        boolean borrar, deshacible;
    }

    /** El registro de cambios, del más nuevo al más antiguo, en palabras (como el registro del PC). */
    List<Cambio> registro(boolean todo, String busca, int max) {
        Map<String, String> personaDe = new java.util.HashMap<>(), socioPorUuid = new java.util.HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT dev, op, soc FROM hola", null)) {
            while (c.moveToNext()) {
                String p = !c.getString(2).isEmpty() ? c.getString(2) : c.getString(1);
                if (!p.isEmpty()) personaDe.put(c.getString(0), p);
            }
        }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT uuid, hf, cb, nom FROM socio", null)) {
            while (c.moveToNext()) {
                String n = !c.getString(1).isEmpty() ? c.getString(1) : !c.getString(2).isEmpty() ? c.getString(2) : c.getString(3);
                socioPorUuid.put(c.getString(0), n.toUpperCase(java.util.Locale.ROOT));
            }
        }
        String rcPub = conf("pub"), miLl = "";
        try { miLl = miLlave(); } catch (Exception ignored) { }
        // Para saber si algo era nuevo o un cambio, se recorre del más antiguo al más nuevo
        List<Cambio> todos = new ArrayList<>();
        Set<String> vistos = new HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT f, dev, tipo, clave, del, d FROM registro ORDER BY f", null)) {
            while (c.moveToNext()) {
                Cambio x = new Cambio();
                x.f = c.getLong(0);
                String dev = c.getString(1);
                x.tipo = c.getString(2); x.clave = c.getString(3); x.borrar = c.getInt(4) == 1; x.d = c.getString(5);
                boolean nuevo = vistos.add(x.tipo + "|" + x.clave);
                SortedMap<String, String> d;
                try { d = LineasRc.decodificar(x.d); } catch (Exception e) { d = new java.util.TreeMap<>(); }
                if ("SOCIO".equals(x.tipo) && !x.borrar) {
                    String n = !v(d, "hf").isEmpty() ? v(d, "hf") : !v(d, "cb").isEmpty() ? v(d, "cb") : v(d, "nom");
                    if (!n.isEmpty()) socioPorUuid.put(x.clave, n.toUpperCase(java.util.Locale.ROOT));
                }
                x.que = describir(x.tipo, x.clave, x.borrar, nuevo, d, socioPorUuid, personaDe);
                x.quien = dev.equals(rcPub) ? "PC Radioclub" : personaDe.containsKey(dev) ? personaDe.get(dev) : dev.equals(miLl) ? "Este móvil" : "Desconocido";
                if (dev.equals(miLl)) x.quien += " (este móvil)";
                x.deshacible = "SOCIO".equals(x.tipo) || "CUOTA".equals(x.tipo);
                todos.add(x);
            }
        }
        java.util.Collections.reverse(todos);
        List<Cambio> r = new ArrayList<>();
        Set<String> rutinarios = new HashSet<>(Arrays.asList("ACT", "HOLA"));
        String b = busca == null ? "" : busca.trim().toUpperCase(java.util.Locale.ROOT);
        for (Cambio x : todos) {
            if (!todo && rutinarios.contains(x.tipo)) continue;
            if (!b.isEmpty() && !(x.quien + " " + x.que).toUpperCase(java.util.Locale.ROOT).contains(b)) continue;
            r.add(x);
            if (r.size() >= max) break;
        }
        return r;
    }

    private static String describir(String tipo, String clave, boolean borrar, boolean nuevo, SortedMap<String, String> d,
                                     Map<String, String> socioPorUuid, Map<String, String> personaDe) {
        switch (tipo) {
            case "SOCIO": {
                if (borrar) return "Quitó al socio " + (socioPorUuid.containsKey(clave) ? socioPorUuid.get(clave) : "");
                List<String> t = new ArrayList<>();
                if (!v(d, "num").isEmpty() && !"0".equals(v(d, "num"))) t.add("Nº " + v(d, "num"));
                for (String k : new String[]{"hf", "cb", "nom"}) if (!v(d, k).isEmpty()) t.add(v(d, k));
                return (nuevo ? "Añadió al socio " : "Cambió los datos del socio ") + android.text.TextUtils.join(" · ", t);
            }
            case "CUOTA": {
                int b = clave.lastIndexOf('/');
                String socio = b > 0 && socioPorUuid.containsKey(clave.substring(0, b)) ? socioPorUuid.get(clave.substring(0, b)) : "?";
                String anio = b > 0 ? clave.substring(b + 1) : "";
                return borrar ? "Quitó la cuota " + anio + " de " + socio
                        : "Marcó pagada la cuota " + anio + " de " + socio + (v(d, "fecha").isEmpty() ? "" : " (" + v(d, "fecha") + ")");
            }
            case "CARGO": return borrar ? "Quitó el cargo de " + v(d, "ind") : "Puso a " + v(d, "ind") + " como "
                    + ("1".equals(v(d, "grado")) ? "Super Admin" : "0".equals(v(d, "grado")) ? "socio" : "Admin");
            case "VINC": return borrar ? "Desactivó su cargo en un ordenador" : "Activó su cargo en un ordenador";
            case "EXPUL": return (borrar ? "Volvió a admitir un ordenador de " : "Expulsó un ordenador de ")
                    + (personaDe.containsKey(clave) ? personaDe.get(clave) : "?") + (v(d, "nota").isEmpty() ? "" : " (" + v(d, "nota") + ")");
            case "ROL": return borrar ? "Quitó un papel" : "Cambió un papel" + (v(d, "rol").isEmpty() ? "" : ": " + v(d, "rol"));
            case "PERM": return "Cambió lo que puede hacer cada papel (permisos)";
            case "CLAVETEMP": return "Puso una contraseña temporal a " + clave;
            case "RCCLAVE": return nuevo ? "Puso la contraseña del radioclub" : "Cambió la contraseña del radioclub";
            case "ADMIN": return nuevo ? "Se dio a conocer como PC Radioclub" : "Cambió el PC Radioclub";
            case "RC": return nuevo ? "Puso los datos del radioclub" : "Cambió los datos del radioclub";
            case "LOGO": return borrar ? "Quitó el logo del radioclub" : nuevo ? "Puso el logo del radioclub" : "Cambió el logo del radioclub";
            case "ACT": return (borrar ? "Borró la actividad " : nuevo ? "Creó la actividad " : "Cambió la actividad ") + v(d, "nombre");
            case "HOLA": return "Se conectó";
            default: return tipo;
        }
    }

    /**
     * Deshace un cambio de socio o de cuota: lo deja como estaba justo antes (o lo quita, si era nuevo).
     * Va como un cambio más, firmado, para todos. Devuelve "" si ha ido bien o el error.
     */
    String deshacer(Cambio x) {
        String dAntes = null;
        boolean delAntes = false;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT d, del FROM registro WHERE tipo = ? AND clave = ? AND f < ? ORDER BY f DESC LIMIT 1",
                new String[]{x.tipo, x.clave, String.valueOf(x.f)})) {
            if (c.moveToFirst()) { dAntes = c.getString(0); delAntes = c.getInt(1) == 1; }
        }
        try {
            if (dAntes == null) return escribir(x.tipo, x.clave, LineasRc.decodificar(x.d), true);   // era nuevo: se quita
            return escribir(x.tipo, x.clave, LineasRc.decodificar(dAntes), delAntes);
        } catch (Exception e) {
            return e.getMessage() == null ? "no se ha podido" : e.getMessage();
        }
    }

    private boolean aplicarLinea(SQLiteDatabase db, LineasRc.Linea l) {
        if ("EXPUL".equals(l.tipo)) {
            ContentValues ex = new ContentValues();
            ex.put("dev", l.clave); ex.put("f", l.f); ex.put("del", l.borrar ? 1 : 0);
            long fg = 0;
            try (Cursor c = db.rawQuery("SELECT f FROM expul WHERE dev = ?", new String[]{l.clave})) { if (c.moveToFirst()) fg = c.getLong(0); }
            if (!LineasRc.sustituye(fg, l.f)) return false;
            db.insertWithOnConflict("expul", null, ex, SQLiteDatabase.CONFLICT_REPLACE);
            return true;
        }
        String tabla = l.tipo.equals("QSO") ? "qso" : l.tipo.equals("ACT") ? "act" : l.tipo.equals("SOCIO") ? "socio" : l.tipo.equals("HOLA") ? "hola" : l.tipo.equals("CUOTA") ? "cuota" : "rc";
        String col = tabla.equals("rc") || tabla.equals("hola") || tabla.equals("cuota") ? "k" : "uuid";
        long fGuardada = 0;
        try (Cursor c = db.rawQuery("SELECT f FROM " + tabla + " WHERE " + col + " = ?", new String[]{l.clave})) {
            if (c.moveToFirst()) fGuardada = c.getLong(0);
        }
        if (!LineasRc.sustituye(fGuardada, l.f)) return false;
        SortedMap<String, String> x;
        try { x = LineasRc.decodificar(l.datos); } catch (Exception e) { return false; }
        ContentValues cv = new ContentValues();
        cv.put(col, l.clave);
        cv.put("f", l.f);
        if (tabla.equals("rc")) {
            if (l.borrar) { db.delete("rc", "k = ?", new String[]{l.clave}); return true; }   // p. ej. han quitado el logo
            cv.put("d", l.datos);
        } else if (tabla.equals("hola")) {
            if (l.borrar) return false;
            cv.put("dev", l.dev);
            for (String k : new String[]{"op", "soc", "eq"}) cv.put(k, v(x, k).toUpperCase(java.util.Locale.ROOT));
        } else if (tabla.equals("cuota")) {
            int k = l.clave.lastIndexOf('/');
            if (k <= 0) return false;
            int anio;
            try { anio = Integer.parseInt(l.clave.substring(k + 1)); } catch (Exception e) { return false; }
            cv.put("del", l.borrar ? 1 : 0);
            cv.put("socio", l.clave.substring(0, k));
            cv.put("anio", anio);
            cv.put("fecha", v(x, "fecha"));
        } else if (tabla.equals("socio")) {
            cv.put("del", l.borrar ? 1 : 0);
            cv.put("dev", l.dev);
            for (String k : new String[]{"num", "hf", "cb", "nom", "qth", "cta"}) cv.put(k, v(x, k));
        } else if (tabla.equals("act")) {
            cv.put("del", l.borrar ? 1 : 0);
            ContentValues ad = new ContentValues();
            ad.put("uuid", l.clave); ad.put("d", l.datos);
            db.insertWithOnConflict("actd", null, ad, SQLiteDatabase.CONFLICT_REPLACE);
            for (String[] k : new String[][]{{"nombre", "nombre"}, {"tipo", "tipo"}, {"indrc", "indrc"}, {"fecha", "fecha"}, {"banda", "banda"}, {"modo", "modo"}, {"creador", "creador"}})
                cv.put(k[0], v(x, k[1]));
        } else {
            cv.put("del", l.borrar ? 1 : 0);
            String fecha = v(x, "fecha"), hora = v(x, "hora");
            cv.put("orden", orden(fecha, hora));
            String[][] campos = {{"fecha", "fecha"}, {"hora", "hora"}, {"ind", "ind"}, {"banda", "banda"}, {"modo", "modo"}, {"op", "op"}, {"est", "est"},
                    {"act", "act"}, {"freq", "ftx"}, {"rsts", "rsts"}, {"rstr", "rstr"}, {"nom", "nom"}, {"qth", "qth"}, {"grid", "grid"}, {"puntos", "puntos"}, {"com", "com"}};
            for (String[] k : campos) cv.put(k[0], v(x, k[1]));
        }
        db.insertWithOnConflict(tabla, null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        ContentValues au = new ContentValues();
        au.put("k", l.tipo + "|" + l.clave);
        au.put("dev", l.dev);
        db.insertWithOnConflict("autor", null, au, SQLiteDatabase.CONFLICT_IGNORE);   // se queda el primero que lo hizo
        return true;
    }

    private static String v(SortedMap<String, String> x, String k) { String s = x.get(k); return s == null ? "" : s; }

    /** «dd/MM/yyyy» + «HH:mm» → «yyyyMMddHHmm» para ordenar (si la fecha viene como yyyy-MM-dd, también vale). */
    static String orden(String fecha, String hora) {
        String f = fecha == null ? "" : fecha.trim(), h = (hora == null ? "" : hora.trim()).replace(":", "");
        String ymd;
        if (f.matches("\\d{2}/\\d{2}/\\d{4}")) ymd = f.substring(6) + f.substring(3, 5) + f.substring(0, 2);
        else ymd = f.replace("-", "").replace("/", "");
        return ymd + h;
    }

    // ------------------------------------------------------------------ escribir en el radioclub (firmado, como un PC)

    /** La semilla de la llave del móvil para el radioclub (se crea la primera vez y no sale del móvil). */
    private synchronized byte[] semilla() {
        String h = conf("llaveSemilla");
        if (h.length() != 64) {
            byte[] b = new byte[32];
            new java.security.SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x & 0xff));
            h = sb.toString();
            ponerConf(getWritableDatabase(), "llaveSemilla", h);
        }
        byte[] r = new byte[32];
        for (int i = 0; i < 32; i++) r[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        return r;
    }

    String miLlave() throws Exception { return Ed25519Movil.publicaX509Base64(semilla()); }

    /** Nombre del archivo de este móvil en la carpeta del radioclub (como los PC: disp_ + 16 cifras de su llave). */
    String miArchivo() throws Exception { return "disp_" + LineasRc.huellaDe(miLlave()) + ".txt"; }

    /** Apunta la llave del móvil en la cuenta (una vez): así los PC del radioclub saben que es tuya y qué papel tienes. */
    private void apuntarLlave() throws Exception {
        String llave = miLlave();
        if (llave.equals(conf("llaveApuntada"))) return;
        String cuenta = nube.cuenta();
        JSONObject d = new JSONObject();
        d.put("llave", llave);
        d.put("prueba", Ed25519Movil.base64(Ed25519Movil.firmar(semilla(), ("B26-LLAVE-RC\n" + cuenta + "\n" + llave).getBytes(StandardCharsets.UTF_8))));
        JSONObject r = nube.firmado(cuenta, "llave_radioclub", d);
        apuntar("llave_radioclub: código " + r.optInt("_codigo"));
        if (r.optInt("_codigo") != 200) throw new Exception("no se ha podido preparar el móvil para escribir en el radioclub: " + Nube.error(r));
        ponerConf(getWritableDatabase(), "llaveApuntada", llave);
    }

    // Papeles (Super Admin, Admin, Socio) y permisos de cada papel, del servidor de cuentas
    volatile String miPapel = "SOCIO";
    volatile JSONObject permisosPapel = new JSONObject();
    volatile org.json.JSONArray papelesLista = new org.json.JSONArray();

    /** Trae los papeles del radioclub (también apunta los aparatos de cada persona, el móvil incluido). */
    String traerPapeles() {
        try {
            JSONObject d = new JSONObject();
            d.put("club", conf("pub"));
            JSONObject r = nube.firmado(nube.cuenta(), "rc_papeles", d);
            apuntar("rc_papeles: código " + r.optInt("_codigo") + ", mi papel " + r.optString("mi_papel"));
            if (r.optInt("_codigo") != 200) return Nube.error(r);
            miPapel = r.optString("mi_papel", "SOCIO");
            ponerConf(getWritableDatabase(), "papelesJson", r.toString());   // para comprobar permisos al leer, también sin conexión
            JSONObject p = r.optJSONObject("permisos");
            permisosPapel = p == null ? new JSONObject() : p;
            org.json.JSONArray l = r.optJSONArray("papeles");
            papelesLista = l == null ? new org.json.JSONArray() : l;
            return "";
        } catch (Exception e) {
            return "No se han podido traer los papeles: " + e.getMessage();
        }
    }

    /** ¿Mi papel tiene ese permiso? (como el PC: el Super Admin lo tiene todo lo que su papel diga; «PERMISOS» solo Super Admin) */
    /** Si aún no se han traído los papeles en esta sesión, se usan los guardados la última vez. */
    private void asegurarPapeles() {
        if (permisosPapel.length() > 0) return;
        JSONObject r = papeles();
        if (r == null) return;
        miPapel = r.optString("mi_papel", "SOCIO");
        JSONObject p = r.optJSONObject("permisos");
        if (p != null) permisosPapel = p;
        org.json.JSONArray l = r.optJSONArray("papeles");
        if (l != null) papelesLista = l;
    }

    String miPapel() { asegurarPapeles(); return miPapel; }

    boolean tengoPermiso(String permiso) {
        asegurarPapeles();
        if ("PERMISOS".equals(permiso)) return "SUPER".equals(miPapel);
        String lista = permisosPapel.optString(miPapel, "");
        for (String x : lista.split(",")) if (x.trim().equals(permiso)) return true;
        return false;
    }

    /** Papel actual de una cuenta (SUPER, ADMIN o SOCIO). */
    String papelDe(String cuenta) {
        asegurarPapeles();
        if (cuenta == null || cuenta.isEmpty()) return "SOCIO";
        String r = "SOCIO";
        for (int i = 0; i < papelesLista.length(); i++) {
            JSONObject p = papelesLista.optJSONObject(i);
            if (p == null || p.optLong("hasta", 0) != 0) continue;
            String c = p.optString("cuenta", "").toUpperCase(java.util.Locale.ROOT);
            if (porCarpeta() ? !c.equals(sinNumero(cuenta)) : !c.equals(cuenta.toUpperCase(java.util.Locale.ROOT))) continue;
            if ("SUPER".equals(p.optString("papel"))) return "SUPER";
            if ("ADMIN".equals(p.optString("papel"))) r = "ADMIN";
        }
        return r;
    }

    /** Pone el papel de una persona (lo comprueba el servidor: solo quien puede). Devuelve "" si ha ido bien o el error. */
    String ponerPapel(String cuenta, String papel) {
        if (porCarpeta()) return ponerPapelEnCarpeta(cuenta, papel);
        try {
            JSONObject d = new JSONObject();
            d.put("club", conf("pub"));
            d.put("cuenta", cuenta);
            d.put("papel", papel);
            JSONObject r = nube.firmado(nube.cuenta(), "rc_papel_poner", d);
            apuntar("rc_papel_poner " + cuenta + " " + papel + ": código " + r.optInt("_codigo"));
            if (r.optInt("_codigo") != 200) return Nube.error(r);
            traerPapeles();
            return "";
        } catch (Exception e) {
            return e.getMessage() == null ? "no hay conexión" : e.getMessage();
        }
    }

    /**
     * Escribe un cambio en el radioclub: firma la línea como un PC (misma firma y formato), la añade al archivo de este
     * móvil (por el FTP del radioclub o por https, igual que al leer) y la aplica aquí. Se llama desde un hilo aparte.
     */
    synchronized String escribir(String tipo, String clave, SortedMap<String, String> datos, boolean borrar) {
        return escribir(tipo, clave, datos, borrar, "");
    }

    /** adm: «RADIOCLUB» en las notas PAPEL (como el PC); vacío en lo demás. */
    synchronized String escribir(String tipo, String clave, SortedMap<String, String> datos, boolean borrar, String adm) {
        try {
            SortedMap<String, String> inv = invitacionGuardada();
            if (inv == null) return "El móvil todavía no ha leído tu radioclub: pulsa Actualizar.";
            if (!porCarpeta()) {   // CHARLIE SIERRA 26: los papeles van por el servidor
                apuntarLlave();
                traerPapeles();   // así el servidor apunta la llave del móvil entre tus aparatos del radioclub
            }
            String llave = miLlave(), d = LineasRc.codificar(datos);
            long f = System.currentTimeMillis();
            String msg = tipo + "\n" + clave + "\n" + f + "\n" + (borrar ? 1 : 0) + "\n" + d + "\n" + adm;
            SortedMap<String, String> linea = new java.util.TreeMap<>();
            linea.put("v", "1"); linea.put("t", tipo); linea.put("k", clave); linea.put("f", String.valueOf(f));
            linea.put("del", borrar ? "1" : "0"); linea.put("d", d); linea.put("dev", llave); linea.put("adm", adm);
            linea.put("s", Ed25519Movil.base64(Ed25519Movil.firmar(semilla(), msg.getBytes(StandardCharsets.UTF_8))));
            byte[] b = (LineasRc.codificar(linea) + "\n").getBytes(StandardCharsets.UTF_8);
            String archivo = miArchivo();
            if (esServidorPropio(inv.get("h"))) {
                JSONObject q = new JSONObject();
                q.put("club", conf("pub")); q.put("carpeta", carpeta(v(inv, "d"))); q.put("nombre", archivo);
                q.put("datos", Base64.encodeToString(b, Base64.NO_WRAP));
                pedir("rc_anadir", q);
            } else {
                int puerto = 21;
                try { puerto = Integer.parseInt(v(inv, "p").trim()); } catch (Exception ignored) { }
                try (FtpMovil ftp = new FtpMovil(v(inv, "h"), puerto, "1".equals(v(inv, "s")), huellas())) {
                    ftp.entrar(v(inv, "u"), v(inv, "c"));
                    ftp.irACarpeta(carpeta(v(inv, "d")));
                    ftp.anadir(archivo, b);
                }
            }
            apuntar("Escrito " + tipo + " " + clave + (borrar ? " (borrar)" : "") + " en " + archivo);
            LineasRc.Linea l = LineasRc.leer(archivo, LineasRc.codificar(linea), TIPOS_LEER);
            if (l != null) {
                if (CargosCarpeta.TIPOS.contains(l.tipo)) guardarNota(getWritableDatabase(), archivo, l, LineasRc.codificar(linea));
                else {   // como hasta la 0.31
                    apuntarEnRegistro(getWritableDatabase(), archivo, l);
                    aplicarLinea(getWritableDatabase(), l);
                }
            }
            return "";
        } catch (Exception e) {
            apuntar("ERROR al escribir " + tipo + ": " + e);
            return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
    }

    // ------------------------------------------------------------------ cargos en la carpeta (los demás radioclubs, sin servidor)
    // Como los PC (Radioclub.java, 8-dic-2026): Super Admin y Admin son de la PERSONA, con su llave personal, que sale de la
    // contraseña de su cuenta. El móvil dice en la carpeta que es de esa persona (nota PERS), lee las notas de cargos y, con
    // permiso, cambia el papel de otros (notas PAPEL). La CHARLIE SIERRA 26 sigue por el servidor, como siempre.

    /** ¿Este radioclub lleva los cargos en su carpeta? (todos menos los que tienen la carpeta en bitacora26.es) */
    boolean porCarpeta() {
        return LISTO.equals(estado()) && !"1".equals(conf("papelesSrv"));
    }

    /** ¿Ya se ha escrito la contraseña en este móvil (para la llave personal)? */
    boolean tienePersonal() { return conf("persSemilla").length() == 64; }

    private static String sinNumero(String s) { return s == null ? "" : s.trim().toUpperCase(java.util.Locale.ROOT).replaceAll("-\\d+$", ""); }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    private byte[] semillaPersonal() {
        String h = conf("persSemilla");
        if (h.length() != 64) return null;
        byte[] r = new byte[32];
        for (int i = 0; i < 32; i++) r[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        return r;
    }

    private String miLlavePersonal() {
        try { byte[] s = semillaPersonal(); return s == null ? "" : Ed25519Movil.publicaX509Base64(s); } catch (Exception e) { return ""; }
    }

    /**
     * La contraseña de la cuenta de Bitácora 26: de ella sale la llave personal (la misma que en tus PC). No se guarda
     * la contraseña, solo la llave. Devuelve "" si va bien o el motivo. Se llama desde un hilo aparte.
     */
    String guardarContrasena(String clave, String operador) {
        if (clave == null || clave.isEmpty()) return "Escribe la contraseña.";
        if (operador == null || operador.trim().isEmpty()) return "Pon antes tu indicativo (Más → Mi indicativo).";
        try {
            JSONObject d = new JSONObject();
            d.put("clave", clave);
            JSONObject r = nube.firmado(nube.cuenta(), "clave_comprobar", d);
            if (r.optInt("_codigo") == 403 && Nube.error(r).toLowerCase(java.util.Locale.ROOT).contains("contraseña"))
                return "La contraseña no es correcta.";
        } catch (Exception sinInternet) {
            apuntar("clave_comprobar: " + sinInternet);   // sin conexión: se sigue (si estuviera mal, solo quedarías de Socio)
        }
        try {
            byte[] sem = Ed25519Movil.semillaPersonal(clave, operador);
            SQLiteDatabase db = getWritableDatabase();
            ponerConf(db, "persSemilla", hex(sem));
            ponerConf(db, "persOp", operador.trim().toUpperCase(java.util.Locale.ROOT));
            ponerConf(db, "persPublicada", "");
            return "";
        } catch (Exception e) {
            return e.getMessage() == null ? "no se ha podido" : e.getMessage();
        }
    }

    /** Guarda una nota de cargos leída de la carpeta, si las firmas están bien. */
    private void guardarNota(SQLiteDatabase db, String archivo, LineasRc.Linea l, String texto) {
        try {
            if (l.borrar) return;
            SortedMap<String, String> m = LineasRc.decodificar(texto.trim());
            String adm = v(m, "adm");
            String msg = l.tipo + "\n" + l.clave + "\n" + l.f + "\n0\n" + l.datos + "\n" + adm;
            if (!Ed25519Movil.verificar(l.dev, msg, m.get("s"))) { apuntar("  nota " + l.tipo + " con la firma mal: no se usa"); return; }
            SortedMap<String, String> x = LineasRc.decodificar(l.datos);
            if (!CargosCarpeta.firmaPropiaBuena(l.tipo, l.clave, l.dev, x)) { apuntar("  nota " + l.tipo + " no válida: no se usa"); return; }
            ContentValues cv = new ContentValues();
            cv.put("id", archivo + ":" + l.f + ":" + l.tipo + ":" + l.clave);
            cv.put("tipo", l.tipo); cv.put("clave", l.clave); cv.put("f", l.f); cv.put("dev", l.dev); cv.put("d", l.datos);
            db.insertWithOnConflict("nota", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
        } catch (Exception e) {
            apuntar("  nota " + l.tipo + ": " + e);
        }
    }

    /** Todas las notas de cargos, repasadas como en los PC. */
    private CargosCarpeta cargos() {
        List<CargosCarpeta.Nota> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT tipo, clave, dev, f, d FROM nota", null)) {
            while (c.moveToNext()) {
                try { l.add(new CargosCarpeta.Nota(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), LineasRc.decodificar(c.getString(4)))); }
                catch (Exception ignored) { }
            }
        }
        return new CargosCarpeta(conf("pub"), l);
    }

    /** Antes de cada actualización: dice en la carpeta que este móvil es tuyo (una vez) y calcula los papeles. */
    private void prepararCargosCarpeta() {
        try {
            String llave = miLlavePersonal();
            byte[] sem = semillaPersonal();
            if (sem != null && !llave.isEmpty()) {
                String id = nube.cuenta().toUpperCase(java.util.Locale.ROOT), dev = miLlave();
                if (!(llave + "\n" + id).equals(conf("persPublicada"))) {
                    SortedMap<String, String> m = new java.util.TreeMap<>();
                    m.put("k", llave); m.put("id", id);
                    m.put("ps", Ed25519Movil.base64(Ed25519Movil.firmar(sem, ("B26-PERS\n" + dev + "\n" + llave + "\n" + id).getBytes(StandardCharsets.UTF_8))));
                    String r = escribir("PERS", dev, m, false);
                    if (r.isEmpty()) ponerConf(getWritableDatabase(), "persPublicada", llave + "\n" + id);
                    else apuntar("Nota «este móvil es mío» no enviada: " + r);
                }
            }
        } catch (Exception e) {
            apuntar("Nota «este móvil es mío»: " + e);
        }
        calcularPapelesCarpeta();
    }

    /** Mi papel, lo que puede cada papel y el papel de cada persona, sacados de las notas de la carpeta. */
    void calcularPapelesCarpeta() {
        try {
            CargosCarpeta cc = cargos();
            long ahora = System.currentTimeMillis();
            String dev = miLlave(), mio = cc.rolDe(dev, ahora);
            String personal = miLlavePersonal();
            if ("SOCIO".equals(mio) && !personal.isEmpty()) mio = cc.papelDeLlave(personal, 0);   // mi nota aún no ha llegado a la carpeta
            if ("RC".equals(mio)) mio = "SUPER";
            JSONObject perm = new JSONObject();
            for (String rol : new String[]{"SUPER", "ADMIN", "SOCIO"}) perm.put(rol, cc.permisosDe(rol));
            org.json.JSONArray lista = new org.json.JSONArray();
            for (Map.Entry<String, String> e : cc.papelesPorPersona().entrySet()) {
                JSONObject x = new JSONObject();
                x.put("cuenta", e.getKey()); x.put("papel", e.getValue()); x.put("hasta", 0);
                lista.put(x);
            }
            JSONObject r = new JSONObject();
            r.put("mi_papel", mio); r.put("permisos", perm); r.put("papeles", lista); r.put("carpeta", true);
            miPapel = mio;
            permisosPapel = perm;
            papelesLista = lista;
            ponerConf(getWritableDatabase(), "papelesJson", r.toString());
            apuntar("Papeles de la carpeta: mi papel " + mio + ", " + lista.length() + " personas con cargo");
        } catch (Exception e) {
            apuntar("Papeles de la carpeta: " + e);
        }
    }

    /** Cambia el papel de una persona en la carpeta (notas PAPEL a cada una de sus llaves), como el PC. */
    private String ponerPapelEnCarpeta(String cuenta, String papel) {
        try {
            CargosCarpeta cc = cargos();
            java.util.Set<String> llaves = cc.llavesDe(cuenta);
            if (llaves.isEmpty()) return "todavía no se conoce su llave personal: tiene que abrir la versión nueva de Bitácora 26 "
                    + "y sincronizar con el radioclub al menos una vez. Después vuelve a probar.";
            boolean tocaSuper = "SUPER".equals(papel);
            for (String k : llaves) if ("SUPER".equals(cc.papelDeLlave(k, 0))) tocaSuper = true;
            if (!tengoPermiso(tocaSuper ? "PERMISOS" : "ADMINS"))
                return tocaSuper ? "solo el PC Radioclub y los Super Admin pueden poner o quitar Super Admin"
                        : "tu papel no tiene el permiso de nombrar Admins";
            for (String k : llaves) {
                SortedMap<String, String> m = new java.util.TreeMap<>();
                m.put("papel", papel); m.put("id", cuenta.trim().toUpperCase(java.util.Locale.ROOT));
                String r = escribir("PAPEL", k, m, false, "RADIOCLUB");
                if (!r.isEmpty()) return r;
            }
            calcularPapelesCarpeta();
            return "";
        } catch (Exception e) {
            return e.getMessage() == null ? "no se ha podido" : e.getMessage();
        }
    }

    /**
     * El móvil se presenta al radioclub (línea HOLA, como hacen los PC): así consta que la persona ya ha entrado y en el
     * registro sale con su nombre. Una vez por llave del móvil (y otra si falla).
     */
    private void presentarse() {
        try {
            String llave = miLlave();
            if (llave.equals(conf("holaHecho"))) return;
            SortedMap<String, String> m = new java.util.TreeMap<>();
            m.put("eq", ("MOVIL " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL).toUpperCase(java.util.Locale.ROOT));
            m.put("op", nube.cuenta().toUpperCase(java.util.Locale.ROOT).replaceAll("-\\d+$", ""));
            String r = escribir("HOLA", LineasRc.huellaDe(llave), m, false);
            if (r.isEmpty()) ponerConf(getWritableDatabase(), "holaHecho", llave);
            else apuntar("HOLA no enviado: " + r);
        } catch (Exception e) {
            apuntar("HOLA no enviado: " + e);
        }
    }

    private FtpMovil.Huellas huellas() {
        return new FtpMovil.Huellas() {
            @Override public String leer(String h) { return conf("ftpHuella_" + h.toLowerCase(java.util.Locale.ROOT)); }
            @Override public void guardar(String h, String huella) { ponerConf(getWritableDatabase(), "ftpHuella_" + h.toLowerCase(java.util.Locale.ROOT), huella); }
        };
    }

    /** La invitación que se leyó la última vez (para escribir donde se lee). */
    private SortedMap<String, String> invitacionGuardada() { return invitacion(conf("inv")); }

    // ------------------------------------------------------------------ socios

    static final class Socio {
        String uuid, num, hf, cb, nom, qth, cta;
        boolean haEntrado;
        String ind() { return !hf.isEmpty() ? hf : cb; }
        String cuenta() { return !cta.isEmpty() && !cta.equals("-") ? cta : !hf.isEmpty() ? hf : ""; }
    }

    List<Socio> socios(String busca) {
        List<Socio> l = new ArrayList<>();
        Set<String> entrados = new HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT op, soc FROM hola", null)) {
            while (c.moveToNext()) { entrados.add(c.getString(0)); entrados.add(c.getString(1)); }
        }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT uuid, num, hf, cb, nom, qth, cta FROM socio WHERE del = 0", null)) {
            while (c.moveToNext()) {
                Socio s = new Socio();
                s.uuid = c.getString(0); s.num = c.getString(1); s.hf = c.getString(2).trim().toUpperCase(java.util.Locale.ROOT);
                s.cb = c.getString(3).trim().toUpperCase(java.util.Locale.ROOT); s.nom = c.getString(4); s.qth = c.getString(5); s.cta = c.getString(6).trim().toUpperCase(java.util.Locale.ROOT);
                s.haEntrado = (!s.hf.isEmpty() && entrados.contains(s.hf)) || (!s.cb.isEmpty() && entrados.contains(s.cb)) || (!s.cta.isEmpty() && entrados.contains(s.cta));
                String b = busca == null ? "" : busca.trim().toUpperCase(java.util.Locale.ROOT);
                if (!b.isEmpty() && !(s.hf + " " + s.cb + " " + s.nom.toUpperCase(java.util.Locale.ROOT) + " " + s.qth.toUpperCase(java.util.Locale.ROOT) + " " + s.num).contains(b)) continue;
                l.add(s);
            }
        }
        java.util.Collections.sort(l, (a, b) -> {
            int na, nb;
            try { na = Integer.parseInt(a.num.trim()); } catch (Exception e) { na = Integer.MAX_VALUE; }
            try { nb = Integer.parseInt(b.num.trim()); } catch (Exception e) { nb = Integer.MAX_VALUE; }
            return na != nb ? Integer.compare(na, nb) : a.ind().compareTo(b.ind());
        });
        return l;
    }

    /** Los aparatos (PC, móviles) con los que un socio se ha presentado al radioclub. */
    List<String> aparatosDe(Socio so) {
        List<String> r = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT dev, op, soc FROM hola", null)) {
            while (c.moveToNext()) {
                String op = c.getString(1), soc = c.getString(2);
                for (String ind : new String[]{so.hf, so.cb, so.cta.replaceAll("-\\d+$", "")})
                    if (!ind.isEmpty() && (ind.equals(op) || ind.equals(soc))) { if (!r.contains(c.getString(0))) r.add(c.getString(0)); break; }
            }
        }
        return r;
    }

    /** ¿Está expulsado? (alguno de sus aparatos lo está) */
    boolean expulsado(Socio so) {
        for (String dev : aparatosDe(so)) {
            try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM expul WHERE dev = ? AND del = 0", new String[]{dev})) {
                if (c.moveToFirst()) return true;
            }
        }
        return false;
    }

    /** Expulsa o readmite a un socio: todos sus aparatos (como el PC). Devuelve "" si ha ido bien o el error. */
    String expulsar(Socio so, boolean expulsar) {
        List<String> devs = aparatosDe(so);
        if (devs.isEmpty()) return so.ind() + " aún no ha entrado en la aplicación: no tiene aparatos que expulsar";
        try { if (expulsar && devs.contains(miLlave())) return "no te puedes expulsar a ti mismo"; } catch (Exception ignored) { }
        for (String dev : devs) {
            SortedMap<String, String> m = new java.util.TreeMap<>();
            m.put("nota", so.ind());
            String r = escribir("EXPUL", dev, m, !expulsar);
            if (!r.isEmpty()) return r;
        }
        return "";
    }

    /**
     * Contraseña temporal para un operador que ha olvidado la suya (como el PC: 8 letras, PBKDF2 con sal, línea CLAVETEMP).
     * Devuelve la contraseña para dársela, o lanza el error.
     */
    String claveTemporal(String op) throws Exception {
        String letras = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        java.security.SecureRandom rnd = new java.security.SecureRandom();
        StringBuilder t = new StringBuilder();
        for (int i = 0; i < 8; i++) t.append(letras.charAt(rnd.nextInt(letras.length())));
        byte[] sal = new byte[16];
        rnd.nextBytes(sal);
        byte[] h = Servicios.pbkdf2Sha256(t.toString().getBytes(StandardCharsets.UTF_8), sal, 120000, 32);
        long ahora = System.currentTimeMillis();
        SortedMap<String, String> m = new java.util.TreeMap<>();
        m.put("sal", Ed25519Movil.base64(sal));
        m.put("hash", Ed25519Movil.base64(h));
        m.put("f", String.valueOf(ahora));
        String r = escribir("CLAVETEMP", op.trim().toUpperCase(java.util.Locale.ROOT), m, false);
        if (!r.isEmpty()) throw new Exception(r);
        return t.toString();
    }

    // ------------------------------------------------------------------ contactos y actividades del radioclub desde el móvil

    boolean esActividadDelClub(String uuid) {
        if (uuid == null || uuid.isEmpty()) return false;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM act WHERE uuid = ? AND del = 0", new String[]{uuid})) {
            return c.moveToFirst();
        }
    }

    SortedMap<String, String> datosActividad(String uuid) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT d FROM actd WHERE uuid = ?", new String[]{uuid})) {
            if (c.moveToFirst()) return LineasRc.decodificar(c.getString(0));
        } catch (Exception ignored) { }
        return new java.util.TreeMap<>();
    }

    /**
     * Un contacto apuntado en el móvil en una actividad del radioclub va también al LOG Radioclub (línea QSO como la del PC,
     * con el mismo identificador que el contacto del móvil: cuando el PC lo reciba por WiFi y lo comparta, es el mismo, no sale dos veces).
     */
    String apuntarContacto(Db.Qso q, String uuid, String actUuid) {
        SortedMap<String, String> a = datosActividad(actUuid);
        SortedMap<String, String> m = new java.util.TreeMap<>();
        m.put("op", q.operador == null ? "" : q.operador);
        m.put("fecha", q.fecha); m.put("hora", q.hora); m.put("ind", q.indicativo);
        m.put("banda", q.banda); m.put("modo", q.modo);
        m.put("ftx", q.freq == null ? "" : q.freq); m.put("frx", q.freqRx == null ? "" : q.freqRx);
        m.put("rsts", q.rstS == null ? "" : q.rstS); m.put("rstr", q.rstR == null ? "" : q.rstR);
        m.put("nom", q.nombre == null ? "" : q.nombre); m.put("qth", q.qth == null ? "" : q.qth); m.put("grid", q.grid == null ? "" : q.grid);
        m.put("puntos", ""); m.put("num", "");
        m.put("est", v(a, "indrc").isEmpty() ? (q.operador == null ? "" : q.operador) : v(a, "indrc"));
        m.put("act", actUuid);
        if (q.comentario != null && !q.comentario.isEmpty()) m.put("com", q.comentario);
        if (!Via.limpia(q.via).isEmpty()) m.put("via", Via.limpia(q.via));      // 0.54
        return escribir("QSO", uuid, m, false);
    }

    /** Crea una actividad del radioclub (Simple o Puntos), como el PC. La tabla de puntos se pone en el PC. Devuelve "" o el error. */
    String crearActividad(String nombre, boolean puntos, String banda, String modo, String indrc, String creador) {
        SortedMap<String, String> m = new java.util.TreeMap<>();
        m.put("nombre", nombre.trim().toUpperCase(java.util.Locale.ROOT));
        m.put("tipo", puntos ? "PUNTOS" : "SIMPLE");
        m.put("creador", creador);
        m.put("bronce", "0"); m.put("plata", "0"); m.put("oro", "0"); m.put("cat6", ""); m.put("cat6u", "0");
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        m.put("fecha", f.format(new java.util.Date()));
        m.put("banda", banda); m.put("modo", modo); m.put("indrc", indrc); m.put("puntos", "");
        return escribir("ACT", java.util.UUID.randomUUID().toString(), m, false);
    }

    /** Ranking de una actividad: indicativo contactado → contactos (y puntos), de más a menos. */
    List<String[]> ranking(String actUuid) {
        Map<String, int[]> r = new java.util.HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT ind, puntos FROM qso WHERE del = 0 AND act = ?", new String[]{actUuid})) {
            while (c.moveToNext()) {
                String ind = c.getString(0).trim().toUpperCase(java.util.Locale.ROOT);
                if (ind.isEmpty()) continue;
                int[] x = r.get(ind);
                if (x == null) { x = new int[2]; r.put(ind, x); }
                x[0]++;
                try { x[1] += Integer.parseInt(c.getString(1).trim()); } catch (Exception ignored) { }
            }
        }
        List<String[]> l = new ArrayList<>();
        for (Map.Entry<String, int[]> e : r.entrySet()) l.add(new String[]{e.getKey(), String.valueOf(e.getValue()[0]), String.valueOf(e.getValue()[1])});
        java.util.Collections.sort(l, (a, b) -> {
            int c1 = Integer.compare(Integer.parseInt(b[2]), Integer.parseInt(a[2]));
            if (c1 != 0) return c1;
            int c2 = Integer.compare(Integer.parseInt(b[1]), Integer.parseInt(a[1]));
            return c2 != 0 ? c2 : a[0].compareTo(b[0]);
        });
        return l;
    }

    // ------------------------------------------------------------------ diplomas (solo generar; el diseño, en el PC)

    /** ¿El radioclub guarda los diplomas en su FTP (o en el servidor)? Como Radioclub.dipEnFtp del PC. */
    boolean diplomasEnFtp() {
        String v = v(datosRc(), "RC_DIP_FTP");
        SortedMap<String, String> inv = invitacionGuardada();
        return inv != null && "FTP".equals(inv.get("tipo")) && !v(inv, "h").isEmpty() && (v.isEmpty() || "1".equals(v));
    }

    /** Carpeta de los diplomas de una actividad, como subcarpetaWeb del PC. */
    static String subcarpetaWeb(String nombre) {
        String n = nombre == null ? "" : nombre;
        int i = n.lastIndexOf(" #");
        if (i > 0) n = n.substring(0, i);
        return n.replaceAll("^\\s*\\d+\\s*-\\s*", "").replaceAll("[\\\\/:*?\"<>|]", "_").trim();
    }

    /** Lee un archivo de la carpeta de diplomas del radioclub (diplomas/<sub>/<nombre>), o null si no está. */
    byte[] leerArchivoDiploma(String sub, String nombre) throws Exception {
        SortedMap<String, String> inv = invitacionGuardada();
        if (inv == null) throw new Exception("pulsa Actualizar en el radioclub");
        if (esServidorPropio(inv.get("h"))) {
            JSONObject q = new JSONObject();
            q.put("club", conf("pub")); q.put("carpeta", carpetaSinSync(v(inv, "d"), "diplomas/" + sub)); q.put("nombre", nombre); q.put("desde", 0);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            long tam = 1;
            while (o.size() < tam) {
                q.put("desde", o.size());
                JSONObject r = nube.firmado(nube.cuenta(), "rc_bajar", q);
                if (r.optInt("_codigo") == 404) return null;
                if (r.optInt("_codigo") != 200) throw new Exception(Nube.error(r));
                byte[] b = Base64.decode(r.optString("datos", ""), Base64.DEFAULT);
                tam = r.optLong("tam", 0);
                if (b.length == 0) break;
                o.write(b);
            }
            return o.toByteArray();
        }
        int puerto = 21;
        try { puerto = Integer.parseInt(v(inv, "p").trim()); } catch (Exception ignored) { }
        try (FtpMovil f = new FtpMovil(v(inv, "h"), puerto, "1".equals(v(inv, "s")), huellas())) {
            f.entrar(v(inv, "u"), v(inv, "c"));
            try {
                f.irACarpeta(v(inv, "d"));
                f.irACarpeta("diplomas");
                f.irACarpeta(sub);
            } catch (Exception e) { return null; }
            if (!f.archivos().containsKey(nombre)) return null;
            return f.bajarEntero(nombre);
        }
    }

    /** Sube un diploma a la carpeta de diplomas del radioclub (FTP o servidor), como guardarArchivoDiplomaRC del PC. */
    void subirArchivoDiploma(String sub, String nombre, byte[] datos) throws Exception {
        SortedMap<String, String> inv = invitacionGuardada();
        if (inv == null) throw new Exception("pulsa Actualizar en el radioclub");
        if (esServidorPropio(inv.get("h"))) {
            JSONObject q = new JSONObject();
            q.put("club", conf("pub")); q.put("carpeta", carpetaSinSync(v(inv, "d"), "diplomas/" + sub)); q.put("nombre", nombre);
            q.put("datos", Base64.encodeToString(datos, Base64.NO_WRAP));
            pedir("rc_subir", q);
            return;
        }
        int puerto = 21;
        try { puerto = Integer.parseInt(v(inv, "p").trim()); } catch (Exception ignored) { }
        try (FtpMovil f = new FtpMovil(v(inv, "h"), puerto, "1".equals(v(inv, "s")), huellas())) {
            f.entrar(v(inv, "u"), v(inv, "c"));
            f.irACarpeta(v(inv, "d"));
            f.irACarpetaCreando("diplomas/" + sub);
            f.subir(nombre, datos);
        }
    }

    /** Carpeta del radioclub + otra ruta (sin «Bitacora 26 - radioclub»), con las mismas reglas que carpeta(). */
    private static String carpetaSinSync(String d, String mas) {
        StringBuilder sb = new StringBuilder();
        for (String ruta : new String[]{d, mas})
            for (String parte : (ruta == null ? "" : ruta.trim().replace('\\', '/')).split("/")) {
                if (parte.trim().isEmpty()) continue;
                if (sb.length() > 0) sb.append('/');
                sb.append(parte.trim());
            }
        return sb.toString();
    }

    /** El primer contacto de cada indicativo en una actividad (un diploma por indicativo, como el PC). */
    List<Contacto> contactosParaDiploma(String actUuid, String soloIndicativo) {
        List<Contacto> todos = contactos(null, actUuid, 100000);
        java.util.Collections.reverse(todos);   // del más antiguo al más nuevo
        Map<String, Contacto> primero = new java.util.LinkedHashMap<>();
        for (Contacto c : todos) {
            String ind = c.ind.trim().toUpperCase(java.util.Locale.ROOT);
            if (ind.isEmpty() || primero.containsKey(ind)) continue;
            if (soloIndicativo != null && !ind.equals(soloIndicativo.trim().toUpperCase(java.util.Locale.ROOT))) continue;
            primero.put(ind, c);
        }
        return new ArrayList<>(primero.values());
    }

    /** Los datos de un contacto como los lee el generador del PC (los del ADI). */
    static Map<String, String> qsoParaDiploma(Contacto c) {
        Map<String, String> m = new java.util.HashMap<>();
        m.put("CALL", c.ind);
        String f = c.fecha == null ? "" : c.fecha.trim();
        m.put("QSO_DATE", f.matches("\\d{2}/\\d{2}/\\d{4}") ? f.substring(6) + f.substring(3, 5) + f.substring(0, 2) : f.replace("-", ""));
        m.put("TIME_ON", c.hora == null ? "" : c.hora.replace(":", ""));
        m.put("BAND", c.banda); m.put("MODE", c.modo);
        if (!c.rsts.isEmpty()) m.put("RST_SENT", c.rsts);
        if (!c.rstr.isEmpty()) m.put("RST_RCVD", c.rstr);
        m.put("QTH", c.qth); m.put("NAME", c.nom); m.put("FREQ", c.freq);
        return m;
    }

    /** El enlace del buscador de diplomas de una actividad (el que ha creado el PC), o "" si no hay. */
    String enlaceBuscador(String actUuid) throws Exception {
        JSONObject d = new JSONObject();
        d.put("club", conf("pub"));
        JSONObject r = nube.firmado(nube.cuenta(), "rc_buscadores", d);
        if (r.optInt("_codigo") != 200) throw new Exception(r.optInt("_codigo") == 400 ? "todavía no se puede consultar desde el móvil" : Nube.error(r));
        String sub = subcarpetaWeb(nombreActividad(actUuid));
        org.json.JSONArray l = r.optJSONArray("buscadores");
        if (l != null) for (int i = 0; i < l.length(); i++) {
            JSONObject b = l.optJSONObject(i);
            if (b != null && (sub.equalsIgnoreCase(b.optString("sub")) || sub.equalsIgnoreCase(subcarpetaWeb(b.optString("actividad")))))
                return "https://bitacora26.es/?c=" + b.optString("token");
        }
        return "";
    }

    /** Cuotas pagadas de un año: uuid del socio → fecha de pago. */
    java.util.Map<String, String> cuotas(int anio) {
        java.util.Map<String, String> r = new java.util.HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT socio, fecha FROM cuota WHERE del = 0 AND anio = ?", new String[]{String.valueOf(anio)})) {
            while (c.moveToNext()) r.put(c.getString(0), c.getString(1));
        }
        return r;
    }

    /** Número para un socio nuevo: el siguiente al más alto. */
    int siguienteNumero() {
        int max = 0;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT num FROM socio WHERE del = 0", null)) {
            while (c.moveToNext()) try { max = Math.max(max, Integer.parseInt(c.getString(0).trim())); } catch (Exception ignored) { }
        }
        return max + 1;
    }

    // ------------------------------------------------------------------ lo que se enseña

    static final class Contacto {
        String uuid, fecha, hora, ind, banda, modo, op, est, act, freq, rsts, rstr, nom, qth, puntos, com;
    }

    static final class Actividad {
        String uuid, nombre, tipo, indrc, fecha, banda, modo;
        int contactos;
    }

    /** Contactos del LOG Radioclub, del más nuevo al más antiguo. act = null para todos. */
    List<Contacto> contactos(String busca, String act, int max) {
        List<Contacto> l = new ArrayList<>();
        StringBuilder w = new StringBuilder("del = 0");
        List<String> args = new ArrayList<>();
        if (act != null) { w.append(" AND act = ?"); args.add(act); }
        if (busca != null && !busca.trim().isEmpty()) {
            w.append(" AND (ind LIKE ? OR op LIKE ? OR est LIKE ? OR banda LIKE ? OR modo LIKE ? OR nom LIKE ?)");
            String b = "%" + busca.trim().toUpperCase(java.util.Locale.ROOT) + "%";
            for (int i = 0; i < 6; i++) args.add(b);
        }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT uuid, fecha, hora, ind, banda, modo, op, est, act, freq, rsts, rstr, nom, qth, puntos, com FROM qso WHERE "
                + w + " ORDER BY orden DESC LIMIT " + max, args.toArray(new String[0]))) {
            while (c.moveToNext()) {
                Contacto q = new Contacto();
                q.uuid = c.getString(0); q.fecha = c.getString(1); q.hora = c.getString(2); q.ind = c.getString(3); q.banda = c.getString(4);
                q.modo = c.getString(5); q.op = c.getString(6); q.est = c.getString(7); q.act = c.getString(8); q.freq = c.getString(9);
                q.rsts = c.getString(10); q.rstr = c.getString(11); q.nom = c.getString(12); q.qth = c.getString(13); q.puntos = c.getString(14); q.com = c.getString(15);
                l.add(q);
            }
        }
        return l;
    }

    int numContactos(String act) {
        try (Cursor c = getReadableDatabase().rawQuery(act == null ? "SELECT COUNT(*) FROM qso WHERE del = 0" : "SELECT COUNT(*) FROM qso WHERE del = 0 AND act = ?",
                act == null ? null : new String[]{act})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /** Actividades del radioclub, de la más nueva a la más antigua. */
    List<Actividad> actividades() {
        List<Actividad> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT a.uuid, a.nombre, a.tipo, a.indrc, a.fecha, a.banda, a.modo, "
                + "(SELECT COUNT(*) FROM qso q WHERE q.del = 0 AND q.act = a.uuid) FROM act a WHERE a.del = 0 ORDER BY a.f DESC", null)) {
            while (c.moveToNext()) {
                Actividad a = new Actividad();
                a.uuid = c.getString(0); a.nombre = c.getString(1); a.tipo = c.getString(2); a.indrc = c.getString(3);
                a.fecha = c.getString(4); a.banda = c.getString(5); a.modo = c.getString(6); a.contactos = c.getInt(7);
                l.add(a);
            }
        }
        return l;
    }

    /** Los datos del radioclub que pone el PC Radioclub (RADIOCLUB_NOMBRE, RADIOCLUB_IND_HF, …). */
    SortedMap<String, String> datosRc() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT d FROM rc WHERE k = 'RC'", null)) {
            if (c.moveToFirst()) return LineasRc.decodificar(c.getString(0));
        } catch (Exception ignored) { }
        return new java.util.TreeMap<>();
    }

    /** El logo del radioclub (o null si no tiene). */
    android.graphics.Bitmap logo() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT d FROM rc WHERE k = 'LOGO'", null)) {
            if (!c.moveToFirst()) return null;
            String png = LineasRc.decodificar(c.getString(0)).get("png");
            if (png == null || png.isEmpty()) return null;
            byte[] b = Base64.decode(png, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            return android.graphics.BitmapFactory.decodeByteArray(b, 0, b.length);
        } catch (Throwable e) {
            return null;
        }
    }

    int numActividades() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM act WHERE del = 0", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    String nombreActividad(String uuid) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT nombre FROM act WHERE uuid = ?", new String[]{uuid})) {
            return c.moveToFirst() ? c.getString(0) : "";
        }
    }

    long ultimaVez() {
        try { return Long.parseLong(conf("ultima")); } catch (Exception e) { return 0; }
    }
}
