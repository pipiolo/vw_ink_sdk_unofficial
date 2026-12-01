package io.github.vwunofficial.agenda;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.time.LocalDate;
import java.util.List;

import io.github.vwunofficial.ink.ViwoodsEinkMode;

public final class MainActivity extends Activity
        implements InkPageView.Listener {
    private PageStore store;
    private InkPageView inkView;
    private LinearLayout sheetBar;
    private TextView sheetLabel;
    private Button prevSheet;
    private Button nextSheet;
    private Button undoButton;
    private Button clearButton;
    private Button autoButton;
    private Button modeButton;
    private Button lassoButton;
    private Button undoTaskButton;
    private LinearLayout lassoBar;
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
        if (sideAction == 2 || sideAction < 0 || sideAction > 3) {
            sideAction = 1;
        }
        restoreMode = "GL16".equals(prefs.getString("restoreMode", "FAST"))
                ? ViwoodsEinkMode.GL16 : ViwoodsEinkMode.FAST;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        // Una sola barra compacta: Hoy, hojas (dia/notas/To Do), deshacer y borrar.
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.rgb(238, 238, 238));
        bar.setPadding(8, 6, 8, 6);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        bar.addView(button("Hoy", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                LocalDate today = LocalDate.now();
                ctxDate = today;
                show(PageRef.day(today));
            }
        }), weight(1f));

        sheetBar = new LinearLayout(this);
        sheetBar.setOrientation(LinearLayout.HORIZONTAL);
        sheetBar.setGravity(Gravity.CENTER_VERTICAL);
        prevSheet = button("‹ Hoja", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PageRef p = current.prevSheet();
                if (p != null) {
                    show(p);
                }
            }
        });
        sheetBar.addView(prevSheet, weight(1f));
        sheetLabel = new TextView(this);
        sheetLabel.setTextColor(Color.BLACK);
        sheetLabel.setTextSize(14f);
        sheetLabel.setGravity(Gravity.CENTER);
        sheetBar.addView(sheetLabel, weight(1f));
        nextSheet = button("Hoja ›", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                PageRef n = current.nextSheet();
                if (n != null) {
                    show(n);
                }
            }
        });
        sheetBar.addView(nextSheet, weight(1f));
        bar.addView(sheetBar, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 3f));

        undoButton = button("Deshacer", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inkView.undo();
            }
        });
        bar.addView(undoButton, weight(1.2f));
        clearButton = button("Borrar", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClear();
            }
        });
        bar.addView(clearButton, weight(1f));
        root.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // Segunda barra (provisional, para probar el refresco completo en el aparato).
        LinearLayout bar2 = new LinearLayout(this);
        bar2.setOrientation(LinearLayout.HORIZONTAL);
        bar2.setBackgroundColor(Color.rgb(238, 238, 238));
        bar2.setPadding(8, 0, 8, 6);
        bar2.setGravity(Gravity.CENTER_VERTICAL);
        bar2.addView(button("Refresco", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inkView.fullRefresh(restoreMode);
            }
        }), weight(1f));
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
        bar2.addView(autoButton, weight(1f));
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
        bar2.addView(modeButton, weight(1f));
        lassoButton = button("Lazo", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                lassoOn = !lassoOn;
                inkView.setLassoMode(lassoOn);
                updateLassoButton();
                if (!lassoOn && inkView.hasPending()) {
                    inkView.takePending();
                    inkView.fullRefresh(restoreMode);
                }
            }
        });
        bar2.addView(lassoButton, weight(1f));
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
                        .setTitle("\u00daltimo evento del l\u00e1piz")
                        .setMessage(inkView.penDiagnostics())
                        .setPositiveButton("Cerrar", null)
                        .setOnDismissListener(new DialogInterface.OnDismissListener() {
                            @Override
                            public void onDismiss(DialogInterface d) {
                                if (resumed) {
                                    inkView.startInk();
                                }
                            }
                        })
                        .show();
                return true;
            }
        });
        bar2.addView(sideButton, weight(1f));
        undoTaskButton = button("\u21a9 Tarea", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                undoTask();
            }
        });
        undoTaskButton.setEnabled(false);
        bar2.addView(undoTaskButton, weight(1f));
        for (int i = 0; i < bar2.getChildCount(); i++) {
            ((Button) bar2.getChildAt(i)).setTextSize(12f);
        }
        root.addView(bar2, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // Barra del lazo: solo se ve con Lazo activo. Se confirma con el dedo.
        lassoBar = new LinearLayout(this);
        lassoBar.setOrientation(LinearLayout.HORIZONTAL);
        lassoBar.setBackgroundColor(Color.rgb(238, 238, 238));
        lassoBar.setPadding(8, 0, 8, 6);
        lassoBar.setGravity(Gravity.CENTER_VERTICAL);
        lassoBar.addView(button("Crear tarea", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                createTaskFromLasso();
            }
        }), weight(1f));
        lassoBar.addView(button("Cancelar", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelLasso();
            }
        }), weight(1f));
        for (int i = 0; i < lassoBar.getChildCount(); i++) {
            ((Button) lassoBar.getChildAt(i)).setTextSize(12f);
        }
        lassoBar.setVisibility(View.INVISIBLE);
        root.addView(lassoBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        updateRefreshButtons();

        inkView = new InkPageView(this, store, taskStore);
        inkView.setListener(this);
        inkView.setSideAction(sideAction);
        updateSideButton();
        inkView.setRestoreMode(restoreMode);
        root.addView(inkView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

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
            nextSheet.setText(nextExists ? "Hoja ›" : "+ Hoja");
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
        undoButton.setEnabled(inkable && inkView.strokeCount() > 0);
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
        Toast.makeText(this, "Tarea a\u00f1adida al To Do", Toast.LENGTH_SHORT).show();
        lassoOn = false;
        inkView.setLassoMode(false);
        updateLassoButton();
        inkView.fullRefresh(restoreMode);
    }

    private void cancelLasso() {
        inkView.takePending();
        inkView.fullRefresh(restoreMode);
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
        lassoBar.setVisibility(lassoOn ? View.VISIBLE : View.INVISIBLE);
        lassoButton.setBackgroundColor(lassoOn ? Color.BLACK : Color.rgb(224, 224, 224));
        lassoButton.setTextColor(lassoOn ? Color.WHITE : Color.BLACK);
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

    private static LinearLayout.LayoutParams weight(float w) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, w);
        p.setMargins(3, 0, 3, 0);
        return p;
    }
}
