package jp.jarvis.wake;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import java.util.List;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import java.util.Locale;
import android.os.SystemClock;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;
import org.vosk.android.StorageService;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Demonstration-grade, explicit opt-in, local-only wake listener. No reboot mic autostart. */
public final class WakeService extends Service implements RecognitionListener {
    public static final String ACTION_STOP = "jp.jarvis.wake.STOP";
    private static final String CHANNEL = "wake_status";
    private static final String NOTIFICATION = "wake_events";
    private static final long COMMAND_WINDOW_MS = 10000;
    private final Object lock = new Object();
    private volatile boolean active = false;
    private volatile long armedUntil = 0;
    private volatile long lastWake = 0;
    private volatile String lastCommand = "";
    private volatile long lastCommandAt = 0;
    private SpeechService speech;
    private Model model;
    private TextToSpeech speaker;
    private final Handler main = new Handler(Looper.getMainLooper());

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "JARVIS マイク待機", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(NOTIFICATION, "JARVIS 呼びかけ", NotificationManager.IMPORTANCE_HIGH));
        speaker = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS && speaker != null) speaker.setLanguage(Locale.JAPANESE);
        });
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        // Never silently restart mic permission from boot/background.
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        if (active) return START_NOT_STICKY;
        active = true;
        Notification n = statusNotification("音声認識モデルを読み込み中…");
        if (Build.VERSION.SDK_INT >= 29) startForeground(300, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else startForeground(300, n);
        StorageService.unpack(this, "model-ja", "model", m -> {
            if (!active) { m.close(); return; }
            model = m;
            try {
                Recognizer rec = new Recognizer(model, 16000.0f);
                speech = new SpeechService(rec, 16000.0f);
                speech.startListening(this);
                updateStatus("待機中：「ジャービス」で呼んでください");
            } catch (Exception ex) {
                showResult("音声待機に失敗しました", ex.getMessage(), "http://127.0.0.1:8765/");
                stopSelf();
            }
        }, err -> {
            showResult("音声モデルを読み込めません", err.getMessage(), "http://127.0.0.1:8765/");
            stopSelf();
        });
        return START_NOT_STICKY;
    }

    private Notification statusNotification(String text) {
        Intent stop = new Intent(this, WakeService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 321, stop, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 320, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("JARVIS Wake 1.4")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(null, "待機停止", stopPi).build())
                .build();
    }

    private void updateStatus(String text) {
        getSystemService(NotificationManager.class).notify(300, statusNotification(text));
    }

    private void showResult(String title, String body, String rawUrl) {
        String url = safeUrl(rawUrl);
        PendingIntent tap = PendingIntent.getActivity(this, 401,
                new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, NOTIFICATION)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle(title)
                .setContentText(body == null ? "" : body)
                .setStyle(new Notification.BigTextStyle().bigText(body == null ? "" : body))
                .setContentIntent(tap).setAutoCancel(true).build();
        getSystemService(NotificationManager.class).notify(301, n);
    }

    private String safeUrl(String url) {
        if (url != null && (url.equals("https://www.youtube.com/") || url.startsWith("https://www.youtube.com/results?")
                || url.equals("https://www.google.com/maps") || url.startsWith("https://www.google.com/maps/")
                || url.startsWith("https://www.google.com/search?"))) return url;
        return "http://127.0.0.1:8765/";
    }

    @Override public void onPartialResult(String json) {
        String phrase = decode(json, "partial");
        if (!active) return;
        if (WakeParser.hasWakeWord(phrase) && SystemClock.elapsedRealtime() - lastWake > 3500) armWake();
    }
    @Override public void onResult(String json) { onSpoken(decode(json, "text")); }
    @Override public void onFinalResult(String json) { onSpoken(decode(json, "text")); }
    @Override public void onError(Exception e) {
        showResult("音声認識でエラー", e.getMessage(), null);
        stopSelf();
    }
    @Override public void onTimeout() { /* Continuous listening should not time out. */ }

    private String decode(String json, String field) {
        try { return new JSONObject(json).optString(field, "").trim(); }
        catch (Exception e) { return ""; }
    }

    private void armWake() {
        lastWake = SystemClock.elapsedRealtime();
        armedUntil = lastWake + COMMAND_WINDOW_MS;
        updateStatus("呼びかけを認識。次の命令をどうぞ");
        SpeechService receiver = speech;
        if (receiver != null) receiver.setPause(true);
        if (speaker != null) speaker.speak("はい、お呼びでしょうか", TextToSpeech.QUEUE_FLUSH, null, "jarvis-wake");
        main.postDelayed(() -> { if (active && speech != null) speech.setPause(false); }, 1900);
        showResult("ジャービスが反応しました", "10秒以内に命令を話してください。タップすると画面が開きます。", null);
    }

    private void onSpoken(String spoken) {
        if (!active || spoken == null || spoken.isEmpty()) return;
        long now = SystemClock.elapsedRealtime();
        synchronized (lock) {
            boolean hasWord = WakeParser.hasWakeWord(spoken);
            if (hasWord && now - lastWake > 3500) armWake();
            if (now > armedUntil) return;
            String command = hasWord ? WakeParser.afterWakeWord(spoken) : spoken;
            if (command.isEmpty()) return;
            // Do not forward the wake word itself or duplicate recognizer events.
            if (command.equals(lastCommand) && now - lastCommandAt < 5000) return;
            lastCommand = command; lastCommandAt = now; armedUntil = 0;
            updateStatus("命令を処理中…");
            new Thread(() -> sendLocalCommand(command), "jarvis-local-request").start();
        }
    }

    private void sendLocalCommand(String command) {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL("http://127.0.0.1:8765/api/chat").openConnection();
            con.setConnectTimeout(3000); con.setReadTimeout(18000);
            con.setRequestMethod("POST"); con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] payload = new JSONObject().put("message", command).toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = con.getOutputStream()) { out.write(payload); }
            int code = con.getResponseCode();
            if (code != 200) throw new IllegalStateException("サーバー HTTP " + code);
            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(con.getInputStream(), StandardCharsets.UTF_8))) {
                String line; while ((line = reader.readLine()) != null && body.length() < 15000) body.append(line);
            }
            JSONObject response = new JSONObject(body.toString());
            String reply = response.optString("reply", "受け付けました");
            String mediaAction = response.optString("media_action", "");
            if (!mediaAction.isEmpty()) {
                // Never fake success: transport controls only request a change in the app.
                String result = controlYoutubeMedia(mediaAction);
                showResult("JARVIS 音楽操作", result, null);
                sayAndReturnToListening(result);
            } else {
                if (reply.length() > 180) reply = reply.substring(0, 180) + "…";
                showResult("JARVIS: " + command, reply, response.optString("url", null));
                if ("app_search".equals(response.optString("mode", ""))) {
                    sayAndReturnToListening("検索候補を通知に用意しました。曲を選んでください。");
                }
            }
            updateStatus("待機中：「ジャービス」で呼んでください");
        } catch (Exception ex) {
            showResult("ジャービスに接続できません", "Termuxのサーバーを確認してください: " + ex.getMessage(), null);
            updateStatus("待機中（接続エラーあり）");
        } finally { if (con != null) con.disconnect(); }
    }

    /** Notification access is user-granted; we only inspect YouTube's media sessions.
     *  No notification body is read or stored by the listener.
     */
    private String controlYoutubeMedia(String action) {
        if (!("play".equals(action) || "pause".equals(action) || "next".equals(action)))
            return "その再生操作には対応していません。";
        try {
            MediaSessionManager manager = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
            List<MediaController> sessions = manager.getActiveSessions(
                    new ComponentName(this, MediaAccessListener.class));
            MediaController chosen = null;
            int highest = -1;
            for (MediaController c : sessions) {
                String pkg = c.getPackageName();
                if (!("com.google.android.youtube".equals(pkg)
                        || "com.google.android.apps.youtube.music".equals(pkg))) continue;
                PlaybackState st = c.getPlaybackState();
                int score = (st != null && st.getState() == PlaybackState.STATE_PLAYING) ? 3 :
                        (st != null && st.getState() == PlaybackState.STATE_PAUSED) ? 2 : 1;
                if (score > highest) { highest = score; chosen = c; }
            }
            if (chosen == null)
                return "操作できるYouTubeの再生が見つかりません。先に曲を再生してください。";
            PlaybackState state = chosen.getPlaybackState();
            long available = state == null ? 0 : state.getActions();
            MediaController.TransportControls controls = chosen.getTransportControls();
            if ("pause".equals(action)) {
                if ((available & (PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)) == 0)
                    return "現在のYouTube再生は一時停止操作に対応していません。";
                controls.pause();
                return "YouTubeに一時停止を依頼しました。";
            }
            if ("play".equals(action)) {
                if ((available & (PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PLAY_PAUSE)) == 0)
                    return "現在のYouTube再生は再開操作に対応していません。";
                controls.play();
                return "YouTubeに再生再開を依頼しました。";
            }
            if ((available & PlaybackState.ACTION_SKIP_TO_NEXT) == 0)
                return "現在のYouTube再生は次の曲への移動に対応していません。";
            controls.skipToNext();
            return "YouTubeに次の曲への移動を依頼しました。";
        } catch (SecurityException ex) {
            return "音楽操作には通知へのアクセス許可が必要です。JARVIS Wakeの設定から許可してください。";
        } catch (RuntimeException ex) {
            return "音楽操作を実行できませんでした。YouTubeの再生状態と通知設定を確認してください。";
        }
    }

    private void sayAndReturnToListening(String text) {
        main.post(() -> {
            if (!active || speaker == null) return;
            SpeechService current = speech;
            if (current != null) current.setPause(true);
            speaker.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-music-response");
            long pauseMs = Math.min(6500L, Math.max(2200L, text.length() * 125L));
            main.postDelayed(() -> {
                if (active && speech != null) speech.setPause(false);
            }, pauseMs);
        });
    }

    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() {
        active = false;
        SpeechService oldSpeech = speech; speech = null;
        if (oldSpeech != null) { oldSpeech.stop(); oldSpeech.shutdown(); }
        if (speaker != null) { speaker.stop(); speaker.shutdown(); speaker = null; }
        Model oldModel = model; model = null;
        if (oldModel != null) oldModel.close();
        super.onDestroy();
    }
}
