package io.github.vwunofficial.agenda;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Un trazo en unidades de diseno de pagina (595 x 842): puntos (x, y, presion) de tres en tres. */
final class Stroke {
    final float[] pts;
    final int count;

    Stroke(float[] pts, int count) {
        this.pts = pts;
        this.count = count;
    }
}

/** Acumula los puntos de un trazo en pixeles de pantalla y los convierte a unidades de pagina. */
final class StrokeBuilder {
    private float[] buf = new float[96];
    private int n;
    private float minX = Float.MAX_VALUE;
    private float maxX = -Float.MAX_VALUE;
    private float minY = Float.MAX_VALUE;
    private float maxY = -Float.MAX_VALUE;

    void add(float x, float y, float pressure) {
        if ((n + 1) * 3 > buf.length) {
            buf = Arrays.copyOf(buf, buf.length * 2);
        }
        buf[n * 3] = x;
        buf[n * 3 + 1] = y;
        buf[n * 3 + 2] = pressure;
        n++;
        minX = Math.min(minX, x);
        maxX = Math.max(maxX, x);
        minY = Math.min(minY, y);
        maxY = Math.max(maxY, y);
    }

    float[] raw() {
        return buf;
    }

    int size() {
        return n;
    }

    float firstX() {
        return n == 0 ? 0f : buf[0];
    }

    float firstY() {
        return n == 0 ? 0f : buf[1];
    }

    /** Rectangulo que contiene el trazo, en pixeles, ampliado con un margen: {izq, arr, der, aba}. */
    int[] bounds(int pad) {
        return new int[] {(int) Math.floor(minX) - pad, (int) Math.floor(minY) - pad,
                (int) Math.ceil(maxX) + pad, (int) Math.ceil(maxY) + pad};
    }

    /** Lado mayor del rectangulo que contiene el trazo, en pixeles. */
    float extent() {
        return n == 0 ? 0f : Math.max(maxX - minX, maxY - minY);
    }

    Stroke build(float scale, float offX, float offY) {
        float[] out = new float[n * 3];
        for (int i = 0; i < n; i++) {
            out[i * 3] = (buf[i * 3] - offX) / scale;
            out[i * 3 + 1] = (buf[i * 3 + 1] - offY) / scale;
            out[i * 3 + 2] = buf[i * 3 + 2];
        }
        return new Stroke(out, n);
    }
}

final class PageData {
    final List<Stroke> strokes;
    final long checks;

    PageData(List<Stroke> strokes, long checks) {
        this.strokes = strokes;
        this.checks = checks;
    }
}

/** Dibujo de trazos con el mismo grosor que usa el ejemplo del SDK (pluma STEEL). */
final class StrokeRenderer {
    static final float PAGE_W = 595f;
    static final float PAGE_H = 868f;
    static final float MAX_PAGE_W = 720f;

    /** Ancho de pagina en unidades: se ensancha para llenar la pantalla a lo ancho. */
    static float pageW(int w, int h) {
        float pw = w * PAGE_H / h;
        return Math.max(PAGE_W, Math.min(MAX_PAGE_W, pw));
    }

    private StrokeRenderer() {
    }

    static Paint newPenPaint() {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF000000);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        return p;
    }

    /** Un trazo con presion negativa es un resaltado: gris ancho que se multiplica con lo de debajo. */
    static final float HIGHLIGHT = -1f;
    /** Espesor del resaltado por nivel (el nivel va en la presion: -1, -2, -3). */
    private static final float[] HL_WIDTH = {18f, 30f, 44f, 12f, 60f};
    /** Multiplicador del boli por nivel (0 normal, 1 grueso, 2 fino): se guarda como presion + 10 * nivel. */
    private static final float[] PEN_MUL = {1f, 1.8f, 0.6f, 1.4f, 2.4f};
    private static Paint hlPaint;

    private static Paint highlightPaint() {
        if (hlPaint == null) {
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0xFFC4C4C4);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(18f);
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.MULTIPLY));
            hlPaint = p;
        }
        return hlPaint;
    }

    static float highlightWidth(int level) {
        return HL_WIDTH[Math.max(0, Math.min(4, level))];
    }

    /** Polilinea de un trazo (puntos x,y,presion): x * scale + offX, y * scale + offY. */
    static void highlightPolyline(Path p, float[] a, int n, float scale, float offX, float offY) {
        p.reset();
        for (int i = 0; i < n; i++) {
            float x = a[i * 3] * scale + offX;
            float y = a[i * 3 + 1] * scale + offY;
            if (i == 0) {
                p.moveTo(x, y);
            } else {
                p.lineTo(x, y);
            }
        }
    }

    /** Un resaltado se dibuja de una sola vez: asi el multiplicado no oscurece los solapes. */
    static void drawHighlightPath(Canvas c, Path p, float pressure) {
        Paint hp = highlightPaint();
        int lv = Math.max(0, Math.min(4, Math.round(-pressure) - 1));
        hp.setStrokeWidth(HL_WIDTH[lv]);
        c.drawPath(p, hp);
    }

    private static final Path hlTmp = new Path();

    static float widthFor(float pressure) {
        int lv = (int) (pressure / 10f);
        lv = Math.max(0, Math.min(4, lv));
        float p = Math.max(0.65f, Math.min(1.9f, pressure - 10f * lv + 0.35f));
        return 3.5f * p * PEN_MUL[lv];
    }

    /** Segmento en pixeles de pantalla. */
    static void drawSegment(Canvas c, Paint paint, float x1, float y1, float x2, float y2,
                            float pressure) {
        if (pressure < 0f) {
            Paint hp = highlightPaint();
            int lv = Math.max(0, Math.min(4, Math.round(-pressure) - 1));
            hp.setStrokeWidth(HL_WIDTH[lv]);
            c.drawLine(x1, y1, x2, y2, hp);
            return;
        }
        paint.setStrokeWidth(widthFor(pressure));
        c.drawLine(x1, y1, x2, y2, paint);
    }

    /** Trazo guardado (unidades de pagina) a pixeles: x * scale + offX, y * scale + offY. */
    static void draw(Canvas c, Paint paint, Stroke s, float scale, float offX, float offY) {
        if (s.count == 0) {
            return;
        }
        float[] a = s.pts;
        if (a[2] < 0f) {
            if (s.count > 1) {
                synchronized (hlTmp) {
                    highlightPolyline(hlTmp, a, s.count, scale, offX, offY);
                    drawHighlightPath(c, hlTmp, a[2]);
                }
            }
            return;
        }
        if (s.count == 1) {
            float x = a[0] * scale + offX;
            float y = a[1] * scale + offY;
            drawSegment(c, paint, x, y, x, y, a[2]);
            return;
        }
        for (int i = 1; i < s.count; i++) {
            drawSegment(c, paint,
                    a[(i - 1) * 3] * scale + offX, a[(i - 1) * 3 + 1] * scale + offY,
                    a[i * 3] * scale + offX, a[i * 3 + 1] * scale + offY, a[i * 3 + 2]);
        }
    }
}

/**
 * Almacen de hojas en archivos binarios, uno por hoja ("clave.ink"). Solo existen archivos de
 * hojas con contenido (tinta o casillas marcadas). Las hojas de una secuencia (notas de un dia,
 * To Do) estan numeradas sin huecos: al borrar una se renumeran las siguientes.
 */
final class PageStore {
    private static final int MAGIC = 0x41474E44;
    private static final int VERSION = 2;

    private final File dir;

    PageStore(File baseDir) {
        dir = new File(baseDir, "pages2");
        dir.mkdirs();
    }

    private File file(String key) {
        return new File(dir, key + ".ink");
    }

    synchronized boolean exists(String key) {
        return file(key).isFile();
    }

    synchronized PageData load(String key) {
        File f = file(key);
        if (!f.isFile()) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(f)))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) {
                return null;
            }
            long checks = in.readLong();
            int ns = in.readInt();
            if (ns < 0 || ns > 200000) {
                return null;
            }
            List<Stroke> list = new ArrayList<>(ns);
            for (int i = 0; i < ns; i++) {
                int n = in.readInt();
                if (n < 0 || n > 1000000) {
                    return null;
                }
                float[] pts = new float[n * 3];
                for (int j = 0; j < pts.length; j++) {
                    pts[j] = in.readFloat();
                }
                list.add(new Stroke(pts, n));
            }
            return new PageData(list, checks);
        } catch (IOException e) {
            return null;
        }
    }

    synchronized boolean save(String key, PageData page) {
        File tmp = new File(dir, "tmp.part");
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(tmp)))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeLong(page.checks);
            out.writeInt(page.strokes.size());
            for (Stroke s : page.strokes) {
                out.writeInt(s.count);
                for (int j = 0; j < s.count * 3; j++) {
                    out.writeFloat(s.pts[j]);
                }
            }
        } catch (IOException e) {
            tmp.delete();
            return false;
        }
        File f = file(key);
        if (!tmp.renameTo(f)) {
            f.delete();
            return tmp.renameTo(f);
        }
        return true;
    }

    synchronized void delete(String key) {
        file(key).delete();
    }

    /** Cuantas hojas existen en la secuencia prefix1, prefix2, ... */
    synchronized int seqCount(String prefix) {
        int n = 0;
        while (file(prefix + (n + 1)).isFile()) {
            n++;
        }
        return n;
    }

    /** Borra la hoja n (desde 1) de una secuencia y renumera las siguientes. */
    synchronized void seqDelete(String prefix, int n) {
        int count = seqCount(prefix);
        if (n < 1 || n > count) {
            return;
        }
        file(prefix + n).delete();
        for (int i = n + 1; i <= count; i++) {
            file(prefix + i).renameTo(file(prefix + (i - 1)));
        }
    }

    /** Mayor numero de hoja existente con ese prefijo (0 si no hay ninguna). */
    synchronized int maxIndex(String prefix) {
        String[] names = dir.list();
        int max = 0;
        if (names == null) {
            return 0;
        }
        for (String name : names) {
            if (name.startsWith(prefix) && name.endsWith(".ink")) {
                try {
                    max = Math.max(max, Integer.parseInt(
                            name.substring(prefix.length(), name.length() - 4)));
                } catch (NumberFormatException ignored) {
                    // archivo ajeno: se ignora
                }
            }
        }
        return max;
    }

    /** Filas ocupadas (escritura libre o casilla a mano) de una hoja del To Do. */
    boolean[] todoOccupancy(int sheet) {
        return TodoLayout.occupancy(load("todo_" + sheet));
    }

    /** Dias que tienen la hoja del dia o alguna hoja de notas con contenido. */
    synchronized Set<LocalDate> daysWithInk() {
        Set<LocalDate> out = new HashSet<>();
        String[] names = dir.list();
        if (names == null) {
            return out;
        }
        for (String name : names) {
            int start;
            if (name.startsWith("day_")) {
                start = 4;
            } else if (name.startsWith("notes_")) {
                start = 6;
            } else {
                continue;
            }
            if (name.length() < start + 10) {
                continue;
            }
            try {
                out.add(LocalDate.parse(name.substring(start, start + 10)));
            } catch (RuntimeException ignored) {
                // archivo ajeno: se ignora
            }
        }
        return out;
    }
}
