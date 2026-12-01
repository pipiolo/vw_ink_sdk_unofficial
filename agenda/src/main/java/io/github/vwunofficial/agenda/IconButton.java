package io.github.vwunofficial.agenda;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Boton de icono dibujado con trazos simples (sin imagenes externas). */
final class IconButton extends View {
    static final int MENU = 0, TODAY = 1, PREV = 2, NEXT = 3, UNDO = 4, LASSO = 5,
            TASK_UNDO = 6, REFRESH = 7, SETTINGS = 8, TRASH = 9, TASK = 10, CHECK = 11,
            CROSS = 12, PEN = 13, HIGHLIGHT = 14, THICK = 15;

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
    private final float density;

    IconButton(Context c, int kind) {
        super(c);
        this.kind = kind;
        float d = c.getResources().getDisplayMetrics().density;
        density = d;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(3f * d);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        setClickable(true);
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
        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) * 0.30f;
        int ink = active ? Color.WHITE : (isEnabled() ? Color.BLACK : Color.rgb(170, 170, 170));
        if (active) {
            fill.setColor(Color.BLACK);
            c.drawRect(cx - r * 1.4f, cy - r * 1.4f, cx + r * 1.4f, cy + r * 1.4f, fill);
        }
        line.setColor(ink);
        fill.setColor(ink);
        line.setPathEffect(null);
        switch (kind) {
            case MENU:
                for (int i = -1; i <= 1; i++) {
                    c.drawLine(cx - r, cy + i * r * 0.6f, cx + r, cy + i * r * 0.6f, line);
                }
                break;
            case TODAY:
                oval.set(cx - r, cy - r * 0.8f, cx + r, cy + r);
                c.drawRoundRect(oval, r * 0.2f, r * 0.2f, line);
                c.drawLine(cx - r, cy - r * 0.25f, cx + r, cy - r * 0.25f, line);
                c.drawRect(cx - r * 0.25f, cy + r * 0.15f, cx + r * 0.25f, cy + r * 0.65f, fill);
                break;
            case PREV:
                path.reset();
                path.moveTo(cx + r * 0.4f, cy - r);
                path.lineTo(cx - r * 0.5f, cy);
                path.lineTo(cx + r * 0.4f, cy + r);
                c.drawPath(path, line);
                break;
            case NEXT:
                path.reset();
                path.moveTo(cx - r * 0.4f, cy - r);
                path.lineTo(cx + r * 0.5f, cy);
                path.lineTo(cx - r * 0.4f, cy + r);
                c.drawPath(path, line);
                break;
            case UNDO:
                oval.set(cx - r, cy - r * 0.8f, cx + r, cy + r * 1.2f);
                c.drawArc(oval, 180f, 200f, false, line);
                c.drawLine(cx - r, cy + r * 0.2f, cx - r - r * 0.45f, cy - r * 0.25f, line);
                c.drawLine(cx - r, cy + r * 0.2f, cx - r + r * 0.5f, cy - r * 0.2f, line);
                break;
            case LASSO:
                line.setPathEffect(new DashPathEffect(new float[] {r * 0.35f, r * 0.3f}, 0f));
                oval.set(cx - r * 1.1f, cy - r * 0.9f, cx + r * 1.1f, cy + r * 0.5f);
                c.drawOval(oval, line);
                line.setPathEffect(null);
                c.drawLine(cx - r * 0.2f, cy + r * 0.5f, cx - r * 0.5f, cy + r, line);
                break;
            case TASK_UNDO:
                c.drawRect(cx - r, cy - r, cx + r, cy + r, line);
                path.reset();
                path.moveTo(cx - r * 0.5f, cy);
                path.lineTo(cx - r * 0.1f, cy + r * 0.5f);
                path.lineTo(cx + r * 0.6f, cy - r * 0.5f);
                c.drawPath(path, line);
                break;
            case REFRESH:
                oval.set(cx - r, cy - r, cx + r, cy + r);
                c.drawArc(oval, -60f, 300f, false, line);
                c.drawLine(cx + r * 0.5f, cy - r * 0.87f, cx + r * 1.15f, cy - r * 0.35f, line);
                c.drawLine(cx + r * 0.5f, cy - r * 0.87f, cx - r * 0.05f, cy - r * 0.95f, line);
                break;
            case SETTINGS:
                for (int i = -1; i <= 1; i++) {
                    float y = cy + i * r * 0.75f;
                    c.drawLine(cx - r, y, cx + r, y, line);
                    float kx = cx + i * r * 0.5f;
                    c.drawCircle(kx, y, r * 0.2f, fill);
                }
                break;
            case TASK:
                c.drawRect(cx - r, cy - r, cx + r, cy + r, line);
                c.drawLine(cx - r * 0.5f, cy, cx + r * 0.5f, cy, line);
                c.drawLine(cx, cy - r * 0.5f, cx, cy + r * 0.5f, line);
                break;
            case CHECK:
                line.setStrokeWidth(line.getStrokeWidth() * 1.6f);
                path.reset();
                path.moveTo(cx - r, cy);
                path.lineTo(cx - r * 0.3f, cy + r * 0.8f);
                path.lineTo(cx + r, cy - r * 0.8f);
                c.drawPath(path, line);
                line.setStrokeWidth(line.getStrokeWidth() / 1.6f);
                break;
            case CROSS:
                line.setStrokeWidth(line.getStrokeWidth() * 1.6f);
                c.drawLine(cx - r * 0.8f, cy - r * 0.8f, cx + r * 0.8f, cy + r * 0.8f, line);
                c.drawLine(cx + r * 0.8f, cy - r * 0.8f, cx - r * 0.8f, cy + r * 0.8f, line);
                line.setStrokeWidth(line.getStrokeWidth() / 1.6f);
                break;
            case PEN:
                path.reset();
                path.moveTo(cx - r, cy + r);
                path.lineTo(cx - r * 0.85f, cy + r * 0.35f);
                path.lineTo(cx + r * 0.55f, cy - r * 1.0f);
                path.lineTo(cx + r * 1.0f, cy - r * 0.55f);
                path.lineTo(cx - r * 0.35f, cy + r * 0.85f);
                path.close();
                c.drawPath(path, line);
                c.drawLine(cx - r * 0.85f, cy + r * 0.35f, cx - r * 0.35f, cy + r * 0.85f, line);
                break;
            case HIGHLIGHT:
                path.reset();
                path.moveTo(cx - r * 0.2f, cy - r * 1.0f);
                path.lineTo(cx + r * 0.9f, cy - r * 0.1f);
                path.lineTo(cx + r * 0.2f, cy + r * 0.5f);
                path.lineTo(cx - r * 0.9f, cy - r * 0.4f);
                path.close();
                c.drawPath(path, line);
                c.drawLine(cx - r * 0.9f, cy - r * 0.4f, cx - r * 1.0f, cy + r * 0.3f, line);
                break;
            case THICK:
                if (thickHl) {
                    float hh = (3f + thick * 3.5f) * density;
                    fill.setColor(active ? Color.WHITE : Color.rgb(140, 140, 140));
                    c.drawRect(cx - r, cy - hh / 2f, cx + r, cy + hh / 2f, fill);
                } else {
                    line.setStrokeWidth((1.5f + thick * 2f) * density);
                    line.setStrokeCap(Paint.Cap.BUTT);
                    c.drawLine(cx - r, cy, cx + r, cy, line);
                    line.setStrokeCap(Paint.Cap.ROUND);
                    line.setStrokeWidth(3f * density);
                }
                break;
            case TRASH:
                c.drawLine(cx - r, cy - r * 0.6f, cx + r, cy - r * 0.6f, line);
                c.drawLine(cx - r * 0.3f, cy - r * 0.6f, cx - r * 0.3f, cy - r, line);
                c.drawLine(cx + r * 0.3f, cy - r * 0.6f, cx + r * 0.3f, cy - r, line);
                c.drawLine(cx - r * 0.3f, cy - r, cx + r * 0.3f, cy - r, line);
                path.reset();
                path.moveTo(cx - r * 0.75f, cy - r * 0.6f);
                path.lineTo(cx - r * 0.6f, cy + r);
                path.lineTo(cx + r * 0.6f, cy + r);
                path.lineTo(cx + r * 0.75f, cy - r * 0.6f);
                c.drawPath(path, line);
                break;
            default:
                break;
        }
        if (kind == PEN || kind == HIGHLIGHT) {
            float[] widths = kind == PEN ? new float[] {1.5f, 2.5f, 4f, 6f, 8f}
                    : new float[] {3f, 5f, 8f, 11f, 14f};
            Paint save = line;
            save.setStrokeWidth(widths[Math.max(0, Math.min(4, level))] * density);
            save.setStrokeCap(Paint.Cap.BUTT);
            c.drawLine(cx - r, cy + r * 1.35f, cx + r, cy + r * 1.35f, save);
            save.setStrokeCap(Paint.Cap.ROUND);
            save.setStrokeWidth(3f * density);
        }
        if (badge) {
            float bx = cx + r * 1.2f;
            float by = cy - r * 1.1f;
            float s = r * 0.35f;
            line.setStrokeWidth(line.getStrokeWidth() * 0.7f);
            c.drawLine(bx - s, by, bx + s, by, line);
            c.drawLine(bx, by - s, bx, by + s, line);
            line.setStrokeWidth(line.getStrokeWidth() / 0.7f);
        }
    }
}
