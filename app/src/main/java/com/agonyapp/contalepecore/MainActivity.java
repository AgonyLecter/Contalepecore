package com.agonyapp.contalepecore;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.view.ViewGroup;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;

import java.util.Locale;

public class MainActivity extends Activity {
    static final String CH = "villa_lana";
    static final int AWAY_BASE = 500, AWAY_MAX = 10;

    WebView web;
    TextToSpeech tts;
    boolean ttsOk = false;
    Ringtone ringtone;
    PermissionRequest pendingPerm;
    final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        web = new WebView(this);
        web.setBackgroundColor(0xff000000);
        setContentView(web);
        hideBars();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);

        // La tastiera non ridimensiona le app a schermo intero: adatto l'altezza a mano
        web.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            Rect r = new Rect();
            web.getWindowVisibleDisplayFrame(r);
            int full = web.getRootView().getHeight();
            ViewGroup.LayoutParams lp = web.getLayoutParams();
            int want = (full - r.bottom > full * 0.15) ? r.bottom : ViewGroup.LayoutParams.MATCH_PARENT;
            if (lp != null && lp.height != want) { lp.height = want; web.setLayoutParams(lp); }
        });
        web.addJavascriptInterface(new Bridge(), "Android");
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest r) {
                runOnUiThread(() -> {
                    if (hasCam()) r.grant(r.getResources());
                    else {
                        pendingPerm = r;
                        requestPermissions(new String[]{Manifest.permission.CAMERA}, 7);
                    }
                });
            }
        });
        web.loadUrl("file:///android_asset/index.html");

        tts = new TextToSpeech(this, st -> {
            if (st == TextToSpeech.SUCCESS) {
                int r = tts.setLanguage(Locale.ITALIAN);
                ttsOk = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
                if (!ttsOk) { tts.setLanguage(Locale.getDefault()); ttsOk = true; }
            }
        });
        createChannel(this);
    }

    boolean hasCam() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] g) {
        if (code == 7 && pendingPerm != null) {
            if (g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) pendingPerm.grant(pendingPerm.getResources());
            else pendingPerm.deny();
            pendingPerm = null;
        }
    }

    void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override
    public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) hideBars();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        cancelAway(this);
        web.evaluateJavascript("window.onBackIn&&window.onBackIn()", null);
    }

    @Override
    protected void onPause() {
        web.evaluateJavascript("window.onAway&&window.onAway()", null);
        if (ringtone != null) ringtone.stop();
        web.onPause();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        web.evaluateJavascript("window.onBack?window.onBack():0", null);
    }

    @Override
    protected void onDestroy() {
        if (tts != null) tts.shutdown();
        if (ringtone != null) ringtone.stop();
        super.onDestroy();
    }

    class Bridge {
        @JavascriptInterface
        public void vibrate(String json) {
            try {
                JSONArray a = new JSONArray(json);
                long[] p = new long[a.length() + 1];
                p[0] = 0;
                for (int i = 0; i < a.length(); i++) p[i + 1] = a.getLong(i);
                Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (v == null || !v.hasVibrator()) return;
                if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(p, -1));
                else v.vibrate(p, -1);
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void torch(String json) {
            try {
                final JSONArray a = new JSONArray(json);
                final CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
                String id = null;
                for (String c : cm.getCameraIdList()) {
                    Boolean f = cm.getCameraCharacteristics(c).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    if (f != null && f) { id = c; break; }
                }
                if (id == null) return;
                final String cid = id;
                long t = 0;
                for (int i = 0; i < a.length(); i++) {
                    final boolean on = i % 2 == 0;
                    h.postDelayed(() -> { try { cm.setTorchMode(cid, on); } catch (Exception ignored) { } }, t);
                    t += a.getLong(i);
                }
                h.postDelayed(() -> { try { cm.setTorchMode(cid, false); } catch (Exception ignored) { } }, t);
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void brightness(final float v) {
            runOnUiThread(() -> {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = v < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE : Math.max(0.01f, Math.min(1f, v));
                getWindow().setAttributes(lp);
            });
        }

        @JavascriptInterface
        public void speak(String t, float pitch, float rate, int queue) {
            if (!ttsOk) return;
            tts.setPitch(Math.max(0.1f, pitch));
            tts.setSpeechRate(Math.max(0.3f, rate));
            tts.speak(t, queue == 1 ? TextToSpeech.QUEUE_ADD : TextToSpeech.QUEUE_FLUSH, null, "u" + System.nanoTime());
        }

        @JavascriptInterface
        public void silence(int ms) {
            if (ttsOk) tts.playSilentUtterance(ms, TextToSpeech.QUEUE_ADD, "s" + System.nanoTime());
        }

        @JavascriptInterface
        public void stopSpeak() {
            if (ttsOk) tts.stop();
        }

        @JavascriptInterface
        public void notifSound() {
            try {
                Ringtone r = RingtoneManager.getRingtone(getApplicationContext(), RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION));
                if (r != null) r.play();
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void ring(final boolean on) {
            runOnUiThread(() -> {
                try {
                    if (on) {
                        if (ringtone == null) ringtone = RingtoneManager.getRingtone(getApplicationContext(), RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE));
                        if (ringtone != null && !ringtone.isPlaying()) ringtone.play();
                    } else if (ringtone != null) ringtone.stop();
                } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public int battery() {
            try {
                BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
                return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            } catch (Exception e) { return -1; }
        }

        @JavascriptInterface
        public void notify(String title, String text) {
            post(MainActivity.this, title, text, (int) (System.currentTimeMillis() % 100000));
        }

        @JavascriptInterface
        public void away(String json) { scheduleAway(MainActivity.this, json); }

        @JavascriptInterface
        public void cancelAway() { MainActivity.cancelAway(MainActivity.this); }

        @JavascriptInterface
        public void requestNotif() {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
                runOnUiThread(() -> requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 8));
        }

        @JavascriptInterface
        public void setIcon(String which) {
            try {
                PackageManager pm = getPackageManager();
                ComponentName a = new ComponentName(MainActivity.this, "com.agonyapp.contalepecore.Pecore");
                ComponentName b = new ComponentName(MainActivity.this, "com.agonyapp.contalepecore.Persone");
                boolean p = "persone".equals(which);
                pm.setComponentEnabledSetting(p ? b : a, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
                pm.setComponentEnabledSetting(p ? a : b, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
            } catch (Exception ignored) { }
        }

        @JavascriptInterface
        public void exit() { runOnUiThread(() -> finishAndRemoveTask()); }
    }

    static void createChannel(Context c) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH, "Villa Lana", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Promemoria della terapia");
            ((NotificationManager) c.getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        }
    }

    static void post(Context c, String title, String text, int id) {
        try {
            createChannel(c);
            Intent i = new Intent(c, MainActivity.class);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification.Builder nb = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CH) : new Notification.Builder(c);
            nb.setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(pi);
            if (Build.VERSION.SDK_INT < 26) nb.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
            ((NotificationManager) c.getSystemService(NOTIFICATION_SERVICE)).notify(id, nb.build());
        } catch (Exception ignored) { }
    }

    static void scheduleAway(Context c, String json) {
        try {
            cancelAway(c);
            JSONArray a = new JSONArray(json);
            AlarmManager am = (AlarmManager) c.getSystemService(ALARM_SERVICE);
            for (int i = 0; i < a.length() && i < AWAY_MAX; i++) {
                JSONArray e = a.getJSONArray(i);
                Intent it = new Intent(c, NotifReceiver.class);
                it.putExtra("t", e.getString(1));
                it.putExtra("x", e.getString(2));
                it.putExtra("id", AWAY_BASE + i);
                PendingIntent pi = PendingIntent.getBroadcast(c, AWAY_BASE + i, it, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                long at = System.currentTimeMillis() + e.getLong(0) * 1000L;
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (Exception ignored) { }
    }

    static void cancelAway(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(ALARM_SERVICE);
            for (int i = 0; i < AWAY_MAX; i++) {
                Intent it = new Intent(c, NotifReceiver.class);
                PendingIntent pi = PendingIntent.getBroadcast(c, AWAY_BASE + i, it, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_NO_CREATE);
                if (pi != null) { am.cancel(pi); pi.cancel(); }
            }
        } catch (Exception ignored) { }
    }
}
