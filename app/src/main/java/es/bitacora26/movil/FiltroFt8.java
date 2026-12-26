package es.bitacora26.movil;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 0.51 (Javier, 26-dic-2026): cada vez que se hace FT8 o FT4, el filtro de la FT-891 abierto a 3.000 Hz.
 * En datos, el de fábrica es de 500 Hz y solo se oye un trozo de la banda. Mismas órdenes que el PC (FiltrosBanda, 2.51).
 * Se mira al entrar en FT8, al cambiar de banda, al pulsar ESCUCHAR y al conectar; si luego se estrecha en la emisora, se queda así hasta la próxima vez.
 * Tiene su propio hilo para no hacer esperar a las demás órdenes.
 */
final class FiltroFt8 {
    private FiltroFt8() { }

    private static final String ABIERTO = "117";      // encendido y opción 17: 3.000 Hz
    private static final int CALMA = 700, INTENTOS = 5, ESPERAS_TX = 40;

    private static final ScheduledExecutorService HILO = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "Filtro FT8");
        t.setDaemon(true);
        return t;
    });
    private static volatile int vez;                  // solo vale la última petición
    private static volatile String modo, nar, ancho;

    /** Se acaba de entrar en FT8 (o de cambiar de banda): cuando la emisora se haya puesto, se mira el filtro. */
    static void abrir() {
        if (CatMovil.rig == null || !CatMovil.modelo.contains("FT-891")) return;
        int esta = ++vez;
        HILO.schedule(() -> mirar(esta, 1, 0, false), CALMA, TimeUnit.MILLISECONDS);
    }

    /** Lo que contesta la emisora («SH0100;»). */
    static void llega(String r) {
        String t = r.replace(";", "").trim();
        if (t.length() < 4) return;
        String v = t.substring(3);
        if (t.startsWith("MD0")) modo = v; else if (t.startsWith("NA0")) nar = v; else if (t.startsWith("SH0")) ancho = v;
    }

    private static void mirar(int esta, int intento, int esperas, boolean mandado) {
        try {
            RigDirecto r = CatMovil.rig;
            if (esta != vez || r == null) return;
            if (CatMovil.transmite()) {               // mientras se transmite no se toca nada
                if (esperas < ESPERAS_TX) HILO.schedule(() -> mirar(esta, intento, esperas + 1, mandado), 500, TimeUnit.MILLISECONDS);
                return;
            }
            modo = nar = ancho = null;
            for (String q : new String[]{"MD0;", "NA0;", "SH0;"}) r.pregunta(q);
            for (int i = 0; i < 15 && (modo == null || nar == null || ancho == null); i++) Thread.sleep(100);
            if (esta != vez) return;
            String m = modo, n = nar, a = ancho;
            boolean todo = m != null && n != null && a != null, enDatos = todo && (m.startsWith("C") || m.startsWith("8"));
            if (enDatos && !n.startsWith("1") && a.endsWith("17")) {
                if (mandado) CatMovil.registro("Filtro abierto a 3.000 Hz");
                return;
            }
            if (intento >= INTENTOS) {
                if (todo && !enDatos) return;         // no está en datos: el filtro no es cosa de FT8
                CatMovil.registro("Filtro: no se ha podido abrir (modo " + m + ", NAR " + n + ", WIDTH " + a + ")");
                return;
            }
            boolean manda = enDatos && !CatMovil.transmite();
            if (manda) {
                CatMovil.registro("Filtro: estaba en NAR " + n + ", WIDTH " + a);
                CatMovil.orden("NA00;");
                CatMovil.orden("SH0" + ABIERTO + ";");
            }
            HILO.schedule(() -> mirar(esta, intento + 1, esperas, mandado || manda), CALMA, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            CatMovil.registro("Filtro: " + e.getMessage());
        }
    }
}
