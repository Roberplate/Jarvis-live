package com.myjarvis.live;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements RecognitionListener {

    private static final String MODEL = "gemini-3.8-flash";
    private static final int BG = Color.rgb(5, 5, 18);
    private static final int CARD = Color.rgb(17, 18, 44);
    private static final int LINE = Color.rgb(62, 58, 140);
    private static final int BLUE = Color.rgb(74, 128, 255);
    private static final int PURPLE = Color.rgb(140, 82, 255);
    private static final int CYAN = Color.rgb(70, 200, 255);
    private static final int SOFT = Color.rgb(170, 172, 205);

    private static final int HOME = 0, CHAT = 1, HISTORY = 2, EXPLORE = 3, SETTINGS = 4;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final JSONArray history = new JSONArray();
    private final Runnable relisten = new Runnable() {
        @Override public void run() { listen(); }
    };
    private JSONArray messages = new JSONArray();
    private SharedPreferences prefs;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;

    private FrameLayout root, page;
    private View listening, drawer, splash, typing;
    private OrbView orb;
    private TextView status, caption;
    private LinearLayout chat;
    private ScrollView scroll;
    private EditText input;
    private int screen = HOME;
    private boolean live = false;
    private int silences = 0;
    private int turn = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("jarvis", MODE_PRIVATE);
        try {
            messages = new JSONArray(prefs.getString("chat", "[]"));
        } catch (Exception e) {
            messages = new JSONArray();
        }
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        root = new FrameLayout(this);
        root.addView(new SpaceView(this, prefs.getBoolean("effects", true)), full());
        page = new FrameLayout(this);
        root.addView(page, full());
        setContentView(root);
        open(HOME);
        showSplash();

        tts = new TextToSpeech(this, s -> {
            if (s != TextToSpeech.SUCCESS) return;
            tts.setLanguage(new Locale("en", "IN"));
            tts.setSpeechRate(prefs.getFloat("rate", 1f));
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) {
                    ui.post(() -> { if (live) show(OrbView.SPEAKING, "Speaking..."); });
                }
                @Override public void onDone(String id) { ui.post(() -> finished()); }
                @Override public void onError(String id) { ui.post(() -> finished()); }
                @Override public void onRangeStart(String id, int a, int z, int f) {
                    ui.post(() -> { if (orb != null) orb.kick(0.8f); });
                }
            });
        });
    }

    // ---------- building blocks ----------

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private FrameLayout.LayoutParams full() {
        return new FrameLayout.LayoutParams(-1, -1);
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout.LayoutParams wide(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top);
        return p;
    }

    private TextView label(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private TextView centred(String s, int size, int color) {
        TextView t = label(s, size, color);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private GradientDrawable box(int fill, int stroke, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private GradientDrawable glow(int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.rgb(35, 60, 170), Color.rgb(85, 40, 170)});
        g.setCornerRadius(dp(radius));
        g.setStroke(dp(1), BLUE);
        return g;
    }

    private View logo(int size) {
        int id = getResources().getIdentifier("logo", "drawable", getPackageName());
        if (id == 0) {
            TextView j = centred("J", size / 2, CYAN);
            j.setBackground(box(CARD, CYAN, size));
            j.setTypeface(Typeface.DEFAULT_BOLD);
            return j;
        }
        ImageView v = new ImageView(this);
        v.setImageResource(id);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) {
                o.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        v.setClipToOutline(true);
        return v;
    }

    private LinearLayout.LayoutParams square(int size) {
        return new LinearLayout.LayoutParams(dp(size), dp(size));
    }

    private TextView icon(String s, View.OnClickListener click) {
        TextView t = centred(s, 22, Color.WHITE);
        t.setOnClickListener(click);
        t.setMinWidth(dp(44));
        t.setMinHeight(dp(44));
        return t;
    }

    private LinearLayout header(String title) {
        LinearLayout h = row();
        h.addView(icon("\u2190", v -> open(HOME)));
        h.addView(centred(title, 19, Color.WHITE), new LinearLayout.LayoutParams(0, -2, 1));
        h.addView(logo(40), square(40));
        return h;
    }

    // ---------- screens ----------

    private void open(int which) {
        closeDrawer();
        hideKeyboard();
        screen = which;
        chat = null;
        scroll = null;
        input = null;
        typing = null;
        page.removeAllViews();
        LinearLayout v = column();
        v.setPadding(dp(14), dp(8), dp(14), dp(10));
        if (which == HOME) home(v);
        else if (which == CHAT) chatScreen(v);
        else if (which == HISTORY) historyScreen(v);
        else if (which == EXPLORE) exploreScreen(v);
        else settingsScreen(v);
        page.addView(v, full());
    }

    private void home(LinearLayout v) {
        LinearLayout top = row();
        top.addView(icon("\u2630", x -> openDrawer()));
        top.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        top.addView(icon("\u2699", x -> open(SETTINGS)));
        v.addView(top);

        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String hello = hour < 12 ? "Good morning" : hour < 17 ? "Good afternoon" : "Good evening";
        String name = prefs.getString("name", "");
        if (!name.isEmpty()) hello += ", " + name;
        v.addView(centred(hello + ".", 22, Color.WHITE), wide(0));
        v.addView(centred("What can I do for you today?", 14, SOFT), wide(4));

        FrameLayout planet = new FrameLayout(this);
        planet.addView(new PlanetView(this), full());
        planet.addView(logo(92), new FrameLayout.LayoutParams(dp(92), dp(92), Gravity.CENTER));
        v.addView(planet, new LinearLayout.LayoutParams(-1, 0, 1));

        String[][] tiles = {
                {"\uD83D\uDCAC", "Chat\nwith Jarvis"}, {"\u26A1", "Run a\nTask"}, {"\uD83C\uDF10", "Search\nthe Web"},
                {"\u2728", "Create\nSomething"}, {"\uD83D\uDCA1", "Explain\nAnything"}, {"\u2022\u2022\u2022", "More"}};
        String[] starts = {"", "Open ", "Search the web for ", "Create ", "Explain ", null};
        for (int r = 0; r < 2; r++) {
            LinearLayout line = row();
            for (int i = r * 3; i < r * 3 + 3; i++) {
                TextView t = centred(tiles[i][0] + "\n" + tiles[i][1], 12, Color.WHITE);
                t.setBackground(box(CARD, LINE, 16));
                final String start = starts[i];
                t.setOnClickListener(x -> {
                    if (start == null) open(EXPLORE);
                    else write(start);
                });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(78), 1);
                p.setMargins(dp(4), dp(4), dp(4), dp(4));
                line.addView(t, p);
            }
            v.addView(line);
        }

        FrameLayout talk = new FrameLayout(this);
        talk.addView(new WaveView(this), full());
        talk.addView(new MicView(this), new FrameLayout.LayoutParams(dp(96), dp(96), Gravity.CENTER));
        talk.setOnClickListener(x -> toggle());
        v.addView(talk, new LinearLayout.LayoutParams(-1, dp(104)));
        v.addView(centred("Tap to speak", 12, SOFT), wide(0));

        LinearLayout nav = row();
        nav.setBackground(box(CARD, LINE, 22));
        String[] names = {"\u2302\nHome", "\u25F7\nHistory", "\u2609\nExplore", "\u263A\nProfile"};
        int[] goes = {HOME, HISTORY, EXPLORE, SETTINGS};
        for (int i = 0; i < 4; i++) {
            final int go = goes[i];
            TextView t = centred(names[i], 12, i == 0 ? CYAN : SOFT);
            t.setPadding(0, dp(6), 0, dp(6));
            t.setOnClickListener(x -> open(go));
            nav.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        }
        v.addView(nav, wide(8));
    }

    private void write(String start) {
        open(CHAT);
        input.setText(start);
        input.setSelection(input.length());
        input.requestFocus();
        input.postDelayed(() -> {
            InputMethodManager m = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (input != null) m.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        }, 200);
    }

    private void hideKeyboard() {
        InputMethodManager m = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        m.hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    private void chatScreen(LinearLayout v) {
        v.addView(header("Jarvis"));
        chat = column();
        scroll = new ScrollView(this);
        scroll.addView(chat);
        v.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        for (int i = 0; i < messages.length(); i++) addBubble(messages.optJSONObject(i));

        LinearLayout bar = row();
        bar.addView(icon("\uD83C\uDF99", x -> toggle()));
        input = new EditText(this);
        input.setHint("Type a message...");
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(SOFT);
        input.setBackground(box(CARD, LINE, 24));
        input.setPadding(dp(16), dp(12), dp(16), dp(12));
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setOnEditorActionListener((a, id, e) -> {
            typed();
            return true;
        });
        bar.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        TextView send = centred("\u27A4", 20, Color.WHITE);
        send.setBackground(glow(24));
        send.setOnClickListener(x -> typed());
        LinearLayout.LayoutParams sp = square(48);
        sp.leftMargin = dp(8);
        bar.addView(send, sp);
        v.addView(bar, wide(8));
    }

    private void addBubble(final JSONObject m) {
        if (chat == null || m == null) return;
        final String s = m.optString("t");
        boolean mine = m.optBoolean("mine");
        TextView t = label(s, 16, Color.WHITE);
        t.setBackground(mine ? glow(18) : box(CARD, LINE, 18));
        t.setPadding(dp(14), dp(10), dp(14), dp(10));
        t.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 4 / 5);
        t.setTextIsSelectable(true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.gravity = mine ? Gravity.END : Gravity.START;
        p.topMargin = dp(10);
        chat.addView(t, p);
        if (!mine) {
            LinearLayout tools = row();
            tools.addView(icon("\uD83D\uDD0A", x -> {
                if (!live && tts != null) tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "again");
            }));
            tools.addView(icon("\u29C9", x -> {
                ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                        .setPrimaryClip(ClipData.newPlainText("Jarvis", s));
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
            }));
            final TextView star = icon(m.optBoolean("star") ? "\u2605" : "\u2606", null);
            star.setOnClickListener(x -> {
                try {
                    m.put("star", !m.optBoolean("star"));
                } catch (Exception ignored) { }
                star.setText(m.optBoolean("star") ? "\u2605" : "\u2606");
                save();
            });
            tools.addView(star);
            chat.addView(tools);
        }
        scroll.post(() -> { if (scroll != null) scroll.fullScroll(View.FOCUS_DOWN); });
    }

    private void bubble(String s, boolean mine) {
        try {
            JSONObject m = new JSONObject().put("t", s).put("mine", mine);
            messages.put(m);
            while (messages.length() > 60) messages.remove(0);
            save();
            addBubble(m);
        } catch (Exception ignored) { }
        if (caption != null) caption.setText(s);
    }

    private void save() {
        prefs.edit().putString("chat", messages.toString()).apply();
    }

    private LinearLayout list(LinearLayout v, String title) {
        v.addView(header(title));
        LinearLayout items = column();
        ScrollView s = new ScrollView(this);
        s.addView(items);
        v.addView(s, new LinearLayout.LayoutParams(-1, 0, 1));
        return items;
    }

    private void card(LinearLayout items, String symbol, String title, String sub, View.OnClickListener click) {
        LinearLayout c = row();
        c.setBackground(box(CARD, LINE, 16));
        c.setPadding(dp(12), dp(12), dp(14), dp(12));
        c.addView(centred(symbol, 20, CYAN), square(40));
        LinearLayout words = column();
        words.setPadding(dp(10), 0, dp(8), 0);
        words.addView(label(title, 16, Color.WHITE));
        if (!sub.isEmpty()) words.addView(label(sub, 12, SOFT));
        c.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(label("\u203A", 24, SOFT));
        c.setOnClickListener(click);
        items.addView(c, wide(10));
    }

    private void historyScreen(LinearLayout v) {
        LinearLayout items = list(v, "History");
        int shown = 0;
        for (int i = messages.length() - 1; i >= 0; i--) {
            JSONObject m = messages.optJSONObject(i);
            boolean star = m.optBoolean("star");
            if (!m.optBoolean("mine") && !star) continue;
            card(items, star ? "\u2605" : "\u25F7", m.optString("t"), "", x -> open(CHAT));
            shown++;
        }
        if (shown == 0) items.addView(centred("No chats yet.", 15, SOFT), wide(40));
    }

    private void exploreScreen(LinearLayout v) {
        LinearLayout items = list(v, "Explore");
        String[] tries = {"Open YouTube", "Turn on the torch", "Set a timer for 5 minutes",
                "Set an alarm for 07:00", "Show me Delhi on the map", "Play lo-fi music on YouTube",
                "Volume up", "Tell me about space"};
        for (String s : tries) card(items, "\u2728", s, "Tap to try", x -> write(s));
    }

    private void settingsScreen(LinearLayout v) {
        LinearLayout items = list(v, "Settings");
        String name = prefs.getString("name", "");
        card(items, "\u263A", name.isEmpty() ? "Add your name" : name, "Used in the greeting",
                x -> ask("Your name", name, "name", false));
        float rate = prefs.getFloat("rate", 1f);
        card(items, "\uD83C\uDF99", "Voice Settings", "Speaking speed: " + rate + "x (tap to change)", x -> {
            float next = rate >= 1.5f ? 0.75f : rate + 0.25f;
            prefs.edit().putFloat("rate", next).apply();
            if (tts != null) tts.setSpeechRate(next);
            open(SETTINGS);
        });
        boolean fx = prefs.getBoolean("effects", true);
        card(items, "\u2728", "Appearance", "Moving effects: " + (fx ? "on" : "off"), x -> {
            prefs.edit().putBoolean("effects", !fx).apply();
            recreate();
        });
        card(items, "\uD83D\uDD11", "Gemini API key", key().isEmpty() ? "Not added" : "Saved", x -> askKey());
        card(items, "\uD83D\uDEE1", "Privacy & Security", "Where your data goes", x -> info("Privacy",
                "Your key and chat history are kept on this phone. What you say or type is sent to Google's Gemini to get a reply. "
                        + "Your phone's speech service handles the microphone."));
        card(items, "\u21BA", "Chat History", "Clear your chats", x -> new AlertDialog.Builder(this)
                .setTitle("Clear all chats?")
                .setPositiveButton("Clear", (d, w) -> {
                    turn++;
                    messages = new JSONArray();
                    save();
                    worker.execute(() -> { while (history.length() > 0) history.remove(0); });
                })
                .setNegativeButton("Cancel", null)
                .show());
        card(items, "\u2139", "About Jarvis", "Version 2.0", x -> about());
        items.addView(centred("Made with \u2764 for curious minds\nJarvis, always by your side.", 13, SOFT), wide(24));
    }

    private void info(String title, String body) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton("OK", null).show();
    }

    private void about() {
        info("About Jarvis", "Jarvis 2.0\nYour AI assistant. Smarter. Faster. Cooler.");
    }

    private void ask(String title, String now, String pref, boolean secret) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        if (secret) field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setText(now);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(field)
                .setPositiveButton("Save", (d, w) -> {
                    prefs.edit().putString(pref, field.getText().toString().trim()).apply();
                    if (screen == SETTINGS) open(SETTINGS);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void askKey() {
        ask("Paste Gemini API key", key(), "key", true);
    }

    private String key() {
        return prefs.getString("key", "");
    }

    // ---------- overlays ----------

    private void showSplash() {
        LinearLayout s = column();
        s.setGravity(Gravity.CENTER_HORIZONTAL);
        s.setClickable(true);
        s.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
        s.addView(logo(180), square(180));
        TextView n = centred("J A R V I S", 34, Color.WHITE);
        n.setShadowLayer(dp(10), 0, 0, CYAN);
        s.addView(n, wide(20));
        s.addView(centred("Your AI Assistant", 15, SOFT), wide(4));
        s.addView(new PlanetView(this), new LinearLayout.LayoutParams(-1, 0, 2));
        s.addView(centred("Smarter. Faster. Cooler.", 14, Color.WHITE), wide(0));
        View bar = new View(this);
        bar.setBackground(glow(3));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(180), dp(5));
        p.setMargins(0, dp(14), 0, dp(40));
        s.addView(bar, p);
        s.setBackgroundColor(BG);
        splash = s;
        root.addView(s, full());
        bar.setScaleX(0);
        bar.animate().scaleX(1).setDuration(1600);
        ui.postDelayed(() -> {
            root.removeView(splash);
            splash = null;
            if (key().isEmpty()) askKey();
        }, 1800);
    }

    private void openDrawer() {
        FrameLayout shade = new FrameLayout(this);
        shade.setBackgroundColor(0xAA000000);
        shade.setOnClickListener(x -> closeDrawer());
        LinearLayout menu = column();
        menu.setClickable(true);
        menu.setBackgroundColor(Color.rgb(9, 9, 30));
        menu.setPadding(dp(16), dp(28), dp(16), dp(16));
        LinearLayout.LayoutParams lp = square(72);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        menu.addView(logo(72), lp);
        menu.addView(centred("J A R V I S", 22, Color.WHITE), wide(10));
        String[] names = {"\u2302   Home", "\u25F7   History", "\u2609   Explore", "\u2699   Settings",
                "?    Help & Support", "\u2139   About"};
        for (int i = 0; i < names.length; i++) {
            final int at = i;
            TextView t = label(names[i], 16, Color.WHITE);
            t.setPadding(dp(16), dp(13), dp(16), dp(13));
            if (i == 0) t.setBackground(glow(14));
            t.setOnClickListener(x -> {
                int[] goes = {HOME, HISTORY, EXPLORE, SETTINGS};
                if (at < 4) open(goes[at]);
                else if (at == 4) info("Help", "Tap the mic and speak, or type in Chat. Say \"stop\" to end. "
                        + "If Jarvis can't hear you, check the mic permission and the Google app.");
                else about();
            });
            menu.addView(t, wide(i == 0 ? 20 : 4));
        }
        shade.addView(menu, new FrameLayout.LayoutParams(dp(260), -1));
        drawer = shade;
        root.addView(shade, full());
    }

    private void closeDrawer() {
        if (drawer != null) root.removeView(drawer);
        drawer = null;
    }

    private void openListening() {
        if (listening != null) return;
        hideKeyboard();
        LinearLayout l = column();
        l.setClickable(true);
        l.setBackgroundColor(0xF205050F);
        l.setPadding(dp(24), dp(16), dp(24), dp(28));
        orb = new OrbView(this);
        l.addView(orb, new LinearLayout.LayoutParams(-1, 0, 3));
        status = centred("Listening...", 24, Color.WHITE);
        l.addView(status, wide(0));
        caption = centred("Speak now", 15, SOFT);
        ScrollView s = new ScrollView(this);
        s.addView(caption);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, 0, 1);
        cp.topMargin = dp(8);
        l.addView(s, cp);
        l.addView(new WaveView(this), new LinearLayout.LayoutParams(-1, dp(100)));
        TextView end = centred("\u2715   Tap to stop", 15, Color.WHITE);
        end.setBackground(box(CARD, LINE, 24));
        end.setPadding(dp(24), dp(12), dp(24), dp(12));
        end.setOnClickListener(x -> stop());
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(-2, -2);
        ep.gravity = Gravity.CENTER_HORIZONTAL;
        l.addView(end, ep);
        listening = l;
        root.addView(l, full());
    }

    @Override
    public void onBackPressed() {
        if (live) stop();
        else if (drawer != null) closeDrawer();
        else if (screen != HOME) open(HOME);
        else super.onBackPressed();
    }

    // ---------- talking and typing ----------

    private void show(int state, String line) {
        if (orb != null) orb.setState(state);
        if (status != null) status.setText(line);
    }

    private void toggle() {
        if (live) {
            stop();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        if (key().isEmpty()) {
            askKey();
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            bubble("No speech recognition on this phone. Enable the Google app.", false);
            open(CHAT);
            return;
        }
        turn++;
        if (tts != null) tts.stop();
        live = true;
        silences = 0;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        openListening();
        listen();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) toggle();
    }

    private void typed() {
        String said = input.getText().toString().trim();
        if (said.isEmpty()) return;
        if (key().isEmpty()) {
            askKey();
            return;
        }
        input.setText("");
        ui.removeCallbacks(relisten);
        if (recognizer != null) recognizer.cancel();
        if (tts != null) tts.stop();
        send(said);
    }

    private void send(String said) {
        bubble(said, true);
        showTyping(true);
        show(OrbView.THINKING, "Thinking...");
        final int mine = ++turn;
        final String key = key();
        final String phone = phoneStatus();
        worker.execute(() -> ask(mine, key, said, phone));
    }

    private void stop() {
        live = false;
        turn++;
        ui.removeCallbacks(relisten);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (recognizer != null) recognizer.cancel();
        if (tts != null) tts.stop();
        showTyping(false);
        if (listening != null) root.removeView(listening);
        listening = null;
        orb = null;
        status = null;
        caption = null;
    }

    private void showTyping(boolean on) {
        if (typing != null && chat != null) chat.removeView(typing);
        typing = null;
        if (on && chat != null) {
            typing = label("\u2022 \u2022 \u2022", 20, CYAN);
            typing.setPadding(dp(14), dp(8), dp(14), dp(8));
            chat.addView(typing);
            scroll.post(() -> { if (scroll != null) scroll.fullScroll(View.FOCUS_DOWN); });
        }
    }

    private void finished() {
        if (live) {
            ui.removeCallbacks(relisten);
            ui.postDelayed(relisten, 300);
        }
    }

    private void listen() {
        if (!live) return;
        if (recognizer != null) recognizer.destroy();
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recognizer.setRecognitionListener(this);
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN");
        recognizer.startListening(i);
        show(OrbView.LISTENING, "Listening...");
    }

    @Override
    public void onResults(Bundle r) {
        ArrayList<String> words = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (words == null || words.isEmpty()) {
            listen();
            return;
        }
        silences = 0;
        String said = words.get(0);
        String low = said.toLowerCase(Locale.ROOT).trim();
        if (low.equals("stop") || low.equals("goodbye") || low.equals("stop jarvis")) {
            bubble(said, true);
            stop();
            return;
        }
        send(said);
    }

    @Override
    public void onError(int error) {
        if (!live) return;
        silences++;
        if (silences >= 5) {
            bubble("Pausing. Tap the mic when you need me. (mic code " + error + ")", false);
            Toast.makeText(this, "Paused. Mic code " + error, Toast.LENGTH_LONG).show();
            stop();
        } else {
            ui.removeCallbacks(relisten);
            ui.postDelayed(relisten, 600);
        }
    }

    @Override
    public void onRmsChanged(float v) {
        orb.kick(Math.max(0, Math.min(1, v / 10f)));
    }

    // ---------- Gemini ----------

    private String phoneStatus() {
        Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        boolean charging = bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        String now = new SimpleDateFormat("EEEE d MMMM yyyy, h:mm a", Locale.ENGLISH).format(new Date());
        return "Battery " + (level * 100 / scale) + "%" + (charging ? ", charging" : "") + ". Time: " + now + ".";
    }

    private JSONObject message(String role, String text) throws Exception {
        return new JSONObject().put("role", role)
                .put("parts", new JSONArray().put(new JSONObject().put("text", text)));
    }

    private void ask(int mine, String key, String said, String phone) {
        try {
            String rules = "You are Jarvis, a witty, loyal voice assistant who calls the user sir. "
                    + "Keep spoken replies short. " + phone
                    + " Reply ONLY with JSON: {\"say\":\"...\",\"action\":\"...\",\"arg\":\"...\"}. "
                    + "Actions: none; open_app (arg = app name); torch (arg = on or off); "
                    + "dial (arg = phone number); youtube (arg = search words); web (arg = search words); "
                    + "maps (arg = place); alarm (arg = HH:MM, 24 hour); timer (arg = seconds); "
                    + "volume (arg = up or down). Use an action only when the user asks for it. "
                    + "You cannot do anything outside this list, so never claim you did.";

            history.put(message("user", said));
            while (history.length() > 21) history.remove(0);

            JSONObject body = new JSONObject();
            body.put("systemInstruction", new JSONObject().put("parts",
                    new JSONArray().put(new JSONObject().put("text", rules))));
            body.put("contents", history);
            body.put("generationConfig", new JSONObject().put("responseMimeType", "application/json")
                    .put("thinkingConfig", new JSONObject().put("thinkingLevel", "low")));

            String raw = post(key, body.toString());
            JSONArray parts = new JSONObject(raw).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts");
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                JSONObject p = parts.getJSONObject(i);
                if (!p.optBoolean("thought")) text.append(p.optString("text"));
            }
            final JSONObject answer = new JSONObject(text.toString());
            history.put(message("model", text.toString()));
            ui.post(() -> {
                if (mine == turn) reply(answer);
            });
        } catch (Exception e) {
            if (history.length() > 0) history.remove(history.length() - 1);
            ui.post(() -> {
                if (mine != turn) return;
                showTyping(false);
                bubble("Something went wrong: " + e.getMessage(), false);
                finished();
            });
        }
    }

    private String post(String key, String body) throws Exception {
        for (int attempt = 1; ; attempt++) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                        "https://generativelanguage.googleapis.com/v1beta/models/" + MODEL + ":generateContent")
                        .openConnection();
                c.setRequestMethod("POST");
                c.setConnectTimeout(15000);
                c.setReadTimeout(60000);
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("x-goog-api-key", key);
                c.setDoOutput(true);
                try (OutputStream o = c.getOutputStream()) {
                    o.write(body.getBytes("UTF-8"));
                }
                int code = c.getResponseCode();
                InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
                String out = "";
                if (in != null) {
                    try (Scanner s = new Scanner(in, "UTF-8")) {
                        out = s.useDelimiter("\\A").hasNext() ? s.next() : "";
                    }
                }
                if (code == 200) return out;
                if (code != 503 || attempt >= 3) throw new Exception("Gemini error " + code + ": " + out);
            } catch (IOException e) {
                if (attempt >= 3) throw e;
            }
            Thread.sleep(1500 * attempt);
        }
    }

    // ---------- actions ----------

    private void reply(JSONObject answer) {
        String say = answer.optString("say", "Done, sir.");
        String action = answer.optString("action", "none");
        String arg = answer.optString("arg", "");
        showTyping(false);
        bubble(say, false);
        boolean leaves = action.equals("open_app") || action.equals("dial") || action.equals("youtube")
                || action.equals("web") || action.equals("maps") || action.equals("alarm")
                || action.equals("timer");
        if (leaves) stop();
        try {
            act(action, arg);
        } catch (Exception e) {
            bubble("I couldn't do that: " + e.getMessage(), false);
        }
        show(OrbView.SPEAKING, "Speaking...");
        if (tts == null || tts.speak(say, TextToSpeech.QUEUE_FLUSH, null, "jarvis") != TextToSpeech.SUCCESS) {
            finished();
        }
    }

    private void act(String action, String arg) throws Exception {
        switch (action) {
            case "open_app":
                openApp(arg);
                break;
            case "torch": {
                CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
                for (String id : cm.getCameraIdList()) {
                    Boolean flash = cm.getCameraCharacteristics(id)
                            .get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    if (flash != null && flash) {
                        cm.setTorchMode(id, arg.equalsIgnoreCase("on"));
                        break;
                    }
                }
                break;
            }
            case "dial":
                view("tel:" + Uri.encode(arg));
                break;
            case "youtube":
                view("https://www.youtube.com/results?search_query=" + Uri.encode(arg));
                break;
            case "web":
                view("https://www.google.com/search?q=" + Uri.encode(arg));
                break;
            case "maps":
                view("geo:0,0?q=" + Uri.encode(arg));
                break;
            case "alarm": {
                String[] t = arg.split(":");
                startActivity(new Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR, Integer.parseInt(t[0].trim()))
                        .putExtra(AlarmClock.EXTRA_MINUTES, Integer.parseInt(t[1].trim())));
                break;
            }
            case "timer":
                startActivity(new Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, Integer.parseInt(arg.trim())));
                break;
            case "volume":
                ((AudioManager) getSystemService(AUDIO_SERVICE)).adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        arg.equalsIgnoreCase("up") ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                        AudioManager.FLAG_SHOW_UI);
                break;
            default:
                break;
        }
    }

    private void view(String uri) {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(uri)));
    }

    private void openApp(String name) {
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
        String want = name.toLowerCase(Locale.ROOT).trim();
        String best = null;
        for (ResolveInfo app : apps) {
            String appName = app.loadLabel(pm).toString().toLowerCase(Locale.ROOT);
            if (appName.equals(want)) {
                best = app.activityInfo.packageName;
                break;
            }
            if (best == null && !want.isEmpty() && appName.contains(want)) {
                best = app.activityInfo.packageName;
            }
        }
        if (best == null) {
            bubble("I couldn't find an app called " + name + ".", false);
            return;
        }
        startActivity(pm.getLaunchIntentForPackage(best));
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (live) stop();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (recognizer != null) recognizer.destroy();
        if (tts != null) tts.shutdown();
        worker.shutdown();
        super.onDestroy();
    }

    @Override public void onReadyForSpeech(Bundle p) { }
    @Override public void onBeginningOfSpeech() { }
    @Override public void onBufferReceived(byte[] b) { }
    @Override public void onEndOfSpeech() { }
    @Override public void onPartialResults(Bundle b) { }
    @Override public void onEvent(int t, Bundle b) { }

    // ---------- drawings ----------

    static float now() {
        return (System.currentTimeMillis() % 1000000) / 1000f;
    }

    static class SpaceView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean moving;

        SpaceView(Context c, boolean moving) {
            super(c);
            this.moving = moving;
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            p.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{BG, Color.rgb(9, 8, 32), Color.rgb(22, 10, 46)}, null, Shader.TileMode.CLAMP));
            p.setAlpha(255);
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
            float t = moving ? now() : 0;
            for (int i = 0; i < 70; i++) {
                p.setColor(Color.WHITE);
                p.setAlpha(60 + (int) (60 * (1 + Math.sin(t * 2 + i))));
                c.drawCircle((i * 397 % 1000) / 1000f * w, (i * 631 % 1000) / 1000f * h, 1 + i % 3, p);
            }
            if (moving) postInvalidateDelayed(80);
        }
    }

    static class PlanetView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();

        PlanetView(Context c) { super(c); }

        @Override
        protected void onDraw(Canvas c) {
            float x = getWidth() / 2f, y = getHeight() / 2f;
            float r = Math.min(getWidth() * 0.25f, y * 0.75f);
            p.setStyle(Paint.Style.FILL);
            p.setAlpha(255);
            p.setShader(new RadialGradient(x - r / 3, y - r / 3, r * 1.6f,
                    new int[]{Color.rgb(90, 110, 255), Color.rgb(35, 20, 100), Color.rgb(8, 6, 30)},
                    null, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            c.save();
            c.rotate(-14, x, y);
            for (int i = 0; i < 3; i++) {
                float rx = r * (1.45f + i * 0.18f), ry = r * (0.34f + i * 0.06f);
                oval.set(x - rx, y - ry, x + rx, y + ry);
                p.setStrokeWidth(r * (0.05f - i * 0.012f));
                p.setColor(i % 2 == 0 ? CYAN : PURPLE);
                c.drawArc(oval, -20, 220, false, p);
                p.setAlpha(70);
                c.drawArc(oval, 200, 140, false, p);
            }
            c.restore();
        }
    }

    static class MicView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF shape = new RectF();

        MicView(Context c) { super(c); }

        @Override
        protected void onDraw(Canvas c) {
            float x = getWidth() / 2f, y = getHeight() / 2f, r = Math.min(x, y) * 0.9f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(CARD);
            c.drawCircle(x, y, r, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(r * 0.08f);
            p.setColor(BLUE);
            c.drawCircle(x, y, r, p);
            drawMic(c, p, shape, x, y, r);
        }
    }

    static void drawMic(Canvas c, Paint p, RectF shape, float x, float y, float r) {
        p.setShader(null);
        p.setColor(Color.WHITE);
        p.setStyle(Paint.Style.FILL);
        shape.set(x - r * 0.16f, y - r * 0.45f, x + r * 0.16f, y + r * 0.1f);
        c.drawRoundRect(shape, r * 0.16f, r * 0.16f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(r * 0.08f);
        shape.set(x - r * 0.3f, y - r * 0.3f, x + r * 0.3f, y + r * 0.25f);
        c.drawArc(shape, 0, 180, false, p);
        c.drawLine(x, y + r * 0.25f, x, y + r * 0.45f, p);
    }

    static class WaveView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        WaveView(Context c) { super(c); }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth();
            float y = getHeight() / 2f, t = now();
            p.setStrokeWidth(w / 160f);
            p.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 64; i++) {
                float x = (i + 0.5f) * w / 64f;
                float edge = (float) Math.sin(Math.PI * i / 63);
                float h = 2 + y * 0.8f * edge * Math.abs((float) (Math.sin(i * 0.55 + t * 4) * Math.sin(i * 0.23 - t * 2)));
                p.setColor(i % 2 == 0 ? CYAN : PURPLE);
                c.drawLine(x, y - h, x, y + h, p);
            }
            postInvalidateDelayed(40);
        }
    }

    // ---------- the circle ----------

    static class OrbView extends View {
        static final int IDLE = 0, LISTENING = 1, THINKING = 2, SPEAKING = 3;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private int state = IDLE;
        private float level = 0;

        OrbView(Context c) { super(c); }

        void setState(int s) {
            state = s;
            invalidate();
        }

        void kick(float v) { level = Math.max(level, v); }

        @Override
        protected void onDraw(Canvas c) {
            float x = getWidth() / 2f, y = getHeight() / 2f;
            float base = Math.min(x, y) * 0.45f;
            float t = (System.currentTimeMillis() % 1000000) / 1000f;
            level *= 0.9f;
            int color = state == THINKING ? PURPLE
                    : state == SPEAKING ? Color.rgb(60, 240, 210) : CYAN;
            float breathe = (float) Math.sin(t * (state == SPEAKING ? 8 : 2))
                    * (state == SPEAKING ? 0.08f : 0.04f);
            float r = base * (1 + breathe + level * 0.35f);

            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(255);
            paint.setShader(new RadialGradient(x, y, r * 2,
                    new int[]{(color & 0x00FFFFFF) | 0x99000000, color & 0x00FFFFFF},
                    new float[]{0.4f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r * 2, paint);
            paint.setShader(null);
            paint.setColor(CARD);
            c.drawCircle(x, y, r, paint);
            drawMic(c, paint, box, x, y, r);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(base * 0.06f);
            paint.setColor(color);
            if (state == SPEAKING || state == LISTENING) {
                for (int i = 0; i < 3; i++) {
                    float p = (t * 0.8f + i / 3f) % 1f;
                    paint.setAlpha((int) (150 * (1 - p)));
                    c.drawCircle(x, y, r + p * base, paint);
                }
            } else if (state == THINKING) {
                float rr = r * 1.35f;
                box.set(x - rr, y - rr, x + rr, y + rr);
                for (int i = 0; i < 3; i++) c.drawArc(box, t * 240 + i * 120, 60, false, paint);
            }
            postInvalidateOnAnimation();
        }
    }
}
