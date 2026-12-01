package io.github.vwunofficial.agenda;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Una tarea: la escritura recortada (con la esquina superior izquierda en 0,0), su estado y su origen. */
final class Task {
    final long id;
    final List<Stroke> strokes;
    final float w;
    final float h;
    final String originKey; // clave de la hoja donde se escribio
    final long created;
    boolean done;
    long doneAt;

    Task(long id, List<Stroke> strokes, float w, float h, String originKey, long created) {
        this.id = id;
        this.strokes = strokes;
        this.w = w;
        this.h = h;
        this.originKey = originKey;
        this.created = created;
    }

    /** Copia los trazos (en unidades de pagina) y los desplaza para que empiecen en 0,0. */
    static Task fromStrokes(long id, List<Stroke> sel, String originKey, long created) {
        float minX = Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        for (Stroke s : sel) {
            for (int i = 0; i < s.count; i++) {
                minX = Math.min(minX, s.pts[i * 3]);
                maxX = Math.max(maxX, s.pts[i * 3]);
                minY = Math.min(minY, s.pts[i * 3 + 1]);
                maxY = Math.max(maxY, s.pts[i * 3 + 1]);
            }
        }
        if (minX > maxX) {
            minX = 0f;
            minY = 0f;
            maxX = 1f;
            maxY = 1f;
        }
        List<Stroke> out = new ArrayList<>();
        for (Stroke s : sel) {
            float[] p = new float[s.count * 3];
            for (int i = 0; i < s.count; i++) {
                p[i * 3] = s.pts[i * 3] - minX;
                p[i * 3 + 1] = s.pts[i * 3 + 1] - minY;
                p[i * 3 + 2] = s.pts[i * 3 + 2];
            }
            out.add(new Stroke(p, s.count));
        }
        return new Task(id, out, Math.max(1f, maxX - minX), Math.max(1f, maxY - minY),
                originKey, created);
    }
}

/** Lista de tareas en un unico archivo. Las hechas se conservan (archivo) pero no se muestran. */
final class TaskStore {
    private static final int MAGIC = 0x41475453;
    private static final int VERSION = 1;

    private final File file;
    private final List<Task> tasks = new ArrayList<>();

    TaskStore(File baseDir) {
        file = new File(baseDir, "tasks.dat");
        load();
    }

    /** Tareas pendientes, de la mas antigua a la mas reciente. */
    synchronized List<Task> pending() {
        List<Task> out = new ArrayList<>();
        for (Task t : tasks) {
            if (!t.done) {
                out.add(t);
            }
        }
        Collections.sort(out, new Comparator<Task>() {
            @Override
            public int compare(Task a, Task b) {
                if (a.created != b.created) {
                    return a.created < b.created ? -1 : 1;
                }
                return a.id < b.id ? -1 : (a.id == b.id ? 0 : 1);
            }
        });
        return out;
    }

    synchronized int doneCount() {
        int n = 0;
        for (Task t : tasks) {
            if (t.done) {
                n++;
            }
        }
        return n;
    }

    synchronized long add(List<Stroke> sel, String originKey) {
        long maxId = 0L;
        for (Task t : tasks) {
            maxId = Math.max(maxId, t.id);
        }
        long now = System.currentTimeMillis();
        long id = Math.max(now, maxId + 1L);
        tasks.add(Task.fromStrokes(id, sel, originKey, id));
        save();
        return id;
    }

    synchronized boolean setDone(long id, boolean done) {
        for (Task t : tasks) {
            if (t.id == id) {
                t.done = done;
                t.doneAt = done ? System.currentTimeMillis() : 0L;
                save();
                return true;
            }
        }
        return false;
    }

    private void load() {
        if (!file.isFile()) {
            return;
        }
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != MAGIC || in.readInt() != VERSION) {
                return;
            }
            int n = in.readInt();
            if (n < 0 || n > 100000) {
                return;
            }
            List<Task> list = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                long id = in.readLong();
                long created = in.readLong();
                long doneAt = in.readLong();
                boolean done = in.readBoolean();
                String origin = in.readUTF();
                float w = in.readFloat();
                float h = in.readFloat();
                int ns = in.readInt();
                if (ns < 0 || ns > 100000) {
                    return;
                }
                List<Stroke> strokes = new ArrayList<>(ns);
                for (int j = 0; j < ns; j++) {
                    int c = in.readInt();
                    if (c < 0 || c > 1000000) {
                        return;
                    }
                    float[] pts = new float[c * 3];
                    for (int k = 0; k < pts.length; k++) {
                        pts[k] = in.readFloat();
                    }
                    strokes.add(new Stroke(pts, c));
                }
                Task t = new Task(id, strokes, w, h, origin, created);
                t.done = done;
                t.doneAt = doneAt;
                list.add(t);
            }
            tasks.addAll(list);
        } catch (IOException e) {
            // archivo danado: se empieza sin tareas
        }
    }

    private void save() {
        File tmp = new File(file.getParentFile(), "tasks.part");
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(tmp)))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(tasks.size());
            for (Task t : tasks) {
                out.writeLong(t.id);
                out.writeLong(t.created);
                out.writeLong(t.doneAt);
                out.writeBoolean(t.done);
                out.writeUTF(t.originKey);
                out.writeFloat(t.w);
                out.writeFloat(t.h);
                out.writeInt(t.strokes.size());
                for (Stroke s : t.strokes) {
                    out.writeInt(s.count);
                    for (int k = 0; k < s.count * 3; k++) {
                        out.writeFloat(s.pts[k]);
                    }
                }
            }
        } catch (IOException e) {
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(file)) {
            file.delete();
            tmp.renameTo(file);
        }
    }
}

/**
 * Reparto de las tareas pendientes por las filas del To Do Master. Las tareas ocupan, en orden,
 * las filas libres; una fila con escritura libre o con casilla marcada a mano no se toca y las
 * tareas la saltan. Al completar una tarea, las siguientes suben solas (tambien entre hojas).
 */
final class TodoLayout {
    static final int ROWS = 28;
    private static final float FIRST_BAND = 94f;
    private static final float ROW_H = 25.5f;

    interface Occupancy {
        /** Filas ocupadas (escritura libre o casilla a mano) de la hoja n (desde 1). */
        boolean[] rows(int sheet);
    }

    private TodoLayout() {
    }

    /** Fila del To Do a la que pertenece una coordenada y de pagina, o -1 si cae fuera. */
    static int rowOf(float y) {
        int r = (int) Math.floor((y - FIRST_BAND) / ROW_H);
        return r >= 0 && r < ROWS ? r : -1;
    }

    static boolean[] occupancy(PageData pd) {
        boolean[] occ = new boolean[ROWS];
        if (pd == null) {
            return occ;
        }
        for (Stroke s : pd.strokes) {
            if (s.count == 0) {
                continue;
            }
            float sum = 0f;
            for (int i = 0; i < s.count; i++) {
                sum += s.pts[i * 3 + 1];
            }
            int r = rowOf(sum / s.count);
            if (r >= 0) {
                occ[r] = true;
            }
        }
        for (int r = 0; r < ROWS; r++) {
            if ((pd.checks & (1L << r)) != 0L) {
                occ[r] = true;
            }
        }
        return occ;
    }

    /** Tareas que caen en cada fila de la hoja indicada (null = fila libre). */
    static Task[] assign(int sheet, List<Task> pending, Occupancy occ) {
        Task[] out = new Task[ROWS];
        int idx = 0;
        for (int s = 1; s <= sheet && idx < pending.size(); s++) {
            boolean[] rows = occ.rows(s);
            for (int r = 0; r < ROWS && idx < pending.size(); r++) {
                if (rows[r]) {
                    continue;
                }
                if (s == sheet) {
                    out[r] = pending.get(idx);
                }
                idx++;
            }
        }
        return out;
    }

    /** Numero de hojas del To Do: las que hacen falta para las tareas y las que tienen escritura. */
    static int sheetCount(List<Task> pending, Occupancy occ, int maxInkSheet) {
        int idx = 0;
        int s = 0;
        while (true) {
            s++;
            boolean[] rows = occ.rows(s);
            for (int r = 0; r < ROWS && idx < pending.size(); r++) {
                if (!rows[r]) {
                    idx++;
                }
            }
            if (idx >= pending.size() && s >= maxInkSheet) {
                return s;
            }
        }
    }
}

/** Geometria del lazo: que trazos quedan dentro de la curva dibujada con el lapiz. */
final class Geometry {
    private Geometry() {
    }

    /** Punto dentro de un poligono (puntos de tres en tres: x, y, presion). */
    static boolean inside(float[] poly, int n, float x, float y) {
        boolean in = false;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            float xi = poly[i * 3];
            float yi = poly[i * 3 + 1];
            float xj = poly[j * 3];
            float yj = poly[j * 3 + 1];
            if (((yi > y) != (yj > y)) && (x < (xj - xi) * (y - yi) / (yj - yi) + xi)) {
                in = !in;
            }
        }
        return in;
    }

    /** Distancia de un punto a un segmento. */
    static float distToSegment(float px, float py, float ax, float ay, float bx, float by) {
        float dx = bx - ax;
        float dy = by - ay;
        float l2 = dx * dx + dy * dy;
        float t = l2 == 0f ? 0f : ((px - ax) * dx + (py - ay) * dy) / l2;
        t = Math.max(0f, Math.min(1f, t));
        float cx = ax + t * dx;
        float cy = ay + t * dy;
        return (float) Math.hypot(px - cx, py - cy);
    }

    /** El segmento del borrador (a-b, radio r) toca el trazo: algun punto o punto medio queda a menos de r. */
    static boolean touches(Stroke s, float ax, float ay, float bx, float by, float r) {
        for (int i = 0; i < s.count; i++) {
            float x = s.pts[i * 3];
            float y = s.pts[i * 3 + 1];
            if (distToSegment(x, y, ax, ay, bx, by) <= r) {
                return true;
            }
            if (i + 1 < s.count) {
                float mx = (x + s.pts[i * 3 + 3]) / 2f;
                float my = (y + s.pts[i * 3 + 4]) / 2f;
                if (distToSegment(mx, my, ax, ay, bx, by) <= r) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Trazos con al menos la mitad de sus puntos dentro del lazo. Lazos de menos de 8 puntos se ignoran. */
    static List<Stroke> select(List<Stroke> strokes, Stroke lasso) {
        List<Stroke> out = new ArrayList<>();
        if (lasso == null || lasso.count < 8) {
            return out;
        }
        for (Stroke s : strokes) {
            if (s.count == 0) {
                continue;
            }
            int in = 0;
            for (int i = 0; i < s.count; i++) {
                if (inside(lasso.pts, lasso.count, s.pts[i * 3], s.pts[i * 3 + 1])) {
                    in++;
                }
            }
            if (in * 2 >= s.count) {
                out.add(s);
            }
        }
        return out;
    }
}
