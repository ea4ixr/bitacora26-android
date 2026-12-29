package es.bitacora26.movil;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;

import com.hoho.android.usbserial.driver.UsbSerialDriver;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * La emisora conectada al móvil por el cable USB (OTG). Usa RigDirecto, copiado tal cual del programa del PC,
 * así las órdenes a la emisora son exactamente las mismas que manda Bitácora 26 en el PC.
 */
final class CatMovil {

    private CatMovil() { }

    static final String[] MODELOS = {
            // Kenwood
            "Kenwood TS-870", "Kenwood TS-570", "Kenwood TS-590S", "Kenwood TS-590SG", "Kenwood TS-2000", "Kenwood TS-480", "Kenwood TS-890S",
            "Kenwood TS-850", "Kenwood TS-450S", "Kenwood TS-690S", "Kenwood TS-950S / TS-950SDX", "Kenwood TS-50S", "Kenwood TS-140S",
            "Kenwood TS-680S", "Kenwood TS-940S", "Kenwood TS-440S", "Kenwood TS-790",
            // Yaesu de CAT nuevo (texto)
            "Yaesu FT-891", "Yaesu FT-991 / FT-991A", "Yaesu FT-710", "Yaesu FTX-1", "Yaesu FTDX10", "Yaesu FTDX101D", "Yaesu FTDX101MP",
            "Yaesu FT-DX3000", "Yaesu FT-DX1200", "Yaesu FT-DX5000", "Yaesu FT-DX9000", "Yaesu FT-2000", "Yaesu FT-950", "Yaesu FT-450 / FT-450D",
            // Yaesu «todo modo»
            "Yaesu FT-817 / FT-818", "Yaesu FT-857 / FT-857D", "Yaesu FT-897 / FT-897D", "Yaesu FT-847",
            // Yaesu de HF antiguas
            "Yaesu FT-840", "Yaesu FT-890", "Yaesu FT-900", "Yaesu FT-600", "Yaesu FT-920", "Yaesu FT-990 (ROM 1.3)", "Yaesu FT-1000D",
            "Yaesu FT-1000MP / MARK-V", "Yaesu FT-100 / FT-100D",
            // Icom
            "Icom IC-7300", "Icom IC-7300MK2", "Icom IC-705", "Icom IC-9700", "Icom IC-7610", "Icom IC-7100", "Icom IC-905", "Icom IC-7851", "Icom IC-7850",
            "Icom IC-7760", "Icom IC-7000", "Icom IC-7200", "Icom IC-7410", "Icom IC-7600", "Icom IC-7700", "Icom IC-7800", "Icom IC-9100",
            "Icom IC-718", "Icom IC-746", "Icom IC-746PRO", "Icom IC-7400", "Icom IC-756", "Icom IC-756PRO", "Icom IC-756PROII", "Icom IC-756PROIII",
            "Icom IC-703", "Icom IC-706", "Icom IC-706MKII", "Icom IC-706MKIIG", "Icom IC-910", "Icom IC-735", "Icom IC-820H", "Icom IC-821H",
            // 0.52 (PC 2.49): Icom más antiguas (frecuencia y modo)
            "Icom IC-707", "Icom IC-725", "Icom IC-726", "Icom IC-728", "Icom IC-729", "Icom IC-736", "Icom IC-737", "Icom IC-738", "Icom IC-751", "Icom IC-761",
            "Icom IC-765", "Icom IC-775", "Icom IC-781", "Icom IC-970", "Icom IC-271", "Icom IC-275", "Icom IC-471", "Icom IC-475", "Icom IC-575", "Icom IC-1275",
            // Xiegu (hablan como Icom)
            "Xiegu G90 (CI-V como Icom)", "Xiegu X6100 (CI-V como Icom)", "Xiegu X6200 (CI-V como Icom)", "Xiegu X5105 (CI-V como Icom)",
            "Xiegu X108G (CI-V como Icom)",
            // Elecraft y otras compatibles con Kenwood
            "Elecraft K3 / K3S", "Elecraft KX3", "Elecraft KX2", "Elecraft K4", "Elecraft K2",
            "Lab599 TX-500", "QRP Labs QDX / QMX",
            "Otra (solo frecuencia y modo)"};

    static final String PERMISO = "es.bitacora26.movil.PERMISO_USB";

    static volatile RigDirecto rig;
    static volatile String modelo = "";
    static volatile String estado = "Sin conectar";
    static volatile boolean conectando = false;

    // Lo último que ha dicho la emisora de la potencia y del acoplador (respuestas «PC…» y «AC…»)
    static volatile int potencia = -1;
    static volatile long potenciaMs = 0;
    static volatile String ultimoAc = "";
    static volatile long ultimoAcMs = 0;

    private static final List<String> REGISTRO = new ArrayList<>();

    /** Lo que va pasando (para «Ver lo que pasa»), como el registro del CAT del PC. */
    static void registro(String t) {
        String h = new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date());
        synchronized (REGISTRO) {
            REGISTRO.add(h + "  " + t);
            if (REGISTRO.size() > 300) REGISTRO.subList(0, 100).clear();
        }
        // 0.41: al registro de la app, lo importante (FT8 y lo que falla); no cada orden a la emisora
        RegistroMovil.info("Emisora: " + t);   // 0.43: todo lo de la emisora al registro (son pocas líneas)
    }

    static String registroTexto() {
        synchronized (REGISTRO) { return String.join("\n", REGISTRO); }
    }

    static String modeloCorto(String m) { return m.replaceFirst("^(Kenwood|Yaesu|Icom|Elecraft)\\s+", ""); }

    static boolean conectada() { RigDirecto r = rig; return r != null && r.contesta(); }

    static boolean abierta() { return rig != null; }

    /** El cable que ha elegido el usuario cuando hay varios (vendor:product), o "" = el primero. */
    static volatile String cableElegido = "";

    static String claveCable(UsbDevice d) { return d.getVendorId() + ":" + d.getProductId(); }

    /**
     * Los cables de emisora enchufados, los buenos primero. Se quitan los que no tienen ningún puerto (por ejemplo el
     * «USB BillBoard» que enseñan algunos adaptadores y hubs USB-C: no es un cable de emisora). Primero los chips de
     * siempre (Silicon Labs CP210x de Yaesu e Icom, FTDI, CH340, Prolific) y al final los genéricos (CDC).
     */
    static java.util.List<UsbDevice> cablesEnchufados(Context c) {
        java.util.List<UsbDevice> buenos = new java.util.ArrayList<>(), genericos = new java.util.ArrayList<>();
        UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        if (m == null) return buenos;
        for (UsbDevice d : m.getDeviceList().values()) {
            UsbSerialDriver dr = PuertoSerie.controlador(m, d);
            if (dr == null || dr.getPorts().isEmpty()) continue;
            String nombre = d.getProductName() == null ? "" : d.getProductName().toLowerCase(Locale.ROOT);
            if (nombre.contains("billboard")) continue;
            if (dr instanceof com.hoho.android.usbserial.driver.CdcAcmSerialDriver) genericos.add(d); else buenos.add(d);
        }
        buenos.addAll(genericos);
        return buenos;
    }

    /** El cable de la emisora (el elegido si hay varios; si no, el mejor), o null. */
    static UsbDevice cableEnchufado(Context c) {
        java.util.List<UsbDevice> l = cablesEnchufados(c);
        for (UsbDevice d : l) if (claveCable(d).equals(cableElegido)) return d;
        return l.isEmpty() ? null : l.get(0);
    }

    /** Cuántos puertos tiene el cable (la FT-891 trae 2: el primero, Enhanced, es el del CAT). */
    static int puertosDe(Context c, UsbDevice d) {
        UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        UsbSerialDriver dr = PuertoSerie.controlador(m, d);
        return dr == null ? 0 : dr.getPorts().size();
    }

    /** Nombre del chip del cable, para que se vea qué ha encontrado. */
    static String nombreCable(Context c, UsbDevice d) {
        UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        UsbSerialDriver dr = PuertoSerie.controlador(m, d);
        String chip = dr == null ? "desconocido" : dr.getClass().getSimpleName().replace("SerialDriver", "");
        String p = d.getProductName() == null ? "" : d.getProductName();
        return (p.isEmpty() ? "Cable USB" : p) + " (" + chip + ")";
    }

    static boolean tienePermiso(Context c, UsbDevice d) {
        UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        return m != null && d != null && m.hasPermission(d);
    }

    static void pedirPermiso(Context c, UsbDevice d) {
        UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        int f = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        Intent i = new Intent(PERMISO).setPackage(c.getPackageName());
        m.requestPermission(d, PendingIntent.getBroadcast(c, 0, i, f));
    }

    /** 0.52 (PC 2.49): la dirección CI-V con la que contestó la Icom, si no es la de fábrica (0 = la de fábrica). La guarda la pantalla para la próxima vez. */
    static volatile int civ = 0;

    /**
     * Conecta con la emisora (en segundo plano: tarda). baudios = la que funcionó la última vez (0 = ninguna): se prueba primero.
     * Devuelve un texto con lo que ha pasado (null = bien).
     */
    static String conectar(Context c, String mod, int puerto, int baudios, java.util.function.Consumer<String> avance) {
        desconectar();
        conectando = true;
        try {
            UsbManager m = (UsbManager) c.getSystemService(Context.USB_SERVICE);
            UsbDevice d = cableEnchufado(c);
            if (d == null) return "No hay ningún cable de emisora enchufado al móvil.";
            if (!m.hasPermission(d)) return "Falta el permiso para usar el cable USB.";
            if (!RigDirecto.admite(mod)) return "La " + mod + " todavía no se puede conectar.";
            PuertoSerie.usb = m;
            PuertoSerie.dispositivo = d;
            String com = "USB" + puerto;
            // La velocidad la busca siempre sola, probando primero la que funcionó la última vez (así conecta enseguida)
            long[] rv = RigDirecto.buscarVelocidad(mod, com, baudios, civ, avance);
            int b = (int) rv[0], dir = rv.length > 2 ? (int) rv[2] : 0;      // 0.52: y la dirección CI-V de las Icom
            if (avance != null) avance.accept("Conectando a " + b + " baudios…");
            RigDirecto r = RigDirecto.abrir(mod, com, b, dir);
            civ = dir == RigDirecto.direccionCiv(mod) ? 0 : dir;
            r.alResponder(CatMovil::respuesta);
            rig = r;
            RigDirecto.actual = r;
            modelo = mod;
            estado = "Conectada a " + b + " baudios";
            registro("Conectada: " + mod + " · " + nombreCable(c, d) + " · puerto " + puerto + " · " + b + " baudios");
            return null;
        } catch (Exception e) {
            registro("No conecta: " + e.getMessage());
            estado = "Sin conectar";
            return e.getMessage();
        } finally {
            conectando = false;
        }
    }

    /** Las velocidades que ha encontrado: «buscar» guarda la que contesta para la próxima vez. */
    static int ultimaVelocidad(String texto) {
        try { return Integer.parseInt(texto.replaceAll("[^0-9]", "")); } catch (Exception e) { return 0; }
    }

    static void desconectar() {
        RigDirecto r = rig;
        rig = null;
        if (r != null) {
            try { r.put("Tx", RigDirecto.PM_RX); } catch (Exception ignored) { }   // por si estaba transmitiendo
            try { r.cerrar(); } catch (Exception ignored) { }
            registro("Desconectada");
        }
        estado = "Sin conectar";
    }

    /** 0.44 (Javier): mientras se transmite, se apuntan las respuestas de la emisora (medidores, menús, modo, potencia). */
    static volatile boolean diagnostico = false;
    /** 0.47: lo último que ha dicho el medidor de potencia de la emisora (RM5, 0-255) y cuándo. */
    static volatile int medidorPo = -1;
    static volatile long medidorPoMs = 0;
    /** 0.47: lo último que ha dicho la emisora a «TX;» (si está transmitiendo) y cuándo. */
    static volatile boolean txCat = false;
    static volatile long txCatMs = 0;

    /** Pregunta algo a la emisora sin esperar (la respuesta, si diagnostico, va al registro). */
    static void preguntar(String c) { RigDirecto r = rig; if (r != null) try { r.pregunta(c); } catch (Exception ignored) { } }

    private static void respuesta(String r) {
        if (r.length() < 2) return;
        FiltroFt8.llega(r);      // 0.51
        String p = r.substring(0, 2).toUpperCase(Locale.ROOT);
        if (diagnostico && (p.equals("RM") || p.equals("TX") || p.equals("EX") || p.equals("MD") || p.equals("PC") || p.startsWith("?")))
            registro("Emisora dice: " + r.trim());
        String carga = r.substring(2).replace(";", "");
        if (p.equals("EX") && carga.startsWith("0811") && carga.length() >= 7) {
            try { volumenDatos = Integer.parseInt(carga.substring(4, 7)); volumenDatosMs = System.currentTimeMillis(); } catch (Exception ignored) { }
        }
        if (p.equals("AC")) { ultimoAc = carga; ultimoAcMs = System.currentTimeMillis(); }
        if (p.equals("TX") && !carga.isEmpty()) { txCat = carga.charAt(0) != '0'; txCatMs = System.currentTimeMillis(); }
        if (p.equals("RM") && carga.startsWith("5") && carga.length() >= 4) {   // 0.47: medidor de potencia (PO) de Yaesu
            try { medidorPo = Integer.parseInt(carga.substring(1, 4)); medidorPoMs = System.currentTimeMillis(); } catch (Exception ignored) { }
        }
        if (p.equals("PC")) {
            String d = carga.replaceAll("[^0-9]", "");
            if (!d.isEmpty() && d.length() <= 3) { potencia = Integer.parseInt(d); potenciaMs = System.currentTimeMillis(); }
        }
    }

    // ---------------- Lo que se ve ----------------
    static long frecuencia() { RigDirecto r = rig; try { return r == null ? 0 : r.getInt("Freq") & 0xFFFFFFFFL; } catch (Exception e) { return 0; } }
    static long frecuenciaB() { RigDirecto r = rig; try { return r == null ? 0 : r.getInt("FreqB") & 0xFFFFFFFFL; } catch (Exception e) { return 0; } }
    static int modoPm() { RigDirecto r = rig; try { return r == null ? 0 : r.getInt("Mode"); } catch (Exception e) { return 0; } }
    static boolean transmite() { RigDirecto r = rig; try { return r != null && r.getInt("Tx") == RigDirecto.PM_TX; } catch (Exception e) { return false; } }
    static boolean split() { RigDirecto r = rig; try { return r != null && r.getInt("Split") == RigDirecto.PM_SPLITON; } catch (Exception e) { return false; } }
    static boolean vfoB() {
        RigDirecto r = rig;
        try {
            int v = r == null ? 0 : r.getInt("Vfo");
            return v == RigDirecto.PM_VFOBB || v == RigDirecto.PM_VFOBA || v == RigDirecto.PM_VFOB;
        } catch (Exception e) { return false; }
    }

    /** El modo como se escribe en el LOG. */
    static String modoTexto(int pm) {
        if (pm == RigDirecto.PM_SSB_U || pm == RigDirecto.PM_SSB_L) return pm == RigDirecto.PM_SSB_U ? "USB" : "LSB";
        if (pm == RigDirecto.PM_CW_U || pm == RigDirecto.PM_CW_L) return "CW";
        if (pm == RigDirecto.PM_FM) return "FM";
        if (pm == RigDirecto.PM_C4FM) return "C4FM";   // 0.53
        if (pm == RigDirecto.PM_AM) return "AM";
        if (pm == RigDirecto.PM_DIG_U || pm == RigDirecto.PM_DIG_L) return "DIGI";
        return "";
    }

    // ---------------- Lo que se manda ----------------
    static String poner(String propiedad, int valor) {
        RigDirecto r = rig;
        if (r == null) return "La emisora no está conectada.";
        try { r.put(propiedad, valor); return null; }
        catch (Exception e) { registro("No se puede: " + e.getMessage()); return e.getMessage(); }
    }

    static String ponerFrecuencia(long hz) {
        if (rig != null && hz > topeHz(modelo)) {      // 0.52
            String b = Frecuencia.banda(hz / 1_000_000.0);
            return "La " + modeloCorto(modelo) + " no llega a " + (b == null ? hz / 1_000_000 + " MHz" : b) + ": no se le ha mandado nada.";
        }
        return poner("Freq", (int) hz);
    }

    /**
     * 0.52, como el PC (2.50): hasta dónde llegan las Yaesu que solo tienen HF y 6 m. Con 2 m y 70 cm no aceptaban la frecuencia, pero sí el modo: se quedaban
     * en FM en la banda en la que estuvieran. De las demás no se sabe: se les manda, como siempre.
     */
    static int topeHz(String modelo) {
        String m = modelo == null ? "" : modelo.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (m.contains("FT891")) return 56_000_000;
        if (m.contains("FT710") || m.contains("FTDX10")) return 75_000_000;   // también la FTDX101
        return Integer.MAX_VALUE;
    }

    /** Modo del LOG (USB, LSB, CW, AM, FM, DATA…) → modo de la emisora. */
    static String ponerModo(String m) {
        int pm = switch (m) {
            case "USB" -> RigDirecto.PM_SSB_U; case "LSB" -> RigDirecto.PM_SSB_L; case "CW" -> RigDirecto.PM_CW_U;
            case "CW-R" -> RigDirecto.PM_CW_L; case "AM" -> RigDirecto.PM_AM; case "FM" -> RigDirecto.PM_FM;
            case "DATA", "DATA-U", "FT8", "FT4", "RTTY", "PSK31" -> RigDirecto.PM_DIG_U; case "DATA-L" -> RigDirecto.PM_DIG_L;
            default -> 0;
        };
        if (pm == 0) return "Ese modo no se manda a la emisora.";
        return poner("Mode", pm);
    }

    /**
     * Modo DATA (DATA-U) para FT8, como «Datos (DATA-U)» del PC: en los Yaesu modernos (FT-891, FT-991, FT-710, FTDX10, FTDX101)
     * se manda la orden directa MD0C; y en las demás el modo de datos normal.
     */
    static String ponerModoDatos() {
        String t = modelo.toUpperCase(Locale.ROOT).replace(" ", "").replace("-", "");
        if (t.contains("FT891") || t.contains("FT991") || t.contains("FT710") || t.contains("FTDX10") || t.contains("FTDX101")) {
            if (rig == null) return "La emisora no está conectada.";
            orden("MD0C;");
            return null;
        }
        return poner("Mode", RigDirecto.PM_DIG_U);
    }

    /** 0.51, como el PC (2.53): en las Kenwood, el modo «datos» del cable es FSK, que solo vale para RTTY con su propio aparato. FT8 va por sonido, en USB. */
    static boolean ft8EnUsb() { return modelo.startsWith("Kenwood"); }

    /** El modo de la emisora para FT8 y FT4: datos, o USB en las Kenwood. */
    static String ponerModoFt8() { return ft8EnUsb() ? ponerModo("USB") : ponerModoDatos(); }

    /**
     * 0.50, como el PC (2.50): a una frecuencia y en un modo («DATA» = el de FT8; null = sin tocar el modo). Al cambiar de modo, la FT-891
     * mueve la frecuencia lo que tenga puesto en PITCH (610 Hz: visto con la de Javier, 25-dic-2026). Por eso, después del modo, la frecuencia otra vez.
     */
    static String irA(long hz, String m) {
        String e = ponerFrecuencia(hz);
        if (e != null || m == null) return e;
        if (m.equals("DATA")) ponerModoFt8(); else ponerModo(m);
        e = ponerFrecuencia(hz);
        if (m.equals("DATA")) FiltroFt8.abrir();      // 0.51
        return e;
    }

    /** 0.50: al modo de FT8 sin moverse de donde está. Si ya está en datos, como siempre. */
    static String aDatosSinMoverse() {
        int pm = modoPm();
        long f = ft8EnUsb() ? pm == RigDirecto.PM_SSB_U ? 0 : frecuencia() : pm == RigDirecto.PM_DIG_U || pm == RigDirecto.PM_DIG_L ? 0 : frecuencia();
        String e = ponerModoFt8();
        if (f > 0) FiltroFt8.abrir();      // 0.51: no estaba en datos
        return e != null || f <= 0 ? e : ponerFrecuencia(f);
    }

    // ---------------- Volumen del sonido que sale de la emisora hacia el móvil (0.36) ----------------
    // FT-891: menú 08-11 DATA OUT LEVEL (0-100), por CAT con la orden EX0811. EN PRUEBAS.
    static volatile int volumenDatos = -1;
    static volatile long volumenDatosMs = 0;

    /** ¿Se puede cambiar por CAT el volumen de datos de esta emisora? */
    static boolean volumenPorCat() { return rig != null && modelo.contains("FT-891"); }

    static void ponerVolumenDatos(int v) {
        v = Math.max(0, Math.min(100, v));
        orden(String.format(Locale.ROOT, "EX0811%03d;", v));
        volumenDatos = v;
    }

    /** Pregunta a la emisora el volumen de datos (la respuesta llega a «volumenDatos»). Devuelve -1 si no contesta. */
    static int leerVolumenDatos() throws InterruptedException {
        long desde = System.currentTimeMillis();
        for (int i = 0; i < 3; i++) {
            RigDirecto r = rig;
            if (r == null) return -1;
            try { r.pregunta("EX0811;"); } catch (Exception ignored) { }
            for (int k = 0; k < 12; k++) { Thread.sleep(100); if (volumenDatosMs > desde) return volumenDatos; }
        }
        return -1;
    }

    static String ptt(boolean tx) { return poner("Tx", tx ? RigDirecto.PM_TX : RigDirecto.PM_RX); }

    static String ponerSplit(boolean si) { return poner("Split", si ? RigDirecto.PM_SPLITON : RigDirecto.PM_SPLITOFF); }

    static String ponerVfo(boolean b) { return poner("Vfo", b ? RigDirecto.PM_VFOB : RigDirecto.PM_VFOA); }

    static String igualarVfo() { return poner("Vfo", RigDirecto.PM_VFOEQUAL); }

    static void orden(String o) { RigDirecto r = rig; if (r != null) try { r.orden(o); registro("Orden: " + o); } catch (Exception e) { registro("No se puede: " + e.getMessage()); } }

    // ---------------- Potencia (como el mando PWR del PC) ----------------
    /** {mínimo, máximo} en vatios, o null si el PC no la deja tocar en esta emisora. */
    static int[] potenciaRango(String m) {
        if (m == null) return null;
        RigDirecto.Familia f = RigDirecto.familia(m);
        if (f == RigDirecto.Familia.KENWOOD) {
            if (m.contains("TS-570")) return new int[]{5, 100};
            return new int[]{m.startsWith("Elecraft") ? 0 : 10, 100};
        }
        if (f == RigDirecto.Familia.YAESU) {
            if (m.contains("FT-891")) return new int[]{5, 100};   // como el mando PWR de la FT-891 en el PC (PC005-PC100)
            if (m.contains("FTDX101MP")) return new int[]{5, 200};
            for (String y : new String[]{"991", "FT-950", "DX1200", "DX3000", "FTDX10", "FTDX101D", "FT-710"}) if (m.contains(y)) return new int[]{5, 100};
        }
        return null;
    }

    static void ponerPotencia(int w) { orden(String.format(Locale.ROOT, "PC%03d;", w)); potencia = w; }

    static int leerPotencia() throws InterruptedException {
        long desde = System.currentTimeMillis();
        for (int i = 0; i < 3; i++) {
            RigDirecto r = rig;
            if (r == null) return -1;
            try { r.pregunta("PC;"); } catch (Exception ignored) { }
            for (int k = 0; k < 12; k++) { Thread.sleep(100); if (potenciaMs > desde) return potencia; }
        }
        return -1;
    }

    // ---------------- ACOPLAR (igual que el PC 2.05: solo emisoras con acoplador dentro) ----------------
    static final int POTENCIA_ACOPLAR = 10;

    /** "YAESU", "KENWOOD", "KENWOOD570" (o null si no lleva acoplador dentro o aún no se hace en el móvil). */
    static String acopladorInterno(String m) {
        if (m == null) return null;
        if (m.contains("FTX-1") || m.contains("FT-891")) return null;   // la FT-891 no lo lleva dentro (el FC-50 es aparte)
        for (String y : new String[]{"FT-991", "FT-710", "FTDX10", "FT-950", "DX1200", "DX3000", "DX5000", "DX9000", "FT-2000", "FT-450"})
            if (m.contains(y)) return "YAESU";
        if (m.contains("TS-570")) return "KENWOOD570";
        for (String k : new String[]{"TS-870", "TS-590", "TS-2000", "TS-480"}) if (m.contains(k)) return "KENWOOD";
        return null;   // las Icom con acoplador: en el móvil todavía no
    }

    private static void preguntarAc() { RigDirecto r = rig; if (r != null) try { r.pregunta("AC;"); } catch (Exception ignored) { } }

    private static boolean acSintonizando(String tipo, long desde) {
        String c = ultimoAc;
        if (ultimoAcMs <= desde || c == null) return false;
        String d = c.replace(' ', '0');
        if (d.length() < 3) return false;
        char p3 = d.charAt(2);
        return tipo.equals("YAESU") ? (p3 == '2' || p3 == '3') : p3 == '1';
    }

    /** Lo que queda pendiente entre los dos pasos de ACOPLAR. */
    static final class Acople {
        String tipo; int antes; boolean hayQueBajar; Boolean encendidoAntes;
    }

    /** Paso 1: baja a 10 W (y lo comprueba) y enciende el acoplador. Devuelve null y un texto de aviso en error[0] si no se puede. */
    static Acople acoplarPaso1(String[] error) throws InterruptedException {
        String tipo = acopladorInterno(modelo);
        if (tipo == null) { error[0] = "Esta emisora no tiene acoplador dentro que se pueda mandar por el cable."; return null; }
        if (transmite()) { error[0] = "La emisora está transmitiendo. Espera a que termine y vuelve a pulsar ACOPLAR."; return null; }
        Acople a = new Acople();
        a.tipo = tipo;
        registro("ACOPLAR: empieza (" + modelo + ")");
        a.antes = leerPotencia();
        registro("ACOPLAR: potencia de antes = " + (a.antes < 0 ? "no se sabe" : a.antes + " W"));
        a.hayQueBajar = a.antes < 0 || a.antes > POTENCIA_ACOPLAR;
        if (a.hayQueBajar) {
            ponerPotencia(POTENCIA_ACOPLAR);
            Thread.sleep(400);
            int ahora = leerPotencia();
            if (ahora < 0 || ahora > POTENCIA_ACOPLAR) {
                error[0] = "No he podido comprobar que la potencia ha bajado a " + POTENCIA_ACOPLAR + " W"
                        + (ahora > 0 ? " (la emisora dice " + ahora + " W)" : "") + ".\n\nPor seguridad NO he mandado acoplar.";
                registro("ACOPLAR: cancelado, la potencia no baja (" + ahora + ")");
                return null;
            }
        }
        long desdeAc = System.currentTimeMillis();
        for (int i = 0; i < 2 && ultimoAcMs <= desdeAc; i++) {
            preguntarAc();
            for (int k = 0; k < 10 && ultimoAcMs <= desdeAc; k++) Thread.sleep(100);
        }
        if (ultimoAcMs > desdeAc) {
            String d = ultimoAc.replace(' ', '0');
            if (d.length() >= 3) a.encendidoAntes = tipo.equals("YAESU") ? d.charAt(2) != '0' : d.charAt(1) == '1';
        }
        String on = switch (tipo) { case "KENWOOD570" -> "AC 10;"; case "KENWOOD" -> "AC110;"; default -> "AC001;"; };
        if (!Boolean.TRUE.equals(a.encendidoAntes)) orden(on);
        Thread.sleep(500);
        registro("ACOPLAR: potencia a " + POTENCIA_ACOPLAR + " W y acoplador encendido; se pregunta al usuario");
        return a;
    }

    /** Si el usuario cancela: todo como estaba. Devuelve un aviso o null. */
    static String acoplarCancelar(Acople a) {
        String off = switch (a.tipo) { case "KENWOOD570" -> "AC 00;"; default -> "AC000;"; };
        if (Boolean.FALSE.equals(a.encendidoAntes)) orden(off);
        registro("ACOPLAR: cancelado por el usuario");
        if (a.hayQueBajar && a.antes > 0) { ponerPotencia(a.antes); return null; }
        if (a.hayQueBajar) return "Cancelado. La potencia se queda en " + POTENCIA_ACOPLAR + " W porque no sé cuál tenías antes.";
        return null;
    }

    /** Paso 2: acopla, espera a que termine, comprueba y vuelve a poner la potencia. Devuelve el texto para el usuario. */
    static String acoplarPaso2(Acople a) throws InterruptedException {
        long t0 = System.currentTimeMillis();
        switch (a.tipo) {
            case "KENWOOD570" -> orden("AC 11;");
            case "KENWOOD" -> orden("AC111;");
            default -> orden(modelo.contains("FT-710") ? "AC003;" : "AC002;");
        }
        Thread.sleep(1000);
        boolean vistoTx = false, vistoAc = false, termina = false;
        long rxDesde = -1;
        while (System.currentTimeMillis() - t0 < 30_000) {
            long ahora = System.currentTimeMillis();
            boolean tx = transmite();
            if (tx) { vistoTx = true; rxDesde = -1; } else if (rxDesde < 0) rxDesde = ahora;
            if (!tx) preguntarAc();
            boolean sintoniza = acSintonizando(a.tipo, t0);
            if (sintoniza) vistoAc = true;
            boolean quieto = !tx && !sintoniza && rxDesde > 0 && ahora - rxDesde >= 1500;
            if (quieto && (vistoTx || vistoAc) && ahora - t0 >= 3000) { termina = true; break; }
            if (quieto && ahora - t0 >= 15_000) { termina = true; break; }
            Thread.sleep(300);
        }
        registro("ACOPLAR: " + (termina ? "terminado" : "sigue al cabo de 30 s") + " (transmitiendo visto=" + vistoTx + ", acoplador visto=" + vistoAc + ")");
        if (!termina) return "La emisora sigue transmitiendo o acoplando al cabo de 30 segundos.\n\nLa potencia se queda en " + POTENCIA_ACOPLAR + " W. Mira la emisora.";
        Boolean acoplado = null;
        long desde = System.currentTimeMillis();
        for (int i = 0; i < 3 && acoplado == null; i++) {
            preguntarAc();
            for (int k = 0; k < 10 && ultimoAcMs <= desde; k++) Thread.sleep(100);
            if (ultimoAcMs > desde) {
                String d = ultimoAc.replace(' ', '0');
                if (d.length() >= 3) acoplado = a.tipo.equals("YAESU") ? d.charAt(2) == '1' : d.charAt(1) == '1';
            }
        }
        registro("ACOPLAR: acoplador en línea después = " + (acoplado == null ? "no se sabe" : acoplado));
        if (acoplado == null || !acoplado)
            return (acoplado == null ? "La emisora ha terminado, pero no me ha dicho si ha conseguido acoplar."
                    : "La emisora NO ha conseguido acoplar (el acoplador se ha quedado fuera de línea).\nRevisa la antena o prueba en otra frecuencia.")
                    + "\n\nPor seguridad la potencia se queda en " + POTENCIA_ACOPLAR + " W. Mira la ROE en la emisora y súbela tú.";
        if (a.hayQueBajar && a.antes > 0) { ponerPotencia(a.antes); registro("ACOPLAR: potencia devuelta"); return "Acoplado. La potencia vuelve a " + a.antes + " W."; }
        if (a.hayQueBajar) return "Acoplado. La potencia se queda en " + POTENCIA_ACOPLAR + " W porque no sé cuál tenías antes: súbela en la emisora.";
        return "Acoplado.";
    }
}
