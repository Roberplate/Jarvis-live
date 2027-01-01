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
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.util.Base64;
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
        IconView gearIcon = new IconView(this, "gear", Color.WHITE);
        gearIcon.setOnClickListener(x -> open(SETTINGS));
        top.addView(gearIcon, square(34));
        v.addView(top);

        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String hello = hour < 12 ? "Good morning" : hour < 17 ? "Good afternoon" : "Good evening";
        String name = prefs.getString("name", "");
        if (!name.isEmpty()) hello += ", " + name;
        v.addView(centred(hello + ".", 22, Color.WHITE), wide(0));
        v.addView(centred("What can I do for you today?", 14, SOFT), wide(4));

        v.addView(hero(), new LinearLayout.LayoutParams(-1, 0, 1));

        String[][] tiles = {
                {"chat", "Chat\nwith Jarvis"}, {"bolt", "Run a\nTask"}, {"globe", "Search\nthe Web"},
                {"create", "Create\nSomething"}, {"bulb", "Explain\nAnything"}, {"more", "More"}};
        String[] starts = {"", "Open ", "Search the web for ", "Create ", "Explain ", null};
        for (int r = 0; r < 2; r++) {
            LinearLayout line = row();
            for (int i = r * 3; i < r * 3 + 3; i++) {
                LinearLayout tile = row();
                tile.setGravity(Gravity.CENTER);
                tile.setBackground(neon(16));
                tile.addView(new IconView(this, tiles[i][0], CYAN), square(28));
                TextView t = label(tiles[i][1], 11, Color.WHITE);
                t.setPadding(dp(6), 0, 0, 0);
                tile.addView(t);
                final String start = starts[i];
                tile.setOnClickListener(x -> {
                    if (start == null) open(EXPLORE);
                    else write(start);
                });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(60), 1);
                p.setMargins(dp(4), dp(4), dp(4), dp(4));
                line.addView(tile, p);
            }
            v.addView(line);
        }

        FrameLayout talk = new FrameLayout(this);
        talk.addView(new WaveView(this), full());
        talk.addView(new MicView(this), new FrameLayout.LayoutParams(-1, -1));
        talk.setOnClickListener(x -> toggle());
        v.addView(talk, new LinearLayout.LayoutParams(-1, dp(132)));
        v.addView(centred("Tap to speak", 12, SOFT), wide(0));

        LinearLayout nav = row();
        nav.setBackground(neon(24));
        String[] names = {"Home", "History", "Explore", "Profile"};
        String[] marks = {"home", "clock", "compass", "user"};
        int[] goes = {HOME, HISTORY, EXPLORE, SETTINGS};
        for (int i = 0; i < 4; i++) {
            final int go = goes[i];
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(0, dp(8), 0, dp(6));
            item.addView(new IconView(this, marks[i], i == 0 ? CYAN : SOFT), square(24));
            item.addView(centred(names[i], 11, i == 0 ? CYAN : SOFT));
            item.setOnClickListener(x -> open(go));
            nav.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
        }
        v.addView(nav, wide(8));
    }

    private Bitmap picture(String[] parts) {
        StringBuilder all = new StringBuilder();
        for (String part : parts) all.append(part);
        byte[] data = Base64.decode(all.toString(), Base64.DEFAULT);
        return BitmapFactory.decodeByteArray(data, 0, data.length);
    }

    private View hero() {
        final View mark = logo(70);
        final ArtView planet = new ArtView(this, picture(Art.planet()), false);
        FrameLayout f = new FrameLayout(this) {
            @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                int w = r - l, h = b - t;
                planet.layout(0, 0, w, h);
                float pw = Math.min(w, h * 262f / 143f), ph = pw * 143f / 262f;
                int size = Math.round(pw * 0.23f);
                int x = Math.round((w - pw) / 2 + pw * 0.491f) - size / 2;
                int y = Math.round((h - ph) / 2 + ph * 0.385f) - size / 2;
                int exact = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY);
                mark.measure(exact, exact);
                mark.layout(x, y, x + size, y + size);
            }
        };
        f.addView(planet);
        f.addView(mark);
        return f;
    }

    private GradientDrawable neon(int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(30, 34, 84), Color.rgb(10, 10, 30), Color.rgb(34, 20, 74)});
        g.setCornerRadius(dp(radius));
        g.setStroke(dp(1), Color.rgb(96, 100, 230));
        return g;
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
        c.setBackground(neon(16));
        c.setPadding(dp(12), dp(12), dp(14), dp(12));
        c.addView(new IconView(this, symbol, CYAN), square(30));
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
            card(items, star ? "star" : "clock", m.optString("t"), "", x -> open(CHAT));
            shown++;
        }
        if (shown == 0) items.addView(centred("No chats yet.", 15, SOFT), wide(40));
    }

    private void exploreScreen(LinearLayout v) {
        LinearLayout items = list(v, "Explore");
        String[] tries = {"Open YouTube", "Turn on the torch", "Set a timer for 5 minutes",
                "Set an alarm for 07:00", "Show me Delhi on the map", "Play lo-fi music on YouTube",
                "Volume up", "Tell me about space"};
        for (String s : tries) card(items, "create", s, "Tap to try", x -> write(s));
    }

    private void settingsScreen(LinearLayout v) {
        LinearLayout items = list(v, "Settings");
        String name = prefs.getString("name", "");
        card(items, "user", name.isEmpty() ? "Add your name" : name, "Used in the greeting",
                x -> ask("Your name", name, "name", false));
        float rate = prefs.getFloat("rate", 1f);
        card(items, "mic", "Voice Settings", "Speaking speed: " + rate + "x (tap to change)", x -> {
            float next = rate >= 1.5f ? 0.75f : rate + 0.25f;
            prefs.edit().putFloat("rate", next).apply();
            if (tts != null) tts.setSpeechRate(next);
            open(SETTINGS);
        });
        boolean fx = prefs.getBoolean("effects", true);
        card(items, "create", "Appearance", "Moving effects: " + (fx ? "on" : "off"), x -> {
            prefs.edit().putBoolean("effects", !fx).apply();
            recreate();
        });
        card(items, "key", "Gemini API key", key().isEmpty() ? "Not added" : "Saved", x -> askKey());
        card(items, "shield", "Privacy & Security", "Where your data goes", x -> info("Privacy",
                "Your key and chat history are kept on this phone. What you say or type is sent to Google's Gemini to get a reply. "
                        + "Your phone's speech service handles the microphone."));
        card(items, "clock", "Chat History", "Clear your chats", x -> new AlertDialog.Builder(this)
                .setTitle("Clear all chats?")
                .setPositiveButton("Clear", (d, w) -> {
                    turn++;
                    messages = new JSONArray();
                    save();
                    worker.execute(() -> { while (history.length() > 0) history.remove(0); });
                })
                .setNegativeButton("Cancel", null)
                .show());
        card(items, "info", "About Jarvis", "Version 2.0", x -> about());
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
        LinearLayout.LayoutParams lp = square(72);
        lp.topMargin = dp(40);
        s.addView(logo(72), lp);
        TextView n = centred("J A R V I S", 34, Color.WHITE);
        n.setShadowLayer(dp(10), 0, 0, CYAN);
        s.addView(n, wide(10));
        s.addView(centred("Your AI Assistant", 15, SOFT), wide(2));
        s.addView(new ArtView(this, picture(Art.scene()), true), new LinearLayout.LayoutParams(-1, 0, 1));
        s.addView(centred("Smarter. Faster. Cooler.", 14, Color.WHITE), wide(6));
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
        String[] names = {"Home", "History", "Explore", "Settings", "Help & Support", "About"};
        String[] marks = {"home", "clock", "compass", "gear", "help", "info"};
        for (int i = 0; i < names.length; i++) {
            final int at = i;
            LinearLayout t = row();
            t.setPadding(dp(16), dp(13), dp(16), dp(13));
            if (i == 0) t.setBackground(glow(14));
            t.addView(new IconView(this, marks[i], Color.WHITE), square(22));
            TextView words = label(names[i], 16, Color.WHITE);
            words.setPadding(dp(14), 0, 0, 0);
            t.addView(words);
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
            float x = getWidth() / 2f, y = getHeight() / 2f, r = y * 0.62f;
            p.setShader(new RadialGradient(x, y, r * 1.6f,
                    new int[]{0xCC4A6CFF, 0x668C52FF, 0x00000000},
                    new float[]{0.45f, 0.7f, 1f}, Shader.TileMode.CLAMP));
            p.setStyle(Paint.Style.FILL);
            p.setAlpha(255);
            c.drawCircle(x, y, r * 1.6f, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(r * 0.03f);
            p.setColor(PURPLE);
            for (int i = 0; i < 2; i++) {
                shape.set(x - r * (2.2f + i), y - r * (0.75f + i * 0.2f),
                        x + r * (2.2f + i), y + r * (0.75f + i * 0.2f));
                p.setAlpha(140 - i * 60);
                c.drawOval(shape, p);
            }
            p.setStyle(Paint.Style.FILL);
            p.setAlpha(255);
            p.setColor(Color.rgb(10, 12, 40));
            c.drawCircle(x, y, r, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(r * 0.09f);
            p.setShader(new LinearGradient(x - r, y - r, x + r, y + r, CYAN, PURPLE, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, p);
            drawMic(c, p, shape, x, y, r);
        }
    }

    static class ArtView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint fade = new Paint();
        private final RectF to = new RectF();
        private final Bitmap art;
        private final boolean fill;

        ArtView(Context c, Bitmap art, boolean fill) {
            super(c);
            this.art = art;
            this.fill = fill;
            fade.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float sx = w / art.getWidth(), sy = h / art.getHeight();
            float k = fill ? Math.max(sx, sy) : Math.min(sx, sy);
            float aw = art.getWidth() * k, ah = art.getHeight() * k;
            to.set((w - aw) / 2, (h - ah) / 2, (w + aw) / 2, (h + ah) / 2);
            float left = Math.max(0, to.left), top = Math.max(0, to.top);
            float right = Math.min(w, to.right), bottom = Math.min(h, to.bottom);
            int save = c.saveLayer(left, top, right, bottom, null, Canvas.ALL_SAVE_FLAG);
            c.drawBitmap(art, null, to, p);
            float ex = (right - left) * 0.14f, ey = (bottom - top) * 0.18f;
            edge(c, left, top, right, bottom, left, 0, left + ex, 0);
            edge(c, left, top, right, bottom, right, 0, right - ex, 0);
            edge(c, left, top, right, bottom, 0, top, 0, top + ey);
            edge(c, left, top, right, bottom, 0, bottom, 0, bottom - ey);
            c.restoreToCount(save);
        }

        private void edge(Canvas c, float l, float t, float r, float b,
                          float x0, float y0, float x1, float y1) {
            fade.setShader(new LinearGradient(x0, y0, x1, y1, 0x00000000, 0xFF000000, Shader.TileMode.CLAMP));
            c.drawRect(l, t, r, b, fade);
        }
    }

    static class IconView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF r = new RectF();
        private final String kind;
        private final int color;

        IconView(Context c, String kind, int color) {
            super(c);
            this.kind = kind;
            this.color = color;
        }

        private void line(Canvas c, float a, float b, float x, float y) { c.drawLine(a, b, x, y, p); }

        private void oval(Canvas c, float a, float b, float x, float y) {
            r.set(a, b, x, y);
            c.drawOval(r, p);
        }

        private void shape(Canvas c, boolean close, float... v) {
            path.reset();
            path.moveTo(v[0], v[1]);
            for (int i = 2; i < v.length; i += 2) path.lineTo(v[i], v[i + 1]);
            if (close) path.close();
            c.drawPath(path, p);
        }

        @Override
        protected void onDraw(Canvas c) {
            float k = Math.min(getWidth(), getHeight()) / 24f;
            c.translate((getWidth() - 24 * k) / 2, (getHeight() - 24 * k) / 2);
            c.scale(k, k);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(color);
            p.setStrokeWidth(3.6f);
            p.setAlpha(60);
            paintIcon(c);
            p.setStrokeWidth(1.8f);
            p.setAlpha(255);
            paintIcon(c);
        }

        private void paintIcon(Canvas c) {
            switch (kind) {
                case "chat":
                    r.set(3, 4, 21, 17);
                    c.drawRoundRect(r, 4, 4, p);
                    shape(c, false, 7, 17, 6, 21, 11, 17);
                    line(c, 8, 9, 16, 9);
                    line(c, 8, 12.5f, 13, 12.5f);
                    break;
                case "bolt": shape(c, true, 13, 2, 5, 14, 11, 14, 10, 22, 19, 9, 13, 9); break;
                case "globe":
                    oval(c, 3, 3, 21, 21);
                    oval(c, 8, 3, 16, 21);
                    line(c, 3, 12, 21, 12);
                    break;
                case "create":
                    shape(c, true, 11, 3, 13, 10, 20, 12, 13, 14, 11, 21, 9, 14, 2, 12, 9, 10);
                    line(c, 19, 2, 19, 6);
                    line(c, 17, 4, 21, 4);
                    break;
                case "bulb":
                    oval(c, 6, 3, 18, 15);
                    line(c, 10, 18, 14, 18);
                    line(c, 11, 21, 13, 21);
                    break;
                case "more":
                    for (int i = 5; i <= 19; i += 7) oval(c, i - 1, 11, i + 1, 13);
                    break;
                case "home": shape(c, true, 3, 11, 12, 3, 21, 11, 19, 11, 19, 21, 5, 21, 5, 11); break;
                case "clock":
                    oval(c, 3, 3, 21, 21);
                    shape(c, false, 12, 7, 12, 12, 16, 14);
                    break;
                case "compass":
                    oval(c, 3, 3, 21, 21);
                    shape(c, true, 16, 8, 13.5f, 13.5f, 8, 16, 10.5f, 10.5f);
                    break;
                case "user":
                    oval(c, 8, 3, 16, 11);
                    r.set(4, 14, 20, 28);
                    c.drawArc(r, 180, 180, false, p);
                    break;
                case "gear":
                    oval(c, 6, 6, 18, 18);
                    oval(c, 10, 10, 14, 14);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.PI * i / 4;
                        line(c, 12 + 7 * (float) Math.cos(a), 12 + 7 * (float) Math.sin(a),
                                12 + 10 * (float) Math.cos(a), 12 + 10 * (float) Math.sin(a));
                    }
                    break;
                case "mic":
                    r.set(9, 3, 15, 15);
                    c.drawRoundRect(r, 3, 3, p);
                    r.set(5, 5, 19, 18);
                    c.drawArc(r, 0, 180, false, p);
                    line(c, 12, 18, 12, 21);
                    break;
                case "key":
                    oval(c, 3, 8, 11, 16);
                    shape(c, false, 11, 12, 21, 12, 21, 16);
                    line(c, 17, 12, 17, 15);
                    break;
                case "shield": shape(c, true, 12, 3, 20, 6, 19, 15, 12, 21, 5, 15, 4, 6); break;
                case "star": shape(c, true, 12, 3, 14.5f, 9, 21, 9.5f, 16, 14, 17.5f, 20.5f, 12, 17,
                        6.5f, 20.5f, 8, 14, 3, 9.5f, 9.5f, 9); break;
                case "help":
                    oval(c, 3, 3, 21, 21);
                    r.set(9, 7, 15, 13);
                    c.drawArc(r, 180, 250, false, p);
                    line(c, 12, 13, 12, 14);
                    line(c, 12, 17.5f, 12, 17.6f);
                    break;
                default:
                    oval(c, 3, 3, 21, 21);
                    line(c, 12, 11, 12, 17);
                    line(c, 12, 7.5f, 12, 7.6f);
                    break;
            }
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

// Artwork cut from the design picture, stored as text so only this file needs uploading.
class Art {
    static String[] planet() {
        return new String[]{
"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"};
    }

    static String[] scene() {
        return new String[]{
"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"};
    }
}
