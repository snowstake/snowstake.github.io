package io.github.surmofficial.snowstake;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.webkit.WebResourceResponse;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Keeps copies of the page's files for when there is no connection. The page decides which (offline.js) and hands over sets of them:
 * {"sets":[{"name","check","wifi","hours","files":[addresses]}]}. A set is downloaded again when its check file has changed, but not
 * sooner than so many hours after the last time. It takes the place of the earlier copy only once all of it has arrived, so the
 * files of a set always belong together.
 *
 * The base map is apart from that: its sets ("map-...") are downloaded only when the reader asks, at most 4 files at a time, and stay
 * until the reader deletes or refreshes them. What the reader asked for is written down, and goes on by itself after an interruption. OpenFreeMap asks for this, see docs/offline-app-plan.md.
 */
final class Keep {
    static final String[] FROM = {"https://snowstake.github.io/", "https://raw.githubusercontent.com/snowstake/snowstake.github.io/status/",
        "https://tiles.openfreemap.org/", "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/", "https://cdn.jsdelivr.net/npm/"};
    static final int OWN = 2;   // the first ones are our own
    static final int AT_ONCE = 4, ANY = 1, WIFI = 2, MAP = 3;
    static final long HOUR = 3600_000L, PATIENCE = 10 * 60_000L, LASTING = 72 * HOUR;   // how long the service waits for a connection; how long an unfinished request counts
    private static Keep only;

    final Context app;
    final File root;
    private JSONObject plan = new JSONObject();
    private String planText;
    private final List<JSONObject> asked = new ArrayList<>();   // sets of the base map that the reader just asked for
    private final Map<String, Copy> copies = new HashMap<>();
    private boolean busy, again, forced;
    private volatile boolean stop, over;                 // over: Android ended the service
    private final AtomicInteger held = new AtomicInteger(), fetched = new AtomicInteger();   // held: the service keeps the app awake for this
    private volatile String doing;                       // the set being downloaded
    private final AtomicInteger done = new AtomicInteger();
    private volatile int total;
    private final Map<String, String> trouble = new HashMap<>();

    /** One finished set on the phone */
    static final class Copy {
        final File dir;
        final String version, start;   // start: of the forecast the files belong to, as in the "?v=" of the page's requests
        final long at, bytes;
        final Set<String> none = new HashSet<>(), files = new HashSet<>();   // none: files that the site does not have, which has a meaning for the page
        Copy(File dir, JSONObject about) throws JSONException {
            this.dir = dir; version = about.getString("version"); start = about.optString("start"); at = about.getLong("at"); bytes = about.getLong("bytes");
            JSONArray a = about.getJSONArray("none"), b = about.getJSONArray("files");
            for (int i = 0; i < a.length(); i++) none.add(a.getString(i));
            for (int i = 0; i < b.length(); i++) files.add(b.getString(i));
        }
    }

    static synchronized Keep in(Context c) {
        if (only == null) only = new Keep(c.getApplicationContext());
        return only;
    }

    private Keep(Context app) {
        this.app = app;
        root = new File(app.getNoBackupFilesDir(), "keep");
        root.mkdirs();
        try { planText = read(new File(root, "plan.json")); plan = new JSONObject(planText); } catch (IOException | JSONException none) { }
        for (JSONObject set : sets()) load(set.optString("name"));
        File[] all = root.listFiles(File::isDirectory);
        if (all != null) for (File f : all) if (f.getName().startsWith("map-")) load(f.getName());
        try { JSONArray a = new JSONArray(read(new File(root, "asked.json"))); for (int i = 0; i < a.length(); i++) asked.add(a.getJSONObject(i)); } catch (IOException | JSONException none) { }
    }

    // ---- What the page asks

    /** Takes a new plan, drops the sets that are no longer in it, and starts. Throws when it is not a plan. */
    void plan(String text) throws JSONException, IOException {
        JSONObject next = new JSONObject(text);
        Set<String> names = new HashSet<>();
        JSONArray list = next.getJSONArray("sets");
        for (int i = 0; i < list.length(); i++) {
            JSONObject set = list.getJSONObject(i);
            String name = set.getString("name");
            if (!name.matches("[a-z]{1,20}") || !names.add(name)) throw new JSONException("name");
            place(root, set.getString("check"));
            JSONArray files = set.getJSONArray("files");
            for (int k = 0; k < files.length(); k++) place(root, files.getString(k));
        }
        synchronized (this) {
            if (text.equals(planText)) { begin(false); return; }
            planText = text;
            write(new File(root, "plan.json"), text);
            plan = next;
            trouble.clear();
            for (String name : new ArrayList<>(copies.keySet())) if (!names.contains(name) && !name.startsWith("map-")) copies.remove(name);
            stop = true;            // what is running belongs to the old plan
            if (busy) again = true;
        }
        schedule();
        begin(false);
    }

    /** Downloads sets of the base map: [{"name","version","most" (bytes),"files"}]. What is there of the same version stays. */
    void map(String text) throws JSONException, IOException {
        JSONArray list = new JSONArray(text);
        for (int i = 0; i < list.length(); i++) {
            JSONObject set = list.getJSONObject(i);
            if (!set.getString("name").matches("map-[a-z-]{1,30}") || !set.getString("version").matches("[A-Za-z0-9_]{1,40}")) throw new JSONException("name");
            JSONArray files = set.getJSONArray("files");
            for (int k = 0; k < files.length(); k++) place(root, files.getString(k));
        }
        synchronized (this) {
            NetworkCapabilities net = net();
            for (int i = 0; i < list.length(); i++) {
                JSONObject set = list.getJSONObject(i).put("asked", System.currentTimeMillis()).put("wifi", net != null && free(net));   // begun on Wi-Fi: it does not go on over a connection that costs
                for (int k = asked.size() - 1; k >= 0; k--) if (asked.get(k).optString("name").equals(set.getString("name"))) asked.remove(k);
                asked.add(set);
                trouble.remove(set.getString("name"));
            }
            note();
            if (busy) again = true;
        }
        later();
        begin(false);
    }

    /** Ends downloads of the base map that the reader no longer wants; what was there before stays */
    void unask(String start) {
        synchronized (this) {
            for (int i = asked.size() - 1; i >= 0; i--) if (asked.get(i).optString("name").startsWith(start)) asked.remove(i);
            note();
            if (doing != null && doing.startsWith("map-") && doing.startsWith(start)) { stop = true; again = true; }
        }
    }

    /** Writes down what the reader asked for, as Android can end the app at any time */
    private void note() {
        try { write(new File(root, "asked.json"), new JSONArray(asked).toString()); } catch (IOException full) { }
    }

    /** True while something the reader asked for is not there yet. After a few days it has to be asked for again */
    synchronized boolean waits() {
        for (int i = asked.size() - 1; i >= 0; i--) if (System.currentTimeMillis() - asked.get(i).optLong("asked") > LASTING) { trouble.put(asked.get(i).optString("name"), "network"); asked.remove(i); note(); }
        return !asked.isEmpty();
    }

    /** Deletes sets of the base map whose names start with this */
    void unmap(String start) {
        synchronized (this) {
            for (String name : new ArrayList<>(copies.keySet())) if (name.startsWith("map-") && name.startsWith(start)) copies.remove(name);
            for (int i = asked.size() - 1; i >= 0; i--) if (asked.get(i).optString("name").startsWith(start)) asked.remove(i);
            note();
            for (String name : new ArrayList<>(trouble.keySet())) if (name.startsWith("map-") && name.startsWith(start)) trouble.remove(name);
            if (doing != null && doing.startsWith("map-") && doing.startsWith(start)) { stop = true; again = true; }
        }
        new Thread(this::tidy).start();
    }

    JSONObject state() throws JSONException {
        JSONObject out = new JSONObject(), all = new JSONObject();
        NetworkCapabilities net = net();
        out.put("online", net != null).put("wifi", net != null && free(net)).put("doing", doing == null ? JSONObject.NULL : doing).put("done", done.get()).put("total", total);
        synchronized (this) {
            for (JSONObject set : sets()) {
                String name = set.getString("name");
                Copy copy = copies.get(name);
                JSONObject one = new JSONObject();
                if (copy != null) one.put("at", copy.at).put("bytes", copy.bytes);
                if (trouble.get(name) != null) one.put("trouble", trouble.get(name));
                all.put(name, one);
            }
            Set<String> maps = new HashSet<>(copies.keySet());
            maps.addAll(trouble.keySet());
            for (JSONObject set : asked) maps.add(set.optString("name"));
            for (String name : maps) if (name.startsWith("map-")) {
                Copy copy = copies.get(name);
                JSONObject one = new JSONObject();
                if (copy != null) one.put("at", copy.at).put("bytes", copy.bytes);
                if (trouble.get(name) != null) one.put("trouble", trouble.get(name));
                for (JSONObject set : asked) if (name.equals(set.optString("name"))) one.put("waiting", true).put("wifi", set.optBoolean("wifi"));
                all.put(name, one);
            }
        }
        return out.put("sets", all).put("free", root.getUsableSpace());
    }

    // ---- Serving

    /** The network when it reaches the internet, or null */
    NetworkCapabilities net() {
        ConnectivityManager m = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network n = m.getActiveNetwork();
        NetworkCapabilities c = n == null ? null : m.getNetworkCapabilities(n);
        return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ? c : null;
    }
    static boolean free(NetworkCapabilities c) { return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED); }

    /** The kept copy of an address, when there is no connection or the page asks for it with "kept"; null to go to the network.
     *  Without a connection the map shows a coarser tile in place of one that is not kept: for pictures after "not found", for
     *  roads only after another error, as "not found" means an empty tile there */
    WebResourceResponse answer(Uri to, String method) {
        if (!"GET".equals(method) || copies.isEmpty()) return null;
        String url = same(to.toString().replaceAll("[?#].*", ""));
        if (url.endsWith("/ski/")) url += "index.html";
        boolean ours = false;
        for (String f : FROM) ours |= url.startsWith(f);
        if (!ours || net() != null && !"1".equals(to.getQueryParameter("kept"))) return null;
        String of = url.endsWith(".bin") ? to.getQueryParameter("v") : null;
        Copy best = null;
        synchronized (this) {
            for (Copy c : copies.values()) if ((c.files.contains(url) || c.none.contains(url)) && (of == null || c.start.isEmpty() || of.startsWith(c.start)) && (best == null || c.at > best.at)) best = c;
        }
        if (best == null && (own(url) || net() != null)) return null;
        Map<String, String> head = new HashMap<>();
        head.put("Access-Control-Allow-Origin", "*");
        head.put("Cache-Control", "no-store");
        if (best != null) head.put("X-Kept", String.valueOf(best.at));
        if (best == null && url.endsWith(".pbf")) return new WebResourceResponse("text/plain", "utf-8", 504, "Not kept", head, new java.io.ByteArrayInputStream(new byte[0]));
        if (best == null || best.none.contains(url)) return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", head, new java.io.ByteArrayInputStream(new byte[0]));
        try { return new WebResourceResponse(type(url), text(url) ? "utf-8" : null, 200, "OK", head, new FileInputStream(place(best.dir, url))); }
        catch (IOException gone) { return null; }
    }
    static boolean text(String url) { return url.matches(".*\\.(html|js|json|css|webmanifest)"); }
    static String type(String url) {
        String end = url.substring(url.lastIndexOf('.') + 1);
        switch (end) {
            case "html": return "text/html";
            case "js": return "text/javascript";
            case "css": return "text/css";
            case "json": return "application/json";
            case "webmanifest": return "application/manifest+json";
            case "png": return "image/png";
            case "svg": return "image/svg+xml";
            default: return "application/octet-stream";
        }
    }

    // ---- Downloading

    /** Looks for new files every few hours, on the connection each set allows. Android picks the moment. */
    void schedule() {
        JobScheduler jobs = (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        boolean any = false, wifi = false;
        synchronized (this) { for (JSONObject set : sets()) if (set.optBoolean("wifi", true)) wifi = true; else any = true; }
        for (int id : new int[]{ANY, WIFI}) {
            if (!(id == ANY ? any : wifi)) { jobs.cancel(id); continue; }
            jobs.schedule(new JobInfo.Builder(id, new ComponentName(app, KeepJob.class)).setPeriodic(3 * HOUR).setPersisted(true)
                .setRequiredNetworkType(id == ANY ? JobInfo.NETWORK_TYPE_ANY : JobInfo.NETWORK_TYPE_UNMETERED).build());
        }
    }

    /** Goes on with what the reader asked for once there is a connection, also when the app was closed or the phone restarted */
    private void later() {
        boolean wifi = true;
        synchronized (this) { for (JSONObject set : asked) wifi &= set.optBoolean("wifi"); }
        ((JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE)).schedule(new JobInfo.Builder(MAP, new ComponentName(app, KeepJob.class)).setPersisted(true).setMinimumLatency(120_000)
            .setBackoffCriteria(60_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).setRequiredNetworkType(wifi ? JobInfo.NETWORK_TYPE_UNMETERED : JobInfo.NETWORK_TYPE_ANY).build());
    }

    /** Downloads while the app is on the screen. What the reader waits for gets a service, which Android lets run with the screen off. */
    void begin(boolean now) {
        boolean much = now || waits() && usable(false);
        synchronized (this) {
            if (now) { for (JSONObject set : asked) try { set.put("wifi", false); } catch (JSONException never) { } note(); }
            NetworkCapabilities net = net();
            for (JSONObject set : sets()) if (!copies.containsKey(set.optString("name")) && net != null && (free(net) || !set.optBoolean("wifi", true))) much = true;
        }
        if (now && waits()) later();
        if (!much) { start(false); return; }
        if (held.get() > 0 && !now) { start(false); return; }
        over = false;
        held.incrementAndGet();
        if (!KeepService.start(app, now)) { held.decrementAndGet(); start(now); }
    }
    /** The app is on the screen, and there may be a connection again */
    void resume() { if (held.get() == 0 && waits() && usable(false)) begin(false); }

    /** For the service: goes on until everything the reader waits for is there, through short interruptions. The rest is for the job, see later() */
    void finish(boolean now) {
        int idle = 0;
        try {
            for (boolean first = true; !over; first = false) {
                synchronized (this) { while (busy && !over) wait(500); }
                if (!first && !left()) return;
                int before = fetched.get();
                run(now);
                if (over || !left()) return;
                idle = fetched.get() > before ? 0 : idle + 1;
                long since = System.currentTimeMillis();
                if (usable(now)) {
                    if (idle >= 6) { giveUp(); return; }   // there is a connection, but the files do not come
                    for (long pause = Math.min(60_000, 3000L << idle); !over && System.currentTimeMillis() - since < pause; ) Thread.sleep(500);
                } else {
                    idle = 0;
                    while (!over && left() && !usable(now)) { if (System.currentTimeMillis() - since > PATIENCE) return; Thread.sleep(2000); }
                }
            }
        } catch (InterruptedException end) {
        } finally { held.decrementAndGet(); }
    }
    /** Something the reader waits for is not there: parts of the base map, or files that were never downloaded and failed now */
    private synchronized boolean left() {
        if (waits()) return true;
        for (JSONObject set : sets()) if (!copies.containsKey(set.optString("name")) && "network".equals(trouble.get(set.optString("name")))) return true;
        return false;
    }
    private boolean usable(boolean now) {
        NetworkCapabilities net = net();
        if (net == null) return false;
        if (now || free(net)) return true;
        synchronized (this) {
            for (JSONObject set : asked) if (!set.optBoolean("wifi")) return true;
            if (asked.isEmpty()) for (JSONObject set : sets()) if (!set.optBoolean("wifi", true) && !copies.containsKey(set.optString("name"))) return true;
        }
        return false;
    }
    private synchronized void giveUp() {
        for (JSONObject set : asked) trouble.put(set.optString("name"), "network");
        asked.clear();
        note();
    }

    /** What the service's notification says: a line, files done, files in all (0: waiting) */
    Object[] progress() {
        String name = doing;
        if (name != null) return new Object[]{name.startsWith("map-") ? "Downloading the base map" : "Downloading for offline use", done.get(), total};
        return new Object[]{net() == null ? "Waiting for a connection" : usable(false) ? "Downloading for offline use" : "Waiting for Wi-Fi", 0, 0};
    }

    void start(boolean now) { new Thread(() -> run(now)).start(); }
    /** Time is up for a job. A download that the service keeps going does not end with it */
    void stop() { if (held.get() == 0) stop = true; }
    /** Time is up for the service: the job goes on later */
    void end() { over = true; stop = true; }

    /** Downloads what is new. now: also over a connection that a set does not allow by itself, as the reader asked for it. False if some of it failed. */
    boolean run(boolean now) {
        synchronized (this) {
            if (busy) { if (now) { forced = again = true; } return true; }
            busy = true; stop = false;
        }
        boolean fine = true;
        try {
            while (true) {
                List<JSONObject> list;
                synchronized (this) { list = new ArrayList<>(asked); list.addAll(sets()); }
                for (JSONObject set : list) {
                    if (stop) break;
                    String name = set.optString("name");
                    NetworkCapabilities net = net();
                    if (net == null) { fine = false; break; }
                    boolean map = name.startsWith("map-");
                    if (!now && set.optBoolean("wifi", !map) && !free(net)) continue;
                    try { refresh(set, now); synchronized (this) { trouble.remove(name); if (asked.remove(set)) note(); } }
                    catch (IOException | JSONException e) {
                        fine = false;
                        boolean space = root.getUsableSpace() < 50_000_000;
                        if (!stop) synchronized (this) {
                            if (space && asked.remove(set)) note();
                            if (space || !map) trouble.put(name, space ? "space" : "network");   // the base map stays asked for, and goes on where it stopped
                        }
                    }
                }
                synchronized (this) {
                    if (again) { again = false; stop = false; now = forced; forced = false; continue; }
                    busy = false;
                    break;
                }
            }
        } finally { doing = null; synchronized (this) { busy = false; notifyAll(); } }
        tidy();
        return fine;
    }

    private void refresh(JSONObject set, boolean now) throws IOException, JSONException {
        String name = set.getString("name"), check = set.optString("check", null);
        long most = set.optLong("most", Long.MAX_VALUE);
        List<String> files = new ArrayList<>();
        JSONArray a = set.getJSONArray("files");
        for (int i = 0; i < a.length(); i++) files.add(a.getString(i));
        if (check != null && !files.contains(check)) files.add(check);
        Copy had;
        synchronized (this) { had = copies.get(name); }
        boolean whole = had != null && check != null;
        if (whole) for (String f : files) if (!had.files.contains(same(f)) && !had.none.contains(same(f))) { whole = false; break; }
        if (whole && !now && System.currentTimeMillis() - had.at < (set.optLong("hours", 12) - 3) * HOUR) return;
        for (int go = 0; ; go++) {
            String version = check == null ? set.getString("version") : version(check);
            if (whole && version.equals(had.version)) return;
            doing = name; done.set(0); total = files.size();
            File next = new File(root, name + "/" + version + "-new"), ready = new File(root, name + "/" + version + "-" + Long.toString(System.currentTimeMillis(), 36));
            Set<String> none = new HashSet<>(), left = new HashSet<>();   // left: over the limit of one download
            AtomicLong bytes = new AtomicLong();
            ExecutorService pool = Executors.newFixedThreadPool(AT_ONCE);
            try {
                List<Future<Boolean>> all = new ArrayList<>();
                Copy same = had != null && had.version.equals(version) ? had : null;   // the same forecast with more places: only those are missing
                for (String url : files) all.add(pool.submit(() -> {
                    File to = place(next, url);
                    boolean there = to.isFile();
                    if (!there && bytes.get() >= most) { synchronized (left) { left.add(url); } done.incrementAndGet(); return false; }
                    if (!there && same != null && same.files.contains(same(url))) {
                        File old = place(same.dir, url);
                        if (old.isFile()) { to.getParentFile().mkdirs(); Files.copy(old.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING); there = true; }
                    }
                    if (!there) there = fetch(url, version, to);
                    if (there) bytes.addAndGet(to.length());
                    done.incrementAndGet();
                    return there;
                }));
                for (int i = 0; i < all.size(); i++) {
                    try { if (!all.get(i).get()) none.add(files.get(i)); }
                    catch (InterruptedException | java.util.concurrent.ExecutionException e) { throw new IOException(files.get(i), e.getCause()); }
                }
            } finally {
                pool.shutdownNow();   // and none of them may still be writing when the next try begins
                try { pool.awaitTermination(60, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException end) { }
            }
            if (check != null && none.contains(check)) throw new IOException("no " + check);
            if (check != null && !version(check).equals(version)) { if (go == 2) throw new IOException("changing"); erase(next); continue; }   // a new forecast came in between
            files.removeAll(none);
            none.removeAll(left);
            String start = "";
            if (check != null && check.endsWith(".json")) try { start = new JSONObject(read(place(next, check))).optString("start"); } catch (JSONException list) { }
            JSONObject about = new JSONObject().put("version", version).put("start", start).put("at", System.currentTimeMillis()).put("bytes", bytes.get())
                .put("none", names(none)).put("files", names(files));
            write(new File(next, "about.json"), about.toString());
            if (stop) throw new IOException("stopped");
            if (!next.renameTo(ready)) throw new IOException("rename");
            write(new File(root, name + "/current"), ready.getName());
            synchronized (this) { copies.put(name, new Copy(ready, about)); }
            return;
        }
    }

    private static JSONArray names(Iterable<String> urls) { JSONArray a = new JSONArray(); for (String u : urls) a.put(same(u)); return a; }

    private String version(String check) throws IOException {
        try (InputStream in = open(check, String.valueOf(System.currentTimeMillis()))) {
            if (in == null) throw new IOException("no " + check);
            MessageDigest d = MessageDigest.getInstance("SHA-1");
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n);
            byte[] sum = d.digest();
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 8; i++) s.append(String.format("%02x", sum[i]));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException never) { throw new IOException(never); }
    }

    /** False when the site does not have it */
    private boolean fetch(String url, String version, File to) throws IOException {
        for (int go = 0; ; go++) {
            if (stop) throw new IOException("stopped");
            try (InputStream in = open(url, version)) {
                if (in == null) return false;
                to.getParentFile().mkdirs();
                File part = new File(to.getPath() + ".part");
                try (OutputStream out = new FileOutputStream(part)) {
                    byte[] b = new byte[16384];
                    for (int n; (n = in.read(b)) > 0; ) { if (stop || Thread.currentThread().isInterrupted()) throw new IOException("stopped"); out.write(b, 0, n); }
                }
                if (!part.renameTo(to)) throw new IOException("rename");
                fetched.incrementAndGet();
                return true;
            } catch (IOException e) {
                if (go == 3 || stop) throw e;
                try { Thread.sleep(1000L << go); } catch (InterruptedException i) { throw new IOException(i); }
            }
        }
    }

    private InputStream open(String url, String version) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(own(url) ? url.replaceAll("index\\.html$", "") + "?v=" + version : url).openConnection();
        c.setConnectTimeout(20_000); c.setReadTimeout(30_000); c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "SnowStake-Android");
        int code = c.getResponseCode();
        if (code == 404) { c.disconnect(); return null; }
        if (code != 200) { c.disconnect(); throw new IOException(url + " " + code); }
        return c.getInputStream();
    }

    // ---- Files

    private List<JSONObject> sets() {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = plan.optJSONArray("sets");
        for (int i = 0; a != null && i < a.length(); i++) out.add(a.optJSONObject(i));
        return out;
    }

    static boolean own(String url) { for (int i = 0; i < OWN; i++) if (url.startsWith(FROM[i])) return true; return false; }

    /** The name an address is kept under. OpenFreeMap's tiles have their date in it, and regions downloaded on different days fit together */
    static String same(String url) {
        if (!url.startsWith(FROM[2])) return url;
        return url.equals(FROM[2] + "planet") ? FROM[2] + "planet.json" : url.replaceFirst("/planet/[^/]+/(?=\\d+/\\d+/\\d+\\.pbf$)", "/planet/kept/");
    }

    /** Where an address is kept below a folder. Only addresses of the page, and never outside the folder. */
    static File place(File dir, String address) throws IOException {
        String url = same(address);
        for (int i = 0; i < FROM.length; i++) if (url.startsWith(FROM[i])) {
            String path = url.substring(FROM[i].length());
            if (path.matches("[A-Za-z0-9_@][A-Za-z0-9_.@%/-]*") && !path.contains("..") && !path.contains("//") && !path.endsWith("/")) return new File(dir, i + "/" + path);
        }
        throw new IOException("not kept: " + url);
    }

    private void load(String name) {
        try {
            File dir = new File(root, name + "/" + read(new File(root, name + "/current")));
            copies.put(name, new Copy(dir, new JSONObject(read(new File(dir, "about.json")))));
        } catch (IOException | JSONException none) { }
    }

    /** Deletes copies that were replaced, sets that are gone, and unfinished downloads of older forecasts */
    private void tidy() {
        synchronized (this) {
            if (busy) return;
            Set<String> names = new HashSet<>();
            for (JSONObject set : sets()) names.add(set.optString("name"));
            for (JSONObject set : asked) names.add(set.optString("name"));
            File[] all = root.listFiles(File::isDirectory);
            if (all == null) return;
            for (File dir : all) {
                if (dir.getName().startsWith("map-") ? !copies.containsKey(dir.getName()) && !trouble.containsKey(dir.getName()) && !names.contains(dir.getName()) : !names.contains(dir.getName())) { erase(dir); continue; }
                Copy copy = copies.get(dir.getName());
                File newest = null;
                File[] inside = dir.listFiles(File::isDirectory);
                if (inside == null) continue;
                for (File f : inside) if (f.getName().endsWith("-new") && (newest == null || f.lastModified() > newest.lastModified())) newest = f;
                for (File f : inside) if (!f.equals(newest) && (copy == null || !f.equals(copy.dir))) erase(f);
            }
        }
    }

    static void erase(File f) {
        File[] inside = f.listFiles();
        if (inside != null) for (File i : inside) erase(i);
        f.delete();
    }
    static String read(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }
    static void write(File f, String text) throws IOException {
        f.getParentFile().mkdirs();
        File part = new File(f.getPath() + ".part");
        Files.write(part.toPath(), text.getBytes(StandardCharsets.UTF_8));
        Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
