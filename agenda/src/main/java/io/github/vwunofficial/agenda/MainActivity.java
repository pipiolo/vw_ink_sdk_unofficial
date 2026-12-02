package io.github.vwunofficial.agenda;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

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
    private Button autoButton;
    private Button modeButton;
    private IconButton lassoButton;
    private IconButton undoTaskButton;
    private IconButton penButton;
    private IconButton hlButton;
    private int barPx;
    private Button diagButton;
    private boolean diag;
    private static final boolean OUTLOOK_ENABLED = false;
    private LinearLayout levelBar;
    private int levelsFor; // 0 ninguno, 1 boli, 2 resaltador
    private int cellPx;
    private static final int[] PEN_ORDER = {2, 0, 3, 1, 4};
    private static final int[] HL_ORDER = {3, 0, 1, 2, 4};
    private int toolMode;
    private int penLevel;
    private int hlLevel;
    private boolean eraserOn = true;
    private Button eraserButton;
    private Button skipButton;
    private OutlookStore outlookStore;
    private OutlookClient outlook;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private boolean syncing;
    private boolean showEvents = true;
    private long lastSyncMs;
    private boolean skipEmpty;
    private IconButton taskButton;
    private IconButton okButton;
    private IconButton cancelButton;
    private boolean taskMode;
    private TaskStore taskStore;
    private boolean lassoOn;
    private long lastDoneTask;

    // refresco completo (experimental): cada cuantos cambios de pagina, y modo al que se vuelve
    private static final int[] AUTO_STEPS = {0, 5, 3, 1};
    private SharedPreferences prefs;
    private int autoEvery;
    private int sideAction = 1;
    private Button sideButton;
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
        inkView.setSideAction(sideAction);
        inkView.setRestoreMode(restoreMode);
        inkView.setLeftInset(0);
        final SharedPreferences op = getSharedPreferences("outlook", MODE_PRIVATE);
        outlookStore = new OutlookStore(getFilesDir());
        outlook = new OutlookClient(new OutlookClient.Settings() {
            @Override
            public String get(String key) {
                return op.getString(key, "");
            }

            @Override
            public void put(String key, String value) {
                op.edit().putString(key, value).apply();
            }
        });
        // Outlook en pausa: el codigo sigue ahi, pero no se usa ni se dibuja.
        showEvents = false;
        inkView.setShowEvents(false);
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
        okButton = icon(IconButton.CHECK, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                createTaskFromLasso();
            }
        });
        okButton.setVisibility(View.GONE);
        menuBar.addView(okButton, barParams(cell));
        cancelButton = icon(IconButton.CROSS, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelLasso();
            }
        });
        cancelButton.setVisibility(View.GONE);
        menuBar.addView(cancelButton, barParams(cell));
        undoTaskButton = icon(IconButton.TASK_UNDO, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                undoTask();
            }
        });
        undoTaskButton.setEnabled(false);
        menuBar.addView(undoTaskButton, barParams(cell));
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
                settingsRow.setVisibility(settingsRow.getVisibility() == View.VISIBLE
                        ? View.GONE : View.VISIBLE);
            }
        }), barParams(cell));
        clearButton = icon(IconButton.TRASH, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClear();
            }
        });
        menuBar.addView(clearButton, barParams(cell));
        FrameLayout.LayoutParams menuLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, cell, Gravity.TOP | Gravity.START);
        root.addView(menuBar, menuLp);
        View barLine = new View(this);
        barLine.setBackgroundColor(Color.BLACK);
        FrameLayout.LayoutParams lineLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, Math.max(2, (int) (1.5f * d)),
                Gravity.TOP | Gravity.START);
        lineLp.topMargin = cell - lineLp.height;
        root.addView(barLine, lineLp);

        // Ajustes (refresco automatico, modo de vuelta y boton lateral del lapiz).
        settingsRow = new LinearLayout(this);
        settingsRow.setOrientation(LinearLayout.HORIZONTAL);
        settingsRow.setBackground(panel());
        settingsRow.setGravity(Gravity.CENTER_VERTICAL);
        settingsRow.setPadding(8, 6, 8, 6);
        autoButton = button("", new View.OnClickListener() {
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
            }
        });
        settingsRow.addView(autoButton, weight(1f));
        modeButton = button("", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restoreMode = restoreMode == ViwoodsEinkMode.FAST
                        ? ViwoodsEinkMode.GL16 : ViwoodsEinkMode.FAST;
                prefs.edit().putString("restoreMode", restoreMode.name()).apply();
                inkView.setRestoreMode(restoreMode);
                updateRefreshButtons();
            }
        });
        settingsRow.addView(modeButton, weight(1f));
        sideButton = button("", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sideAction = sideAction == 0 ? 1 : sideAction == 1 ? 3 : 0;
                prefs.edit().putInt("sideAction", sideAction).apply();
                inkView.setSideAction(sideAction);
                updateSideButton();
            }
        });
        sideButton.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                inkView.stopInk();
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Último evento del lápiz")
                        .setMessage(inkView.penDiagnostics())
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
        settingsRow.addView(sideButton, weight(1f));
        eraserButton = button("", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                eraserOn = !eraserOn;
                applyTool();
            }
        });
        settingsRow.addView(eraserButton, weight(1f));
        skipButton = button("", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                skipEmpty = !skipEmpty;
                applyTool();
            }
        });
        settingsRow.addView(skipButton, weight(1f));
        diagButton = button("", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                diag = !diag;
                prefs.edit().putBoolean("diag", diag).apply();
                diagButton.setText(diag ? "Diag: s\u00ed" : "Diag: no");
            }
        });
        diag = prefs.getBoolean("diag", false);
        diagButton.setText(diag ? "Diag: s\u00ed" : "Diag: no");
        settingsRow.addView(diagButton, weight(1f));
        for (int i = 0; i < settingsRow.getChildCount(); i++) {
            ((Button) settingsRow.getChildAt(i)).setTextSize(12f);
        }
        settingsRow.setVisibility(View.GONE);
        FrameLayout.LayoutParams setLp = new FrameLayout.LayoutParams(
                (int) (560 * d), FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        setLp.leftMargin = 0;
        setLp.topMargin = cell;
        root.addView(settingsRow, setLp);

        // Selector de espesores (sale a la derecha del boli o del resaltador).
        levelBar = new LinearLayout(this);
        levelBar.setOrientation(LinearLayout.HORIZONTAL);
        levelBar.setBackground(panel());
        levelBar.setVisibility(View.GONE);
        root.addView(levelBar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, cell, Gravity.TOP | Gravity.START));

        updateRefreshButtons();
        updateSideButton();
        applyTool();
        setContentView(root);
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
        resumed = true;
        if (OUTLOOK_ENABLED && outlook.connected()
                && System.currentTimeMillis() - outlookStore.syncedAt() > 10L * 60L * 1000L) {
            syncOutlook(false);
        }
        show(current);
    }

    @Override
    protected void onPause() {
        resumed = false;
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
            default:
                ctxDate = page.date;
                break;
        }
        boolean changed = !page.equals(shown);
        if (changed && lassoOn) {
            lassoOn = false;
            taskMode = false;
            inkView.setLassoMode(false);
            updateLassoButton();
        }
        shown = page;
        inkView.resetCounters();
        inkView.setPage(page, ctxDate, lastTodo);
        if (diag && changed) {
            inkView.postDelayed(new Runnable() {
                @Override
                public void run() {
                    Toast.makeText(MainActivity.this, inkView.counters(), Toast.LENGTH_LONG).show();
                }
            }, 2500L);
        }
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
            nextSheet.setEnabled(n != null && (nextExists || inkView.hasContent()));
            nextSheet.setBadge(!nextExists);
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

    private void createTaskFromLasso() {
        List<Stroke> sel = inkView.takePending();
        if (sel == null || sel.isEmpty()) {
            Toast.makeText(this, "Haz primero un lazo alrededor de lo escrito", Toast.LENGTH_SHORT).show();
            return;
        }
        taskStore.add(sel, current.key());
        inkView.redraw();
        Toast.makeText(this, "Tarea a\u00f1adida al To Do", Toast.LENGTH_SHORT).show();
        setLasso(false, false);
        inkView.fullRefresh(restoreMode);
    }

    private void cancelLasso() {
        inkView.takePending();
        inkView.fullRefresh(restoreMode);
    }

    /** Aplica la herramienta, los espesores y el borrador, y los guarda. */
    // ------------------------------------------------------------------ Outlook

    private void syncOutlook(final boolean manual) {
        if (!outlook.connected()) {
            if (manual) {
                Toast.makeText(this, "Outlook no est\u00e1 conectado", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (syncing) {
            return;
        }
        syncing = true;
        io.execute(new Runnable() {
            @Override
            public void run() {
                String error = null;
                boolean changed = false;
                long t0 = System.currentTimeMillis();
                try {
                    LocalDate t = LocalDate.now();
                    LocalDate from = t.minusDays(60);
                    LocalDate to = t.plusDays(240);
                    List<OEvent> list = outlook.fetchEvents(from, to);
                    changed = outlookStore.replace(list, from, to, System.currentTimeMillis());
                } catch (Exception e) {
                    error = e.getMessage() == null ? e.toString() : e.getMessage();
                }
                lastSyncMs = System.currentTimeMillis() - t0;
                final String err = error;
                final boolean ch = changed;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        syncing = false;
                        if (err != null) {
                            if (manual) {
                                Toast.makeText(MainActivity.this, "Outlook: " + err,
                                        Toast.LENGTH_LONG).show();
                            }
                            return;
                        }
                        if (manual) {
                            Toast.makeText(MainActivity.this, "Outlook sincronizado",
                                    Toast.LENGTH_SHORT).show();
                        }
                        if (ch && (current.kind == PageRef.Kind.DAY
                                || current.kind == PageRef.Kind.WEEK)) {
                            inkView.repaintNow();
                        }
                    }
                });
            }
        });
    }

    private void showOutlookDialog() {
        inkView.stopInk();
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("Outlook");
        if (outlook.clientId().isEmpty()) {
            final EditText in = new EditText(this);
            in.setHint("ID de aplicaci\u00f3n (cliente)");
            in.setSingleLine(true);
            b.setMessage("Pega el ID de aplicaci\u00f3n (cliente) que creaste en Microsoft Entra.");
            b.setView(in);
            b.setPositiveButton("Guardar", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    outlook.setClientId(in.getText().toString());
                }
            });
            b.setNegativeButton("Cancelar", null);
        } else if (!outlook.connected()) {
            b.setMessage("Falta conectar con tu cuenta de Microsoft.");
            b.setPositiveButton("Conectar", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    startOutlookLogin();
                }
            });
            b.setNegativeButton("Cancelar", null);
        } else {
            long at = outlookStore.syncedAt();
            String when = at == 0L ? "nunca" : java.text.DateFormat.getDateTimeInstance(
                    java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(
                    new java.util.Date(at));
            b.setMessage("Conectado. \u00daltima sincronizaci\u00f3n: " + when
                    + "\nCitas guardadas: " + outlookStore.count()
                    + "\nDuraci\u00f3n de la sincronizaci\u00f3n: " + lastSyncMs + " ms"
                    + "\nDibujo de la \u00faltima hoja: " + inkView.lastDrawMs() + " ms");
            b.setPositiveButton("Sincronizar ahora", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    syncOutlook(true);
                }
            });
            b.setNegativeButton("Desconectar", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int w) {
                    outlook.disconnect();
                    outlookStore.clear();
                    inkView.repaintNow();
                }
            });
            b.setNeutralButton(showEvents ? "Ocultar citas" : "Mostrar citas",
                    new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int w) {
                            showEvents = !showEvents;
                            prefs.edit().putBoolean("showEvents", showEvents).apply();
                            inkView.setShowEvents(showEvents);
                            inkView.repaintNow();
                        }
                    });
        }
        b.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (resumed) {
                    inkView.startInk();
                }
            }
        });
        b.show();
    }

    private void startOutlookLogin() {
        inkView.stopInk();
        final AtomicBoolean cancel = new AtomicBoolean(false);
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Conectar Outlook")
                .setMessage("Pidiendo el c\u00f3digo a Microsoft...")
                .setNegativeButton("Cancelar", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        cancel.set(true);
                    }
                })
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(DialogInterface d) {
                        cancel.set(true);
                        if (resumed) {
                            inkView.startInk();
                        }
                    }
                })
                .create();
        dlg.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final OutlookClient.DeviceCode dc = outlook.startDeviceLogin();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            dlg.setMessage("1. En tu m\u00f3vil u ordenador abre:\n" + dc.uri
                                    + "\n\n2. Escribe este c\u00f3digo:\n" + dc.userCode
                                    + "\n\n3. Inicia sesi\u00f3n y acepta. Esta ventana se cierra sola.");
                        }
                    });
                    final boolean ok = outlook.waitForLogin(dc, cancel);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (ok) {
                                dlg.dismiss();
                                Toast.makeText(MainActivity.this, "Outlook conectado",
                                        Toast.LENGTH_SHORT).show();
                                syncOutlook(true);
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            dlg.dismiss();
                            Toast.makeText(MainActivity.this, "No se pudo conectar: "
                                    + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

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
            levelBar.addView(t, iconParams(cellPx, 0f));
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) levelBar.getLayoutParams();
        int rootW = ((View) levelBar.getParent()).getWidth();
        int left = anchor.getLeft() + menuBar.getLeft();
        int barW = cellPx * order.length;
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
        skipButton.setText(skipEmpty ? "Solo escritas: s\u00ed" : "Solo escritas: no");
        eraserButton.setText(eraserOn ? "Borrador: s\u00ed" : "Borrador: no");
        penButton.setLevel(indexOf(PEN_ORDER, penLevel));
        hlButton.setLevel(indexOf(HL_ORDER, hlLevel));
        updateLassoButton();
    }

    private void setLasso(boolean on, boolean task) {
        hideLevels();
        boolean hadPending = inkView.hasPending();
        lassoOn = on;
        taskMode = on && task;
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
            lastDoneTask = taskId;
            undoTaskButton.setEnabled(true);
            inkView.refreshPage();
        }
    }

    private void undoTask() {
        if (lastDoneTask != 0L) {
            taskStore.setDone(lastDoneTask, false);
            lastDoneTask = 0L;
            undoTaskButton.setEnabled(false);
            inkView.refreshPage();
        }
    }

    private void updateSideButton() {
        sideButton.setText(sideAction == 0 ? "Lateral: nada"
                : sideAction == 1 ? "Lateral: lazo" : "Lateral: resaltar");
    }

    private void updateLassoButton() {
        penButton.setActive(!lassoOn && toolMode == 0);
        hlButton.setActive(!lassoOn && toolMode == 3);
        lassoButton.setActive(lassoOn && !taskMode);
        taskButton.setActive(taskMode);
        okButton.setVisibility(taskMode ? View.VISIBLE : View.GONE);
        cancelButton.setVisibility(taskMode ? View.VISIBLE : View.GONE);
    }

    private void updateRefreshButtons() {
        autoButton.setText(autoEvery == 0 ? "Auto: no" : "Auto: cada " + autoEvery);
        modeButton.setText("Vuelta: " + restoreMode.name());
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
        return v;
    }

    private GradientDrawable barBackground() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        return g;
    }

    private static LinearLayout.LayoutParams weight(float w) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, w);
        p.setMargins(3, 0, 3, 0);
        return p;
    }
}
