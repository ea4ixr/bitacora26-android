package sstv;

import java.util.Arrays;

/**
 * 0.54, copiado del PC (2.68): saca del sonido las imágenes de televisión de barrido lento (SSTV): las que mandan la Estación Espacial, los satélites y la gente en HF y en CB.
 * El descodificador es el de Robot36 (Ahmet Inan, licencia 0BSD). Aquí se le pone alrededor lo que hace falta para dejarlo escuchando solo:
 * varios a la vez, cada uno para una sintonía (en banda lateral casi nunca se está justo en la frecuencia), y saber cuándo empieza y cuándo acaba cada imagen.
 */
public final class Lector {
    public static final int FS = 12000;
    /** Los modos que conoce, para elegir uno a mano: como se llaman aquí y como los llama Robot36. */
    private static final String[][] MODOS = {{"Robot 36", "Robot 36 Color"}, {"Robot 72", "Robot 72 Color"}, {"Martin 1", "Martin 1"}, {"Martin 2", "Martin 2"}, {"Scottie 1", "Scottie 1"},
            {"Scottie 2", "Scottie 2"}, {"Scottie DX", "Scottie DX"}, {"PD 50", "PD 50"}, {"PD 90", "PD 90"}, {"PD 120", "PD 120"}, {"PD 160", "PD 160"}, {"PD 180", "PD 180"}, {"PD 240", "PD 240"},
            {"PD 290", "PD 290"}, {"Wraase SC2-180", "Wraase SC2–180"}};
    public static String[] modos() { return Arrays.stream(MODOS).map(m -> m[0]).toArray(String[]::new); }

    /** Una imagen recibida. «lineas»: hasta dónde ha llegado. «cabecera»: se ha cogido desde el principio. «limpia»: de cada cien líneas, cuántas han llegado con su sincronismo. */
    public record Imagen(int[] pixeles, int ancho, int alto, int lineas, String modo, boolean cabecera, int limpia, long empieza, long acaba) {
        public boolean entera() { return cabecera && lineas >= alto; }
    }
    public interface Oyente {
        void empieza(String modo, boolean cabecera);
        /** null = no era nada (ruido, o cuatro líneas sueltas). */
        void acaba(Imagen i);
    }

    private static final double[] CORRIDO = {0, -90, 90, -180, 180};
    private static final int TROZO = FS / 50;
    private final Decoder[] todos = new Decoder[CORRIDO.length];
    private final float[] trozo = new float[TROZO], copia = new float[TROZO];
    private final Oyente oyente;
    private int van = 0;
    private Decoder una = null;      // la que lleva la imagen de ahora
    private int espera = 0;
    private boolean aMano = false, otra = false;
    private long empieza, muestras = 0, desde = 0;
    private volatile Decoder vista = null;

    public Lector(Oyente oyente) {
        this.oyente = oyente;
        for (int i = 0; i < todos.length; i++) {
            Decoder d = todos[i] = new Decoder(FS, CORRIDO[i]);
            d.antesDeEmpezar = () -> { if (una == d && d.enCurso()) { entregar(); otra = true; } };      // llega la cabecera de otra sin haber acabado esta
        }
    }

    /** Solo ese modo; null = el que sea. */
    public synchronized void soloModo(String modo) { for (Decoder d : todos) d.setMode(deEllos(modo)); if (una != null && !una.enCurso()) soltar(); }
    /** Empezar ahora mismo, sin esperar a la cabecera ni a los sincronismos (para señales muy flojas). */
    public synchronized void empezarYa(String modo) {
        parar();
        todos[0].empezarYa(deEllos(modo));
        una = todos[0];
        aMano = true;
        empezada();
    }
    /** Acabar ya la que se está recibiendo, y quedarse con lo que haya. */
    public synchronized void parar() { if (una != null) { if (una.enCurso()) entregar(); soltar(); } }

    // lo que se está recibiendo, para enseñarlo: se puede preguntar desde cualquier hilo
    public boolean recibiendo() { return vista != null; }
    public String modo() { Decoder d = vista; return d == null ? "" : nuestro(d.currentMode.getName()); }
    public int ancho() { Decoder d = vista; return d == null ? 0 : d.imageBuffer.width; }
    public int alto() { Decoder d = vista; return d == null ? 0 : d.imageBuffer.height; }
    public int linea() { Decoder d = vista; return d == null ? 0 : Math.max(0, d.imageBuffer.line); }
    public int[] pixeles() { Decoder d = vista; return d == null ? null : d.imageBuffer.pixels; }
    /** De cada cien líneas, cuántas llegan con su sincronismo. */
    public int limpia() { Decoder d = vista; return d == null ? 0 : limpia(d); }
    /** Los hercios que está corrida la señal: positivo, más aguda de lo que debe. */
    public int corrida() { Decoder d = vista; return d == null ? 0 : corrida(d); }

    /** Sonido a 12000 muestras por segundo, como lo dan las entradas de DIGITALES (escala de 16 bits). */
    public synchronized void procesa(float[] x, int n) {
        for (int i = 0; i < n; i++) {
            trozo[van++] = x[i] / 32768f;
            if (van == TROZO) { van = 0; muestras += TROZO; unTrozo(); }
        }
    }

    private void unTrozo() {
        for (Decoder d : todos) {
            System.arraycopy(trozo, 0, copia, 0, TROZO);
            d.process(copia, 0);
        }
        if (otra) { otra = aMano = false; if (una != null) empezada(); }
        if (una == null) {
            boolean hay = false;
            for (Decoder d : todos) hay |= d.enCurso();
            if (!hay) return;
            if (espera == 0) { espera = 6; return; }      // las sintonías de al lado también la ven, un instante después: se espera para quedarse con la mejor
            if (--espera > 0) return;
            for (Decoder d : todos) if (d.enCurso() && (una == null || mejor(d, una))) una = d;
            for (Decoder d : todos) if (d != una) d.dejar();
            empezada();
            return;
        }
        for (Decoder d : todos) {
            if (d == una || !d.enCurso()) continue;
            if (d.conCabecera && muestras - desde > FS / 2) {      // la cabecera de otra, en otra sintonía: esta se ha acabado
                entregar();
                una.dejar();
                una = null;
                espera = 6;
                return;
            }
            d.dejar();
        }
        if (una.imageBuffer.line >= una.imageBuffer.height) { entregar(); una.dejar(); soltar(); return; }
        // empezada a medias no se sabe dónde acaba: cuando la señal se va, se acaba
        if (!una.conCabecera && !aMano && una.seguidosSinPulso * (long) una.currentMode.getScanLineSamples() > 10L * FS) { entregar(); una.dejar(); soltar(); }
    }
    private static boolean mejor(Decoder a, Decoder b) { return a.conCabecera != b.conCabecera ? a.conCabecera : Math.abs(a.corrida()) < Math.abs(b.corrida()); }

    private void empezada() {
        desde = muestras;
        empieza = System.currentTimeMillis();
        vista = una;
        oyente.empieza(nuestro(una.currentMode.getName()), una.conCabecera);
    }
    private void soltar() { una = null; vista = null; espera = 0; aMano = false; }

    private void entregar() {
        Decoder d = una;
        PixelBuffer b = d.imageBuffer;
        int l = d.conCabecera || aMano ? b.line : Math.min(b.line, d.ultimaConPulso + 4), pulsos = d.pulsos, limpia = limpia(d);
        boolean vale = aMano || d.conCabecera ? l * 10 >= b.height && (aMano || pulsos >= 5) : pulsos >= 24 && limpia >= 40;
        int[] p = new int[b.width * b.height];
        for (int i = 0; i < p.length; i++) p[i] = i < l * b.width ? b.pixels[i] | 0xFF000000 : 0xFF000000;
        oyente.acaba(vale ? new Imagen(p, b.width, b.height, l, nuestro(d.currentMode.getName()), d.conCabecera, limpia, empieza, System.currentTimeMillis()) : null);
    }
    private static int limpia(Decoder d) { int sin = d.conCabecera ? d.sinPulso : Math.max(0, d.sinPulso - d.seguidosSinPulso - 8); return d.pulsos == 0 ? 0 : 100 * d.pulsos / (d.pulsos + sin); }
    private int corrida(Decoder d) { for (int i = 0; i < todos.length; i++) if (todos[i] == d) return (int) Math.round(CORRIDO[i] + d.corrida()); return 0; }

    private static String deEllos(String modo) { for (String[] m : MODOS) if (m[0].equals(modo)) return m[1]; return null; }
    private static String nuestro(String modo) { for (String[] m : MODOS) if (m[1].equals(modo)) return m[0]; return modo; }
}
