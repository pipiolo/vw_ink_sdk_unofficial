package io.github.vwunofficial.agenda;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.vwunofficial.ink.ViwoodsBitmapProvider;
import io.github.vwunofficial.ink.ViwoodsInkAction;
import io.github.vwunofficial.ink.ViwoodsInkConfig;
import io.github.vwunofficial.ink.ViwoodsInkController;
import io.github.vwunofficial.ink.ViwoodsInkEvent;
import io.github.vwunofficial.ink.ViwoodsInkLogger;
import io.github.vwunofficial.ink.ViwoodsInkRenderer;

/**
 * Hoja de escritura de un dia. Usa la misma tuberia de tinta rapida del ejemplo del SDK
 * (callbacks directos, lote 2, margen 24 px) y ademas guarda los trazos para poder
 * recargarlos, deshacer y mostrarlos en las vistas de semana/mes/ano.
 *
 * Los callbacks de tinta llegan en el hilo de ENote: todo lo que toca el bitmap o la lista
 * de trazos va dentro de synchronized (lock). El resto (guardado, UI) corre en el hilo principal.
 */
final class InkPageView extends View implements ViwoodsBitmapProvider, ViwoodsInkRenderer {
    interface Listener {
        void onPageStateChanged();
    }

    private static final int DIRTY_PAD_PX = 24;
    private static final long SAVE_DELAY_MS = 1500L;
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern(
            "EEEE d 'de' MMMM 'de' yyyy", Locale.forLanguageTag("es-ES"));

    private final Object lock = new Object();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final PageStore store;
    private final float density;
    private final Paint bitmapPaint = new Paint(Paint.DITHER_FLAG);
    private final Paint penPaint = StrokeRenderer.newPenPaint();
    private final Paint ruledPaint = new Paint();
    private final Paint headerPaint = new Paint();
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect dirty = new Rect();
    private final Rect fullRect = new Rect();

    private final ViwoodsInkController controller;
    private Bitmap bitmap;
    private Canvas bitmapCanvas;

    private LocalDate date;
    private int pageIndex;
    private List<Stroke> strokes = new ArrayList<>();
    private boolean persisted;
    private boolean saveScheduled;
    private Listener listener;

    // estado del trazo en curso (hilo de tinta, bajo lock)
    private StrokeBuilder current;
    private boolean strokeActive;
    private float lastX;
    private float lastY;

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
            if (!persisted) {
                saveNow();
                notifyListener();
            } else {
                scheduleSave();
            }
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
        density = getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.WHITE);
        ruledPaint.setColor(Color.rgb(205, 205, 205));
        ruledPaint.setStrokeWidth(Math.max(1f, density * 0.8f));
        headerPaint.setColor(Color.rgb(90, 90, 90));
        headerPaint.setStrokeWidth(Math.max(1.5f, density));
        textPaint.setColor(Color.rgb(32, 32, 32));
        textPaint.setTextSize(18f * density);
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
        if (controller.isRunning()) {
            controller.stop();
        }
    }

    // ------------------------------------------------------------------ paginas

    int pageIndex() {
        return pageIndex;
    }

    int strokeCount() {
        synchronized (lock) {
            return strokes.size();
        }
    }

    /** Muestra el dia indicado; si ya es el dia actual no recarga la hoja. */
    void showDay(LocalDate d) {
        if (d.equals(date)) {
            notifyListener();
            return;
        }
        setPage(d, 0);
    }

    void setPage(LocalDate d, int index) {
        flushSave();
        date = d;
        pageIndex = index;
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
            nowEmpty = strokes.isEmpty();
        }
        if (nowEmpty) {
            dropEmptyPage();
        } else {
            scheduleSave();
            pushFullRefresh();
            notifyListener();
        }
    }

    void clearPage() {
        synchronized (lock) {
            strokes.clear();
            current = null;
            strokeActive = false;
            redrawLocked();
        }
        dropEmptyPage();
    }

    /** La hoja se ha quedado sin tinta: se borra del almacen y se muestra lo que haya en su lugar. */
    private void dropEmptyPage() {
        main.removeCallbacks(saveRunnable);
        saveScheduled = false;
        if (date != null && persisted) {
            store.delete(date, pageIndex);
            persisted = false;
        }
        if (date != null && pageIndex > 0 && pageIndex >= store.pageCount(date)) {
            pageIndex--;
        }
        reload();
    }

    private void reload() {
        if (bitmap == null || date == null) {
            return;
        }
        PageData pd = store.load(date, pageIndex);
        List<Stroke> list = new ArrayList<>();
        if (pd != null) {
            float s = pd.width > 0 ? (float) getWidth() / pd.width : 1f;
            for (Stroke st : pd.strokes) {
                list.add(s == 1f ? st : st.scaled(s));
            }
        }
        synchronized (lock) {
            strokes = list;
            current = null;
            strokeActive = false;
            redrawLocked();
        }
        persisted = pd != null;
        pushFullRefresh();
        invalidate();
        notifyListener();
    }

    private void pushFullRefresh() {
        fullRect.set(0, 0, getWidth(), getHeight());
        if (controller.isRunning() && !fullRect.isEmpty()) {
            controller.renderNow(fullRect);
        }
        invalidate();
    }

    private void notifyListener() {
        if (listener != null) {
            listener.onPageStateChanged();
        }
    }

    // ------------------------------------------------------------------ guardado

    private void scheduleSave() {
        saveScheduled = true;
        main.removeCallbacks(saveRunnable);
        main.postDelayed(saveRunnable, SAVE_DELAY_MS);
    }

    private void saveNow() {
        main.removeCallbacks(saveRunnable);
        saveScheduled = false;
        if (date == null || getWidth() == 0) {
            return;
        }
        List<Stroke> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<>(strokes);
        }
        if (snapshot.isEmpty()) {
            if (persisted) {
                store.delete(date, pageIndex);
                persisted = false;
            }
        } else if (store.save(date, pageIndex,
                new PageData(getWidth(), getHeight(), snapshot))) {
            persisted = true;
        }
    }

    // ------------------------------------------------------------------ dibujo

    private void redrawLocked() {
        if (bitmapCanvas == null) {
            return;
        }
        drawTemplate(bitmapCanvas);
        for (Stroke s : strokes) {
            StrokeRenderer.draw(bitmapCanvas, penPaint, s);
        }
    }

    private void drawTemplate(Canvas c) {
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        c.drawColor(Color.WHITE);
        float margin = 16f * density;
        if (date != null) {
            c.drawText(StrokeRenderer.capitalize(DAY_FMT.format(date)),
                    margin, 34f * density, textPaint);
            String p = "Hoja " + (pageIndex + 1);
            c.drawText(p, w - margin - textPaint.measureText(p), 34f * density, textPaint);
        }
        float top = 46f * density;
        c.drawLine(margin, top, w - margin, top, headerPaint);
        float spacing = 40f * density;
        for (float y = top + spacing; y < h - 4f * density; y += spacing) {
            c.drawLine(margin, y, w - margin, y, ruledPaint);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        if (w <= 0 || h <= 0) {
            return;
        }
        synchronized (lock) {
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
            if (event.actionType == ViwoodsInkAction.DOWN) {
                beginStroke(event);
            } else if (event.actionType == ViwoodsInkAction.MOVE) {
                if (!strokeActive) {
                    beginStroke(event);
                } else {
                    extendStroke(event);
                }
            } else if (event.isUpOrCancel()) {
                if (strokeActive) {
                    extendStroke(event);
                    finishStroke();
                } else {
                    setDirty(event.x, event.y, event.x, event.y);
                }
            } else {
                dirty.setEmpty();
            }
            return dirty;
        }
    }

    private void beginStroke(ViwoodsInkEvent e) {
        strokeActive = true;
        current = new StrokeBuilder();
        current.add(e.x, e.y, e.pressure);
        lastX = e.x;
        lastY = e.y;
        setDirty(e.x, e.y, e.x, e.y);
    }

    private void extendStroke(ViwoodsInkEvent e) {
        if (current != null) {
            current.add(e.x, e.y, e.pressure);
        }
        StrokeRenderer.drawSegment(bitmapCanvas, penPaint, lastX, lastY, e.x, e.y, e.pressure);
        setDirty(lastX, lastY, e.x, e.y);
        lastX = e.x;
        lastY = e.y;
    }

    private void finishStroke() {
        strokeActive = false;
        if (current != null) {
            Stroke s = current.build();
            current = null;
            if (s.count > 0) {
                strokes.add(s);
                main.post(strokeCommitted);
            }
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
