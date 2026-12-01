package io.github.vwunofficial.agenda;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.time.LocalDate;
import java.time.Month;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;

/** Base comun: pinceles, deteccion de toque (dedo o lapiz) y texto centrado. */
abstract class CalView extends View {
    static final Locale ES = Locale.forLanguageTag("es-ES");

    final float d;
    final Paint line = new Paint();
    final Paint thick = new Paint();
    final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float downX;
    private float downY;

    CalView(Context context) {
        super(context);
        d = getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.WHITE);
        line.setColor(Color.rgb(150, 150, 150));
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Math.max(1f, d * 0.8f));
        thick.setColor(Color.BLACK);
        thick.setStyle(Paint.Style.STROKE);
        thick.setStrokeWidth(Math.max(2f, d * 2f));
        fill.setColor(Color.BLACK);
        fill.setStyle(Paint.Style.FILL);
        text.setColor(Color.BLACK);
    }

    abstract void onTap(float x, float y);

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = e.getX();
            downY = e.getY();
        } else if (action == MotionEvent.ACTION_UP) {
            if (Math.abs(e.getX() - downX) < 24f * d && Math.abs(e.getY() - downY) < 24f * d) {
                onTap(e.getX(), e.getY());
                performClick();
            }
        }
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    void centered(Canvas c, String s, float cx, float cy, float size, int color, boolean bold) {
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(size);
        text.setColor(color);
        text.setFakeBoldText(bold);
        Paint.FontMetrics fm = text.getFontMetrics();
        c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, text);
    }

    void left(Canvas c, String s, float x, float baseline, float size, int color, boolean bold) {
        text.setTextAlign(Paint.Align.LEFT);
        text.setTextSize(size);
        text.setColor(color);
        text.setFakeBoldText(bold);
        c.drawText(s, x, baseline, text);
    }

    static String monthName(int month) {
        return StrokeRenderer.capitalize(Month.of(month).getDisplayName(TextStyle.FULL, ES));
    }

    static final String[] WEEKDAYS = {"L", "M", "X", "J", "V", "S", "D"};
}

/** Vista mensual: cuadricula de 6 semanas; un punto negro con el numero de hojas en los dias con tinta. */
final class MonthView extends CalView {
    interface Callback {
        void onDay(LocalDate day);
    }

    private YearMonth month = YearMonth.now();
    private Map<LocalDate, Integer> counts = Collections.emptyMap();
    private Callback callback;

    MonthView(Context context) {
        super(context);
    }

    void setCallback(Callback cb) {
        callback = cb;
    }

    void show(YearMonth m, Map<LocalDate, Integer> c) {
        month = m;
        counts = c;
        invalidate();
    }

    private LocalDate gridStart() {
        LocalDate first = month.atDay(1);
        return first.minusDays(first.getDayOfWeek().getValue() - 1);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        float cw = w / 7f;
        float headerH = 40f * d;
        float ch = (h - headerH) / 6f;
        for (int i = 0; i < 7; i++) {
            centered(c, WEEKDAYS[i], cw * (i + 0.5f), headerH / 2f, 16f * d, Color.BLACK, true);
        }
        c.drawLine(0, headerH, w, headerH, line);
        LocalDate start = gridStart();
        LocalDate today = LocalDate.now();
        for (int r = 0; r < 6; r++) {
            for (int col = 0; col < 7; col++) {
                LocalDate day = start.plusDays(r * 7L + col);
                float x = col * cw;
                float y = headerH + r * ch;
                boolean inMonth = YearMonth.from(day).equals(month);
                c.drawRect(x, y, x + cw, y + ch, line);
                if (day.equals(today)) {
                    c.drawRect(x + 2f * d, y + 2f * d, x + cw - 2f * d, y + ch - 2f * d, thick);
                }
                left(c, String.valueOf(day.getDayOfMonth()), x + 8f * d, y + 24f * d, 17f * d,
                        inMonth ? Color.BLACK : Color.rgb(170, 170, 170), inMonth);
                Integer n = counts.get(day);
                if (n != null && n > 0) {
                    float cx = x + cw - 24f * d;
                    float cy = y + ch - 24f * d;
                    c.drawCircle(cx, cy, 15f * d, fill);
                    centered(c, String.valueOf(n), cx, cy, 15f * d, Color.WHITE, true);
                }
            }
        }
    }

    @Override
    void onTap(float x, float y) {
        float headerH = 40f * d;
        if (y < headerH || callback == null) {
            return;
        }
        float cw = getWidth() / 7f;
        float ch = (getHeight() - headerH) / 6f;
        int col = Math.min(6, Math.max(0, (int) (x / cw)));
        int row = Math.min(5, Math.max(0, (int) ((y - headerH) / ch)));
        callback.onDay(gridStart().plusDays(row * 7L + col));
    }
}

/** Vista anual: 12 minicalendarios; los dias con tinta salen en negro. */
final class YearView extends CalView {
    interface Callback {
        void onMonth(YearMonth month);

        void onDay(LocalDate day);
    }

    private int year = LocalDate.now().getYear();
    private Map<LocalDate, Integer> counts = Collections.emptyMap();
    private Callback callback;

    YearView(Context context) {
        super(context);
    }

    void setCallback(Callback cb) {
        callback = cb;
    }

    void show(int y, Map<LocalDate, Integer> c) {
        year = y;
        counts = c;
        invalidate();
    }

    private float titleH() {
        return 40f * d;
    }

    @Override
    protected void onDraw(Canvas c) {
        float bw = getWidth() / 3f;
        float bh = getHeight() / 4f;
        LocalDate today = LocalDate.now();
        RectF r = new RectF();
        for (int m = 1; m <= 12; m++) {
            float bx = ((m - 1) % 3) * bw;
            float by = ((m - 1) / 3) * bh;
            left(c, monthName(m), bx + 12f * d, by + 28f * d, 18f * d, Color.BLACK, true);
            float gx = bx + 8f * d;
            float gy = by + titleH();
            float cellW = (bw - 16f * d) / 7f;
            float cellH = (bh - titleH() - 8f * d) / 6f;
            YearMonth ym = YearMonth.of(year, m);
            int off = ym.atDay(1).getDayOfWeek().getValue() - 1;
            for (int day = 1; day <= ym.lengthOfMonth(); day++) {
                int pos = off + day - 1;
                float cx = gx + (pos % 7) * cellW;
                float cy = gy + (pos / 7) * cellH;
                LocalDate date = ym.atDay(day);
                Integer n = counts.get(date);
                boolean ink = n != null && n > 0;
                if (ink) {
                    r.set(cx + 2f * d, cy + 2f * d, cx + cellW - 2f * d, cy + cellH - 2f * d);
                    c.drawRoundRect(r, 4f * d, 4f * d, fill);
                } else if (date.equals(today)) {
                    r.set(cx + 2f * d, cy + 2f * d, cx + cellW - 2f * d, cy + cellH - 2f * d);
                    c.drawRoundRect(r, 4f * d, 4f * d, thick);
                }
                centered(c, String.valueOf(day), cx + cellW / 2f, cy + cellH / 2f, 12f * d,
                        ink ? Color.WHITE : Color.BLACK, false);
            }
        }
    }

    @Override
    void onTap(float x, float y) {
        if (callback == null) {
            return;
        }
        float bw = getWidth() / 3f;
        float bh = getHeight() / 4f;
        int bc = Math.min(2, Math.max(0, (int) (x / bw)));
        int br = Math.min(3, Math.max(0, (int) (y / bh)));
        int m = br * 3 + bc + 1;
        YearMonth ym = YearMonth.of(year, m);
        float lx = x - bc * bw - 8f * d;
        float ly = y - br * bh - titleH();
        if (ly >= 0 && lx >= 0) {
            float cellW = (bw - 16f * d) / 7f;
            float cellH = (bh - titleH() - 8f * d) / 6f;
            int col = (int) (lx / cellW);
            int row = (int) (ly / cellH);
            int off = ym.atDay(1).getDayOfWeek().getValue() - 1;
            int day = row * 7 + col - off + 1;
            if (col < 7 && row < 6 && day >= 1 && day <= ym.lengthOfMonth()) {
                callback.onDay(ym.atDay(day));
                return;
            }
        }
        callback.onMonth(ym);
    }
}

/** Vista semanal: 7 dias en dos columnas; cada celda muestra la parte superior de la primera hoja. */
final class WeekView extends CalView {
    interface Callback {
        void onDay(LocalDate day);
    }

    private final PageStore store;
    private LocalDate weekStart = LocalDate.now();
    private Bitmap[] thumbs;
    private int[] pages = new int[7];
    private Callback callback;

    WeekView(Context context, PageStore store) {
        super(context);
        this.store = store;
    }

    void setCallback(Callback cb) {
        callback = cb;
    }

    void show(LocalDate anyDay) {
        weekStart = anyDay.minusDays(anyDay.getDayOfWeek().getValue() - 1);
        releaseThumbs();
        invalidate();
    }

    private void releaseThumbs() {
        if (thumbs != null) {
            for (Bitmap b : thumbs) {
                if (b != null) {
                    b.recycle();
                }
            }
        }
        thumbs = null;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        releaseThumbs();
    }

    private float headerH() {
        return 36f * d;
    }

    private void ensureThumbs() {
        if (thumbs != null || getWidth() == 0) {
            return;
        }
        float cw = getWidth() / 2f;
        float ch = getHeight() / 4f;
        int tw = Math.max(1, (int) cw);
        int th = Math.max(1, (int) (ch - headerH()));
        thumbs = new Bitmap[7];
        pages = new int[7];
        Paint pen = StrokeRenderer.newPenPaint();
        for (int i = 0; i < 7; i++) {
            LocalDate day = weekStart.plusDays(i);
            pages[i] = store.pageCount(day);
            PageData pd = pages[i] > 0 ? store.load(day, 0) : null;
            if (pd == null || pd.width <= 0) {
                continue;
            }
            Bitmap b = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            cv.drawColor(Color.WHITE);
            float s = (float) tw / pd.width;
            cv.scale(s, s);
            for (Stroke st : pd.strokes) {
                StrokeRenderer.draw(cv, pen, st);
            }
            thumbs[i] = b;
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        ensureThumbs();
        if (thumbs == null) {
            return;
        }
        float cw = getWidth() / 2f;
        float ch = getHeight() / 4f;
        float hh = headerH();
        LocalDate today = LocalDate.now();
        String[] names = {"Lun", "Mar", "Mi\u00e9", "Jue", "Vie", "S\u00e1b", "Dom"};
        for (int i = 0; i < 7; i++) {
            float x = (i % 2) * cw;
            float y = (i / 2) * ch;
            LocalDate day = weekStart.plusDays(i);
            c.drawRect(x, y, x + cw, y + ch, line);
            left(c, names[i] + " " + day.getDayOfMonth(), x + 10f * d, y + 25f * d, 17f * d,
                    Color.BLACK, true);
            c.drawLine(x, y + hh, x + cw, y + hh, line);
            if (thumbs[i] != null) {
                c.drawBitmap(thumbs[i], x, y + hh, null);
            }
            if (pages[i] > 0) {
                float cx = x + cw - 22f * d;
                float cy = y + hh / 2f;
                c.drawCircle(cx, cy, 13f * d, fill);
                centered(c, String.valueOf(pages[i]), cx, cy, 14f * d, Color.WHITE, true);
            }
            if (day.equals(today)) {
                c.drawRect(x + 2f * d, y + 2f * d, x + cw - 2f * d, y + ch - 2f * d, thick);
            }
        }
    }

    @Override
    void onTap(float x, float y) {
        if (callback == null) {
            return;
        }
        float cw = getWidth() / 2f;
        float ch = getHeight() / 4f;
        int col = Math.min(1, Math.max(0, (int) (x / cw)));
        int row = Math.min(3, Math.max(0, (int) (y / ch)));
        int i = row * 2 + col;
        if (i < 7) {
            callback.onDay(weekStart.plusDays(i));
        }
    }
}
