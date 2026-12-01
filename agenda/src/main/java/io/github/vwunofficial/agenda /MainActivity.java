package io.github.vwunofficial.agenda;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.WeekFields;
import java.util.Locale;
import java.util.Map;

public final class MainActivity extends Activity implements InkPageView.Listener {
    private enum Mode { YEAR, MONTH, WEEK, DAY }

    private static final Locale ES = Locale.forLanguageTag("es-ES");
    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("MMMM yyyy", ES);
    private static final DateTimeFormatter DAY_FMT =
            DateTimeFormatter.ofPattern("EEEE d 'de' MMMM 'de' yyyy", ES);
    private static final DateTimeFormatter SHORT_FMT = DateTimeFormatter.ofPattern("d MMM", ES);

    private PageStore store;
    private InkPageView inkView;
    private YearView yearView;
    private MonthView monthView;
    private WeekView weekView;
    private TextView title;
    private TextView pageLabel;
    private LinearLayout dayBar;
    private Button[] modeButtons;
    private Button prevPage;
    private Button nextPage;
    private Button undoButton;
    private Button clearButton;

    private Mode mode = Mode.DAY;
    private LocalDate current = LocalDate.now();
    private boolean resumed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new PageStore(getFilesDir());

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        // Barra de modos
        LinearLayout modeBar = bar();
        String[] labels = {"A\u00f1o", "Mes", "Semana", "D\u00eda"};
        final Mode[] modes = {Mode.YEAR, Mode.MONTH, Mode.WEEK, Mode.DAY};
        modeButtons = new Button[4];
        for (int i = 0; i < 4; i++) {
            final Mode m = modes[i];
            modeButtons[i] = button(labels[i], new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setMode(m);
                }
            });
            modeBar.addView(modeButtons[i], weight());
        }
        modeBar.addView(button("Hoy", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                current = LocalDate.now();
                refresh();
            }
        }), weight());
        root.addView(modeBar, wrap());

        // Barra de navegacion con titulo
        LinearLayout navBar = bar();
        navBar.addView(button("\u2039", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                navigate(-1);
            }
        }), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        title = new TextView(this);
        title.setTextColor(Color.BLACK);
        title.setTextSize(18f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        navBar.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 4f));
        navBar.addView(button("\u203a", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                navigate(1);
            }
        }), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(navBar, wrap());

        // Barra de hojas (solo en vista diaria)
        dayBar = bar();
        prevPage = button("\u2039 Hoja", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int idx = inkView.pageIndex();
                if (idx > 0) {
                    inkView.setPage(current, idx - 1);
                }
            }
        });
        dayBar.addView(prevPage, weight());
        pageLabel = new TextView(this);
        pageLabel.setTextColor(Color.BLACK);
        pageLabel.setTextSize(15f);
        pageLabel.setGravity(Gravity.CENTER);
        dayBar.addView(pageLabel, weight());
        nextPage = button("Hoja \u203a", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inkView.setPage(current, inkView.pageIndex() + 1);
            }
        });
        dayBar.addView(nextPage, weight());
        undoButton = button("Deshacer", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inkView.undo();
            }
        });
        dayBar.addView(undoButton, weight());
        clearButton = button("Borrar", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClear();
            }
        });
        dayBar.addView(clearButton, weight());
        root.addView(dayBar, wrap());

        // Contenido
        FrameLayout content = new FrameLayout(this);
        yearView = new YearView(this);
        monthView = new MonthView(this);
        weekView = new WeekView(this, store);
        inkView = new InkPageView(this, store);
        inkView.setListener(this);
        content.addView(yearView, matchParent());
        content.addView(monthView, matchParent());
        content.addView(weekView, matchParent());
        content.addView(inkView, matchParent());
        root.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        yearView.setCallback(new YearView.Callback() {
            @Override
            public void onMonth(YearMonth month) {
                current = month.atDay(1);
                setMode(Mode.MONTH);
            }

            @Override
            public void onDay(LocalDate day) {
                current = day;
                setMode(Mode.DAY);
            }
        });
        monthView.setCallback(new MonthView.Callback() {
            @Override
            public void onDay(LocalDate day) {
                current = day;
                setMode(Mode.DAY);
            }
        });
        weekView.setCallback(new WeekView.Callback() {
            @Override
            public void onDay(LocalDate day) {
                current = day;
                setMode(Mode.DAY);
            }
        });

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        refresh();
    }

    @Override
    protected void onPause() {
        resumed = false;
        inkView.flushSave();
        inkView.stopInk();
        super.onPause();
    }

    @Override
    public void onPageStateChanged() {
        if (mode == Mode.DAY) {
            updateDayBar();
        }
    }

    // ------------------------------------------------------------------ navegacion

    private void setMode(Mode m) {
        mode = m;
        refresh();
    }

    private void navigate(int dir) {
        switch (mode) {
            case YEAR:
                current = current.plusYears(dir);
                break;
            case MONTH:
                current = current.plusMonths(dir);
                break;
            case WEEK:
                current = current.plusWeeks(dir);
                break;
            default:
                current = current.plusDays(dir);
                break;
        }
        refresh();
    }

    private void refresh() {
        Map<LocalDate, Integer> counts = store.counts();
        yearView.setVisibility(mode == Mode.YEAR ? View.VISIBLE : View.GONE);
        monthView.setVisibility(mode == Mode.MONTH ? View.VISIBLE : View.GONE);
        weekView.setVisibility(mode == Mode.WEEK ? View.VISIBLE : View.GONE);
        inkView.setVisibility(mode == Mode.DAY ? View.VISIBLE : View.GONE);
        dayBar.setVisibility(mode == Mode.DAY ? View.VISIBLE : View.GONE);

        switch (mode) {
            case YEAR:
                yearView.show(current.getYear(), counts);
                title.setText(String.valueOf(current.getYear()));
                break;
            case MONTH:
                monthView.show(YearMonth.from(current), counts);
                title.setText(StrokeRenderer.capitalize(MONTH_FMT.format(current)));
                break;
            case WEEK:
                weekView.show(current);
                LocalDate ws = current.minusDays(current.getDayOfWeek().getValue() - 1);
                title.setText("Semana " + current.get(WeekFields.ISO.weekOfWeekBasedYear())
                        + " \u00b7 " + SHORT_FMT.format(ws) + " \u2013 "
                        + SHORT_FMT.format(ws.plusDays(6)));
                break;
            default:
                inkView.showDay(current);
                title.setText(StrokeRenderer.capitalize(DAY_FMT.format(current)));
                updateDayBar();
                break;
        }

        Mode[] modes = {Mode.YEAR, Mode.MONTH, Mode.WEEK, Mode.DAY};
        for (int i = 0; i < 4; i++) {
            boolean on = modes[i] == mode;
            modeButtons[i].setBackgroundColor(on ? Color.BLACK : Color.rgb(232, 232, 232));
            modeButtons[i].setTextColor(on ? Color.WHITE : Color.BLACK);
        }

        if (mode == Mode.DAY && resumed) {
            inkView.startInk();
        } else {
            inkView.stopInk();
        }
    }

    private void updateDayBar() {
        int count = store.pageCount(current);
        int idx = inkView.pageIndex();
        pageLabel.setText("Hoja " + (idx + 1) + "/" + Math.max(count, idx + 1));
        prevPage.setEnabled(idx > 0);
        // Se puede avanzar hasta una hoja nueva, pero solo si la hoja actual ya tiene tinta.
        nextPage.setEnabled(idx < count);
        nextPage.setText(idx == count - 1 ? "+ Hoja" : "Hoja \u203a");
        boolean hasInk = inkView.strokeCount() > 0;
        undoButton.setEnabled(hasInk);
        clearButton.setEnabled(hasInk);
    }

    private void confirmClear() {
        inkView.stopInk();
        new AlertDialog.Builder(this)
                .setMessage("\u00bfBorrar esta hoja?")
                .setPositiveButton("Borrar", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        inkView.clearPage();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
                    @Override
                    public void onDismiss(android.content.DialogInterface dialog) {
                        if (mode == Mode.DAY && resumed) {
                            inkView.startInk();
                        }
                    }
                })
                .show();
    }

    // ------------------------------------------------------------------ utilidades de UI

    private LinearLayout bar() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setBackgroundColor(Color.rgb(238, 238, 238));
        l.setPadding(8, 8, 8, 8);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(13f);
        b.setAllCaps(false);
        b.setTextColor(Color.BLACK);
        b.setBackgroundColor(Color.rgb(232, 232, 232));
        b.setOnClickListener(l);
        return b;
    }

    private static LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        p.setMargins(3, 0, 3, 0);
        return p;
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
    }
}
