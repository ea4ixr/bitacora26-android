package es.bitacora26.movil;

import android.content.Context;
import android.view.MotionEvent;
import android.view.ViewParent;
import android.widget.ScrollView;

/**
 * 0.43: un recuadro que se desliza por dentro de la pantalla (que también se desliza).
 *  - Como mucho «maxAlto» de alto; si lo de dentro es más corto, el recuadro es más corto (no deja hueco vacío).
 *  - Solo se queda el dedo si hay algo que deslizar dentro. Al llegar arriba o abajo del todo, el dedo pasa a la
 *    pantalla. Así, fuera de la lista (o si la lista es corta) la pantalla se desliza como siempre.
 */
final class CajaDeslizante extends ScrollView {
    private final int maxAlto;
    private float ultimaY;

    CajaDeslizante(Context c, int maxAlto) {
        super(c);
        this.maxAlto = maxAlto;
        setVerticalScrollBarEnabled(true);
        setOverScrollMode(OVER_SCROLL_NEVER);
    }

    @Override protected void onMeasure(int anchoSpec, int altoSpec) {
        super.onMeasure(anchoSpec, MeasureSpec.makeMeasureSpec(maxAlto, MeasureSpec.AT_MOST));
    }

    private boolean puedeDeslizar() { return canScrollVertically(1) || canScrollVertically(-1); }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        ViewParent p = getParent();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                ultimaY = e.getY();
                if (p != null) p.requestDisallowInterceptTouchEvent(puedeDeslizar());
                break;
            case MotionEvent.ACTION_MOVE: {
                float dy = e.getY() - ultimaY;
                ultimaY = e.getY();
                // Arriba del todo y el dedo baja, o abajo del todo y el dedo sube: que se mueva la pantalla
                boolean alBorde = (dy > 0 && !canScrollVertically(-1)) || (dy < 0 && !canScrollVertically(1));
                if (p != null && (alBorde || !puedeDeslizar())) p.requestDisallowInterceptTouchEvent(false);
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (p != null) p.requestDisallowInterceptTouchEvent(false);
                break;
            default:
                break;
        }
        return super.dispatchTouchEvent(e);
    }
}
