package io.github.vwunofficial.agenda;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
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
import io.github.vwunofficial.ink.ViwoodsInkRenderResult;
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

        /** El lazo ha terminado: trazos seleccionados (lista vacia si no hay ninguno). */
        void onLassoSelected(List<Stroke> selected);

        /** Se ha tocado la casilla de una tarea del To Do. */
        void onCompleteTask(long taskId);

        /** Reabre una tarea completada (desde la hoja de completadas). */
        void onReopenTask(long taskId);

        /** Menu contextual del lazo: crear tarea con la seleccion (la toma con takePending). */
        void onCreateTask();

        /** Mensaje breve para el usuario. */
        void onNotice(String text);

        /** Toque de lapiz en (x, y) de la vista; true si cae sobre un control nativo y lo ha pulsado. */
        boolean onUiTap(float x, float y);

        /** Una accion del lazo de la barra se ha ejecutado: se vuelve al boli (keepPlace: sigue el modo colocar). */
        void onLassoActionDone(boolean keepPlace);

        /** El boton lateral del lapiz se ha pulsado (con el lapiz en el aire). */
        void onSideButtonDown();

        /** El boton lateral se ha soltado. */
        void onSideButtonUp();

        /** Una pulsacion corta del boton lateral del lapiz (sin trazar): alterna el modo lazo. */
        void onSideButtonClick();

        /** Hay (o ya no hay) una seleccion de lazo pendiente: muestra u oculta la fila de acciones. */
        void onSelectionState(boolean has);

        /** Mueve una tarea del To Do Master tantos puestos (negativo = sube). */
        void onMoveTask(long taskId, int dir);
    }

    private static final int DIRTY_PAD_PX = 24;
    private static final long SAVE_DELAY_MS = 1500L;

    private final Object lock = new Object();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final PageStore store;
    private final TaskStore taskStore;
    private final Templates templates = new Templates();

    /** Cambia el estilo de las hojas de dia y semana y repinta (la escritura no se toca). */
    void setTemplateStyle(int style) {
        templates.setStyle(style);
        if (ref != null) {
            reload();
        }
    }
    private final float tapSlop;
    private final float swipeMin;
    private final Paint bitmapPaint = new Paint(Paint.DITHER_FLAG);
    private final Paint penPaint = StrokeRenderer.newPenPaint();
    private final Paint lassoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect dirty = new Rect();
    private final Rect fullRect = new Rect();

    private final ViwoodsInkController controller;
    private Bitmap bitmap;

    /** Hoja sin tinta (plantilla y marcas): permite repintar solo la zona que se borra. */
    private Bitmap baseBmp;
    private Canvas baseCanvas;
    private boolean baseValid;
    /** Zona borrada durante el gesto del borrador, para refrescarla al levantar el lapiz. */
    private final Rect eraseUnion = new Rect();
    private boolean eraseHas;
    /** Copia de la hoja al empezar un resaltado: cada tramo se repinta sobre ella sin solapes. */
    private Bitmap hlBase;
    private Canvas hlBaseCanvas;
    private boolean hlLive;
    private final Path hlPath = new Path();
    private final Rect hlRect = new Rect();
    private Canvas bitmapCanvas;
    private float scale = 1f;
    private float offX = 0f;
    private int leftInset = 0;
    private float pageW = StrokeRenderer.PAGE_W;

    private PageRef ref;
    private LocalDate navCtx = LocalDate.now();
    private int lastTodo = 1;
    private List<Stroke> strokes = new ArrayList<>();
    // historial para deshacer: {Stroke} = trazo anadido; {List<Stroke>, List<Integer>} = trazos borrados
    private final ArrayList<Object[]> hist = new ArrayList<>();
    private long checks;
    private Set<LocalDate> inkDays = Collections.emptySet();
    private List<Hotspot> hotspots = new ArrayList<>();
    private boolean persisted;
    private boolean saveScheduled;
    private Listener listener;

    // estado del trazo en curso (hilo de tinta, bajo lock)
    private StrokeBuilder current;
    private boolean strokeActive;
    private boolean lassoMode;
    private boolean lassoActive;
    private StrokeBuilder lasso;
    private Task[] todoTasks;
    // lapiz: 0 escribir, 1 lazo, 3 resaltar (se fija al empezar cada trazo)
    private int penMode;
    private int sideAction = 1;
    // herramienta elegida en el menu (0 boli, 3 resaltador) y espesores (0 normal, 1 grueso, 2 fino)
    private boolean skipEmpty;
    private int toolMode;
    private int penLevel;
    private int hlLevel;
    private boolean eraserEnabled = true;
    private float lassoDist;
    private List<Stroke> pendingSel;
    // menu contextual (iconos pequenos): 0 nada, 1 sobre la seleccion del lazo, 2 "pegar" tras toque largo
    private int menuMode;
    private float pasteX;
    private float pasteY;
    private Task clip;
    private final ArrayList<RectF> menuRects = new ArrayList<>();
    private final ArrayList<Integer> menuKinds = new ArrayList<>();
    private final Paint menuLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint menuFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path menuPath = new Path();
    private final RectF menuOval = new RectF();
    private boolean menuTapDown;
    // el menu del lazo necesita un refresco cuando el lapiz sale de la pantalla (o a los 3 s)
    private volatile boolean menuNeedsRefresh;
    private final Runnable menuFallbackRunnable = new Runnable() {
        @Override
        public void run() {
            refreshMenuNow("por temporizador (6 s)");
        }
    };
    private volatile long menuShownMs;
    private volatile int menuHoverCount;
    private final Rect menuRegion = new Rect();
    private int menuRetries;
    // si el primer refresco no llega a pintar el menu, se reintenta solo su zona (poco parpadeo)
    private final Runnable menuRetryRunnable = new Runnable() {
        @Override
        public void run() {
            boolean show;
            synchronized (lock) {
                show = menuMode != 0;
            }
            if (!show || menuRetries <= 0) {
                return;
            }
            menuRetries--;
            regionRefresh(menuRegion, areaRestore);
            main.postDelayed(this, 1300L);
        }
    };
    private volatile long lastHoverMs;
    // el lapiz esta fuera cuando dejan de llegar eventos de hover: entonces se refresca
    private final Runnable menuWatchRunnable = new Runnable() {
        @Override
        public void run() {
            if (!menuNeedsRefresh) {
                return;
            }
            long now = System.currentTimeMillis();
            // con eventos de hover: en cuanto callan 1,1 s el lapiz se ha apartado; sin ellos, a los 2,5 s
            // el panel ignora el refresco hasta ~1 s despues de levantar el lapiz (a 0,26 s fallo, a ~1 s funciono)
            boolean gone = menuHoverCount > 0 ? now - lastHoverMs > 1100L : now - menuShownMs > 2500L;
            if (now - menuShownMs > 1200L && gone) {
                refreshMenuNow("sin se\u00f1al del l\u00e1piz");
            } else {
                main.postDelayed(this, 100L);
            }
        }
    };

    private float menuDownX;
    private float menuDownY;
    private boolean longFired;
    private final Runnable showMenuRunnable = new Runnable() {
        @Override
        public void run() {
            synchronized (lock) {
                if (pendingSel == null) {
                    return;
                }
                menuMode = 1;
                redrawLocked();
                drawPendingOverlay();
            }
            // el lazo acaba de terminar con el lapiz: se repinta dentro de una sesion de tinta,
            // que es la forma en que el panel muestra algo sin esperar a un toque (como el refresco de zona)
            refreshArea(new Rect(0, 0, getWidth(), getHeight()));
        }
    };
    private final Runnable longPressRunnable = new Runnable() {
        @Override
        public void run() {
            synchronized (lock) {
                if (clip == null || ref == null || !ref.inkable() || placeStrokes != null
                        || hotspotAt(downX, downY) != null) {
                    return;
                }
                longFired = true;
                pendingSel = null;
                menuMode = 2;
                pasteX = downX;
                pasteY = downY;
                redrawLocked();
                Rect ovp = drawPendingOverlay();
                if (ovp != null) {
                    menuRegion.set(ovp);
                }
            }
            fullRefresh(areaRestore);
            menuRetries = 3;
            main.removeCallbacks(menuRetryRunnable);
            main.postDelayed(menuRetryRunnable, 1300L);
        }
    };
    // modo "colocar" (mover o pegar): la escritura normalizada se deja donde se toque con el lapiz
    private List<Stroke> placeStrokes;
    private float placeW;
    private float placeH;
    private List<Stroke> placeOrigin; // trazos a quitar al colocar (mover); null si es pegar
    private float placeDownX = Float.NaN;
    private float placeDownY = Float.NaN;
    private static final long PENDING_DELAY_MS = 200L;
    // medidas del ultimo lazo (para el cuadro de diagnostico)
    private int lassoPts;
    private long lassoLastNs;
    private long lassoMaxGapMs;
    private long lassoUpNs;
    private ViwoodsEinkMode areaRestore = ViwoodsEinkMode.FAST;
    private volatile String refreshDiag = "";
    private volatile String lassoDiag = "ning\u00fan lazo todav\u00eda";
    private Runnable showPendingRunnable = new Runnable() {
        @Override
        public void run() {
        }
    };
    private final RectF pendOk = new RectF();
    private final RectF pendCancel = new RectF();
    private final Paint ovFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ovLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ovText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private volatile boolean sideHeld;
    private volatile boolean keyHeld;
    private volatile String sysDiag = "ning\u00fan evento";
    private volatile String keyDiag = "ninguna tecla";
    private volatile String keyLog = "";
    private volatile int hoverEvents;
    private volatile int hoverWithButton;
    private volatile int hoverLastButtons;
    private volatile String lassoClose = "";
    private volatile String penDiag = "Sin datos: toca la hoja con el l\u00e1piz";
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
            // El marco que compone Android debe incluir lo escrito: si no, un refresco del
            // sistema puede mostrar la hoja sin la escritura. Se hace con retardo, ya sin escribir.
            main.removeCallbacks(syncViewRunnable);
            main.postDelayed(syncViewRunnable, 600L);
        }
    };

    private final Runnable syncViewRunnable = new Runnable() {
        @Override
        public void run() {
            invalidate();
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

    InkPageView(Context context, PageStore store, TaskStore taskStore) {
        super(context);
        this.store = store;
        this.taskStore = taskStore;
        tapSlop = 10f * getResources().getDisplayMetrics().density;
        swipeMin = 80f * getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.WHITE);
        lassoPaint.setColor(Color.rgb(60, 60, 60));
        lassoPaint.setStyle(Paint.Style.STROKE);
        lassoPaint.setStrokeWidth(4f);
        lassoPaint.setStrokeCap(Paint.Cap.ROUND);
        lassoPaint.setStrokeJoin(Paint.Join.ROUND);
        controller = new ViwoodsInkController(
                this,
                this,
                this,
                ViwoodsInkConfig.builder()
                        .renderBatchSize(2)
                        .dirtyRectPaddingPx(DIRTY_PAD_PX)
                        .directInputCallbacks(true)
                        .invalidateView(false)
                        .listener(new io.github.vwunofficial.ink.ViwoodsInkListener() {
                            @Override
                            public void onPenHover(int androidAction) {
                                // lapiz cerca de la pantalla: sirve para saber cuando se aparta
                                lastHoverMs = System.currentTimeMillis();
                                menuHoverCount++;
                            }
                        })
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

    /** Como fullRefresh, pero solo de una zona (parpadea poco): para reintentar el menu del lazo. */
    private void regionRefresh(Rect r, ViwoodsEinkMode restore) {
        if (!controller.isRunning() || getWidth() == 0 || r.isEmpty()) {
            invalidate();
            return;
        }
        removeCallbacks(restoreRunnable);
        pendingRestore = restore;
        controller.setDisplayMode(ViwoodsEinkMode.GC);
        Rect z = new Rect(r);
        z.inset(-24, -24);
        if (!z.intersect(0, 0, getWidth(), getHeight())) {
            return;
        }
        controller.renderNow(z);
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

    private volatile long lastActivityMs;

    /**
     * Repinta la hoja (para actualizar las marcas de "hoy" y "ahora") solo si nadie esta
     * escribiendo ni tocando; devuelve false si no se pudo porque hay actividad reciente.
     */
    boolean redrawIfIdle() {
        if (bitmapCanvas == null || ref == null) {
            return true;
        }
        if (System.currentTimeMillis() - lastActivityMs < 20000L) {
            return false;
        }
        synchronized (lock) {
            redrawLocked();
        }
        pushFullRefresh();
        return true;
    }

    void flushSave() {
        if (saveScheduled) {
            main.removeCallbacks(saveRunnable);
            saveScheduled = false;
            saveNow();
        }
    }

    /** Deshace la ultima accion (escribir o borrar). Sin historial, quita el ultimo trazo. */
    @SuppressWarnings("unchecked")
    /** La escritura de una tarea (la que tiene estrella o casilla) no se puede borrar. */
    private static boolean isProtected(Stroke s, List<Task> tasks) {
        if (tasks.isEmpty() || s.count == 0) {
            return false;
        }
        float minX = Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        for (int i = 0; i < s.count; i++) {
            minX = Math.min(minX, s.pts[i * 3]);
            maxX = Math.max(maxX, s.pts[i * 3]);
            minY = Math.min(minY, s.pts[i * 3 + 1]);
            maxY = Math.max(maxY, s.pts[i * 3 + 1]);
        }
        for (Task t : tasks) {
            if (minX >= t.ox - 2f && maxX <= t.ox + t.w + 2f
                    && minY >= t.oy - 2f && maxY <= t.oy + t.h + 2f) {
                return true;
            }
        }
        return false;
    }

    private List<Task> protectedTasks() {
        if (ref == null || !ref.inkable()) {
            return Collections.emptyList();
        }
        List<Task> all = taskStore.forOrigin(ref.key());
        if (!Templates.styleUsesTasks(templates.style())) {
            return all;
        }
        List<Task> out = new ArrayList<>();
        for (Task t : all) {
            if (!Templates.bornInList(t, ref)) {
                out.add(t);
            }
        }
        return out;
    }

    private void undoOneLocked() {
        List<Task> pt = protectedTasks();
        if (hist.isEmpty()) {
            for (int i = strokes.size() - 1; i >= 0; i--) {
                if (!isProtected(strokes.get(i), pt)) {
                    strokes.remove(i);
                    return;
                }
            }
            return;
        }
        Object[] h = hist.remove(hist.size() - 1);
        if (h.length == 1) {
            if (!isProtected((Stroke) h[0], pt)) {
                strokes.remove((Stroke) h[0]);
            }
        } else if (h.length == 3) {
            // mover / pegar: se quitan los trazos colocados y vuelven los que se habian quitado
            strokes.removeAll((ArrayList<Stroke>) h[0]);
            ArrayList<Stroke> rs = (ArrayList<Stroke>) h[1];
            ArrayList<Integer> ri = (ArrayList<Integer>) h[2];
            for (int i = 0; i < rs.size(); i++) {
                strokes.add(Math.min(ri.get(i), strokes.size()), rs.get(i));
            }
        } else {
            ArrayList<Stroke> rs = (ArrayList<Stroke>) h[0];
            ArrayList<Integer> ri = (ArrayList<Integer>) h[1];
            for (int i = rs.size() - 1; i >= 0; i--) { // indices de menor a mayor
                strokes.add(Math.min(ri.get(i), strokes.size()), rs.get(i));
            }
        }
    }

    boolean canUndo() {
        synchronized (lock) {
            return !strokes.isEmpty() || !hist.isEmpty();
        }
    }

    void undo() {
        boolean nowEmpty;
        synchronized (lock) {
            if (strokes.isEmpty() && hist.isEmpty()) {
                return;
            }
            undoOneLocked();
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
        boolean keep;
        synchronized (lock) {
            List<Task> pt = protectedTasks();
            for (int i = strokes.size() - 1; i >= 0; i--) {
                if (!isProtected(strokes.get(i), pt)) {
                    strokes.remove(i);
                }
            }
            hist.clear();
            checks = 0L;
            current = null;
            strokeActive = false;
            redrawLocked();
            keep = !strokes.isEmpty();
        }
        if (keep) {
            // quedan las tareas escritas en la hoja: no se borran
            scheduleSave();
            pushFullRefresh();
            notifyState();
        } else {
            dropEmptyPage();
        }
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
        resumeInk();
        if (bitmap == null || ref == null) {
            return;
        }
        PageData pd = store.load(ref.key());
        boolean listTasks = (ref.kind == PageRef.Kind.DAY || ref.kind == PageRef.Kind.WEEK)
                && Templates.styleUsesTasks(templates.style());
        todoTasks = ref.kind == PageRef.Kind.TODO
                ? TodoLayout.assign(ref.n, taskStore.pending(), occupancy())
                : ref.kind == PageRef.Kind.DONE ? taskStore.doneSheet(ref.n)
                : listTasks ? taskStore.pending().toArray(new Task[0]) : null;
        inkDays = (ref.kind == PageRef.Kind.YEAR || ref.kind == PageRef.Kind.MONTH)
                ? store.daysWithInk() : Collections.<LocalDate>emptySet();
        synchronized (lock) {
            strokes = pd != null ? new ArrayList<>(pd.strokes) : new ArrayList<Stroke>();
            hist.clear();
            checks = pd != null ? pd.checks : 0L;
            current = null;
            strokeActive = false;
            pendingSel = null;
            menuMode = 0;
            menuRects.clear();
            menuKinds.clear();
            if (placeOrigin != null) { // un "mover" no sobrevive al cambio de hoja; un "pegar" si
                placeOrigin = null;
                placeStrokes = null;
            }
            main.removeCallbacks(showPendingRunnable);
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

    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path starPath = new android.graphics.Path();
    /** Diametro de la estrella: 80 % de la separacion de lineas (28,05 unidades). */
    private static final float STAR_D = 0.8f * 30.855f;

    /** Estrella (pendiente) o check (hecha) junto a la escritura de cada tarea nacida en esta hoja. */
    private void drawTaskMarksLocked() {
        if (ref == null || !ref.inkable() || bitmapCanvas == null) {
            return;
        }
        String key = ref.key();
        starPaint.setStyle(Paint.Style.FILL);
        starPaint.setColor(0xFF000000);
        float rad = STAR_D / 2f;
        for (Task t : taskStore.forOrigin(key)) {
            if (Templates.styleUsesTasks(templates.style()) && Templates.bornInList(t, ref)) {
                continue; // su estrella va en la fila de la lista
            }
            float cx = t.ox + t.w + 4f + rad;
            if (cx + rad > pageW - 4f) {
                cx = t.ox - 4f - rad;
            }
            float cy = t.oy + t.h / 2f;
            if (t.done) {
                // tarea hecha: casilla con un check dentro, en lugar de la estrella
                float half = rad * 0.95f;
                starPaint.setStyle(Paint.Style.STROKE);
                starPaint.setStrokeCap(Paint.Cap.ROUND);
                starPaint.setStrokeJoin(Paint.Join.ROUND);
                starPaint.setStrokeWidth(2f);
                bitmapCanvas.drawRect(Math.round((cx - half) * scale + offX) + 0f,
                        Math.round((cy - half) * scale) + 0f,
                        Math.round((cx + half) * scale + offX) + 0f,
                        Math.round((cy + half) * scale) + 0f, starPaint);
                starPaint.setStrokeWidth(3f);
                starPath.reset();
                starPath.moveTo((cx - half * 0.55f) * scale + offX, (cy + half * 0.05f) * scale);
                starPath.lineTo((cx - half * 0.1f) * scale + offX, (cy + half * 0.55f) * scale);
                starPath.lineTo((cx + half * 0.65f) * scale + offX, (cy - half * 0.5f) * scale);
                bitmapCanvas.drawPath(starPath, starPaint);
                starPaint.setStyle(Paint.Style.FILL);
                continue;
            }
            starPath.reset();
            for (int i = 0; i < 10; i++) {
                double ang = -Math.PI / 2 + i * Math.PI / 5;
                float rr = (i % 2 == 0) ? rad : rad * 0.42f;
                float px = (cx + (float) Math.cos(ang) * rr) * scale + offX;
                float py = (cy + (float) Math.sin(ang) * rr) * scale;
                if (i == 0) {
                    starPath.moveTo(px, py);
                } else {
                    starPath.lineTo(px, py);
                }
            }
            starPath.close();
            bitmapCanvas.drawPath(starPath, starPaint);
        }
    }

    /** Repinta la hoja (p. ej. tras crear una tarea para que salga su estrella). */
    void redraw() {
        synchronized (lock) {
            redrawLocked();
        }
    }

    private void redrawLocked() {
        if (bitmapCanvas == null) {
            return;
        }
        if (ref == null) {
            bitmapCanvas.drawColor(Color.WHITE);
            return;
        }
        hotspots = templates.draw(bitmapCanvas, bitmap.getWidth(), bitmap.getHeight(), ref,
                navCtx, lastTodo, inkDays, checks, todoTasks);
        drawTaskMarksLocked();
        if (baseBmp == null || baseBmp.getWidth() != bitmap.getWidth()
                || baseBmp.getHeight() != bitmap.getHeight()) {
            baseBmp = Bitmap.createBitmap(bitmap.getWidth(), bitmap.getHeight(),
                    Bitmap.Config.ARGB_8888);
            baseCanvas = new Canvas(baseBmp);
        }
        baseCanvas.drawBitmap(bitmap, 0f, 0f, null);
        baseValid = true;
        for (Stroke s : strokes) {
            StrokeRenderer.draw(bitmapCanvas, penPaint, s, scale, offX, 0f);
        }
    }

    /** Repinta solo una zona (plantilla + trazos): mucho mas rapido que toda la hoja. Bajo lock. */
    private void redrawRegionLocked(Rect r) {
        if (!baseValid || baseBmp == null || bitmapCanvas == null) {
            redrawLocked();
            return;
        }
        bitmapCanvas.save();
        bitmapCanvas.clipRect(r);
        bitmapCanvas.drawBitmap(baseBmp, 0f, 0f, null);
        for (Stroke s : strokes) {
            StrokeRenderer.draw(bitmapCanvas, penPaint, s, scale, offX, 0f);
        }
        bitmapCanvas.restore();
    }

    void setSkipEmpty(boolean on) {
        skipEmpty = on;
    }

    /** Hay algo escrito en esa hoja (o, en semana/mes/ano, en alguno de sus dias). */
    private boolean hasInk(PageRef p, Set<LocalDate> days) {
        if (store.exists(p.key())) {
            return true;
        }
        switch (p.kind) {
            case DAY:
                return days.contains(p.date);
            case WEEK:
                for (int i = 0; i < 7; i++) {
                    if (days.contains(p.date.plusDays(i))) {
                        return true;
                    }
                }
                return false;
            case MONTH:
                for (LocalDate d : days) {
                    if (d.getYear() == p.date.getYear()
                            && d.getMonthValue() == p.date.getMonthValue()) {
                        return true;
                    }
                }
                return false;
            case YEAR:
                for (LocalDate d : days) {
                    if (d.getYear() == p.date.getYear()) {
                        return true;
                    }
                }
                return false;
            default:
                return false;
        }
    }

    /** Siguiente hoja del mismo nivel (dir = 1 o -1) que tenga algo escrito, o null. */
    private PageRef shiftedWithInk(PageRef from, int dir) {
        Set<LocalDate> days = store.daysWithInk();
        int max = from.kind == PageRef.Kind.DAY ? 800 : from.kind == PageRef.Kind.WEEK ? 120
                : from.kind == PageRef.Kind.MONTH ? 60 : 30;
        for (int i = 1; i <= max; i++) {
            PageRef c = from.shifted(dir * i);
            if (hasInk(c, days)) {
                return c;
            }
        }
        return null;
    }

    private void noMoreInk() {
        android.widget.Toast.makeText(getContext(), "No hay m\u00e1s hojas con escritura",
                android.widget.Toast.LENGTH_SHORT).show();
    }

    /** Hueco reservado a la izquierda (columna de iconos): la hoja se desplaza a la derecha. */
    public void setLeftInset(int px) {
        leftInset = Math.max(0, px);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        if (w <= 0 || h <= 0) {
            return;
        }
        synchronized (lock) {
            // Misma geometria que Templates.draw: la pagina se ensancha para llenar la pantalla.
            pageW = StrokeRenderer.pageW(w, h);
            scale = Math.min(w / pageW, h / StrokeRenderer.PAGE_H);
            offX = Math.round((w - pageW * scale) / 2f);
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bitmapCanvas = new Canvas(bitmap);
            hlBase = null;
            hlBaseCanvas = null;
            baseBmp = null;
            baseCanvas = null;
            baseValid = false;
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

    // ------------------------------------------------------------------ tareas y lazo

    private TodoLayout.Occupancy occupancy() {
        return new TodoLayout.Occupancy() {
            @Override
            public boolean[] rows(int sheet) {
                return store.todoOccupancy(sheet);
            }
        };
    }

    /** Numero de hojas del To Do (las que tienen tareas o escritura, minimo 1). */
    int doneSheetCount() {
        return taskStore.doneSheetCount();
    }

    int todoSheetCount() {
        return TodoLayout.sheetCount(taskStore.pending(), occupancy(), store.maxIndex("todo_"));
    }

    /** Si la hoja existe ya (con contenido, o repartida por el To Do). */
    boolean sheetExists(PageRef p) {
        if (p.kind == PageRef.Kind.DONE) {
            return p.n <= taskStore.doneSheetCount();
        }
        return p.kind == PageRef.Kind.TODO ? p.n <= todoSheetCount() : store.exists(p.key());
    }

    /** Vuelve a leer y repintar la hoja actual (por ejemplo tras completar una tarea). */
    void refreshPage() {
        reload();
    }

    /** Activa o desactiva el lazo: con el lapiz se dibuja la curva en lugar de escribir. */
    /** Accion del boton lateral del lapiz: 0 nada, 1 lazo, 3 resaltar. */
    /** Modo al que se vuelve tras un refresco de zona (el mismo que usa el boton Refresco). */
    void setRestoreMode(ViwoodsEinkMode m) {
        areaRestore = m;
    }

    void setTool(int mode, int pen, int hl, boolean eraser) {
        synchronized (lock) {
            toolMode = mode == 3 ? 3 : 0;
            penLevel = Math.max(0, Math.min(4, pen));
            hlLevel = Math.max(0, Math.min(4, hl));
            eraserEnabled = eraser;
        }
    }

    void setSideAction(int a) {
        synchronized (lock) {
            sideAction = a;
        }
    }

    String penDiagnostics() {
        return penDiag + "\n\nLAZO (\u00faltimo)\n" + lassoDiag + "\n" + refreshDiag + "\n\nEventos de Android: " + sysDiag + "\nTeclas: " + keyDiag
                + "\nHover (lapiz en el aire): " + hoverEvents + " eventos, " + hoverWithButton
                + " con boton, ultimo estado de botones " + hoverLastButtons;
    }

    /** Boton del lapiz segun los eventos normales de Android (toque o lapiz en el aire). */
    private void noteButtons(MotionEvent e) {
        int b = e.getButtonState();
        sideHeld = (b & 0x66) != 0;
        sysDiag = "acci\u00f3n " + e.getActionMasked() + ", herramienta " + e.getToolType(0)
                + ", botones " + b;
    }

    /** Tecla del lapiz (algunos modelos envian el boton como tecla). */
    void noteKey(int code, boolean down) {
        String one = code + (down ? "\u2193" : "\u2191");
        keyDiag = "c\u00f3digo " + code + (down ? " pulsada" : " soltada") + "\n   \u00faltimas: " + keyLog;
        keyLog = (one + " " + keyLog).length() > 80 ? one : (one + " " + keyLog).trim();
        if (code >= 308 && code <= 310) {
            keyHeld = down;
        }
    }

    /** Refresco completo del menu del lazo, una sola vez, cuando el lapiz ya no esta sobre el panel. */
    private void refreshMenuNow(String why) {
        if (!menuNeedsRefresh) {
            return;
        }
        menuNeedsRefresh = false;
        main.removeCallbacks(menuFallbackRunnable);
        main.removeCallbacks(menuWatchRunnable);
        boolean show;
        synchronized (lock) {
            show = menuMode != 0;
        }
        if (show) {
            refreshDiag = "men\u00fa: refresco " + why + " a los "
                    + (System.currentTimeMillis() - menuShownMs) + " ms; eventos de lapiz cerca: "
                    + menuHoverCount + "; \u00faltimo hace "
                    + (System.currentTimeMillis() - lastHoverMs) + " ms";
            fullRefresh(areaRestore);
            menuRetries = 4;
            main.removeCallbacks(menuRetryRunnable);
            main.postDelayed(menuRetryRunnable, 1300L);
        }
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) {
            noteButtons(e);
            boolean sd = (e.getButtonState() & 0x66) != 0;
            long nowC = System.currentTimeMillis();
            if (sd && !prevSideDown) {
                sideDownMs = nowC;
                if (listener != null) {
                    listener.onSideButtonDown();
                }
            } else if (!sd && prevSideDown && listener != null) {
                if (penDownMs < sideDownMs && nowC - sideDownMs < 1500L) {
                    listener.onSideButtonClick();
                }
                listener.onSideButtonUp();
            }
            prevSideDown = sd;
            hoverEvents++;
            hoverLastButtons = e.getButtonState();
            if (e.getButtonState() != 0) {
                hoverWithButton++;
            }
            lastHoverMs = System.currentTimeMillis();
            menuHoverCount++;
            if (menuNeedsRefresh && e.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) {
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refreshMenuNow("al salir el l\u00e1piz");
                    }
                }, 1000L);
            }
        }
        return super.onGenericMotionEvent(e);
    }

    void setLassoMode(boolean on) {
        synchronized (lock) {
            lassoMode = on;
            lassoActive = false;
            lasso = null;
            strokeActive = false;
            current = null;
        }
    }

    private void selState() {
        final boolean has;
        synchronized (lock) {
            has = pendingSel != null;
        }
        main.post(new Runnable() {
            @Override
            public void run() {
                if (!has) {
                    resumeInk();
                }
                if (listener != null) {
                    listener.onSelectionState(has);
                }
            }
        });
    }

    private boolean uiTapDown;
    private float uiDownX;
    private float uiDownY;
    private volatile Rect uiRect;

    /** Zona (coordenadas de la vista) ocupada por la fila de acciones del lazo; null si no esta. */
    void setUiRect(Rect r) {
        uiRect = r == null ? null : new Rect(r);
    }

    private boolean uiHit(float x, float y) {
        Rect r = uiRect;
        return r != null && r.contains((int) x, (int) y);
    }

    private volatile boolean inkSuspended;
    private final Runnable suspendRunnable = new Runnable() {
        @Override
        public void run() {
            boolean go;
            synchronized (lock) {
                go = pendingSel != null && menuMode == 1 && !strokeActive && !lassoActive;
            }
            if (go && !inkSuspended) {
                // con la tinta parada el panel pinta la vista con el metodo normal de Android
                // (el mismo que muestra los dialogos al instante) y el menu sale sin esperar
                inkSuspended = true;
                stopInk();
                invalidate();
                // la parada de la tinta no es instantanea: se repinta de nuevo cuando ya ha terminado
                long[] waits = {250L, 700L, 1500L};
                for (long w : waits) {
                    postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (inkSuspended) {
                                invalidate();
                            }
                        }
                    }, w);
                }
            }
        }
    };

    private void resumeInk() {
        main.removeCallbacks(suspendRunnable);
        if (inkSuspended) {
            inkSuspended = false;
            startInk();
        }
    }

    private boolean menuPreviewed;
    private volatile boolean barMenu;

    /** Con el lazo de la barra activo, las acciones salen en la barra superior y no junto a la escritura. */
    void setBarMenu(boolean on) {
        barMenu = on;
    }

    private boolean prevSideDown;
    private long sideDownMs;
    private volatile long penDownMs;
    private float lassoMinClose;
    private boolean lassoCleaned;

    private Rect lassoEvent(ViwoodsInkEvent e) {
        if (e.actionType == ViwoodsInkAction.DOWN
                || (e.actionType == ViwoodsInkAction.MOVE && !lassoActive)) {
            lassoActive = true;
            lasso = new StrokeBuilder();
            lasso.add(e.x, e.y, e.pressure);
            lastX = e.x;
            lastY = e.y;
            lassoDist = 0f;
            lassoPts = 1;
            lassoMaxGapMs = 0L;
            lassoLastNs = System.nanoTime();
            menuPreviewed = false;
            lassoCleaned = false;
            lassoMinClose = Float.MAX_VALUE;
            main.removeCallbacks(showPendingRunnable);
            setDirty(e.x, e.y, e.x, e.y);
        } else if (e.actionType == ViwoodsInkAction.MOVE) {
            lasso.add(e.x, e.y, e.pressure);
            long nowNs = System.nanoTime();
            lassoMaxGapMs = Math.max(lassoMaxGapMs, (nowNs - lassoLastNs) / 1000000L);
            lassoLastNs = nowNs;
            lassoPts++;
            boolean wiped = false;
            if (pendingSel != null && !lassoCleaned && lasso.extent() > tapSlop) {
                // un lazo nuevo encima de una seleccion anterior: se quita la anterior (con el lapiz apoyado)
                lassoCleaned = true;
                pendingSel = null;
                menuMode = 0;
                menuRects.clear();
                menuKinds.clear();
                redrawLocked();
                wiped = true;
                selState();
            }
            dashLine(lastX, lastY, e.x, e.y);
            setDirty(lastX, lastY, e.x, e.y);
            float dens = getResources().getDisplayMetrics().density;
            if (wiped) {
                dirty.set(0, 0, getWidth(), getHeight());
            }
            if (lassoDist > 200f * dens) {
                lassoMinClose = Math.min(lassoMinClose,
                        (float) Math.hypot(e.x - lasso.firstX(), e.y - lasso.firstY()));
            }
            if (!barMenu && !menuPreviewed && lassoPts > 20 && lassoDist > 200f * dens
                    && Math.hypot(e.x - lasso.firstX(), e.y - lasso.firstY()) < 40f * dens) {
                // el lazo se esta cerrando: el menu se pinta YA, con el lapiz todavia apoyado
                // (el panel solo repinta de forma fiable mientras el lapiz toca)
                List<Stroke> early = Geometry.select(strokes, lasso.build(scale, offX, 0f));
                if (!early.isEmpty()) {
                    pendingSel = early;
                    menuMode = 1;
                    Rect ovEarly = drawPendingOverlay();
                    menuPreviewed = true;
                    if (ovEarly != null) {
                        dirty.union(ovEarly);
                    }
                    controller.requestFlush(); // al panel ya, con el lapiz todavia apoyado
                }
            }
            lastX = e.x;
            lastY = e.y;
        } else if (e.isUpOrCancel()) {
            if (lassoActive && lasso != null) {
                final StrokeBuilder b = lasso;
                b.add(e.x, e.y, e.pressure);
                if (b.extent() <= tapSlop && pendingSel == null && !uiHit(b.firstX(), b.firstY())) {
                    // un toque suelto con el lapiz en modo lazo no es un lazo: se descarta sin avisar
                    lassoActive = false;
                    lasso = null;
                    lassoDiag = "ultimo toque con el lapiz en modo lazo: " + lassoPts + " puntos, descartado";
                    redrawLocked();
                    dirty.set(Math.max(0, (int) b.firstX() - 24), Math.max(0, (int) b.firstY() - 24),
                            Math.min(getWidth(), (int) b.firstX() + 24), Math.min(getHeight(), (int) b.firstY() + 24));
                    return dirty;
                }
                if (b.extent() <= tapSlop && (pendingSel != null || uiHit(b.firstX(), b.firstY()))) {
                    // un toque con el lapiz sobre los botones de la seleccion
                    final float tx = b.firstX();
                    final float ty = b.firstY();
                    lassoActive = false;
                    lasso = null;
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            if (listener != null && listener.onUiTap(tx, ty)) {
                                return;
                            }
                            handleTap(tx, ty);
                        }
                    });
                    dirty.setEmpty();
                    return dirty;
                }
                dashLine(e.x, e.y, b.firstX(), b.firstY());
                setDirty(e.x, e.y, b.firstX(), b.firstY());
                lassoActive = false;
                lasso = null;
                pendingSel = null;
                menuMode = 0;
                menuRects.clear();
                menuKinds.clear();
                final boolean wasPreviewed = menuPreviewed;
                final float dens2 = getResources().getDisplayMetrics().density;
                final float endClose = (float) Math.hypot(e.x - b.firstX(), e.y - b.firstY());
                lassoClose = "\nmen\u00fa anticipado (lapiz apoyado): " + (wasPreviewed ? "SI" : "NO")
                        + "\nrecorrido del lazo: " + Math.round(lassoDist / dens2) + " dp (minimo 200)"
                        + "\nacercamiento minimo al inicio: "
                        + (lassoMinClose == Float.MAX_VALUE ? "sin datos" : Math.round(lassoMinClose / dens2) + " dp")
                        + " (maximo 40)\ndistancia al soltar: " + Math.round(endClose / dens2) + " dp";
                menuPreviewed = false;
                lassoUpNs = System.nanoTime();
                final long gapMs = lassoMaxGapMs;
                final int pts = lassoPts;
                final List<Stroke> sel = Geometry.select(strokes, b.build(scale, offX, 0f));
                final long selMs = (System.nanoTime() - lassoUpNs) / 1000000L;
                int total = 0;
                for (Stroke st : strokes) {
                    total += st.count;
                }
                final String base = "puntos del lazo: " + pts + "\npuntos de la hoja: " + total
                        + "\nselecci\u00f3n: " + selMs + " ms\nmayor pausa entre puntos: " + gapMs
                        + " ms\ntrazos elegidos: " + sel.size();
                lassoDiag = base + lassoClose + "\n(botones a\u00fan no dibujados)";
                if (sel.isEmpty()) {
                    selState();
                    // nada dentro: se quita la curva y se avisa
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            synchronized (lock) {
                                redrawLocked();
                            }
                            pushFullRefresh();
                            if (listener != null) {
                                listener.onLassoSelected(sel);
                            }
                        }
                    });
                } else {
                    // la seleccion queda guardada; se confirma con los botones de la barra (con el dedo)
                    pendingSel = sel;
                    lassoDiag = base + lassoClose + "\nselecci\u00f3n lista (men\u00fa junto a la escritura)";
                    selState();
                    // la curva del lazo se queda a la vista; el menu sale debajo de la seleccion
                    Rect ovUp = null;
                    if (!barMenu) {
                        menuMode = 1;
                        ovUp = drawPendingOverlay();
                        main.removeCallbacks(suspendRunnable);
                        main.postDelayed(suspendRunnable, 250L);
                    }
                    float[] lp = b.raw();
                    int ln = b.size();
                    float lx0 = Float.MAX_VALUE;
                    float ly0 = Float.MAX_VALUE;
                    float lx1 = -Float.MAX_VALUE;
                    float ly1 = -Float.MAX_VALUE;
                    for (int i = 0; i < ln; i++) {
                        lx0 = Math.min(lx0, lp[i * 3]);
                        lx1 = Math.max(lx1, lp[i * 3]);
                        ly0 = Math.min(ly0, lp[i * 3 + 1]);
                        ly1 = Math.max(ly1, lp[i * 3 + 1]);
                    }
                    dirty.set(Math.max(0, (int) lx0 - 6), Math.max(0, (int) ly0 - 6),
                            Math.min(getWidth(), (int) lx1 + 7), Math.min(getHeight(), (int) ly1 + 7));
                    if (ovUp != null) {
                        dirty.union(ovUp);
                    }
                }
            } else {
                dirty.setEmpty();
            }
        } else {
            dirty.setEmpty();
        }
        return dirty;
    }

    /** Linea a trazos (8 px si, 8 px no) para que se vea que se esta usando el lazo. */
    private void dashLine(float x0, float y0, float x1, float y1) {
        float len = (float) Math.hypot(x1 - x0, y1 - y0);
        float t = 0f;
        while (t < len) {
            float phase = lassoDist % 16f;
            boolean on = phase < 8f;
            float seg = Math.min(len - t, on ? 8f - phase : 16f - phase);
            if (seg < 0.01f) {
                seg = 0.01f;
            }
            if (on) {
                float a = t / len;
                float b2 = (t + seg) / len;
                bitmapCanvas.drawLine(x0 + (x1 - x0) * a, y0 + (y1 - y0) * a,
                        x0 + (x1 - x0) * b2, y0 + (y1 - y0) * b2, lassoPaint);
            }
            t += seg;
            lassoDist += seg;
        }
    }

    /**
     * Fuerza el refresco de una zona dentro de una sesion de escritura (beginStroke / endStroke),
     * que es la unica forma en que el sistema de tinta la pinta sin esperar a un toque.
     */
    private void refreshArea(Rect r) {
        final Rect area = new Rect(r);
        if (controller.isRunning() && !area.isEmpty()) {
            // igual que el boton Refresco: modo GC, repintar y volver al modo de escritura
            removeCallbacks(restoreRunnable);
            pendingRestore = areaRestore;
            controller.setDisplayMode(ViwoodsEinkMode.GC);
            renderInSession(area, "1.\u00ba");
            postDelayed(restoreRunnable, RESTORE_DELAY_MS);
        }
        invalidate();
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                renderInSession(area, "2.\u00ba");
            }
        }, 150L);
    }

    private void renderInSession(Rect area, String label) {
        synchronized (lock) {
            if (strokeActive || lassoActive) {
                return;
            }
        }
        if (!controller.isRunning() || area.isEmpty()) {
            return;
        }
        boolean began = controller.beginStroke();
        ViwoodsInkRenderResult res = controller.renderNow(area);
        boolean ended = controller.endStroke();
        refreshDiag = label + " refresco: inicio " + began + ", "
                + (res == null ? "sin resultado" : res.status + (res.detail.isEmpty() ? "" : " (" + res.detail + ")"))
                + ", fin " + ended;
    }

    /** Hay una seleccion de lazo esperando confirmacion. */
    boolean hasPending() {
        synchronized (lock) {
            return pendingSel != null;
        }
    }

    // ------------------------------------------------------------------ acciones del lazo

    /** Trazos de la seleccion que no son escritura de una tarea (esos no se tocan). Bajo lock. */
    private List<Stroke> editableSelection() {
        List<Stroke> out = new ArrayList<>();
        if (pendingSel == null) {
            return out;
        }
        List<Task> pt = protectedTasks();
        for (Stroke s : pendingSel) {
            if (strokes.contains(s) && !isProtected(s, pt)) {
                out.add(s);
            }
        }
        return out;
    }

    /** Borra la escritura seleccionada. Devuelve cuantos trazos se han quitado. */
    int deleteSelection() {
        int n;
        boolean empty;
        synchronized (lock) {
            List<Stroke> sel = editableSelection();
            ArrayList<Stroke> rs = new ArrayList<>();
            ArrayList<Integer> ri = new ArrayList<>();
            for (int i = 0; i < strokes.size(); i++) {
                if (sel.contains(strokes.get(i))) {
                    rs.add(strokes.get(i));
                    ri.add(i);
                }
            }
            n = rs.size();
            pendingSel = null;
            if (n > 0) {
                for (int i = strokes.size() - 1; i >= 0; i--) {
                    if (rs.contains(strokes.get(i))) {
                        strokes.remove(i);
                    }
                }
                hist.add(new Object[] {rs, ri});
            }
            redrawLocked();
            empty = strokes.isEmpty() && checks == 0L;
        }
        selState();
        if (n > 0) {
            if (empty) {
                dropEmptyPage();
            } else {
                scheduleSave();
                notifyState();
            }
        }
        return n;
    }

    /** Copia la seleccion (normalizada) y la deja de seleccionar. null si no hay seleccion. */
    Task copySelection() {
        synchronized (lock) {
            if (pendingSel == null || pendingSel.isEmpty()) {
                return null;
            }
            Task clip = Task.fromStrokes(0L, pendingSel, "", 0L);
            pendingSel = null;
            redrawLocked();
            return clip;
        }
    }

    /** Levanta la seleccion para colocarla donde se toque. false si no hay nada movible. */
    boolean beginMove() {
        synchronized (lock) {
            List<Stroke> sel = editableSelection();
            if (sel.isEmpty()) {
                return false;
            }
            Task clip = Task.fromStrokes(0L, sel, "", 0L);
            placeStrokes = clip.strokes;
            placeW = clip.w;
            placeH = clip.h;
            placeOrigin = sel;
            placeDownX = Float.NaN;
            pendingSel = null;
            redrawLocked();
            return true;
        }
    }

    /** Prepara pegar lo copiado: se colocara donde se toque con el lapiz. */
    void beginPaste(Task clip) {
        synchronized (lock) {
            pendingSel = null;
            placeStrokes = clip.strokes;
            placeW = clip.w;
            placeH = clip.h;
            placeOrigin = null;
            placeDownX = Float.NaN;
            redrawLocked();
        }
    }

    boolean isPlacing() {
        synchronized (lock) {
            return placeStrokes != null;
        }
    }

    void cancelPlace() {
        synchronized (lock) {
            placeStrokes = null;
            placeOrigin = null;
        }
    }

    private boolean outsideGesture;
    private long outsideLastMs;
    private boolean placeFinishPending;
    private final Rect placeZone = new Rect();

    private Rect placeEvent(ViwoodsInkEvent e) {
        dirty.setEmpty();
        if (e.x < 0 || e.y < 0 || e.x >= getWidth() || e.y >= getHeight()) {
            return dirty; // un toque sobre la barra no coloca nada
        }
        if (!e.isUpOrCancel() && placeStrokes != null) {
            // se coloca en el mismo instante en que el lapiz toca: el panel pinta con el lapiz apoyado
            Rect z = placeNow((e.x - offX) / scale, e.y / scale);
            if (z != null && !z.isEmpty()) {
                dirty.set(z);
                placeZone.set(z);
                placeFinishPending = true; // al levantar el lapiz se guarda y se repinta la zona
                controller.requestFlush();
            }
        }
        return dirty;
    }

    /** Deja la escritura (movida o pegada) centrada en el punto, en unidades de pagina. */
    private boolean placeEmpty;

    private void placeAt(float cx, float cy) {
        if (placeNow(cx, cy) != null) {
            finishPlace();
        }
    }

    /** Coloca el contenido ya (hilo del lapiz o principal). Devuelve la zona a repintar, en la vista. */
    private Rect placeNow(float cx, float cy) {
        synchronized (lock) {
            if (placeStrokes == null) {
                return null;
            }
            float ox = Math.max(0f, Math.min(pageW - placeW, cx - placeW / 2f));
            float oy = Math.max(0f, Math.min(StrokeRenderer.PAGE_H - placeH, cy - placeH / 2f));
            ArrayList<Stroke> added = new ArrayList<>();
            for (Stroke s : placeStrokes) {
                float[] p = new float[s.count * 3];
                for (int i = 0; i < s.count; i++) {
                    p[i * 3] = s.pts[i * 3] + ox;
                    p[i * 3 + 1] = s.pts[i * 3 + 1] + oy;
                    p[i * 3 + 2] = s.pts[i * 3 + 2];
                }
                added.add(new Stroke(p, s.count));
            }
            ArrayList<Stroke> rs = new ArrayList<>();
            ArrayList<Integer> ri = new ArrayList<>();
            if (placeOrigin != null) {
                for (int i = 0; i < strokes.size(); i++) {
                    if (placeOrigin.contains(strokes.get(i))) {
                        rs.add(strokes.get(i));
                        ri.add(i);
                    }
                }
                for (int i = strokes.size() - 1; i >= 0; i--) {
                    if (rs.contains(strokes.get(i))) {
                        strokes.remove(i);
                    }
                }
            }
            Rect zone = new Rect();
            boolean first = true;
            for (List<Stroke> grp : java.util.Arrays.asList(rs, added)) {
                for (Stroke st : grp) {
                    for (int i = 0; i < st.count; i++) {
                        int x = (int) (st.pts[i * 3] * scale + offX);
                        int y = (int) (st.pts[i * 3 + 1] * scale);
                        if (first) {
                            zone.set(x, y, x + 1, y + 1);
                            first = false;
                        } else {
                            zone.union(x, y);
                        }
                    }
                }
            }
            zone.inset(-24, -24);
            zone.intersect(0, 0, getWidth(), getHeight());
            strokes.addAll(added);
            hist.add(new Object[] {added, rs, ri});
            placeStrokes = null;
            placeOrigin = null;
            redrawLocked();
            placeEmpty = strokes.isEmpty() && checks == 0L;
            return zone;
        }
    }

    private void finishPlace() {
        if (placeEmpty) {
            dropEmptyPage();
        } else {
            scheduleSave();
            pushFullRefresh();
            notifyState();
        }
    }

    /** Devuelve la seleccion pendiente (o null), la olvida y repinta el bitmap sin la curva del lazo. */
    List<Stroke> takePending() {
        List<Stroke> sel;
        synchronized (lock) {
            sel = pendingSel;
            pendingSel = null;
            redrawLocked();
        }
        selState();
        return sel;
    }

    /** Quita trazos concretos de la hoja (la tarea ya vive en su fila de la lista). */
    void removeStrokes(List<Stroke> rm) {
        synchronized (lock) {
            strokes.removeAll(rm);
            hist.clear();
            redrawLocked();
        }
        saveNow(); // guarda ya: refreshPage() recarga la hoja desde el almacen
        notifyState();
    }

    /** Arrastre de una tarea del To Do: la mueve tantos puestos como filas haya recorrido el dedo. */
    private boolean dragRow(float x, float y, float dy) {
        Hotspot drag = null;
        synchronized (lock) {
            for (Hotspot h : hotspots) {
                if (h.move >= Hotspot.DRAG && h.contains(x, y)) {
                    drag = h;
                    break;
                }
            }
        }
        if (drag == null) {
            return false;
        }
        boolean todo = ref.kind == PageRef.Kind.TODO;
        float rowH = todo ? TodoLayout.ROW_H : Templates.DAY_HOUR / 2f;
        int steps = Math.round(dy / (rowH * scale));
        int row = drag.move - Hotspot.DRAG;
        float upY = y + dy;
        float listTop = (106f - 12f - Templates.HS) * scale;
        float listBottom = (106f + TodoLayout.ROW_H * (TodoLayout.ROWS - 1) + 20f - Templates.HS) * scale;
        if (todo && upY < listTop) {
            steps = Math.min(steps, -(row + 1)); // soltada por encima de la lista: a la hoja anterior
        } else if (todo && upY > listBottom) {
            steps = Math.max(steps, TodoLayout.ROWS - row); // por debajo: a la hoja siguiente
        }
        if (steps != 0 && listener != null) {
            listener.onMoveTask(drag.taskId, steps);
        }
        return true;
    }

    /** Quita la seleccion pendiente y repinta (hilo principal). */
    private void clearPending() {
        synchronized (lock) {
            if (pendingSel == null) {
                return;
            }
            pendingSel = null;
            menuMode = 0;
            redrawLocked();
        }
        selState();
        pushFullRefresh();
    }

    /** Menu contextual de iconos pequenos: junto a la seleccion (modo 1) o en el punto de "pegar" (modo 2). */
    private Rect drawPendingOverlay() {
        menuRects.clear();
        menuKinds.clear();
        if (bitmapCanvas == null || bitmap == null) {
            return null;
        }
        float d = getResources().getDisplayMetrics().density;
        float bs = 36f * d; // tamano de cada boton
        float pad = 4f * d;
        float minX;
        float maxX;
        float minY;
        float maxY;
        if (menuMode == 1 && pendingSel != null) {
            minX = Float.MAX_VALUE;
            maxX = -Float.MAX_VALUE;
            minY = Float.MAX_VALUE;
            maxY = -Float.MAX_VALUE;
            for (Stroke st : pendingSel) {
                for (int i = 0; i < st.count; i++) {
                    float x = st.pts[i * 3] * scale + offX;
                    float y = st.pts[i * 3 + 1] * scale;
                    minX = Math.min(minX, x);
                    maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
            }
            menuKinds.add(IconButton.TASK);
            menuKinds.add(IconButton.TRASH);
            menuKinds.add(IconButton.MOVE);
            menuKinds.add(IconButton.COPY);
            menuKinds.add(IconButton.CROSS);
        } else if (menuMode == 2) {
            minX = pasteX;
            maxX = pasteX;
            minY = pasteY - bs / 2f;
            maxY = pasteY - bs / 2f;
            menuKinds.add(IconButton.PASTE);
        } else {
            return null;
        }
        menuLine.setStyle(Paint.Style.STROKE);
        menuLine.setStrokeCap(Paint.Cap.ROUND);
        menuLine.setStrokeJoin(Paint.Join.ROUND);
        menuLine.setStrokeWidth(1.8f * d);
        menuLine.setColor(Color.BLACK);
        menuFill.setStyle(Paint.Style.FILL);
        if (menuMode == 1) {
            // marco punteado ligero de la seleccion
            menuLine.setPathEffect(new android.graphics.DashPathEffect(new float[] {8f, 6f}, 0f));
            bitmapCanvas.drawRect(minX - 8f, minY - 8f, maxX + 8f, maxY + 8f, menuLine);
            menuLine.setPathEffect(null);
        }
        int n = menuKinds.size();
        float w = n * bs + 2 * pad;
        float h = bs + 2 * pad;
        float x0 = Math.max(6f, Math.min(bitmap.getWidth() - w - 6f, (minX + maxX) / 2f - w / 2f));
        float y0 = maxY + 14f;
        if (y0 + h > bitmap.getHeight() - 6f) {
            y0 = Math.max(6f, minY - h - 14f);
        }
        menuFill.setColor(Color.WHITE);
        bitmapCanvas.drawRoundRect(x0, y0, x0 + w, y0 + h, 8f * d, 8f * d, menuFill);
        bitmapCanvas.drawRoundRect(x0, y0, x0 + w, y0 + h, 8f * d, 8f * d, menuLine);
        menuFill.setColor(Color.BLACK);
        for (int i = 0; i < n; i++) {
            float bx = x0 + pad + i * bs;
            menuRects.add(new RectF(bx, y0 + pad, bx + bs, y0 + pad + bs));
            IconButton.drawIcon(bitmapCanvas, menuKinds.get(i), bx + bs / 2f, y0 + pad + bs / 2f,
                    bs * 0.3f, d, menuLine, menuFill, menuPath, menuOval, -1, 0, false, false);
        }
        return new Rect(Math.max(0, (int) Math.min(minX - 12f, x0) - 2),
                Math.max(0, (int) Math.min(minY - 12f, y0) - 2),
                Math.min(bitmap.getWidth(), (int) Math.max(maxX + 12f, x0 + w) + 2),
                Math.min(bitmap.getHeight(), (int) Math.max(maxY + 12f, y0 + h) + 2));
    }

    /** Indice del icono del menu tocado en (x, y), o -1. Bajo lock. */
    private int menuIndexAt(float x, float y) {
        for (int i = 0; i < menuRects.size(); i++) {
            RectF r = menuRects.get(i);
            if (r.left - 4f <= x && x <= r.right + 4f && r.top - 4f <= y && y <= r.bottom + 4f) {
                return i;
            }
        }
        return -1;
    }

    /** Cierra el menu contextual y repinta (hilo principal). */
    private void closeMenu() {
        synchronized (lock) {
            menuMode = 0;
            menuRects.clear();
            menuKinds.clear();
            pendingSel = null;
            redrawLocked();
        }
        fullRefresh(areaRestore);
    }

    /** Acciones de la fila del lazo (hilo principal): tarea, borrar, mover, copiar, pegar. */
    void lassoAction(int kind) {
        if (kind == IconButton.PASTE) {
            startPaste();
            return;
        }
        if (!hasPending()) {
            if (listener != null) {
                listener.onNotice("Haz primero un lazo alrededor de lo escrito");
            }
            return;
        }
        if (kind == IconButton.TASK) {
            if (listener != null) {
                listener.onCreateTask();
            }
        } else if (kind == IconButton.TRASH) {
            int n = deleteSelection();
            if (n == 0 && listener != null) {
                listener.onNotice("Esa escritura es una tarea y no se borra");
            }
            actionDone(n > 0, false);
            actionRefresh();
        } else if (kind == IconButton.MOVE) {
            boolean ok = beginMove();
            if (listener != null) {
                listener.onNotice(ok ? "Toca con el l\u00e1piz donde quieres dejarlo"
                        : "Esa escritura es una tarea y no se mueve");
            }
            actionDone(ok, true);
            fullRefresh(areaRestore); // un solo refresco: el siguiente toque ya coloca
        } else if (kind == IconButton.COPY) {
            Task c = copySelection();
            if (c != null) {
                synchronized (lock) {
                    clip = c;
                }
                if (listener != null) {
                    listener.onNotice("Copiado. Para pegar, mant\u00e9n el dedo pulsado donde quieras dejarlo");
                }
            }
            actionDone(c != null, false);
            actionRefresh();
        }
        selState();
    }

    private void actionDone(final boolean ok, final boolean keepPlace) {
        if (!ok) {
            return;
        }
        main.post(new Runnable() {
            @Override
            public void run() {
                if (listener != null) {
                    listener.onLassoActionDone(keepPlace);
                }
            }
        });
    }

    /** Refresco tras una accion del lazo: ahora y otra vez a los 1,4 s (el panel ignora a veces el primero). */
    private void actionRefresh() {
        fullRefresh(areaRestore);
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                fullRefresh(areaRestore);
            }
        }, 1400L);
    }

    /** Pegar lo copiado: el siguiente toque con el lapiz lo deja centrado ahi. */
    void startPaste() {
        boolean ok;
        synchronized (lock) {
            ok = clip != null;
            if (ok) {
                pendingSel = null;
                placeStrokes = clip.strokes;
                placeW = clip.w;
                placeH = clip.h;
                placeOrigin = null;
                placeDownX = Float.NaN;
            }
        }
        if (listener != null) {
            listener.onNotice(ok ? "Toca con el l\u00e1piz donde quieres pegarlo" : "No hay nada copiado");
        }
    }

    /** Un toque en el menu contextual: ejecuta la accion y el menu desaparece. */
    private boolean menuTap(float x, float y) {
        boolean used = menuTapInner(x, y);
        if (used) {
            // con la tinta aun parada, Android pinta el cambio al instante; la tinta vuelve despues
            invalidate();
            main.removeCallbacks(suspendRunnable);
            if (placeStrokes != null) {
                resumeInk(); // mover/pegar: hace falta la tinta ya para el siguiente toque
            } else {
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        resumeInk();
                    }
                }, 500L);
            }
        }
        return used;
    }

    private boolean menuTapInner(float x, float y) {
        int kind = -1;
        int mode;
        synchronized (lock) {
            mode = menuMode;
            if (mode == 0) {
                return false;
            }
            int i = menuIndexAt(x, y);
            if (i >= 0) {
                kind = menuKinds.get(i);
            }
        }
        if (kind < 0) {
            closeMenu(); // un toque fuera: se cierra
            return true;
        }
        if (kind == IconButton.PASTE) {
            float px;
            float py;
            synchronized (lock) {
                px = pasteX;
                py = pasteY;
                menuMode = 0;
                menuRects.clear();
                menuKinds.clear();
                if (clip != null) {
                    placeStrokes = clip.strokes;
                    placeW = clip.w;
                    placeH = clip.h;
                    placeOrigin = null;
                }
            }
            placeAt((px - offX) / scale, py / scale);
            return true;
        }
        if (kind == IconButton.TASK) {
            synchronized (lock) {
                menuMode = 0;
                menuRects.clear();
                menuKinds.clear();
            }
            if (listener != null) {
                listener.onCreateTask();
            }
            return true;
        }
        if (kind == IconButton.TRASH) {
            int n = deleteSelection();
            synchronized (lock) {
                menuMode = 0;
            }
            if (n == 0 && listener != null) {
                listener.onNotice("Esa escritura es una tarea y no se borra");
            }
            fullRefresh(areaRestore);
            return true;
        }
        if (kind == IconButton.MOVE) {
            boolean ok = beginMove();
            synchronized (lock) {
                menuMode = 0;
            }
            if (listener != null) {
                listener.onNotice(ok ? "Toca con el l\u00e1piz donde quieres dejarlo"
                        : "Esa escritura es una tarea y no se mueve");
            }
            fullRefresh(areaRestore);
            return true;
        }
        if (kind == IconButton.COPY) {
            Task c = copySelection();
            synchronized (lock) {
                menuMode = 0;
                if (c != null) {
                    clip = c;
                }
            }
            if (listener != null) {
                listener.onNotice("Copiado. Para pegar: toque largo con el dedo en un hueco");
            }
            fullRefresh(areaRestore);
            return true;
        }
        closeMenu(); // cancelar
        return true;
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
        if (menuTap(x, y)) {
            return;
        }
        if (hasPending()) {
            clearPending();
            return;
        }
        Hotspot h;
        synchronized (lock) {
            h = hotspotAt(x, y);
        }
        if (h == null) {
            return;
        }
        if (h.move >= Hotspot.DRAG) {
            return; // solo sirve para arrastrar
        }
        if (h.taskId >= 0L && h.move != 0) {
            if (listener != null) {
                listener.onMoveTask(h.taskId, h.move);
            }
        } else if (h.taskId >= 0L) {
            if (listener != null) {
                if (ref != null && ref.kind == PageRef.Kind.DONE) {
                    listener.onReopenTask(h.taskId);
                } else {
                    listener.onCompleteTask(h.taskId);
                }
            }
        } else if (h.toggle >= 0) {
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
            PageRef tgt = h.target;
            if (skipEmpty && ref != null && tgt.kind == ref.kind && !tgt.equals(ref)
                    && ref.kind != PageRef.Kind.TODO && ref.kind != PageRef.Kind.NOTES) {
                tgt = shiftedWithInk(ref, tgt.date.isAfter(ref.date) ? 1 : -1);
                if (tgt == null) {
                    noMoreInk();
                    return;
                }
            }
            flushSave();
            listener.onNavigate(tgt);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        lastActivityMs = System.currentTimeMillis();
        // Solo el dedo: el lapiz llega por el canal de tinta y se trata alli.
        if (e.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) {
            noteButtons(e);
            if (placeStrokes != null && e.getActionMasked() == MotionEvent.ACTION_DOWN
                    && ref != null && ref.inkable()) {
                // la tinta aun no esta lista (o esta parada): el toque llega por Android y tambien coloca
                placeAt((e.getX() - offX) / scale, e.getY() / scale);
                return true;
            }
            if (inkSuspended && e.getActionMasked() == MotionEvent.ACTION_UP) {
                // tinta parada mientras se ve el menu: un toque del lapiz acciona el menu o lo cierra
                handleTap(e.getX(), e.getY());
                resumeInk();
            }
            return true;
        }
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (menuNeedsRefresh) {
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refreshMenuNow("al tocar con el dedo");
                    }
                }, 150L);
            }
            longFired = false;
            main.removeCallbacks(longPressRunnable);
            if (clip != null) {
                main.postDelayed(longPressRunnable, 550L);
            }
            downX = e.getX();
            downY = e.getY();
            lastCx = downX;
            lastCy = downY;
            maxPointers = 1;
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            main.removeCallbacks(longPressRunnable);
            maxPointers = Math.max(maxPointers, e.getPointerCount());
            downX = centroidX(e);
            downY = centroidY(e);
            lastCx = downX;
            lastCy = downY;
        } else if (action == MotionEvent.ACTION_MOVE) {
            lastCx = centroidX(e);
            lastCy = centroidY(e);
            if (Math.hypot(lastCx - downX, lastCy - downY) > tapSlop) {
                main.removeCallbacks(longPressRunnable);
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            main.removeCallbacks(longPressRunnable);
        } else if (action == MotionEvent.ACTION_UP) {
            main.removeCallbacks(longPressRunnable);
            if (longFired) {
                longFired = false;
                return true; // el toque largo ya mostro el menu "Pegar"
            }
            if (maxPointers >= 2) {
                // Dos dedos hacia arriba/abajo: hoja anterior/siguiente (notas o To Do).
                float dx = lastCx - downX;
                float dy = lastCy - downY;
                if (Math.abs(dy) >= swipeMin && Math.abs(dy) > Math.abs(dx) * 1.5f) {
                    swipe(dy < 0f, false);
                }
                return true;
            }
            float dx = e.getX() - downX;
            float dy = e.getY() - downY;
            float ax = Math.abs(dx);
            float ay = Math.abs(dy);
            if (ax < tapSlop && ay < tapSlop) {
                handleTap(e.getX(), e.getY());
                performClick();
            } else if (ay >= tapSlop * 2f && ay > ax * 1.5f && ref != null
                    && (ref.kind == PageRef.Kind.TODO || ((ref.kind == PageRef.Kind.DAY
                    || ref.kind == PageRef.Kind.WEEK) && Templates.styleUsesTasks(templates.style())))
                    && dragRow(downX, downY, dy)) {
                // arrastre vertical de una tarea: ya movida
            } else if (ax >= swipeMin && ax > ay * 1.5f) {
                swipe(dx < 0f, true);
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
        main.removeCallbacks(showPendingRunnable);
        resumeInk();
        synchronized (lock) {
            pendingSel = null;
        }
        PageRef target = null;
        if (horizontal && (ref.kind == PageRef.Kind.YEAR || ref.kind == PageRef.Kind.MONTH
                || ref.kind == PageRef.Kind.WEEK || ref.kind == PageRef.Kind.DAY)) {
            if (skipEmpty) {
                target = shiftedWithInk(ref, forward ? 1 : -1);
                if (target == null) {
                    noMoreInk();
                }
            } else {
                target = ref.shifted(forward ? 1 : -1);
            }
        } else {
            target = forward ? ref.nextSheet() : ref.prevSheet();
            if (forward && target != null && !sheetExists(target) && !hasContent()) {
                target = null;
            }
        }
        if (target != null) {
            flushSave();
            listener.onNavigate(target);
        }
    }

    private float lastCx;
    private float lastCy;
    private int maxPointers;

    private static float centroidX(MotionEvent e) {
        float sum = 0f;
        for (int i = 0; i < e.getPointerCount(); i++) {
            sum += e.getX(i);
        }
        return sum / e.getPointerCount();
    }

    private static float centroidY(MotionEvent e) {
        float sum = 0f;
        for (int i = 0; i < e.getPointerCount(); i++) {
            sum += e.getY(i);
        }
        return sum / e.getPointerCount();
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
        lastActivityMs = System.currentTimeMillis();
        synchronized (lock) {
            if (bitmapCanvas == null) {
                return null;
            }
            penDiag = "Herramienta: " + event.toolType + " (2 = l\u00e1piz)\nBot\u00f3n (estado): "
                    + event.buttonState + "\nBot\u00f3n (acci\u00f3n): " + event.actionButton;
            if (placeFinishPending && event.isUpOrCancel()) {
                // el toque que coloco el contenido termina: se guarda y se repinta la zona
                placeFinishPending = false;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        finishPlace();
                    }
                });
                dirty.set(placeZone);
                return dirty;
            }
            // un toque del lapiz fuera de la hoja (la barra de botones) no es escritura ni lazo:
            // lo atiende Android, y aqui no debe borrar la seleccion ni dejar trazos
            boolean inside = event.x >= 0 && event.y >= 0 && event.x < getWidth() && event.y < getHeight()
                    && !uiHit(event.x, event.y); // la fila de acciones del lazo tambien es de Android
            long nowO = System.currentTimeMillis();
            // el toque nuevo puede llegar sin DOWN (o sin que llegue el UP del toque anterior fuera de la hoja):
            // si pasa un momento sin eventos fuera, se considera un gesto nuevo
            // el lugar donde EMPIEZA el gesto (DOWN) se decide siempre, tambien con el lazo apagado:
            // si no, un toque con el lapiz en el boton de lazo empezaba como escritura y el clic de Android
            // cambiaba el modo a mitad del gesto, y los MOVE siguientes abrian un lazo sobre la barra
            if (event.actionType == ViwoodsInkAction.DOWN || (outsideGesture && nowO - outsideLastMs > 250L)) {
                outsideGesture = !inside;
            }
            if (outsideGesture) {
                outsideLastMs = nowO;
                if (event.isUpOrCancel()) {
                    outsideGesture = false;
                }
                dirty.setEmpty();
                return dirty;
            }
            if (event.actionType == ViwoodsInkAction.DOWN) {
                penDownMs = System.currentTimeMillis();
            }
            if (event.actionType == ViwoodsInkAction.DOWN || (!strokeActive && !lassoActive)) {
                int m = toolMode;
                boolean button = (event.buttonState & 0x66) != 0 || (event.actionButton & 0x66) != 0
                        || sideHeld || keyHeld;
                if (button && sideAction != 0) {
                    m = sideAction;
                } else if (!button && eraserEnabled && event.toolType == 4) {
                    m = 4;
                }
                penMode = m;
            }
            if (placeStrokes != null && ref != null && ref.inkable()) {
                return placeEvent(event);
            }
            if (menuMode != 0 && ref != null && ref.inkable()) {
                // el lapiz sobre el menu contextual: un toque lo acciona (no escribe)
                if (event.actionType == ViwoodsInkAction.DOWN && menuIndexAt(event.x, event.y) >= 0) {
                    menuTapDown = true;
                    menuDownX = event.x;
                    menuDownY = event.y;
                }
                if (menuTapDown) {
                    if (event.isUpOrCancel()) {
                        menuTapDown = false;
                        final float mx = menuDownX;
                        final float my = menuDownY;
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                menuTap(mx, my);
                            }
                        });
                    }
                    dirty.setEmpty();
                    return dirty;
                }
            }
            if (penMode != 1 && !lassoMode) {
                if (event.actionType == ViwoodsInkAction.DOWN && pendingSel != null
                        && uiHit(event.x, event.y)) {
                    uiTapDown = true;
                    uiDownX = event.x;
                    uiDownY = event.y;
                }
                if (uiTapDown) {
                    if (event.isUpOrCancel()) {
                        uiTapDown = false;
                        final float ux = uiDownX;
                        final float uy = uiDownY;
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                if (listener != null) {
                                    listener.onUiTap(ux, uy);
                                }
                            }
                        });
                    }
                    dirty.setEmpty();
                    return dirty;
                }
            }
            if (ref != null && ref.inkable()) {
                if (penMode == 1 || lassoMode) {
                    return lassoEvent(event);
                }
                if (penMode == 4) {
                    return eraseEvent(event);
                }
            }
            boolean draw = ref != null && ref.inkable();
            if (event.actionType == ViwoodsInkAction.DOWN && (menuMode != 0 || pendingSel != null)) {
                menuMode = 0;
                pendingSel = null;
                selState();
                menuRects.clear();
                menuKinds.clear();
            }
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

    /** Presion a guardar: negativa si el trazo es un resaltado. */
    private float pr(ViwoodsInkEvent e) {
        if (penMode == 3) {
            return StrokeRenderer.HIGHLIGHT - hlLevel;
        }
        return Math.max(0f, Math.min(1f, e.pressure)) + 10f * penLevel;
    }

    /** Borrador del boton superior del lapiz: quita los trazos que toca. */
    private Rect eraseEvent(ViwoodsInkEvent e) {
        dirty.setEmpty();
        if (e.isUpOrCancel() || strokes.isEmpty()) {
            if (eraseHas) {
                // al levantar el lapiz se vuelve a refrescar todo lo borrado en el gesto
                dirty.set(eraseUnion);
                eraseHas = false;
            }
            return dirty;
        }
        float px = (e.x - offX) / scale;
        float py = e.y / scale;
        float r = 16f / scale;
        int removed = 0;
        List<Task> pt = protectedTasks();
        ArrayList<Stroke> remStrokes = new ArrayList<>();
        ArrayList<Integer> remIdx = new ArrayList<>();
        float l = Float.MAX_VALUE;
        float t = Float.MAX_VALUE;
        float rt = -Float.MAX_VALUE;
        float b = -Float.MAX_VALUE;
        for (int k = strokes.size() - 1; k >= 0; k--) {
            Stroke s = strokes.get(k);
            if (!touchesPoint(s, px, py, r) || isProtected(s, pt)) {
                continue;
            }
            for (int i = 0; i < s.count; i++) {
                l = Math.min(l, s.pts[i * 3]);
                rt = Math.max(rt, s.pts[i * 3]);
                t = Math.min(t, s.pts[i * 3 + 1]);
                b = Math.max(b, s.pts[i * 3 + 1]);
            }
            strokes.remove(k);
            remStrokes.add(s);
            remIdx.add(k);
            removed++;
        }
        if (removed > 0) {
            hist.add(new Object[] {remStrokes, remIdx});
            if (hist.size() > 300) {
                hist.remove(0);
            }
            int pad = 30;
            dirty.set(Math.max(0, (int) (l * scale + offX) - pad),
                    Math.max(0, (int) (t * scale) - pad),
                    Math.min(getWidth(), (int) (rt * scale + offX) + pad),
                    Math.min(getHeight(), (int) (b * scale) + pad));
            redrawRegionLocked(dirty);
            if (eraseHas) {
                eraseUnion.union(dirty);
            } else {
                eraseUnion.set(dirty);
                eraseHas = true;
            }
            main.post(strokeCommitted);
        }
        return dirty;
    }

    private static boolean touchesPoint(Stroke s, float px, float py, float r) {
        float[] a = s.pts;
        for (int i = 0; i < s.count; i++) {
            float x1 = a[i * 3];
            float y1 = a[i * 3 + 1];
            float x2 = i + 1 < s.count ? a[(i + 1) * 3] : x1;
            float y2 = i + 1 < s.count ? a[(i + 1) * 3 + 1] : y1;
            float dx = x2 - x1;
            float dy = y2 - y1;
            float len2 = dx * dx + dy * dy;
            float u = len2 == 0f ? 0f : Math.max(0f, Math.min(1f, ((px - x1) * dx + (py - y1) * dy) / len2));
            float cx = x1 + u * dx - px;
            float cy = y1 + u * dy - py;
            if (cx * cx + cy * cy <= r * r) {
                return true;
            }
        }
        return false;
    }

    private void beginStroke(ViwoodsInkEvent e, boolean draw) {
        strokeActive = true;
        current = new StrokeBuilder();
        current.add(e.x, e.y, pr(e));
        lastX = e.x;
        lastY = e.y;
        hlLive = draw && penMode == 3 && bitmap != null;
        if (hlLive) {
            if (hlBase == null || hlBase.getWidth() != bitmap.getWidth()
                    || hlBase.getHeight() != bitmap.getHeight()) {
                hlBase = Bitmap.createBitmap(bitmap.getWidth(), bitmap.getHeight(),
                        Bitmap.Config.ARGB_8888);
                hlBaseCanvas = new Canvas(hlBase);
            }
            hlBaseCanvas.drawBitmap(bitmap, 0f, 0f, null);
        }
        if (draw) {
            setDirty(e.x, e.y, e.x, e.y);
        } else {
            dirty.setEmpty();
        }
    }

    private void extendStroke(ViwoodsInkEvent e, boolean draw) {
        if (current != null) {
            current.add(e.x, e.y, pr(e));
        }
        if (draw && hlLive) {
            float hw = StrokeRenderer.highlightWidth(hlLevel) / 2f + 2f;
            int l = Math.max(0, (int) Math.floor(Math.min(lastX, e.x) - hw));
            int t = Math.max(0, (int) Math.floor(Math.min(lastY, e.y) - hw));
            int r = Math.min(getWidth(), (int) Math.ceil(Math.max(lastX, e.x) + hw));
            int b = Math.min(getHeight(), (int) Math.ceil(Math.max(lastY, e.y) + hw));
            if (r > l && b > t) {
                hlRect.set(l, t, r, b);
                bitmapCanvas.save();
                bitmapCanvas.clipRect(hlRect);
                bitmapCanvas.drawBitmap(hlBase, hlRect, hlRect, null);
                StrokeRenderer.highlightPolyline(hlPath, current.raw(), current.size(), 1f, 0f, 0f);
                StrokeRenderer.drawHighlightPath(bitmapCanvas, hlPath, pr(e));
                bitmapCanvas.restore();
                dirty.set(l, t, r, b);
            } else {
                dirty.setEmpty();
            }
        } else if (draw) {
            StrokeRenderer.drawSegment(bitmapCanvas, penPaint, lastX, lastY, e.x, e.y, pr(e));
            setDirty(lastX, lastY, e.x, e.y);
        } else {
            dirty.setEmpty();
        }
        lastX = e.x;
        lastY = e.y;
    }

    private void finishStroke(boolean draw) {
        strokeActive = false;
        hlLive = false;
        StrokeBuilder b = current;
        current = null;
        if (b == null) {
            return;
        }
        // Un toque corto sobre una zona de vinculo no es escritura: se trata como un toque.
        if (b.extent() <= tapSlop) {
            final float fx = b.firstX();
            final float fy = b.firstY();
            if (pendingSel != null || hotspotAt(fx, fy) != null) {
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
            // Al soltar se repinta el trazo entero (no solo el ultimo tramo), por si algun
            // tramo no llego a la pantalla mientras se escribia.
            int[] bb = b.bounds(penMode == 3 ? 30 : 12);
            dirty.set(Math.max(0, bb[0]), Math.max(0, bb[1]),
                    Math.min(getWidth(), bb[2]), Math.min(getHeight(), bb[3]));
            strokes.add(s);
            hist.add(new Object[] {s});
            if (hist.size() > 300) {
                hist.remove(0);
            }
            if (pendingSel != null) {
                pendingSel = null;
                redrawLocked();
                dirty.set(0, 0, getWidth(), getHeight());
            }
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
