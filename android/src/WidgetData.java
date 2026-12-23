package io.github.surmofficial.snowstake;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** What the widgets show: the lists, which the page hands over, what was chosen for each widget, and one small forecast file for each place */
final class WidgetData {
    static final int EVERY = 11, MOST = 8;   // the job's number; the most places on one widget
    static final int[] HOURS = {-24, 24, 72, 168};
    static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    static final class Place {
        final String id, name;
        double[] amounts;   // for HOURS; null before the forecast is there
        Place(String id, String name) { this.id = id; this.name = name; }
    }

    final Context app;
    final SharedPreferences kept;
    final File root;

    WidgetData(Context any) {
        app = any.getApplicationContext();
        kept = app.getSharedPreferences("widget", Context.MODE_PRIVATE);
        root = new File(app.getNoBackupFilesDir(), "widget");
    }

    static int[] all(Context c) { return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, Widget.class)); }

    // ---- The lists: {"cm":false,"lists":[{"key","name","places":[[id,name]]}]}

    JSONObject page() { try { return new JSONObject(kept.getString("page", "{}")); } catch (JSONException e) { return new JSONObject(); } }
    boolean cm() { return page().optBoolean("cm"); }
    JSONArray lists() { JSONArray l = page().optJSONArray("lists"); return l == null ? new JSONArray() : l; }

    static List<Place> places(JSONObject list) {
        List<Place> out = new ArrayList<>();
        JSONArray a = list == null ? null : list.optJSONArray("places");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONArray p = a.optJSONArray(i);
            if (p != null && p.optString(0).matches("[0-9a-f]{10}")) out.add(new Place(p.optString(0), p.optString(1)));
        }
        return out;
    }

    /** The list a widget follows, or the first one when it is gone */
    JSONObject list(String key) {
        JSONArray l = lists();
        for (int i = 0; i < l.length(); i++) if (l.optJSONObject(i).optString("key").equals(key)) return l.optJSONObject(i);
        return l.optJSONObject(0);
    }

    // ---- What was chosen: {"list":key,"places":[[id,name]],"level":"base","most":false}. No places: the top of the list

    JSONObject choice(int widget) { try { return new JSONObject(kept.getString("w" + widget, "{}")); } catch (JSONException e) { return new JSONObject(); } }
    void choose(int widget, JSONObject choice) { kept.edit().putString("w" + widget, choice.toString()).apply(); }
    void forget(int widget) { kept.edit().remove("w" + widget).apply(); }

    /** The places of a widget with their amounts now, in the order to show them */
    List<Place> show(int widget, long now) {
        JSONObject choice = choice(widget);
        List<Place> out = places(choice);
        if (out.isEmpty()) out = places(list(choice.optString("list")));
        // The deepest places of the whole list would need all its forecasts, so it is the first ones of the list that are put in order
        if (out.size() > MOST) out = new ArrayList<>(out.subList(0, MOST));
        for (Place p : out) p.amounts = amounts(p.id, choice.optString("level", "base"), now);
        if (choice.optBoolean("most")) Collections.sort(out, (a, b) -> Double.compare(by(b), by(a)));
        return out;
    }
    private static double by(Place p) { return p.amounts == null || Double.isNaN(p.amounts[2]) ? -1 : p.amounts[2]; }   // the next 72 hours, the one column that always shows

    double[] amounts(String id, String level, long now) {
        try {
            JSONObject d = new JSONObject(Keep.read(new File(root, id + ".json"))), l = d.getJSONObject("levels").getJSONObject(level), timing = l.optJSONObject("timing");
            long start = OffsetDateTime.parse(d.getString("start")).toInstant().toEpochMilli();
            double[] best = numbers(l.getJSONArray("best")), past = null, out = new double[HOURS.length];
            Object in = d.optJSONObject("past") == null ? null : d.getJSONObject("past").opt("in");   // one row at a spot, or one for each elevation
            if (in instanceof JSONObject) in = ((JSONObject) in).opt(level);
            if (in instanceof JSONArray) past = numbers((JSONArray) in);
            int[][] curves = null;
            JSONArray c = timing == null ? null : timing.optJSONArray("best");
            if (c != null) {
                curves = new int[c.length()][];
                for (int i = 0; i < curves.length; i++) {
                    JSONArray one = c.optJSONArray(i);
                    if (one == null) continue;
                    curves[i] = new int[one.length()];
                    for (int k = 0; k < curves[i].length; k++) curves[i][k] = one.getInt(k);
                }
            }
            for (int i = 0; i < out.length; i++)
                out[i] = HOURS[i] < 0 ? Amounts.last(past, best, start, curves, now, -HOURS[i]) : Amounts.next(best, start, curves, now, HOURS[i]);
            return out;
        } catch (IOException | JSONException | RuntimeException none) { return null; }
    }
    private static double[] numbers(JSONArray a) throws JSONException {
        double[] out = new double[a.length()];
        for (int i = 0; i < out.length; i++) out[i] = a.getDouble(i);
        return out;
    }

    // ---- The forecasts

    /** Android runs it about every hour, when there is a connection, for as long as there is a widget */
    void schedule() {
        JobScheduler jobs = (JobScheduler) app.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (all(app).length == 0) { jobs.cancel(EVERY); return; }
        if (jobs.getPendingJob(EVERY) == null)
            jobs.schedule(new JobInfo.Builder(EVERY, new ComponentName(app, WidgetJob.class)).setPeriodic(Amounts.HOUR)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build());
    }

    /** Gets the forecasts of all places on widgets that have changed, and draws the widgets. False when one could not be had */
    synchronized boolean refresh() {
        Set<String> want = new HashSet<>();
        long now = System.currentTimeMillis();
        for (int w : all(app)) for (Place p : show(w, now)) want.add(p.id);
        boolean fine = true;
        for (String id : want) try { get(id); } catch (IOException e) { fine = false; }
        File[] there = root.listFiles();
        if (fine && there != null) for (File f : there) if (!want.contains(f.getName().replaceAll("\\..*", ""))) f.delete();
        if (fine && !want.isEmpty()) kept.edit().putLong("checked", System.currentTimeMillis()).apply();
        Widget.draw(app);
        return fine;
    }

    private void get(String id) throws IOException {
        File file = new File(root, id + ".json"), tag = new File(root, id + ".tag");
        HttpURLConnection c = (HttpURLConnection) new URL(Main.HOME + "data/" + id + ".json").openConnection();
        c.setConnectTimeout(20_000); c.setReadTimeout(30_000); c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "SnowStake-Android");
        if (file.exists() && tag.exists()) c.setRequestProperty("If-None-Match", Keep.read(tag));   // the same forecast is not sent again
        try {
            int code = c.getResponseCode();
            if (code == 304) return;
            if (code == 404) { file.delete(); tag.delete(); return; }   // no longer a place
            if (code != 200) throw new IOException(id + " " + code);
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] some = new byte[8192];
                for (int n; (n = in.read(some)) > 0; ) { all.write(some, 0, n); if (all.size() > 1_000_000) throw new IOException("too large"); }
            }
            String text = new String(all.toByteArray(), StandardCharsets.UTF_8);
            try { new JSONObject(text).getJSONObject("levels"); } catch (JSONException e) { throw new IOException(e); }   // such as the sign-in page of a network
            tag.delete();
            Keep.write(file, text);
            if (c.getHeaderField("ETag") != null) Keep.write(tag, c.getHeaderField("ETag"));
        } finally { c.disconnect(); }
    }
}
