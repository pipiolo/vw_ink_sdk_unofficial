package io.github.vwunofficial.agenda;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import io.github.vwunofficial.ink.ViwoodsBitmapProvider;
import io.github.vwunofficial.ink.ViwoodsInkAction;
import io.github.vwunofficial.ink.ViwoodsInkConfig;
import io.github.vwunofficial.ink.ViwoodsEinkMode;
import io.github.vwunofficial.ink.ViwoodsInkController;
import io.github.vwunofficial.ink.ViwoodsInkEvent;
import io.github.vwunofficial.ink.ViwoodsInkLogger;
import io.github.vwunofficial.ink.ViwoodsInkRenderer;

/**
 * Superficie unica de la agenda: muestra cualquier hoja (ano, mes, semana, dia, notas, To Do)
 * con su plantilla y la tinta encima. Usa la misma tuberia de tinta rapida del ejemplo del SDK
 * (callbacks directos, lote 2, margen 24 px).
 *
 * Los toques cortos sobre una zona de vinculo (con el dedo o con el lapiz) navegan o marcan
 * casillas; los trazos normales escriben. Los trazos se guardan en unidades de pagina.
 *
 * Los callbacks de tinta llegan en el hilo de ENote: todo lo que toca el bitmap o los trazos va
 * dentro de synchronized (lock). El resto (guardado, UI) corre en el hilo principal.
 */
final class InkPageView extends View implements ViwoodsBitmapProvider, ViwoodsInkRenderer {
    interface Listener {
        /** Cambio de contenido o de hoja: hay que refrescar los controles. */
        void onPageStateChanged();

        /** Se ha tocado un vinculo o hay que volver a otra hoja. */
        void onNavigate(PageRef target);
    }

    private static final int DIRTY_PAD_PX = 24;
    private static final long SAVE_DELAY_MS = 1500L;

    private final Object lock = new Object();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final PageStore store;
    private final Templates templates = new Templates();
    private final float tapSlop;
    private final float swipeMin;
    private final Paint bitmapPaint = new Paint(Paint.DITHER_FLAG);
    private final Paint penPaint = StrokeRenderer.newPenPaint();
    private final Rect dirty = new Rect();
    private final Rect fullRect = new Rect();

    private final ViwoodsInkController controller;
    private Bitmap bitmap;
    private Canvas bitmapCanvas;
    private float scale = 1f;
    private float offX = 0f;

    private PageRef ref;
    private LocalDate navCtx = LocalDate.now();
    private int lastTodo = 1;
    private List<Stroke> strokes = new ArrayList<>();
    private long checks;
    private Set<LocalDate> inkDays = Collections.emptySet();
    private List<Hotspot> hotspots = new ArrayList<>();
    private boolean persisted;
    private boolean saveScheduled;
    private Listener listener;

    // estado del trazo en curso (hilo de tinta, bajo lock)
    private StrokeBuilder current;
    private boolean strokeActive;
    private float lastX;
    private float lastY;

    // toque con el dedo
    private float downX;
    private float downY;

    private final Runnable saveRunnable = new Runnable() {
        @Override
        public void run() {
            saveScheduled = false;
            saveNow();
        }
    };

    private final Runnable strokeCommitted = new Runnable() {
        @Override
        public void run() {
            contentChanged();
        }
    };

    // refresco completo: tras repintar en modo GC se vuelve al modo de escritura
    private static final long RESTORE_DELAY_MS = 900L;
    private ViwoodsEinkMode pendingRestore;

    private final Runnable restoreRunnable = new Runnable() {
        @Override
        public void run() {
            restoreModeNow();
        }
    };

    private final Runnable startRunnable = new Runnable() {
        @Override
        public void run() {
            if (controller.isRunning()) {
                return;
            }
            if (getWidth() == 0 || getVisibility() != VISIBLE) {
                postDelayed(this, 50);
                return;
            }
            controller.startWithResult();
        }
    };

    InkPageView(Context context, PageStore store) {
        super(context);
        this.store = store;
        tapSlop = 10f * getResources().getDisplayMetrics().density;
        swipeMin = 80f * getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.WHITE);
        controller = new ViwoodsInkController(
                this,
                this,
                this,
                ViwoodsInkConfig.builder()
                        .renderBatchSize(2)
                        .dirtyRectPaddingPx(DIRTY_PAD_PX)
                        .directInputCallbacks(true)
                        .invalidateView(false)
                        .build(),
                new ViwoodsInkLogger() {
                    @Override
                    public void log(String message) {
                        android.util.Log.i("AgendaInk", message);
                    }
                });
    }

    void setListener(Listener l) {
        listener = l;
    }

    // ------------------------------------------------------------------ ciclo de vida de la tinta

    void startInk() {
        removeCallbacks(startRunnable);
        post(startRunnable);
    }

    void stopInk() {
        removeCallbacks(startRunnable);
        restoreModeNow();
        if (controller.isRunning()) {
            controller.stop();
        }
    }

    // ------------------------------------------------------------------ refresco completo

    /**
     * Refresco profundo de pantalla: pasa al modo GC, repinta toda la hoja y, pasado un momento,
     * vuelve a {@code restore} (el modo en el que se escribe). Si la tinta no esta activa solo
     * invalida la vista.
     */
    void fullRefresh(ViwoodsEinkMode restore) {
        if (!controller.isRunning() || getWidth() == 0) {
            invalidate();
            return;
        }
        removeCallbacks(restoreRunnable);
        pendingRestore = restore;
        controller.setDisplayMode(ViwoodsEinkMode.GC);
        fullRect.set(0, 0, getWidth(), getHeight());
        controller.renderNow(fullRect);
        invalidate();
        postDelayed(restoreRunnable, RESTORE_DELAY_MS);
    }

    private void restoreModeNow() {
        removeCallbacks(restoreRunnable);
        ViwoodsEinkMode m = pendingRestore;
        pendingRestore = null;
        if (m != null && controller.isRunning()) {
            controller.setDisplayMode(m);
        }
    }

    // ------------------------------------------------------------------ hojas

    PageRef pageRef() {
        return ref;
    }

    int strokeCount() {
        synchronized (lock) {
            return strokes.size();
        }
    }

    boolean hasContent() {
        synchronized (lock) {
            return !strokes.isEmpty() || checks != 0L;
        }
    }

    /** Muestra una hoja. ctx y lastTodo fijan a donde llevan los vinculos de la cabecera. */
    void setPage(PageRef page, LocalDate ctx, int lastTodoPage) {
        flushSave();
        ref = page;
        navCtx = ctx;
        lastTodo = lastTodoPage;
        reload();
    }

    void flushSave() {
        if (saveScheduled) {
            main.removeCallbacks(saveRunnable);
            saveScheduled = false;
            saveNow();
        }
    }

    void undo() {
        boolean nowEmpty;
        synchronized (lock) {
            if (strokes.isEmpty()) {
                return;
            }
            strokes.remove(strokes.size() - 1);
            redrawLocked();
            nowEmpty = strokes.isEmpty() && checks == 0L;
        }
        if (nowEmpty) {
            dropEmptyPage();
        } else {
            scheduleSave();
            pushFullRefresh();
            notifyState();
        }
    }

    /** Borra la tinta y las casillas de la hoja. */
    void clearPage() {
        synchronized (lock) {
            strokes.clear();
            checks = 0L;
            current = null;
            strokeActive = false;
            redrawLocked();
        }
        dropEmptyPage();
    }

    /** La hoja se ha quedado sin contenido: se borra del almacen y se muestra lo que haya. */
    private void dropEmptyPage() {
        main.removeCallbacks(saveRunnable);
        saveScheduled = false;
        if (ref == null) {
            return;
        }
        if (persisted) {
            if (ref.isSequence()) {
                store.seqDelete(ref.seqPrefix(), ref.n);
            } else {
                store.delete(ref.key());
            }
            persisted = false;
        }
        if (ref.isSequence() && !store.exists(ref.key())) {
            PageRef back = ref.prevSheet();
            if (back != null && listener != null) {
                listener.onNavigate(back);
                return;
            }
        }
        reload();
    }

    private void reload() {
        if (bitmap == null || ref == null) {
            return;
        }
        PageData pd = store.load(ref.key());
        inkDays = (ref.kind == PageRef.Kind.YEAR || ref.kind == PageRef.Kind.MONTH)
                ? store.daysWithInk() : Collections.<LocalDate>emptySet();
        synchronized (lock) {
            strokes = pd != null ? new ArrayList<>(pd.strokes) : new ArrayList<Stroke>();
            checks = pd != null ? pd.checks : 0L;
            current = null;
            strokeActive = false;
            redrawLocked();
        }
        persisted = pd != null;
        pushFullRefresh();
        notifyState();
    }

    private void pushFullRefresh() {
        fullRect.set(0, 0, getWidth(), getHeight());
        if (controller.isRunning() && !fullRect.isEmpty()) {
            controller.renderNow(fullRect);
        }
        invalidate();
    }

    private void notifyState() {
        if (listener != null) {
            listener.onPageStateChanged();
        }
    }

    // ------------------------------------------------------------------ guardado

    /** Hay contenido nuevo: la primera vez se guarda al instante, despues con retardo. */
    private void contentChanged() {
        if (!persisted) {
            saveNow();
            notifyState();
        } else {
            scheduleSave();
        }
    }

    private void scheduleSave() {
        saveScheduled = true;
        main.removeCallbacks(saveRunnable);
        main.postDelayed(saveRunnable, SAVE_DELAY_MS);
    }

    private void saveNow() {
        main.removeCallbacks(saveRunnable);
        saveScheduled = false;
        if (ref == null || !ref.inkable() || getWidth() == 0) {
            return;
        }
        List<Stroke> snapshot;
        long c;
        synchronized (lock) {
            snapshot = new ArrayList<>(strokes);
            c = checks;
        }
        if (snapshot.isEmpty() && c == 0L) {
            if (persisted) {
                if (ref.isSequence()) {
                    store.seqDelete(ref.seqPrefix(), ref.n);
                } else {
                    store.delete(ref.key());
                }
                persisted = false;
            }
        } else if (store.save(ref.key(), new PageData(snapshot, c))) {
            persisted = true;
        }
    }

    // ------------------------------------------------------------------ dibujo

    private void redrawLocked() {
        if (bitmapCanvas == null) {
            return;
        }
        if (ref == null) {
            bitmapCanvas.drawColor(Color.WHITE);
            return;
        }
        hotspots = templates.draw(bitmapCanvas, bitmap.getWidth(), bitmap.getHeight(), ref,
                navCtx, lastTodo, inkDays, checks);
        for (Stroke s : strokes) {
            StrokeRenderer.draw(bitmapCanvas, penPaint, s, scale, offX, 0f);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        if (w <= 0 || h <= 0) {
            return;
        }
        synchronized (lock) {
            scale = Math.min(w / StrokeRenderer.PAGE_W, h / StrokeRenderer.PAGE_H);
            offX = (w - StrokeRenderer.PAGE_W * scale) / 2f;
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bitmapCanvas = new Canvas(bitmap);
            redrawLocked();
        }
        controller.refreshBitmap();
        reload();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (bitmap != null) {
            canvas.drawBitmap(bitmap, 0, 0, bitmapPaint);
        }
    }

    // ------------------------------------------------------------------ toques (vinculos)

    private Hotspot hotspotAt(float x, float y) {
        for (Hotspot h : hotspots) {
            if (h.contains(x, y)) {
                return h;
            }
        }
        return null;
    }

    /** Toque corto en (x, y): navegar o marcar una casilla. Hilo principal. */
    private void handleTap(float x, float y) {
        Hotspot h;
        synchronized (lock) {
            h = hotspotAt(x, y);
        }
        if (h == null) {
            return;
        }
        if (h.toggle >= 0) {
            boolean empty;
            synchronized (lock) {
                checks ^= (1L << h.toggle);
                redrawLocked();
                empty = strokes.isEmpty() && checks == 0L;
            }
            if (empty) {
                dropEmptyPage();
            } else {
                contentChanged();
                pushFullRefresh();
                notifyState();
            }
        } else if (h.target != null && listener != null) {
            flushSave();
            listener.onNavigate(h.target);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        // Solo el dedo: el lapiz llega por el canal de tinta y se trata alli.
        if (e.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) {
            return true;
        }
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = e.getX();
            downY = e.getY();
        } else if (action == MotionEvent.ACTION_UP) {
            float dx = e.getX() - downX;
            float dy = e.getY() - downY;
            float ax = Math.abs(dx);
            float ay = Math.abs(dy);
            if (ax < tapSlop && ay < tapSlop) {
                handleTap(e.getX(), e.getY());
                performClick();
            } else if (ax >= swipeMin && ax > ay * 1.5f) {
                swipe(dx < 0f, true);
            } else if (ay >= swipeMin && ay > ax * 1.5f) {
                swipe(dy < 0f, false);
            }
        }
        return true;
    }

    /**
     * Gestos con el dedo. Horizontal: hoja anterior/siguiente del mismo nivel (dia, semana, mes,
     * ano; en notas y To Do, la hoja anterior/siguiente). Vertical: hoja anterior/siguiente de
     * notas del dia o To Do. Se pasa a una hoja que aun no existe solo si la actual tiene contenido.
     *
     * @param forward true si el dedo va hacia la izquierda (horizontal) o hacia arriba (vertical)
     */
    private void swipe(boolean forward, boolean horizontal) {
        if (ref == null || listener == null) {
            return;
        }
        PageRef target = null;
        if (horizontal && !ref.isSequence() && ref.kind != PageRef.Kind.DAY
                && ref.kind != PageRef.Kind.NOTES) {
            target = ref.shifted(forward ? 1 : -1);
        } else if (horizontal && ref.kind == PageRef.Kind.DAY) {
            target = ref.shifted(forward ? 1 : -1);
        } else {
            target = forward ? ref.nextSheet() : ref.prevSheet();
            if (forward && target != null && !store.exists(target.key()) && !hasContent()) {
                target = null;
            }
        }
        if (target != null) {
            flushSave();
            listener.onNavigate(target);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    // ------------------------------------------------------------------ tinta (hilo de ENote)

    @Override
    public Bitmap getInkBitmap() {
        return bitmap;
    }

    @Override
    public Rect onInkEvent(ViwoodsInkEvent event) {
        synchronized (lock) {
            if (bitmapCanvas == null) {
                return null;
            }
            boolean draw = ref != null && ref.inkable();
            if (event.actionType == ViwoodsInkAction.DOWN) {
                beginStroke(event, draw);
            } else if (event.actionType == ViwoodsInkAction.MOVE) {
                if (!strokeActive) {
                    beginStroke(event, draw);
                } else {
                    extendStroke(event, draw);
                }
            } else if (event.isUpOrCancel()) {
                if (strokeActive) {
                    extendStroke(event, draw);
                    finishStroke(draw);
                } else {
                    dirty.setEmpty();
                }
            } else {
                dirty.setEmpty();
            }
            return dirty;
        }
    }

    private void beginStroke(ViwoodsInkEvent e, boolean draw) {
        strokeActive = true;
        current = new StrokeBuilder();
        current.add(e.x, e.y, e.pressure);
        lastX = e.x;
        lastY = e.y;
        if (draw) {
            setDirty(e.x, e.y, e.x, e.y);
        } else {
            dirty.setEmpty();
        }
    }

    private void extendStroke(ViwoodsInkEvent e, boolean draw) {
        if (current != null) {
            current.add(e.x, e.y, e.pressure);
        }
        if (draw) {
            StrokeRenderer.drawSegment(bitmapCanvas, penPaint, lastX, lastY, e.x, e.y, e.pressure);
            setDirty(lastX, lastY, e.x, e.y);
        } else {
            dirty.setEmpty();
        }
        lastX = e.x;
        lastY = e.y;
    }

    private void finishStroke(boolean draw) {
        strokeActive = false;
        StrokeBuilder b = current;
        current = null;
        if (b == null) {
            return;
        }
        // Un toque corto sobre una zona de vinculo no es escritura: se trata como un toque.
        if (b.extent() <= tapSlop) {
            final float fx = b.firstX();
            final float fy = b.firstY();
            if (hotspotAt(fx, fy) != null) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        handleTap(fx, fy);
                    }
                });
                return;
            }
        }
        if (!draw) {
            return;
        }
        Stroke s = b.build(scale, offX, 0f);
        if (s.count > 0) {
            strokes.add(s);
            main.post(strokeCommitted);
        }
    }

    private void setDirty(float x1, float y1, float x2, float y2) {
        int left = Math.max(0, (int) Math.floor(Math.min(x1, x2)));
        int top = Math.max(0, (int) Math.floor(Math.min(y1, y2)));
        int right = Math.min(getWidth(), (int) Math.ceil(Math.max(x1, x2)));
        int bottom = Math.min(getHeight(), (int) Math.ceil(Math.max(y1, y2)));
        if (right == left && right < getWidth()) {
            right++;
        }
        if (bottom == top && bottom < getHeight()) {
            bottom++;
        }
        if (right <= left || bottom <= top) {
            dirty.setEmpty();
        } else {
            dirty.set(left, top, right, bottom);
        }
    }
}
