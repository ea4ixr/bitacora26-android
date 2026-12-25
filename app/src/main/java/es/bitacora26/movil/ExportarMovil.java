package es.bitacora26.movil;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 0.50 (Javier, 25-dic-2026): «Exportar contactos» a pantalla completa. Se eligen los días y se marcan los contactos, con las mismas
 * reglas que la ventana del PC (2.49). Las reglas están en SeleccionExportar; aquí solo se dibujan.
 * El archivo ADI lo hace y lo comparte MainActivity.compartirAdi, igual que antes: siempre en UTC y con el operador de cada contacto.
 */
final class ExportarMovil {

    /** Qué se exporta (todo el LOG o una actividad) y cómo se llama el archivo. */
    static final class Que {
        final String rotulo, archivo, asunto, ventana;
        final boolean conHora, conCuantos;      // en el nombre, la hora de ahora (si van todos); en el asunto, cuántos van

        Que(String rotulo, String archivo, String asunto, String ventana, boolean conHora, boolean conCuantos) {
            this.rotulo = rotulo;
            this.archivo = archivo;
            this.asunto = asunto;
            this.ventana = ventana;
            this.conHora = conHora;
            this.conCuantos = conCuantos;
        }
    }

    /** Lo que se conserva al girar el móvil. */
    static final class Estado {
        final Que que;
        final SeleccionExportar<Db.Qso> sel;
        String buscado = "";
        int primera, arriba;
        Estado(Que que, SeleccionExportar<Db.Qso> sel) { this.que = que; this.sel = sel; }
    }

    private static final int CASILLA = 26;

    private final MainActivity m;
    private final Estado e;
    private final SeleccionExportar<Db.Qso> sel;
    private final Dialog d;
    private final ListView lista;
    private final Lineas lineas = new Lineas();
    private final EditText buscar;
    private final TextView borrar, cuenta, nota, nada;
    private final Button bDias, bBandas, bOperador, bDesde, bHasta, bSoloEstos, bExportar;
    private final LinearLayout elegir, entre, buscando;

    ExportarMovil(MainActivity m, Estado e) {
        this.m = m;
        this.e = e;
        this.sel = e.sel;

        LinearLayout todo = new LinearLayout(m);
        todo.setOrientation(LinearLayout.VERTICAL);
        todo.setBackgroundColor(MainActivity.FONDO);
        todo.setFocusableInTouchMode(true);      // así el teclado no sale solo al abrir

        // Arriba: volver, qué se exporta y buscar
        LinearLayout cab = fila();
        cab.setPadding(m.dp(4), m.dp(6), m.dp(16), m.dp(2));
        TextView volver = m.texto("‹", 32, MainActivity.NARANJA, true);
        volver.setGravity(Gravity.CENTER);
        volver.setContentDescription("Volver");
        volver.setOnClickListener(v -> cerrar());
        cab.addView(volver, new LinearLayout.LayoutParams(m.dp(48), m.dp(48)));
        LinearLayout tit = new LinearLayout(m);
        tit.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = m.texto("Exportar contactos", 20, MainActivity.NARANJA, true), t2 = m.texto(e.que.rotulo, 14, MainActivity.GRIS, false);
        unaLinea(t1);
        unaLinea(t2);
        tit.addView(t1);
        tit.addView(t2);
        cab.addView(tit, new LinearLayout.LayoutParams(0, -2, 1));
        todo.addView(cab);

        FrameLayout fb = new FrameLayout(m);
        buscar = m.campo("Buscar (indicativo, nombre…)", false, 16);
        buscar.setText(e.buscado);
        buscar.setPadding(m.dp(12), m.dp(10), m.dp(48), m.dp(10));
        fb.addView(buscar, new FrameLayout.LayoutParams(-1, -2));
        borrar = m.texto("✕", 18, MainActivity.GRIS, true);
        borrar.setGravity(Gravity.CENTER);
        borrar.setContentDescription("Borrar lo que se busca");
        borrar.setOnClickListener(v -> buscar.setText(""));
        fb.addView(borrar, new FrameLayout.LayoutParams(m.dp(48), -1, Gravity.END));
        LinearLayout.LayoutParams pb = new LinearLayout.LayoutParams(-1, -2);
        pb.setMargins(m.dp(16), m.dp(4), m.dp(16), m.dp(8));
        todo.addView(fb, pb);

        // En medio, la lista. Lo de elegir días, bandas y operador va encima de los contactos y se desliza con ellos
        elegir = new LinearLayout(m);
        elegir.setOrientation(LinearLayout.VERTICAL);
        elegir.setPadding(m.dp(16), 0, m.dp(16), m.dp(8));
        bDias = boton();
        bDias.setOnClickListener(v -> elegirDias());
        elegir.addView(bDias, m.separado(0));
        entre = fila();
        bDesde = boton();
        bHasta = boton();
        bDesde.setOnClickListener(v -> elegirFecha(true));
        bHasta.setOnClickListener(v -> elegirFecha(false));
        for (Button b : new Button[]{bDesde, bHasta}) { b.setGravity(Gravity.CENTER); b.setPadding(m.dp(4), 0, m.dp(4), 0); }   // que la fecha quepa entera con letra grande
        entre.addView(m.texto("Del ", 15, MainActivity.TEXTO, false));
        entre.addView(bDesde, new LinearLayout.LayoutParams(0, -2, 1));
        entre.addView(m.texto(" al ", 15, MainActivity.TEXTO, false));
        entre.addView(bHasta, new LinearLayout.LayoutParams(0, -2, 1));
        elegir.addView(entre, m.separado(8));
        // Las bandas y el operador, uno al lado del otro; en un móvil estrecho o con la letra grande, uno debajo del otro (no cabían)
        android.util.DisplayMetrics dm = m.getResources().getDisplayMetrics();
        boolean estrecho = dm.widthPixels / dm.scaledDensity < 380;
        LinearLayout dos = fila();
        if (estrecho) dos.setOrientation(LinearLayout.VERTICAL);
        bBandas = boton();
        bBandas.setOnClickListener(v -> elegirBandas());
        dos.addView(bBandas, estrecho ? m.separado(0) : new LinearLayout.LayoutParams(0, -2, 1));
        bOperador = boton();
        if (sel.operadores().size() > 1) {      // con un solo operador no hay nada que elegir
            bOperador.setOnClickListener(v -> elegirOperador());
            LinearLayout.LayoutParams po = estrecho ? m.separado(8) : new LinearLayout.LayoutParams(0, -2, 1);
            if (!estrecho) po.leftMargin = m.dp(8);
            dos.addView(bOperador, po);
        }
        elegir.addView(dos, m.separado(8));

        LinearLayout marcas = fila();
        cuenta = m.texto("", 15, MainActivity.TEXTO, true);
        marcas.addView(cuenta, new LinearLayout.LayoutParams(0, -2, 1));
        marcas.addView(enlace("Todos", "Marcar todos los que se ven", () -> { sel.marcarLosQueSeVen(true); pintar(); }));
        marcas.addView(enlace("Ninguno", "Quitar la marca a todos los que se ven", () -> { sel.marcarLosQueSeVen(false); pintar(); }));
        elegir.addView(marcas, m.separado(6));
        nota = m.texto(sel.local() ? "Días y horas en hora local. En el archivo van siempre en UTC." : "Días y horas en UTC.", 13, MainActivity.GRIS, false);
        elegir.addView(nota);
        buscando = new LinearLayout(m);
        buscando.setOrientation(LinearLayout.VERTICAL);
        buscando.addView(m.texto("Buscar solo cambia lo que ves: las marcas se quedan como estaban.", 13, MainActivity.GRIS, false));
        bSoloEstos = boton();
        bSoloEstos.setText("Marcar solo los que ves");
        bSoloEstos.setGravity(Gravity.CENTER);
        bSoloEstos.setOnClickListener(v -> { sel.soloLosQueSeVen(); pintar(); });
        buscando.addView(bSoloEstos, m.separado(6));
        elegir.addView(buscando, m.separado(4));
        nada = m.texto("", 16, MainActivity.GRIS, false);
        nada.setGravity(Gravity.CENTER);
        nada.setPadding(0, m.dp(28), 0, m.dp(28));
        elegir.addView(nada);

        lista = new ListView(m);
        lista.setDivider(null);
        lista.setDividerHeight(0);
        lista.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        lista.addHeaderView(elegir, null, false);
        lista.setAdapter(lineas);
        lista.setOnItemClickListener((p, v, n, id) -> {
            Object o = p.getItemAtPosition(n);
            if (o instanceof SeleccionExportar.Dia) sel.tocarDia(dia(o));
            else if (o instanceof SeleccionExportar.Contacto) contacto(o).va = !contacto(o).va;
            else return;
            pintar();
        });
        todo.addView(lista, new LinearLayout.LayoutParams(-1, 0, 1));

        // Abajo, siempre a la vista
        bExportar = m.boton("", MainActivity.NARANJA, MainActivity.OSCURO);
        bExportar.setOnClickListener(v -> exportar());
        LinearLayout.LayoutParams px = new LinearLayout.LayoutParams(-1, -2);
        px.setMargins(m.dp(16), m.dp(8), m.dp(16), m.dp(10));
        todo.addView(bExportar, px);

        buscar.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) { Estado est = ExportarMovil.this.e; est.buscado = s.toString(); sel.buscar(est.buscado); pintar(); verLoBuscado(); }
        });
        sel.buscar(e.buscado);

        d = new Dialog(m, R.style.Tema);
        d.setContentView(todo);
        d.setOnDismissListener(x -> m.exportacionCerrada(this));
        d.getWindow().setLayout(-1, -1);
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        pintar();
        d.show();
        todo.requestFocus();
        lista.setSelectionFromTop(e.primera, e.arriba);
    }

    /** Lo que hay marcado, para seguir igual después de girar el móvil. */
    Estado estado() {
        e.primera = lista.getFirstVisiblePosition();
        e.arriba = lista.getChildCount() == 0 ? 0 : lista.getChildAt(0).getTop();
        return e;
    }

    void cerrar() { try { d.dismiss(); } catch (Exception ignored) { } }

    /** Al buscar, con el teclado delante queda poco sitio: se baja hasta lo encontrado. Al borrarlo, se vuelve arriba. */
    private void verLoBuscado() {
        lista.post(() -> {
            if (!sel.buscando()) lista.setSelectionFromTop(0, 0);
            else if (lineas.filas.isEmpty()) lista.setSelectionFromTop(0, Math.min(0, lista.getHeight() - elegir.getHeight()));
            else lista.setSelectionFromTop(1, Math.min(buscando.getHeight() + m.dp(10), lista.getHeight() / 2));
        });
    }

    // ------------------------------------------------------------------ elegir

    private void elegirDias() {
        new AlertDialog.Builder(m).setTitle("Los días")
                .setSingleChoiceItems(SeleccionExportar.CUALES, sel.periodo(), (x, n) -> {
                    x.dismiss();
                    sel.elegir(n, System.currentTimeMillis());
                    pintar();
                    lista.setSelectionFromTop(0, 0);
                }).setNegativeButton("Cancelar", null).show();
    }

    private void elegirFecha(boolean laPrimera) {
        int a = sel.desde(), b = sel.hasta();
        int[] v = SeleccionExportar.amd(laPrimera ? a : b);
        new DatePickerDialog(m, (x, anio, mes, dia) -> {
            int n = SeleccionExportar.dia(anio, mes + 1, dia);
            // Si la primera queda después de la última, la que se acaba de poner manda: es un solo día
            sel.entre(laPrimera ? n : Math.min(a, n), laPrimera ? Math.max(b, n) : n);
            pintar();
        }, v[0], v[1] - 1, v[2]).show();
    }

    private void elegirBandas() {
        List<String> hay = sel.bandas();
        if (hay.isEmpty()) return;
        boolean[] si = new boolean[hay.size()];
        for (int i = 0; i < si.length; i++) si[i] = sel.lleva(hay.get(i));
        new AlertDialog.Builder(m).setTitle("Las bandas")
                .setMultiChoiceItems(hay.toArray(new String[0]), si, (x, n, marcada) -> si[n] = marcada)
                .setPositiveButton("Aceptar", (x, w) -> { for (int i = 0; i < si.length; i++) sel.ponerBanda(hay.get(i), si[i]); pintar(); })
                .setNeutralButton("Todas", (x, w) -> { for (String b : hay) sel.ponerBanda(b, true); pintar(); })
                .setNegativeButton("Cancelar", null).show();
    }

    private void elegirOperador() {
        List<String> l = new ArrayList<>();
        l.add("Todos los operadores");
        l.addAll(sel.operadores());
        new AlertDialog.Builder(m).setTitle("El operador")
                .setSingleChoiceItems(l.toArray(new String[0]), sel.operador().isEmpty() ? 0 : l.indexOf(sel.operador()), (x, n) -> {
                    x.dismiss();
                    sel.ponerOperador(n == 0 ? "" : l.get(n));
                    pintar();
                }).setNegativeButton("Cancelar", null).show();
    }

    private void exportar() {
        List<Db.Qso> qs = sel.losQueVan();
        if (qs.isEmpty()) return;
        String op = sel.operador();
        String nombre = e.que.archivo + (op.isEmpty() ? "" : "_" + op.replaceAll("[^A-Za-z0-9]+", "_"));
        String asunto = e.que.asunto + (op.isEmpty() ? "" : " · " + op) + sel.diasParaElAsunto() + (e.que.conCuantos ? " (" + SeleccionExportar.contactos(qs.size()) + ")" : "");
        m.compartirAdi(qs, sel.archivo(nombre, e.que.conHora ? "_" + MainActivity.ahoraUtc("yyyyMMdd_HHmm") : ""), asunto, e.que.ventana);
    }

    // ------------------------------------------------------------------ pintar

    private void pintar() {
        bDias.setText(SeleccionExportar.CUALES[sel.periodo()] + "  ▾");
        entre.setVisibility(sel.periodo() == SeleccionExportar.ENTRE ? View.VISIBLE : View.GONE);
        if (sel.periodo() == SeleccionExportar.ENTRE) {
            bDesde.setText(SeleccionExportar.fecha(sel.desde()));
            bHasta.setText(SeleccionExportar.fecha(sel.hasta()));
        }
        bBandas.setText(sel.nombreBandas() + "  ▾");
        bOperador.setText((sel.operador().isEmpty() ? "Todos los operadores" : sel.operador()) + "  ▾");
        lineas.poner();
        boolean hay = !lineas.filas.isEmpty();
        cuenta.setText(sel.resumen());
        borrar.setVisibility(e.buscado.isEmpty() ? View.GONE : View.VISIBLE);
        nota.setVisibility(sel.buscando() ? View.GONE : View.VISIBLE);
        buscando.setVisibility(sel.buscando() && hay ? View.VISIBLE : View.GONE);
        nada.setVisibility(hay ? View.GONE : View.VISIBLE);
        nada.setText(sel.buscando() ? "Ninguno con «" + e.buscado.trim() + "»" : "No hay contactos de esos días");
        int n = sel.cuantosVan();
        bExportar.setText(n == 0 ? "Marca algún contacto" : "Exportar " + SeleccionExportar.contactos(n));
        bExportar.setEnabled(n > 0);
        bExportar.setAlpha(n > 0 ? 1f : 0.45f);
    }

    @SuppressWarnings("unchecked") private static SeleccionExportar.Dia<Db.Qso> dia(Object o) { return (SeleccionExportar.Dia<Db.Qso>) o; }
    @SuppressWarnings("unchecked") private static SeleccionExportar.Contacto<Db.Qso> contacto(Object o) { return (SeleccionExportar.Contacto<Db.Qso>) o; }

    /** Los días y, en los que estén abiertos, sus contactos. */
    private final class Lineas extends BaseAdapter {
        final List<Object> filas = new ArrayList<>();
        private int cuantosDias;

        void poner() {
            filas.clear();
            List<SeleccionExportar.Dia<Db.Qso>> dias = sel.dias();
            cuantosDias = dias.size();
            for (SeleccionExportar.Dia<Db.Qso> x : dias) {
                filas.add(x);
                if (sel.abierto(x.dia, cuantosDias)) filas.addAll(x.contactos);
            }
            notifyDataSetChanged();
        }

        @Override public int getCount() { return filas.size(); }
        @Override public Object getItem(int n) { return filas.get(n); }
        @Override public long getItemId(int n) { return n; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int n) { return filas.get(n) instanceof SeleccionExportar.Dia ? 0 : 1; }

        @Override public View getView(int n, View v, ViewGroup padre) {
            Fila f = v != null && v.getTag() instanceof Fila ? (Fila) v.getTag() : new Fila(getItemViewType(n) == 0);
            Object o = filas.get(n);
            if (o instanceof SeleccionExportar.Dia) f.poner(dia(o), sel.abierto(dia(o).dia, cuantosDias));
            else f.poner(contacto(o));
            return f.toda;
        }
    }

    /** Una línea de la lista: un día (con «Ver» para abrirlo) o un contacto. Al tocarla se marca o se le quita la marca. */
    private final class Fila {
        final LinearLayout toda = fila();
        final Casilla casilla = new Casilla(m);
        final TextView grande, chico, lado;

        Fila(boolean deDia) {
            toda.setTag(this);
            toda.setMinimumHeight(m.dp(deDia ? 58 : 54));
            toda.setPadding(m.dp(deDia ? 16 : 34), m.dp(6), m.dp(deDia ? 4 : 16), m.dp(6));
            toda.setBackgroundColor(deDia ? MainActivity.TARJETA : MainActivity.FONDO);
            toda.addView(casilla, new LinearLayout.LayoutParams(m.dp(CASILLA), m.dp(CASILLA)));
            LinearLayout t = new LinearLayout(m);
            t.setOrientation(LinearLayout.VERTICAL);
            grande = m.texto("", 16, MainActivity.TEXTO, true);
            chico = m.texto("", 13, MainActivity.GRIS, false);
            unaLinea(grande);
            unaLinea(chico);
            t.addView(grande);
            t.addView(chico);
            LinearLayout.LayoutParams pt = new LinearLayout.LayoutParams(0, -2, 1);
            pt.leftMargin = m.dp(14);
            toda.addView(t, pt);
            lado = m.texto("", 14, deDia ? MainActivity.AZUL : MainActivity.GRIS, deDia);
            lado.setGravity(Gravity.CENTER);
            if (deDia) { lado.setMinWidth(m.dp(96)); lado.setMinHeight(m.dp(48)); }
            toda.addView(lado, new LinearLayout.LayoutParams(-2, -2));
        }

        void poner(SeleccionExportar.Dia<Db.Qso> x, boolean abierto) {
            int si = x.marcados(), hay = x.contactos.size();
            casilla.poner(si == 0 ? 0 : si == hay ? 2 : 1);
            grande.setText(SeleccionExportar.nombreDia(x.dia));
            chico.setText(si == hay || si == 0 ? SeleccionExportar.contactos(hay) : SeleccionExportar.miles(si) + " de " + SeleccionExportar.contactos(hay));
            lado.setText(abierto ? "Ocultar ▴" : "Ver ▾");
            lado.setContentDescription((abierto ? "Ocultar los contactos del " : "Ver los contactos del ") + SeleccionExportar.nombreDia(x.dia));
            lado.setOnClickListener(v -> { sel.abrir(x.dia, !abierto); pintar(); });
            toda.setContentDescription(SeleccionExportar.nombreDia(x.dia) + ", " + (si == hay ? "marcados los " + hay : si == 0 ? "ninguno marcado de " + hay : si + " marcados de " + hay));
        }

        void poner(SeleccionExportar.Contacto<Db.Qso> c) {
            casilla.poner(c.va ? 2 : 0);
            grande.setText(c.indicativo);
            StringBuilder s = new StringBuilder();
            for (String t : new String[]{c.banda, c.modo, c.nombre, c.qth}) if (!t.isEmpty()) s.append(s.length() == 0 ? "" : " · ").append(t);
            chico.setText(s);
            lado.setText(c.hora);
            toda.setContentDescription(c.indicativo + ", " + c.hora + ", " + s + (c.va ? ", marcado" : ", sin marcar"));
        }
    }

    /** La casilla: vacía, con una raya (algunos sí y otros no) o marcada. */
    private static final class Casilla extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path marca = new Path();
        private final RectF caja = new RectF();
        private int que;

        Casilla(Context c) { super(c); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }

        void poner(int que) { this.que = que; invalidate(); }

        @Override protected void onDraw(Canvas g) {
            float w = getWidth(), gordo = w / 11f;
            caja.set(gordo, gordo, w - gordo, w - gordo);
            p.setStyle(que == 0 ? Paint.Style.STROKE : Paint.Style.FILL);
            p.setStrokeWidth(gordo * 0.8f);
            p.setColor(que == 0 ? MainActivity.GRIS : MainActivity.NARANJA);
            g.drawRoundRect(caja, w / 6, w / 6, p);
            if (que == 0) return;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(gordo * 1.4f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(MainActivity.OSCURO);
            if (que == 1) { g.drawLine(w * 0.3f, w / 2, w * 0.7f, w / 2, p); return; }
            marca.reset();
            marca.moveTo(w * 0.28f, w * 0.52f);
            marca.lineTo(w * 0.44f, w * 0.67f);
            marca.lineTo(w * 0.73f, w * 0.35f);
            g.drawPath(marca, p);
        }
    }

    // ------------------------------------------------------------------ piezas

    private LinearLayout fila() {
        LinearLayout f = new LinearLayout(m);
        f.setOrientation(LinearLayout.HORIZONTAL);
        f.setGravity(Gravity.CENTER_VERTICAL);
        f.setBaselineAligned(false);
        return f;
    }

    private static void unaLinea(TextView t) { t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END); }

    /** Botón de elegir, con el mismo aspecto que las bandas. */
    private Button boton() {
        Button b = m.ficha("", false);
        b.setTextSize(15);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        unaLinea(b);
        return b;
    }

    private TextView enlace(String t, String ayuda, Runnable alPulsar) {
        TextView v = m.texto(t, 15, MainActivity.AZUL, true);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(m.dp(48));
        v.setPadding(m.dp(12), 0, m.dp(4), 0);
        v.setContentDescription(ayuda);
        v.setOnClickListener(x -> alPulsar.run());
        return v;
    }
}
