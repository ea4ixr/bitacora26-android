package es.bitacora26.movil;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.Consumer;

/**
 * 0.55: RADIO: por internet (suena en el móvil), onda corta (quién emite ahora; con la emisora por el cable, va sola a su frecuencia) y las guardadas. Las
 * mismas listas y filtros que la ventana RADIO del PC. Lo que suena, abajo, siempre a la vista.
 */
final class RadioPantalla {
    private static final String NET = "NET", OC = "OC", MIAS = "MIAS";
    private static final int CLARO = Color.rgb(200, 212, 230), DE_UNA_VEZ = 60;
    private static final String[][] ESTILOS = {{"Todos", ""}, {"Noticias", "news"}, {"Pop", "pop"}, {"Rock", "rock"}, {"Clásica", "classical"}, {"Jazz", "jazz"}, {"Flamenco", "flamenco"}, {"Latina", "latin"}, {"Electrónica", "electronic"},
            {"Deportes", "sport"}, {"Años 80", "80s"}, {"Infantil", "kids"}};

    // «static»: siguen aunque Android rehaga la pantalla al girar el móvil
    private static List<RadioInternet.Estacion> encontradas = null;
    private static String nombreNet = "", malNet = "", buscaOc = "";
    private static boolean buscando = false;
    private static int vezNet = 0;
    private static OndaCorta.Emision puesta = null;      // la de onda corta que se ha elegido
    private static boolean enLaEmisora = false;

    private final MainActivity a;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout lista, barra;
    private TextView nota, bNombre, bQue;
    private Button bParar, bGuardar;
    private int tope = DE_UNA_VEZ;
    private final Map<String, View[]> filas = new HashMap<>();      // dirección o hercios → {fila, texto de su estado}
    private final Runnable cambia = this::alCambiar;

    RadioPantalla(MainActivity a, SharedPreferences prefs) { this.a = a; this.prefs = prefs; }

    // ------------------------------------------------------------------ entrar y salir
    void pintar(LinearLayout c, FrameLayout marco) {
        parar();
        try { OndaCorta.cargar(a.getAssets().open("radio_codigos.txt")); } catch (Exception e) { RegistroMovil.info("Radio: " + e); }
        OndaCorta.carpeta = new File(a.getFilesDir(), "radio");
        RadioMovil.alCambiar.addIfAbsent(cambia);
        String cual = prefs.getString("radioPestana", NET);
        LinearLayout f = new LinearLayout(a);
        f.setBaselineAligned(false);
        String[][] p = {{NET, "Por internet"}, {OC, "Onda corta"}, {MIAS, "Guardadas"}};
        for (int i = 0; i < p.length; i++) {
            Button b = a.ficha(p[i][1], cual.equals(p[i][0]));
            b.setTextSize(13);
            b.setPadding(a.dp(4), 0, a.dp(4), 0);
            String q = p[i][0];
            b.setOnClickListener(v -> { prefs.edit().putString("radioPestana", q).apply(); a.irArriba(); a.mostrar("AIRE"); });
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) l.leftMargin = a.dp(6);
            f.addView(b, l);
        }
        c.addView(f, a.separado(8));
        nota = a.texto("", 13, CLARO, false);
        lista = new LinearLayout(a);
        lista.setOrientation(LinearLayout.VERTICAL);
        if (cual.equals(OC)) ondaCorta(c); else if (cual.equals(MIAS)) guardadas(c); else porInternet(c);
        View hueco = new View(a);      // para que la barra de abajo no tape la última
        c.addView(hueco, new LinearLayout.LayoutParams(-1, a.dp(92)));
        laBarra(marco);
        alCambiar();
    }
    /** Se va a otra pantalla: la radio sigue sonando. */
    void parar() {
        RadioMovil.alCambiar.remove(cambia);
        ui.removeCallbacksAndMessages(null);
        lista = null;
        barra = null;
        filas.clear();
        tope = DE_UNA_VEZ;
    }
    static void cerrarTeclado(View v) {
        ((InputMethodManager) v.getContext().getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
        v.clearFocus();
    }

    // ------------------------------------------------------------------ piezas
    private EditText campo(String pista, String t) {
        EditText e = a.campo(pista, false, 15);
        e.setFilters(new InputFilter[0]);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setText(t);
        e.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        return e;
    }
    private Button desplegable(String t) { Button b = a.ficha(t + " ▾", false); b.setTextSize(13); b.setSingleLine(true); b.setEllipsize(TextUtils.TruncateAt.END); return b; }
    private void dos(LinearLayout c, View x, View y) {
        LinearLayout f = new LinearLayout(a);
        f.setBaselineAligned(false);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1), q = new LinearLayout.LayoutParams(0, -2, 1);
        q.leftMargin = a.dp(6);
        f.addView(x, p);
        f.addView(y, q);
        c.addView(f, a.separado(6));
    }
    private void elegir(String titulo, List<String> l, String era, Consumer<Integer> hacer) {
        new AlertDialog.Builder(a).setTitle(titulo).setSingleChoiceItems(l.toArray(new String[0]), l.indexOf(era), (d, k) -> { d.dismiss(); hacer.accept(k); }).setNegativeButton("Cancelar", null).show();
    }
    /** Una emisora de la lista. */
    private void fila(String clave, String izquierda, String nombre, String que, String iso, Runnable tocar, Runnable quitar) {
        LinearLayout f = new LinearLayout(a);
        f.setBaselineAligned(false);
        f.setGravity(Gravity.CENTER_VERTICAL);
        f.setPadding(a.dp(12), a.dp(9), a.dp(12), a.dp(9));
        f.setMinimumHeight(a.dp(54));
        if (!izquierda.isEmpty()) { TextView k = a.texto(izquierda, 16, MainActivity.NARANJA, true); k.setMinWidth(a.dp(76)); f.addView(k); }
        else if (!iso.isEmpty()) {
            Bitmap b = Paises.bandera(a, iso);
            if (b != null) { ImageView i = new ImageView(a); i.setImageBitmap(b); LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(a.dp(26), a.dp(18)); p.rightMargin = a.dp(10); f.addView(i, p); }
        }
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        t.addView(a.texto(nombre, 15, MainActivity.TEXTO, true));
        if (!que.isEmpty()) t.addView(a.texto(que, 12, MainActivity.GRIS, false));
        TextView e = a.texto("", 12, MainActivity.VERDE, true);
        e.setVisibility(View.GONE);
        t.addView(e);
        f.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (quitar != null) {
            Button x = a.ficha("✕", false);
            x.setContentDescription("Quitar " + nombre);
            x.setOnClickListener(v -> quitar.run());
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.leftMargin = a.dp(8);
            f.addView(x, p);
        }
        f.setOnClickListener(v -> tocar.run());
        lista.addView(f, a.separado(6));
        filas.put(clave, new View[]{f, e});
        pintarFila(clave);
    }
    private void pintarFila(String clave) {
        View[] v = filas.get(clave);
        if (v == null) return;
        boolean esta = RadioMovil.activa() ? clave.equals(NET + RadioMovil.url()) : puesta != null && clave.equals(OC + hz(puesta));
        v[0].setBackground(a.fondo(esta ? Color.rgb(19, 45, 40) : MainActivity.TARJETA, esta ? MainActivity.VERDE : MainActivity.BORDE, 10));
        TextView e = (TextView) v[1];
        e.setVisibility(esta ? View.VISIBLE : View.GONE);
        if (esta) SatelitesMovil.di(e, !RadioMovil.activa() ? enLaEmisora ? "EN LA EMISORA" : "ELEGIDA" : RadioMovil.estado().isEmpty() ? "SONANDO" : RadioMovil.estado());
    }
    private void masDe(int hay) {
        if (hay <= tope) return;
        Button b = a.ficha("Ver más (" + (hay - tope) + ")", false);
        b.setOnClickListener(v -> { tope += DE_UNA_VEZ; llenar(); });
        lista.addView(b, a.separado(8));
    }
    private static String cuantas(int n) { return n + (n == 1 ? " emisora" : " emisoras"); }
    /** Lo de la pestaña que se está viendo. */
    private void llenar() {
        if (lista == null) return;
        String cual = prefs.getString("radioPestana", NET);
        if (cual.equals(OC)) llenarOc(); else if (cual.equals(MIAS)) llenarMias(); else llenarNet();
    }

    // ------------------------------------------------------------------ por internet
    private String pais() { return prefs.getString("radioPais", "ES"); }
    private String estilo() { return prefs.getString("radioEstilo", ""); }
    private void porInternet(LinearLayout c) {
        LinearLayout f = new LinearLayout(a);
        f.setBaselineAligned(false);
        EditText n = campo("Nombre de la emisora", nombreNet);
        Button b = a.boton("Buscar", MainActivity.NARANJA, MainActivity.OSCURO);
        b.setTextSize(14);
        b.setMinHeight(a.dp(44));
        b.setPadding(a.dp(14), 0, a.dp(14), 0);
        Runnable ya = () -> { nombreNet = n.getText().toString().trim(); cerrarTeclado(n); buscar(); };
        n.setOnEditorActionListener((v, que, e) -> { ya.run(); return true; });
        b.setOnClickListener(v -> ya.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -1);
        p.leftMargin = a.dp(6);
        f.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
        f.addView(b, p);
        c.addView(f, a.separado(8));
        Button d = desplegable("País: " + (pais().isEmpty() ? "todos" : OndaCorta.pais(pais())));
        d.setOnClickListener(v -> {
            List<String[]> l = new ArrayList<>();
            l.add(new String[]{"", "Todos los países"});
            List<String[]> todos = OndaCorta.paises();
            for (String i : new String[]{"ES", "PT", "FR", "GB", "IT", "DE", "US", "AR", "MX", "CO", "CL", "CU", "VE", "MA"}) for (String[] x : todos) if (x[0].equals(i)) l.add(x);
            for (String[] x : todos) { boolean esta = false; for (String[] y : l) esta |= y[0].equals(x[0]); if (!esta) l.add(x); }
            List<String> n2 = new ArrayList<>();
            for (String[] x : l) n2.add(x[1]);
            elegir("De qué país", n2, pais().isEmpty() ? "Todos los países" : OndaCorta.pais(pais()), k -> { nombreNet = n.getText().toString().trim(); prefs.edit().putString("radioPais", l.get(k)[0]).apply(); buscar(); a.mostrar("AIRE"); });
        });
        c.addView(d, a.separado(6));
        String[] e = new String[ESTILOS.length];
        String era = "Todos";
        for (int i = 0; i < e.length; i++) { e[i] = ESTILOS[i][0]; if (ESTILOS[i][1].equals(estilo())) era = e[i]; }
        c.addView(a.fichasDeslizantes(e, era, x -> { nombreNet = n.getText().toString().trim(); for (String[] y : ESTILOS) if (y[0].equals(x)) prefs.edit().putString("radioEstilo", y[1]).apply(); buscar(); a.mostrar("AIRE"); }), a.separado(6));
        c.addView(nota, a.separado(8));
        c.addView(lista);
        c.addView(a.texto("Emisoras: radio-browser.info, el directorio que hacen los propios oyentes. Suena por el móvil, nunca por la tarjeta USB de la emisora.", 11, MainActivity.GRIS, false), a.separado(12));
        if (encontradas == null && !buscando) buscar(); else llenar();
    }
    private void buscar() {
        int vez = ++vezNet;
        String n = nombreNet, i = pais(), e = estilo();
        buscando = true;
        malNet = "";
        tope = DE_UNA_VEZ;
        llenar();
        Thread t = new Thread(() -> {
            List<RadioInternet.Estacion> l = null;
            String mal = "";
            try { l = RadioInternet.buscar(n, i, e); } catch (Exception x) { mal = OndaCorta.porque(x); }
            List<RadioInternet.Estacion> r = l;
            String m = mal;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (vez != vezNet) return;
                buscando = false;
                malNet = m;
                if (r != null) encontradas = r;
                MainActivity x = MainActivity.actual;
                if (x != null) x.radioLlenar();
            });
        }, "RadioBuscar");
        t.setDaemon(true);
        t.start();
    }
    private void llenarNet() {
        lista.removeAllViews();
        filas.clear();
        List<RadioInternet.Estacion> l = encontradas == null || buscando || !malNet.isEmpty() ? Collections.emptyList() : encontradas;
        nota.setTextColor(malNet.isEmpty() ? CLARO : MainActivity.NARANJA);
        nota.setText(buscando ? "Buscando…" : !malNet.isEmpty() ? "No se ha podido buscar (" + malNet + "). Pulsa Buscar para probar otra vez." : l.isEmpty() ? "No hay ninguna con eso." : cuantas(l.size()) + (l.size() >= 400 ? " (las más oídas)" : "") + " · toca una para oírla");
        for (RadioInternet.Estacion e : l.subList(0, Math.min(tope, l.size()))) {
            StringJoiner q = new StringJoiner(" · ");
            if (!e.calidad().isEmpty()) q.add(e.calidad());
            if (!e.estilo().isEmpty()) q.add(e.estilo());
            if (pais().isEmpty() && !e.iso().isEmpty()) q.add(OndaCorta.pais(e.iso()));
            fila(NET + e.url(), "", e.nombre(), q.toString(), e.iso(), () -> oir(e.url(), e.nombre(), e.iso()), null);
        }
        masDe(l.size());
    }
    private void oir(String u, String n, String i) {
        if (RadioMovil.activa() && RadioMovil.url().equals(u)) { RadioMovil.parar(); return; }
        String no = a.ocupadoConDigitales();
        if (!no.isEmpty()) { Toast.makeText(a, no, Toast.LENGTH_LONG).show(); return; }
        puesta = null;
        ServicioRadio.pedirAviso(a);
        RadioMovil.tocar(a, u, n, i);
    }

    // ------------------------------------------------------------------ onda corta
    private boolean ahora() { return prefs.getBoolean("ocAhora", true); }
    private boolean cerca() { return prefs.getBoolean("ocCerca", true); }
    private String idioma() { return prefs.getString("ocIdioma", ""); }
    private OndaCorta.Banda banda() { String b = prefs.getString("ocBanda", ""); for (OndaCorta.Banda x : OndaCorta.BANDAS) if (x.nombre().equals(b)) return x; return null; }
    private static long hz(OndaCorta.Emision e) { return Math.round(e.khz() * 1000); }
    private void ondaCorta(LinearLayout c) {
        EditText b = campo("Nombre, país o frecuencia", buscaOc);
        b.setImeOptions(EditorInfo.IME_ACTION_DONE);
        Runnable filtra = this::llenar;
        b.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int i, int n, int m) { }
            @Override public void onTextChanged(CharSequence s, int i, int n, int m) { }
            @Override public void afterTextChanged(Editable s) { buscaOc = s.toString().trim(); tope = DE_UNA_VEZ; ui.removeCallbacks(filtra); ui.postDelayed(filtra, 400); }
        });
        c.addView(b, a.separado(8));
        Button i = desplegable(idioma().isEmpty() ? "Idioma: todos" : idioma()), d = desplegable(banda() == null ? "Banda: todas" : banda().nombre());
        i.setOnClickListener(v -> {
            List<String> l = new ArrayList<>();
            l.add("Todos los idiomas");
            l.addAll(OndaCorta.idiomas());
            elegir("En qué idioma", l, idioma().isEmpty() ? l.get(0) : idioma(), k -> { prefs.edit().putString("ocIdioma", k == 0 ? "" : l.get(k)).apply(); a.mostrar("AIRE"); });
        });
        d.setOnClickListener(v -> {
            List<String> l = new ArrayList<>();
            l.add("Todas las bandas");
            for (OndaCorta.Banda x : OndaCorta.BANDAS) l.add(x.nombre());
            elegir("En qué banda", l, banda() == null ? l.get(0) : banda().nombre(), k -> { prefs.edit().putString("ocBanda", k == 0 ? "" : l.get(k)).apply(); a.mostrar("AIRE"); });
        });
        dos(c, i, d);
        Button x = a.ficha(ahora() ? "Emiten ahora ●" : "Emiten ahora", ahora()), y = a.ficha(cerca() ? "Hacia aquí ●" : "Hacia aquí", cerca());
        x.setTextSize(13);
        y.setTextSize(13);
        x.setOnClickListener(v -> { prefs.edit().putBoolean("ocAhora", !ahora()).apply(); a.mostrar("AIRE"); });
        y.setOnClickListener(v -> { prefs.edit().putBoolean("ocCerca", !cerca()).apply(); a.mostrar("AIRE"); });
        dos(c, x, y);
        c.addView(nota, a.separado(8));
        c.addView(lista);
        c.addView(a.texto("«Hacia aquí»: las que apuntan su antena hacia Europa y alrededores, que son las que mejor se oyen.\nHoras en " + (prefs.getBoolean("verLocal", false) ? "hora local" : "UTC") + ". Lista: EiBi, de Eike Bierwirth (eibispace.de).", 11, MainActivity.GRIS, false), a.separado(12));
        llenar();
        OndaCorta.ponerAlDia(false, () -> ui.post(this::llenar));
        ui.postDelayed(new Runnable() { @Override public void run() { if (lista == null) return; llenar(); ui.postDelayed(this, 60_000); } }, 60_000);      // cada minuto empiezan y acaban
    }
    private String ocDe = "";      // lo que hay pintado: si no cambia, no se vuelve a hacer
    private void llenarOc() {
        long ya = System.currentTimeMillis();
        List<OndaCorta.Emision> l = OndaCorta.filtrar(ya, ahora(), cerca(), idioma(), banda(), buscaOc);
        String e = OndaCorta.estado();
        nota.setTextColor(e.startsWith("No se") ? MainActivity.NARANJA : CLARO);
        nota.setText(!e.isEmpty() ? e : OndaCorta.lista().isEmpty() ? "Leyendo la lista…" : l.isEmpty() ? "Ninguna con esos filtros." : cuantas(l.size()) + " · lista del " + new SimpleDateFormat("dd/MM/yyyy", Locale.ROOT).format(new Date(OndaCorta.deCuando())));
        String de = tope + "|" + l.hashCode() + "|" + l.size();
        if (de.equals(ocDe) && lista.getChildCount() > 0) return;
        ocDe = de;
        lista.removeAllViews();
        filas.clear();
        boolean local = prefs.getBoolean("verLocal", false);
        for (OndaCorta.Emision x : l.subList(0, Math.min(tope, l.size()))) {
            StringJoiner q = new StringJoiner(" · ");
            if (!x.enQue().isEmpty()) q.add(x.enQue());
            if (!x.pais().isEmpty()) q.add(x.pais());
            q.add(OndaCorta.horario(x, local, ya) + (OndaCorta.emite(x, ya) == OndaCorta.A_RATOS ? " (a ratos)" : ""));
            fila(OC + hz(x), OndaCorta.khz(x.khz()), x.nombre(), q.toString(), "", () -> poner(x), null);
        }
        masDe(l.size());
    }
    /** Con la emisora por el cable, va sola; sin ella, se dice dónde hay que poner el receptor. */
    private void poner(OndaCorta.Emision e) {
        String no = a.ocupadoConDigitales();
        if (CatMovil.abierta() && !no.isEmpty()) { Toast.makeText(a, no, Toast.LENGTH_LONG).show(); return; }      // no se le quita la emisora al FT8
        RadioMovil.parar();
        puesta = e;
        enLaEmisora = CatMovil.abierta();
        if (enLaEmisora) a.aLaFrecuencia(hz(e), "AM");
        else Toast.makeText(a, "Pon tu receptor en " + OndaCorta.khz(e.khz()) + " kHz, en AM.", Toast.LENGTH_LONG).show();
        alCambiar();
    }

    // ------------------------------------------------------------------ las guardadas
    private List<RadioInternet.Mia> mias() { return RadioInternet.mias(prefs.getString("radioMias", "")); }
    private void mias(List<RadioInternet.Mia> l) { prefs.edit().putString("radioMias", RadioInternet.mias(l)).apply(); }
    private void guardadas(LinearLayout c) {
        c.addView(nota, a.separado(10));
        c.addView(lista);
        llenar();
    }
    private void llenarMias() {
        lista.removeAllViews();
        filas.clear();
        List<RadioInternet.Mia> l = mias();
        nota.setTextColor(CLARO);
        nota.setText(l.isEmpty() ? "Aún no hay ninguna. Toca una emisora y pulsa la estrella de abajo para guardarla aquí." : cuantas(l.size()) + " · toca una para oírla");
        for (RadioInternet.Mia m : l) {
            Runnable quitar = () -> new AlertDialog.Builder(a).setTitle("Quitar " + m.nombre()).setMessage("Se quita de las guardadas.").setPositiveButton("Quitar", (d, w) -> { List<RadioInternet.Mia> x = mias(); x.removeIf(y -> y.misma(m)); mias(x); llenar(); alCambiar(); }).setNegativeButton("Cancelar", null).show();
            boolean oc = m.tipo().equals(OC);
            fila(m.tipo() + m.donde(), oc ? OndaCorta.khz(m.hz() / 1000.0) : "", m.nombre(), oc ? "Onda corta y media, en kHz" : m.iso().isEmpty() ? "Por internet" : "Por internet · " + OndaCorta.pais(m.iso()), m.iso(),
                    () -> { if (!oc) oir(m.donde(), m.nombre(), m.iso()); else poner(new OndaCorta.Emision(m.hz() / 1000.0, 0, 1440, "", "", m.nombre(), "", "", 1, OndaCorta.NUNCA, OndaCorta.NUNCA)); }, quitar);
        }
    }

    // ------------------------------------------------------------------ lo que suena, abajo
    private void laBarra(FrameLayout marco) {
        barra = new LinearLayout(a);
        barra.setGravity(Gravity.CENTER_VERTICAL);
        barra.setPadding(a.dp(12), a.dp(8), a.dp(8), a.dp(8));
        barra.setBackground(a.fondo(Color.rgb(20, 40, 52), MainActivity.VERDE, 12));
        barra.setClickable(true);      // que no pasen los toques a la lista de debajo
        LinearLayout t = new LinearLayout(a);
        t.setOrientation(LinearLayout.VERTICAL);
        bNombre = a.texto("", 15, MainActivity.TEXTO, true);
        bQue = a.texto("", 12, CLARO, false);
        for (TextView v : new TextView[]{bNombre, bQue}) { v.setMaxLines(v == bQue ? 2 : 1); v.setEllipsize(TextUtils.TruncateAt.END); t.addView(v); }
        barra.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        bGuardar = a.ficha("☆", false);
        bGuardar.setTextSize(20);
        bGuardar.setOnClickListener(v -> guardar());
        bParar = a.ficha("PARAR", false);
        bParar.setTextSize(13);
        bParar.setOnClickListener(v -> { if (RadioMovil.activa()) RadioMovil.parar(); else if (puesta != null) { puesta = null; alCambiar(); } else if (!RadioMovil.url().isEmpty()) oir(RadioMovil.url(), RadioMovil.nombre(), RadioMovil.iso()); });
        for (Button b : new Button[]{bGuardar, bParar}) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.leftMargin = a.dp(6); barra.addView(b, p); }
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        p.setMargins(a.dp(10), 0, a.dp(10), a.dp(8));
        marco.addView(barra, p);
    }
    private RadioInternet.Mia esta() {
        if (!RadioMovil.activa() && puesta != null) return new RadioInternet.Mia(OC, String.valueOf(hz(puesta)), puesta.nombre(), puesta.iso());
        return RadioMovil.url().isEmpty() ? null : new RadioInternet.Mia(NET, RadioMovil.url(), RadioMovil.nombre(), RadioMovil.iso());
    }
    private boolean guardada(RadioInternet.Mia m) { for (RadioInternet.Mia x : mias()) if (x.misma(m)) return true; return false; }
    private void guardar() {
        RadioInternet.Mia m = esta();
        if (m == null) return;
        List<RadioInternet.Mia> l = mias();
        if (guardada(m)) { l.removeIf(x -> x.misma(m)); Toast.makeText(a, "Quitada de las guardadas.", Toast.LENGTH_SHORT).show(); } else { l.add(m); Toast.makeText(a, "Guardada: " + m.nombre(), Toast.LENGTH_SHORT).show(); }
        mias(l);
        if (MIAS.equals(prefs.getString("radioPestana", NET))) llenar();
        alCambiar();
    }
    private void alCambiar() {
        if (barra == null) return;
        RadioInternet.Mia m = esta();
        barra.setVisibility(m == null ? View.GONE : View.VISIBLE);
        for (String k : new ArrayList<>(filas.keySet())) pintarFila(k);
        if (m == null) return;
        boolean oc = m.tipo().equals(OC), mal = !oc && !RadioMovil.activa() && !RadioMovil.fallo().isEmpty();
        SatelitesMovil.di(bNombre, oc ? OndaCorta.khz(m.hz() / 1000.0) + " kHz · " + m.nombre() : m.nombre());
        SatelitesMovil.di(bQue, oc ? enLaEmisora ? "En la emisora, en AM" : "Pon tu receptor en esa frecuencia, en AM" : mal ? RadioMovil.fallo() : !RadioMovil.activa() ? "Parada" : !RadioMovil.estado().isEmpty() ? RadioMovil.estado() : RadioMovil.suena().isEmpty() ? "Sonando" : RadioMovil.suena());
        bQue.setTextColor(mal ? MainActivity.NARANJA : CLARO);
        boolean g = guardada(m);
        SatelitesMovil.di(bGuardar, g ? "★" : "☆");
        bGuardar.setTextColor(g ? MainActivity.NARANJA : MainActivity.TEXTO);
        bGuardar.setContentDescription(g ? "Quitar de las guardadas" : "Guardar esta emisora");
        SatelitesMovil.di(bParar, oc ? "✕" : RadioMovil.activa() ? "PARAR" : "OÍR");
    }
    /** Ha llegado lo que se buscaba. */
    void llega() { llenar(); }
}
