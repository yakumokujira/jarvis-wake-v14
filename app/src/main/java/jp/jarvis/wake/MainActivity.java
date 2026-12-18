package jp.jarvis.wake;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** User must explicitly start microphone monitoring from this visible screen. */
public final class MainActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(40, 60, 40, 24);
        TextView text = new TextView(this);
        text.setTextSize(18);
        text.setText("JARVIS Wake 1.5（音楽操作試作版）\n\n「待機を開始」で、画面を閉じても「ジャービス」を検出できるか試します。\n\nマイク音声は端末内のVoskで処理し、音声ファイルは保存しません。呼びかけ後の命令文のみ、端末内のJARVIS（127.0.0.1）へ送ります。\n\n常駐中は通知が表示されます。停止ボタンから終了できます。\n\n再生中のYouTube/YouTube Musicの停止・再開・次の曲には、通知へのアクセス許可が必要です。権限上は他アプリの通知にもアクセスできるため、許可前に内容を確認してください。JARVISは通知本文を記録しません。\n\n※ Android 17によってマイクが停止される場合があります。再起動後は、この画面から再開してください。");
        root.addView(text);
        Button start = new Button(this);
        start.setText("マイク待機を開始");
        start.setOnClickListener(v -> requestAndStart());
        root.addView(start);
        Button stop = new Button(this);
        stop.setText("マイク待機を停止");
        stop.setOnClickListener(v -> {
            Intent intent = new Intent(this, WakeService.class);
            intent.setAction(WakeService.ACTION_STOP);
            startService(intent);
        });
        root.addView(stop);
        Button open = new Button(this);
        open.setText("JARVIS画面を開く");
        open.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:8765/"))));
        root.addView(open);
        Button mediaAccess = new Button(this);
        mediaAccess.setText("音楽操作の許可設定（通知アクセス）");
        mediaAccess.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        root.addView(mediaAccess);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
    }

    private void requestAndStart() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 12);
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 13);
            return;
        }
        try { startForegroundService(new Intent(this, WakeService.class)); }
        catch (RuntimeException ex) { new android.app.AlertDialog.Builder(this).setMessage("開始できません: " + ex.getMessage()).setPositiveButton("OK", null).show(); }
    }

    @Override public void onRequestPermissionsResult(int req, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(req, permissions, results);
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) requestAndStart();
    }
}
