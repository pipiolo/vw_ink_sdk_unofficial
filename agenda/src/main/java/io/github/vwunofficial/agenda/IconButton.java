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
            CROSS = 12, PEN = 13, HIGHLIGHT = 14, THICK = 15,
            S_AUTO = 16, S_MODE = 17, S_SIDE = 18, S_ERASER = 19, S_SKIP = 20, S_TEMPL = 21,
            MOVE = 22, COPY = 23, PASTE = 24;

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
        drawIcon(c, kind, cx, cy, r, density, line, fill, path, oval,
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

    private static final float K = 0.70710677f;

    /** Punto (t a lo largo del eje, s al lado) de un objeto girado 45 grados (punta abajo-izquierda). */
    private static void pt(Path p, boolean first, float ox, float oy, float t, float s) {
        float x = ox + K * (t + s);
        float y = oy + K * (s - t);
        if (first) {
            p.moveTo(x, y);
        } else {
            p.lineTo(x, y);
        }
    }

    static void drawIcon(Canvas c, int kind, float cx, float cy, float r, float density,
                     Paint line, Paint fill, Path path, RectF oval, int level, int thick,
                     boolean thickHl, boolean active) {
        float sw = line.getStrokeWidth();
        switch (kind) {
            case IconButton.MENU:
                for (int i = -1; i <= 1; i++) {
                    c.drawLine(cx - r, cy + i * r * 0.6f, cx + r, cy + i * r * 0.6f, line);
                }
                break;
            case IconButton.TODAY: {
                oval.set(cx - r, cy - r * 0.8f, cx + r, cy + r);
                c.drawRoundRect(oval, r * 0.2f, r * 0.2f, line);
                c.drawLine(cx - r, cy - r * 0.3f, cx + r, cy - r * 0.3f, line);
                c.drawLine(cx - r * 0.5f, cy - r * 1.1f, cx - r * 0.5f, cy - r * 0.55f, line);
                c.drawLine(cx + r * 0.5f, cy - r * 1.1f, cx + r * 0.5f, cy - r * 0.55f, line);
                c.drawRect(cx + r * 0.05f, cy + r * 0.2f, cx + r * 0.55f, cy + r * 0.7f, fill);
                break;
            }
            case IconButton.PREV:
                path.reset();
                path.moveTo(cx + r * 0.4f, cy - r * 0.9f);
                path.lineTo(cx - r * 0.5f, cy);
                path.lineTo(cx + r * 0.4f, cy + r * 0.9f);
                c.drawPath(path, line);
                break;
            case IconButton.NEXT:
                path.reset();
                path.moveTo(cx - r * 0.4f, cy - r * 0.9f);
                path.lineTo(cx + r * 0.5f, cy);
                path.lineTo(cx - r * 0.4f, cy + r * 0.9f);
                c.drawPath(path, line);
                break;
            case IconButton.UNDO:
                oval.set(cx - r * 0.95f, cy - r * 0.75f, cx + r * 0.95f, cy + r * 1.0f);
                c.drawArc(oval, 190f, 210f, false, line);
                c.drawLine(cx - r * 0.95f, cy + r * 0.12f, cx - r * 1.3f, cy - r * 0.35f, line);
                c.drawLine(cx - r * 0.95f, cy + r * 0.12f, cx - r * 0.4f, cy - r * 0.15f, line);
                break;
            case IconButton.LASSO:
                line.setPathEffect(new DashPathEffect(new float[] {sw * 1.6f, sw * 1.5f}, 0f));
                oval.set(cx - r * 1.1f, cy - r * 0.95f, cx + r * 1.1f, cy + r * 0.45f);
                c.drawOval(oval, line);
                line.setPathEffect(null);
                path.reset();
                path.moveTo(cx - r * 0.1f, cy + r * 0.45f);
                path.lineTo(cx - r * 0.35f, cy + r * 0.8f);
                path.lineTo(cx - r * 0.1f, cy + r * 1.05f);
                c.drawPath(path, line);
                break;
            case IconButton.TASK_UNDO:
            case IconButton.TASK:
                oval.set(cx - r, cy - r, cx + r, cy + r);
                c.drawRoundRect(oval, r * 0.2f, r * 0.2f, line);
                if (kind == IconButton.TASK) {
                    c.drawLine(cx - r * 0.5f, cy, cx + r * 0.5f, cy, line);
                    c.drawLine(cx, cy - r * 0.5f, cx, cy + r * 0.5f, line);
                } else {
                    path.reset();
                    path.moveTo(cx - r * 0.5f, cy);
                    path.lineTo(cx - r * 0.1f, cy + r * 0.5f);
                    path.lineTo(cx + r * 0.6f, cy - r * 0.5f);
                    c.drawPath(path, line);
                }
                break;
            case IconButton.REFRESH:
                oval.set(cx - r * 0.9f, cy - r * 0.9f, cx + r * 0.9f, cy + r * 0.9f);
                c.drawArc(oval, -55f, 290f, false, line);
                path.reset();
                path.moveTo(cx + r * 1.02f, cy - r * 0.87f);
                path.lineTo(cx + r * 0.42f, cy - r * 0.79f);
                path.lineTo(cx + r * 0.70f, cy - r * 0.25f);
                c.drawPath(path, line);
                break;
            case IconButton.SETTINGS: { // engranaje
                path.reset();
                for (int i = 0; i < 8; i++) {
                    double a0 = i * Math.PI / 4.0;
                    double[] da = {-0.26, -0.15, 0.15, 0.26};
                    float[] rr = {0.72f, 1.05f, 1.05f, 0.72f};
                    for (int k = 0; k < 4; k++) {
                        float px = cx + (float) Math.cos(a0 + da[k]) * r * rr[k];
                        float py = cy + (float) Math.sin(a0 + da[k]) * r * rr[k];
                        if (i == 0 && k == 0) {
                            path.moveTo(px, py);
                        } else {
                            path.lineTo(px, py);
                        }
                    }
                }
                path.close();
                c.drawPath(path, line);
                oval.set(cx - r * 0.3f, cy - r * 0.3f, cx + r * 0.3f, cy + r * 0.3f);
                c.drawOval(oval, line);
                break;
            }
            case IconButton.CHECK:
                line.setStrokeWidth(sw * 1.4f);
                path.reset();
                path.moveTo(cx - r * 0.95f, cy + r * 0.05f);
                path.lineTo(cx - r * 0.3f, cy + r * 0.75f);
                path.lineTo(cx + r * 0.95f, cy - r * 0.75f);
                c.drawPath(path, line);
                line.setStrokeWidth(sw);
                break;
            case IconButton.CROSS:
                line.setStrokeWidth(sw * 1.4f);
                c.drawLine(cx - r * 0.75f, cy - r * 0.75f, cx + r * 0.75f, cy + r * 0.75f, line);
                c.drawLine(cx + r * 0.75f, cy - r * 0.75f, cx - r * 0.75f, cy + r * 0.75f, line);
                line.setStrokeWidth(sw);
                break;
            case IconButton.PEN: { // lapiz en diagonal
                float ox = cx - r * 0.95f;
                float oy = cy + r * 0.95f - (level >= 0 ? r * 0.15f : 0f);
                float hw = r * 0.3f;
                path.reset();
                pt(path, true, ox, oy, 0f, 0f);
                pt(path, false, ox, oy, r * 0.65f, -hw);
                pt(path, false, ox, oy, r * 2.5f, -hw);
                pt(path, false, ox, oy, r * 2.5f, hw);
                pt(path, false, ox, oy, r * 0.65f, hw);
                path.close();
                c.drawPath(path, line);
                path.reset();
                pt(path, true, ox, oy, r * 0.65f, -hw);
                pt(path, false, ox, oy, r * 0.65f, hw);
                c.drawPath(path, line);
                path.reset();
                pt(path, true, ox, oy, r * 2.0f, -hw);
                pt(path, false, ox, oy, r * 2.0f, hw);
                c.drawPath(path, line);
                break;
            }
            case IconButton.HIGHLIGHT: { // rotulador con punta de cincel rellena
                float ox = cx - r * 0.95f;
                float oy = cy + r * 0.95f - r * 0.15f;
                float hw = r * 0.42f;
                path.reset();
                pt(path, true, ox, oy, 0f, -hw * 0.45f);
                pt(path, false, ox, oy, r * 0.7f, -hw);
                pt(path, false, ox, oy, r * 2.4f, -hw);
                pt(path, false, ox, oy, r * 2.4f, hw);
                pt(path, false, ox, oy, r * 0.7f, hw);
                pt(path, false, ox, oy, 0f, hw * 0.45f);
                path.close();
                c.drawPath(path, line);
                path.reset();
                pt(path, true, ox, oy, 0f, -hw * 0.45f);
                pt(path, false, ox, oy, r * 0.7f, -hw);
                pt(path, false, ox, oy, r * 0.7f, hw);
                pt(path, false, ox, oy, 0f, hw * 0.45f);
                path.close();
                c.drawPath(path, fill);
                break;
            }
            case IconButton.THICK:
                if (thickHl) {
                    float hh = (3f + thick * 3.5f) * density;
                    c.drawRect(cx - r, cy - hh / 2f, cx + r, cy + hh / 2f, fill);
                } else {
                    line.setStrokeWidth((1.5f + thick * 2f) * density);
                    line.setStrokeCap(Paint.Cap.BUTT);
                    c.drawLine(cx - r, cy, cx + r, cy, line);
                    line.setStrokeCap(Paint.Cap.ROUND);
                    line.setStrokeWidth(sw);
                }
                break;
            case IconButton.TRASH:
                c.drawLine(cx - r, cy - r * 0.55f, cx + r, cy - r * 0.55f, line);
                path.reset();
                path.moveTo(cx - r * 0.35f, cy - r * 0.55f);
                path.lineTo(cx - r * 0.35f, cy - r * 0.95f);
                path.lineTo(cx + r * 0.35f, cy - r * 0.95f);
                path.lineTo(cx + r * 0.35f, cy - r * 0.55f);
                c.drawPath(path, line);
                path.reset();
                path.moveTo(cx - r * 0.72f, cy - r * 0.55f);
                path.lineTo(cx - r * 0.58f, cy + r);
                path.lineTo(cx + r * 0.58f, cy + r);
                path.lineTo(cx + r * 0.72f, cy - r * 0.55f);
                c.drawPath(path, line);
                c.drawLine(cx - r * 0.2f, cy - r * 0.2f, cx - r * 0.2f, cy + r * 0.6f, line);
                c.drawLine(cx + r * 0.2f, cy - r * 0.2f, cx + r * 0.2f, cy + r * 0.6f, line);
                break;
            case IconButton.S_AUTO: // reloj
                oval.set(cx - r, cy - r, cx + r, cy + r);
                c.drawOval(oval, line);
                path.reset();
                path.moveTo(cx, cy - r * 0.6f);
                path.lineTo(cx, cy);
                path.lineTo(cx + r * 0.45f, cy + r * 0.25f);
                c.drawPath(path, line);
                break;
            case IconButton.S_MODE: // pantalla
                oval.set(cx - r, cy - r * 0.85f, cx + r, cy + r * 0.45f);
                c.drawRoundRect(oval, r * 0.15f, r * 0.15f, line);
                c.drawLine(cx, cy + r * 0.45f, cx, cy + r * 0.9f, line);
                c.drawLine(cx - r * 0.5f, cy + r * 0.9f, cx + r * 0.5f, cy + r * 0.9f, line);
                break;
            case IconButton.S_SIDE: { // lapiz vertical con boton lateral
                oval.set(cx - r * 0.3f, cy - r, cx + r * 0.3f, cy + r * 0.35f);
                c.drawRoundRect(oval, r * 0.12f, r * 0.12f, line);
                path.reset();
                path.moveTo(cx - r * 0.3f, cy + r * 0.35f);
                path.lineTo(cx, cy + r);
                path.lineTo(cx + r * 0.3f, cy + r * 0.35f);
                c.drawPath(path, line);
                c.drawRect(cx + r * 0.3f, cy - r * 0.55f, cx + r * 0.62f, cy - r * 0.05f, fill);
                break;
            }
            case IconButton.S_ERASER: { // goma
                float ox = cx - r * 0.85f;
                float oy = cy + r * 0.45f;
                float hw = r * 0.45f;
                path.reset();
                pt(path, true, ox, oy, 0f, -hw);
                pt(path, false, ox, oy, r * 2.1f, -hw);
                pt(path, false, ox, oy, r * 2.1f, hw);
                pt(path, false, ox, oy, 0f, hw);
                path.close();
                c.drawPath(path, line);
                path.reset();
                pt(path, true, ox, oy, r * 0.9f, -hw);
                pt(path, false, ox, oy, r * 0.9f, hw);
                c.drawPath(path, line);
                c.drawLine(cx - r * 0.3f, cy + r, cx + r, cy + r, line);
                break;
            }
            case IconButton.S_SKIP: { // saltar: dos triangulos y barra
                path.reset();
                path.moveTo(cx - r, cy - r * 0.7f);
                path.lineTo(cx - r, cy + r * 0.7f);
                path.lineTo(cx - r * 0.05f, cy);
                path.close();
                c.drawPath(path, fill);
                path.reset();
                path.moveTo(cx - r * 0.05f, cy - r * 0.7f);
                path.lineTo(cx - r * 0.05f, cy + r * 0.7f);
                path.lineTo(cx + r * 0.9f, cy);
                path.close();
                c.drawPath(path, fill);
                c.drawLine(cx + r * 1.0f, cy - r * 0.75f, cx + r * 1.0f, cy + r * 0.75f, line);
                break;
            }
            case IconButton.S_TEMPL: // distribucion de pagina
                oval.set(cx - r, cy - r, cx + r, cy + r);
                c.drawRoundRect(oval, r * 0.15f, r * 0.15f, line);
                c.drawLine(cx - r, cy - r * 0.4f, cx + r, cy - r * 0.4f, line);
                c.drawLine(cx - r * 0.25f, cy - r * 0.4f, cx - r * 0.25f, cy + r, line);
                break;
            case IconButton.MOVE: { // cuatro flechas
                c.drawLine(cx - r, cy, cx + r, cy, line);
                c.drawLine(cx, cy - r, cx, cy + r, line);
                float a = r * 0.38f;
                for (int k = 0; k < 4; k++) {
                    float sx = k == 0 ? 1f : k == 1 ? -1f : 0f;
                    float sy = k == 2 ? 1f : k == 3 ? -1f : 0f;
                    float px = cx + sx * r;
                    float py = cy + sy * r;
                    path.reset();
                    path.moveTo(px - sx * a + sy * a, py - sy * a + sx * a);
                    path.lineTo(px, py);
                    path.lineTo(px - sx * a - sy * a, py - sy * a - sx * a);
                    c.drawPath(path, line);
                }
                break;
            }
            case IconButton.COPY:
                oval.set(cx - r * 0.1f, cy - r, cx + r, cy + r * 0.55f);
                c.drawRoundRect(oval, r * 0.15f, r * 0.15f, line);
                oval.set(cx - r, cy - r * 0.55f, cx + r * 0.1f, cy + r);
                c.drawRoundRect(oval, r * 0.15f, r * 0.15f, line);
                break;
            case IconButton.PASTE:
                oval.set(cx - r * 0.85f, cy - r * 0.75f, cx + r * 0.85f, cy + r);
                c.drawRoundRect(oval, r * 0.15f, r * 0.15f, line);
                c.drawRect(cx - r * 0.4f, cy - r * 1.0f, cx + r * 0.4f, cy - r * 0.55f, fill);
                c.drawLine(cx - r * 0.45f, cy + r * 0.05f, cx + r * 0.45f, cy + r * 0.05f, line);
                c.drawLine(cx - r * 0.45f, cy + r * 0.5f, cx + r * 0.25f, cy + r * 0.5f, line);
                break;
            default:
                break;
        }
    }
}
