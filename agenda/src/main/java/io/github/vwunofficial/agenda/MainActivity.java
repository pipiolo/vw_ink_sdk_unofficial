package io.github.vwunofficial.agenda;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;

import io.github.vwunofficial.ink.ViwoodsEinkMode;

public final class MainActivity extends Activity
        implements InkPageView.Listener {
    private PageStore store;
    private InkPageView inkView;
    private LinearLayout sheetBar;
    private TextView sheetLabel;
    private IconButton prevSheet;
    private IconButton nextSheet;
    private IconButton undoButton;
    private IconButton clearButton;
    private LinearLayout menuBar;
    private LinearLayout settingsRow;
    private boolean selPending;
    private boolean sideHold;
    private IconButton selDelete;
    private IconButton selMove;
    private IconButton selCopy;
    private IconButton autoButton;
    private IconButton modeButton;
    private IconButton lassoButton;
    private IconButton penButton;
    private IconButton hlButton;
    private int barPx;
    private int templateStyle;
    private LinearLayout levelBar;
    private LinearLayout actionBar;
    private LinearLayout taskBar;
    private IconButton selCancel;
    private int levelsFor; // 0 ninguno, 1 boli, 2 resaltador
    private int cellPx;
    private static final int[] PEN_ORDER = {2, 0, 3, 1, 4};
    private static final int[] HL_ORDER = {3, 0, 1, 2, 4};
    private int toolMode;
    private int penLevel;
    private int hlLevel;
    private boolean eraserOn = true;
    private IconButton eraserButton;
    private IconButton skipButton;
    private boolean skipEmpty;
    private IconButton taskButton;
    private IconButton okButton;
    private IconButton cancelButton;
    private boolean taskMode;
    private TaskStore taskStore;
    private boolean lassoOn;

    // refresco completo (experimental): cada cuantos cambios de pagina, y modo al que se vuelve
    private static final int[] AUTO_STEPS = {0, 5, 3, 1};
    private SharedPreferences prefs;
    private int autoEvery;
    private int sideAction = 1;
    private IconButton sideButton;
    private ViwoodsEinkMode restoreMode = ViwoodsEinkMode.FAST;
    private int pageChanges;
    private PageRef shown;

    private PageRef current = PageRef.day(LocalDate.now());
    private LocalDate ctxDate = LocalDate.now();
    private int lastTodo = 1;
    private boolean resumed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new PageStore(getFilesDir());
        taskStore = new TaskStore(getFilesDir());
        prefs = getPreferences(MODE_PRIVATE);
        autoEvery = prefs.getInt("autoEvery", 0);
        sideAction = prefs.getInt("sideAction", 1);
        toolMode = prefs.getInt("toolMode", 0) == 3 ? 3 : 0;
        penLevel = prefs.getInt("penLevel", 0);
        hlLevel = prefs.getInt("hlLevel", 0);
        eraserOn = prefs.getBoolean("eraserOn", true);
        skipEmpty = prefs.getBoolean("skipEmpty", false);
        if (sideAction == 2 || sideAction < 0 || sideAction > 3) {
            sideAction = 1;
        }
        restoreMode = "GL16".equals(prefs.getString("restoreMode", "FAST"))
                ? ViwoodsEinkMode.GL16 : ViwoodsEinkMode.FAST;

        final float d = getResources().getDisplayMetrics().density;
        final int cell = (int) (40 * d);
        cellPx = cell;

        // La hoja ocupa toda la pantalla; el menu y el tirador flotan encima.
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);

        inkView = new InkPageView(this, store, taskStore);
        inkView.setListener(this);
        templateStyle = prefs.getInt("templateStyle", 0);
        inkView.setTemplateStyle(templateStyle);
        inkView.setSideAction(sideAction);
        inkView.setRestoreMode(restoreMode);
        inkView.setLeftInset(0);
        // La hoja ocupa todo lo que deja la barra superior.
        barPx = cell;
        FrameLayout.LayoutParams inkLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        inkLp.topMargin = barPx;
        root.addView(inkView, inkLp);

        // Menu superior de iconos (se muestra/oculta con el tirador de la izquierda).
        menuBar = new LinearLayout(this);
        menuBar.setOrientation(LinearLayout.HORIZONTAL);
        menuBar.setBackground(barBackground());
        menuBar.setGravity(Gravity.CENTER_VERTICAL);

        menuBar.addView(icon(IconButton.TODAY, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                LocalDate today = LocalDate.now();
                ctxDate = today;
                show(PageRef.day(today));
            }
        }), barParams(cell));

        menuBar.addView(separator(), sepParams());
        sheetBar = new LinearLayout(this);
        sheetBar.setOrientation(LinearLayout.HORIZONTAL);
        sheetBar.setGravity(Gravity.CENTER_VERTICAL);
        prevSheet = icon(IconButton.PREV, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PageRef p = current.prevSheet();
                if (p != null) {
                    show(p);
                }
            }
        });
        sheetBar.addView(prevSheet, new LinearLayout.LayoutParams(0, cell, 1f));
        sheetLabel = new TextView(this);
        sheetLabel.setTextColor(Color.BLACK);
        sheetLabel.setTextSize(12f);
        sheetLabel.setGravity(Gravity.CENTER);
        sheetBar.addView(sheetLabel, new LinearLayout.LayoutParams(0, cell, 1f));
        nextSheet = icon(IconButton.NEXT, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PageRef n = current.nextSheet();
                if (n != null) {
                    show(n);
                }
            }
        });
        sheetBar.addView(nextSheet, new LinearLayout.LayoutParams(0, cell, 1f));
        menuBar.addView(sheetBar, new LinearLayout.LayoutParams(0, cell, 3f));

        menuBar.addView(separator(), sepParams());
        undoButton = icon(IconButton.UNDO, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inkView.undo();
            }
        });
        menuBar.addView(undoButton, barParams(cell));
        menuBar.addView(separator(), sepParams());
        penButton = icon(IconButton.PEN, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!lassoOn && toolMode == 0) {
                    toggleLevels(false, penButton); // ya seleccionado: elegir espesor
                    return;
                }
                hideLevels();
                toolMode = 0;
                applyTool();
                setLasso(false, false);
            }
        });
        menuBar.addView(penButton, barParams(cell));
        hlButton = icon(IconButton.HIGHLIGHT, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!lassoOn && toolMode == 3) {
                    toggleLevels(true, hlButton);
                    return;
                }
                hideLevels();
                toolMode = 3;
                applyTool();
                setLasso(false, false);
            }
        });
        menuBar.addView(hlButton, barParams(cell));
        lassoButton = icon(IconButton.LASSO, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setLasso(!(lassoOn && !taskMode), false);
            }
        });
        menuBar.addView(lassoButton, barParams(cell));
        menuBar.addView(separator(), sepParams());
        taskButton = icon(IconButton.TASK, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (inkView.hasPending()) {
                    createTaskFromLasso(); // ya hay un lazo hecho: se usa directamente
                } else {
                    setLasso(!(lassoOn && taskMode), true);
                }
            }
        });
        menuBar.addView(taskButton, barParams(cell));
        actionBar = new LinearLayout(this);
        actionBar.setOrientation(LinearLayout.HORIZONTAL);
        actionBar.setBackground(panel());
        actionBar.setVisibility(View.GONE);
        taskBar = new LinearLayout(this);
        taskBar.setOrientation(LinearLayout.HORIZONTAL);
        taskBar.setBackground(panel());
        taskBar.setVisibility(View.GONE);
        taskBar.setGravity(Gravity.CENTER_VERTICAL);
        actionBar.setGravity(Gravity.CENTER_VERTICAL);
        selDelete = icon(IconButton.TRASH, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inkView.lassoAction(IconButton.TRASH);
            }
        });
        actionBar.addView(selDelete, iconParams(cell, 0f));
        selMove = icon(IconButton.MOVE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inkView.lassoAction(IconButton.MOVE);
            }
        });
        actionBar.addView(selMove, iconParams(cell, 0f));
        selCopy = icon(IconButton.COPY, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inkView.lassoAction(IconButton.COPY);
            }
        });
        actionBar.addView(selCopy, iconParams(cell, 0f));
        selCancel = icon(IconButton.CROSS, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelAndPen();
            }
        });
        actionBar.addView(selCancel, iconParams(cell, 0f));
        okButton = icon(IconButton.CHECK, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                createTaskFromLasso();
            }
        });
        taskBar.addView(okButton, iconParams(cell, 0f));
        cancelButton = icon(IconButton.CROSS, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelAndPen();
            }
        });
        taskBar.addView(cancelButton, iconParams(cell, 0f));
        menuBar.addView(separator(), sepParams());
        menuBar.addView(icon(IconButton.REFRESH, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inkView.fullRefresh(restoreMode);
            }
        }), barParams(cell));
        menuBar.addView(icon(IconButton.SETTINGS, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (settingsRow.getVisibility() == View.VISIBLE) {
                    settingsRow.setVisibility(View.GONE);
                    return;
                }
                FrameLayout.LayoutParams slp = (FrameLayout.LayoutParams) settingsRow.getLayoutParams();
                int rootW = ((View) settingsRow.getParent()).getWidth();
                int sw = rowWidth(6);
                int sl = v.getLeft() + menuBar.getLeft();
                if (rootW > 0 && sl + sw > rootW) {
                    sl = rootW - sw;
                }
                slp.leftMargin = Math.max(0, sl);
                slp.topMargin = cellPx;
                settingsRow.setLayoutParams(slp);
                settingsRow.setVisibility(View.VISIBLE);
            }
        }), barParams(cell));
        clearButton = icon(IconButton.TRASH, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClear();
            }
        });
        menuBar.addView(clearButton, barParams(cell));
        interleaveSeparators(menuBar);
        FrameLayout.LayoutParams menuLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, cell, Gravity.TOP | Gravity.START);
        root.addView(menuBar, menuLp);
        View barLine = new View(this);
        barLine.setBackgroundColor(Color.BLACK);
        FrameLayout.LayoutParams lineLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Math.max(1, (int) d),
                Gravity.TOP | Gravity.START);
        lineLp.topMargin = cell - lineLp.height;
        root.addView(barLine, lineLp);

        // Ajustes (refresco automatico, modo de vuelta y boton lateral del lapiz).
        settingsRow = new LinearLayout(this);
        settingsRow.setOrientation(LinearLayout.HORIZONTAL);
        settingsRow.setBackground(panel());
        settingsRow.setGravity(Gravity.CENTER_VERTICAL);
        autoButton = icon(IconButton.S_AUTO, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int i = 0;
                for (int k = 0; k < AUTO_STEPS.length; k++) {
                    if (AUTO_STEPS[k] == autoEvery) {
                        i = k;
                    }
                }
                autoEvery = AUTO_STEPS[(i + 1) % AUTO_STEPS.length];
                prefs.edit().putInt("autoEvery", autoEvery).apply();
                pageChanges = 0;
                updateRefreshButtons();
                note(autoEvery == 0 ? "Refresco autom\u00e1tico: no" : "Refresco autom\u00e1tico cada " + autoEvery + " p\u00e1ginas");
            }
        });
        settingsRow.addView(autoButton, iconParams(cell, 0f));
        modeButton = icon(IconButton.S_MODE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restoreMode = restoreMode == ViwoodsEinkMode.FAST
                        ? ViwoodsEinkMode.GL16 : ViwoodsEinkMode.FAST;
                prefs.edit().putString("restoreMode", restoreMode.name()).apply();
                inkView.setRestoreMode(restoreMode);
                updateRefreshButtons();
                note("Modo de vuelta: " + restoreMode.name());
            }
        });
        settingsRow.addView(modeButton, iconParams(cell, 0f));
        sideButton = icon(IconButton.S_SIDE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sideAction = sideAction == 0 ? 1 : sideAction == 1 ? 3 : 0;
                prefs.edit().putInt("sideAction", sideAction).apply();
                inkView.setSideAction(sideAction);
                updateSideButton();
                note(sideAction == 0 ? "Bot\u00f3n lateral: nada"
                        : sideAction == 1 ? "Bot\u00f3n lateral: lazo" : "Bot\u00f3n lateral: resaltar");
            }
        });
        sideButton.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                inkView.stopInk();
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Último evento del lápiz")
                        .setMessage("Versi\u00f3n: " + appVersion() + "\n\n" + inkView.penDiagnostics())
                        .setPositiveButton("Cerrar", null)
                        .setOnDismissListener(new DialogInterface.OnDismissListener() {
                            @Override
                            public void onDismiss(DialogInterface dlg) {
                                if (resumed) {
                                    inkView.startInk();
                                }
                            }
                        })
                        .show();
                return true;
            }
        });
        settingsRow.addView(sideButton, iconParams(cell, 0f));
        eraserButton = icon(IconButton.S_ERASER, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                eraserOn = !eraserOn;
                applyTool();
                note(eraserOn ? "Borrador con el l\u00e1piz: s\u00ed" : "Borrador con el l\u00e1piz: no");
            }
        });
        settingsRow.addView(eraserButton, iconParams(cell, 0f));
        skipButton = icon(IconButton.S_SKIP, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                skipEmpty = !skipEmpty;
                applyTool();
                note(skipEmpty ? "Solo hojas escritas: s\u00ed" : "Solo hojas escritas: no");
            }
        });
        settingsRow.addView(skipButton, iconParams(cell, 0f));
        IconButton templButton = icon(IconButton.S_TEMPL, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTemplateDialog();
            }
        });
        settingsRow.addView(templButton, iconParams(cell, 0f));
        interleaveSeparators(settingsRow);
        settingsRow.setVisibility(View.GONE);
        FrameLayout.LayoutParams setLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, cell,
                Gravity.TOP | Gravity.START);
        setLp.leftMargin = 0;
        setLp.topMargin = cell;
        root.addView(settingsRow, setLp);

        // Selector de espesores (sale a la derecha del boli o del resaltador).
        levelBar = new LinearLayout(this);
        levelBar.setOrientation(LinearLayout.HORIZONTAL);
        levelBar.setBackground(panel());
        levelBar.setVisibility(View.GONE);
        levelBar.setGravity(Gravity.CENTER_VERTICAL);
        interleaveSeparators(actionBar);
        interleaveSeparators(taskBar);
        root.addView(levelBar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, cell, Gravity.TOP | Gravity.START));
        // Fila de acciones del lazo (Borrar, Mover, Copiar, Cancelar): bajo el boton de lazo, como los espesores.
        root.addView(actionBar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, cell, Gravity.TOP | Gravity.START));
        // Fila del modo tarea (OK, Cancelar): bajo el boton de tarea.
        root.addView(taskBar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, cell, Gravity.TOP | Gravity.START));

        updateRefreshButtons();
        updateSideButton();
        applyTool();
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            android.view.WindowManager.LayoutParams wlp = getWindow().getAttributes();
            wlp.layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(wlp);
        }
        setContentView(root);
        hideSystemUi();
    }

    /** Pantalla completa: sin barra de estado ni de navegacion (vuelven a ocultarse solas). */
    private void hideSystemUi() {
        View decor = getWindow().getDecorView();
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            android.view.WindowInsetsController c = decor.getWindowInsetsController();
            if (c != null) {
                c.setSystemBarsBehavior(
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(android.view.WindowInsets.Type.systemBars());
            }
        }
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemUi();
        }
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent ev) {
        int code = ev.getKeyCode();
        if (ev.getAction() == android.view.KeyEvent.ACTION_DOWN && ev.getRepeatCount() == 0) {
            inkView.noteKey(code, true);
        } else if (ev.getAction() == android.view.KeyEvent.ACTION_UP) {
            inkView.noteKey(code, false);
        }
        if (code >= 308 && code <= 310) {
            return true;
        }
        return super.dispatchKeyEvent(ev);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
        resumed = true;
        if (!versionShown) {
            versionShown = true;
            Toast.makeText(this, "Versi\u00f3n " + appVersion(), Toast.LENGTH_LONG).show();
        }
        show(current);
        scheduleClockTick();
    }

    /** Cada media hora en punto (:00 y :30) se actualizan las marcas de "hoy" y "ahora". */
    private final Runnable clockTick = new Runnable() {
        @Override
        public void run() {
            if (!resumed) {
                return;
            }
            boolean needed = current.kind == PageRef.Kind.DAY || current.kind == PageRef.Kind.WEEK;
            if (needed && !inkView.redrawIfIdle()) {
                menuBar.postDelayed(this, 60000L);  // hay actividad: se reintenta en un minuto
                return;
            }
            scheduleClockTick();
        }
    };

    private void scheduleClockTick() {
        menuBar.removeCallbacks(clockTick);
        long now = System.currentTimeMillis();
        long half = 30L * 60L * 1000L;
        long next = (now / half + 1L) * half;  // proxima media hora en punto
        menuBar.postDelayed(clockTick, next - now + 2000L);
    }

    @Override
    protected void onPause() {
        resumed = false;
        menuBar.removeCallbacks(clockTick);
        inkView.flushSave();
        inkView.stopInk();
        super.onPause();
    }

    // ------------------------------------------------------------------ navegacion

    @Override
    public void onNavigate(PageRef target) {
        show(target);
    }

    @Override
    public void onPageStateChanged() {
        updateBar();
    }

    private void show(PageRef page) {
        current = page;
        switch (page.kind) {
            case WEEK:
                ctxDate = page.date.plusDays(3); // el jueves decide a que mes pertenece
                break;
            case YEAR:
                if (ctxDate.getYear() != page.date.getYear()) {
                    ctxDate = page.date;
                }
                break;
            case TODO:
                lastTodo = page.n;
                break;
            case DONE:
                break;
            default:
                ctxDate = page.date;
                break;
        }
        boolean changed = !page.equals(shown);
        if (changed && lassoOn) {
            inkView.cancelPlace();
            lassoOn = false;
            taskMode = false;
            inkView.setLassoMode(false);
            updateLassoButton();
        }
        shown = page;
        inkView.setPage(page, ctxDate, lastTodo);
        updateBar();
        if (changed && autoEvery > 0 && ++pageChanges % autoEvery == 0) {
            inkView.fullRefresh(restoreMode);
        }
        if (resumed) {
            inkView.startInk();
        }
        if (settingsRow.getVisibility() == View.VISIBLE
                || levelBar.getVisibility() == View.VISIBLE) {
            repaintMenuLater(450L);
        }
    }

    /** El repintado de la hoja por el canal de tinta pisa el menu: se vuelve a pintar despues. */
    private final Runnable repaintMenu = new Runnable() {
        @Override
        public void run() {
            // La barra superior queda fuera de la zona de tinta: no hace falta repintarla.
            // Solo los paneles que se abren encima de la hoja.
            if (settingsRow.getVisibility() == View.VISIBLE) {
                settingsRow.invalidate();
            }
            if (levelBar.getVisibility() == View.VISIBLE) {
                levelBar.invalidate();
            }
        }
    };

    private void repaintMenuLater(long delayMs) {
        menuBar.removeCallbacks(repaintMenu);
        menuBar.postDelayed(repaintMenu, delayMs);
    }

    private void updateBar() {
        PageRef p = current.prevSheet();
        PageRef n = current.nextSheet();
        boolean hasSheets = p != null || n != null;
        sheetBar.setVisibility(hasSheets ? View.VISIBLE : View.INVISIBLE);
        if (hasSheets) {
            boolean nextExists = n != null && inkView.sheetExists(n);
            prevSheet.setEnabled(p != null);
            boolean addable = current.kind != PageRef.Kind.DONE;
            nextSheet.setEnabled(n != null && (nextExists || (addable && inkView.hasContent())));
            nextSheet.setBadge(addable && !nextExists);
            int idx;
            int total;
            switch (current.kind) {
                case DAY:
                    idx = 1;
                    total = 1 + store.seqCount(PageRef.notes(current.date, 1).seqPrefix());
                    break;
                case NOTES:
                    idx = current.n + 1;
                    total = Math.max(idx, 1 + store.seqCount(current.seqPrefix()));
                    break;
                case DONE:
                    idx = current.n;
                    total = Math.max(idx, inkView.doneSheetCount());
                    break;
                default:
                    idx = current.n;
                    total = Math.max(idx, inkView.todoSheetCount());
                    break;
            }
            sheetLabel.setText(idx + "/" + total);
        }
        boolean inkable = current.inkable();
        undoButton.setEnabled(inkable && inkView.canUndo());
        clearButton.setEnabled(inkable && inkView.hasContent());
    }

    // ------------------------------------------------------------------ tareas y lazo

    @Override
    public void onLassoSelected(final List<Stroke> selected) {
        if (selected.isEmpty()) {
            Toast.makeText(this, "No hay escritura dentro del lazo", Toast.LENGTH_SHORT).show();
            return;
        }
        // Con seleccion, se confirma con los botones de la barra del lazo.
    }

    @Override
    public void onCreateTask() {
        createTaskFromLasso();
    }

    @Override
    public void onSelectionState(boolean has) {
        selPending = has;
        updateLassoButton();
    }

    @Override
    public void onLassoActionDone(boolean keepPlace) {
        // misma logica que al crear la tarea: se sale del lazo y se vuelve al boli
        hideLevels();
        lassoOn = false;
        taskMode = false;
        if (!keepPlace) {
            inkView.cancelPlace();
        }
        inkView.setLassoMode(false);
        updateLassoButton();
    }

    @Override
    public void onSideButtonDown() {
        // con el boton lateral pulsado las acciones del lazo salen ya en la barra, como con el lazo de la barra
        if (!taskMode && !sideHold) {
            sideHold = true;
            updateLassoButton();
        }
    }

    @Override
    public void onSideButtonUp() {
        if (sideHold) {
            sideHold = false;
            updateLassoButton();
        }
    }

    @Override
    public void onSideButtonClick() {
        setLasso(!(lassoOn && !taskMode), false);
    }

    @Override
    public boolean onUiTap(float x, float y) {
        return false;
    }

    @Override
    public void onNotice(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private void createTaskFromLasso() {
        List<Stroke> sel = inkView.takePending();
        if (sel == null || sel.isEmpty()) {
            Toast.makeText(this, "Haz primero un lazo alrededor de lo escrito", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean inList = false;
        if (Templates.styleUsesTasks(templateStyle)) {
            float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
            for (Stroke st : sel) {
                for (int i = 0; i < st.count; i++) {
                    x0 = Math.min(x0, st.pts[i * 3]);
                    x1 = Math.max(x1, st.pts[i * 3]);
                    y0 = Math.min(y0, st.pts[i * 3 + 1]);
                    y1 = Math.max(y1, st.pts[i * 3 + 1]);
                }
            }
            inList = Templates.inTaskList(current.kind, x0, y0, x1, y1);
        }
        // escrita en la lista: se conserva el origen (enlace y estrella en su fila) y se quita la escritura suelta
        taskStore.add(sel, current.key());
        if (inList) {
            inkView.removeStrokes(sel);
        }
        if (Templates.styleUsesTasks(templateStyle)) {
            inkView.refreshPage();
        } else {
            inkView.redraw();
        }
        Toast.makeText(this, "Tarea a\u00f1adida al To Do", Toast.LENGTH_SHORT).show();
        setLasso(false, false);
        inkView.fullRefresh(restoreMode);
    }

    /** La X: descarta lo pendiente (seleccion, mover/pegar) y vuelve al boli, como las demas acciones. */
    private void cancelAndPen() {
        boolean had = inkView.hasPending();
        setLasso(false, false); // cancela lo pendiente, descarta la seleccion y refresca si la habia
        if (!had) {
            inkView.fullRefresh(restoreMode);
        }
    }

    /** Aplica la herramienta, los espesores y el borrador, y los guarda. */
    private void hideLevels() {
        levelsFor = 0;
        levelBar.setVisibility(View.GONE);
    }

    private void toggleLevels(final boolean hl, IconButton anchor) {
        int want = hl ? 2 : 1;
        if (levelsFor == want) {
            hideLevels();
            return;
        }
        levelsFor = want;
        levelBar.removeAllViews();
        final int[] order = hl ? HL_ORDER : PEN_ORDER;
        int cur = hl ? hlLevel : penLevel;
        for (int i = 0; i < order.length; i++) {
            final int code = order[i];
            IconButton t = icon(IconButton.THICK, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (hl) {
                        hlLevel = code;
                    } else {
                        penLevel = code;
                    }
                    hideLevels();
                    applyTool();
                }
            });
            t.setThick(i, hl);
            t.setActive(code == cur);
            if (i > 0) {
                levelBar.addView(separator(), sepParams());
            }
            levelBar.addView(t, iconParams(cellPx, 0f));
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) levelBar.getLayoutParams();
        int rootW = ((View) levelBar.getParent()).getWidth();
        int left = anchor.getLeft() + menuBar.getLeft();
        int barW = rowWidth(order.length);
        if (rootW > 0 && left + barW > rootW) {
            left = rootW - barW;
        }
        lp.leftMargin = Math.max(0, left);
        lp.topMargin = cellPx;
        levelBar.setLayoutParams(lp);
        levelBar.setVisibility(View.VISIBLE);
    }

    private static int indexOf(int[] a, int v) {
        for (int i = 0; i < a.length; i++) {
            if (a[i] == v) {
                return i;
            }
        }
        return 0;
    }

    private void applyTool() {
        prefs.edit().putInt("toolMode", toolMode).putInt("penLevel", penLevel)
                .putInt("hlLevel", hlLevel).putBoolean("eraserOn", eraserOn).apply();
        inkView.setTool(toolMode, penLevel, hlLevel, eraserOn);
        prefs.edit().putBoolean("skipEmpty", skipEmpty).apply();
        inkView.setSkipEmpty(skipEmpty);
        skipButton.setActive(skipEmpty);
        eraserButton.setActive(eraserOn);
        penButton.setLevel(indexOf(PEN_ORDER, penLevel));
        hlButton.setLevel(indexOf(HL_ORDER, hlLevel));
        updateLassoButton();
    }

    private void setLasso(boolean on, boolean task) {
        hideLevels();
        boolean hadPending = inkView.hasPending();
        lassoOn = on;
        taskMode = on && task;
        if (!on || task) {
            inkView.cancelPlace();
        }
        inkView.setLassoMode(on);
        updateLassoButton();
        if (hadPending && (!on || !task)) {
            inkView.takePending();
            inkView.fullRefresh(restoreMode);
        }
    }

    @Override
    public void onCompleteTask(long taskId) {
        if (taskStore.setDone(taskId, true)) {
            inkView.refreshPage();
        }
    }

    @Override
    public void onMoveTask(long taskId, int dir) {
        if (taskStore.move(taskId, dir)) {
            inkView.refreshPage();
        }
    }

    @Override
    public void onReopenTask(long taskId) {
        if (taskStore.setDone(taskId, false)) {
            int last = inkView.doneSheetCount();
            if (current.kind == PageRef.Kind.DONE && current.n > last) {
                show(PageRef.done(last));
            } else {
                inkView.refreshPage();
            }
        }
    }

    private boolean versionShown;

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private void updateSideButton() {
        // sin texto en el boton: el valor se muestra en un aviso al tocar
    }

    private void note(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private void updateLassoButton() {
        penButton.setActive(!lassoOn && toolMode == 0);
        hlButton.setActive(!lassoOn && toolMode == 3);
        lassoButton.setActive(lassoOn && !taskMode);
        taskButton.setActive(taskMode);
        boolean showSel = !taskMode && (lassoOn || sideHold || selPending);
        showRows(showSel, taskMode);
        inkView.setBarMenu(showSel);
    }

    /** Filas de acciones bajo su boton (lazo o tarea); la barra superior no cambia nunca de forma. */
    private void showRows(boolean sel, boolean task) {
        placeRow(actionBar, lassoButton, 4, sel);
        placeRow(taskBar, taskButton, 2, task);
        // los toques del lapiz sobre la fila visible los atiende Android (nunca hay dos filas a la vez)
        if (sel) {
            inkView.setUiRect(rowRect(actionBar, 4));
        } else if (task) {
            inkView.setUiRect(rowRect(taskBar, 2));
        } else {
            inkView.setUiRect(null);
        }
    }

    private void placeRow(LinearLayout row, IconButton anchor, int cells, boolean show) {
        if (!show) {
            if (row.getVisibility() != View.GONE) {
                row.setVisibility(View.GONE);
            }
            return;
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) row.getLayoutParams();
        lp.leftMargin = rowLeft(row, anchor, cells);
        lp.topMargin = cellPx;
        row.setLayoutParams(lp);
        row.setVisibility(View.VISIBLE);
    }

    private int rowLeft(LinearLayout row, IconButton anchor, int cells) {
        int w = rowWidth(cells);
        int rootW = ((View) row.getParent()).getWidth();
        int left = anchor.getLeft() + menuBar.getLeft();
        if (rootW > 0 && left + w > rootW) {
            left = rootW - w;
        }
        return Math.max(0, left);
    }

    /** Zona de la fila en coordenadas de la hoja (empieza justo bajo la barra superior). */
    private android.graphics.Rect rowRect(LinearLayout row, int cells) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) row.getLayoutParams();
        return new android.graphics.Rect(lp.leftMargin, 0, lp.leftMargin + rowWidth(cells), cellPx);
    }

    private void updateRefreshButtons() {
        // sin texto en los botones: el valor se muestra en un aviso al tocar (ver los listeners)
    }

    private void confirmClear() {
        inkView.stopInk();
        new AlertDialog.Builder(this)
                .setMessage("¿Borrar esta hoja?")
                .setPositiveButton("Borrar", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        inkView.clearPage();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface dialog) {
                        if (resumed) {
                            inkView.startInk();
                        }
                    }
                })
                .show();
    }

    // ------------------------------------------------------------------ utilidades de UI

    /** Pantalla para elegir el estilo de las hojas de dia y semana, con vista previa de cada uno. */
    private void showTemplateDialog() {
        final float d = getResources().getDisplayMetrics().density;
        int sw = inkView.getWidth() > 0 ? inkView.getWidth() : 1404;
        int sh = inkView.getHeight() > 0 ? inkView.getHeight() : 1796;
        final int tw = (int) (140 * d);
        final int th = Math.round(tw * (float) sh / sw);
        LocalDate today = LocalDate.now();
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding((int) (8 * d), (int) (8 * d), (int) (8 * d), (int) (8 * d));
        final AlertDialog[] dlg = new AlertDialog[1];
        for (int i = 0; i < Templates.STYLE_NAMES.length; i++) {
            final int st = i;
            Templates t = new Templates();
            t.setStyle(st);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding((int) (10 * d), (int) (10 * d), (int) (10 * d), (int) (10 * d));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.WHITE);
            bg.setStroke((int) ((st == templateStyle ? 4 : 1) * d), Color.BLACK);
            row.setBackground(bg);
            TextView name = new TextView(this);
            name.setText((st == templateStyle ? "\u2713 " : "") + Templates.STYLE_NAMES[st]);
            name.setTextColor(Color.BLACK);
            name.setTextSize(16f);
            row.addView(name, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            PageRef[] refs = {PageRef.day(today), PageRef.week(today)};
            for (PageRef r : refs) {
                Bitmap bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
                t.draw(new Canvas(bmp), tw, th, r, today, 1, new HashSet<LocalDate>(), 0L,
                        Templates.styleUsesTasks(st) ? taskStore.pending().toArray(new Task[0]) : null);
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(bmp);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(tw, th);
                lp.leftMargin = (int) (8 * d);
                row.addView(iv, lp);
            }
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    templateStyle = st;
                    prefs.edit().putInt("templateStyle", st).apply();
                    if (dlg[0] != null) {
                        dlg[0].dismiss();
                    }
                    inkView.setTemplateStyle(st);
                    settingsRow.setVisibility(View.GONE);
                }
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = (int) (8 * d);
            list.addView(row, rlp);
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        dlg[0] = new AlertDialog.Builder(this)
                .setTitle("Plantillas de d\u00eda y semana")
                .setView(sv)
                .setNegativeButton("Cerrar", null)
                .create();
        dlg[0].show();
    }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(13f);
        b.setAllCaps(false);
        b.setTextColor(Color.BLACK);
        b.setBackgroundColor(Color.rgb(224, 224, 224));
        b.setOnClickListener(l);
        return b;
    }

    private IconButton icon(int kind, View.OnClickListener l) {
        IconButton b = new IconButton(this, kind);
        b.setOnClickListener(l);
        return b;
    }

    private static LinearLayout.LayoutParams iconParams(int cell, float w) {
        return new LinearLayout.LayoutParams(cell, cell);
    }

    private GradientDrawable panel() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        g.setStroke(2, Color.BLACK);
        return g;
    }

    private static LinearLayout.LayoutParams barParams(int cell) {
        return new LinearLayout.LayoutParams(0, cell, 1f);
    }

    private LinearLayout.LayoutParams sepParams() {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(Math.max(1, (int) d), (int) (22 * d));
        return p;
    }

    private View separator() {
        View v = new View(this);
        v.setBackgroundColor(Color.rgb(120, 120, 120));
        v.setTag("sep");
        return v;
    }

    private int sepPx() {
        return Math.max(1, (int) getResources().getDisplayMetrics().density);
    }

    /** Ancho de una fila de n botones cuadrados con un separador entre cada par. */
    private int rowWidth(int cells) {
        return cellPx * cells + sepPx() * Math.max(0, cells - 1);
    }

    /** Pone el mismo separador gris entre todos los iconos de una fila o barra. */
    private void interleaveSeparators(LinearLayout row) {
        java.util.ArrayList<View> items = new java.util.ArrayList<View>();
        for (int i = 0; i < row.getChildCount(); i++) {
            View v = row.getChildAt(i);
            if (v.getTag() == null) {
                items.add(v);
            }
        }
        row.removeAllViews();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                row.addView(separator(), sepParams());
            }
            row.addView(items.get(i), items.get(i).getLayoutParams());
        }
    }

    private GradientDrawable barBackground() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        return g;
    }

    private LinearLayout.LayoutParams cellParams() {
        float d = getResources().getDisplayMetrics().density;
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, (int) (58 * d), 1f);
        p.setMargins(3, 0, 3, 0);
        return p;
    }

    private static LinearLayout.LayoutParams weight(float w) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, w);
        p.setMargins(3, 0, 3, 0);
        return p;
    }
}
