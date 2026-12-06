package es.bitacora26.movil;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

import org.osmdroid.api.IGeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Overlay;

/**
 * Día y noche en el mapa, igual que en el PC: la zona donde es de noche se oscurece,
 * con el paso suave del crepúsculo. Se calcula con la posición del sol, sin internet.
 */
final class CapaNoche extends Overlay {

    private final Paint pincel = new Paint();
    private final Rect r = new Rect();

    /** {latitud, longitud} del punto donde el sol está en lo más alto (mismo cálculo que el PC). */
    static double[] puntoSubsolar(long ms) {
        double d = ms / 86_400_000.0 + 2440587.5 - 2451545.0;            // días desde el 1-1-2000 12:00 UTC
        double g = Math.toRadians((357.529 + 0.98560028 * d) % 360);    // anomalía media del sol
        double q = (280.459 + 0.98564736 * d) % 360;                      // longitud media
        double l = Math.toRadians(q + 1.915 * Math.sin(g) + 0.020 * Math.sin(2 * g));
        double e = Math.toRadians(23.439 - 0.00000036 * d);              // inclinación del eje de la Tierra
        double dec = Math.asin(Math.sin(e) * Math.sin(l));
        double ar = Math.toDegrees(Math.atan2(Math.cos(e) * Math.sin(l), Math.cos(l)));
        double eqMin = 4 * (((q - ar + 540) % 360) - 180);               // ecuación del tiempo, en minutos
        double horaUtc = (ms % 86_400_000L) / 3_600_000.0;
        double lon = -15 * (horaUtc - 12 + eqMin / 60.0);
        lon = ((lon + 540) % 360) - 180;
        return new double[]{Math.toDegrees(dec), lon};
    }

    @Override public void draw(Canvas c, MapView mapa, boolean sombra) {
        if (sombra) return;
        Projection p = mapa.getProjection();
        int w = c.getWidth(), h = c.getHeight();
        if (w <= 0 || h <= 0) return;
        double[] sol = puntoSubsolar(System.currentTimeMillis());
        double sd = Math.sin(Math.toRadians(sol[0])), cd = Math.cos(Math.toRadians(sol[0]));
        int paso = Math.max(6, w / 90);   // cuadritos pequeños: no se nota y va rápido
        for (int y = 0; y < h; y += paso) {
            for (int x = 0; x < w; x += paso) {
                IGeoPoint g = p.fromPixels(x + paso / 2, y + paso / 2);
                double lat = Math.toRadians(g.getLatitude());
                double altura = Math.sin(lat) * sd + Math.cos(lat) * cd * Math.cos(Math.toRadians(g.getLongitude() - sol[1]));
                // De día nada; con el sol por debajo de -6° (fin del crepúsculo) toda la sombra
                double f = altura >= 0.0 ? 0 : altura <= -0.105 ? 1 : -altura / 0.105;
                int a = (int) Math.round(140 * f);
                if (a <= 0) continue;
                pincel.setARGB(a, 3, 20, 55);
                r.set(x, y, x + paso, y + paso);
                c.drawRect(r, pincel);
            }
        }
    }
}
