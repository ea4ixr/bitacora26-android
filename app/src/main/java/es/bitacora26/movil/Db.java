package es.bitacora26.movil;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.UUID;

/**
 * Base de datos del móvil. Mismos nombres de campos que Bitácora 26 de PC para poder sincronizar.
 * La fecha y la hora se guardan SIEMPRE en UTC (dd/MM/yyyy y HH:mm), como en el PC.
 */
final class Db extends SQLiteOpenHelper {

    static final class Qso {
        long id;
        String uuid, indicativo, fecha, hora, banda, modo, rstS, rstR, nombre, qth, grid, comentario, actividad, operador;
        int actividadNumeral;
        // Confirmaciones que llegan del PC. Bits (los mismos que el PC): 1 = mandé mi QSL, 2 = me llegó su QSL (Bitácora 26),
        // 4 = eQSL, 8 = LoTW, 16 = QRZ.com, 32 = QSL en la carpeta. conf = con quién está confirmado en Bitácora 26.
        int qsl;
        String freq;   // frecuencia como en el PC: «7,105,000» (MHz, con los miles de Hz)
        String conf;
        String via, freqRx;   // 0.54 (PC 2.66 y 2.67): por dónde fue (ver Via) y, por un satélite, la frecuencia en la que se ha escuchado
        boolean confirmado() { return (qsl & (2 | 4 | 8 | 16 | 32 | PAPEL_REC)) != 0 || (conf != null && !conf.isEmpty()); }      // 0.52: con su tarjeta en la mano, también
    }

    /** 0.52 (PC 2.58): QSL en papel, dentro de «qsl»: enviada, recibida, y «marcada o quitada a mano» (entonces vale lo último, no la suma). */
    static final int PAPEL_ENV = 64, PAPEL_REC = 128, PAPEL_TOCADO = 256;

    static final class Actividad {
        int numeral;
        String nombre, uuid;
        int contactos;
    }

    Db(Context c) { super(c, "bitacora26_movil.db", null, 8); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE qsos (id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT, indicativo TEXT, fecha TEXT, hora TEXT, "
                + "banda TEXT, modo TEXT, rst_s TEXT, rst_r TEXT, nombre TEXT, qth TEXT, grid TEXT, comentario TEXT, "
                + "actividad_numeral INTEGER DEFAULT 0, actividad TEXT DEFAULT '', operador TEXT, creado INTEGER)");
        db.execSQL("CREATE TABLE actividades (numeral INTEGER PRIMARY KEY, nombre TEXT, uuid TEXT, creado INTEGER)");
        onUpgrade(db, 1, 8);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int antes, int ahora) {
        if (antes < 2) {
            db.execSQL("ALTER TABLE qsos ADD COLUMN act_uuid TEXT DEFAULT ''");
            db.execSQL("ALTER TABLE qsos ADD COLUMN f INTEGER DEFAULT 0");
            db.execSQL("CREATE TABLE IF NOT EXISTS pendientes (id INTEGER PRIMARY KEY AUTOINCREMENT, linea TEXT)");
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS qsos_uuid ON qsos (uuid)");
            db.execSQL("UPDATE qsos SET act_uuid = COALESCE((SELECT a.uuid FROM actividades a WHERE a.numeral = qsos.actividad_numeral), '') "
                    + "WHERE actividad_numeral > 0");
        }
        if (antes < 3) {
            db.execSQL("ALTER TABLE qsos ADD COLUMN qsl INTEGER DEFAULT 0");
            db.execSQL("ALTER TABLE qsos ADD COLUMN conf TEXT DEFAULT ''");
            db.execSQL("CREATE TABLE IF NOT EXISTS geo_cache (clave TEXT PRIMARY KEY, lat REAL, lon REAL, encontrado INTEGER)");
        }
        if (antes < 4) {
            // La lista BANDA CIUDADANA del PC (llega por el WiFi): nombre y QTH de cada indicativo CB
            db.execSQL("CREATE TABLE IF NOT EXISTS lista_cb (indicativo TEXT, nombre TEXT, qth TEXT)");
            db.execSQL("CREATE INDEX IF NOT EXISTS lista_cb_ind ON lista_cb (indicativo)");
        }
        if (antes < 5) db.execSQL("ALTER TABLE qsos ADD COLUMN freq TEXT DEFAULT ''");
        // Todo lo que cambia aquí o llega de fuera, para pasárselo a otro móvil o tablet emparejado con este (Central)
        if (antes < 6) db.execSQL("CREATE TABLE IF NOT EXISTS cola_pares (id INTEGER PRIMARY KEY AUTOINCREMENT, linea TEXT, dev TEXT)");
        // Todos los datos de cada actividad (tipo, puntos, umbrales...), para devolverlos enteros al PC al cambiarle el nombre
        if (antes < 7) db.execSQL("ALTER TABLE actividades ADD COLUMN datos TEXT DEFAULT ''");
        if (antes < 8) {      // 0.54: la vía y la frecuencia de escucha
            db.execSQL("ALTER TABLE qsos ADD COLUMN via TEXT DEFAULT ''");
            db.execSQL("ALTER TABLE qsos ADD COLUMN freq_rx TEXT DEFAULT ''");
        }
    }

    static String nuevoUuid() { return UUID.randomUUID().toString().replace("-", ""); }

    /** Guarda un contacto nuevo. Devuelve su uuid. */
    String guardar(Qso q) {
        String uuid = nuevoUuid();
        ContentValues v = new ContentValues();
        v.put("uuid", uuid);
        v.put("indicativo", q.indicativo);
        v.put("fecha", q.fecha);
        v.put("hora", q.hora);
        v.put("banda", q.banda);
        v.put("modo", q.modo);
        v.put("rst_s", q.rstS);
        v.put("rst_r", q.rstR);
        v.put("nombre", q.nombre);
        v.put("qth", q.qth);
        v.put("grid", q.grid);
        v.put("freq", q.freq == null ? "" : q.freq);
        v.put("freq_rx", q.freqRx == null ? "" : q.freqRx);
        v.put("via", Via.limpia(q.via));
        v.put("comentario", q.comentario);
        v.put("actividad_numeral", q.actividadNumeral);
        v.put("actividad", q.actividad == null ? "" : q.actividad);
        v.put("act_uuid", q.actividadNumeral > 0 ? uuidActividad(q.actividadNumeral) : "");
        v.put("operador", q.operador);
        v.put("creado", System.currentTimeMillis());
        v.put("f", System.currentTimeMillis());
        getWritableDatabase().insert("qsos", null, v);
        return uuid;
    }

    void borrar(long id) { getWritableDatabase().delete("qsos", "id = ?", new String[]{String.valueOf(id)}); }

    /** Guarda lo corregido de un contacto (indicativo, nombre, QTH, locator, RST y comentario). Lo demás no se toca. */
    void corregir(Qso q) {
        ContentValues v = new ContentValues();
        v.put("indicativo", q.indicativo);
        v.put("nombre", q.nombre);
        v.put("qth", q.qth);
        v.put("grid", q.grid);
        v.put("rst_s", q.rstS);
        v.put("rst_r", q.rstR);
        v.put("comentario", q.comentario);
        v.put("f", System.currentTimeMillis());
        getWritableDatabase().update("qsos", v, "id = ?", new String[]{String.valueOf(q.id)});
    }

    private static final String CAMPOS = "id, uuid, indicativo, fecha, hora, banda, modo, rst_s, rst_r, nombre, qth, grid, "
            + "comentario, actividad_numeral, actividad, operador, COALESCE(qsl,0), COALESCE(conf,''), COALESCE(freq,''), COALESCE(via,''), COALESCE(freq_rx,'')";
    // Los más recientes primero: por fecha y hora (UTC), para que lo que llega del PC salga en su sitio
    private static final String ORDEN = " ORDER BY substr(fecha,7,4) DESC, substr(fecha,4,2) DESC, substr(fecha,1,2) DESC, hora DESC, id DESC";

    /** filtro: TODOS, HF, CB o HOY. busca: trozo de indicativo. actividad: 0 = todas. */
    List<Qso> qsos(String filtro, String busca, int actividad, int limite, String hoyUtc) {
        StringBuilder w = new StringBuilder("1=1");
        List<String> a = new ArrayList<>();
        if ("CB".equals(filtro)) w.append(" AND banda = 'CB'");
        else if ("HF".equals(filtro)) w.append(" AND COALESCE(banda,'') <> 'CB'");
        else if ("HOY".equals(filtro)) { w.append(" AND fecha = ?"); a.add(hoyUtc); }
        if (busca != null && !busca.trim().isEmpty()) { w.append(" AND indicativo LIKE ?"); a.add("%" + busca.trim().toUpperCase() + "%"); }
        if (actividad > 0) { w.append(" AND actividad_numeral = ?"); a.add(String.valueOf(actividad)); }
        List<Qso> r = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + CAMPOS + " FROM qsos WHERE " + w + ORDEN + " LIMIT " + limite, a.toArray(new String[0]))) {
            while (c.moveToNext()) r.add(leer(c));
        }
        return r;
    }

    /** Mi LOG: banda TODOS/HF/CB, periodo HOY/ACT (actividad en uso)/TODO, y texto en indicativo, nombre o QTH. */
    List<Qso> buscarLog(String banda, String periodo, String texto, int actividad, String hoyUtc, int limite) {
        StringBuilder w = new StringBuilder("1=1");
        List<String> a = new ArrayList<>();
        if ("CB".equals(banda)) w.append(" AND banda = 'CB'");
        else if ("HF".equals(banda)) w.append(" AND COALESCE(banda,'') <> 'CB'");
        if ("HOY".equals(periodo)) { w.append(" AND fecha = ?"); a.add(hoyUtc); }
        else if ("ACT".equals(periodo)) { w.append(" AND actividad_numeral = ?"); a.add(String.valueOf(actividad)); }
        if (texto != null && !texto.trim().isEmpty()) {
            String t = "%" + texto.trim().toUpperCase(java.util.Locale.ROOT) + "%";
            w.append(" AND (indicativo LIKE ? OR nombre LIKE ? OR qth LIKE ? OR via LIKE ?)");
            a.add(t); a.add(t); a.add(t); a.add(t);
        }
        List<Qso> r = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + CAMPOS + " FROM qsos WHERE " + w + ORDEN + " LIMIT " + limite, a.toArray(new String[0]))) {
            while (c.moveToNext()) r.add(leer(c));
        }
        return r;
    }

    /** Resumen de confirmaciones: {confirmados, LoTW, eQSL, QRZ.com, Bitácora 26, en papel (0.52)} según lo que manda el PC. */
    int[] resumenConfirmaciones() {
        return new int[]{contar("(COALESCE(qsl,0) & " + (62 | PAPEL_REC) + ") <> 0 OR COALESCE(conf,'') <> ''"), contar("(COALESCE(qsl,0) & 8) <> 0"),
                contar("(COALESCE(qsl,0) & 4) <> 0"), contar("(COALESCE(qsl,0) & 16) <> 0"),
                contar("(COALESCE(qsl,0) & 34) <> 0 OR COALESCE(conf,'') <> ''"), contar("(COALESCE(qsl,0) & " + PAPEL_REC + ") <> 0")};
    }

    List<Qso> todos() {
        List<Qso> r = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + CAMPOS + " FROM qsos" + ORDEN, null)) {
            while (c.moveToNext()) r.add(leer(c));
        }
        Collections.reverse(r);
        return r;
    }

    private static Qso leer(Cursor c) {
        Qso q = new Qso();
        q.id = c.getLong(0); q.uuid = c.getString(1); q.indicativo = c.getString(2); q.fecha = c.getString(3); q.hora = c.getString(4);
        q.banda = c.getString(5); q.modo = c.getString(6); q.rstS = c.getString(7); q.rstR = c.getString(8); q.nombre = c.getString(9);
        q.qth = c.getString(10); q.grid = c.getString(11); q.comentario = c.getString(12); q.actividadNumeral = c.getInt(13);
        q.actividad = c.getString(14); q.operador = c.getString(15); q.qsl = c.getInt(16); q.conf = c.getString(17); q.freq = c.getString(18); q.via = c.getString(19); q.freqRx = c.getString(20);
        return q;
    }

    int contar(String where, String... args) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM qsos WHERE " + where, args)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /** 0.52: los últimos contactos con ese indicativo, del más nuevo al más antiguo. */
    List<Qso> anteriores(String indicativo, int limite) {
        List<Qso> r = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT " + CAMPOS + " FROM qsos WHERE indicativo = ?" + ORDEN + " LIMIT " + limite, new String[]{indicativo})) {
            while (c.moveToNext()) r.add(leer(c));
        }
        return r;
    }

    /** 0.52: la hora (UTC) del contacto que ya hay en esa actividad con esa estación, el mismo día, banda y modo; null = no hay. En CB, además, el mismo QRA y QTH (como el PC). */
    String yaEnActividad(Qso q) {
        boolean cb = "CB".equalsIgnoreCase(q.banda);
        String sql = "SELECT COALESCE(hora,'') FROM qsos WHERE actividad_numeral = ? AND fecha = ? AND operador = ? AND indicativo = ? AND banda = ? AND modo = ?"
                + (cb ? " AND UPPER(TRIM(COALESCE(nombre,''))) = ? AND UPPER(TRIM(COALESCE(qth,''))) = ?" : "") + " LIMIT 1";
        List<String> a = new ArrayList<>(java.util.Arrays.asList(String.valueOf(q.actividadNumeral), q.fecha, q.operador, q.indicativo, q.banda, q.modo));
        if (cb) {
            a.add(q.nombre == null ? "" : q.nombre.trim().toUpperCase(java.util.Locale.ROOT));
            a.add(q.qth == null ? "" : q.qth.trim().toUpperCase(java.util.Locale.ROOT));
        }
        try (Cursor c = getReadableDatabase().rawQuery(sql, a.toArray(new String[0]))) { return c.moveToFirst() ? c.getString(0) : null; }
    }

    /** Nombre, QTH y locator de un contacto anterior con ese indicativo (datos propios, como el PC). */
    String[] datosDe(String indicativo) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT nombre, qth, grid FROM qsos WHERE indicativo = ? AND "
                + "(COALESCE(nombre,'') <> '' OR COALESCE(qth,'') <> '') ORDER BY id DESC LIMIT 1", new String[]{indicativo})) {
            if (c.moveToFirst()) return new String[]{c.getString(0), c.getString(1), c.getString(2)};
        }
        return null;
    }

    /** Cambia la lista BANDA CIUDADANA por la que manda el PC: [[indicativo, nombre, qth], ...]. */
    void guardarListaCb(org.json.JSONArray l) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("lista_cb", null, null);
            for (int i = 0; i < l.length(); i++) {
                org.json.JSONArray f = l.optJSONArray(i);
                if (f == null) continue;
                ContentValues v = new ContentValues();
                v.put("indicativo", f.optString(0, "").toUpperCase(java.util.Locale.ROOT));
                v.put("nombre", f.optString(1, ""));
                v.put("qth", f.optString(2, ""));
                db.insert("lista_cb", null, v);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** La lista BANDA CIUDADANA de aquí, para pasársela a otro aparato: [[indicativo, nombre, qth], ...]. */
    org.json.JSONArray listaCb() {
        org.json.JSONArray r = new org.json.JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT indicativo, nombre, qth FROM lista_cb ORDER BY indicativo", null)) {
            while (c.moveToNext()) {
                org.json.JSONArray f = new org.json.JSONArray();
                f.put(c.getString(0)); f.put(c.getString(1)); f.put(c.getString(2));
                r.put(f);
            }
        }
        return r;
    }

    int tamListaCb() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM lista_cb", null)) { return c.moveToFirst() ? c.getInt(0) : 0; }
    }

    /** Nombre y QTH de un indicativo de la lista BANDA CIUDADANA, o null. */
    String[] datosCb(String indicativo) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT nombre, qth FROM lista_cb WHERE indicativo = ? LIMIT 1", new String[]{indicativo})) {
            if (c.moveToFirst()) return new String[]{c.getString(0), c.getString(1)};
        }
        return null;
    }

    /** Lista BANDA CIUDADANA (la que llega del PC): {indicativo, nombre, QTH}, buscando en los tres. Solo para verla. */
    List<String[]> buscarListaCb(String texto, int limite) {
        List<String[]> r = new ArrayList<>();
        String t = "%" + (texto == null ? "" : texto.trim().toUpperCase(java.util.Locale.ROOT)) + "%";
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COALESCE(indicativo,''), COALESCE(nombre,''), COALESCE(qth,'') FROM lista_cb "
                + "WHERE UPPER(indicativo) LIKE ? OR UPPER(nombre) LIKE ? OR UPPER(qth) LIKE ? ORDER BY indicativo LIMIT " + limite, new String[]{t, t, t})) {
            while (c.moveToNext()) r.add(new String[]{c.getString(0), c.getString(1), c.getString(2)});
        }
        return r;
    }

    /** Indicativos de la lista BANDA CIUDADANA que empiezan por lo escrito (para sugerirlos al apuntar en CB): {indicativo, nombre, QTH}. */
    List<String[]> sugerenciasCb(String pref, int limite) {
        List<String[]> r = new ArrayList<>();
        String p = pref == null ? "" : pref.trim().toUpperCase(java.util.Locale.ROOT);
        if (p.isEmpty()) return r;
        String like = p.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COALESCE(indicativo,''), COALESCE(nombre,''), COALESCE(qth,'') FROM lista_cb "
                + "WHERE UPPER(indicativo) LIKE ? ESCAPE '!' ORDER BY LENGTH(indicativo), indicativo LIMIT " + limite, new String[]{like})) {
            while (c.moveToNext()) r.add(new String[]{c.getString(0), c.getString(1), c.getString(2)});
        }
        return r;
    }

    /** Fecha (aaaa-mm-dd) del contacto más antiguo del LOG, o null. */
    String contactoMasAntiguo() {
        String mejor = null;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT fecha FROM qsos WHERE length(fecha) = 10", null)) {
            while (c.moveToNext()) {
                String f = c.getString(0);
                String iso = f.substring(6, 10) + "-" + f.substring(3, 5) + "-" + f.substring(0, 2);
                if (mejor == null || iso.compareTo(mejor) < 0) mejor = iso;
            }
        } catch (Exception ignored) { }
        return mejor;
    }

    /**
     * Marca como confirmados los contactos que casan (mismo indicativo principal, misma banda y como mucho 30 minutos de
     * diferencia, igual que el PC). bit: 4 eQSL, 8 LoTW, 16 QRZ.com. Devuelve cuántos se han marcado ahora.
     */
    int marcarConfirmados(List<Confirmar.Conf> confs, int bit) {
        int n = 0;
        SQLiteDatabase db = getWritableDatabase();
        for (Confirmar.Conf cf : confs) {
            String mejor = null;
            long dif = 31;
            try (Cursor c = db.rawQuery("SELECT uuid, indicativo, fecha, hora, banda FROM qsos WHERE UPPER(indicativo) LIKE ?", new String[]{"%" + cf.call + "%"})) {
                while (c.moveToNext()) {
                    if (!Confirmar.baseIndicativo(c.getString(1)).equals(cf.call) || c.getString(4) == null || !c.getString(4).equalsIgnoreCase(cf.banda)) continue;
                    long m = Confirmar.minutoDe(c.getString(2), c.getString(3));
                    if (m < 0) continue;
                    long d = Math.abs(m - cf.minuto);
                    if (d < dif) { dif = d; mejor = c.getString(0); }
                }
            }
            if (mejor == null) continue;
            try (Cursor c = db.rawQuery("SELECT COALESCE(qsl,0) FROM qsos WHERE uuid = ?", new String[]{mejor})) {
                if (c.moveToFirst() && (c.getInt(0) & bit) != 0) continue;
            }
            db.execSQL("UPDATE qsos SET qsl = COALESCE(qsl,0) | ? WHERE uuid = ?", new Object[]{bit, mejor});
            n++;
        }
        return n;
    }

    List<Actividad> actividades() {
        List<Actividad> r = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT a.numeral, a.nombre, (SELECT COUNT(*) FROM qsos q WHERE q.actividad_numeral = a.numeral), a.uuid "
                + "FROM actividades a ORDER BY a.numeral DESC", null)) {
            while (c.moveToNext()) {
                Actividad x = new Actividad(); x.numeral = c.getInt(0); x.nombre = c.getString(1); x.contactos = c.getInt(2); x.uuid = c.getString(3);
                r.add(x);
            }
        }
        return r;
    }

    private int siguienteNumeral() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COALESCE(MAX(numeral), 0) + 1 FROM actividades", null)) { return c.moveToFirst() ? c.getInt(0) : 1; }
    }

    /** Crea una actividad. Devuelve {numeral, uuid}. datos: lo mismo que se manda al PC. */
    Object[] crearActividad(String nombre, String datos) {
        int n = siguienteNumeral();
        String uuid = nuevoUuid();
        ContentValues v = new ContentValues();
        v.put("numeral", n);
        v.put("nombre", nombre);
        v.put("uuid", uuid);
        v.put("datos", datos == null ? "" : datos);
        v.put("creado", System.currentTimeMillis());
        getWritableDatabase().insert("actividades", null, v);
        return new Object[]{n, uuid};
    }

    /** Borra la actividad; sus contactos se quedan en el LOG (como en el PC). */
    void borrarActividad(int numeral) {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("UPDATE qsos SET actividad_numeral = 0, act_uuid = '' WHERE actividad_numeral = ?", new Object[]{numeral});
        db.delete("actividades", "numeral = ?", new String[]{String.valueOf(numeral)});
    }

    /** Los datos completos de la actividad tal como los conoce el PC ("" si llegó antes de la 0.16 y aún no se han vuelto a traer). */
    String datosActividad(int numeral) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COALESCE(datos,'') FROM actividades WHERE numeral = ?", new String[]{String.valueOf(numeral)})) {
            return c.moveToFirst() ? c.getString(0) : "";
        }
    }

    /** Cambia el nombre de la actividad (y el de sus contactos), y guarda los datos que se mandan al PC. */
    void renombrarActividad(int numeral, String nombre, String datos) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("nombre", nombre);
        v.put("datos", datos);
        db.update("actividades", v, "numeral = ?", new String[]{String.valueOf(numeral)});
        db.execSQL("UPDATE qsos SET actividad = ? WHERE actividad_numeral = ?", new Object[]{nombre, numeral});
    }

    String nombreActividad(int numeral) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT nombre FROM actividades WHERE numeral = ?", new String[]{String.valueOf(numeral)})) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    /** Numeral de la actividad del móvil con ese identificador (0 si no está). */
    int numeralDeUuid(String uuid) {
        try (android.database.Cursor c = getReadableDatabase().rawQuery("SELECT numeral FROM actividades WHERE uuid = ?", new String[]{uuid})) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    String uuidActividad(int numeral) {
        if (numeral <= 0) return "";
        try (Cursor c = getReadableDatabase().rawQuery("SELECT uuid FROM actividades WHERE numeral = ?", new String[]{String.valueOf(numeral)})) {
            return c.moveToFirst() && c.getString(0) != null ? c.getString(0) : "";
        }
    }

    // ------------------------------------------------------------------ cola de lo que hay que mandar al PC

    void encolar(String linea) {
        ContentValues v = new ContentValues();
        v.put("linea", linea);
        getWritableDatabase().insert("pendientes", null, v);
        alColaPares(linea);
    }

    /** Lo apunta también para los móviles o tablets emparejados con este (si hay alguno). */
    void alColaPares(String linea) {
        try {
            if (!hayPares) return;
            ContentValues v = new ContentValues();
            v.put("linea", linea);
            v.put("dev", Nube.decodificar(linea).getOrDefault("dev", ""));
            getWritableDatabase().insert("cola_pares", null, v);
        } catch (Exception ignored) { }
    }

    /** Lo pone Central: si no hay ningún móvil o tablet emparejado con este, no se guarda nada en la cola. */
    static volatile boolean hayPares = false;

    /** Líneas de la cola posteriores a «desde», sin las que hizo ese mismo aparato: {id, linea}. */
    List<Object[]> colaPares(long desde, String excluirDev, int limite) {
        List<Object[]> r = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id, linea FROM cola_pares WHERE id > ? AND COALESCE(dev,'') <> ? ORDER BY id LIMIT " + limite,
                new String[]{String.valueOf(desde), excluirDev})) {
            while (c.moveToNext()) r.add(new Object[]{c.getLong(0), c.getString(1)});
        }
        return r;
    }

    long maxColaPares() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COALESCE(MAX(id),0) FROM cola_pares", null)) { return c.moveToFirst() ? c.getLong(0) : 0; }
    }

    /** Ya lo tienen todos los emparejados: fuera de la cola. */
    void limpiarColaPares(long hasta) { getWritableDatabase().delete("cola_pares", "id <= ?", new String[]{String.valueOf(hasta)}); }

    List<Object[]> pendientes() {
        List<Object[]> r = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id, linea FROM pendientes ORDER BY id LIMIT 5000", null)) {
            while (c.moveToNext()) r.add(new Object[]{c.getLong(0), c.getString(1)});
        }
        return r;
    }

    int numPendientes() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM pendientes", null)) { return c.moveToFirst() ? c.getInt(0) : 0; }
    }

    void quitarPendientes(List<Long> ids) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Long id : ids) db.delete("pendientes", "id = ?", new String[]{String.valueOf(id)});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // ------------------------------------------------------------------ lo que llega del PC

    /** Aplica las líneas recibidas (las del operador de este móvil). Devuelve cuántas se han aplicado. */
    int aplicarLineas(List<String> lineas, String op, String miMarca) throws Exception {
        List<SortedMap<String, String>> ls = new ArrayList<>();
        for (String l : lineas) ls.add(Nube.decodificar(l));
        // En el orden en que se hicieron, y las actividades antes que sus contactos
        Collections.sort(ls, (a, b) -> {
            int ta = "ACT".equals(a.get("t")) ? 0 : 1, tb = "ACT".equals(b.get("t")) ? 0 : 1;
            if (ta != tb) return ta - tb;
            return Long.compare(largo(a.get("f")), largo(b.get("f")));
        });
        int n = 0;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (SortedMap<String, String> m : ls) {
                if (!op.equalsIgnoreCase(m.getOrDefault("op", ""))) continue;   // de otro operador
                if (miMarca.equals(m.getOrDefault("dev", ""))) continue;        // es mía
                String tipo = m.getOrDefault("t", ""), k = m.getOrDefault("k", "");
                if (k.isEmpty()) continue;
                boolean borrar = "1".equals(m.get("del"));
                long f = largo(m.get("f"));
                SortedMap<String, String> x = Nube.decodificar(m.getOrDefault("d", ""));
                if ("QSO".equals(tipo)) { if (aplicarQso(db, k, borrar, f, x)) n++; }
                else if ("ACT".equals(tipo)) { aplicarActividad(db, k, borrar, x); n++; }
                else continue;
                try { alColaPares(Nube.codificar(m)); } catch (Exception ignored) { }   // también para los emparejados con este
            }
            // Contactos que llegaron antes que su actividad
            db.execSQL("UPDATE qsos SET actividad_numeral = (SELECT a.numeral FROM actividades a WHERE a.uuid = qsos.act_uuid), "
                    + "actividad = (SELECT a.nombre FROM actividades a WHERE a.uuid = qsos.act_uuid) "
                    + "WHERE COALESCE(act_uuid,'') <> '' AND EXISTS (SELECT 1 FROM actividades a WHERE a.uuid = qsos.act_uuid)");
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return n;
    }

    private static long largo(String s) {
        try { return Long.parseLong(s); } catch (Exception e) { return 0; }
    }

    private boolean aplicarQso(SQLiteDatabase db, String uuid, boolean borrar, long f, SortedMap<String, String> x) {
        long fLocal = -1;
        try (Cursor c = db.rawQuery("SELECT COALESCE(f,0) FROM qsos WHERE uuid = ?", new String[]{uuid})) { if (c.moveToFirst()) fLocal = c.getLong(0); }
        if (borrar) {
            db.delete("qsos", "uuid = ?", new String[]{uuid});
            return fLocal >= 0;
        }
        int qslLlega = (int) largo(x.getOrDefault("qsl", "0"));
        String confLlega = x.getOrDefault("conf", "");
        if (fLocal >= 0 && qslLlega != 0)   // las confirmaciones solo se suman, nunca se quitan (como en el PC)
            // 0.52: menos las de papel, que se marcan y se quitan a mano: ahí vale lo último
            db.execSQL("UPDATE qsos SET qsl = (COALESCE(qsl,0) & ~?) | ? WHERE uuid = ?", new Object[]{(qslLlega & PAPEL_TOCADO) != 0 ? PAPEL_ENV | PAPEL_REC : 0, qslLlega, uuid});
        if (fLocal >= 0 && !confLlega.isEmpty())   // con quién está confirmado: solo si aquí aún no se sabe
            db.execSQL("UPDATE qsos SET conf = ? WHERE uuid = ? AND COALESCE(conf,'') = ''", new Object[]{confLlega, uuid});
        if (fLocal > f) return qslLlega != 0 || !confLlega.isEmpty();   // aquí hay algo más nuevo
        if (fLocal >= 0 && "1".equals(x.get("corr"))) {   // corregido en otro móvil: solo lo que se deja corregir
            ContentValues c = new ContentValues();
            c.put("indicativo", x.getOrDefault("ind", "").toUpperCase());
            c.put("nombre", x.getOrDefault("nom", ""));
            c.put("qth", x.getOrDefault("qth", ""));
            c.put("grid", x.getOrDefault("grid", ""));
            c.put("rst_s", x.getOrDefault("rsts", ""));
            c.put("rst_r", x.getOrDefault("rstr", ""));
            c.put("comentario", x.getOrDefault("com", ""));
            if (x.containsKey("via")) c.put("via", Via.limpia(x.get("via")));
            c.put("f", f);
            db.update("qsos", c, "uuid = ?", new String[]{uuid});
            return true;
        }
        ContentValues v = new ContentValues();
        v.put("indicativo", x.getOrDefault("ind", "").toUpperCase());
        v.put("fecha", x.getOrDefault("fecha", ""));
        v.put("hora", x.getOrDefault("hora", ""));
        v.put("banda", x.getOrDefault("banda", ""));
        v.put("modo", x.getOrDefault("modo", ""));
        v.put("rst_s", x.getOrDefault("rsts", ""));
        v.put("rst_r", x.getOrDefault("rstr", ""));
        v.put("nombre", x.getOrDefault("nom", ""));
        v.put("qth", x.getOrDefault("qth", ""));
        v.put("grid", x.getOrDefault("grid", ""));
        v.put("freq", x.getOrDefault("ftx", ""));
        v.put("freq_rx", x.getOrDefault("frx", ""));
        if (x.containsKey("via")) v.put("via", Via.limpia(x.get("via")));   // 0.54: si no viene (un móvil sin actualizar no la manda), se queda la que hay
        v.put("comentario", x.getOrDefault("com", ""));
        String act = x.getOrDefault("act", "");
        v.put("act_uuid", act);
        int numeral = 0;
        String nombreAct = "";
        if (!act.isEmpty()) {
            try (Cursor c = db.rawQuery("SELECT numeral, nombre FROM actividades WHERE uuid = ?", new String[]{act})) {
                if (c.moveToFirst()) { numeral = c.getInt(0); nombreAct = c.getString(1); }
            }
        }
        v.put("actividad_numeral", numeral);
        v.put("actividad", nombreAct);
        v.put("operador", x.getOrDefault("est", ""));
        v.put("f", f);
        if (fLocal < 0) { v.put("qsl", qslLlega); v.put("conf", confLlega); }
        if (fLocal >= 0) db.update("qsos", v, "uuid = ?", new String[]{uuid});
        else {
            v.put("uuid", uuid);
            v.put("creado", System.currentTimeMillis());
            db.insert("qsos", null, v);
        }
        return true;
    }

    private void aplicarActividad(SQLiteDatabase db, String uuid, boolean borrar, SortedMap<String, String> x) {
        int numeral = -1;
        try (Cursor c = db.rawQuery("SELECT numeral FROM actividades WHERE uuid = ?", new String[]{uuid})) { if (c.moveToFirst()) numeral = c.getInt(0); }
        if (borrar) {
            if (numeral < 0) return;
            db.execSQL("UPDATE qsos SET actividad_numeral = 0, act_uuid = '' WHERE actividad_numeral = ?", new Object[]{numeral});
            db.delete("actividades", "numeral = ?", new String[]{String.valueOf(numeral)});
            return;
        }
        String nombre = x.getOrDefault("nombre", "ACTIVIDAD");
        String datos;
        try { datos = Nube.codificar(x); } catch (Exception e) { datos = ""; }
        if (numeral < 0) {
            int n;
            try (Cursor c = db.rawQuery("SELECT COALESCE(MAX(numeral), 0) + 1 FROM actividades", null)) { n = c.moveToFirst() ? c.getInt(0) : 1; }
            ContentValues v = new ContentValues();
            v.put("numeral", n);
            v.put("nombre", nombre);
            v.put("uuid", uuid);
            v.put("creado", System.currentTimeMillis());
            v.put("datos", datos);
            db.insert("actividades", null, v);
        } else {
            ContentValues v = new ContentValues();
            v.put("nombre", nombre);
            v.put("datos", datos);
            db.update("actividades", v, "uuid = ?", new String[]{uuid});
            db.execSQL("UPDATE qsos SET actividad = ? WHERE actividad_numeral = ?", new Object[]{nombre, numeral});
        }
    }
}
