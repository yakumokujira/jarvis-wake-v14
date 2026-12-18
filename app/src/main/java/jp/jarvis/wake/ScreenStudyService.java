package jp.jarvis.wake;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

/** Explicit, one-shot capture: Android permission -> 8s to switch apps -> OCR -> stop.
 * No screenshot is saved to disk, and no OCR content is submitted to JARVIS until user taps.
 */
public final class ScreenStudyService extends Service {
    public static final String ACTION_STOP = "jp.jarvis.wake.SCREEN_STOP";
    public static final String EXTRA_OCR = "jarvis_screen_ocr";
    private static final String CHANNEL = "jarvis_screen_reading";
    private static final String RESULT_CHANNEL = "jarvis_screen_result";
    private static final long DELAY_MS = 8500;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean captured = new AtomicBoolean(false);
    private long readyAt;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "JARVIS 画面読み取り", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(RESULT_CHANNEL, "JARVIS 画面認識結果", NotificationManager.IMPORTANCE_HIGH));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            stopSelf(); return START_NOT_STICKY;
        }
        if (projection != null) return START_NOT_STICKY;
        int resultCode = intent.getIntExtra("projection_result_code", 0);
        Intent resultData = Build.VERSION.SDK_INT >= 33
            ? intent.getParcelableExtra("projection_data", Intent.class)
            : (Intent) intent.getParcelableExtra("projection_data");
        if (resultCode == 0 || resultData == null) { stopSelf(); return START_NOT_STICKY; }
        try {
            Notification n = statusNotification();
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(310, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            else startForeground(310, n);
            MediaProjectionManager mgr = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            projection = mgr.getMediaProjection(resultCode, resultData);
            if (projection == null) throw new IllegalStateException("画面共有の許可がありません");
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { cleanup(); stopSelf(); }
            }, main);
            WindowManager wm = getSystemService(WindowManager.class);
            Rect bounds = Build.VERSION.SDK_INT >= 30 ? wm.getMaximumWindowMetrics().getBounds() : null;
            int w = bounds != null ? bounds.width() : getResources().getDisplayMetrics().widthPixels;
            int h = bounds != null ? bounds.height() : getResources().getDisplayMetrics().heightPixels;
            int density = getResources().getDisplayMetrics().densityDpi;
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
            readyAt = SystemClock.elapsedRealtime() + DELAY_MS;
            reader.setOnImageAvailableListener(src -> {
                Image frame = null;
                try {
                    frame = src.acquireLatestImage();
                    if (frame == null) return;
                    if (SystemClock.elapsedRealtime() < readyAt || !captured.compareAndSet(false, true)) return;
                    Bitmap bitmap = toBitmap(frame);
                    // Stop capturing before doing OCR. Do not persist bitmap or OCR text to disk.
                    if (projection != null) projection.stop();
                    runOcr(bitmap);
                } catch (Exception ex) {
                    showResult("画面の読み取りに失敗", "もう一度お試しください：" + ex.getMessage());
                    if (projection != null) projection.stop();
                } finally { if (frame != null) frame.close(); }
            }, main);
            display = projection.createVirtualDisplay("JARVIS-OneShot-Screen",
                w, h, density, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.getSurface(), null, main);
            main.postDelayed(() -> {
                if (!captured.get()) {
                    showResult("画面の取得ができませんでした", "保護された画面や共有対象の切替を確認してください");
                    if (projection != null) projection.stop();
                }
            }, 18000);
        } catch (Exception ex) {
            showResult("画面共有を開始できません", "許可・画面共有設定を確認してください：" + ex.getMessage());
            if (projection != null) projection.stop();
            else stopSelf();
        }
        return START_NOT_STICKY;
    }

    private static Bitmap toBitmap(Image frame) {
        Image.Plane plane = frame.getPlanes()[0];
        int width = frame.getWidth(), height = frame.getHeight();
        int extra = (plane.getRowStride() - plane.getPixelStride() * width) / plane.getPixelStride();
        Bitmap padded = Bitmap.createBitmap(width + Math.max(0, extra), height, Bitmap.Config.ARGB_8888);
        ByteBuffer buf = plane.getBuffer(); buf.rewind();
        padded.copyPixelsFromBuffer(buf);
        Bitmap crop = Bitmap.createBitmap(padded, 0, 0, width, height);
        padded.recycle();
        return crop;
    }

    private void runOcr(Bitmap bitmap) {
        com.google.mlkit.vision.text.TextRecognizer recognizer =
            TextRecognition.getClient(new JapaneseTextRecognizerOptions.Builder().build());
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener(result -> {
                String text = result.getText() == null ? "" : result.getText().trim();
                if (text.length() > 2800) text = text.substring(0, 2800);
                showResult("画面認識が完了", text.isEmpty() ? "文字が見つかりませんでした" : text);
            })
            .addOnFailureListener(err -> showResult("文字認識できませんでした", "別の画面でお試しください"))
            .addOnCompleteListener(task -> { recognizer.close(); bitmap.recycle(); });
    }

    private Notification statusNotification() {
        PendingIntent stop = PendingIntent.getService(this, 311,
            new Intent(this, ScreenStudyService.class).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("JARVIS 画面を一度だけ読み取ります")
            .setContentText("約8秒以内に読みたい画面に切り替えてください。停止可能です。")
            .setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "中止", stop).build())
            .build();
    }

    private void showResult(String title, String extracted) {
        Intent open = new Intent(this, MainActivity.class)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        open.putExtra(EXTRA_OCR, extracted);
        PendingIntent pi = PendingIntent.getActivity(this, 312, open,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification done = new Notification.Builder(this, RESULT_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(title).setContentText("タップして読み取った文字を確認")
            .setContentIntent(pi).setAutoCancel(true).build();
        getSystemService(NotificationManager.class).notify(313, done);
    }

    private void cleanup() {
        if (display != null) { display.release(); display = null; }
        if (reader != null) { reader.close(); reader = null; }
        projection = null;
    }
    @Override public void onDestroy() {
        MediaProjection old = projection;
        if (old != null) old.stop();
        cleanup();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
