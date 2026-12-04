package io.github.vwunofficial.agenda;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Identifica una hoja de la agenda: ano, mes, semana, dia, notas del dia o To Do. */
final class PageRef {
    enum Kind { YEAR, MONTH, WEEK, DAY, NOTES, TODO, DONE }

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

    static PageRef done(int n) {
        return new PageRef(Kind.DONE, null, Math.max(1, n));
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
            case DONE:
                return "done_" + n;
            default:
                return "todo_" + n;
        }
    }

    /** La hoja del ano es solo un indice: no admite escritura. */
    boolean inkable() {
        return kind != Kind.YEAR && kind != Kind.DONE;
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
            } else if (k.startsWith("done_")) {
                return done(Integer.parseInt(k.substring(5)));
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
            case DONE:
                return n > 1 ? done(n - 1) : null;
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
            case DONE:
                return done(n + 1);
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
    final int move;       // 0 = no; -1 / +1 = subir / bajar un puesto; DRAG = fila arrastrable
    static final int DRAG = 99;

    Hotspot(RectF rect, PageRef target, int toggle, long taskId) {
        this.rect = rect;
        this.target = target;
        this.toggle = toggle;
        this.taskId = taskId;
        this.move = 0;
    }

    Hotspot(RectF rect, long taskId, int move) {
        this.rect = rect;
        this.target = null;
        this.toggle = -1;
        this.taskId = taskId;
        this.move = move;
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
    /** Altura de una hora en la agenda del dia (dos lineas de escribir). */
    static final float DAY_HOUR = 61.71f;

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


    /** Lo que sube todo el cuerpo de la hoja al pasar la cabecera a una sola linea. */
    static final float HS = 26f;
    /** Linea base de la cabecera (titulo y navegacion), en coordenadas del cuerpo. */
    private static final float HDR = HS + 36f;

    private Canvas c;
    private float s;
    private float ox;
    private float pw = StrokeRenderer.PAGE_W;
    private float titleEnd = 200f;

    private float rx() {
        return pw - 14f;
    }

    private float tw(String t, float size, boolean bold) {
        text.setTextSize(size);
        text.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return text.measureText(t);
    }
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
    /** Estilos de las hojas de dia y semana (ano, mes y To Do no cambian). */
    static final String[] STYLE_NAMES = {"Cl\u00e1sica", "Horario", "L\u00edneas libres", "Prioridades",
            "Tareas"};
    private int style;

    void setStyle(int st) {
        style = st >= 0 && st < STYLE_NAMES.length ? st : 0;
    }

    /** El estilo "Tareas" lista en dia y semana las tareas pendientes del To Do Master. */
    static boolean styleUsesTasks(int st) {
        return st == 4;
    }

    /** True si la escritura (unidades de pagina reales) cae dentro de la lista de tareas del estilo Tareas. */
    static boolean inTaskList(PageRef.Kind kind, float minX, float minY, float maxX, float maxY) {
        if (kind == PageRef.Kind.DAY) {
            return minX >= 165f && minY >= 100f && maxY <= 490f;
        }
        if (kind == PageRef.Kind.WEEK) {
            return minX >= 6f && maxX <= 262f && minY >= 100f && maxY <= 860f;
        }
        return false;
    }

    int style() {
        return style;
    }

    List<Hotspot> draw(Canvas canvas, int w, int h, PageRef ref, LocalDate ctx, int lastTodo,
                       Set<LocalDate> inkDays, long checks, Task[] tasks) {
        c = canvas;
        hs = new ArrayList<>();
        pw = StrokeRenderer.pageW(w, h);
        s = Math.min(w / pw, h / StrokeRenderer.PAGE_H);
        ox = Math.round((w - pw * s) / 2f);
        boxPx = Math.max(1, Math.round(1f * s));
        rulePx = Math.max(2, Math.round(1.4f * s));
        thinPx = Math.max(1, Math.round(0.8f * s));
        c.drawColor(Color.WHITE);
        c.save();
        c.translate(ox, -HS * s);
        c.scale(s, s);
        switch (ref.kind) {
            case YEAR:
                year(ref, inkDays);
                break;
            case MONTH:
                month(ref, inkDays);
                break;
            case WEEK:
                switch (style) {
                    case 1:
                        weekHorario(ref);
                        break;
                    case 2:
                        weekLibre(ref);
                        break;
                    case 3:
                        weekPrioridades(ref, checks);
                        break;
                    case 4:
                        weekTareas(ref, tasks);
                        break;
                    default:
                        week(ref);
                        break;
                }
                break;
            case DAY:
                switch (style) {
                    case 1:
                        dayHorario(ref);
                        break;
                    case 2:
                        dayLibre(ref);
                        break;
                    case 3:
                        dayPrioridades(ref, checks);
                        break;
                    case 4:
                        dayTareas(ref, tasks);
                        break;
                    default:
                        day(ref);
                        break;
                }
                break;
            case NOTES:
                notes(ref);
                break;
            case DONE:
                done(ref, tasks);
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


    // ---- Lineas y recuadros alineados a pixeles enteros (nitidez en la pantalla E Ink) ----
    private int boxPx = 2;
    private int rulePx = 3;
    private int thinPx = 2;

    private int pxOf(Paint p) {
        if (p == box) {
            return boxPx;
        }
        if (p == rule) {
            return rulePx;
        }
        if (p == thin) {
            return thinPx;
        }
        return 0;
    }

    /** Coordenada x de pagina ajustada al pixel (centro del pixel si el grosor es impar). */
    private float snapX(float u, int wpx) {
        float half = (wpx % 2 != 0) ? 0.5f : 0f;
        return (Math.round(ox + u * s - half) + half - ox) / s;
    }

    private float snapY(float u, int wpx) {
        float half = (wpx % 2 != 0) ? 0.5f : 0f;
        return (Math.round((u - HS) * s - half) + half) / s + HS;
    }

    private void ln(float x0, float y0, float x1, float y1, Paint p) {
        int wpx = pxOf(p);
        if (wpx > 0 && (x0 == x1 || y0 == y1)) {
            float w = p.getStrokeWidth();
            p.setStrokeWidth(wpx / s);
            c.drawLine(snapX(x0, wpx), snapY(y0, wpx), snapX(x1, wpx), snapY(y1, wpx), p);
            p.setStrokeWidth(w);
        } else {
            c.drawLine(x0, y0, x1, y1, p);
        }
    }

    private void rc(float x0, float y0, float x1, float y1, Paint p) {
        int wpx = pxOf(p);
        if (wpx > 0) {
            float w = p.getStrokeWidth();
            p.setStrokeWidth(wpx / s);
            c.drawRect(snapX(x0, wpx), snapY(y0, wpx), snapX(x1, wpx), snapY(y1, wpx), p);
            p.setStrokeWidth(w);
        } else {
            c.drawRect(snapX(x0, 0), snapY(y0, 0), snapX(x1, 0), snapY(y1, 0), p);
        }
    }

    private void link(float x0, float y0, float x1, float y1, PageRef target) {
        hs.add(new Hotspot(new RectF(ox + x0 * s, (y0 - HS) * s, ox + x1 * s, (y1 - HS) * s), target, -1,
                -1L));
    }

    private void toggleSpot(float x0, float y0, float x1, float y1, int index) {
        hs.add(new Hotspot(new RectF(ox + x0 * s, (y0 - HS) * s, ox + x1 * s, (y1 - HS) * s), null, index, -1L));
    }

    private void moveSpot(float x0, float y0, float x1, float y1, long taskId, int dir) {
        hs.add(new Hotspot(new RectF(ox + x0 * s, (y0 - HS) * s, ox + x1 * s, (y1 - HS) * s), taskId, dir));
    }

    private void taskSpot(float x0, float y0, float x1, float y1, long taskId) {
        hs.add(new Hotspot(new RectF(ox + x0 * s, (y0 - HS) * s, ox + x1 * s, (y1 - HS) * s), null, -1, taskId));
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
        text(t, 14f, HDR, 16f, true, Paint.Align.LEFT, Color.BLACK);
        titleEnd = 14f + text.measureText(t);
    }

    private void hline(float x0, float x1, float y) {
        ln(x0, y, x1, y, thin);
    }

    private void labelBox(float x0, float y0, float x1, float y1, String label) {
        rc(x0, y0, x1, y1, box);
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
        float a = pw - 118f;
        float b = pw - 82f;
        chevron(a, HS + 29f, -1);
        chevron(b, HS + 29f, 1);
        link(a - 18f, HS + 8f, a + 18f, HS + 52f, ref.shifted(-1));
        link(b - 18f, HS + 8f, b + 18f, HS + 52f, ref.shifted(1));
    }

    /** "Ano | Mes | Semana ... ToDo" en la misma linea que el titulo, y la linea de cabecera. */
    private void navBar(PageRef ref, LocalDate ctx, int lastTodo) {
        float nx = ref.kind == PageRef.Kind.DAY ? 232f : titleEnd + 26f;
        float fs = 16f;
        float y = HDR;
        float g = 11f;
        float wA = tw("Año", fs, false);
        float wB = tw("|", fs, false);
        float wM = tw("Mes", fs, false);
        float wS = tw("Semana", fs, false);
        float wT = tw("ToDo", fs, false);
        float xA = nx;
        float xB1 = xA + wA + g;
        float xM = xB1 + wB + g;
        float xB2 = xM + wM + g;
        float xS = xB2 + wB + g;
        float rxx = rx();
        text("Año", xA, y, fs, false, Paint.Align.LEFT, Color.BLACK);
        text("|", xB1, y, fs, false, Paint.Align.LEFT, Color.BLACK);
        text("Mes", xM, y, fs, false, Paint.Align.LEFT, Color.BLACK);
        text("|", xB2, y, fs, false, Paint.Align.LEFT, Color.BLACK);
        text("Semana", xS, y, fs, false, Paint.Align.LEFT, Color.BLACK);
        text("ToDo", rxx, y, fs, false, Paint.Align.RIGHT, Color.BLACK);
        float uy = y + 5f;
        switch (ref.kind) {
            case YEAR:
                ln(xA, uy, xA + wA, uy, rule);
                break;
            case MONTH:
                ln(xM, uy, xM + wM, uy, rule);
                break;
            case WEEK:
                ln(xS, uy, xS + wS, uy, rule);
                break;
            case TODO:
            case DONE:
                ln(rxx - wT, uy, rxx, uy, rule);
                break;
            default:
                break;
        }
        if (ref.kind == PageRef.Kind.TODO) {
            // boton "Completadas": abre la lista de tareas hechas
            float wC = tw("Completadas", fs, false);
            float bx1 = rxx - wT - 30f;
            float bx0 = bx1 - wC - 20f;
            rc(bx0, HS + 14f, bx1, HS + 46f, box);
            text("Completadas", bx0 + 10f, y, fs, false, Paint.Align.LEFT, Color.BLACK);
            link(bx0 - 4f, HS + 8f, bx1 + 4f, HS + 52f, PageRef.done(1));
        }
        ln(14f, HS + 58f, rxx, HS + 58f, rule);
        link(xA - 8f, HS + 8f, xA + wA + 8f, HS + 62f, PageRef.year(ctx.getYear()));
        link(xM - 8f, HS + 8f, xM + wM + 8f, HS + 62f, PageRef.month(ctx));
        link(xS - 8f, HS + 8f, xS + wS + 8f, HS + 62f, PageRef.week(ctx));
        link(rxx - wT - 10f, HS + 8f, rxx + 6f, HS + 62f, PageRef.todo(lastTodo));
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
        float bw = (rx() - 14f - 16f) / 3f;
        float fx = bw / 184f;
        for (int m = 1; m <= 12; m++) {
            int col = (m - 1) % 3;
            int row = (m - 1) / 3;
            float left = 14f + (bw + 8f) * col;
            float bx = left + 5f;
            float by = 96f + 180f * row;
            rc(left, by, left + bw, by + 175f, box);
            text(MES[m - 1].toUpperCase(ES), bx + 87f * fx, by + 17f, 12f, true,
                    Paint.Align.CENTER, Color.BLACK);
            link(bx, by + 2f, bx + 174f * fx, by + 21f, PageRef.month(LocalDate.of(year, m, 1)));
            text("SEM.", bx + 12f * fx, by + 36f, 8f, true, Paint.Align.CENTER, Color.BLACK);
            for (int k = 0; k < 7; k++) {
                text(LMX[k], bx + (36.5f + 21f * k) * fx, by + 36f, 10.5f, true,
                        Paint.Align.CENTER, Color.BLACK);
            }
            YearMonth ym = YearMonth.of(year, m);
            LocalDate first = ym.atDay(1);
            int off = first.getDayOfWeek().getValue() - 1;
            int len = ym.lengthOfMonth();
            int rows = (off + len + 6) / 7;
            for (int r = 0; r < rows; r++) {
                float ty = by + 44f + 21f * r;
                LocalDate rowMon = first.minusDays(off).plusDays(7L * r);
                text(String.valueOf(isoWeek(rowMon)), bx + 12f * fx, ty + 12f, 11.5f, false,
                        Paint.Align.CENTER, Color.BLACK);
                link(bx + 2f * fx, ty - 3f, bx + 23f * fx, ty + 17f, PageRef.week(rowMon));
            }
            for (int day = 1; day <= len; day++) {
                int pos = off + day - 1;
                float cx = bx + (36.5f + 21f * (pos % 7)) * fx;
                float ty = by + 44f + 21f * (pos / 7);
                LocalDate date = first.plusDays(day - 1);
                text(String.valueOf(day), cx, ty + 12f, 12f, false, Paint.Align.CENTER,
                        Color.BLACK);
                if (ink != null && ink.contains(date)) {
                    rc(cx - 5f, ty + 14.5f, cx + 5f, ty + 16.5f, fillP);
                }
                if (date.equals(today)) {
                    rc(cx - 9.5f * fx, ty - 2f, cx + 9.5f * fx, ty + 18f, rule);
                }
                link(cx - 10f * fx, ty - 3f, cx + 10f * fx, ty + 17f, PageRef.day(date));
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
        float rxx = rx();
        float mid = (14f + rxx) / 2f;
        float gx0 = 62f;
        float gx1 = rxx;
        float gy0 = 128f;
        float gy1 = 420f;
        float cw = (gx1 - gx0) / 7f;
        float rh = (gy1 - gy0) / rows;
        for (int k = 0; k < 7; k++) {
            text(LMX[k], gx0 + cw * (k + 0.5f), 120f, 11f, true, Paint.Align.CENTER, Color.BLACK);
        }
        LocalDate today = LocalDate.now();
        LocalDate gridStart = first.minusDays(off);
        for (int r = 0; r < rows; r++) {
            float y0 = gy0 + r * rh;
            LocalDate rowMon = gridStart.plusDays(7L * r);
            text(String.valueOf(isoWeek(rowMon)), 38f, y0 + rh / 2f + 3.5f, 9f, false,
                    Paint.Align.CENTER, Color.BLACK);
            link(14f, y0, 60f, y0 + rh, PageRef.week(rowMon));
            for (int k = 0; k < 7; k++) {
                float x0 = gx0 + k * cw;
                rc(x0, y0, x0 + cw, y0 + rh, box);
                int idx = r * 7 + k - off;
                if (idx < 0 || idx >= len) {
                    continue;
                }
                LocalDate day = first.plusDays(idx);
                text(String.valueOf(idx + 1), x0 + cw / 2f, y0 + rh / 2f + 5.5f, 16f, false,
                        Paint.Align.CENTER, Color.BLACK);
                if (ink != null && ink.contains(day)) {
                    rc(x0 + cw - 12f, y0 + rh - 11f, x0 + cw - 6f, y0 + rh - 5f, fillP);
                }
                if (day.equals(today)) {
                    rc(x0 + 2f, y0 + 2f, x0 + cw - 2f, y0 + rh - 2f, rule);
                }
                link(x0, y0, x0 + cw, y0 + rh, PageRef.day(day));
            }
        }
        labelBox(14f, 472f, rxx, 494f, "OBJETIVOS DEL MES");
        for (int k = 0; k < 5; k++) {
            hline(14f, rxx, 508f + 31.6f * k);
        }
        labelBox(14f, 668f, mid - 8f, 689f, "PROYECTOS CLAVE");
        labelBox(mid + 8f, 668f, rxx, 689f, "NOTAS DEL MES");
        for (int k = 0; k < 6; k++) {
            float y = 710f + 32.8f * k;
            hline(14f, mid - 8f, y);
            hline(mid + 8f, rxx, y);
        }
    }

    // ------------------------------------------------------------------ semana

    private void weekHeader(PageRef ref) {
        LocalDate mon = ref.date;
        LocalDate sun = mon.plusDays(6);
        title("S" + isoWeek(mon) + " - " + mon.getDayOfMonth() + " "
                + MES3[mon.getMonthValue() - 1] + " - " + sun.getDayOfMonth() + " "
                + MES3[sun.getMonthValue() - 1] + " " + mon.get(IsoFields.WEEK_BASED_YEAR));
        arrows(ref);
    }

    private void week(PageRef ref) {
        LocalDate mon = ref.date;
        weekHeader(ref);
        float rxx = rx();
        float mid = (14f + rxx) / 2f;
        labelBox(14f, 108f, rxx, 126f, "OBJETIVOS SEMANALES");
        for (int k = 0; k < 5; k++) {
            float y = 152f + 26.4f * k;
            text((k + 1) + ".", 14f, y + 4f, 11f, false, Paint.Align.LEFT, Color.BLACK);
            hline(34f, mid - 21.5f, y + 6f);
            text((k + 6) + ".", mid + 18.5f, y + 4f, 11f, false, Paint.Align.LEFT, Color.BLACK);
            hline(mid + 40.5f, rxx, y + 6f);
        }
        labelBox(14f, 290f, rxx, 308f, "AGENDA RESUMIDA OUTLOOK");
        float tx0 = 14f;
        float colW = (rxx - tx0) / 5f;
        float top = 324f;
        float line0 = top + 75f;
        float gap = 28.4f;
        int nLines = 11;
        float bottom = line0 + gap * (nLines - 1) + 19f;
        rc(tx0, top, rxx, bottom, box);
        for (int k = 0; k < 5; k++) {
            float x0 = tx0 + colW * k;
            if (k > 0) {
                ln(x0, top, x0, bottom, box);
            }
            LocalDate day = mon.plusDays(k);
            boolean now = isToday(day);
            if (now) {
                rc(x0, top, x0 + colW, top + 38f, fillP);
            }
            text(DIA[k] + " " + day.getDayOfMonth(), x0 + colW / 2f, top + 24f, 13f, now,
                    Paint.Align.CENTER, now ? Color.WHITE : Color.BLACK);
            link(x0, top, x0 + colW, top + 38f, PageRef.day(day));
            for (int r = 0; r < nLines; r++) {
                hline(x0 + 8f, x0 + colW - 8f, line0 + gap * r);
            }
        }
        float ky = bottom + 10f;
        labelBox(14f, ky, rxx, ky + 18f, "KPIs / SEGUIMIENTO");
        String[] kpi = {"Seguridad", "Produccion", "Calidad"};
        float kw = (rxx - 14f - 28f) / 3f;
        for (int k = 0; k < 3; k++) {
            float kx = 14f + k * (kw + 14f);
            text(kpi[k], kx, ky + 35f, 12f, false, Paint.Align.LEFT, Color.BLACK);
            for (int r = 0; r < 5; r++) {
                hline(kx, kx + kw, ky + 56f + 22f * r);
            }
        }
    }

    // ------------------------------------------------------------------ dia

    private void dayHeader(LocalDate d) {
        chevron(19f, HS + 31f, -1);
        chevron(186f, HS + 31f, 1);
        link(4f, HS + 8f, 44f, HS + 54f, PageRef.day(d.minusDays(1)));
        link(166f, HS + 8f, 208f, HS + 54f, PageRef.day(d.plusDays(1)));
        text(String.valueOf(d.getDayOfMonth()), 76f, HS + 41f, 24f, false, Paint.Align.RIGHT,
                Color.BLACK);
        ln(81f, HS + 19f, 81f, HS + 43f, box);
        text(DIA[d.getDayOfWeek().getValue() - 1], 90f, HS + 31f, 13f, false, Paint.Align.LEFT,
                Color.BLACK);
        text(MES[d.getMonthValue() - 1] + " " + d.getYear(), 90f, HS + 42f, 10f, false,
                Paint.Align.LEFT, Color.BLACK);
    }

    private void day(PageRef ref) {
        LocalDate d = ref.date;
        float rxx = rx();
        dayHeader(d);

        labelBox(14f, 108f, 156f, 127f, "SCHEDULE OUTLOOK");
        // Rejilla comun de la hoja: cada media hora, tambien para las lineas de la derecha
        for (int i = 0; i < 12; i++) {
            ln(14f, gridY(2 * i), 156f, gridY(2 * i), box);
            hline(14f, 156f, gridY(2 * i + 1));
            text(String.format(ES, "%02d", 7 + i), 15f, gridY(2 * i) + 20f, 13f, false,
                    Paint.Align.LEFT, Color.BLACK);
        }

        ln(14f, gridY(24), 156f, gridY(24), box);

        markNow(d, 145f);

        labelBox(172f, 108f, rxx, 127f, "OBJETIVOS DEL DIA");
        for (int k = 0; k < 7; k++) {
            text((k + 1) + ".", 173f, gridY(k + 1) - 5f, 11f, false, Paint.Align.LEFT,
                    Color.BLACK);
            hline(192f, rxx, gridY(k + 1));
        }
        float ny = gridY(8);
        labelBox(172f, ny, rxx, ny + 19f, "NOTAS RAPIDAS");
        for (int j = 10; gridY(j) <= 886f; j++) {
            hline(172f, rxx, gridY(j));
        }
    }

    /** Linea j de la rejilla de la hoja de dia (cada media hora desde las 07:00). */
    private static float gridY(int j) {
        return 145f + DAY_HOUR / 2f * j;
    }

    // ------------------------------------------------------------------ estilos alternativos

    private static final float LINE = 30.855f;

    private static boolean isToday(LocalDate d) {
        return d.equals(LocalDate.now());
    }

    /** Marca de la franja de media hora actual (07:00 a 19:00) en la agenda de un dia de hoy. */
    private void markNow(LocalDate d, float y0) {
        if (!isToday(d)) {
            return;
        }
        LocalTime now = LocalTime.now();
        int slot = (now.getHour() * 60 + now.getMinute() - 7 * 60) / 30;
        if (slot < 0 || slot >= 24) {
            return;
        }
        float ys = y0 + DAY_HOUR / 2f * slot;
        rc(4f, ys + 1f, 12f, ys + DAY_HOUR / 2f - 1f, fillP);
    }

    /** Casilla de 18 x 18 apoyada en la linea de una fila; marcada si el bit esta activo. */
    private void checkRow(float top, long checks, int bit, float x1) {
        rc(14f, top - 6f, 32f, top + 12f, box);
        if ((checks & (1L << bit)) != 0L) {
            float w0 = chev.getStrokeWidth();
            chev.setStrokeWidth(2.8f);
            c.drawLine(17.5f, top + 3.5f, 22f, top + 8.5f, chev);
            c.drawLine(22f, top + 8.5f, 29.5f, top - 3.5f, chev);
            chev.setStrokeWidth(w0);
        }
        toggleSpot(2f, top - 12f, 46f, top + 20f, bit);
        hline(40f, x1, top + 12f);
    }

    /** Horario: las horas de 07 a 18 a todo el ancho, dos lineas por hora. */
    private void dayHorario(PageRef ref) {
        dayHeader(ref.date);
        float rxx = rx();
        labelBox(14f, 108f, rxx, 127f, "HORARIO");
        for (int i = 0; i < 12; i++) {
            float y0 = gridY(2 * i);
            ln(14f, y0, rxx, y0, box);
            hline(56f, rxx, gridY(2 * i + 1));
            ln(52f, y0, 52f, gridY(2 * i + 2), box);
            text(String.format(ES, "%02d", 7 + i), 15f, y0 + 20f, 13f, false, Paint.Align.LEFT,
                    Color.BLACK);
        }
        ln(14f, gridY(24), rxx, gridY(24), box);
        markNow(ref.date, 145f);
    }

    /** Semana en siete bandas (lunes a domingo), con tres lineas de escribir cada una. */
    private void weekHorario(PageRef ref) {
        weekHeader(ref);
        LocalDate mon = ref.date;
        float rxx = rx();
        float top = 108f;
        float band = 111f;
        for (int k = 0; k < 7; k++) {
            float y0 = top + band * k;
            LocalDate day = mon.plusDays(k);
            ln(14f, y0, rxx, y0, box);
            ln(104f, y0, 104f, y0 + band, box);
            boolean now = isToday(day);
            if (now) {
                rc(14f, y0, 104f, y0 + band, fillP);
            }
            int fg = now ? Color.WHITE : Color.BLACK;
            text(DIA[k].substring(0, 3).toUpperCase(ES), 59f, y0 + 40f, 14f, true,
                    Paint.Align.CENTER, fg);
            text(String.valueOf(day.getDayOfMonth()), 59f, y0 + 74f, 28f, false,
                    Paint.Align.CENTER, fg);
            link(14f, y0, 104f, y0 + band, PageRef.day(day));
            for (int r = 1; r <= 3; r++) {
                hline(112f, rxx, y0 + LINE * r + 8f);
            }
        }
        ln(14f, top + band * 7, rxx, top + band * 7, box);
    }

    /** Libre: la hoja del dia entera para escribir, con lineas. */
    private void dayLibre(PageRef ref) {
        dayHeader(ref.date);
        float rxx = rx();
        for (int j = 0; gridY(j) <= 886f; j++) {
            hline(14f, rxx, gridY(j));
        }
    }

    /** Semana en dos columnas: lunes a jueves a la izquierda; viernes a domingo y notas a la derecha. */
    private void weekLibre(PageRef ref) {
        weekHeader(ref);
        LocalDate mon = ref.date;
        float rxx = rx();
        float mid = (14f + rxx) / 2f;
        float top = 108f;
        float cell = 194.5f;
        for (int row = 0; row < 4; row++) {
            for (int col = 0; col < 2; col++) {
                int k = row + col * 4;
                float x0 = col == 0 ? 14f : mid + 6f;
                float x1 = col == 0 ? mid - 6f : rxx;
                float y0 = top + cell * row + 4f;
                float y1 = y0 + cell - 8f;
                rc(x0, y0, x1, y1, box);
                String name;
                if (k < 7) {
                    LocalDate day = mon.plusDays(k);
                    name = DIA[k] + " " + day.getDayOfMonth();
                    link(x0, y0, x1, y0 + 26f, PageRef.day(day));
                } else {
                    name = "Notas";
                }
                boolean now = k < 7 && isToday(mon.plusDays(k));
                if (now) {
                    rc(x0, y0, x1, y0 + 26f, fillP);
                }
                text(name, x0 + 8f, y0 + 18f, 13f, true, Paint.Align.LEFT,
                        now ? Color.WHITE : Color.BLACK);
                for (float y = y0 + 26f + LINE - 8f; y < y1 - 4f; y += LINE) {
                    hline(x0 + 6f, x1 - 6f, y);
                }
            }
        }
    }

    /** Prioridades: tres prioridades, tareas del dia con casillas, y notas. */
    private void dayPrioridades(PageRef ref, long checks) {
        dayHeader(ref.date);
        float rxx = rx();
        labelBox(14f, 108f, rxx, 127f, "PRIORIDADES");
        // las lineas de las filas caen en la misma rejilla que la hoja Clasica
        for (int k = 0; k < 3; k++) {
            checkRow(gridY(1 + k) - 12f, checks, k, rxx);
        }
        labelBox(14f, gridY(4), rxx, gridY(4) + 19f, "TAREAS DEL DIA");
        for (int k = 0; k < 7; k++) {
            checkRow(gridY(6 + k) - 12f, checks, 3 + k, rxx);
        }
        labelBox(14f, gridY(13), rxx, gridY(13) + 19f, "NOTAS");
        for (int j = 15; gridY(j) <= 886f; j++) {
            hline(14f, rxx, gridY(j));
        }
    }

    /** Semana: tres prioridades con casilla y siete bandas diarias de dos lineas. */
    private void weekPrioridades(PageRef ref, long checks) {
        weekHeader(ref);
        LocalDate mon = ref.date;
        float rxx = rx();
        labelBox(14f, 108f, rxx, 127f, "PRIORIDADES DE LA SEMANA");
        for (int k = 0; k < 3; k++) {
            checkRow(150f + 34f * k, checks, k, rxx);
        }
        float top = 250f;
        float band = 90f;
        for (int k = 0; k < 7; k++) {
            float y0 = top + band * k;
            LocalDate day = mon.plusDays(k);
            ln(14f, y0, rxx, y0, box);
            boolean now = isToday(day);
            if (now) {
                rc(14f, y0, 120f, y0 + 28f, fillP);
            }
            text(DIA[k].substring(0, 3).toUpperCase(ES) + " " + day.getDayOfMonth(), 20f,
                    y0 + 20f, 13f, true, Paint.Align.LEFT, now ? Color.WHITE : Color.BLACK);
            link(14f, y0, 120f, y0 + 28f, PageRef.day(day));
            hline(130f, rxx, y0 + 26f);
            hline(14f, rxx, y0 + 26f + LINE);
        }
        ln(14f, top + band * 7, rxx, top + band * 7, box);
    }

    // ------------------------------------------------------------------ estilo "Tareas"

    /** Tarea escrita directamente en la lista de esta misma hoja (estilo Tareas). */
    static boolean bornInList(Task t, PageRef ref) {
        return t.ox >= 0f && ref != null && ref.key().equals(t.originKey)
                && inTaskList(ref.kind, t.ox, t.oy, t.ox + t.w, t.oy + t.h);
    }

    /** Fila de una tarea pendiente apoyada en la linea j de la rejilla: casilla, escritura, fecha. */
    private void taskLine(PageRef here, Task t, float x0, float x1, int j, float dateW) {
        float y = gridY(j);
        hline(x0 + 24f, x1, y);
        rc(x0, y - 18f, x0 + 18f, y, box);
        if (t == null) {
            return;
        }
        boolean star = bornInList(t, here);
        drawTask(t, x0 + 28f, y - 3f, x1 - dateW - (x0 + 28f) - (star ? 16f : 0f), 30f);
        taskDate(t, x1 - 2f, y - 3f);
        if (star) {
            float cx = x1 - dateW - 6f;
            float cy = y - 13f;
            Path sp = new Path();
            for (int i = 0; i < 10; i++) {
                double ang = -Math.PI / 2 + i * Math.PI / 5;
                float rr = (i % 2 == 0) ? 6.5f : 2.7f;
                float px = cx + (float) Math.cos(ang) * rr;
                float py = cy + (float) Math.sin(ang) * rr;
                if (i == 0) {
                    sp.moveTo(px, py);
                } else {
                    sp.lineTo(px, py);
                }
            }
            fillP.setColor(0xFF000000);
            c.drawPath(sp, fillP);
        }
        taskSpot(x0 - 8f, y - 30f, x0 + 34f, y + 1f, t.id);
        PageRef origin = PageRef.fromKey(t.originKey);
        if (origin != null) {
            link(x0 + 36f, y - 30f, x1 - dateW, y, origin);
        }
    }

    /** Dia con las tareas pendientes del To Do Master (las mas antiguas primero). */
    private void dayTareas(PageRef ref, Task[] tasks) {
        LocalDate d = ref.date;
        float rxx = rx();
        dayHeader(d);
        labelBox(14f, 108f, 156f, 127f, "HORARIO");
        for (int i = 0; i < 12; i++) {
            ln(14f, gridY(2 * i), 156f, gridY(2 * i), box);
            hline(14f, 156f, gridY(2 * i + 1));
            text(String.format(ES, "%02d", 7 + i), 15f, gridY(2 * i) + 20f, 13f, false,
                    Paint.Align.LEFT, Color.BLACK);
        }
        ln(14f, gridY(24), 156f, gridY(24), box);
        markNow(d, 145f);

        int rows = 11;
        int n = tasks == null ? 0 : tasks.length;
        labelBox(172f, 108f, rxx, 127f, "TO DO MASTER - PENDIENTES");
        if (n > rows) {
            text("+ " + (n - rows) + " m\u00e1s  >", rxx - 8f, 108f + 13f, 10f, false,
                    Paint.Align.RIGHT, Color.BLACK);
            link(rxx - 90f, 108f, rxx, 127f, PageRef.todo(1));
        }
        for (int r = 0; r < rows; r++) {
            taskLine(ref, r < n ? tasks[r] : null, 173f, rxx, 1 + r, 56f);
        }
        labelBox(172f, gridY(12), rxx, gridY(12) + 19f, "NOTAS RAPIDAS");
        for (int j = 14; gridY(j) <= 886f; j++) {
            hline(172f, rxx, gridY(j));
        }
    }

    /** Semana: a la izquierda las tareas pendientes, a la derecha los siete dias y notas. */
    private void weekTareas(PageRef ref, Task[] tasks) {
        weekHeader(ref);
        LocalDate mon = ref.date;
        float rxx = rx();
        float lx1 = 252f;
        float rx0 = 266f;
        int n = tasks == null ? 0 : tasks.length;
        int rows = 23;
        labelBox(14f, 108f, lx1, 127f, "TO DO MASTER");
        text(n > rows ? "+ " + (n - rows) + " m\u00e1s  >" : n + " pendientes", lx1 - 8f, 108f + 13f,
                10f, false, Paint.Align.RIGHT, Color.BLACK);
        if (n > rows) {
            link(lx1 - 90f, 108f, lx1, 127f, PageRef.todo(1));
        }
        for (int r = 0; r < rows; r++) {
            taskLine(ref, r < n ? tasks[r] : null, 14f, lx1, 1 + r, 54f);
        }
        labelBox(rx0, 108f, rxx, 127f, "AGENDA DE LA SEMANA");
        for (int k = 0; k < 8; k++) {
            float y0 = gridY(3 * k);
            ln(rx0, y0, rxx, y0, box);
            float y1 = gridY(3 * k + 3);
            if (k < 7) {
                LocalDate day = mon.plusDays(k);
                boolean now = isToday(day);
                if (now) {
                    rc(rx0, y0, rx0 + 56f, y1, fillP);
                }
                int fg = now ? Color.WHITE : Color.BLACK;
                text(DIA[k].substring(0, 3).toUpperCase(ES), rx0 + 28f, y0 + 30f, 11.5f, true,
                        Paint.Align.CENTER, fg);
                text(String.valueOf(day.getDayOfMonth()), rx0 + 28f, y0 + 68f, 24f, false,
                        Paint.Align.CENTER, fg);
                link(rx0, y0, rx0 + 56f, y1, PageRef.day(day));
            } else {
                text("NOTAS", rx0 + 28f, y0 + 30f, 11.5f, true, Paint.Align.CENTER, Color.BLACK);
            }
            ln(rx0 + 56f, y0, rx0 + 56f, y1, box);
            hline(rx0 + 64f, rxx, gridY(3 * k + 1));
            hline(rx0 + 64f, rxx, gridY(3 * k + 2));
        }
        ln(rx0, gridY(24), rxx, gridY(24), box);
    }

    // ------------------------------------------------------------------ notas

    private void notes(PageRef ref) {
        LocalDate d = ref.date;
        title((DIA[d.getDayOfWeek().getValue() - 1] + " " + d.getDayOfMonth() + " "
                + MES[d.getMonthValue() - 1] + " " + d.getYear()).toUpperCase(ES)
                + " - NOTAS " + ref.n);
        labelBox(14f, 108f, rx(), 126f, "NOTAS");
        for (int j = 1; gridY(j) <= 886f; j++) {
            hline(14f, rx(), gridY(j));
        }
    }

    // ------------------------------------------------------------------ to do

    private void todo(PageRef ref, long checks, Task[] tasks) {
        title("TO DO MASTER - " + ref.n);
        for (int k = 0; k < TODO_ROWS; k++) {
            float top = 106f + TodoLayout.ROW_H * k;
            // casilla grande (18 x 18) apoyada en la linea; zona tactil de 44 x 32
            rc(14f, top - 6f, 32f, top + 12f, box);
            ln(40f, top + 12f, rx(), top + 12f, thin);
            Task t = tasks != null && k < tasks.length ? tasks[k] : null;
            if (t != null) {
                float ax = rx() - DATE_W - 34f; // flechas para ordenar a mano
                drawTask(t, 40f, top + 12f, ax - 44f - 4f);
                taskDate(t, top + 10f);
                taskSpot(2f, top - 12f, 46f, top + 20f, t.id);
                Path up = new Path();
                up.moveTo(ax + 8f, top + 1f);
                up.lineTo(ax + 15f, top + 11f);
                up.lineTo(ax + 1f, top + 11f);
                Path dn = new Path();
                dn.moveTo(ax + 1f, top + 13f);
                dn.lineTo(ax + 15f, top + 13f);
                dn.lineTo(ax + 8f, top + 23f);
                fillP.setColor(0xFF000000);
                c.drawPath(up, fillP);
                c.drawPath(dn, fillP);
                moveSpot(ax - 4f, top - 8f, ax + 20f, top + 12f, t.id, -1);
                moveSpot(ax - 4f, top + 12f, ax + 20f, top + 28f, t.id, 1);
                PageRef origin = PageRef.fromKey(t.originKey);
                if (origin != null) {
                    link(48f, top - 10f, ax - 4f, top + 14f, origin);
                }
                moveSpot(2f, top - 12f, rx(), top + 20f, t.id, Hotspot.DRAG); // al final: menos prioridad
            } else {
                if ((checks & (1L << k)) != 0L) {
                    c.drawLine(17f, top + 3f, 22f, top + 9f, chev);
                    c.drawLine(22f, top + 9f, 30f, top - 4f, chev);
                }
                toggleSpot(2f, top - 12f, 46f, top + 20f, k);
            }
        }
    }

    /** Lista de tareas completadas: casilla marcada + escritura. Tocar la casilla la reabre. */
    private void done(PageRef ref, Task[] tasks) {
        title("COMPLETADAS - " + ref.n);
        boolean any = false;
        for (int k = 0; k < TODO_ROWS; k++) {
            Task t = tasks != null && k < tasks.length ? tasks[k] : null;
            if (t == null) {
                continue;
            }
            any = true;
            float top = 106f + TodoLayout.ROW_H * k;
            rc(14f, top - 6f, 32f, top + 12f, box);
            // check dentro de la casilla
            float w0 = chev.getStrokeWidth();
            chev.setStrokeWidth(2.8f);
            c.drawLine(17.5f, top + 3.5f, 22f, top + 8.5f, chev);
            c.drawLine(22f, top + 8.5f, 29.5f, top - 3.5f, chev);
            chev.setStrokeWidth(w0);
            ln(40f, top + 12f, rx(), top + 12f, thin);
            drawTask(t, 40f, top + 12f, rx() - 44f - DATE_W);
            taskDate(t, top + 10f);
            taskSpot(2f, top - 12f, 46f, top + 20f, t.id);
            PageRef origin = PageRef.fromKey(t.originKey);
            if (origin != null) {
                link(48f, top - 10f, rx() - DATE_W, top + 14f, origin);
            }
        }
        if (!any) {
            text("No hay tareas completadas", 40f, 106f + 12f, 14f, false, Paint.Align.LEFT, GRAY);
        }
    }

    private static final float DATE_W = 56f;

    /** Fecha de creacion de la tarea, a la derecha de la fila (dd/MM/yy). */
    private void taskDate(Task t, float baseline) {
        taskDate(t, rx() - 2f, baseline);
    }

    private void taskDate(Task t, float xRight, float baseline) {
        if (t.created <= 0L) {
            return;
        }
        java.time.LocalDate d = java.time.Instant.ofEpochMilli(t.created)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate();
        String str = String.format(java.util.Locale.ROOT, "%02d/%02d/%02d",
                d.getDayOfMonth(), d.getMonthValue(), d.getYear() % 100);
        text(str, xRight, baseline, 11f, false, Paint.Align.RIGHT, GRAY);
    }

    /** Dibuja la escritura de una tarea en una fila: apoyada en la linea y reducida si no cabe. */
    private void drawTask(Task t, float x0, float baseline, float maxW) {
        drawTask(t, x0, baseline, maxW, 37f);
    }

    private void drawTask(Task t, float x0, float baseline, float maxW, float maxH) {
        float sc = Math.min(1.25f, Math.min(maxW / t.w, maxH / t.h));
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
                ln(x0 + a[i * 3] * sc, y0 + a[i * 3 + 1] * sc,
                        x0 + a[j * 3] * sc, y0 + a[j * 3 + 1] * sc, taskPen);
            }
        }
    }
}
