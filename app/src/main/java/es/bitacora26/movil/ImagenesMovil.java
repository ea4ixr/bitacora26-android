package es.bitacora26.movil;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import digitales.MotorDigitales;
import sstv.Lector;

/**
 * 0.54: SSTV, las imágenes que mandan por radio la Estación Espacial, los satélites y la gente en HF y en CB, como en el PC (2.68).
 * Vale el micrófono del móvil, con un walkie al lado, o la tarjeta de sonido USB de la emisora. Escucha sola: la imagen se va viendo según llega y se guarda.
 */
final class ImagenesMovil {
    static final String[][] FREC = {{"80m", "3735000"}, {"40m", "7165000"}, {"20m", "14230000"}, {"15m", "21340000"}, {"10m", "28680000"}, {"2m", "144500000"}, {"CB", "27700000"}};
    private static final int CLARO = Color.rgb(200, 212, 230);

    // «static»: sigue recibiendo aunque Android cierre y vuelva a abrir la pantalla de la app, o con la app en segundo plano
    private static volatile MotorDigitales.Fuente fuente;
    private static volatile boolean conMicro = true;
    private static volatile double nivel = 0;
    private static volatile long sonidoMs = 0;
    private static volatile String fallo = "", quienEsUltima = "";
    private static volatile Bitmap ultima;
    private static volatile String[] sitio = {"", ""};      // de dónde viene la que se está recibiendo: satélite o banda, y los MHz
    private static volatile String satelite = "";      // si se viene de Satélites: cuál y en qué frecuencia
    private static volatile long sateliteHz = 0, sateliteHasta = 0;
    private static volatile File carpeta;
    private static volatile int cambios = 0;      // para saber que hay una guardada nueva
    private static final Lector lector = new Lector(new Lector.Oyente() {
        @Override public void empieza(String modo, boolean cabecera) { sitio = dondeEstoy(); }
        @Override public void acaba(Lector.Imagen i) { acabada(i); }
    });

    private final MainActivity a;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private static final ExecutorService hilo = Executors.newSingleThreadExecutor();
    private Lienzo lienzo;
    private TextView que, ayuda, sonido, cuantas;
    private ProgressBar barra;
    private Button acabar;
    private LinearLayout guardadas;
    private int vistos = -1, vez = 0;

    ImagenesMovil(MainActivity a, SharedPreferences prefs) { this.a = a; this.prefs = prefs; }

    // ------------------------------------------------------------------ escuchar
    static boolean escuchando() { return fuente != null; }

    private static synchronized void arrancar(Context c, FuenteAndroid.Entrada e) {
        parar();
        RadioMovil.parar();      // 0.55
        try {
            FuenteAndroid fa = FuenteAndroid.abrir(c, e.id);
            MotorDigitales.Fuente f = fa;
            conMicro = !e.usb;
            fallo = "";
            sonidoMs = System.currentTimeMillis();
            fuente = f;
            Thread t = new Thread(() -> {
                float[] b = new float[MotorDigitales.FS];
                while (fuente == f) {
                    int n = 0;
                    try { n = f.leer(b); if (n <= 0) Thread.sleep(20); } catch (InterruptedException x) { return; } catch (Exception x) { fallo = "Se ha cortado la entrada de sonido: " + x.getMessage(); }
                    if (n <= 0) continue;
                    double s = 0;
                    for (int i = 0; i < n; i++) s += b[i] * b[i];
                    nivel = s > 0 ? 10 * Math.log10(s / n) : 0;
                    if (s > 0) sonidoMs = System.currentTimeMillis();
                    try { lector.procesa(b, n); } catch (RuntimeException x) { CatMovil.registro("SSTV: " + x); }
                }
            }, "SSTV");
            t.setDaemon(true);
            t.start();
            CatMovil.registro("SSTV: escuchando (" + fa.como + ")");
        } catch (Exception x) { fallo = "No se puede escuchar: " + x.getMessage(); }
    }

    /** Deja de escuchar; si estaba llegando una imagen, se queda con lo que haya. */
    static synchronized void parar() {
        MotorDigitales.Fuente f = fuente;
        fuente = null;
        if (f != null) { f.close(); lector.parar(); }
    }

    /** Se viene de Satélites, a ver las imágenes de ese: sus fotos llevarán su nombre. */
    static void delSatelite(String nombre, long hz, long hasta) { satelite = nombre; sateliteHz = hz; sateliteHasta = hasta; }

    private static String[] dondeEstoy() {
        if (!satelite.isEmpty() && System.currentTimeMillis() < sateliteHasta) return new String[]{satelite, mhz(sateliteHz)};
        long hz = !conMicro && CatMovil.abierta() ? CatMovil.frecuencia() : 0;      // con el micro no se sabe de dónde viene
        String b = hz > 0 ? Frecuencia.banda(hz / 1e6) : null;
        return new String[]{b == null ? "" : b, hz > 0 ? mhz(hz) : ""};
    }
    private static String mhz(long hz) { return String.format(Locale.US, "%.3f", hz / 1e6); }

    private static void acabada(Lector.Imagen i) {
        if (i == null) return;
        Bitmap b = Bitmap.createBitmap(i.pixeles(), i.ancho(), i.alto(), Bitmap.Config.ARGB_8888);
        String[] s = sitio;
        boolean bien = false;
        try { guardar(b, i, s); bien = true; } catch (Exception e) { CatMovil.registro("SSTV: no se puede guardar: " + e); }
        ultima = b;
        quienEsUltima = i.modo() + (s[0].isEmpty() ? "" : " · " + s[0]) + (i.entera() ? "" : " · incompleta") + (bien ? " · guardada" : " · no se ha podido guardar");
        cambios++;
        CatMovil.registro("SSTV: " + i.modo() + ", " + i.lineas() + " de " + i.alto() + " líneas, limpia " + i.limpia() + " %");
    }

    /** «20261230-211402_UMKA-1_437.625_Robot 36.jpg», como en el PC: la fecha (UTC), de dónde venía, los MHz y el modo. */
    private static void guardar(Bitmap b, Lector.Imagen i, String[] s) throws Exception {
        File d = carpeta;
        if (d == null) throw new Exception("sin carpeta");
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        File x = new File(d, f.format(new Date(i.empieza())) + "_" + s[0].replaceAll("[^\\p{L}\\p{N} -]", "-") + "_" + s[1] + "_" + i.modo() + ".jpg");
        try (FileOutputStream o = new FileOutputStream(x)) { if (!b.compress(Bitmap.CompressFormat.JPEG, 93, o)) throw new Exception("no se ha podido hacer el JPG"); }
    }

    private static File carpeta(Context c) {
        File e = c.getExternalFilesDir(null), d = new File(e == null ? c.getFilesDir() : e, "SSTV");
        d.mkdirs();
        return d;
    }
    private static List<File> lista() {
        File[] f = carpeta == null ? null : carpeta.listFiles((d, n) -> n.endsWith(".jpg"));
        List<File> l = new ArrayList<>(f == null ? new ArrayList<>() : Arrays.asList(f));
        l.sort((x, y) -> y.getName().compareTo(x.getName()));
        return l;
    }

    // ------------------------------------------------------------------ la pantalla
    void ocultar() { ui.removeCallbacksAndMessages(null); lienzo = null; guardadas = null; vez++; }

    void pintar(LinearLayout c) {
        ocultar();
        carpeta = carpeta(a.getApplicationContext());
        boolean permiso = a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        FuenteAndroid.Entrada micro = null, usb = null;
        for (FuenteAndroid.Entrada e : FuenteAndroid.entradas(a)) { if (e.usb) { if (usb == null) usb = e; } else if (micro == null || e.nombre.startsWith("Micrófono")) micro = e; }
        if (micro == null) micro = new FuenteAndroid.Entrada(0, "Micrófono del móvil", false);
        boolean conUsb = usb != null && !"MICRO".equals(prefs.getString("sstvEntrada", ""));
        FuenteAndroid.Entrada elegida = conUsb ? usb : micro;

        boolean oyendo = escuchando();
        Button esc = a.boton(oyendo ? "PARAR" : "ESCUCHAR", oyendo ? MainActivity.TARJETA : MainActivity.VERDE, oyendo ? MainActivity.TEXTO : MainActivity.OSCURO);
        if (oyendo) esc.setBackground(a.fondo(MainActivity.TARJETA, MainActivity.BORDE, 12));
        esc.setOnClickListener(v -> {
            if (!permiso) { a.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 77); return; }
            if (escuchando()) { parar(); a.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); }
            else arrancar(a.getApplicationContext(), elegida);
            ServicioEnElAire.actualizar(a, false);      // sigue recibiendo con la app en segundo plano o la pantalla apagada
            a.mostrar("AIRE");
        });
        c.addView(esc, new LinearLayout.LayoutParams(-1, a.dp(46)) {{ topMargin = a.dp(8); }});
        if (oyendo) a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout f = new LinearLayout(a);
        FuenteAndroid.Entrada u = usb;
        Button bm = a.ficha("Micrófono del móvil", !conUsb), bu = a.ficha("Tarjeta USB", conUsb);
        bm.setOnClickListener(v -> entrada("MICRO", conUsb));
        bu.setOnClickListener(v -> { if (u == null) Toast.makeText(a, "No veo la tarjeta de sonido USB.", Toast.LENGTH_LONG).show(); else entrada("USB", !conUsb); });
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, -2, 3), p2 = new LinearLayout.LayoutParams(0, -2, 2);      // con la letra grande del móvil, que no se corte
        p1.rightMargin = a.dp(6);
        for (Button b : new Button[]{bm, bu}) b.setTextSize(13);
        f.addView(bm, p1);
        f.addView(bu, p2);
        c.addView(f, a.separado(8));

        lienzo = new Lienzo(a);
        c.addView(lienzo, new LinearLayout.LayoutParams(-1, a.dp(270)) {{ topMargin = a.dp(10); }});
        barra = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        barra.setMax(1000);
        c.addView(barra, new LinearLayout.LayoutParams(-1, a.dp(8)) {{ topMargin = a.dp(6); }});
        que = a.texto("", 15, MainActivity.TEXTO, true);
        ayuda = a.texto("", 13, MainActivity.GRIS, false);
        c.addView(que, a.separado(6));
        c.addView(ayuda, a.separado(2));
        sonido = a.texto("", 12, MainActivity.GRIS, true);
        c.addView(sonido, a.separado(4));

        LinearLayout g = new LinearLayout(a);
        Button ya = a.ficha("Empezar ya…", false);
        acabar = a.ficha("Acabar", false);
        ya.setTextSize(13);
        acabar.setTextSize(13);
        ya.setOnClickListener(v -> {
            if (!escuchando()) { Toast.makeText(a, "Pulsa antes ESCUCHAR.", Toast.LENGTH_SHORT).show(); return; }
            String[] m = Lector.modos();
            new AlertDialog.Builder(a).setTitle("Empezar a dibujar ya, en…").setItems(m, (d, w) -> { sitio = dondeEstoy(); lector.empezarYa(m[w]); }).setNegativeButton("Cancelar", null).show();
        });
        acabar.setOnClickListener(v -> lector.parar());
        LinearLayout.LayoutParams q1 = new LinearLayout.LayoutParams(0, a.dp(42), 1), q2 = new LinearLayout.LayoutParams(0, a.dp(42), 1);
        q1.rightMargin = a.dp(6);
        g.addView(ya, q1);
        g.addView(acabar, q2);
        c.addView(g, a.separado(8));

        // con la emisora por el cable, sus frecuencias; sin ella, se dice cuáles son
        long ahora = CatMovil.abierta() ? CatMovil.frecuencia() : 0;
        String[] n = new String[FREC.length];
        String esta = null;
        for (int i = 0; i < n.length; i++) { n[i] = FREC[i][0] + " · " + mhz(Long.parseLong(FREC[i][1])); if (ahora == Long.parseLong(FREC[i][1])) esta = n[i]; }
        c.addView(a.fichasDeslizantes(n, esta, x -> {
            long hz = Long.parseLong(FREC[Arrays.asList(n).indexOf(x)][1]);
            String modo = hz > 100_000_000 ? "FM" : hz < 10_000_000 ? "LSB" : "USB";
            satelite = "";
            if (!CatMovil.abierta()) { Toast.makeText(a, "Pon la emisora en " + mhz(hz) + " MHz, en " + modo + ".", Toast.LENGTH_LONG).show(); return; }
            a.irConLaEmisora(hz, modo);
        }), a.separado(10));
        c.addView(a.texto(!satelite.isEmpty() && System.currentTimeMillis() < sateliteHasta ? "Esperando a " + satelite + " en " + mhz(sateliteHz) + " MHz, en FM. Pon el walkie en esa frecuencia y el móvil a su lado, con el volumen a la mitad."
                : "La Estación Espacial las manda en 437.550 MHz (FM), algunos días. Con un walkie basta: el móvil a su lado, con el volumen a la mitad.", 12, CLARO, false), a.separado(8));

        cuantas = a.texto("", 12, MainActivity.GRIS, true);
        c.addView(cuantas, a.separado(14));
        guardadas = new LinearLayout(a);
        guardadas.setOrientation(LinearLayout.VERTICAL);
        c.addView(guardadas);
        vistos = -1;
        refresco.run();
    }

    private void entrada(String cual, boolean cambia) {
        if (!cambia) return;
        prefs.edit().putString("sstvEntrada", cual).apply();
        if (escuchando()) { parar(); ServicioEnElAire.actualizar(a, false); }
        a.mostrar("AIRE");
    }

    private final Runnable refresco = new Runnable() {
        @Override public void run() {
            if (lienzo == null) return;
            boolean r = lector.recibiendo();
            int l = lector.linea(), h = Math.max(1, lector.alto());
            barra.setProgress(r ? 1000 * Math.min(l, h) / h : 0);
            acabar.setEnabled(r);
            acabar.setAlpha(r ? 1 : 0.45f);
            if (r) {
                int limpia = lector.limpia(), c = lector.corrida();
                SatelitesMovil.di(que, "Recibiendo " + lector.modo() + ": " + 100 * Math.min(l, h) / h + " % · señal " + (l < 10 ? "…" : limpia >= 80 ? "buena" : limpia >= 45 ? "regular" : "floja"));
                que.setTextColor(MainActivity.VERDE);
                long hz = CatMovil.abierta() && !conMicro ? CatMovil.frecuencia() : 0;
                SatelitesMovil.di(ayuda, hz <= 0 || hz >= 100_000_000 || Math.abs(c) < 45 ? "" : "Estás un poco fuera de sintonía: " + (c > 0 != hz < 10_000_000 ? "sube" : "baja") + " el dial unos " + Math.round(Math.abs(c) / 10.0) * 10 + " Hz.");
                lienzo.llega(lector.pixeles(), lector.ancho(), lector.alto(), l);
            } else {
                que.setTextColor(MainActivity.TEXTO);
                boolean mudo = escuchando() && System.currentTimeMillis() - sonidoMs > 5000;
                SatelitesMovil.di(que, !escuchando() ? "Parado." : mudo ? "No llega sonido." : "Esperando una imagen…");
                SatelitesMovil.di(ayuda, !fallo.isEmpty() && !escuchando() ? fallo : !escuchando() ? "Pulsa ESCUCHAR para recibir imágenes." : mudo ? "Mira que la emisora no esté en silencio." : ultima == null ? "Cuando llegue, se irá dibujando sola. No hace falta tocar nada." : "La última: " + quienEsUltima);
                lienzo.quieta(ultima);
            }
            int n = (int) nivel;
            SatelitesMovil.di(sonido, !escuchando() ? "" : "Sonido: " + (n < 45 ? "bajo" : n > 80 ? "alto" : "bien"));
            sonido.setTextColor(n < 45 || n > 80 ? MainActivity.NARANJA : MainActivity.VERDE);
            if (vistos != cambios) { vistos = cambios; pintarGuardadas(); }
            ui.postDelayed(this, r ? 300 : 700);
        }
    };

    private void pintarGuardadas() {
        List<File> l = lista();
        cuantas.setText(l.isEmpty() ? "" : "RECIBIDAS: " + l.size() + " · toca una para verla, compartirla o borrarla");
        guardadas.removeAllViews();
        int turno = ++vez, m = Math.min(60, l.size());
        LinearLayout fila = null;
        for (int i = 0; i < m; i++) {
            if (i % 3 == 0) { fila = new LinearLayout(a); guardadas.addView(fila, a.separado(6)); }
            File f = l.get(i);
            ImageView v = new ImageView(a);
            v.setScaleType(ImageView.ScaleType.CENTER_CROP);
            v.setBackgroundColor(MainActivity.CAMPO);
            v.setContentDescription("Imagen " + f.getName());
            v.setOnClickListener(x -> ver(f));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, a.dp(84), 1);
            if (i % 3 < 2) p.rightMargin = a.dp(6);
            fila.addView(v, p);
            hilo.execute(() -> {
                if (turno != vez) return;
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 2;
                Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
                ui.post(() -> { if (turno == vez && b != null) v.setImageBitmap(b); });
            });
        }
        if (fila != null) for (int i = m % 3; i > 0 && i < 3; i++) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, a.dp(84), 1); if (i < 2) p.rightMargin = a.dp(6); fila.addView(new View(a), p); }
    }

    /** «30/12 21:14 UTC · UMKA-1 · 437.625 MHz · Robot 36», del nombre del archivo. */
    static String decir(String n) {
        String[] p = n.replaceFirst("\\.jpg$", "").split("_");
        if (p.length < 4 || !p[0].matches("\\d{8}-\\d{6}")) return n;
        String t = p[0].substring(6, 8) + "/" + p[0].substring(4, 6) + " " + p[0].substring(9, 11) + ":" + p[0].substring(11, 13) + " UTC";
        return t + (p[1].isEmpty() ? "" : " · " + p[1]) + (p[2].isEmpty() ? "" : " · " + p[2] + " MHz") + " · " + p[3];
    }

    private void ver(File f) {
        Bitmap b = BitmapFactory.decodeFile(f.getPath());
        if (b == null) { Toast.makeText(a, "No se puede abrir.", Toast.LENGTH_SHORT).show(); return; }
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(14));
        l.setBackgroundColor(MainActivity.FONDO);
        ImageView v = new ImageView(a);
        v.setImageBitmap(b);
        v.setAdjustViewBounds(true);
        l.addView(v, new LinearLayout.LayoutParams(-1, -2));
        TextView t = a.texto(decir(f.getName()), 13, CLARO, false);
        t.setGravity(Gravity.CENTER);
        l.addView(t, a.separado(8));
        AlertDialog[] d = {null};
        Button co = a.boton("Compartir", MainActivity.NARANJA, MainActivity.OSCURO), ga = a.boton("Guardar en la galería", MainActivity.TARJETA, MainActivity.TEXTO), bo = a.boton("Borrar", MainActivity.TARJETA, MainActivity.ROJO);
        co.setOnClickListener(x -> compartir(f));
        ga.setOnClickListener(x -> aLaGaleria(f));
        bo.setOnClickListener(x -> new AlertDialog.Builder(a).setTitle("¿Borrar esta imagen?").setPositiveButton("Borrar", (dd, w) -> {
            if (f.delete()) { cambios++; d[0].dismiss(); }
        }).setNegativeButton("Cancelar", null).show());
        l.addView(co, a.separado(10));
        if (Build.VERSION.SDK_INT >= 29) l.addView(ga, a.separado(8));      // en los de antes haría falta otro permiso: con Compartir también se puede
        l.addView(bo, a.separado(8));
        d[0] = new AlertDialog.Builder(a).setView(l).create();
        d[0].show();
    }

    private void compartir(File f) {
        Uri u = FileProvider.getUriForFile(a, "es.bitacora26.movil.archivos", f);
        a.startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Compartir la imagen"));
    }

    private void aLaGaleria(File f) {
        if (Build.VERSION.SDK_INT < 29) return;
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, f.getName());
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Bitácora 26");
            Uri u = a.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (u == null) throw new Exception("la galería no contesta");
            try (InputStream i = new FileInputStream(f); OutputStream o = a.getContentResolver().openOutputStream(u)) { byte[] b = new byte[16384]; for (int n; (n = i.read(b)) > 0; ) o.write(b, 0, n); }
            Toast.makeText(a, "Guardada en la galería, en «Bitácora 26».", Toast.LENGTH_LONG).show();
        } catch (Exception e) { Toast.makeText(a, "No se ha podido guardar: " + e.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    /** Donde se va viendo la imagen: la que llega o, si no llega ninguna, la última. */
    private static final class Lienzo extends View {
        private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Rect de = new Rect(), a = new Rect();
        private Bitmap suya, vista;
        private int[] linea = new int[0];
        private int hasta = 0;

        Lienzo(Context c) { super(c); setBackgroundColor(Color.rgb(10, 14, 22)); }

        void llega(int[] px, int w, int h, int l) {
            if (px == null || w <= 0 || h <= 0 || px.length < w * h) return;
            if (suya == null || suya.getWidth() != w || suya.getHeight() != h || l < hasta) { suya = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); suya.eraseColor(Color.rgb(20, 26, 38)); hasta = 0; }
            if (linea.length < w) linea = new int[w];
            for (int y = Math.max(0, hasta - 4); y < Math.min(l, h); y++) {      // solo lo nuevo (y un poco antes: algunos modos rellenan de dos en dos líneas)
                for (int x = 0; x < w; x++) linea[x] = px[y * w + x] | 0xFF000000;
                suya.setPixels(linea, 0, w, 0, y, w, 1);
            }
            hasta = Math.max(0, l);
            vista = suya;
            invalidate();
        }
        void quieta(Bitmap b) { hasta = 0; suya = null; if (vista != b) { vista = b; invalidate(); } }

        @Override protected void onDraw(Canvas c) {
            Bitmap b = vista;
            if (b == null) return;
            double k = Math.min(getWidth() / (double) b.getWidth(), getHeight() / (double) b.getHeight());
            int w = (int) (b.getWidth() * k), h = (int) (b.getHeight() * k), x = (getWidth() - w) / 2, y = (getHeight() - h) / 2;
            de.set(0, 0, b.getWidth(), b.getHeight());
            a.set(x, y, x + w, y + h);
            c.drawBitmap(b, de, a, p);
        }
    }
}
