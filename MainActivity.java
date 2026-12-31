package com.myjarvis.live;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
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
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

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

public class MainActivity extends Activity implements RecognitionListener {

    private static final String MODEL = "gemini-3.8-flash";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final JSONArray history = new JSONArray();
    private SharedPreferences prefs;
    private SpeechRecognizer recognizer;
    private TextToSpeech tts;
    private EditText keyBox;
    private Button talk;
    private TextView log;
    private ScrollView scroll;
    private boolean live = false;
    private int silences = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("jarvis", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 40, 40, 40);
        root.setBackgroundColor(Color.rgb(8, 14, 24));

        keyBox = new EditText(this);
        keyBox.setHint("Paste Gemini API key");
        keyBox.setTextColor(Color.WHITE);
        keyBox.setHintTextColor(Color.GRAY);
        keyBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyBox.setText(prefs.getString("key", ""));

        talk = new Button(this);
        talk.setText("Start Jarvis");
        talk.setOnClickListener(v -> toggle());

        log = new TextView(this);
        log.setTextColor(Color.LTGRAY);
        log.setTextSize(17);
        scroll = new ScrollView(this);
        scroll.addView(log);

        root.addView(keyBox);
        root.addView(talk);
        root.addView(scroll);
        setContentView(root);

        tts = new TextToSpeech(this, status -> {
            if (status != TextToSpeech.SUCCESS) return;
            tts.setLanguage(new Locale("en", "IN"));
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { ui.postDelayed(() -> listen(), 300); }
                @Override public void onError(String id) { ui.post(() -> listen()); }
            });
        });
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
        String key = keyBox.getText().toString().trim();
        if (key.isEmpty()) {
            add("Jarvis: Paste your Gemini API key first.");
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            add("Jarvis: No speech recognition on this phone. Install or enable the Google app.");
            return;
        }
        prefs.edit().putString("key", key).apply();
        live = true;
        silences = 0;
        talk.setText("Stop");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        listen();
    }

    private void stop() {
        live = false;
        talk.setText("Start Jarvis");
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (recognizer != null) recognizer.cancel();
        if (tts != null) tts.stop();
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
        talk.setText("Listening... (tap to stop)");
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
        add("You: " + said);
        String low = said.toLowerCase(Locale.ROOT).trim();
        if (low.equals("stop") || low.equals("goodbye") || low.equals("stop jarvis")) {
            stop();
            return;
        }
        talk.setText("Thinking... (tap to stop)");
        String key = keyBox.getText().toString().trim();
        String status = phoneStatus();
        new Thread(() -> ask(key, said, status)).start();
    }

    @Override
    public void onError(int error) {
        if (!live) return;
        silences++;
        if (silences >= 5) {
            add("Jarvis: Pausing. Tap Start when you need me. (mic code " + error + ")");
            stop();
        } else {
            ui.postDelayed(this::listen, 600);
        }
    }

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

    private void ask(String key, String said, String status) {
        try {
            String rules = "You are Jarvis, a witty, loyal voice assistant who calls the user sir. "
                    + "Keep spoken replies short. " + status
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
            JSONObject answer = new JSONObject(text.toString());
            history.put(message("model", text.toString()));
            ui.post(() -> reply(answer));
        } catch (Exception e) {
            if (history.length() > 0) history.remove(history.length() - 1);
            ui.post(() -> {
                add("Jarvis: Something went wrong: " + e.getMessage());
                stop();
            });
        }
    }

    private String post(String key, String body) throws Exception {
        for (int attempt = 1; ; attempt++) {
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
            if (code == 503 && attempt < 3) {
                Thread.sleep(1500 * attempt);
                continue;
            }
            throw new Exception("Gemini error " + code + ": " + out);
        }
    }

    private void reply(JSONObject answer) {
        if (!live) return;
        String say = answer.optString("say", "Done, sir.");
        String action = answer.optString("action", "none");
        String arg = answer.optString("arg", "");
        add("Jarvis: " + say);
        boolean leaves = action.equals("open_app") || action.equals("dial") || action.equals("youtube")
                || action.equals("web") || action.equals("maps") || action.equals("alarm")
                || action.equals("timer");
        if (leaves) stop();
        try {
            act(action, arg);
        } catch (Exception e) {
            add("Jarvis: I couldn't do that: " + e.getMessage());
        }
        tts.speak(say, TextToSpeech.QUEUE_FLUSH, null, "jarvis");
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
            String label = app.loadLabel(pm).toString().toLowerCase(Locale.ROOT);
            if (label.equals(want)) {
                best = app.activityInfo.packageName;
                break;
            }
            if (best == null && !want.isEmpty() && label.contains(want)) {
                best = app.activityInfo.packageName;
            }
        }
        if (best == null) {
            add("Jarvis: I couldn't find an app called " + name + ".");
            return;
        }
        startActivity(pm.getLaunchIntentForPackage(best));
    }

    private void add(String line) {
        log.append(line + "\n");
        scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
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
        super.onDestroy();
    }

    @Override public void onReadyForSpeech(Bundle p) { }
    @Override public void onBeginningOfSpeech() { }
    @Override public void onRmsChanged(float v) { }
    @Override public void onBufferReceived(byte[] b) { }
    @Override public void onEndOfSpeech() { }
    @Override public void onPartialResults(Bundle b) { }
    @Override public void onEvent(int t, Bundle b) { }
}
