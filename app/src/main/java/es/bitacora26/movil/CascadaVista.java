package es.bitacora26.movil;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;

/**
 * La cascada de DIGITALES en el móvil (0.36): lo que suena de 200 a 3000 Hz, la línea más nueva arriba.
 * Marca en amarillo las frecuencias de los mensajes descodificados del último periodo.
 */
final class CascadaVista extends View {

    static final int F_MIN = 200, F_MAX = 3000, ALTO = 160;
    private static final int ANCHO = 560;   // casillas de 5 Hz
    private final Bitmap imagen = Bitmap.createBitmap(ANCHO, ALTO, Bitmap.Config.ARGB_8888);
    private final int[] linea = new int[ANCHO];
    private final int[] paleta = new int[256];
    private final Paint pinta = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint texto = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect origen = new Rect(0, 0, ANCHO, ALTO), destino = new Rect();
    private double suelo = 0, techo = 30;
    private volatile double[] marcas = new double[0];
    private volatile double raya = -1;   // 0.48: tono elegido (CW, RTTY): raya roja de arriba abajo

    /** 0.48: dónde va la raya roja (Hz; -1 = ninguna). */
    void ponerRaya(double hz) { raya = hz; postInvalidate(); }

    /** 0.48: al tocar la cascada se avisa con la frecuencia (Hz) del sitio tocado. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    void alTocar(java.util.function.DoubleConsumer c) {
        setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN || e.getActionMasked() == android.view.MotionEvent.ACTION_MOVE) {
                double hz = F_MIN + Math.max(0, Math.min(1, e.getX() / Math.max(1, getWidth()))) * (F_MAX - F_MIN);
                c.accept(Math.round(hz / 5.0) * 5.0);
                return true;
            }
            return e.getActionMasked() == android.view.MotionEvent.ACTION_UP;
        });
    }

    CascadaVista(Context c) {
        super(c);
        // Negro → azul → cian → amarillo → blanco (como las cascadas de siempre)
        for (int i = 0; i < 256; i++) {
            float t = i / 255f;
            int r = (int) (255 * clamp(2.2f * t - 1.1f)), g = (int) (255 * clamp(2f * t - 0.5f)), b = (int) (255 * clamp(t < 0.5f ? 0.25f + 1.6f * t : 2.1f - 2f * t + 0.2f));
            paleta[i] = Color.rgb(r, g, Math.max(b, (int) (40 * (1 - t))));
        }
        imagen.eraseColor(Color.rgb(8, 14, 26));
        texto.setColor(Color.rgb(159, 176, 200));
        texto.setTextSize(28);
    }

    private static float clamp(float x) { return Math.max(0, Math.min(1, x)); }

    /** Una línea nueva (desde el hilo del motor). db = potencia por casilla de hzPorCasilla Hz desde 0 Hz. */
    void anadir(float[] db, double hzPorCasilla) {
        // Nivel automático: suelo = mediana aproximada, techo = suelo + 30 dB
        double s = 0; int n = 0;
        for (int i = 0; i < ANCHO; i++) {
            int k = (int) ((F_MIN + i * 5) / hzPorCasilla);
            double v = k < db.length ? db[k] : 0;
            s += v; n++;
            linea[i] = (int) Math.round(v * 100);   // guardado en centésimas de dB
        }
        double media = n > 0 ? s / n : 0;
        suelo = suelo * 0.95 + (media - 3) * 0.05;
        techo = suelo + 30;
        for (int i = 0; i < ANCHO; i++) {
            int c = (int) ((linea[i] / 100.0 - suelo) / (techo - suelo) * 255);
            linea[i] = paleta[Math.max(0, Math.min(255, c))];
        }
        synchronized (imagen) {
            int[] todo = new int[ANCHO * (ALTO - 1)];
            imagen.getPixels(todo, 0, ANCHO, 0, 0, ANCHO, ALTO - 1);
            imagen.setPixels(todo, 0, ANCHO, 0, 1, ANCHO, ALTO - 1);
            imagen.setPixels(linea, 0, ANCHO, 0, 0, ANCHO, 1);
        }
        postInvalidate();
    }

    /** Frecuencias (Hz) de lo descodificado, para marcarlas. */
    void ponerMarcas(double[] hz) { marcas = hz == null ? new double[0] : hz; postInvalidate(); }

    @Override protected void onDraw(Canvas c) {
        destino.set(0, 0, getWidth(), getHeight());
        synchronized (imagen) { c.drawBitmap(imagen, origen, destino, pinta); }
        float w = getWidth();
        Paint p = new Paint();
        p.setColor(Color.argb(150, 255, 214, 0));
        p.setStrokeWidth(3);
        for (double hz : marcas) {
            float x = (float) ((hz + 25 - F_MIN) / (F_MAX - F_MIN) * w);   // la señal ocupa unos 50 Hz desde su frecuencia
            c.drawLine(x, 0, x, 14, p);
        }
        if (raya > 0) {
            Paint r = new Paint();
            r.setColor(Color.rgb(255, 90, 79));
            r.setStrokeWidth(4);
            float x = (float) ((raya - F_MIN) / (F_MAX - F_MIN) * w);
            c.drawLine(x, 0, x, getHeight(), r);
        }
        texto.setTextSize(getResources().getDisplayMetrics().density * 10);
        for (int f = 500; f < F_MAX; f += 500) {
            float x = (float) (f - F_MIN) / (F_MAX - F_MIN) * w;
            c.drawText(String.valueOf(f), x + 3, getHeight() - 4, texto);
        }
    }
}
