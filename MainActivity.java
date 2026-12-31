package com.myjarvis.live;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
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
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Scanner;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements RecognitionListener {

    private static final String MODEL = "gemini-3.8-flash";
    private static final int CYAN = Color.rgb(70, 200, 255);
    private static final int DARK = Color.rgb(6, 10, 20);

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final JSONArray history = new JSONArray();
    private final Runnable relisten = new Runnable() {
        @Override public void run() { listen(); }
    };
    private SharedPreferences prefs;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private OrbView orb;
    private TextView status;
    private LinearLayout chat;
    private ScrollView scroll;
    private EditText input;
    private boolean live = false;
    private int silences = 0;
    private int turn = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("jarvis", MODE_PRIVATE);
        getWindow().setStatusBarColor(DARK);
        getWindow().setNavigationBarColor(DARK);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        LinearLayout root = column();
        root.setBackgroundColor(DARK);
        root.setPadding(dp(14), dp(8), dp(14), dp(10));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(label("J A R V I S", 20, CYAN), new LinearLayout.LayoutParams(0, -2, 1));
        TextView gear = label("\u2699", 28, Color.LTGRAY);
        gear.setPadding(dp(12), 0, dp(4), 0);
        gear.setOnClickListener(v -> askKey());
        top.addView(gear);
        root.addView(top);

        orb = new OrbView(this);
        orb.setOnClickListener(v -> toggle());
        root.addView(orb, new LinearLayout.LayoutParams(-1, dp(220)));

        status = label("Tap the circle to talk", 14, Color.GRAY);
        status.setGravity(Gravity.CENTER);
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        chat = column();
        scroll = new ScrollView(this);
        scroll.addView(chat);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        input = new EditText(this);
        input.setHint("Type anything...");
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(Color.GRAY);
        input.setBackground(round(Color.rgb(22, 32, 52)));
        input.setPadding(dp(16), dp(12), dp(16), dp(12));
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setOnEditorActionListener((v, id, e) -> {
            typed();
            return true;
        });
        bar.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        TextView sendButton = label("\u27A4", 22, DARK);
        sendButton.setGravity(Gravity.CENTER);
        sendButton.setBackground(round(CYAN));
        sendButton.setOnClickListener(v -> typed());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(48), dp(48));
        sp.leftMargin = dp(8);
        bar.addView(sendButton, sp);
        root.addView(bar);
        setContentView(root);

        tts = new TextToSpeech(this, s -> {
            if (s != TextToSpeech.SUCCESS) return;
            tts.setLanguage(new Locale("en", "IN"));
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { ui.post(() -> show(OrbView.SPEAKING, "Speaking...")); }
                @Override public void onDone(String id) { ui.post(() -> finished()); }
                @Override public void onError(String id) { ui.post(() -> finished()); }
                @Override public void onRangeStart(String id, int a, int z, int f) { ui.post(() -> orb.kick(0.8f)); }
            });
        });

        if (key().isEmpty()) askKey();
    }

    // ---------- look ----------

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView label(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private GradientDrawable round(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(24));
        return g;
    }

    private void bubble(String s, boolean mine) {
        TextView t = label(s, 16, Color.WHITE);
        t.setBackground(round(mine ? Color.rgb(20, 90, 140) : Color.rgb(24, 34, 54)));
        t.setPadding(dp(14), dp(10), dp(14), dp(10));
        t.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 4 / 5);
        t.setTextIsSelectable(true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.gravity = mine ? Gravity.END : Gravity.START;
        p.topMargin = dp(8);
        chat.addView(t, p);
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void show(int state, String line) {
        orb.setState(state);
        status.setText(line);
    }

    private void askKey() {
        EditText box = new EditText(this);
        box.setHint("Paste Gemini API key");
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.setText(key());
        new AlertDialog.Builder(this)
                .setTitle("Gemini API key")
                .setView(box)
                .setPositiveButton("Save", (d, w) ->
                        prefs.edit().putString("key", box.getText().toString().trim()).apply())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String key() {
        return prefs.getString("key", "");
    }

    // ---------- talking and typing ----------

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
            return;
        }
        turn++;
        if (tts != null) tts.stop();
        live = true;
        silences = 0;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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
        show(OrbView.IDLE, "Tap the circle to talk");
    }

    private void finished() {
        if (live) {
            ui.removeCallbacks(relisten);
            ui.postDelayed(relisten, 300);
        } else {
            show(OrbView.IDLE, "Tap the circle to talk");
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
        show(OrbView.LISTENING, "Listening... (tap circle to stop)");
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
            bubble("Pausing. Tap the circle when you need me. (mic code " + error + ")", false);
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
            body.put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));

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
            int color = state == THINKING ? Color.rgb(170, 120, 255)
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
            paint.setShader(new RadialGradient(x - r / 3, y - r / 3, r * 1.6f,
                    Color.WHITE, color, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, paint);
            paint.setShader(null);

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
