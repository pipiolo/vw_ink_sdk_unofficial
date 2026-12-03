package io.github.vwunofficial.agenda;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Boton de icono dibujado con trazos simples (sin imagenes externas). */
final class IconButton extends View {
    static final int MENU = 0, TODAY = 1, PREV = 2, NEXT = 3, UNDO = 4, LASSO = 5,
            TASK_UNDO = 6, REFRESH = 7, SETTINGS = 8, TRASH = 9, TASK = 10, CHECK = 11,
            CROSS = 12, PEN = 13, HIGHLIGHT = 14, THICK = 15,
            S_AUTO = 16, S_MODE = 17, S_SIDE = 18, S_ERASER = 19, S_SKIP = 20, S_TEMPL = 21;

    private final int kind;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();
    private boolean active;
    private boolean badge;
    private int level;
    private int thick;
    private boolean thickHl;
    private String caption;
    private final Paint textP = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;

    IconButton(Context c, int kind) {
        super(c);
        this.kind = kind;
        float d = c.getResources().getDisplayMetrics().density;
        density = d;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2f * d);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        textP.setTextAlign(Paint.Align.CENTER);
        textP.setTextSize(10.5f * d);
        setClickable(true);
    }

    /** Texto pequeno bajo el icono (estado de un ajuste). */
    void setCaption(String s) {
        if (s == null ? caption != null : !s.equals(caption)) {
            caption = s;
            invalidate();
        }
    }

    void setActive(boolean a) {
        if (active != a) {
            active = a;
            invalidate();
        }
    }

    /** Icono de un espesor concreto (0..4, de fino a grueso) para el selector. */
    void setThick(int idx, boolean highlight) {
        thick = idx;
        thickHl = highlight;
        invalidate();
    }

    /** Espesor mostrado bajo el icono (0 normal, 1 grueso, 2 fino) en boli y resaltador. */
    void setLevel(int l) {
        if (level != l) {
            level = l;
            invalidate();
        }
    }

    /** Pequeno "+" en la esquina (hoja nueva). */
    void setBadge(boolean b) {
        if (badge != b) {
            badge = b;
            invalidate();
        }
    }

    @Override
    public void setEnabled(boolean e) {
        if (isEnabled() != e) {
            super.setEnabled(e);
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        float capH = caption != null ? 16f * density : 0f;
        float ah = h - capH;
        float cx = w / 2f;
        float cy = ah / 2f;
        float r = Math.min(w, ah) * (kind == PEN || kind == HIGHLIGHT ? 0.29f : 0.32f);
        int ink = active ? Color.WHITE : (isEnabled() ? Color.BLACK : Color.rgb(170, 170, 170));
        if (active) {
            fill.setColor(Color.BLACK);
            if (caption != null) {
                c.drawRect(0f, 0f, w, h, fill);
            } else {
                float bot = (kind == PEN || kind == HIGHLIGHT) ? cy + r * 1.35f + 6f * density : cy + r * 1.4f;
                c.drawRect(cx - r * 1.4f, cy - r * 1.4f, cx + r * 1.4f, bot, fill);
            }
        }
        line.setColor(ink);
        fill.setColor(kind == THICK && thickHl && !active ? Color.rgb(140, 140, 140) : ink);
        line.setPathEffect(null);
        line.setStrokeCap(Paint.Cap.ROUND);
        Icons.draw(c, kind, cx, cy, r, density, line, fill, path, oval,
                kind == PEN || kind == HIGHLIGHT ? level : -1, thick, thickHl, active);
        fill.setColor(ink);
        if (kind == PEN || kind == HIGHLIGHT) {
            float[] widths = kind == PEN ? new float[] {1.5f, 2.5f, 4f, 6f, 8f}
                    : new float[] {3f, 5f, 8f, 11f, 14f};
            float sw0 = line.getStrokeWidth();
            line.setStrokeWidth(widths[Math.max(0, Math.min(4, level))] * density);
            line.setStrokeCap(Paint.Cap.BUTT);
            c.drawLine(cx - r, cy + r * 1.35f, cx + r, cy + r * 1.35f, line);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeWidth(sw0);
        }
        if (caption != null) {
            textP.setColor(ink);
            c.drawText(caption, cx, h - 4f * density, textP);
        }
        if (badge) {
            float bx = cx + r * 1.2f;
            float by = cy - r * 1.1f;
            float s = r * 0.35f;
            c.drawLine(bx - s, by, bx + s, by, line);
            c.drawLine(bx, by - s, bx, by + s, line);
        }
    }
}
