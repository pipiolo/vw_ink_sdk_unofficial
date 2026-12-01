package io.github.vwunofficial.agenda;

import android.graphics.Canvas;
import android.graphics.Paint;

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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Un trazo: puntos (x, y, presion) empaquetados de tres en tres. Inmutable una vez creado. */
final class Stroke {
    final float[] pts;
    final int count;

    Stroke(float[] pts, int count) {
        this.pts = pts;
        this.count = count;
    }

    Stroke scaled(float s) {
        float[] out = new float[count * 3];
        for (int i = 0; i < count; i++) {
            out[i * 3] = pts[i * 3] * s;
            out[i * 3 + 1] = pts[i * 3 + 1] * s;
            out[i * 3 + 2] = pts[i * 3 + 2];
        }
        return new Stroke(out, count);
    }
}

final class StrokeBuilder {
    private float[] buf = new float[96];
    private int n;

    void add(float x, float y, float pressure) {
        if ((n + 1) * 3 > buf.length) {
            buf = Arrays.copyOf(buf, buf.length * 2);
        }
        buf[n * 3] = x;
        buf[n * 3 + 1] = y;
        buf[n * 3 + 2] = pressure;
        n++;
    }

    Stroke build() {
        return new Stroke(Arrays.copyOf(buf, n * 3), n);
    }
}

final class PageData {
    final int width;
    final int height;
    final List<Stroke> strokes;

    PageData(int width, int height, List<Stroke> strokes) {
        this.width = width;
        this.height = height;
        this.strokes = strokes;
    }
}

/** Dibujo de trazos con el mismo grosor que usa el ejemplo del SDK (pluma STEEL). */
final class StrokeRenderer {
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

    static float widthFor(float pressure) {
        float p = Math.max(0.65f, Math.min(1.9f, pressure + 0.35f));
        return 3.5f * p;
    }

    static void drawSegment(Canvas c, Paint paint, float x1, float y1, float x2, float y2,
                            float pressure) {
        paint.setStrokeWidth(widthFor(pressure));
        c.drawLine(x1, y1, x2, y2, paint);
    }

    static void draw(Canvas c, Paint paint, Stroke s) {
        if (s.count == 0) {
            return;
        }
        float[] a = s.pts;
        if (s.count == 1) {
            drawSegment(c, paint, a[0], a[1], a[0], a[1], a[2]);
            return;
        }
        for (int i = 1; i < s.count; i++) {
            drawSegment(c, paint, a[(i - 1) * 3], a[(i - 1) * 3 + 1],
                    a[i * 3], a[i * 3 + 1], a[i * 3 + 2]);
        }
    }

    static String capitalize(String s) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        return s.substring(0, 1).toUpperCase(java.util.Locale.forLanguageTag("es-ES"))
                + s.substring(1);
    }
}

/**
 * Almacen de hojas en archivos binarios: una hoja por archivo "AAAA-MM-DD_N.ink".
 * Solo existen archivos de hojas con tinta. Las hojas de un dia estan numeradas sin huecos.
 */
final class PageStore {
    private static final int MAGIC = 0x41474E44;
    private static final int VERSION = 1;

    private final File dir;

    PageStore(File baseDir) {
        dir = new File(baseDir, "pages");
        dir.mkdirs();
    }

    private File file(LocalDate d, int index) {
        return new File(dir, d.toString() + "_" + (index + 1) + ".ink");
    }

    synchronized int pageCount(LocalDate d) {
        int n = 0;
        while (file(d, n).isFile()) {
            n++;
        }
        return n;
    }

    /** Numero de hojas con tinta por dia. */
    synchronized Map<LocalDate, Integer> counts() {
        Map<LocalDate, Integer> out = new HashMap<>();
        String[] names = dir.list();
        if (names == null) {
            return out;
        }
        for (String name : names) {
            if (!name.endsWith(".ink") || name.length() < 10) {
                continue;
            }
            try {
                LocalDate d = LocalDate.parse(name.substring(0, 10));
                Integer prev = out.get(d);
                out.put(d, prev == null ? 1 : prev + 1);
            } catch (RuntimeException ignored) {
                // archivo ajeno: se ignora
            }
        }
        return out;
    }

    synchronized PageData load(LocalDate d, int index) {
        File f = file(d, index);
        if (!f.isFile()) {
            return null;
        }
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(f)))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) {
                return null;
            }
            int w = in.readInt();
            int h = in.readInt();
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
            return new PageData(w, h, list);
        } catch (IOException e) {
            return null;
        }
    }

    synchronized boolean save(LocalDate d, int index, PageData page) {
        File tmp = new File(dir, "tmp.part");
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(tmp)))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(page.width);
            out.writeInt(page.height);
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
        File f = file(d, index);
        if (!tmp.renameTo(f)) {
            f.delete();
            return tmp.renameTo(f);
        }
        return true;
    }

    /** Borra una hoja y renumera las siguientes para no dejar huecos. */
    synchronized void delete(LocalDate d, int index) {
        int count = pageCount(d);
        if (index < 0 || index >= count) {
            return;
        }
        file(d, index).delete();
        for (int i = index + 1; i < count; i++) {
            file(d, i).renameTo(file(d, i - 1));
        }
    }
}
