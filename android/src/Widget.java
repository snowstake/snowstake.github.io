package io.github.surmofficial.snowstake;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.format.DateFormat;
import android.text.style.StyleSpan;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;

/** A small version of the page's table for the home screen. Where it is narrow, only the next 72 hours */
public class Widget extends AppWidgetProvider {
    static final int WIDE = 270;   // dp from which all four amounts fit
    static final int[] CELLS = {R.id.a, R.id.b, R.id.c, R.id.d};
    static final String[] HEADS = {"Last\n24 h", "Next\n24 h", "Next\n72 h", "Next\n7 days"};

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] widgets) {
        PendingResult wait = goAsync();
        WidgetData.WORK.execute(() -> { try { WidgetData d = new WidgetData(c); d.schedule(); draw(c); } finally { wait.finish(); } });
    }
    @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int widget, Bundle sizes) {
        PendingResult wait = goAsync();
        WidgetData.WORK.execute(() -> { try { draw(c); } finally { wait.finish(); } });
    }
    @Override public void onDeleted(Context c, int[] widgets) { WidgetData d = new WidgetData(c); for (int w : widgets) d.forget(w); }
    @Override public void onDisabled(Context c) { new WidgetData(c).schedule(); }

    static void draw(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        WidgetData data = new WidgetData(c);
        for (int w : WidgetData.all(c)) {
            Bundle o = m.getAppWidgetOptions(w);
            List<WidgetData.Place> places = data.show(w, System.currentTimeMillis());
            ArrayList<SizeF> sizes = Build.VERSION.SDK_INT >= 31 ? o.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES) : null;
            if (sizes != null && !sizes.isEmpty() && sizes.size() <= 8) {
                Map<SizeF, RemoteViews> each = new HashMap<>();
                for (SizeF s : sizes) each.put(s, views(c, data, w, places, s.getWidth(), s.getHeight()));
                m.updateAppWidget(w, new RemoteViews(each));
            } else m.updateAppWidget(w, new RemoteViews(   // sideways, upright
                views(c, data, w, places, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 300), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 110)),
                views(c, data, w, places, o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 300), o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 110))));
        }
    }

    static RemoteViews views(Context c, WidgetData data, int widget, List<WidgetData.Place> places, float width, float height) {
        float text = Math.max(1, c.getResources().getConfiguration().fontScale);
        boolean wide = width >= WIDE * text, cm = data.cm();
        JSONObject choice = data.choice(widget), list = data.list(choice.optString("list"));
        String key = list == null ? "" : list.optString("key"), level = choice.optString("level", "base");
        RemoteViews all = new RemoteViews(c.getPackageName(), R.layout.widget);
        all.setOnClickPendingIntent(android.R.id.background, open(c, widget, key, ""));
        all.setTextViewText(R.id.title, list == null ? "Snow Stake" : list.optString("name"));
        all.removeAllViews(R.id.rows);
        if (places.isEmpty()) {
            all.setTextViewText(R.id.note, list == null ? "Open Snow Stake once to load your lists." : "This list has no ski areas.");
            all.setViewVisibility(R.id.note, View.VISIBLE);
            return all;
        }
        all.setViewVisibility(R.id.note, View.GONE);
        long checked = data.kept.getLong("checked", 0);
        String when = checked == 0 ? "" : DateFormat.format(System.currentTimeMillis() - checked > 20 * Amounts.HOUR ? "EEE" : DateFormat.is24HourFormat(c) ? "H:mm" : "h:mm a", new Date(checked)).toString();
        String side = ("upper".equals(level) ? "Top" : "middle".equals(level) ? "Middle" : "Base") + (cm ? ", cm" : "");
        all.setTextViewText(R.id.when, wide ? when : "");

        int layout = wide ? R.layout.widget_row : R.layout.widget_row_small;
        RemoteViews head = new RemoteViews(c.getPackageName(), wide ? R.layout.widget_head : R.layout.widget_head_small);
        head.setTextViewText(R.id.name, wide || when.isEmpty() ? side : side + ", " + when);
        if (wide) for (int i = 0; i < CELLS.length; i++) head.setTextViewText(CELLS[i], HEADS[i]);
        else head.setTextViewText(R.id.c, "72 h");
        all.addView(R.id.rows, head);

        int fit = Math.max(1, (int) ((height - 20 - (wide ? 52 : 40) * text) / (24 * text)));
        List<WidgetData.Place> shown = places.subList(0, Math.min(fit, places.size()));
        double[] most = new double[CELLS.length];
        for (WidgetData.Place p : shown) for (int i = 0; p.amounts != null && i < most.length; i++) if (p.amounts[i] > most[i]) most[i] = p.amounts[i];
        for (WidgetData.Place p : shown) {
            RemoteViews row = new RemoteViews(c.getPackageName(), layout);
            row.setTextViewText(R.id.name, p.name);
            for (int i = 0; i < CELLS.length; i++) {
                if (!wide && CELLS[i] != R.id.c) continue;
                String s = p.amounts == null ? "\u2013" : Amounts.text(p.amounts[i], cm);
                SpannableString said = new SpannableString(s);
                if (p.amounts != null && shown.size() > 1 && most[i] >= .1 && s.equals(Amounts.text(most[i], cm))) said.setSpan(new StyleSpan(Typeface.BOLD), 0, s.length(), 0);
                row.setTextViewText(CELLS[i], said);
            }
            row.setOnClickPendingIntent(R.id.row, open(c, widget, key, p.id));
            all.addView(R.id.rows, row);
        }
        return all;
    }

    /** Opens the app at a place, or at the table with the list. The address only keeps the intents apart and says where to go */
    static PendingIntent open(Context c, int widget, String list, String place) {
        Uri to = new Uri.Builder().scheme("snowstake").authority("widget").appendQueryParameter("w", String.valueOf(widget))
            .appendQueryParameter("list", list).appendQueryParameter("place", place).build();
        return PendingIntent.getActivity(c, 0, new Intent(Intent.ACTION_VIEW, to, c, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
