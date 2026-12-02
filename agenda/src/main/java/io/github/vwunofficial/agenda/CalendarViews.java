package io.github.vwunofficial.agenda;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Identifica una hoja de la agenda: ano, mes, semana, dia, notas del dia o To Do. */
final class PageRef {
    enum Kind { YEAR, MONTH, WEEK, DAY, NOTES, TODO }

    final Kind kind;
    final LocalDate date; // null en TODO
    final int n;          // numero de hoja en NOTES (1..) y TODO (1..)

    private PageRef(Kind kind, LocalDate date, int n) {
        this.kind = kind;
        this.date = date;
        this.n = n;
    }

    static PageRef year(int y) {
        return new PageRef(Kind.YEAR, LocalDate.of(y, 1, 1), 0);
    }

    static PageRef month(LocalDate d) {
        return new PageRef(Kind.MONTH, d.withDayOfMonth(1), 0);
    }

    static PageRef week(LocalDate d) {
        return new PageRef(Kind.WEEK, d.minusDays(d.getDayOfWeek().getValue() - 1), 0);
    }

    static PageRef day(LocalDate d) {
        return new PageRef(Kind.DAY, d, 0);
    }

    static PageRef notes(LocalDate d, int n) {
        return new PageRef(Kind.NOTES, d, n);
    }

    static PageRef todo(int n) {
        return new PageRef(Kind.TODO, null, Math.max(1, n));
    }

    String key() {
        switch (kind) {
            case YEAR:
                return "year_" + date.getYear();
            case MONTH:
                return "month_" + date.toString().substring(0, 7);
            case WEEK:
                return "week_" + date;
            case DAY:
                return "day_" + date;
            case NOTES:
                return "notes_" + date + "_" + n;
            default:
                return "todo_" + n;
        }
    }

    /** La hoja del ano es solo un indice: no admite escritura. */
    boolean inkable() {
        return kind != Kind.YEAR;
    }

    /** Hojas de notas del dia: se renumeran al borrar una (las del To Do no). */
    boolean isSequence() {
        return kind == Kind.NOTES;
    }

    /** Reconstruye una hoja a partir de su clave de almacen; null si no se reconoce. */
    static PageRef fromKey(String k) {
        try {
            if (k.startsWith("year_")) {
                return year(Integer.parseInt(k.substring(5)));
            } else if (k.startsWith("month_")) {
                return month(LocalDate.parse(k.substring(6) + "-01"));
            } else if (k.startsWith("week_")) {
                return week(LocalDate.parse(k.substring(5)));
            } else if (k.startsWith("day_")) {
                return day(LocalDate.parse(k.substring(4)));
            } else if (k.startsWith("notes_")) {
                return notes(LocalDate.parse(k.substring(6, 16)), Integer.parseInt(k.substring(17)));
            } else if (k.startsWith("todo_")) {
                return todo(Integer.parseInt(k.substring(5)));
            }
        } catch (RuntimeException e) {
            return null;
        }
        return null;
    }

    String seqPrefix() {
        return kind == Kind.NOTES ? "notes_" + date + "_" : "todo_";
    }

    PageRef shifted(int dir) {
        switch (kind) {
            case YEAR:
                return year(date.getYear() + dir);
            case MONTH:
                return month(date.plusMonths(dir));
            case WEEK:
                return week(date.plusWeeks(dir));
            case DAY:
                return day(date.plusDays(dir));
            default:
                return this;
        }
    }

    /** Hoja anterior dentro de la misma serie (dia -> notas 1 -> notas 2...; To Do 1 -> 2...). */
    PageRef prevSheet() {
        switch (kind) {
            case NOTES:
                return n > 1 ? notes(date, n - 1) : day(date);
            case TODO:
                return n > 1 ? todo(n - 1) : null;
            default:
                return null;
        }
    }

    PageRef nextSheet() {
        switch (kind) {
            case DAY:
                return notes(date, 1);
            case NOTES:
                return notes(date, n + 1);
            case TODO:
                return todo(n + 1);
            default:
                return null;
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof PageRef && ((PageRef) o).key().equals(key());
    }

    @Override
    public int hashCode() {
        return key().hashCode();
    }
}

/** Zona tactil de una plantilla: lleva a otra hoja o marca/desmarca una casilla del To Do. */
final class Hotspot {
    final RectF rect;
    final PageRef target; // null si es una casilla
    final int toggle;     // indice de casilla manual, -1 si no lo es
    final long taskId;    // casilla de una tarea (completarla), -1 si no lo es

    Hotspot(RectF rect, PageRef target, int toggle, long taskId) {
        this.rect = rect;
        this.target = target;
        this.toggle = toggle;
        this.taskId = taskId;
    }

    boolean contains(float x, float y) {
        return rect.contains(x, y);
    }
}

/**
 * Dibuja las plantillas de la agenda (formato "Agenda 2026": indice anual, mes, semana, dia,
 * notas y To Do) y devuelve las zonas tactiles (vinculos). Se dibuja en unidades de pagina
 * 595 x 842 escaladas al tamano de la vista y centradas.
 */
final class Templates {
    static final int TODO_ROWS = 23;

    private static final Locale ES = Locale.forLanguageTag("es-ES");
    private static final String[] MES = {"Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio",
            "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre"};
    private static final String[] MES3 = {"ene", "feb", "mar", "abr", "may", "jun", "jul", "ago",
            "sep", "oct", "nov", "dic"};
    private static final String[] DIA = {"Lunes", "Martes", "Miércoles", "Jueves", "Viernes",
            "Sábado", "Domingo"};
    private static final String[] LMX = {"L", "M", "X", "J", "V", "S", "D"};
    private static final int GRAY = Color.rgb(110, 110, 110);

    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint box = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rule = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thin = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chev = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint taskPen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private final Paint evFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private OutlookStore outlook;
    private int leftInset;

    void setOutlook(OutlookStore o) {
        outlook = o;
    }

    private volatile boolean showEvents = true;

    void setShowEvents(boolean on) {
        showEvents = on;
    }

    void setLeftInset(int px) {
        leftInset = Math.max(0, px);
    }

    private Canvas c;
    private float s;
    private float ox;
    private List<Hotspot> hs;

    Templates() {
        box.setStyle(Paint.Style.STROKE);
        box.setColor(Color.BLACK);
        box.setStrokeWidth(1f);
        rule.setStyle(Paint.Style.STROKE);
        rule.setColor(Color.BLACK);
        rule.setStrokeWidth(1.4f);
        thin.setStyle(Paint.Style.STROKE);
        thin.setColor(GRAY);
        thin.setStrokeWidth(0.8f);
        chev.setStyle(Paint.Style.STROKE);
        chev.setColor(Color.BLACK);
        chev.setStrokeWidth(2f);
        chev.setStrokeCap(Paint.Cap.ROUND);
        chev.setStrokeJoin(Paint.Join.ROUND);
        fillP.setStyle(Paint.Style.FILL);
        fillP.setColor(Color.BLACK);
        evFill.setStyle(Paint.Style.FILL);
        evFill.setColor(Color.argb(55, 0, 0, 0));
        taskPen.setStyle(Paint.Style.STROKE);
        taskPen.setColor(Color.BLACK);
        taskPen.setStrokeCap(Paint.Cap.ROUND);
        taskPen.setStrokeJoin(Paint.Join.ROUND);
    }

    /**
     * @param ctx      fecha de contexto: a donde llevan los vinculos "Mes", "Semana" y "Ano"
     * @param lastTodo hoja del To Do a la que lleva el vinculo "ToDo"
     * @param inkDays  dias con contenido (se marcan en el indice anual y en el mes)
     * @param checks   casillas marcadas del To Do (un bit por casilla)
     * @param tasks    tareas que caen en cada fila de esta hoja del To Do (null = ninguna)
     */
    List<Hotspot> draw(Canvas canvas, int w, int h, PageRef ref, LocalDate ctx, int lastTodo,
                       Set<LocalDate> inkDays, long checks, Task[] tasks) {
        c = canvas;
        hs = new ArrayList<>();
        s = Math.min(w / StrokeRenderer.PAGE_W, h / StrokeRenderer.PAGE_H);
        float spare = w - StrokeRenderer.PAGE_W * s;
        ox = Math.round(Math.min(spare, Math.max(spare / 2f, leftInset)));
        c.drawColor(Color.WHITE);
        c.save();
        c.translate(ox, 0f);
        c.scale(s, s);
        switch (ref.kind) {
            case YEAR:
                year(ref, inkDays);
                break;
            case MONTH:
                month(ref, inkDays);
                break;
            case WEEK:
                week(ref);
                break;
            case DAY:
                day(ref);
                break;
            case NOTES:
                notes(ref);
                break;
            default:
                todo(ref, checks, tasks);
                break;
        }
        navBar(ref, ctx, lastTodo);
        c.restore();
        return hs;
    }

    // ------------------------------------------------------------------ utilidades

    private void link(float x0, float y0, float x1, float y1, PageRef target) {
        hs.add(new Hotspot(new RectF(ox + x0 * s, y0 * s, ox + x1 * s, y1 * s), target, -1,
                -1L));
    }

    private void toggleSpot(float x0, float y0, float x1, float y1, int index) {
        hs.add(new Hotspot(new RectF(ox + x0 * s, y0 * s, ox + x1 * s, y1 * s), null, index, -1L));
    }

    private void taskSpot(float x0, float y0, float x1, float y1, long taskId) {
        hs.add(new Hotspot(new RectF(ox + x0 * s, y0 * s, ox + x1 * s, y1 * s), null, -1, taskId));
    }

    private void text(String t, float x, float y, float size, boolean bold, Paint.Align align,
                      int color) {
        text.setTextSize(size);
        text.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        text.setTextAlign(align);
        text.setColor(color);
        c.drawText(t, x, y, text);
    }

    private void title(String t) {
        text(t, 14f, 46f, 18f, true, Paint.Align.LEFT, Color.BLACK);
    }

    private void hline(float x0, float x1, float y) {
        c.drawLine(x0, y, x1, y, thin);
    }

    private void labelBox(float x0, float y0, float x1, float y1, String label) {
        c.drawRect(x0, y0, x1, y1, box);
        text(label, x0 + 5f, y0 + (y1 - y0) / 2f + 4f, 11f, false, Paint.Align.LEFT, Color.BLACK);
    }

    private void chevron(float cx, float cy, int dir) {
        float tip = cx + dir * 4f;
        float tail = cx - dir * 4f;
        path.reset();
        path.moveTo(tail, cy - 12f);
        path.lineTo(tip, cy);
        path.lineTo(tail, cy + 12f);
        c.drawPath(path, chev);
    }

    /** Flechas anterior/siguiente en la cabecera (ano, mes y semana). */
    private void arrows(PageRef ref) {
        chevron(526f, 38f, -1);
        chevron(566f, 38f, 1);
        link(504f, 16f, 546f, 58f, ref.shifted(-1));
        link(546f, 16f, 588f, 58f, ref.shifted(1));
    }

    /** Barra "Ano | Mes | Semana ... ToDo" y linea de cabecera, igual en todas las hojas. */
    private void navBar(PageRef ref, LocalDate ctx, int lastTodo) {
        text("Año", 14f, 77f, 13f, false, Paint.Align.LEFT, Color.BLACK);
        text("|", 47f, 77f, 13f, false, Paint.Align.LEFT, Color.BLACK);
        text("Mes", 64f, 77f, 13f, false, Paint.Align.LEFT, Color.BLACK);
        text("|", 98f, 77f, 13f, false, Paint.Align.LEFT, Color.BLACK);
        text("Semana", 115f, 77f, 13f, false, Paint.Align.LEFT, Color.BLACK);
        text("ToDo", 581f, 77f, 13f, false, Paint.Align.RIGHT, Color.BLACK);
        // subrayado de la seccion actual
        float uy = 80f;
        switch (ref.kind) {
            case YEAR:
                c.drawLine(14f, uy, 38f, uy, rule);
                break;
            case MONTH:
                c.drawLine(64f, uy, 90f, uy, rule);
                break;
            case WEEK:
                c.drawLine(115f, uy, 160f, uy, rule);
                break;
            case TODO:
                c.drawLine(551f, uy, 581f, uy, rule);
                break;
            default:
                break;
        }
        c.drawLine(14f, 84f, 581f, 84f, rule);
        link(6f, 60f, 46f, 86f, PageRef.year(ctx.getYear()));
        link(56f, 60f, 98f, 86f, PageRef.month(ctx));
        link(106f, 60f, 176f, 86f, PageRef.week(ctx));
        link(520f, 60f, 588f, 86f, PageRef.todo(lastTodo));
    }

    private static int isoWeek(LocalDate d) {
        return d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR);
    }

    // ------------------------------------------------------------------ ano

    private void year(PageRef ref, Set<LocalDate> ink) {
        int year = ref.date.getYear();
        title("INDICE ANUAL " + year);
        arrows(ref);
        LocalDate today = LocalDate.now();
        for (int m = 1; m <= 12; m++) {
            int col = (m - 1) % 3;
            int row = (m - 1) / 3;
            float bx = 19f + 192f * col;
            float by = 96f + 160f * row;
            c.drawRect(bx - 5f, by, bx + 179f, by + 155f, box);
            text(MES[m - 1].toUpperCase(ES), bx + 87f, by + 16f, 11f, true, Paint.Align.CENTER,
                    Color.BLACK);
            link(bx, by + 2f, bx + 174f, by + 20f, PageRef.month(LocalDate.of(year, m, 1)));
            text("SEM.", bx + 12f, by + 34f, 7.5f, true, Paint.Align.CENTER, Color.BLACK);
            for (int k = 0; k < 7; k++) {
                text(LMX[k], bx + 36.5f + 21f * k, by + 34f, 9.5f, true, Paint.Align.CENTER,
                        Color.BLACK);
            }
            YearMonth ym = YearMonth.of(year, m);
            LocalDate first = ym.atDay(1);
            int off = first.getDayOfWeek().getValue() - 1;
            int len = ym.lengthOfMonth();
            int rows = (off + len + 6) / 7;
            for (int r = 0; r < rows; r++) {
                float ty = by + 41f + 18f * r;
                LocalDate rowMon = first.minusDays(off).plusDays(7L * r);
                text(String.valueOf(isoWeek(rowMon)), bx + 12f, ty + 11f, 10.5f, false,
                        Paint.Align.CENTER, Color.BLACK);
                link(bx + 2f, ty - 3f, bx + 23f, ty + 15f, PageRef.week(rowMon));
            }
            for (int day = 1; day <= len; day++) {
                int pos = off + day - 1;
                float cx = bx + 36.5f + 21f * (pos % 7);
                float ty = by + 41f + 18f * (pos / 7);
                LocalDate date = first.plusDays(day - 1);
                text(String.valueOf(day), cx, ty + 11f, 11f, false, Paint.Align.CENTER,
                        Color.BLACK);
                if (ink != null && ink.contains(date)) {
                    c.drawRect(cx - 5f, ty + 13.5f, cx + 5f, ty + 15.5f, fillP);
                }
                if (date.equals(today)) {
                    c.drawRect(cx - 9.5f, ty - 2f, cx + 9.5f, ty + 16f, rule);
                }
                link(cx - 10f, ty - 3f, cx + 10f, ty + 15f, PageRef.day(date));
            }
        }
    }

    // ------------------------------------------------------------------ mes

    private void month(PageRef ref, Set<LocalDate> ink) {
        LocalDate first = ref.date;
        YearMonth ym = YearMonth.from(first);
        title(MES[first.getMonthValue() - 1].toUpperCase(ES) + " " + first.getYear());
        arrows(ref);
        int off = first.getDayOfWeek().getValue() - 1;
        int len = ym.lengthOfMonth();
        int rows = (off + len + 6) / 7;
        float gx0 = 65f;
        float gx1 = 530f;
        float gy0 = 128f;
        float gy1 = 368f;
        float cw = (gx1 - gx0) / 7f;
        float rh = (gy1 - gy0) / rows;
        for (int k = 0; k < 7; k++) {
            text(LMX[k], gx0 + cw * (k + 0.5f), 120f, 10f, true, Paint.Align.CENTER, Color.BLACK);
        }
        LocalDate today = LocalDate.now();
        LocalDate gridStart = first.minusDays(off);
        for (int r = 0; r < rows; r++) {
            float y0 = gy0 + r * rh;
            LocalDate rowMon = gridStart.plusDays(7L * r);
            text(String.valueOf(isoWeek(rowMon)), 44f, y0 + rh / 2f + 3f, 8f, false,
                    Paint.Align.CENTER, Color.BLACK);
            link(14f, y0, 62f, y0 + rh, PageRef.week(rowMon));
            for (int k = 0; k < 7; k++) {
                float x0 = gx0 + k * cw;
                c.drawRect(x0, y0, x0 + cw, y0 + rh, box);
                int idx = r * 7 + k - off;
                if (idx < 0 || idx >= len) {
                    continue;
                }
                LocalDate day = first.plusDays(idx);
                text(String.valueOf(idx + 1), x0 + cw / 2f, y0 + rh / 2f + 5f, 15f, false,
                        Paint.Align.CENTER, Color.BLACK);
                if (ink != null && ink.contains(day)) {
                    c.drawRect(x0 + cw - 12f, y0 + rh - 11f, x0 + cw - 6f, y0 + rh - 5f, fillP);
                }
                if (day.equals(today)) {
                    c.drawRect(x0 + 2f, y0 + 2f, x0 + cw - 2f, y0 + rh - 2f, rule);
                }
                link(x0, y0, x0 + cw, y0 + rh, PageRef.day(day));
            }
        }
        labelBox(14f, 420f, 581f, 442f, "OBJETIVOS DEL MES");
        for (int k = 0; k < 5; k++) {
            hline(14f, 581f, 456f + 28.7f * k);
        }
        labelBox(14f, 608f, 290f, 629f, "PROYECTOS CLAVE");
        labelBox(306f, 608f, 581f, 629f, "NOTAS DEL MES");
        for (int k = 0; k < 6; k++) {
            float y = 650f + 29.8f * k;
            hline(14f, 290f, y);
            hline(306f, 581f, y);
        }
    }

    // ------------------------------------------------------------------ semana

    private void week(PageRef ref) {
        LocalDate mon = ref.date;
        LocalDate sun = mon.plusDays(6);
        title("OBJETIVOS S" + isoWeek(mon) + " - " + mon.getDayOfMonth() + " "
                + MES3[mon.getMonthValue() - 1] + " - " + sun.getDayOfMonth() + " "
                + MES3[sun.getMonthValue() - 1] + " " + mon.get(IsoFields.WEEK_BASED_YEAR));
        arrows(ref);
        labelBox(14f, 108f, 581f, 126f, "OBJETIVOS SEMANALES");
        for (int k = 0; k < 5; k++) {
            float y = 152f + 24f * k;
            text((k + 1) + ".", 14f, y + 4f, 11f, false, Paint.Align.LEFT, Color.BLACK);
            hline(34f, 276f, y + 6f);
            text((k + 6) + ".", 316f, y + 4f, 11f, false, Paint.Align.LEFT, Color.BLACK);
            hline(338f, 581f, y + 6f);
        }
        labelBox(14f, 284f, 581f, 302f, "AGENDA RESUMIDA OUTLOOK");
        float tx0 = 14f;
        float tx1 = 581f;
        float colW = (tx1 - tx0) / 5f;
        c.drawRect(tx0, 318f, tx1, 642f, box);
        for (int k = 0; k < 5; k++) {
            float x0 = tx0 + colW * k;
            if (k > 0) {
                c.drawLine(x0, 318f, x0, 642f, box);
            }
            LocalDate day = mon.plusDays(k);
            text(DIA[k] + " " + day.getDayOfMonth(), x0 + colW / 2f, 342f, 13f, false,
                    Paint.Align.CENTER, Color.BLACK);
            link(x0, 318f, x0 + colW, 356f, PageRef.day(day));
            for (int r = 0; r < 10; r++) {
                hline(x0 + 8f, x0 + colW - 8f, 391f + 25.8f * r);
            }
        }
        weekEvents(mon, tx0, colW);
        labelBox(14f, 650f, 581f, 668f, "KPIs / SEGUIMIENTO");
        String[] kpi = {"Seguridad", "Produccion", "Calidad"};
        float[] kx = {14f, 206f, 400f};
        for (int k = 0; k < 3; k++) {
            text(kpi[k], kx[k], 685f, 12f, false, Paint.Align.LEFT, Color.BLACK);
            for (int r = 0; r < 5; r++) {
                hline(kx[k], kx[k] + 178f, 706f + 20f * r);
            }
        }
    }

    // ------------------------------------------------------------------ dia

    private void day(PageRef ref) {
        LocalDate d = ref.date;
        chevron(19f, 40f, -1);
        chevron(172f, 40f, 1);
        link(4f, 18f, 44f, 58f, PageRef.day(d.minusDays(1)));
        link(150f, 18f, 192f, 58f, PageRef.day(d.plusDays(1)));
        text(String.valueOf(d.getDayOfMonth()), 76f, 50f, 24f, false, Paint.Align.RIGHT,
                Color.BLACK);
        c.drawLine(81f, 28f, 81f, 52f, box);
        text(DIA[d.getDayOfWeek().getValue() - 1], 90f, 40f, 13f, false, Paint.Align.LEFT,
                Color.BLACK);
        text(MES[d.getMonthValue() - 1] + " " + d.getYear(), 90f, 51f, 10f, false,
                Paint.Align.LEFT, Color.BLACK);

        labelBox(14f, 108f, 156f, 127f, "SCHEDULE OUTLOOK");
        for (int i = 0; i < 12; i++) {
            float y0 = 145f + 56.1f * i;
            c.drawLine(14f, y0, 156f, y0, box);
            hline(14f, 156f, y0 + 28.05f);
            text(String.format(ES, "%02d", 7 + i), 15f, y0 + 18.5f, 13f, false, Paint.Align.LEFT,
                    Color.BLACK);
        }

        dayEvents(d);

        labelBox(172f, 108f, 581f, 127f, "OBJETIVOS DEL DIA");
        for (int k = 0; k < 7; k++) {
            float y = 145f + 28.05f * k;
            text((k + 1) + ".", 173f, y + 13f, 11f, false, Paint.Align.LEFT, Color.BLACK);
            hline(192f, 581f, y + 17.5f);
        }
        labelBox(172f, 345f, 581f, 364f, "NOTAS RAPIDAS");
        for (float y = 382f; y <= 800f; y += 28.05f) {
            hline(172f, 581f, y);
        }
    }

    // ------------------------------------------------------------------ citas de Outlook

    private static String hm(LocalDateTime t) {
        return String.format(ES, "%02d:%02d", t.getHour(), t.getMinute());
    }

    private void clipText(String t, float x, float y, float size, float x0, float y0, float x1,
                          float y1) {
        c.save();
        c.clipRect(x0, y0, x1, y1);
        text(t, x, y, size, false, Paint.Align.LEFT, Color.BLACK);
        c.restore();
    }

    /** Citas del dia sobre la columna SCHEDULE OUTLOOK (07:00 a 19:00). */
    private void dayEvents(LocalDate d) {
        if (outlook == null || !showEvents) {
            return;
        }
        List<OEvent> all = outlook.forDay(d);
        StringBuilder allDay = new StringBuilder();
        List<OEvent> timed = new ArrayList<>();
        for (OEvent e : all) {
            if (e.allDay) {
                if (allDay.length() > 0) {
                    allDay.append(" \u00b7 ");
                }
                allDay.append(e.subject);
            } else {
                timed.add(e);
            }
        }
        if (allDay.length() > 0) {
            clipText(allDay.toString(), 16f, 140f, 7f, 14f, 128f, 156f, 144f);
        }
        LocalDateTime dayStart = d.atStartOfDay();
        int n = timed.size();
        int[] sm = new int[n];
        int[] em = new int[n];
        int[] lane = new int[n];
        int[] lanes = new int[n];
        for (int i = 0; i < n; i++) {
            OEvent e = timed.get(i);
            long a = java.time.Duration.between(dayStart, e.start).toMinutes();
            long b = java.time.Duration.between(dayStart, e.end).toMinutes();
            sm[i] = (int) Math.max(7 * 60, Math.min(19 * 60, a));
            em[i] = (int) Math.max(7 * 60, Math.min(19 * 60, Math.max(b, a + 15)));
        }
        // carriles para citas que se solapan
        int i0 = 0;
        while (i0 < n) {
            int clusterEnd = em[i0];
            int i1 = i0 + 1;
            while (i1 < n && sm[i1] < clusterEnd) {
                clusterEnd = Math.max(clusterEnd, em[i1]);
                i1++;
            }
            int[] laneEnd = new int[Math.max(1, i1 - i0)];
            int used = 0;
            for (int i = i0; i < i1; i++) {
                int l = 0;
                while (l < used && laneEnd[l] > sm[i]) {
                    l++;
                }
                if (l == used) {
                    used++;
                }
                laneEnd[l] = em[i];
                lane[i] = l;
            }
            for (int i = i0; i < i1; i++) {
                lanes[i] = used;
            }
            i0 = i1;
        }
        for (int i = 0; i < n; i++) {
            if (em[i] <= sm[i]) {
                continue; // fuera del horario 07-19
            }
            OEvent e = timed.get(i);
            float y0 = 145f + 56.1f * (sm[i] - 420) / 60f;
            float y1 = Math.max(y0 + 13f, 145f + 56.1f * (em[i] - 420) / 60f);
            float lw = (156f - 40f) / lanes[i];
            float x0 = 40f + lane[i] * lw;
            float x1 = x0 + lw - 1f;
            // solo blanco y negro (el gris relleno estropea el refresco de esta pantalla)
            c.drawRect(x0, y0, x1, y1, box);
            c.drawRect(x0, y0, x0 + 2.5f, y1, fillP);
            float ty = y0 + 8.5f;
            clipText(e.subject, x0 + 4f, ty, 7f, x0 + 3f, y0, x1, y1);
            if (y1 - y0 >= 24f) {
                clipText(hm(e.start) + "-" + hm(e.end), x0 + 4f, ty + 8f, 6f, x0 + 3f, y0, x1, y1);
            }
            if (y1 - y0 >= 33f && e.location != null && !e.location.isEmpty()) {
                clipText(e.location, x0 + 4f, ty + 16f, 6f, x0 + 3f, y0, x1, y1);
            }
        }
    }

    /** Citas de lunes a viernes en AGENDA RESUMIDA OUTLOOK: una por linea. */
    private void weekEvents(LocalDate mon, float tx0, float colW) {
        if (outlook == null || !showEvents) {
            return;
        }
        for (int k = 0; k < 5; k++) {
            List<OEvent> list = outlook.forDay(mon.plusDays(k));
            float x0 = tx0 + colW * k;
            for (int r = 0; r < list.size() && r < 10; r++) {
                float y = 387f + 25.8f * r;
                String t;
                if (r == 9 && list.size() > 10) {
                    t = "+" + (list.size() - 9) + " m\u00e1s";
                } else {
                    OEvent e = list.get(r);
                    t = (e.allDay ? "\u2022 " : hm(e.start) + " ") + e.subject;
                }
                clipText(t, x0 + 6f, y, 7f, x0 + 5f, y - 10f, x0 + colW - 4f, y + 3f);
            }
        }
    }

    // ------------------------------------------------------------------ notas

    private void notes(PageRef ref) {
        LocalDate d = ref.date;
        title((DIA[d.getDayOfWeek().getValue() - 1] + " " + d.getDayOfMonth() + " "
                + MES[d.getMonthValue() - 1] + " " + d.getYear()).toUpperCase(ES)
                + " - NOTAS " + ref.n);
        labelBox(14f, 108f, 581f, 126f, "NOTAS");
        for (float y = 175f; y <= 800f; y += 28.3f) {
            hline(14f, 581f, y);
        }
    }

    // ------------------------------------------------------------------ to do

    private void todo(PageRef ref, long checks, Task[] tasks) {
        title("TO DO MASTER - " + ref.n);
        for (int k = 0; k < TODO_ROWS; k++) {
            float top = 106f + 30.855f * k;
            c.drawRect(14f, top, 24f, top + 10f, box);
            hline(31f, 581f, top + 12f);
            Task t = tasks != null && k < tasks.length ? tasks[k] : null;
            if (t != null) {
                drawTask(t, 31f, top + 12f);
                taskSpot(6f, top - 6f, 40f, top + 17f, t.id);
                PageRef origin = PageRef.fromKey(t.originKey);
                if (origin != null) {
                    link(40f, top - 10f, 581f, top + 14f, origin);
                }
            } else {
                if ((checks & (1L << k)) != 0L) {
                    c.drawLine(15.5f, top + 5.5f, 19f, top + 9f, chev);
                    c.drawLine(19f, top + 9f, 26f, top - 3f, chev);
                }
                toggleSpot(6f, top - 6f, 40f, top + 17f, k);
            }
        }
    }

    /** Dibuja la escritura de una tarea en una fila: apoyada en la linea y reducida si no cabe. */
    private void drawTask(Task t, float x0, float baseline) {
        float sc = Math.min(1.25f, Math.min(544f / t.w, 34f / t.h));
        float y0 = baseline - t.h * sc;
        float wf = Math.max(0.75f, sc);
        for (Stroke st : t.strokes) {
            if (st.count == 0) {
                continue;
            }
            float[] a = st.pts;
            if (a[2] < 0f) {
                continue;
            }
            int segs = Math.max(1, st.count - 1);
            for (int i = 0; i < segs; i++) {
                int j = Math.min(i + 1, st.count - 1);
                taskPen.setStrokeWidth(StrokeRenderer.widthFor(a[j * 3 + 2]) / s * wf);
                c.drawLine(x0 + a[i * 3] * sc, y0 + a[i * 3 + 1] * sc,
                        x0 + a[j * 3] * sc, y0 + a[j * 3 + 1] * sc, taskPen);
            }
        }
    }
}
