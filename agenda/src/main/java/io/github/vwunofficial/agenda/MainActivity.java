package io.github.vwunofficial.agenda;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;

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

    private PageRef current = PageRef.day(LocalDate.now());
    private LocalDate ctxDate = LocalDate.now();
    private int lastTodo = 1;
    private boolean resumed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new PageStore(getFilesDir());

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

        inkView = new InkPageView(this, store);
        inkView.setListener(this);
        root.addView(inkView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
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
        inkView.setPage(page, ctxDate, lastTodo);
        updateBar();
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
            boolean nextExists = n != null && store.exists(n.key());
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
                    total = Math.max(idx, store.seqCount(current.seqPrefix()));
                    break;
            }
            sheetLabel.setText(idx + "/" + total);
        }
        boolean inkable = current.inkable();
        undoButton.setEnabled(inkable && inkView.strokeCount() > 0);
        clearButton.setEnabled(inkable && inkView.hasContent());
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
