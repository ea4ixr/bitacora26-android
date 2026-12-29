package es.bitacora26.movil;

import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * CAT directo: Bitácora 26 habla con la emisora por su puerto COM, sin OmniRig.
 *
 * Cada modelo tiene su «ficha» (Perfil) con la forma de hablar y los ajustes del puerto. Los datos de cada
 * modelo están comprobados con el código de Hamlib (la biblioteca que usan WSJT-X, fldigi y casi todos los
 * programas de radio), no supuestos. Cinco familias:
 *  - KENWOOD: texto que acaba en ";" (Kenwood, Elecraft y compatibles). Lee "IF;" (37 caracteres).
 *  - YAESU: texto que acaba en ";" con el CAT «nuevo» (FT-891, FT-991, FT-710, FTDX…, FT-450, FT-950…).
 *    Cada modelo pone el SPLIT, el VFO y el RIT a su manera (ST / FT0-1 / FT2-3, VS, RT-XT / CF).
 *  - ICOM: CI-V en bytes: FE FE dirección E0 orden datos FD (Icom y Xiegu).
 *  - YAESU_817: bloques de 5 bytes (FT-817/818, FT-857, FT-897, FT-847): pregunta 03 y contesta 5 bytes.
 *  - YAESU_ESTADO: bloques de 5 bytes de las Yaesu de HF antiguas (FT-840, FT-890, FT-900, FT-600, FT-920,
 *    FT-990, FT-1000D, FT-1000MP, FT-100): pregunta 10 y contesta un bloque de estado.
 *
 * Las probadas con la emisora de verdad: Kenwood TS-870, TS-570 y Yaesu FT-891 (no se cambia nada de cómo
 * hablan). Las demás están EN PRUEBAS.
 */
final class RigDirecto implements RigCat {

    // Valores de OmniRig (para que el resto del programa no note la diferencia)
    static final int PM_VFOAA = 0x80, PM_VFOAB = 0x100, PM_VFOBA = 0x200, PM_VFOBB = 0x400, PM_VFOA = 0x800, PM_VFOB = 0x1000,
            PM_VFOEQUAL = 0x2000, PM_VFOSWAP = 0x4000, PM_SPLITON = 0x8000, PM_SPLITOFF = 0x10000,
            PM_RITON = 0x20000, PM_RITOFF = 0x40000, PM_XITON = 0x80000, PM_XITOFF = 0x100000,
            PM_RX = 0x200000, PM_TX = 0x400000, PM_CW_U = 0x800000, PM_CW_L = 0x1000000, PM_SSB_U = 0x2000000,
            PM_SSB_L = 0x4000000, PM_DIG_U = 0x8000000, PM_DIG_L = 0x10000000, PM_AM = 0x20000000, PM_FM = 0x40000000;
    /** 0.53: la voz digital de Yaesu. Como en el PC: no es de OmniRig, solo se usa dentro de la app. */
    static final int PM_C4FM = 0x40000001;
    static final int PM_PARAM_RITOFFSET = 0x20;

    enum Familia { KENWOOD, YAESU, ICOM, YAESU_817, YAESU_ESTADO }

    /** Cómo se codifica la frecuencia en el bloque de estado de las Yaesu antiguas. */
    enum CodFrec { BIN3_X10, BIN4_HZ, BIN4_X10_16, BIN4_X125 }

    /** Ficha de un modelo: todo lo que hace falta para hablar con él. */
    static final class Perfil {
        Familia fam;
        int baudios = 9600, bitsParada = 1;
        int rts = 0;               // 1 = control de flujo RTS/CTS, 0 = RTS encendida, 2 = RTS apagada
        boolean dtr = false;
        int retardoByte = 0;       // ms entre byte y byte (algunas Yaesu antiguas lo necesitan)
        // Kenwood
        String ordenVfo = "FR";    // "FR" o "FN" (TS-50, TS-140, TS-680, TS-940)
        String ordenSplit = "FT";  // "FT" (FR/FT) o "SP" (TS-50, TS-940) o "" (no tiene)
        boolean txPorTq = false;   // Elecraft K3/K4/KX3: si transmite se pregunta con "TQ;"
        boolean ai0 = true;        // mandar "AI0;" al abrir
        // Yaesu de texto
        String splitYaesu = "ST";  // "ST" (ST0/ST1), "FT23" (FT2/FT3) o "FT01" (FT0/FT1)
        boolean tieneVs = true;    // elegir VFO con VS0/VS1 (la FT-891 y la FT-991 no tienen)
        String clarYaesu = "RT";   // "RT" (RT/XT), "RT_SIN_XT" (FT-450), "CF710" (FT-710)
        int cifrasYaesu = 9;       // la primera vez; luego se saca de la longitud de la respuesta IF
        boolean sondeoSplit = true;
        // Icom
        int civ = 0x94;
        boolean frec4 = false;     // frecuencia de 4 bytes (IC-735, IC-820H, IC-821H)
        boolean leeTxIcom = true;  // contesta a 1C 00 (si transmite)
        boolean pttIcom = true;    // se puede transmitir con 1C 00 01
        boolean splitIcom = true;  // tiene 0F (split)
        boolean ritIcom = false;   // tiene 21 01 / 21 02 (RIT / XIT)
        boolean mandosIcom = false; // se le pueden mandar los mandos 14 xx / 16 xx de la pestaña EMISORA
        // Yaesu 817/857/897/847
        int txLectura = 0;         // 0 no se lee, 1 = distinto de FF (FT-817), 2 = bit 7 a 0 (FT-857/897/847)
        boolean ft847 = false, vfoToggle = true, esperaAbrir = false;
        // Yaesu de estado (FT-840…)
        byte[] ordenEstado = {0, 0, 0, 0x02, 0x10};
        int largoEstado = 19, posFrec = 2, posModo = 7, mascaraModo = 0x07;
        CodFrec codFrec = CodFrec.BIN3_X10;
        int[] leerModo = {};       // pares código → modo PM
        int[] ponerModo = {};      // pares modo PM → código (en el 4.º byte, orden 0C)
        boolean pacing = false, pttEstado = true, vfoEstado = true, splitEstado = true;
    }

    /** Icom y Xiegu: modelo, dirección CI-V de fábrica, frecuencia de 4 bytes, lee si transmite, PTT, split, RIT/XIT, mandos. */
    private static final Object[][] ICOM = {
            // modelo, dirección, 4 bytes, lee TX, PTT, split, RIT/XIT, mandos
            {"IC-7300MK2", 0xB6, false, true, true, true, true, true},
            {"IC-7300", 0x94, false, true, true, true, true, true},
            {"IC-705", 0xA4, false, true, true, true, true, true},
            {"IC-9700", 0xA2, false, true, true, true, true, true},
            {"IC-905", 0xAC, false, true, true, true, true, true},
            {"IC-7610", 0x98, false, true, true, true, true, true},
            {"IC-7851", 0x8E, false, true, true, true, true, true},
            {"IC-7850", 0x8E, false, true, true, true, true, true},      // es como la 7851
            {"IC-7760", 0xB2, false, true, true, true, true, true},
            {"IC-7100", 0x88, false, true, true, true, false, true},
            {"IC-7000", 0x70, false, true, true, true, false, true},
            {"IC-7200", 0x76, false, true, true, true, false, true},
            {"IC-7410", 0x80, false, true, true, true, false, true},
            {"IC-7600", 0x7A, false, true, true, true, true, true},
            {"IC-7700", 0x74, false, true, true, true, true, true},
            {"IC-7800", 0x6A, false, true, true, true, true, true},
            {"IC-9100", 0x7C, false, true, true, true, false, true},
            {"IC-746PRO", 0x66, false, true, true, true, false, false},
            {"IC-7400", 0x66, false, true, true, true, false, false},      // es la 746PRO con otro nombre
            {"IC-746", 0x56, false, true, true, true, false, false},
            {"IC-756PROIII", 0x6E, false, false, true, true, false, false},
            {"IC-756PROII", 0x64, false, false, true, true, false, false},
            {"IC-756PRO", 0x5C, false, false, true, true, false, false},
            {"IC-756", 0x50, false, false, false, true, false, false},
            {"IC-718", 0x5E, false, false, false, true, false, false},
            {"IC-703", 0x68, false, true, true, true, false, false},
            {"IC-706MKIIG", 0x58, false, false, false, true, false, false},
            {"IC-706MKII", 0x4E, false, false, false, true, false, false},
            {"IC-706", 0x48, false, false, false, true, false, false},
            {"IC-910", 0x60, false, true, true, true, false, false},
            {"IC-735", 0x04, true, false, false, false, false, false},
            {"IC-820H", 0x42, true, false, false, false, false, false},
            {"IC-821H", 0x4C, true, false, false, false, false, false},
            {"G90", 0x88, false, true, true, true, false, false},
            {"X6100", 0xA4, false, true, true, true, false, false},
            {"X6200", 0xA4, false, true, true, true, false, false},
            {"X5105", 0x70, false, true, true, false, false, false},
            {"X108G", 0x70, false, true, true, true, false, false},
            // 0.52 (PC 2.49): Icom más antiguas (Hamlib): frecuencia y modo; no dejan transmitir por el cable. Van detrás: «IC-7610» lleva dentro «IC-761», y «IC-9700», «IC-970»
            {"IC-775", 0x46, false, false, false, false, false, false},
            {"IC-736", 0x40, false, false, false, true, false, false},
            {"IC-737", 0x3C, false, false, false, true, false, false},
            {"IC-738", 0x44, false, false, false, true, false, false},
            {"IC-765", 0x2C, false, false, false, true, false, false},
            {"IC-781", 0x26, false, false, false, true, false, false},
            {"IC-761", 0x1E, false, false, false, false, false, false},
            {"IC-751", 0x1C, false, false, false, false, false, false},
            {"IC-725", 0x28, false, false, false, true, false, false},
            {"IC-726", 0x30, false, false, false, true, false, false},
            {"IC-728", 0x38, false, false, false, true, false, false},
            {"IC-729", 0x3A, false, false, false, true, false, false},
            {"IC-707", 0x3E, false, false, false, true, false, false},
            {"IC-970", 0x2E, false, false, false, false, false, false},
            {"IC-1275", 0x18, false, false, false, false, false, false},
            {"IC-275", 0x10, false, false, false, false, false, false},
            {"IC-475", 0x14, false, false, false, false, false, false},
            {"IC-575", 0x16, false, false, false, false, false, false},
            {"IC-271", 0x20, false, false, false, false, false, false},
            {"IC-471", 0x22, false, false, false, false, false, false},
    };

    /** La ficha del modelo, o null si todavía no se puede conectar sin OmniRig. */
    static Perfil perfil(String m) {
        if (m == null) return null;
        Perfil p = new Perfil();
        // ---------------- KENWOOD y compatibles (IF de 37 caracteres, FA/FB de 11 cifras)
        if (m.startsWith("Kenwood") || m.startsWith("Elecraft") || m.startsWith("Lab599") || m.startsWith("QRP Labs")) {
            p.fam = Familia.KENWOOD;
            if (m.contains("TS-870") || m.contains("TS-570")) { p.rts = 1; return p; }           // probadas: como siempre
            if (m.contains("TS-590")) { p.baudios = 115200; return p; }
            if (m.contains("TS-2000") || m.contains("TS-480")) return p;
            if (m.contains("TS-890")) { p.baudios = 115200; return p; }
            if (m.contains("TS-850") || m.contains("TS-450") || m.contains("TS-690")) { p.baudios = 4800; p.bitsParada = 2; p.rts = 1; return p; }
            if (m.contains("TS-950")) { p.baudios = 4800; p.bitsParada = 2; return p; }
            if (m.contains("TS-50")) { p.baudios = 4800; p.bitsParada = 2; p.ordenVfo = "FN"; p.ordenSplit = "SP"; return p; }
            if (m.contains("TS-940")) { p.baudios = 4800; p.bitsParada = 2; p.rts = 1; p.ordenVfo = "FN"; p.ordenSplit = "SP"; return p; }
            if (m.contains("TS-440")) { p.baudios = 4800; p.bitsParada = 2; p.ordenVfo = "FN"; p.ordenSplit = "SP"; return p; }   // 0.52 (PC 2.49)
            if (m.contains("TS-790")) { p.baudios = 4800; p.bitsParada = 2; p.rts = 1; p.ordenVfo = "FN"; p.ordenSplit = "SP"; return p; }
            if (m.contains("TS-140")) { p.baudios = 4800; p.bitsParada = 2; p.ordenVfo = "FN"; p.ordenSplit = ""; return p; }
            if (m.contains("TS-680")) { p.baudios = 4800; p.bitsParada = 2; p.rts = 1; p.ordenVfo = "FN"; p.ordenSplit = ""; return p; }
            if (m.contains("K2")) { p.baudios = 4800; p.bitsParada = 2; p.rts = 2; return p; }
            if (m.startsWith("Elecraft")) { p.baudios = 38400; p.rts = 2; p.txPorTq = !m.contains("KX2"); return p; }
            if (m.startsWith("Lab599")) { p.ai0 = false; return p; }   // TX-500: no es un ID conocido, no se le manda AI0
            if (m.startsWith("QRP Labs")) { p.baudios = 38400; return p; }
            return null;
        }
        // ---------------- YAESU de 5 bytes «todo modo» (03 → 5 bytes)
        if (m.startsWith("Yaesu") && (m.contains("817") || m.contains("857") || m.contains("897") || m.contains("847"))) {
            p.fam = Familia.YAESU_817;
            p.baudios = 4800; p.bitsParada = 2; p.rts = 2;
            if (m.contains("817")) { p.retardoByte = 1; p.txLectura = 1; p.esperaAbrir = true; }
            else if (m.contains("857")) p.txLectura = 2;
            else if (m.contains("897")) { p.retardoByte = 5; p.txLectura = 2; }
            else { p.ft847 = true; p.baudios = 57600; p.retardoByte = 50; p.txLectura = 2; p.vfoToggle = false; }
            return p;
        }
        // ---------------- YAESU de HF antiguas con bloque de estado (orden 10)
        if (m.startsWith("Yaesu") && esYaesuEstado(m)) {
            p.fam = Familia.YAESU_ESTADO;
            p.baudios = 4800; p.bitsParada = 2; p.rts = 2;
            int[] leer0a4 = {0, PM_SSB_L, 1, PM_SSB_U, 2, PM_CW_U, 3, PM_AM, 4, PM_FM};
            int[] poner840 = {PM_SSB_L, 0x00, PM_SSB_U, 0x01, PM_CW_U, 0x02, PM_CW_L, 0x02, PM_AM, 0x04, PM_FM, 0x06, PM_DIG_U, 0x01, PM_DIG_L, 0x00};
            if (m.contains("FT-840") || m.contains("FT-890") || m.contains("FT-900")) {
                p.leerModo = leer0a4; p.ponerModo = poner840; p.pacing = true;
                p.retardoByte = m.contains("FT-900") ? 5 : 50;
                return p;
            }
            if (m.contains("FT-600")) {
                p.retardoByte = 5;
                p.leerModo = new int[]{0, PM_SSB_L, 1, PM_SSB_U, 2, PM_CW_U, 3, PM_CW_U, 4, PM_AM, 5, PM_DIG_U};
                p.mascaraModo = 0xFF;
                p.ponerModo = new int[]{PM_SSB_L, 0x00, PM_SSB_U, 0x01, PM_CW_U, 0x02, PM_CW_L, 0x02, PM_AM, 0x04, PM_DIG_U, 0x09, PM_DIG_L, 0x08};
                p.vfoEstado = false; p.splitEstado = false;
                return p;
            }
            if (m.contains("FT-920")) {
                p.largoEstado = 28; p.posFrec = 1; p.codFrec = CodFrec.BIN4_HZ; p.mascaraModo = 0xC7; p.pacing = true;
                p.leerModo = new int[]{0x00, PM_SSB_L, 0x01, PM_CW_L, 0x02, PM_AM, 0x03, PM_FM, 0x04, PM_DIG_L, 0x05, PM_DIG_U, 0x06, PM_DIG_U, 0x40, PM_SSB_U, 0x41, PM_CW_U};
                p.ponerModo = new int[]{PM_SSB_L, 0x00, PM_SSB_U, 0x01, PM_CW_U, 0x02, PM_CW_L, 0x03, PM_AM, 0x04, PM_FM, 0x06, PM_DIG_L, 0x08, PM_DIG_U, 0x0A};
                return p;
            }
            int[] leer990 = {0, PM_SSB_L, 1, PM_SSB_U, 2, PM_CW_U, 3, PM_AM, 4, PM_FM, 5, PM_DIG_L, 6, PM_DIG_U};
            int[] poner990 = {PM_SSB_L, 0x00, PM_SSB_U, 0x01, PM_CW_U, 0x02, PM_CW_L, 0x02, PM_AM, 0x04, PM_FM, 0x06, PM_DIG_U, 0x01, PM_DIG_L, 0x00};
            if (m.contains("FT-990")) {
                p.largoEstado = 32; p.posFrec = 1; p.mascaraModo = 0xFF; p.retardoByte = 50; p.pacing = true;
                p.leerModo = leer990; p.ponerModo = poner990;
                return p;
            }
            if (m.contains("FT-1000MP")) {
                p.largoEstado = 16; p.posFrec = 1; p.codFrec = CodFrec.BIN4_X10_16; p.retardoByte = 5; p.pacing = true;
                p.leerModo = leer990; p.ponerModo = poner990;
                p.vfoEstado = false;   // Hamlib no lo usa: cambia las frecuencias de la respuesta
                return p;
            }
            if (m.contains("FT-1000D")) {
                p.largoEstado = 16; p.posFrec = 1; p.mascaraModo = 0xFF;
                p.leerModo = leer990; p.ponerModo = poner990;
                return p;
            }
            if (m.contains("FT-100")) {
                p.ordenEstado = new byte[]{0, 0, 0, 0, 0x10};
                p.largoEstado = 32; p.posFrec = 1; p.codFrec = CodFrec.BIN4_X125; p.posModo = 5; p.mascaraModo = 0x0F;
                p.leerModo = new int[]{0, PM_SSB_L, 1, PM_SSB_U, 2, PM_CW_U, 3, PM_CW_L, 4, PM_AM, 5, PM_DIG_U, 6, PM_FM, 7, PM_FM};
                p.ponerModo = new int[]{PM_SSB_L, 0x00, PM_SSB_U, 0x01, PM_CW_U, 0x02, PM_CW_L, 0x03, PM_AM, 0x04, PM_DIG_U, 0x05, PM_DIG_L, 0x05, PM_FM, 0x06};
                return p;
            }
            return null;
        }
        // ---------------- YAESU de texto (CAT «nuevo»)
        if (m.startsWith("Yaesu") && esYaesuTexto(m)) {
            p.fam = Familia.YAESU;
            p.dtr = true;
            if (m.contains("FT-891")) { p.baudios = 4800; p.tieneVs = false; p.sondeoSplit = false; return p; }   // probada: como siempre
            p.bitsParada = 2;
            p.baudios = 38400;
            if (m.contains("991")) { p.baudios = 4800; p.splitYaesu = "FT23"; p.tieneVs = false; return p; }
            if (m.contains("FT-710")) { p.bitsParada = 1; p.clarYaesu = "CF710"; return p; }
            // FTX-1 (según Hamlib, ftx1.c y newcat.c): 8N1, clarificador con CF (como la FT-710), VFO con VS. Su respuesta a IF tiene
            // 30 caracteres (memoria de 5 cifras). Necesita el firmware 1.08 o posterior.
            // 0.52 (PC 2.26): con FT0/FT1 cambia también el VFO en uso (visto en el informe de una FTX-1): el SPLIT de verdad es ST0/ST1.
            if (m.contains("FTX-1")) { p.bitsParada = 1; p.clarYaesu = "CF710"; p.splitYaesu = "ST"; return p; }
            if (m.contains("FTDX10") || m.contains("FTDX101")) return p;   // ST0/ST1
            if (m.contains("FT-450")) { p.splitYaesu = "FT01"; p.clarYaesu = "RT_SIN_XT"; p.cifrasYaesu = 8; return p; }
            if (m.contains("DX9000")) { p.splitYaesu = "FT01"; return p; }
            p.splitYaesu = "FT23";   // FT-950, FT-2000, FT-DX1200, FT-DX3000, FT-DX5000
            return p;
        }
        // ---------------- ICOM y XIEGU (CI-V)
        if (m.startsWith("Icom") || m.startsWith("Xiegu")) {
            p.fam = Familia.ICOM;
            p.rts = 2;
            p.baudios = 19200;
            for (Object[] f : ICOM) {
                if (!m.contains((String) f[0])) continue;
                p.civ = (Integer) f[1]; p.frec4 = (Boolean) f[2]; p.leeTxIcom = (Boolean) f[3]; p.pttIcom = (Boolean) f[4];
                p.splitIcom = (Boolean) f[5]; p.ritIcom = (Boolean) f[6]; p.mandosIcom = (Boolean) f[7];
                if (m.contains("7300") || m.contains("7610") || m.contains("905") || m.contains("9700")) p.baudios = 115200;
                if (p.frec4 || m.contains("IC-735")) p.baudios = 9600;
                if (m.matches(".*IC-(73[678]|775|970)")) p.baudios = 9600;   // 0.52 (PC 2.49)
                if (m.matches(".*IC-(72\\d|751|707|76[15]|781|1?[245]7[15])")) p.baudios = 1200;   // así salen de fábrica
                return p;
            }
            return null;
        }
        return null;
    }

    static Familia familia(String modelo) { Perfil p = perfil(modelo); return p == null ? null : p.fam; }

    /** Yaesu con el CAT de texto (el de la FT-891). */
    static boolean esYaesuTexto(String m) {
        return m != null && (m.contains("891") || m.contains("991") || m.contains("FT-710") || m.contains("FTX-1") || m.contains("FTDX10") || m.contains("FTDX101")
                || m.contains("DX3000") || m.contains("DX1200") || m.contains("FT-450") || m.contains("FT-950") || m.contains("FT-2000")
                || m.contains("DX5000") || m.contains("DX9000"));
    }

    /** Yaesu antiguas de HF con bloque de estado (orden 10). */
    static boolean esYaesuEstado(String m) {
        return m != null && (m.contains("FT-840") || m.contains("FT-890") || m.contains("FT-900") || m.contains("FT-600") || m.contains("FT-920")
                || m.contains("FT-990") || m.contains("FT-1000") || m.matches(".*FT-100( .*|$)"));
    }

    /** Yaesu de 5 bytes (las «todo modo» y las de HF antiguas): sin mandos de volumen, filtros… por el cable. */
    static boolean esYaesuViejo(String m) {
        Familia f = familia(m);
        return f == Familia.YAESU_817 || f == Familia.YAESU_ESTADO;
    }

    /** Dirección CI-V de fábrica (Icom y Xiegu). */
    static int direccionCiv(String m) { Perfil p = perfil(m); return p != null && p.fam == Familia.ICOM ? p.civ : 0x94; }

    /** ¿La pestaña EMISORA puede mandar a esta Icom los mandos 14 xx / 16 xx? */
    static boolean icomConMandos(String m) { Perfil p = perfil(m); return p != null && p.fam == Familia.ICOM && p.mandosIcom; }

    /** Modelos que ya se pueden conectar sin OmniRig. */
    static boolean admite(String modelo) { return perfil(modelo) != null; }

    /** Las que ya se han probado con la emisora de verdad y funcionan (las demás están en pruebas). */
    static boolean probada(String modelo) {
        return modelo != null && (modelo.contains("TS-870") || modelo.contains("TS-570") || modelo.contains("FT-891")
                || modelo.contains("FT-857")      // PC 2.58: probada por Javier el 27-dic-2026
                || modelo.trim().endsWith("FTDX10"));   // 2.03: la FTDX10 probada por un usuario (no la FTDX101)
    }

    static int baudiosDeFabrica(String modelo) { Perfil p = perfil(modelo); return p == null ? 9600 : p.baudios; }
    static int modoRts(String modelo) { Perfil p = perfil(modelo); return p == null ? 0 : p.rts; }
    static boolean usaDtr(String modelo) { Perfil p = perfil(modelo); return p != null && p.dtr; }
    static int bitsParada(String modelo) { Perfil p = perfil(modelo); return p == null ? 1 : p.bitsParada; }
    static final int[] VELOCIDADES = {1200, 4800, 9600, 19200, 38400, 57600, 115200};

    private final PuertoSerie puerto;
    private final Perfil pf;
    private final Familia fam;
    private final boolean yaesu;      // Yaesu de texto
    private final boolean binario;    // Icom o Yaesu de 5 bytes
    private volatile int cifras;      // cifras de la frecuencia (Yaesu de texto)
    private final String tipo;
    private final StringBuilder recibido = new StringBuilder();
    private final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
    private final Object cerrojoViejo = new Object();   // Yaesu de 5 bytes: una pregunta y su respuesta cada vez
    private volatile Consumer<String> oyente = r -> { };
    private volatile boolean parar = false;

    // Lo último que ha dicho la emisora
    private volatile long freq = 0, freqB = 0;
    private volatile int modo = 0, ritOffset = 0;
    private volatile boolean tx = false, vfoB = false, split = false, rit = false, xit = false, txEnB = false;
    /** 0.52 (como el PC): la FT-891 y la FT-991 no tienen orden para elegir VFO ni dicen cuál está en uso; su tecla A/B (SV) los cambia. Se recuerda cuál se ha pedido. */
    private volatile boolean pedidoB = false;
    private volatile long ultimaRespuestaMs = 0;
    private volatile long ultimaEscrituraMs = 0;
    private int velocidad = 0;

    /** La conexión directa que está en marcha (o null). La usa también el hilo de los mandos. */
    static volatile RigDirecto actual;

    private RigDirecto(PuertoSerie puerto, String modelo, Perfil pf) {
        this.puerto = puerto;
        this.pf = pf;
        this.fam = pf.fam;
        this.yaesu = fam == Familia.YAESU;
        this.binario = fam == Familia.ICOM || fam == Familia.YAESU_817 || fam == Familia.YAESU_ESTADO;
        this.cifras = pf.cifrasYaesu;
        // El tipo se usa en otras partes («TS…» para el RIT a pasos, «FT991»… para DATA-U): el de siempre en las probadas
        if (modelo.contains("FT-891")) this.tipo = "FT-891";
        else if (modelo.contains("TS-570")) this.tipo = "TS-570";
        else if (modelo.contains("TS-870")) this.tipo = "TS-870";
        else this.tipo = CatMovil.modeloCorto(modelo).replaceFirst(" \\(.*$", "");
        puerto.alRecibir(this::recibir);
    }

    /** Abre el puerto y empieza a leer la emisora. */
    static RigDirecto abrir(String modelo, String com, int baudios) throws Exception { return abrir(modelo, com, baudios, 0); }
    /** 0.52 (PC 2.49): civ = la dirección de esa Icom si no es la de fábrica (0 = la de fábrica). */
    static RigDirecto abrir(String modelo, String com, int baudios, int civ) throws Exception {
        Perfil pf = perfil(modelo);
        if (pf == null) throw new Exception("la " + modelo + " todavía no se puede conectar sin OmniRig");
        if (civ > 0) pf.civ = civ;
        PuertoSerie ps = new PuertoSerie();
        try {
            ps.abrir(com, baudios, pf.bitsParada, pf.rts, pf.dtr);
        } catch (Exception e) {
            ps.close();
            throw e;
        }
        RigDirecto r = new RigDirecto(ps, modelo, pf);
        r.velocidad = baudios;
        CatMovil.registro("CAT directo: " + modelo + " · familia " + pf.fam + " · " + com + " " + baudios + " baudios, "
                + pf.bitsParada + " bit(s) de parada, RTS " + (pf.rts == 1 ? "RTS/CTS" : pf.rts == 2 ? "apagada" : "encendida")
                + ", DTR " + (pf.dtr ? "encendida" : "apagada") + (pf.fam == Familia.ICOM ? String.format(", CI-V %02Xh", pf.civ) : ""));
        switch (pf.fam) {
            case KENWOOD -> {
                r.escribir(";");                   // tira lo que la emisora tenga a medias
                if (pf.ai0) r.escribir("AI0;");   // que no mande avisos por su cuenta (solo contesta)
            }
            case YAESU -> {
                r.escribir(";");
                if (!modelo.contains("FT-891")) r.escribir("AI0;");   // la FT-891 (probada) sigue como siempre
            }
            case YAESU_817 -> {
                if (pf.ft847) r.escribirBytes(new byte[]{0, 0, 0, 0, 0x00});   // FT-847: CAT ON (sin esto no contesta)
                if (pf.esperaAbrir) Thread.sleep(1500);                        // FT-817: necesita un momento al empezar
            }
            case YAESU_ESTADO -> { if (pf.pacing) r.escribirBytes(new byte[]{0, 0, 0, 0, 0x0E}); }   // ritmo de respuesta: sin pausas
            default -> { }
        }
        Thread sondeo = new Thread(r::sondear, "CatDirecto-" + com);
        sondeo.setDaemon(true);
        sondeo.start();
        return r;
    }

    /**
     * Busca la velocidad: pregunta la frecuencia con cada una hasta que la emisora contesta.
     * Devuelve {baudios, frecuencia en Hz} o lanza una excepción con lo que ha pasado.
     */
    static long[] buscarVelocidad(String modelo, String com, Consumer<String> avance) throws Exception {
        return buscarVelocidad(modelo, com, 0, 0, avance);
    }

    /** 0.52 (PC 2.49): Icom: a cada velocidad, primero en su dirección y luego «¿quién eres?» a cualquiera; si no, una a una las direcciones conocidas. Devuelve {baudios, Hz, dirección}. */
    private static long[] buscarIcom(PuertoSerie ps, Perfil pf, String com, java.util.List<Integer> orden, Consumer<String> avance) throws Exception {
        java.io.ByteArrayOutputStream llega = new java.io.ByteArrayOutputStream();
        ps.alRecibir(b -> { synchronized (llega) { llega.write(b, 0, b.length); } });
        for (int vez = 0; vez < (pf.leeTxIcom ? 1 : 2); vez++) for (int baud : orden) {      // la segunda vuelta, solo con las antiguas, que no saben decir quiénes son
            if (vez == 1 && baud > 19200) continue;      // van como mucho a 19200
            int lento = baud < 4800 ? 260 : baud < 9600 ? 80 : 0;
            if (avance != null) avance.accept("Probando " + com + " a " + baud + " baudios" + (vez == 1 ? ", buscando su dirección" : "") + "…");
            ps.abrir(com, baud, pf.bitsParada, pf.rts, pf.dtr);
            Thread.sleep(100);
            java.util.List<Integer> otras = new java.util.ArrayList<>();
            if (vez == 0) {
                long f = preguntarFrecuenciaCiv(ps, llega, pf.civ, 420 + lento);
                if (f > 0) return new long[]{baud, f, pf.civ};
                synchronized (llega) { llega.reset(); }
                ps.escribir(tramaCiv(0x00, 0x19, 0x00));
                Thread.sleep(200 + lento);
                otras.addAll(contestan(llega));
            } else {
                for (int d : direccionesCiv(true)) {
                    synchronized (llega) { llega.reset(); }
                    ps.escribir(tramaCiv(d, 0x03));
                    Thread.sleep(45 + lento);
                    otras.addAll(contestan(llega));
                    if (!otras.isEmpty()) break;
                }
            }
            for (int d : otras) {
                long f = preguntarFrecuenciaCiv(ps, llega, d, 420 + lento);
                if (f > 0) { CatMovil.registro(String.format("Buscar velocidad: %s a %d contesta en %02Xh", com, baud, d)); return new long[]{baud, f, d}; }
            }
            byte[] s;
            synchronized (llega) { s = llega.toByteArray(); }
            CatMovil.registro("Buscar velocidad: " + com + " a " + baud + " → " + (s.length == 0 ? "nada" : "«" + verBytes(s, Familia.ICOM) + "»"));
        }
        throw new Exception("La emisora no contesta al puerto " + com + " a ninguna velocidad, asegúrese de que la emisora está encendida, está conectada al móvil y ha elegido su modelo.");
    }
    private static long preguntarFrecuenciaCiv(PuertoSerie ps, java.io.ByteArrayOutputStream llega, int dir, long ms) throws Exception {
        synchronized (llega) { llega.reset(); }
        ps.escribir(tramaCiv(dir, 0x03));
        for (long fin = System.currentTimeMillis() + ms; System.currentTimeMillis() < fin; ) {
            Thread.sleep(25);
            byte[] s;
            synchronized (llega) { s = llega.toByteArray(); }
            long f = frecuenciaCivDe(s, dir);
            if (f > 0) return f;
        }
        return 0;
    }
    /** Quiénes han contestado al ordenador (sus direcciones). */
    private static java.util.List<Integer> contestan(java.io.ByteArrayOutputStream llega) {
        java.util.List<Integer> l = new java.util.ArrayList<>();
        byte[] s;
        synchronized (llega) { s = llega.toByteArray(); }
        for (byte[] t : tramasCiv(s, null)) if ((t[2] & 0xFF) == 0xE0 && (t[3] & 0xFF) != 0xE0 && !l.contains(t[3] & 0xFF)) l.add(t[3] & 0xFF);
        return l;
    }

    /** Las direcciones de fábrica de todas las que se conocen (o solo las de las antiguas). */
    static java.util.List<Integer> direccionesCiv(boolean soloAntiguas) {
        java.util.List<Integer> l = new java.util.ArrayList<>();
        for (Object[] f : ICOM) if (!l.contains((Integer) f[1]) && !(soloAntiguas && (Boolean) f[3])) l.add((Integer) f[1]);
        return l;
    }

    /** Igual, probando primero «preferida» (la que funcionó la última vez) y, en las Icom, la dirección CI-V con la que contestó (0 = la de fábrica). */
    static long[] buscarVelocidad(String modelo, String com, int preferida, int civ, Consumer<String> avance) throws Exception {
        Perfil pf = perfil(modelo);
        if (pf == null) throw new Exception("la " + modelo + " todavía no se puede conectar sin OmniRig");
        if (civ > 0) pf.civ = civ;
        Familia f = pf.fam;
        PuertoSerie ps = new PuertoSerie();
        try {
            java.io.ByteArrayOutputStream llega = new java.io.ByteArrayOutputStream();
            ps.alRecibir(b -> { synchronized (llega) { llega.write(b, 0, b.length); } });
            java.util.List<Integer> orden = new java.util.ArrayList<>();
            if (preferida > 0) orden.add(preferida);
            if (!orden.contains(pf.baudios)) orden.add(pf.baudios);
            for (int v : VELOCIDADES) if (!orden.contains(v)) orden.add(v);
            CatMovil.registro("Buscar velocidad: " + modelo + " · familia " + f + " · " + pf.bitsParada + " bit(s) de parada · RTS "
                    + pf.rts + " · DTR " + pf.dtr + (f == Familia.ICOM ? String.format(" · CI-V %02Xh", pf.civ) : ""));
            if (f == Familia.ICOM) return buscarIcom(ps, pf, com, orden, avance);   // 0.52
            for (int baud : orden) {
                if (avance != null) avance.accept("Probando " + com + " a " + baud + " baudios…");
                ps.abrir(com, baud, pf.bitsParada, pf.rts, pf.dtr);
                switch (f) {
                    case YAESU_817 -> {
                        if (pf.ft847) { escribirDespacio(ps, new byte[]{0, 0, 0, 0, 0x00}, pf.retardoByte); Thread.sleep(100); }   // CAT ON
                        Thread.sleep(100);
                        synchronized (llega) { llega.reset(); }
                        escribirDespacio(ps, new byte[]{0, 0, 0, 0, 0x03}, pf.retardoByte);
                    }
                    case YAESU_ESTADO -> {
                        if (pf.pacing) escribirDespacio(ps, new byte[]{0, 0, 0, 0, 0x0E}, pf.retardoByte);
                        Thread.sleep(100);
                        synchronized (llega) { llega.reset(); }
                        escribirDespacio(ps, pf.ordenEstado, pf.retardoByte);
                    }
                    default -> {
                        // Un ";" suelto primero: si a la emisora le quedó basura a medias de otra velocidad, la tira
                        ps.escribir(";");
                        Thread.sleep(150);
                        synchronized (llega) { llega.reset(); }
                        ps.escribir("ID;");
                        Thread.sleep(60);
                        ps.escribir(f == Familia.YAESU ? "FA;" : "IF;");   // Kenwood: IF, como se ha hecho siempre con la TS-870
                    }
                }
                long fin = System.currentTimeMillis() + 1300;
                byte[] s = new byte[0];
                while (System.currentTimeMillis() < fin) {
                    Thread.sleep(50);
                    synchronized (llega) { s = llega.toByteArray(); }
                    long fr = switch (f) {
                        case YAESU_817 -> frecuencia817De(s);
                        case YAESU_ESTADO -> frecuenciaEstadoDe(s, pf);
                        case YAESU -> frecuenciaFaDe(new String(s, StandardCharsets.US_ASCII));
                        default -> frecuenciaIfDe(new String(s, StandardCharsets.US_ASCII));
                    };
                    if (fr > 0) {
                        CatMovil.registro("Buscar velocidad: " + com + " a " + baud + " contesta: " + verBytes(s, f));
                        if (pf.ft847) try { escribirDespacio(ps, new byte[]{0, 0, 0, 0, (byte) 0x80}, pf.retardoByte); } catch (Exception ignored) { }   // CAT OFF
                        return new long[]{baud, fr};
                    }
                }
                CatMovil.registro("Buscar velocidad: " + com + " a " + baud + " → " + (s.length == 0 ? "nada" : "«" + verBytes(s, f) + "»"));
            }
            throw new Exception("La emisora no contesta al puerto " + com + " a ninguna velocidad, asegúrese de que la emisora está encendida, "
                    + "está conectada al PC y ha elegido el puerto COM correcto.");
        } finally {
            ps.close();
        }
    }

    private static void escribirDespacio(PuertoSerie ps, byte[] b, int retardo) throws Exception {
        if (retardo <= 0) { ps.escribir(b); return; }
        for (byte x : b) { ps.escribir(new byte[]{x}); Thread.sleep(retardo); }
    }

    private static String verBytes(byte[] s, Familia f) {
        if (f == Familia.KENWOOD || f == Familia.YAESU) return new String(s, StandardCharsets.US_ASCII).trim().replaceAll("[^\\x20-\\x7E]", "·");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length && i < 48; i++) sb.append(String.format("%02X ", s[i] & 0xFF));
        return sb.toString().trim();
    }

    /** Respuesta "FA" + cifras + ";" (Kenwood: 11 cifras; Yaesu: 8 o 9). */
    private static long frecuenciaFaDe(String s) {
        java.util.regex.Matcher mt = java.util.regex.Pattern.compile("FA(\\d{8,11});").matcher(s);
        if (!mt.find()) return 0;
        try { return Long.parseLong(mt.group(1)); } catch (NumberFormatException e) { return 0; }
    }

    /** Kenwood: "IF" + 11 cifras de frecuencia. */
    private static long frecuenciaIfDe(String s) {
        int i = s.indexOf("IF");
        if (i < 0 || s.length() < i + 13) return 0;
        try { return Long.parseLong(s.substring(i + 2, i + 13)); } catch (NumberFormatException e) { return 0; }
    }

    /** Icom: busca una respuesta de frecuencia (FE FE E0 dirección 03 …) en lo recibido. */
    private static long frecuenciaCivDe(byte[] s, int dir) {
        for (byte[] t : tramasCiv(s, null)) {
            if ((t[3] & 0xFF) != dir || (t[2] & 0xFF) != 0xE0) continue;
            int cmd = t[4] & 0xFF;
            if ((cmd == 0x03 || cmd == 0x00) && t.length >= 10) {
                long f = bcdAlReves(t, 5, t.length - 6);
                if (f > 0) return f;
            }
        }
        return 0;
    }

    /** Yaesu 817/857/897/847: los 5 últimos bytes son 4 de frecuencia (BCD, en decenas de Hz) y el modo. */
    private static long frecuencia817De(byte[] s) {
        if (s.length < 5) return 0;
        long f = bcdDerecho(s, s.length - 5, 4);
        return f > 0 && f * 10 < 3_000_000_000L ? f * 10 : 0;
    }

    /** Yaesu de estado: frecuencia dentro del último bloque recibido. */
    private static long frecuenciaEstadoDe(byte[] s, Perfil p) {
        if (s.length < p.largoEstado) return 0;
        int i = s.length - p.largoEstado + p.posFrec;
        long f = switch (p.codFrec) {
            case BIN3_X10 -> (((s[i] & 0xFFL) << 16) | ((s[i + 1] & 0xFFL) << 8) | (s[i + 2] & 0xFFL)) * 10;
            case BIN4_HZ -> ((s[i] & 0xFFL) << 24) | ((s[i + 1] & 0xFFL) << 16) | ((s[i + 2] & 0xFFL) << 8) | (s[i + 3] & 0xFFL);
            case BIN4_X10_16 -> (((s[i] & 0xFFL) << 24) | ((s[i + 1] & 0xFFL) << 16) | ((s[i + 2] & 0xFFL) << 8) | (s[i + 3] & 0xFFL)) * 10 / 16;
            case BIN4_X125 -> (((s[i] & 0xFFL) << 24) | ((s[i + 1] & 0xFFL) << 16) | ((s[i + 2] & 0xFFL) << 8) | (s[i + 3] & 0xFFL)) * 5 / 4;
        };
        return f >= 30_000 && f <= 1_300_000_000L ? f : 0;
    }

    /** Quien recibe las respuestas que no son de la frecuencia (S-meter, AF, filtros…). */
    void alResponder(Consumer<String> c) { oyente = c == null ? r -> { } : c; }

    boolean contesta() { return System.currentTimeMillis() - ultimaRespuestaMs < 3000; }

    /** Cierra el puerto (al desconectar el CAT). */
    void cerrar() {
        parar = true;
        if (actual == this) actual = null;
        if (pf.ft847) try { escribirBytes(new byte[]{0, 0, 0, 0, (byte) 0x80}); Thread.sleep(80); } catch (Exception ignored) { }   // CAT OFF
        puerto.close();
    }

    // ---------------- Lectura ----------------
    private void sondear() {
        int vuelta = 0;
        while (!parar && puerto.vivo()) {
            try {
                // Si se acaba de mandar algo, se espera un poco: así no se pisan las órdenes
                if (System.currentTimeMillis() - ultimaEscrituraMs < 60) { Thread.sleep(20); continue; }
                int v = vuelta++;
                switch (fam) {
                    case ICOM -> {
                        escribirBytes(tramaCiv(pf.civ, 0x03));
                        Thread.sleep(40);
                        escribirBytes(tramaCiv(pf.civ, 0x04));
                        if (pf.leeTxIcom && v % 2 == 0) { Thread.sleep(40); escribirBytes(tramaCiv(pf.civ, 0x1C, 0x00)); }
                        Thread.sleep(200);
                    }
                    case YAESU_817 -> { preguntar817(pf.txLectura > 0 && v % 2 == 0); Thread.sleep(200); }
                    case YAESU_ESTADO -> { preguntarEstado(); Thread.sleep(250); }
                    case YAESU -> {
                        escribir("IF;");
                        if (v % 2 == 0) escribir("TX;");
                        if (pf.sondeoSplit && v % 4 == 1) {   // el SPLIT no viene en IF: se pregunta aparte
                            if (pf.tieneVs) escribir("VS;");
                            escribir(pf.splitYaesu.equals("ST") ? "ST;" : "FT;");
                        }
                        Thread.sleep(250);
                    }
                    default -> {
                        escribir("IF;");
                        if (pf.txPorTq && v % 2 == 0) escribir("TQ;");
                        Thread.sleep(250);
                    }
                }
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                CatMovil.registro("CAT directo: error al preguntar a la emisora: " + e.getMessage());
                try { Thread.sleep(1000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    /** Yaesu 817/857/897/847: pide frecuencia y modo (orden 03) y, si toca, si transmite (orden F7). */
    private void preguntar817(boolean tambienTx) throws InterruptedException {
        synchronized (cerrojoViejo) {
            synchronized (bytes) { bytes.reset(); }
            escribirBytes(pregunta817(0x03));
            byte[] r = esperarBytes(5, 500);
            if (r.length >= 5) {
                long f = bcdDerecho(r, r.length - 5, 4);
                if (f > 0) {
                    freq = f * 10;
                    int c = r[r.length - 1] & 0xFF;
                    int m = modo817(pf.ft847 ? c : c & 0x7F);
                    if (m != 0) modo = m;
                    ultimaRespuestaMs = System.currentTimeMillis();
                }
            }
            if (tambienTx || soltando) {
                int b = unByte(0xF7);
                if (b >= 0 && transmite817(b) != tx) {      // se le pregunta otra vez: un acuse de recibo atrasado (00) parecería que transmite
                    int otra = unByte(0xF7);
                    if (otra < 0 || transmite817(otra) != transmite817(b)) b = -1;
                }
                if (b >= 0) { if (tx && !transmite817(b)) yaRecibe(); else tx = transmite817(b); }
                if (soltando) {      // 0.52: se le ha dicho que deje de transmitir: se le repite hasta que lo haga
                    sinF7 = b >= 0 ? 0 : sinF7 + 1;
                    if (b >= 0 && !tx || sinF7 > 12) soltando = false;      // ya recibe; o no contesta a esa pregunta y no hay forma de saberlo
                    else if (System.currentTimeMillis() - soltarMs > 120) mandarSoltar();
                }
            }
        }
    }

    /** FT-817: FF = recepción; las demás: bit 7 a 0 = transmite. */
    private boolean transmite817(int b) { return pf.txLectura == 1 ? b != 0xFF : (b & 0x80) == 0; }

    /*
     * 0.52, como el PC (2.57): mientras transmite, las preguntas van con los cinco bytes iguales. Los cuatro primeros no los mira (manual CAT: relleno), y
     * si la radiofrecuencia se come alguno por el cable, el quinto que le llega sigue siendo esa pregunta y no otra orden. Comprobado con una FT-857.
     * Y al dejar de transmitir, se mira que lo haya hecho; si no, se le repite.
     */
    private volatile boolean soltando = false;
    private volatile long soltarMs = 0, pideTxMs = 0;
    private int sinF7 = 0;

    private byte[] pregunta817(int orden) {
        byte o = (byte) orden;
        return (tx || soltando || System.currentTimeMillis() - pideTxMs < 1200) && !pf.ft847 ? new byte[]{o, o, o, o, o} : new byte[]{0, 0, 0, 0, o};
    }

    private int unByte(int orden) throws InterruptedException {
        synchronized (cerrojoViejo) {
            synchronized (bytes) { bytes.reset(); }
            escribirBytes(pregunta817(orden));
            byte[] r = esperarBytes(1, 300);
            return r.length == 0 ? -1 : r[r.length - 1] & 0xFF;
        }
    }

    private void soltar817() {
        soltando = true;
        sinF7 = 0;
        cinco(0, 0, 0, 0, 0x88);
        soltarMs = System.currentTimeMillis();
        for (int i = 0; i < 3 && soltando; i++) {
            if (haSoltado()) { yaRecibe(); soltando = false; }
            else mandarSoltar();
        }      // si aún no ha soltado (o no contesta), lo sigue mirando y repitiendo la lectura de siempre
    }

    /**
     * Ha dejado de transmitir. Si se perdió algún byte, a la emisora le queda una orden a medias y lo siguiente le llegaría corrido (cuatro ceros y un 03
     * serían «bloquear el dial»). Con un silencio de más de 200 ms tira lo que tenga a medias.
     */
    private void yaRecibe() {
        synchronized (cerrojoViejo) {
            try { Thread.sleep(260); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            tx = false;
            pideTxMs = 0;
        }
    }

    private void mandarSoltar() {
        cinco(0x88, 0x88, 0x88, 0x88, 0x88);      // cinco iguales: aunque se pierda alguno por el cable, el quinto que le llega es «deja de transmitir»
        soltarMs = System.currentTimeMillis();
    }

    /** Dos veces seguidas, para no confundir un «hecho» atrasado (00 o F0) con la respuesta. */
    private boolean haSoltado() {
        try {
            for (int i = 0; i < 2; i++) {
                int b = unByte(0xF7);
                if (b < 0 || b == 0xF0 || transmite817(b)) return false;
            }
            return true;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
    }

    /** Yaesu de estado: pide el bloque (orden 10) y lee frecuencia y modo. */
    private void preguntarEstado() throws InterruptedException {
        synchronized (cerrojoViejo) {
            synchronized (bytes) { bytes.reset(); }
            escribirBytes(pf.ordenEstado);
            byte[] r = esperarBytes(pf.largoEstado, 900);
            long f = frecuenciaEstadoDe(r, pf);
            if (f > 0) {
                freq = f;
                int c = r[r.length - pf.largoEstado + pf.posModo] & pf.mascaraModo;
                for (int i = 0; i + 1 < pf.leerModo.length; i += 2) if (pf.leerModo[i] == c) { modo = pf.leerModo[i + 1]; break; }
                ultimaRespuestaMs = System.currentTimeMillis();
            }
        }
    }

    private byte[] esperarBytes(int cuantos, int msMax) throws InterruptedException {
        long fin = System.currentTimeMillis() + msMax;
        while (System.currentTimeMillis() < fin) {
            synchronized (bytes) { if (bytes.size() >= cuantos) break; }
            Thread.sleep(15);
        }
        Thread.sleep(20);   // por si llega algo más detrás
        synchronized (bytes) { return bytes.toByteArray(); }
    }

    private void recibir(byte[] b) {
        if (binario) { recibirBytes(b); return; }
        java.util.List<String> completas = new java.util.ArrayList<>();
        synchronized (recibido) {
            recibido.append(new String(b, StandardCharsets.US_ASCII));
            int i;
            while ((i = recibido.indexOf(";")) >= 0) {
                completas.add(recibido.substring(0, i + 1).trim());
                recibido.delete(0, i + 1);
            }
            if (recibido.length() > 2000) recibido.setLength(0);   // basura sin ";": se tira
        }
        for (String r : completas) {
            if (r.length() < 3 || r.startsWith("?")) continue;
            ultimaRespuestaMs = System.currentTimeMillis();
            if (r.startsWith("IF")) { leerIf(r); continue; }
            if (yaesu && r.length() == 4 && r.startsWith("TX")) tx = r.charAt(2) != '0';
            if (pf.txPorTq && r.length() == 4 && r.startsWith("TQ")) { tx = r.charAt(2) == '1'; continue; }
            if (yaesu && pf.sondeoSplit && r.length() == 4) {
                char c = r.charAt(2);
                if (r.startsWith("VS")) { vfoB = c == '1'; split = txEnB != vfoB && !pf.splitYaesu.equals("ST"); }
                if (r.startsWith("ST") && pf.splitYaesu.equals("ST")) split = c != '0';
                if (r.startsWith("FT") && !pf.splitYaesu.equals("ST")) { txEnB = c == '1'; split = txEnB != vfoB; }
            }
            if (r.startsWith("FB")) {
                java.util.regex.Matcher mt = java.util.regex.Pattern.compile("^FB(\\d{8,11});$").matcher(r);
                if (mt.find()) try { freqB = Long.parseLong(mt.group(1)); } catch (NumberFormatException ignored) { }
            }
            try { oyente.accept(r); } catch (Throwable ex) { System.err.println("[CAT directo] " + ex); }
        }
    }

    private void recibirBytes(byte[] b) {
        if (fam != Familia.ICOM) {
            synchronized (bytes) {
                bytes.write(b, 0, b.length);
                if (bytes.size() > 4000) bytes.reset();
            }
            return;
        }
        // Icom: se juntan los bytes hasta tener tramas completas (FE FE … FD)
        java.util.List<byte[]> tramas;
        synchronized (bytes) {
            bytes.write(b, 0, b.length);
            byte[] todo = bytes.toByteArray();
            int[] usados = {0};
            tramas = tramasCiv(todo, usados);
            bytes.reset();
            if (usados[0] < todo.length && todo.length - usados[0] < 2000) bytes.write(todo, usados[0], todo.length - usados[0]);
        }
        for (byte[] t : tramas) leerCiv(t);
    }

    /** Separa las tramas CI-V (FE FE a de orden … FD). En «usados» deja hasta dónde se ha leído. */
    private static java.util.List<byte[]> tramasCiv(byte[] s, int[] usados) {
        java.util.List<byte[]> l = new java.util.ArrayList<>();
        int i = 0, fin = 0;
        while (i < s.length - 1) {
            if ((s[i] & 0xFF) == 0xFE && (s[i + 1] & 0xFF) == 0xFE) {
                int j = i + 2;
                while (j < s.length && (s[j] & 0xFF) == 0xFE) j++;   // a veces llegan más FE de la cuenta
                int k = j;
                while (k < s.length && (s[k] & 0xFF) != 0xFD) k++;
                if (k >= s.length) break;   // trama a medias: se espera al resto
                int largo = k - j;          // a, de, orden, datos
                if (largo >= 3) {
                    byte[] t = new byte[largo + 3];
                    t[0] = (byte) 0xFE; t[1] = (byte) 0xFE;
                    System.arraycopy(s, j, t, 2, largo + 1);
                    l.add(t);
                }
                i = k + 1;
                fin = i;
            } else {
                i++;
                fin = i;
            }
        }
        if (usados != null) usados[0] = Math.min(fin, s.length);
        return l;
    }

    private volatile boolean suyaContesta = false;
    private void leerCiv(byte[] t) {
        int a = t[2] & 0xFF, de = t[3] & 0xFF, cmd = t[4] & 0xFF;
        if (de == 0xE0) return;              // es lo que hemos mandado nosotros (eco del cable CI-V)
        if (a != 0xE0 && a != 0x00) return;  // no es para el ordenador
        if (de == pf.civ) { if (a == 0xE0) suyaContesta = true; } else if (suyaContesta) return;      // 0.52: hay otra emisora en el mismo cable
        ultimaRespuestaMs = System.currentTimeMillis();
        int datos = t.length - 6;            // FE FE a de orden [datos] FD
        try {
            if ((cmd == 0x03 || cmd == 0x00) && datos >= 4) {
                long f = bcdAlReves(t, 5, datos);
                if (f > 0) freq = f;
            } else if ((cmd == 0x04 || cmd == 0x01) && datos >= 1) {
                int m = modoIcom(t[5] & 0xFF);
                if (m != 0) modo = m;
            } else if (cmd == 0x1C && datos >= 2 && (t[5] & 0xFF) == 0x00) {
                tx = (t[6] & 0xFF) != 0;
            }
        } catch (RuntimeException ignored) { }
    }

    private void leerIf(String r) {
        try {
            if (yaesu) {
                // Yaesu: IF + memoria(3) + frecuencia(8 o 9) + clarifier(±4) + RX clar + TX clar + modo + …
                // Las de 8 cifras contestan 27 caracteres y las de 9, 28 (como lo hace Hamlib).
                // La FTX-1 contesta 30: su memoria tiene 5 cifras, así que todo va 2 sitios más a la derecha.
                int n = r.length() == 27 ? 8 : 9;
                int ini = r.length() == 30 ? 7 : 5;
                if (r.length() < ini + 8 + n) return;
                cifras = n;
                freq = Long.parseLong(r.substring(ini, ini + n));
                ritOffset = Integer.parseInt(r.substring(ini + n, ini + 5 + n).replace("+", ""));
                rit = r.charAt(ini + 5 + n) == '1';
                xit = r.charAt(ini + 6 + n) == '1';
                int m = modoYaesu(r.charAt(ini + 7 + n));
                if (m != 0) modo = m;
            } else {
                // Kenwood: IF + frecuencia(11) + paso(5) + RIT/XIT(±4) + RIT + XIT + banco + memoria(2) + TX + modo + VFO + scan + split
                if (r.length() < 34) return;
                freq = Long.parseLong(r.substring(2, 13));
                ritOffset = Integer.parseInt(r.substring(18, 23).replace("+", "").trim());
                rit = r.charAt(23) == '1';
                xit = r.charAt(24) == '1';
                if (!pf.txPorTq) tx = r.charAt(28) == '1';
                int m = modoKenwood(r.charAt(29));
                if (m != 0) modo = m;
                vfoB = r.charAt(30) == '1';
                split = r.charAt(32) == '1';
            }
        } catch (RuntimeException ignored) { }
    }

    private static int modoKenwood(char c) {
        return switch (c) {
            case '1' -> PM_SSB_L; case '2' -> PM_SSB_U; case '3' -> PM_CW_U; case '4' -> PM_FM; case '5' -> PM_AM;
            case '6' -> PM_DIG_L; case '7' -> PM_CW_L; case '9' -> PM_DIG_U; default -> 0;
        };
    }

    private static int modoYaesu(char c) {
        return switch (Character.toUpperCase(c)) {
            case '1' -> PM_SSB_L; case '2' -> PM_SSB_U; case '3' -> PM_CW_U; case '4', 'B' -> PM_FM; case '5', 'D' -> PM_AM;
            case '6', '8' -> PM_DIG_L; case '7' -> PM_CW_L; case '9', 'C', 'A', 'F' -> PM_DIG_U;
            case 'H', 'I' -> PM_C4FM;   // 0.53: FTX-1, C4FM-DN y C4FM-VW (las demás Yaesu no usan esas letras)
            default -> 0;
        };
    }

    /** Icom: 00 LSB, 01 USB, 02 AM, 03 CW, 04 RTTY, 05 FM, 06 WFM, 07 CW-R, 08 RTTY-R. */
    private static int modoIcom(int c) {
        return switch (c) {
            case 0x00 -> PM_SSB_L; case 0x01 -> PM_SSB_U; case 0x02 -> PM_AM; case 0x03 -> PM_CW_U; case 0x04 -> PM_DIG_L;
            case 0x05, 0x06 -> PM_FM; case 0x07 -> PM_CW_L; case 0x08 -> PM_DIG_U; default -> 0;
        };
    }

    /** Yaesu 817/857/897: 00 LSB, 01 USB, 02 CW, 03 CW-R, 04 AM, 06 WFM, 08 FM, 0A DIG, 0C PKT (+80h estrecho). */
    private static int modo817(int c) {
        return switch (c & 0x7F) {
            case 0x00 -> PM_SSB_L; case 0x01 -> PM_SSB_U; case 0x02 -> PM_CW_U; case 0x03 -> PM_CW_L; case 0x04 -> PM_AM;
            case 0x06, 0x08 -> PM_FM; case 0x0A, 0x0C -> PM_DIG_U; default -> 0;
        };
    }

    // ---------------- BCD (cifras en bytes) ----------------
    /** Icom: la cifra menos importante va primero (14.074.000 → 00 40 07 14 00). */
    private static long bcdAlReves(byte[] t, int desde, int cuantos) {
        long v = 0, mult = 1;
        for (int i = 0; i < cuantos; i++) {
            int b = t[desde + i] & 0xFF;
            int lo = b & 0x0F, hi = b >> 4;
            if (lo > 9 || hi > 9) return -1;
            v += (lo + hi * 10L) * mult;
            mult *= 100;
        }
        return v;
    }

    /** Yaesu 817: la cifra más importante va primero (14.074.00 → 01 40 74 00), en decenas de Hz. */
    private static long bcdDerecho(byte[] t, int desde, int cuantos) {
        long v = 0;
        for (int i = 0; i < cuantos; i++) {
            int b = t[desde + i] & 0xFF;
            int hi = b >> 4, lo = b & 0x0F;
            if (lo > 9 || hi > 9) return -1;
            v = v * 100 + hi * 10 + lo;
        }
        return v;
    }

    /** n bytes BCD con la cifra menos importante primero. */
    private static byte[] bcdLsb(long valor, int n) {
        byte[] r = new byte[n];
        for (int i = 0; i < n; i++) {
            int dos = (int) (valor % 100);
            r[i] = (byte) ((dos / 10) << 4 | (dos % 10));
            valor /= 100;
        }
        return r;
    }

    /** Trama CI-V: FE FE dirección E0 datos FD. */
    private static byte[] tramaCiv(int dir, int... datos) {
        byte[] t = new byte[datos.length + 5];
        t[0] = (byte) 0xFE; t[1] = (byte) 0xFE; t[2] = (byte) dir; t[3] = (byte) 0xE0;
        for (int i = 0; i < datos.length; i++) t[4 + i] = (byte) datos[i];
        t[t.length - 1] = (byte) 0xFD;
        return t;
    }

    private void civ(int... datos) { escribirBytes(tramaCiv(pf.civ, datos)); }

    /** 0.52 (PC 2.49): Icom con el cable lento (las antiguas, a 1200): va todo por un solo hilo, así que no se habla mientras ella contesta. */
    private long cableLibreMs = 0;
    private synchronized void esperarCable(int cuantos) throws InterruptedException {
        long falta = cableLibreMs - System.currentTimeMillis();
        if (falta > 0) Thread.sleep(falta);
        cableLibreMs = System.currentTimeMillis() + (cuantos + 12) * 10_000L / velocidad + 30;
    }

    /** Yaesu de 5 bytes: orden (los 4 primeros son datos y el último la orden). */
    private void cinco(int b0, int b1, int b2, int b3, int orden) {
        synchronized (cerrojoViejo) {
            escribirBytes(new byte[]{(byte) b0, (byte) b1, (byte) b2, (byte) b3, (byte) orden});
            try { Thread.sleep(60); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    // ---------------- Escritura ----------------
    private void escribir(String orden) {
        try {
            ultimaEscrituraMs = System.currentTimeMillis();
            puerto.escribir(orden);
        } catch (Exception e) {
            throw new IllegalStateException("no se puede escribir en el puerto de la emisora: " + e.getMessage());
        }
    }

    private void escribirBytes(byte[] b) {
        try {
            if (fam == Familia.ICOM && velocidad > 0 && velocidad < 9600) esperarCable(b.length);
            ultimaEscrituraMs = System.currentTimeMillis();
            if (pf.retardoByte > 0 && b.length > 1) {
                for (byte x : b) { puerto.escribir(new byte[]{x}); Thread.sleep(pf.retardoByte); }
            } else {
                puerto.escribir(b);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            throw new IllegalStateException("no se puede escribir en el puerto de la emisora: " + e.getMessage());
        }
    }

    private String ordenFrecuencia(String vfo, long hz) {
        return vfo + (yaesu ? String.format("%0" + cifras + "d", hz) : String.format("%011d", hz)) + ";";
    }

    private String ordenModo(int pm) {
        if (yaesu) {
            String c = switch (pm) {
                case PM_SSB_L -> "1"; case PM_SSB_U -> "2"; case PM_CW_U -> "3"; case PM_FM -> "4"; case PM_AM -> "5";
                case PM_CW_L -> "7"; case PM_DIG_L -> "8"; case PM_DIG_U -> "C"; default -> null;
            };
            return c == null ? null : "MD0" + c + ";";
        }
        String c = switch (pm) {
            case PM_SSB_L -> "1"; case PM_SSB_U -> "2"; case PM_CW_U -> "3"; case PM_FM -> "4"; case PM_AM -> "5";
            case PM_DIG_L -> "6"; case PM_CW_L -> "7"; case PM_DIG_U -> "9"; default -> null;
        };
        return c == null ? null : "MD" + c + ";";
    }

    private static int modoIcomDe(int pm) {
        return switch (pm) {
            case PM_SSB_L -> 0x00; case PM_SSB_U, PM_DIG_U -> 0x01; case PM_AM -> 0x02; case PM_CW_U -> 0x03;
            case PM_DIG_L -> 0x04; case PM_FM -> 0x05; case PM_CW_L -> 0x07; default -> -1;
        };
    }

    private static int modo817De(int pm) {
        return switch (pm) {
            case PM_SSB_L -> 0x00; case PM_SSB_U -> 0x01; case PM_CW_U -> 0x02; case PM_CW_L -> 0x03; case PM_AM -> 0x04;
            case PM_FM -> 0x08; case PM_DIG_U, PM_DIG_L -> 0x0A; default -> -1;
        };
    }

    private IllegalStateException noTiene(String que) {
        return new IllegalStateException("la " + tipo + " no deja " + que + " desde el ordenador");
    }

    // ---------------- Lo que pide el programa (con los nombres de OmniRig) ----------------
    @Override public int getInt(String p) {
        return switch (p) {
            case "Freq", "FreqA" -> (int) freq;
            case "FreqB" -> (int) freqB;
            case "Mode" -> modo;
            case "Tx" -> tx ? PM_TX : PM_RX;
            case "Vfo" -> fam == Familia.KENWOOD ? (split ? (vfoB ? PM_VFOBA : PM_VFOAB) : (vfoB ? PM_VFOBB : PM_VFOAA))
                    : fam == Familia.YAESU && pf.tieneVs && pf.sondeoSplit ? (vfoB ? PM_VFOBB : PM_VFOAA)
                    : fam == Familia.YAESU ? (pedidoB ? PM_VFOBB : PM_VFOAA)      // 0.52: el que se ha pedido
                    : fam == Familia.YAESU_817 && pf.vfoToggle || fam == Familia.YAESU_ESTADO && pf.vfoEstado || fam == Familia.ICOM ? (vfoB ? PM_VFOBB : PM_VFOAA) : 0;
            case "Split" -> split ? PM_SPLITON : PM_SPLITOFF;
            case "Rit" -> rit ? PM_RITON : PM_RITOFF;
            case "Xit" -> xit ? PM_XITON : PM_XITOFF;
            case "RitOffset" -> ritOffset;
            case "Status" -> contesta() ? 4 : 3;   // 4 = en línea (como OmniRig)
            default -> throw new IllegalArgumentException("la conexión directa no tiene " + p);
        };
    }

    @Override public double getDouble(String p) { return getInt(p); }

    @Override public String getTexto(String p) {
        return switch (p) {
            case "RigType" -> tipo;
            case "StatusStr" -> contesta() ? "En línea" : "La emisora no contesta";
            default -> String.valueOf(getInt(p));
        };
    }

    @Override public void put(String p, int v) {
        switch (fam) {
            case ICOM -> putIcom(p, v);
            case YAESU_817 -> put817(p, v);
            case YAESU_ESTADO -> putEstado(p, v);
            case YAESU -> putYaesu(p, v);
            default -> putKenwood(p, v);
        }
    }

    private void putKenwood(String p, int v) {
        String fr = pf.ordenVfo;
        switch (p) {
            case "Freq" -> escribir(ordenFrecuencia(vfoB ? "FB" : "FA", v));
            case "FreqA" -> escribir(ordenFrecuencia("FA", v));
            case "FreqB" -> escribir(ordenFrecuencia("FB", v));
            case "Mode" -> { String o = ordenModo(v); if (o != null) escribir(o); }
            case "Tx" -> escribir(v == PM_TX ? "TX;" : "RX;");
            case "Rit" -> escribir(v == PM_RITON ? "RT1;" : "RT0;");
            case "Xit" -> escribir(v == PM_XITON ? "XT1;" : "XT0;");
            case "Split" -> {
                boolean on = v == PM_SPLITON;
                if (pf.ordenSplit.equals("SP")) escribir(on ? "SP1;" : "SP0;");
                else if (pf.ordenSplit.isEmpty()) throw noTiene("poner el SPLIT");
                else escribir(on ? (vfoB ? "FT0;" : "FT1;") : (vfoB ? "FT1;" : "FT0;"));
            }
            case "Vfo" -> {
                boolean conFt = pf.ordenSplit.equals("FT");
                switch (v) {
                    case PM_VFOA, PM_VFOAA -> escribir(fr + "0;" + (conFt ? "FT0;" : ""));
                    case PM_VFOB, PM_VFOBB -> escribir(fr + "1;" + (conFt ? "FT1;" : ""));
                    case PM_VFOAB -> { if (!conFt) throw noTiene("poner el SPLIT así"); escribir(fr + "0;FT1;"); }
                    case PM_VFOBA -> { if (!conFt) throw noTiene("poner el SPLIT así"); escribir(fr + "1;FT0;"); }
                    case PM_VFOEQUAL -> { if (freq > 0) escribir(ordenFrecuencia(vfoB ? "FA" : "FB", freq)); }
                    case PM_VFOSWAP -> throw new IllegalStateException("la " + tipo + " no tiene A↔B por el cable");
                    default -> { }
                }
            }
            case "RitOffset" -> throw new IllegalStateException("el desplazamiento se ajusta a pasos");
            default -> throw new IllegalArgumentException("la conexión directa no tiene " + p);
        }
    }

    /** Yaesu de texto: cada modelo con su forma de poner SPLIT, VFO y RIT/XIT (según Hamlib). */
    private void putYaesu(String p, int v) {
        boolean es891 = !pf.sondeoSplit;   // la FT-891 (probada) sigue exactamente como antes
        switch (p) {
            case "Freq" -> escribir(ordenFrecuencia(es891 || !vfoB ? "FA" : "FB", v));
            case "FreqA" -> escribir(ordenFrecuencia("FA", v));
            case "FreqB" -> escribir(ordenFrecuencia("FB", v));
            case "Mode" -> { String o = ordenModo(v); if (o != null) escribir(o); }
            case "Tx" -> escribir(v == PM_TX ? "TX1;" : "TX0;");
            case "Rit", "Xit" -> {
                boolean on = v == PM_RITON || v == PM_XITON;
                if (pf.clarYaesu.equals("CF710")) {   // FT-710: CF000 + RX + TX + 000
                    boolean r = p.equals("Rit") ? on : rit, x = p.equals("Xit") ? on : xit;
                    escribir("CF000" + (r ? 1 : 0) + (x ? 1 : 0) + "000;");
                } else if (p.equals("Xit") && pf.clarYaesu.equals("RT_SIN_XT")) {
                    throw noTiene("poner el XIT");
                } else {
                    escribir((p.equals("Rit") ? "RT" : "XT") + (on ? "1;" : "0;"));
                }
            }
            case "Split" -> {
                boolean on = v == PM_SPLITON;
                if (es891) split = on;      // 0.52: no se le pregunta, así que se apunta: si no, el botón solo sabía encenderlo
                switch (pf.splitYaesu) {
                    case "FT23" -> escribir(on ? "FT3;" : "FT2;");
                    case "FT01" -> escribir(on ? "FT1;" : "FT0;");
                    default -> escribir(on ? "ST1;" : "ST0;");
                }
            }
            case "Vfo" -> {
                if (pf.tieneVs) {
                    switch (v) {
                        case PM_VFOA, PM_VFOAA -> escribir("VS0;");
                        case PM_VFOB, PM_VFOBB -> escribir("VS1;");
                        case PM_VFOEQUAL -> { if (tipo.equals("FT-450 / FT-450D")) throw noTiene("hacer A=B"); escribir("AB;"); }
                        case PM_VFOSWAP -> escribir("SV;");
                        default -> { }
                    }
                } else {
                    switch (v) {
                        // 0.52, como el PC: no tienen VS0/VS1 (contestaban «?;» y no hacían nada)
                        case PM_VFOA, PM_VFOAA -> { if (pedidoB) { escribir("SV;"); pedidoB = false; } }
                        case PM_VFOB, PM_VFOBB -> { if (!pedidoB) { escribir("SV;"); pedidoB = true; } }
                        case PM_VFOEQUAL -> escribir("AB;");
                        case PM_VFOSWAP -> { escribir("SV;"); pedidoB = !pedidoB; }
                        default -> { }
                    }
                }
            }
            case "RitOffset" -> throw new IllegalStateException("el desplazamiento se ajusta a pasos");
            default -> throw new IllegalArgumentException("la conexión directa no tiene " + p);
        }
    }

    /** Icom (CI-V): 05 frecuencia, 06 modo, 1C 00 transmitir, 07 VFO, 0F split, 21 RIT/XIT. */
    private void putIcom(String p, int v) {
        switch (p) {
            case "Freq", "FreqA", "FreqB" -> {
                byte[] f = bcdLsb(v, pf.frec4 ? 4 : 5);
                int[] d = new int[f.length + 1];
                d[0] = 0x05;
                for (int i = 0; i < f.length; i++) d[i + 1] = f[i] & 0xFF;
                if (p.equals("FreqA")) civ(0x07, 0x00);
                if (p.equals("FreqB")) civ(0x07, 0x01);
                civ(d);
                if (p.equals("FreqB") && !vfoB) civ(0x07, 0x00);
                if (p.equals("FreqA") && vfoB) civ(0x07, 0x01);
            }
            case "Mode" -> { int m = modoIcomDe(v); if (m >= 0) civ(0x06, m); }
            case "Tx" -> {
                if (!pf.pttIcom) { if (v == PM_TX) throw noTiene("transmitir"); return; }
                civ(0x1C, 0x00, v == PM_TX ? 0x01 : 0x00);
            }
            case "Rit", "Xit" -> {
                if (!pf.ritIcom || (p.equals("Xit") && tipo.contains("9700"))) throw noTiene(p.equals("Rit") ? "poner el RIT" : "poner el XIT");
                civ(0x21, p.equals("Rit") ? 0x01 : 0x02, (v == PM_RITON || v == PM_XITON) ? 0x01 : 0x00);
            }
            case "Split" -> {
                if (!pf.splitIcom) throw noTiene("poner el SPLIT");
                split = v == PM_SPLITON;
                civ(0x0F, split ? 0x01 : 0x00);
            }
            case "Vfo" -> {
                switch (v) {
                    case PM_VFOA, PM_VFOAA -> { vfoB = false; civ(0x07, 0x00); }
                    case PM_VFOB, PM_VFOBB -> { vfoB = true; civ(0x07, 0x01); }
                    case PM_VFOEQUAL -> civ(0x07, 0xA0);
                    case PM_VFOSWAP -> { vfoB = !vfoB; civ(0x07, 0xB0); }
                    default -> { }
                }
            }
            case "RitOffset" -> throw new IllegalStateException("el desplazamiento se ajusta en la emisora");
            default -> throw new IllegalArgumentException("la conexión directa no tiene " + p);
        }
    }

    /** Yaesu 817/857/897/847: 01 frecuencia, 07 modo, 08/88 transmitir, 81 VFO A/B, 02/82 split, 05/85 clarifier. */
    private void put817(String p, int v) {
        switch (p) {
            case "Freq", "FreqA", "FreqB" -> {
                if (!p.equals("Freq") && pf.ft847) throw noTiene("elegir VFO");
                boolean cambiar = (p.equals("FreqA") && vfoB) || (p.equals("FreqB") && !vfoB);
                if (cambiar) cinco(0, 0, 0, 0, 0x81);
                long d = v / 10;   // en decenas de Hz, la cifra más importante primero
                int[] b = new int[4];
                for (int i = 3; i >= 0; i--) { int dos = (int) (d % 100); b[i] = (dos / 10) << 4 | (dos % 10); d /= 100; }
                cinco(b[0], b[1], b[2], b[3], 0x01);
                if (cambiar) cinco(0, 0, 0, 0, 0x81);
            }
            case "Mode" -> { int m = modo817De(v); if (m >= 0) cinco(m, 0, 0, 0, 0x07); }
            case "Tx" -> {
                if (v == PM_TX) { soltando = false; pideTxMs = System.currentTimeMillis(); cinco(0, 0, 0, 0, 0x08); }
                else if (pf.ft847) cinco(0, 0, 0, 1, 0x88);   // FT-847: así lo manda Hamlib
                else soltar817();      // 0.52
            }
            case "Split" -> {
                if (pf.ft847) throw noTiene("poner el SPLIT");
                split = v == PM_SPLITON;
                cinco(0, 0, 0, 0, split ? 0x02 : 0x82);
            }
            case "Rit" -> {
                if (pf.ft847) throw noTiene("poner el RIT");
                rit = v == PM_RITON;
                cinco(0, 0, 0, 0, rit ? 0x05 : 0x85);
            }
            case "Xit" -> throw noTiene("poner el XIT");
            case "Vfo" -> {
                if (!pf.vfoToggle) throw noTiene("cambiar de VFO");
                boolean quiereB = switch (v) {
                    case PM_VFOB, PM_VFOBB, PM_VFOBA -> true;
                    case PM_VFOA, PM_VFOAA, PM_VFOAB -> false;
                    case PM_VFOSWAP -> !vfoB;
                    default -> throw noTiene("hacer A=B");
                };
                if (quiereB != vfoB) { cinco(0, 0, 0, 0, 0x81); vfoB = quiereB; }   // la orden 81 cambia de A a B y al revés
            }
            case "RitOffset" -> throw new IllegalStateException("el desplazamiento se ajusta en la emisora");
            default -> throw new IllegalArgumentException("la conexión directa no tiene " + p);
        }
    }

    /** Yaesu de HF antiguas: 0A frecuencia, 0C modo, 0F transmitir, 05 VFO A/B, 01 split (el valor va en el 4.º byte). */
    private void putEstado(String p, int v) {
        switch (p) {
            case "Freq", "FreqA", "FreqB" -> {
                boolean cambiar = pf.vfoEstado && ((p.equals("FreqA") && vfoB) || (p.equals("FreqB") && !vfoB));
                if (!p.equals("Freq") && !pf.vfoEstado) throw noTiene("elegir VFO");
                if (cambiar) cinco(0, 0, 0, vfoB ? 0x00 : 0x01, 0x05);
                byte[] b = bcdLsb(v / 10, 4);   // en decenas de Hz, la cifra menos importante primero
                cinco(b[0] & 0xFF, b[1] & 0xFF, b[2] & 0xFF, b[3] & 0xFF, 0x0A);
                if (cambiar) cinco(0, 0, 0, vfoB ? 0x01 : 0x00, 0x05);
            }
            case "Mode" -> {
                for (int i = 0; i + 1 < pf.ponerModo.length; i += 2) {
                    if (pf.ponerModo[i] == v) { cinco(0, 0, 0, pf.ponerModo[i + 1], 0x0C); return; }
                }
            }
            case "Tx" -> {
                if (!pf.pttEstado) { if (v == PM_TX) throw noTiene("transmitir"); return; }
                cinco(0, 0, 0, v == PM_TX ? 0x01 : 0x00, 0x0F);
            }
            case "Split" -> {
                if (!pf.splitEstado) throw noTiene("poner el SPLIT");
                split = v == PM_SPLITON;
                cinco(0, 0, 0, split ? 0x01 : 0x00, 0x01);
            }
            case "Vfo" -> {
                if (!pf.vfoEstado) throw noTiene("cambiar de VFO");
                boolean quiereB = switch (v) {
                    case PM_VFOB, PM_VFOBB, PM_VFOBA -> true;
                    case PM_VFOA, PM_VFOAA, PM_VFOAB -> false;
                    case PM_VFOSWAP -> !vfoB;
                    default -> throw noTiene("hacer A=B");
                };
                vfoB = quiereB;
                cinco(0, 0, 0, quiereB ? 0x01 : 0x00, 0x05);
            }
            case "Rit" -> throw noTiene("poner el RIT");
            case "Xit" -> throw noTiene("poner el XIT");
            case "RitOffset" -> throw new IllegalStateException("el desplazamiento se ajusta en la emisora");
            default -> throw new IllegalArgumentException("la conexión directa no tiene " + p);
        }
    }

    @Override public boolean seEscribe(int parametro) { return parametro != PM_PARAM_RITOFFSET; }

    /** Órdenes de texto («NB1;»…): solo para las que hablan en texto. A las de bytes no se les manda nada. */
    @Override public void orden(String comando) {
        if (binario) { CatMovil.registro("CAT directo: la " + tipo + " no entiende órdenes de texto (" + comando + "): no se manda"); return; }
        escribir(comando);
    }
    @Override public void pregunta(String comando) { if (!binario) escribir(comando); }
    @Override public void ordenBytes(byte[] trama) {
        if (fam != Familia.ICOM) { CatMovil.registro("CAT directo: la " + tipo + " no usa órdenes CI-V: no se manda"); return; }
        escribirBytes(trama);
    }
    @Override public void borrarRit() {
        switch (fam) {
            case ICOM -> { if (!pf.ritIcom) throw noTiene("poner el RIT a 0"); civ(0x21, 0x00, 0x00, 0x00, 0x00); }
            case YAESU_817, YAESU_ESTADO -> throw new IllegalStateException("el RIT se pone a 0 en la emisora");
            default -> escribir("RC;");
        }
    }
    @Override public void splitMode(int rx, int tx) {
        switch (fam) {
            case ICOM -> {
                put("FreqA", rx);
                put("FreqB", tx);
                civ(0x07, 0x00);
                vfoB = false;
                put("Split", PM_SPLITON);
            }
            case YAESU_817, YAESU_ESTADO -> {
                put("Vfo", PM_VFOA);
                put("Freq", rx);
                put("Vfo", PM_VFOB);
                put("Freq", tx);
                put("Vfo", PM_VFOA);
                put("Split", PM_SPLITON);
            }
            case YAESU -> {
                if (!pf.sondeoSplit) {   // FT-891: como siempre
                    escribir(ordenFrecuencia("FA", rx));
                    escribir(ordenFrecuencia("FB", tx));
                    escribir("ST1;");
                    return;
                }
                if (pf.tieneVs) escribir("VS0;");
                escribir(ordenFrecuencia("FA", rx));
                escribir(ordenFrecuencia("FB", tx));
                put("Split", PM_SPLITON);
            }
            default -> {
                if (pf.ordenSplit.isEmpty()) throw noTiene("poner el SPLIT");
                escribir(ordenFrecuencia("FA", rx));
                escribir(ordenFrecuencia("FB", tx));
                escribir(pf.ordenSplit.equals("SP") ? pf.ordenVfo + "0;SP1;" : pf.ordenVfo + "0;FT1;");
            }
        }
    }
}
