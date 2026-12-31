package es.bitacora26.movil;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 0.54: los satélites en el móvil, como en el PC (2.67 y 2.68): cuáles pasan por encima, hacia dónde apuntar y en qué frecuencias.
 * Lo propio del móvil: el sitio puede ser el del GPS (en el campo no se está en casa) y la brújula dice hacia dónde girar la antena.
 */
final class SatelitesMovil implements SensorEventListener {
    private static final long DIA = 86_400_000L;
    private static final String[] TIPOS = {"Para hablar", "Solo FM", "Banda lateral", "Imágenes", "Fotos del tiempo", "Balizas CW", "Todos"};
    private static final int IMAGENES = 3, TIEMPO = 4, BALIZAS = 5, TODOS = 6;
    private static final int[] ALTURAS = {0, 10, 20, 30, 45};
    private static final int CLARO = Color.rgb(200, 212, 230);
    static final int PERMISO_SITIO = 79;

    /** Un pase de un satélite. */
    record Fila(Satelites.Satelite sat, Orbita.Pase pase) { }

    // «static»: siguen aunque Android cierre y vuelva a abrir la pantalla de la app
    private static final Satelites datos = new Satelites();
    private static Fila elegida;
    private static int cualCanal;
    private static long baja;
    private static final ExecutorService hilo = Executors.newSingleThreadExecutor();

    private final MainActivity a;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout caja, lista;
    private TextView estado, cuando, rumbo, altura, guia, brujulaTxt, escuchas, escuchasNota, transmites, transmitesNota;
    private CieloVista cielo;
    private final List<Object[]> relojes = new ArrayList<>();      // {Fila, TextView de la hora, TextView de lo que falta}
    private volatile int vez = 0;
    private boolean dentro = false;
    // la brújula
    private SensorManager sensores;
    private boolean conBrujula = false, malAjustada = false;
    private final float[] apunta = new float[3];      // hacia dónde mira el borde de arriba del móvil: este, norte y arriba
    private boolean apuntaLista = false;
    private float declinacion = 0;
    private LocationListener buscandoSitio;

    SatelitesMovil(MainActivity a, SharedPreferences prefs) { this.a = a; this.prefs = prefs; }

    // ------------------------------------------------------------------ entrar y salir
    void pintar(LinearLayout c) {
        parar();
        caja = c;
        if (!dentro) a.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LOCKED);      // al apuntar al cielo, la pantalla no tiene que girar
        dentro = true;
        Satelites.carpeta = new File(a.getFilesDir(), "satelites");
        if (elegida != null) detalle(); else lista();
        datos.ponerAlDia(false, () -> ui.post(this::hayDatos));
    }

    /** Se deja de mover (la pantalla se tapa o cambia), sin olvidar el pase elegido. */
    void parar() {
        ui.removeCallbacksAndMessages(null);
        vez++;
        lista = null;
        cuando = null;
        cielo = null;
        relojes.clear();
        if (sensores != null) { sensores.unregisterListener(this); sensores = null; }
        conBrujula = false;
        apuntaLista = false;
        dejarDeBuscarSitio();
    }

    /** Se va a otra pantalla. */
    void salir() {
        dejarDeBuscarSitio();
        if (!dentro) return;
        dentro = false;
        parar();
        a.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    static boolean conPase() { return elegida != null; }

    /** El botón de atrás del móvil: del pase, a la lista. false = no había pase abierto. */
    boolean atras() {
        if (elegida == null) return false;
        elegida = null;
        return true;
    }

    private void hayDatos() { if (lista != null) calcular(); }

    // ------------------------------------------------------------------ dónde estoy
    private String locatorPropio() { String g = prefs.getString("miLocator", ""); return g.isEmpty() ? prefs.getString("gridCuenta", "") : g; }

    /** El del GPS, si se ha pedido hoy; si no, null. */
    private double[] sitioGps() { return sitioGps(prefs); }
    private static double[] sitioGps(SharedPreferences prefs) {
        String[] p = prefs.getString("satSitio", "").split(";");
        if (p.length != 3) return null;
        try {
            return System.currentTimeMillis() - Long.parseLong(p[2]) > DIA / 2 ? null : new double[]{Double.parseDouble(p[0]), Double.parseDouble(p[1])};
        } catch (NumberFormatException e) { return null; }
    }

    private Orbita.Sitio sitio() {
        double[] p = donde(prefs);
        return p == null ? null : Orbita.Sitio.de(p[0], p[1]);
    }
    /** Dónde está: lo del GPS, si se ha pedido hoy; si no, su locator. null = no se sabe. */
    static double[] donde(SharedPreferences prefs) {
        double[] p = sitioGps(prefs);
        String g = prefs.getString("miLocator", "");
        return p != null ? p : Geo.grid(g.isEmpty() ? prefs.getString("gridCuenta", "") : g);
    }

    /** «IN80DK», de una latitud y una longitud. */
    static String locator(double lat, double lon) {
        double x = Math.min(359.999999, Math.max(0, lon + 180)), y = Math.min(179.999999, Math.max(0, lat + 90));
        return "" + (char) ('A' + (int) (x / 20)) + (char) ('A' + (int) (y / 10)) + (int) (x % 20 / 2) + (int) (y % 10) + (char) ('A' + (int) (x % 2 * 12)) + (char) ('A' + (int) (y % 1 * 24));
    }

    /** Pide dónde está el móvil. Solo se usa aquí, para los pases: no sale del móvil. */
    void usarGps() {
        if (a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED && a.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, PERMISO_SITIO);
            return;
        }
        LocationManager lm = (LocationManager) a.getSystemService(Context.LOCATION_SERVICE);
        try {
            Location mejor = null;
            List<String> quien = lm.getProviders(true);
            for (String p : quien) { Location l = lm.getLastKnownLocation(p); if (l != null && (mejor == null || l.getTime() > mejor.getTime())) mejor = l; }
            if (mejor != null && System.currentTimeMillis() - mejor.getTime() < 30 * 60_000L) { ponerSitio(mejor); return; }
            quien.remove(LocationManager.PASSIVE_PROVIDER);
            if (quien.isEmpty()) { decir("La ubicación del móvil está apagada: enciéndela y vuelve a pulsar.", MainActivity.NARANJA); return; }
            dejarDeBuscarSitio();
            buscandoSitio = new LocationListener() {
                @Override public void onLocationChanged(Location l) { ponerSitio(l); }
                @Override public void onStatusChanged(String p, int s, Bundle b) { }
                @Override public void onProviderEnabled(String p) { }
                @Override public void onProviderDisabled(String p) { }
            };
            for (String p : quien) lm.requestLocationUpdates(p, 1000, 0, buscandoSitio, Looper.getMainLooper());
            decir("Buscando dónde estás…", MainActivity.AZUL);
        } catch (SecurityException e) { decir("El móvil no deja ver dónde estás.", MainActivity.NARANJA); }
    }

    private void ponerSitio(Location l) {
        dejarDeBuscarSitio();
        prefs.edit().putString("satSitio", l.getLatitude() + ";" + l.getLongitude() + ";" + System.currentTimeMillis()).apply();
        AvionesMovil.aCasa = true;      // 0.55: el mapa de aviones, a donde está
        a.mostrar("AIRE");
    }

    private void dejarDeBuscarSitio() {
        if (buscandoSitio == null) return;
        try { ((LocationManager) a.getSystemService(Context.LOCATION_SERVICE)).removeUpdates(buscandoSitio); } catch (Exception ignored) { }
        buscandoSitio = null;
    }

    // ------------------------------------------------------------------ la lista de pases
    private int tipo() { return Math.max(0, Math.min(TODOS, prefs.getInt("satTipo", 0))); }
    private int minima() { return Math.max(0, Math.min(ALTURAS.length - 1, prefs.getInt("satAltura", 1))); }

    private void lista() {
        double[] gps = sitioGps();
        String mio = locatorPropio();
        LinearLayout t = a.tarjeta();
        t.addView(a.texto(gps != null ? "Desde donde estás: " + locator(gps[0], gps[1]) : mio.isEmpty() ? "No sé dónde estás" : "Desde tu locator: " + mio, 15, MainActivity.TEXTO, true));
        Button b = a.boton(gps != null ? "Usar mi locator" : "Usar dónde estoy ahora (GPS)", MainActivity.TARJETA, MainActivity.AZUL);
        b.setTextSize(13);
        b.setBackground(a.fondo(MainActivity.TARJETA, MainActivity.AZUL, 10));
        b.setOnClickListener(v -> { if (sitioGps() == null) usarGps(); else { prefs.edit().remove("satSitio").apply(); a.mostrar("AIRE"); } });
        t.addView(b, new LinearLayout.LayoutParams(-1, a.dp(42)) {{ topMargin = a.dp(8); }});
        caja.addView(t, a.separado(8));

        caja.addView(a.fichasDeslizantes(TIPOS, TIPOS[tipo()], x -> { prefs.edit().putInt("satTipo", java.util.Arrays.asList(TIPOS).indexOf(x)).apply(); a.mostrar("AIRE"); }), a.separado(10));
        LinearLayout f = new LinearLayout(a);
        boolean solo = prefs.getBoolean("satOidos", false);
        Button o = a.ficha(solo ? "Oídos hoy ●" : "Oídos hoy", solo), h = a.ficha(minima() == 0 ? "Cualquier altura" : "Altura: más de " + ALTURAS[minima()] + "°", minima() > 0);
        o.setTextSize(13);
        h.setTextSize(13);
        o.setOnClickListener(v -> { prefs.edit().putBoolean("satOidos", !solo).apply(); a.mostrar("AIRE"); });
        h.setOnClickListener(v -> { prefs.edit().putInt("satAltura", (minima() + 1) % ALTURAS.length).apply(); a.mostrar("AIRE"); });
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, -2, 2), p2 = new LinearLayout.LayoutParams(0, -2, 3);      // con la letra grande del móvil, que no se corte
        p1.rightMargin = a.dp(6);
        f.addView(o, p1);
        f.addView(h, p2);
        caja.addView(f, a.separado(8));

        estado = a.texto("", 13, CLARO, false);
        caja.addView(estado, a.separado(8));
        lista = new LinearLayout(a);
        lista.setOrientation(LinearLayout.VERTICAL);
        caja.addView(lista);
        caja.addView(a.texto("La altura es la máxima del pase: 0° es el horizonte y 90°, justo encima de ti. Cuanto más alto, mejor se oye.\nÓrbitas y quién se oye: AMSAT · Frecuencias: SatNOGS DB (CC BY-SA 4.0)", 11, MainActivity.GRIS, false), a.separado(12));
        calcular();
    }

    private static boolean entra(Satelites.Satelite s, int que) {
        return switch (que) {
            case 0 -> s.habla() || s.norad() == Satelites.ISS;
            case 1 -> s.fm();
            case 2 -> s.lateral();
            case IMAGENES -> s.tiene(Satelites.SSTV) || s.norad() == Satelites.ISS;
            case TIEMPO -> s.tiene(Satelites.TIEMPO);
            case BALIZAS -> s.tiene(Satelites.CW);
            default -> true;
        };
    }
    /** Cuántas veces se ha oído hoy haciendo eso; -1 = no se sabe (de los del tiempo y de las balizas no lleva nadie la cuenta). */
    private static int veces(Satelites.Satelite s, int que) {
        return que == IMAGENES || que == TODOS && !s.habla() && s.tiene(Satelites.SSTV) ? datos.oidosImagenes(s) : que == TIEMPO || que == BALIZAS || !s.habla() ? -1 : datos.oidos(s);
    }
    private static String queHace(Satelites.Satelite s, int que) {
        if (que == IMAGENES || que == TODOS && !s.habla() && s.tiene(Satelites.SSTV)) return "Imágenes";
        if (que == TIEMPO || que == TODOS && !s.habla() && s.tiene(Satelites.TIEMPO)) return "Fotos del tiempo";
        if (que == BALIZAS || !s.habla()) return "CW";
        return s.fm() ? s.lateral() ? "FM y SSB" : "FM" : "SSB y CW";
    }

    private void calcular() {
        Orbita.Sitio q = sitio();
        List<Satelites.Satelite> todos = datos.lista();
        if (q == null) { decir("Pulsa «Usar dónde estoy ahora», o pon tu locator en Más → Mi locator.", MainActivity.NARANJA); return; }
        if (todos.isEmpty()) {
            decir(datos.bajando() ? "Bajando los datos de los satélites…" : datos.fallo().isEmpty() ? "No hay datos de los satélites." : datos.fallo() + ". La primera vez hace falta internet; luego, ya no.", datos.bajando() ? MainActivity.AZUL : MainActivity.NARANJA);
            if (datos.bajando()) { ui.removeCallbacks(otraVez); ui.postDelayed(otraVez, 1500); }
            return;
        }
        int que = tipo(), desde = ALTURAS[minima()], turno = ++vez;
        boolean solo = prefs.getBoolean("satOidos", false);
        if (lista.getChildCount() == 0) decir("Calculando los pases…", MainActivity.AZUL);
        long ahora = System.currentTimeMillis();
        hilo.execute(() -> {
            List<Fila> l = new ArrayList<>();
            for (Satelites.Satelite s : todos) {
                if (turno != vez) return;
                if (!entra(s, que) || solo && s.norad() != Satelites.ISS && veces(s, que) == 0) continue;      // la ISS sale siempre: también manda voz e imágenes
                for (Orbita.Pase p : s.orbita().pases(q, ahora, ahora + DIA)) if (p.altura() >= desde) l.add(new Fila(s, p));
            }
            Collections.sort(l, (x, y) -> Long.compare(x.pase().sale(), y.pase().sale()));
            ui.post(() -> { if (turno == vez && lista != null) pintarFilas(l, que); });
        });
    }

    private final Runnable otraVez = this::hayDatos;

    private void pintarFilas(List<Fila> l, int que) {
        lista.removeAllViews();
        relojes.clear();
        boolean local = prefs.getBoolean("verLocal", false);
        decir(l.isEmpty() ? "No pasa ninguno en 24 horas con esos filtros." : l.size() + (l.size() == 1 ? " pase" : " pases") + " en 24 horas · " + (local ? "hora local" : "hora UTC") + (datos.fallo().isEmpty() ? "" : " · " + datos.fallo()), l.isEmpty() ? MainActivity.NARANJA : CLARO);
        for (Fila f : l) {
            LinearLayout fila = new LinearLayout(a);
            fila.setGravity(Gravity.CENTER_VERTICAL);
            fila.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8));
            fila.setBackground(a.fondo(MainActivity.TARJETA, MainActivity.BORDE, 10));
            LinearLayout i = new LinearLayout(a), d = new LinearLayout(a);
            i.setOrientation(LinearLayout.VERTICAL);
            d.setOrientation(LinearLayout.VERTICAL);
            int n = veces(f.sat(), que);
            i.addView(a.texto(f.sat().enTitulo(), 16, MainActivity.NARANJA, true));
            i.addView(a.texto(queHace(f.sat(), que) + " · " + Math.round(f.pase().altura()) + "° · " + Math.max(1, Math.round(f.pase().duraMs() / 60_000.0)) + " min", 13, MainActivity.TEXTO, false));
            i.addView(a.texto("Del " + Orbita.hacia(f.pase().rumboSale()) + " al " + Orbita.hacia(f.pase().rumboPone()) + (n > 0 ? " · oído hoy" : ""), 12, MainActivity.GRIS, false));
            TextView h = a.texto("", 17, MainActivity.TEXTO, true), e = a.texto("", 12, MainActivity.GRIS, false);
            h.setGravity(Gravity.END);
            e.setGravity(Gravity.END);
            d.addView(h);
            d.addView(e);
            fila.addView(i, new LinearLayout.LayoutParams(0, -2, 1));
            fila.addView(d);
            fila.setOnClickListener(v -> abrir(f, que));
            lista.addView(fila, a.separado(6));
            relojes.add(new Object[]{f, h, e});
        }
        ui.removeCallbacks(alReloj);
        alReloj.run();
    }

    private final Runnable alReloj = new Runnable() {
        @Override public void run() {
            if (lista == null) return;
            long t = System.currentTimeMillis();
            for (Object[] r : relojes) {
                Orbita.Pase p = ((Fila) r[0]).pase();
                if (t > p.pone()) { calcular(); return; }      // ya se ha puesto: se quita
                boolean ya = p.sale() <= t;
                TextView h = (TextView) r[1], e = (TextView) r[2];
                h.setText(ya ? "AHORA" : hora(p.sale(), "HH:mm"));
                h.setTextColor(ya ? MainActivity.VERDE : MainActivity.TEXTO);
                e.setText(ya ? "quedan " + dura(p.pone() - t) : "en " + dura(p.sale() - t));
            }
            ui.postDelayed(this, 15_000);
        }
    };

    private String hora(long ms, String como) {
        SimpleDateFormat f = new SimpleDateFormat(como, Locale.ROOT);
        if (!prefs.getBoolean("verLocal", false)) f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }
    private static String dura(long ms) { long m = Math.max(0, ms) / 60_000; return m < 1 ? Math.max(0, ms) / 1000 + " s" : m < 60 ? m + " min" : m / 60 + " h " + m % 60 + " min"; }
    /** Con los segundos, para el pase que se está mirando. */
    private static String cuenta(long ms) { long s = Math.max(0, ms) / 1000; return s < 3600 ? String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60) : dura(ms); }
    private static String mhz(long hz, int cifras) { return String.format(Locale.US, "%." + cifras + "f", hz / 1e6); }

    private void decir(String t, int color) { if (!dentro) Toast.makeText(a, t, Toast.LENGTH_LONG).show(); else if (estado != null) { estado.setText(t); estado.setTextColor(color); } }      // desde el mapa de aviones, en un aviso

    // ------------------------------------------------------------------ un pase
    private void abrir(Fila f, int que) {
        elegida = f;
        String q = que == IMAGENES ? Satelites.SSTV : que == TIEMPO ? Satelites.TIEMPO : que == BALIZAS ? Satelites.CW : "";
        cualCanal = 0;
        for (int i = 0; i < f.sat().canales().size(); i++) if (f.sat().canales().get(i).que().equals(q)) { cualCanal = i; break; }
        baja = f.sat().canales().get(cualCanal).centro();
        a.irArriba();
        a.mostrar("AIRE");
    }

    private Satelites.Canal canal() { return elegida.sat().canales().get(Math.min(cualCanal, elegida.sat().canales().size() - 1)); }

    private TextView numero(LinearLayout donde, String que, boolean primero) {
        LinearLayout t = a.tarjeta();
        t.addView(a.texto(que, 11, MainActivity.GRIS, true));
        TextView v = a.texto("—", 26, MainActivity.TEXTO, true);
        t.addView(v);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        if (primero) p.rightMargin = a.dp(8);
        donde.addView(t, p);
        return v;
    }

    private void detalle() {
        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Orbita.Pase p = elegida.pase();
        Button vol = a.boton("‹ Todos los pases", MainActivity.TARJETA, MainActivity.TEXTO);
        vol.setTextSize(13);
        vol.setBackground(a.fondo(MainActivity.TARJETA, MainActivity.BORDE, 12));
        vol.setOnClickListener(v -> { elegida = null; a.irArriba(); a.mostrar("AIRE"); });
        caja.addView(vol, new LinearLayout.LayoutParams(-2, a.dp(42)) {{ topMargin = a.dp(8); }});
        caja.addView(a.texto(elegida.sat().enTitulo(), 22, MainActivity.NARANJA, true), a.separado(8));
        cuando = a.texto("", 16, CLARO, true);
        caja.addView(cuando);

        LinearLayout nums = new LinearLayout(a);
        rumbo = numero(nums, "APUNTA A", true);
        altura = numero(nums, "ALTURA", false);
        caja.addView(nums, a.separado(8));

        guia = a.texto("", 18, MainActivity.AZUL, true);
        guia.setGravity(Gravity.CENTER);
        guia.setMinLines(2);      // para que no salte todo al cambiar de una línea a dos
        guia.setPadding(a.dp(8), a.dp(10), a.dp(8), a.dp(10));
        guia.setBackground(a.fondo(MainActivity.CAMPO, MainActivity.BORDE, 12));
        caja.addView(guia, a.separado(8));
        cielo = new CieloVista(a);
        cielo.pon(elegida, sitio());
        caja.addView(cielo, new LinearLayout.LayoutParams(-1, a.dp(270)) {{ topMargin = a.dp(6); }});
        brujulaTxt = a.texto("", 12, MainActivity.GRIS, false);
        brujulaTxt.setGravity(Gravity.CENTER);
        caja.addView(brujulaTxt);

        // las frecuencias
        List<Satelites.Canal> cs = elegida.sat().canales();
        if (cs.size() > 1) {
            String[] n = new String[cs.size()];
            for (int i = 0; i < n.length; i++) n[i] = decirCanal(cs.get(i));
            caja.addView(a.fichasDeslizantes(n, n[Math.min(cualCanal, n.length - 1)], x -> { cualCanal = java.util.Arrays.asList(n).indexOf(x); baja = canal().centro(); a.mostrar("AIRE"); }), a.separado(10));
        }
        Satelites.Canal c = canal();
        LinearLayout t = a.tarjeta();
        t.addView(a.texto("ESCUCHAS EN", 11, MainActivity.GRIS, true));
        escuchas = a.texto("", 28, MainActivity.VERDE, true);
        escuchas.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        t.addView(escuchas);
        escuchasNota = a.texto("", 13, CLARO, false);
        t.addView(escuchasNota);
        if (!c.soloEscuchar()) {
            t.addView(a.texto("TRANSMITES EN", 11, MainActivity.GRIS, true), a.separado(10));
            transmites = a.texto("", 28, MainActivity.ROJO_CLARO, true);
            transmites.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            t.addView(transmites);
            transmitesNota = a.texto("", 13, CLARO, false);
            t.addView(transmitesNota);
        } else transmites = null;
        if (c.ancho()) {      // en banda lateral y CW, cada uno se pone donde haya hueco
            LinearLayout f = new LinearLayout(a);
            Object[][] bs = {{"− 5 kHz", -5000L}, {"Centro", 0L}, {"+ 5 kHz", 5000L}};
            for (int i = 0; i < 3; i++) {
                Button b = a.ficha((String) bs[i][0], false);
                b.setTextSize(13);
                long cu = (Long) bs[i][1];
                b.setOnClickListener(v -> { baja = cu == 0 ? c.centro() : Math.max(c.bajaDe(), Math.min(c.bajaA(), baja + cu)); alPase.run(); });
                LinearLayout.LayoutParams pb = new LinearLayout.LayoutParams(0, a.dp(42), 1);
                if (i < 2) pb.rightMargin = a.dp(6);
                f.addView(b, pb);
            }
            t.addView(f, a.separado(8));
        }
        t.addView(a.texto("Ya van corregidas: el satélite se acerca o se aleja muy deprisa, y la frecuencia se corre.", 11, MainActivity.GRIS, false), a.separado(8));
        caja.addView(t, a.separado(10));

        if (!c.soloEscuchar()) {
            Button ap = a.boton("Apuntar contacto", MainActivity.NARANJA, MainActivity.OSCURO);
            ap.setOnClickListener(v -> a.apuntarPorSatelite(elegida.sat().nombre(), c.fm() ? "FM" : "SSB", c.subidaDe(baja), baja));
            caja.addView(ap, a.separado(10));
        }
        if (c.que().equals(Satelites.SSTV) || elegida.sat().norad() == Satelites.ISS) {
            Button im = a.boton("Ver las imágenes (SSTV)", MainActivity.TARJETA, MainActivity.TEXTO);
            im.setBackground(a.fondo(MainActivity.TARJETA, MainActivity.VERDE, 14));
            im.setOnClickListener(v -> a.abrirSstv(elegida.sat().nombre(), imagenesEn(c), p.pone() + 5 * 60_000L));
            caja.addView(im, a.separado(8));
        }
        if (p.sale() - System.currentTimeMillis() > 6 * 60_000L) {
            Button al = a.boton("Poner una alarma 5 minutos antes", MainActivity.TARJETA, MainActivity.TEXTO);
            al.setTextSize(14);
            al.setBackground(a.fondo(MainActivity.TARJETA, MainActivity.BORDE, 14));
            al.setOnClickListener(v -> alarma(p));
            caja.addView(al, a.separado(8));
        }
        caja.addView(a.texto("Sale a las " + hora(p.sale(), "HH:mm") + " por el " + Orbita.hacia(p.rumboSale()) + ", a las " + hora(p.alto(), "HH:mm") + " está lo más alto (" + Math.round(p.altura()) + "° hacia el " + Orbita.hacia(p.rumboAlto())
                + ") y se pone a las " + hora(p.pone(), "HH:mm") + " por el " + Orbita.hacia(p.rumboPone()) + ". " + (prefs.getBoolean("verLocal", false) ? "Hora local." : "Hora UTC."), 13, CLARO, false), a.separado(12));

        encenderBrujula();
        alPase.run();
    }

    /** En qué frecuencia manda las imágenes: la que se está mirando o, si esa es para hablar, la suya de imágenes. */
    private long imagenesEn(Satelites.Canal c) {
        if (c.que().equals(Satelites.SSTV)) return c.bajaDe();
        for (Satelites.Canal x : elegida.sat().canales()) if (x.que().equals(Satelites.SSTV)) return x.bajaDe();
        return c.bajaDe();
    }

    private static String decirCanal(Satelites.Canal c) {
        if (c.soloEscuchar()) return switch (c.que()) { case Satelites.SSTV -> "Imágenes"; case Satelites.TIEMPO -> "Fotos del tiempo"; case Satelites.CW -> "Baliza en CW"; default -> "Voz e imágenes"; } + " · " + mhz(c.bajaDe(), 3);
        return (c.fm() ? "FM · " : "SSB y CW · ") + mhz(c.subeDe(), 3) + " → " + mhz(c.bajaDe(), 3);
    }

    /** Una alarma en el reloj del móvil: suena aunque la app esté cerrada. */
    private void alarma(Orbita.Pase p) {
        Calendar k = Calendar.getInstance();      // la del reloj va siempre en hora local
        k.setTimeInMillis(p.sale() - 5 * 60_000L);
        try {
            a.startActivity(new Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, k.get(Calendar.HOUR_OF_DAY)).putExtra(AlarmClock.EXTRA_MINUTES, k.get(Calendar.MINUTE))
                    .putExtra(AlarmClock.EXTRA_MESSAGE, "Satélite " + elegida.sat().nombre() + ": sale por el " + Orbita.hacia(p.rumboSale())));
        } catch (ActivityNotFoundException | SecurityException e) { Toast.makeText(a, "No encuentro el reloj del móvil para poner la alarma.", Toast.LENGTH_LONG).show(); }
    }

    /** Escribe solo si ha cambiado: estas pantallas se refrescan varias veces por segundo, y así gastan menos batería. */
    static void di(TextView v, String t) { if (!t.contentEquals(v.getText())) v.setText(t); }

    /** Cada poco, mientras se mira un pase: por dónde va, hacia dónde girar y las frecuencias de ese momento. */
    private final Runnable alPase = new Runnable() {
        @Override public void run() {
            ui.removeCallbacks(this);
            if (cuando == null || elegida == null) return;
            Orbita.Sitio q = sitio();
            if (q == null) return;
            long t = System.currentTimeMillis();
            Orbita.Pase p = elegida.pase();
            Orbita.Vista v = elegida.sat().orbita().desde(q, t);
            boolean ya = p.sale() <= t && t < p.pone();
            di(cuando, ya ? "Pasando ahora: quedan " + cuenta(p.pone() - t) : t < p.sale() ? "Empieza en " + cuenta(p.sale() - t) : "Ya se ha puesto");
            cuando.setTextColor(ya ? MainActivity.VERDE : CLARO);
            double r = ya && v != null ? v.rumbo() : t < p.sale() ? p.rumboSale() : p.rumboPone(), h = ya && v != null ? Math.max(0, v.altura()) : 0;
            di(rumbo, Math.round(r) % 360 + "° " + Orbita.hacia(r));
            di(altura, Math.round(h) + "°");
            double[] m = conBrujula && apuntaLista ? mira() : null;
            cielo.ahora(ya ? v : null, m);
            guiar(r, h, m, ya, t < p.sale());
            // lo que hay que poner en la emisora
            Satelites.Canal c = canal();
            boolean lejos = v == null || v.altura() < -8;      // antes de que salga, lo que habrá que poner al empezar
            Orbita.Vista w = lejos ? elegida.sat().orbita().desde(q, p.sale()) : v;
            long b = baja, u = c.subidaDe(Math.max(c.bajaDe(), Math.min(c.bajaA(), b)));
            if (w != null) {
                long e = w.seOye(b) + c.corre();
                di(escuchas, mhz(e, 4));
                di(escuchasNota, (c.que().equals(Satelites.TIEMPO) ? "Fotos del tiempo: hace falta un RTL-SDR en el PC" : c.modoBaja() + (c.nota().isEmpty() ? "" : " · " + c.nota()) + (c.corre() != 0 ? " (sonará a 700 Hz)" : ""))
                        + (c.fm() ? "\nEn un walkie: " + mhz(Math.round(e / 5000.0) * 5000, 3) : "") + " · la del satélite: " + mhz(b, 3));
                if (transmites != null && u > 0) {
                    long x = w.hayQueTransmitir(u);
                    di(transmites, mhz(x, 4));
                    di(transmitesNota, c.modoSube() + (c.fm() ? c.tono() > 0 ? " · subtono " + String.format(Locale.ROOT, "%.1f", c.tono()).replace('.', ',') + " Hz" : " · sin subtono" : c.alReves() ? " · va al revés que la bajada" : "")
                            + (c.fm() ? "\nEn un walkie: " + mhz(Math.round(x / 5000.0) * 5000, 3) : "") + " · la del satélite: " + mhz(u, 3));
                }
            }
            ui.postDelayed(this, m != null ? 150 : 1000);
        }
    };

    // ------------------------------------------------------------------ la brújula
    private void encenderBrujula() {
        sensores = (SensorManager) a.getSystemService(Context.SENSOR_SERVICE);
        Sensor s = sensores == null ? null : sensores.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (s == null && sensores != null) s = sensores.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR);
        boolean iman = sensores != null && sensores.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null;      // sin él no se sabe dónde está el norte
        conBrujula = s != null && iman && sensores.registerListener(this, s, SensorManager.SENSOR_DELAY_UI);
        Orbita.Sitio q = sitio();
        declinacion = q == null ? 0 : new GeomagneticField((float) q.lat(), (float) q.lon(), 0, System.currentTimeMillis()).getDeclination();
        brujulaTxt.setText(conBrujula ? "Apunta con el borde de arriba del móvil, como con el mando de la tele. El círculo azul es adonde apuntas." : "El norte está arriba. Este móvil no tiene brújula: guíate por los grados.");
        if (!conBrujula) guia.setVisibility(View.GONE);
    }

    @Override public void onSensorChanged(SensorEvent e) {
        float[] r = new float[9], v = e.values.length > 4 ? java.util.Arrays.copyOf(e.values, 4) : e.values;      // algunos móviles mandan más datos de la cuenta
        SensorManager.getRotationMatrixFromVector(r, v);
        float k = apuntaLista ? 0.25f : 1;      // suavizado, para que no tiemble
        for (int i = 0; i < 3; i++) apunta[i] += k * (r[1 + 3 * i] - apunta[i]);
        apuntaLista = true;
    }

    @Override public void onAccuracyChanged(Sensor s, int cuanto) { malAjustada = cuanto <= SensorManager.SENSOR_STATUS_ACCURACY_LOW; }

    /** Adónde apunta el móvil: {rumbo, altura} en grados. */
    private double[] mira() { return mira(apunta[0], apunta[1], apunta[2], declinacion); }
    static double[] mira(double este, double norte, double arriba, double declinacion) {
        return new double[]{(Math.toDegrees(Math.atan2(este, norte)) + declinacion + 720) % 360, Math.toDegrees(Math.atan2(arriba, Math.hypot(este, norte)))};
    }

    /** Cuántos grados separan dos direcciones del cielo. */
    static double separan(double r1, double h1, double r2, double h2) {
        double a1 = Math.toRadians(h1), a2 = Math.toRadians(h2), c = Math.sin(a1) * Math.sin(a2) + Math.cos(a1) * Math.cos(a2) * Math.cos(Math.toRadians(r1 - r2));
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, c))));
    }

    /** «Gira 35° a la derecha · levanta 12°»; «» = ya está ahí. */
    static String como(double r, double h, double[] m) {
        if (separan(r, h, m[0], m[1]) < 8) return "";
        double g = (r - m[0] + 540) % 360 - 180, s = h - m[1];
        String x = Math.abs(g) >= 6 ? "Gira " + Math.round(Math.abs(g)) + "° a la " + (g > 0 ? "derecha" : "izquierda") : "";
        String y = Math.abs(s) >= 5 ? (s > 0 ? "levanta " : "baja ") + Math.round(Math.abs(s)) + "°" : "";
        if (x.isEmpty()) return y.isEmpty() ? "" : y.substring(0, 1).toUpperCase(Locale.ROOT) + y.substring(1);
        return y.isEmpty() ? x : x + "\n" + y;
    }

    private void guiar(double r, double h, double[] m, boolean ya, boolean antes) {
        if (m == null) return;
        if (malAjustada) { di(guia, "Brújula sin ajustar:\nmueve el móvil haciendo un ocho"); guia.setTextColor(MainActivity.NARANJA); return; }
        if (!ya && !antes) { di(guia, "Ya se ha puesto"); guia.setTextColor(MainActivity.GRIS); return; }
        String t = como(r, h, m);
        di(guia, t.isEmpty() ? ya ? "¡Ahí lo tienes! Síguelo" : "Saldrá por ahí" : t);
        guia.setTextColor(t.isEmpty() ? MainActivity.VERDE : MainActivity.AZUL);
    }

    // ------------------------------------------------------------------ el cielo
    /** El cielo visto desde aquí, como en el PC: el borde es el horizonte y el centro, encima de la cabeza. El norte, arriba. */
    static final class CieloVista extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<Orbita.Vista> camino = new ArrayList<>();
        private final float d;
        private Orbita.Vista ahora;
        private double[] mira;

        CieloVista(Context c) { super(c); d = getResources().getDisplayMetrics().density; }

        void pon(Fila f, Orbita.Sitio q) {
            camino.clear();
            if (q != null) for (int i = 0; i <= 60; i++) { Orbita.Vista x = f.sat().orbita().desde(q, f.pase().sale() + f.pase().duraMs() * i / 60.0); if (x != null) camino.add(x); }
            invalidate();
        }
        void ahora(Orbita.Vista v, double[] m) { ahora = v; mira = m; invalidate(); }

        private float[] punto(float cx, float cy, float r, double rumbo, double altura) {
            double k = r * (90 - Math.max(0, altura)) / 90, x = Math.toRadians(rumbo);
            return new float[]{(float) (cx + k * Math.sin(x)), (float) (cy - k * Math.cos(x))};
        }
        private void linea(int color, float ancho) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(ancho * d); p.setColor(color); }

        @Override protected void onDraw(Canvas g) {
            float r = Math.min(getWidth(), getHeight()) / 2f - 24 * d, cx = getWidth() / 2f, cy = getHeight() / 2f;
            if (r < 24 * d) return;
            p.setStyle(Paint.Style.FILL);
            p.setColor(MainActivity.CAMPO);
            g.drawCircle(cx, cy, r, p);
            linea(MainActivity.BORDE, 1);
            for (int k = 1; k <= 3; k++) g.drawCircle(cx, cy, r * k / 3, p);
            g.drawLine(cx - r, cy, cx + r, cy, p);
            g.drawLine(cx, cy - r, cx, cy + r, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(MainActivity.GRIS);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(14 * d);
            p.setFakeBoldText(true);
            String[] l = {"N", "E", "S", "O"};
            for (int k = 0; k < 4; k++) { double x = Math.PI / 2 * k; g.drawText(l[k], (float) (cx + (r + 13 * d) * Math.sin(x)), (float) (cy - (r + 13 * d) * Math.cos(x)) + 5 * d, p); }
            p.setFakeBoldText(false);
            p.setTextSize(10 * d);
            p.setTextAlign(Paint.Align.LEFT);
            g.drawText("30°", cx + 3 * d, cy - r * 2 / 3 + 11 * d, p);
            g.drawText("60°", cx + 3 * d, cy - r / 3 + 11 * d, p);
            if (camino.size() > 4) {
                int azul = Color.rgb(88, 150, 230);
                Path c = new Path();
                for (int i = 0; i < camino.size(); i++) { float[] q = punto(cx, cy, r, camino.get(i).rumbo(), camino.get(i).altura()); if (i == 0) c.moveTo(q[0], q[1]); else c.lineTo(q[0], q[1]); }
                linea(azul, 2.6f);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                g.drawPath(c, p);
                Orbita.Vista u = camino.get(camino.size() - 1), v = camino.get(camino.size() - 4);
                float[] b = punto(cx, cy, r, u.rumbo(), u.altura()), e = punto(cx, cy, r, v.rumbo(), v.altura());
                double an = Math.atan2(b[1] - e[1], b[0] - e[0]);
                for (int s = -1; s <= 1; s += 2) g.drawLine(b[0], b[1], (float) (b[0] - 12 * d * Math.cos(an + s * 0.45)), (float) (b[1] - 12 * d * Math.sin(an + s * 0.45)), p);
                Orbita.Vista x = ahora != null ? ahora : camino.get(0);
                float[] q = punto(cx, cy, r, x.rumbo(), x.altura());
                p.setStyle(Paint.Style.FILL);
                p.setColor(ahora != null ? MainActivity.NARANJA : MainActivity.CAMPO);
                g.drawCircle(q[0], q[1], 8 * d, p);
                linea(ahora != null ? Color.WHITE : azul, 2);
                g.drawCircle(q[0], q[1], 8 * d, p);
            }
            if (mira != null) {      // adonde apunta el móvil
                float[] q = punto(cx, cy, r, mira[0], mira[1]);
                linea(MainActivity.AZUL, 2.5f);
                g.drawCircle(q[0], q[1], 13 * d, p);
                g.drawLine(q[0] - 18 * d, q[1], q[0] - 9 * d, q[1], p);
                g.drawLine(q[0] + 9 * d, q[1], q[0] + 18 * d, q[1], p);
                g.drawLine(q[0], q[1] - 18 * d, q[0], q[1] - 9 * d, p);
                g.drawLine(q[0], q[1] + 9 * d, q[0], q[1] + 18 * d, p);
            }
        }
    }
}
