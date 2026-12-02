package io.github.vwunofficial.agenda;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Una cita del calendario de Outlook, en hora local del aparato. */
final class OEvent {
    final String id;
    final String subject;
    final LocalDateTime start;
    final LocalDateTime end;
    final boolean allDay;
    final String location;

    OEvent(String id, String subject, LocalDateTime start, LocalDateTime end, boolean allDay,
           String location) {
        this.id = id;
        this.subject = subject;
        this.start = start;
        this.end = end;
        this.allDay = allDay;
        this.location = location;
    }

    /** La cita toca ese dia (el final es exclusivo). */
    boolean touches(LocalDate d) {
        LocalDateTime from = d.atStartOfDay();
        LocalDateTime to = d.plusDays(1).atStartOfDay();
        if (end.isAfter(start)) {
            return start.isBefore(to) && end.isAfter(from);
        }
        return !start.isBefore(from) && start.isBefore(to);
    }
}

/** Lector de JSON minimo (solo lo que devuelve Microsoft Graph): objetos, listas, textos, numeros. */
final class MiniJson {
    private final String s;
    private int i;

    private MiniJson(String s) {
        this.s = s;
    }

    static Object parse(String text) {
        MiniJson p = new MiniJson(text);
        p.ws();
        Object v = p.value();
        return v;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> obj(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : new HashMap<String, Object>();
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Object o) {
        return o instanceof List ? (List<Object>) o : new ArrayList<Object>();
    }

    static String str(Object o) {
        return o instanceof String ? (String) o : null;
    }

    private void ws() {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
    }

    private Object value() {
        ws();
        if (i >= s.length()) {
            throw new IllegalArgumentException("json incompleto");
        }
        char ch = s.charAt(i);
        if (ch == '{') {
            i++;
            Map<String, Object> m = new HashMap<>();
            ws();
            if (s.charAt(i) == '}') {
                i++;
                return m;
            }
            while (true) {
                ws();
                String k = string();
                ws();
                expect(':');
                m.put(k, value());
                ws();
                char d = s.charAt(i++);
                if (d == '}') {
                    return m;
                }
                if (d != ',') {
                    throw new IllegalArgumentException("json: se esperaba , o }");
                }
            }
        }
        if (ch == '[') {
            i++;
            List<Object> l = new ArrayList<>();
            ws();
            if (s.charAt(i) == ']') {
                i++;
                return l;
            }
            while (true) {
                l.add(value());
                ws();
                char d = s.charAt(i++);
                if (d == ']') {
                    return l;
                }
                if (d != ',') {
                    throw new IllegalArgumentException("json: se esperaba , o ]");
                }
            }
        }
        if (ch == '"') {
            return string();
        }
        if (s.startsWith("true", i)) {
            i += 4;
            return Boolean.TRUE;
        }
        if (s.startsWith("false", i)) {
            i += 5;
            return Boolean.FALSE;
        }
        if (s.startsWith("null", i)) {
            i += 4;
            return null;
        }
        int st = i;
        while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) {
            i++;
        }
        if (st == i) {
            throw new IllegalArgumentException("json: valor inesperado");
        }
        return Double.valueOf(s.substring(st, i));
    }

    private void expect(char c) {
        if (s.charAt(i++) != c) {
            throw new IllegalArgumentException("json: se esperaba " + c);
        }
    }

    private String string() {
        expect('"');
        StringBuilder b = new StringBuilder();
        while (true) {
            char c = s.charAt(i++);
            if (c == '"') {
                return b.toString();
            }
            if (c == '\\') {
                char e = s.charAt(i++);
                switch (e) {
                    case 'n':
                        b.append('\n');
                        break;
                    case 't':
                        b.append('\t');
                        break;
                    case 'r':
                        b.append('\r');
                        break;
                    case 'b':
                        b.append('\b');
                        break;
                    case 'f':
                        b.append('\f');
                        break;
                    case 'u':
                        b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default:
                        b.append(e);
                        break;
                }
            } else {
                b.append(c);
            }
        }
    }
}

/** Citas guardadas en el aparato (para verlas sin conexion). */
final class OutlookStore {
    private static final int MAGIC = 0x4F55544C;

    private final File file;
    private List<OEvent> events = new ArrayList<>();
    private long syncedAt;
    private LocalDate from;
    private LocalDate to;
    private final Map<LocalDate, List<OEvent>> dayCache = new HashMap<>();
    private final Object fileLock = new Object();

    OutlookStore(File baseDir) {
        file = new File(baseDir, "outlook.dat");
        load();
    }

    synchronized long syncedAt() {
        return syncedAt;
    }

    synchronized boolean covers(LocalDate d) {
        return from != null && !d.isBefore(from) && !d.isAfter(to);
    }

    /** Citas que tocan ese dia: primero las de todo el dia, luego por hora de inicio. */
    synchronized int count() {
        return events.size();
    }

    synchronized List<OEvent> forDay(LocalDate d) {
        List<OEvent> hit = dayCache.get(d);
        if (hit != null) {
            return hit;
        }
        List<OEvent> out = new ArrayList<>();
        for (OEvent e : events) {
            if (e.touches(d)) {
                out.add(e);
            }
        }
        Collections.sort(out, new Comparator<OEvent>() {
            @Override
            public int compare(OEvent a, OEvent b) {
                if (a.allDay != b.allDay) {
                    return a.allDay ? -1 : 1;
                }
                return a.start.compareTo(b.start);
            }
        });
        dayCache.put(d, out);
        return out;
    }

    /** Cambia todo el contenido; devuelve true si las citas son distintas de las que habia. */
    boolean replace(List<OEvent> list, LocalDate f, LocalDate t, long when) {
        List<OEvent> sorted = new ArrayList<>(list);
        Collections.sort(sorted, new Comparator<OEvent>() {
            @Override
            public int compare(OEvent a, OEvent b) {
                int c = a.start.compareTo(b.start);
                return c != 0 ? c : a.id.compareTo(b.id);
            }
        });
        boolean changed;
        synchronized (this) {
            changed = signature(sorted) != signature(events);
            events = sorted;
            from = f;
            to = t;
            syncedAt = when;
            dayCache.clear();
        }
        synchronized (fileLock) {
            save(sorted, f, t, when);
        }
        return changed;
    }

    synchronized void clear() {
        events = new ArrayList<>();
        from = null;
        to = null;
        syncedAt = 0L;
        dayCache.clear();
        file.delete();
    }

    private static long signature(List<OEvent> l) {
        long h = 17L;
        for (OEvent e : l) {
            h = h * 31L + e.id.hashCode();
            h = h * 31L + e.subject.hashCode();
            h = h * 31L + e.start.hashCode();
            h = h * 31L + e.end.hashCode();
            h = h * 31L + (e.allDay ? 1 : 0);
        }
        return h + l.size();
    }

    private void load() {
        if (!file.isFile()) {
            return;
        }
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != MAGIC) {
                return;
            }
            syncedAt = in.readLong();
            from = LocalDate.ofEpochDay(in.readLong());
            to = LocalDate.ofEpochDay(in.readLong());
            int n = in.readInt();
            List<OEvent> l = new ArrayList<>();
            for (int k = 0; k < n && n < 200000; k++) {
                String id = in.readUTF();
                String subj = in.readUTF();
                LocalDateTime st = LocalDateTime.ofEpochSecond(in.readLong(), 0, ZoneOffset.UTC);
                LocalDateTime en = LocalDateTime.ofEpochSecond(in.readLong(), 0, ZoneOffset.UTC);
                boolean all = in.readBoolean();
                String loc = in.readUTF();
                l.add(new OEvent(id, subj, st, en, all, loc));
            }
            events = l;
        } catch (IOException | RuntimeException e) {
            events = new ArrayList<>();
            from = null;
            to = null;
            syncedAt = 0L;
        }
    }

    private void save(List<OEvent> events, LocalDate from, LocalDate to, long syncedAt) {
        File tmp = new File(file.getParentFile(), "outlook.part");
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(tmp)))) {
            out.writeInt(MAGIC);
            out.writeLong(syncedAt);
            out.writeLong(from == null ? 0L : from.toEpochDay());
            out.writeLong(to == null ? 0L : to.toEpochDay());
            out.writeInt(events.size());
            for (OEvent e : events) {
                out.writeUTF(e.id);
                out.writeUTF(e.subject);
                out.writeLong(e.start.toEpochSecond(ZoneOffset.UTC));
                out.writeLong(e.end.toEpochSecond(ZoneOffset.UTC));
                out.writeBoolean(e.allDay);
                out.writeUTF(e.location == null ? "" : e.location);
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

/** Acceso a Microsoft Graph (cuenta personal): inicio de sesion por codigo de dispositivo y calendario. */
final class OutlookClient {
    static final String SCOPE = "offline_access User.Read Calendars.ReadWrite Tasks.ReadWrite";
    private static final String AUTH = "https://login.microsoftonline.com/consumers/oauth2/v2.0/";
    private static final String GRAPH = "https://graph.microsoft.com/v1.0";

    /** Almacen de claves (en Android, SharedPreferences). */
    interface Settings {
        String get(String key);

        void put(String key, String value);
    }

    /** Codigo que el usuario escribe en otra pantalla para dar permiso. */
    static final class DeviceCode {
        String userCode;
        String uri;
        String deviceCode;
        int intervalSec;
        long expiresAtMs;
    }

    static final class AuthException extends IOException {
        AuthException(String m) {
            super(m);
        }
    }

    /** ID de aplicacion (cliente) registrado en Microsoft Entra; no es secreto. */
    private static final String DEFAULT_CLIENT_ID = "e4523374-2653-4bdc-ac9f-54c9a1f1899e";

    private final Settings st;

    OutlookClient(Settings st) {
        this.st = st;
    }

    String clientId() {
        String v = st.get("clientId");
        return v == null || v.trim().isEmpty() ? DEFAULT_CLIENT_ID : v.trim();
    }

    void setClientId(String id) {
        st.put("clientId", id == null ? "" : id.trim());
    }

    boolean connected() {
        String r = st.get("refresh");
        return r != null && !r.isEmpty();
    }

    void disconnect() {
        st.put("refresh", "");
        st.put("access", "");
        st.put("expires", "0");
    }

    // ------------------------------------------------------------ inicio de sesion

    DeviceCode startDeviceLogin() throws IOException {
        Map<String, Object> j = MiniJson.obj(MiniJson.parse(post(AUTH + "devicecode",
                "client_id=" + enc(clientId()) + "&scope=" + enc(SCOPE))));
        DeviceCode d = new DeviceCode();
        d.userCode = MiniJson.str(j.get("user_code"));
        d.uri = MiniJson.str(j.get("verification_uri"));
        d.deviceCode = MiniJson.str(j.get("device_code"));
        Object iv = j.get("interval");
        d.intervalSec = iv instanceof Double ? ((Double) iv).intValue() : 5;
        Object ex = j.get("expires_in");
        d.expiresAtMs = System.currentTimeMillis()
                + 1000L * (ex instanceof Double ? ((Double) ex).intValue() : 900);
        if (d.userCode == null || d.deviceCode == null) {
            throw new AuthException("Respuesta de Microsoft no valida: "
                    + MiniJson.str(j.get("error_description")));
        }
        return d;
    }

    /** Espera a que el usuario autorice; true si queda conectado. Bloquea (usar en un hilo). */
    boolean waitForLogin(DeviceCode d, java.util.concurrent.atomic.AtomicBoolean cancel)
            throws IOException {
        while (System.currentTimeMillis() < d.expiresAtMs && !cancel.get()) {
            try {
                Thread.sleep(Math.max(2, d.intervalSec) * 1000L);
            } catch (InterruptedException e) {
                return false;
            }
            Map<String, Object> j = MiniJson.obj(MiniJson.parse(postAllowError(AUTH + "token",
                    "grant_type=" + enc("urn:ietf:params:oauth:grant-type:device_code")
                            + "&client_id=" + enc(clientId())
                            + "&device_code=" + enc(d.deviceCode))));
            String err = MiniJson.str(j.get("error"));
            if (err == null) {
                saveTokens(j);
                return true;
            }
            if (!"authorization_pending".equals(err) && !"slow_down".equals(err)) {
                throw new AuthException(MiniJson.str(j.get("error_description")));
            }
            if ("slow_down".equals(err)) {
                d.intervalSec += 5;
            }
        }
        return false;
    }

    private void saveTokens(Map<String, Object> j) {
        String access = MiniJson.str(j.get("access_token"));
        String refresh = MiniJson.str(j.get("refresh_token"));
        Object ex = j.get("expires_in");
        long secs = ex instanceof Double ? ((Double) ex).longValue() : 3600L;
        if (access != null) {
            st.put("access", access);
            st.put("expires", String.valueOf(System.currentTimeMillis() + (secs - 120L) * 1000L));
        }
        if (refresh != null) {
            st.put("refresh", refresh);
        }
    }

    private String accessToken() throws IOException {
        String a = st.get("access");
        long exp = 0L;
        try {
            exp = Long.parseLong(st.get("expires"));
        } catch (RuntimeException ignored) {
            // sin caducidad guardada
        }
        if (a != null && !a.isEmpty() && System.currentTimeMillis() < exp) {
            return a;
        }
        String r = st.get("refresh");
        if (r == null || r.isEmpty()) {
            throw new AuthException("No hay sesion de Outlook");
        }
        Map<String, Object> j = MiniJson.obj(MiniJson.parse(postAllowError(AUTH + "token",
                "grant_type=refresh_token&client_id=" + enc(clientId())
                        + "&refresh_token=" + enc(r) + "&scope=" + enc(SCOPE))));
        if (j.get("error") != null) {
            throw new AuthException(MiniJson.str(j.get("error_description")));
        }
        saveTokens(j);
        return st.get("access");
    }

    // ------------------------------------------------------------ calendario

    /** Citas entre dos dias (ambos incluidos), en hora local. */
    List<OEvent> fetchEvents(LocalDate from, LocalDate to) throws IOException {
        String url = GRAPH + "/me/calendarView?startDateTime=" + enc(from + "T00:00:00Z")
                + "&endDateTime=" + enc(to.plusDays(1) + "T00:00:00Z")
                + "&$select=" + enc("id,subject,start,end,isAllDay,isCancelled,location")
                + "&$top=100";
        List<OEvent> out = new ArrayList<>();
        int guard = 0;
        while (url != null && guard++ < 60) {
            Map<String, Object> j = MiniJson.obj(MiniJson.parse(get(url)));
            for (Object o : MiniJson.list(j.get("value"))) {
                OEvent e = parseEvent(MiniJson.obj(o));
                if (e != null) {
                    out.add(e);
                }
            }
            url = MiniJson.str(j.get("@odata.nextLink"));
        }
        return out;
    }

    static OEvent parseEvent(Map<String, Object> m) {
        if (Boolean.TRUE.equals(m.get("isCancelled"))) {
            return null;
        }
        String id = MiniJson.str(m.get("id"));
        Map<String, Object> s = MiniJson.obj(m.get("start"));
        Map<String, Object> e = MiniJson.obj(m.get("end"));
        String sd = MiniJson.str(s.get("dateTime"));
        String ed = MiniJson.str(e.get("dateTime"));
        if (id == null || sd == null || ed == null || sd.length() < 19 || ed.length() < 19) {
            return null;
        }
        boolean all = Boolean.TRUE.equals(m.get("isAllDay"));
        LocalDateTime st = localTime(sd, all);
        LocalDateTime en = localTime(ed, all);
        String subj = MiniJson.str(m.get("subject"));
        String loc = MiniJson.str(MiniJson.obj(m.get("location")).get("displayName"));
        return new OEvent(id, subj == null || subj.isEmpty() ? "(sin asunto)" : subj, st, en,
                all, loc == null ? "" : loc);
    }

    /** Graph devuelve UTC; las de todo el dia son fechas y no se mueven. */
    static LocalDateTime localTime(String iso, boolean allDay) {
        LocalDateTime t = LocalDateTime.parse(iso.substring(0, 19));
        if (allDay) {
            return t;
        }
        return t.atZone(ZoneOffset.UTC).withZoneSameInstant(ZoneId.systemDefault())
                .toLocalDateTime();
    }

    // ------------------------------------------------------------ red

    private static String enc(String v) {
        try {
            return URLEncoder.encode(v, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String get(String url) throws IOException {
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("Authorization", "Bearer " + accessToken());
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            if (code == 401 && attempt == 0) {
                st.put("access", "");
                c.disconnect();
                continue;
            }
            String body = read(code >= 400 ? c.getErrorStream() : c.getInputStream());
            c.disconnect();
            if (code >= 400) {
                throw new IOException("Graph " + code + ": " + body);
            }
            return body;
        }
        throw new AuthException("Sesion caducada");
    }

    private String post(String url, String form) throws IOException {
        String r = postAllowError(url, form);
        Map<String, Object> j = MiniJson.obj(MiniJson.parse(r));
        if (j.get("error") != null) {
            throw new AuthException(MiniJson.str(j.get("error_description")));
        }
        return r;
    }

    private String postAllowError(String url, String form) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        byte[] b = form.getBytes(StandardCharsets.UTF_8);
        try (OutputStream o = c.getOutputStream()) {
            o.write(b);
        }
        int code = c.getResponseCode();
        String body = read(code >= 400 ? c.getErrorStream() : c.getInputStream());
        c.disconnect();
        return body;
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) {
            return "{}";
        }
        try (InputStream i = in) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = i.read(buf)) > 0) {
                o.write(buf, 0, n);
            }
            return o.toString("UTF-8");
        }
    }
}
