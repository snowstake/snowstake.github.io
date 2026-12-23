package io.github.surmofficial.snowstake;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Asks what a widget shows, when it is added and later from the widget's own menu */
public class WidgetSetup extends Activity {
    static final String[] LEVELS = {"base", "middle", "upper"}, SIDES = {"Base", "Middle", "Top"};
    int widget;
    WidgetData data;
    LinearLayout box, ticks;
    final Map<String, String> picked = new LinkedHashMap<>();   // the ticked places in the order they were ticked: id, name
    String list = "";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        widget = getIntent().getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        setResult(RESULT_CANCELED, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget));
        if (widget == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return; }
        data = new WidgetData(this);
        ScrollView all = new ScrollView(this);
        LinearLayout whole = new LinearLayout(this);   // the places scroll, Save stays at the bottom
        whole.setOrientation(LinearLayout.VERTICAL);
        whole.setFitsSystemWindows(true);
        whole.addView(all, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(6), pad, pad);
        all.addView(box);
        setContentView(whole);

        JSONArray lists = data.lists();
        if (lists.length() == 0) {
            text("Open Snow Stake once to load your lists, then add the widget again.", 16);
            button(box, "Open Snow Stake", v -> { startActivity(new Intent(this, Main.class)); finish(); });
            return;
        }
        JSONObject was = data.choice(widget);
        list = was.optString("list");
        for (WidgetData.Place p : WidgetData.places(was)) picked.put(p.id, p.name);

        List<String> names = new ArrayList<>();
        int at = 0;
        for (int i = 0; i < lists.length(); i++) { names.add(lists.optJSONObject(i).optString("name")); if (lists.optJSONObject(i).optString("key").equals(list)) at = i; }
        text("List", 14);
        Spinner which = new Spinner(this);
        ArrayAdapter<String> choices = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        which.setAdapter(choices);
        which.setSelection(at);
        which.setContentDescription("List");
        box.addView(which, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        RadioGroup level = choose("Elevation", SIDES, java.util.Arrays.asList(LEVELS).indexOf(was.optString("level", "base")));
        RadioGroup order = choose("Order", new String[]{"As in the list", "Most snow first"}, was.optBoolean("most") ? 1 : 0);
        LinearLayout below = new LinearLayout(this);
        below.setPadding(pad, dp(6), pad, dp(10));
        whole.addView(below);
        button(below, "Save", v -> save(LEVELS[level.getCheckedRadioButtonId()], order.getCheckedRadioButtonId() == 1));
        text("Places", 14);
        text("Up to " + WidgetData.MOST + ". Tick none to follow the top of the list.", 14);
        ticks = new LinearLayout(this);
        ticks.setOrientation(LinearLayout.VERTICAL);
        box.addView(ticks);
        which.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> a, View v, int i, long id) {
                String key = lists.optJSONObject(i).optString("key");
                if (!key.equals(list)) picked.clear();
                list = key;
                fill(WidgetData.places(lists.optJSONObject(i)));
            }
            @Override public void onNothingSelected(AdapterView<?> a) { }
        });
    }

    void fill(List<WidgetData.Place> places) {
        ticks.removeAllViews();
        for (WidgetData.Place p : places) {
            CheckBox b = new CheckBox(this);
            b.setText(p.name);
            b.setMinHeight(dp(48));
            b.setChecked(picked.containsKey(p.id));
            b.setOnCheckedChangeListener((v, on) -> {
                if (!on) picked.remove(p.id);
                else if (picked.size() < WidgetData.MOST) picked.put(p.id, p.name);
                else { b.setChecked(false); Toast.makeText(this, "Up to " + WidgetData.MOST + " places", Toast.LENGTH_SHORT).show(); }
            });
            ticks.addView(b);
        }
        if (places.isEmpty()) { TextView none = new TextView(this); none.setText("This list has no ski areas."); ticks.addView(none); }
    }

    void save(String level, boolean most) {
        // In the order of the list. Ticked places that have left it since come last
        JSONArray places = new JSONArray();
        for (WidgetData.Place p : WidgetData.places(data.list(list))) if (picked.remove(p.id) != null) places.put(new JSONArray().put(p.id).put(p.name));
        for (Map.Entry<String, String> p : picked.entrySet()) places.put(new JSONArray().put(p.getKey()).put(p.getValue()));
        try { data.choose(widget, new JSONObject().put("list", list).put("places", places).put("level", level).put("most", most)); } catch (JSONException never) { return; }
        WidgetData.WORK.execute(() -> { data.schedule(); Widget.draw(data.app); data.refresh(); });
        setResult(RESULT_OK, new Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget));
        finish();
    }

    int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    void text(String s, int size) { TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setPadding(0, dp(10), 0, dp(4)); box.addView(t); }
    void button(LinearLayout in, String s, View.OnClickListener act) { Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setOnClickListener(act); in.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52))); }
    RadioGroup choose(String name, String[] of, int on) {
        text(name, 14);
        RadioGroup g = new RadioGroup(this);
        g.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < of.length; i++) { RadioButton b = new RadioButton(this); b.setId(i); b.setText(of[i]); b.setMinHeight(dp(48)); b.setPadding(0, 0, dp(16), 0); g.addView(b); }
        g.check(Math.max(0, on));
        box.addView(g);
        return g;
    }
}
