package fr.nancypietons.souffle;

import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.view.WindowManager;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.webkit.JavascriptInterface;

import org.json.JSONObject;

import java.util.Locale;

/** Ce que la page peut demander au téléphone. */
public class Bridge {
    private final MainActivity act;
    volatile String pendingTech;
    volatile String pendingAlert;

    private TextToSpeech tts;
    private volatile boolean ttsReady = false;

    Bridge(MainActivity act) {
        this.act = act;
        tts = new TextToSpeech(act.getApplicationContext(), status -> {
            if (status == TextToSpeech.SUCCESS && tts != null) {
                int r = tts.setLanguage(Locale.FRENCH);
                ttsReady = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
                tts.setSpeechRate(0.9f);
            }
        });
    }

    /** Lit un texte à voix haute. Renvoie false si aucune voix française n'est disponible. */
    @JavascriptInterface
    public boolean speak(String text) {
        if (!ttsReady || tts == null || text == null || text.isEmpty()) return false;
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "souffle");
        return true;
    }

    @JavascriptInterface
    public void stopSpeak() {
        if (tts != null) tts.stop();
    }

    void shutdown() {
        if (tts != null) {
            tts.shutdown();
            tts = null;
        }
    }

    @JavascriptInterface
    public String status() {
        JSONObject o = new JSONObject();
        try {
            o.put("usage", Detector.hasUsage(act));
            o.put("notif", Detector.hasNotif(act));
            o.put("enabled", Detector.prefs(act).getBoolean("enabled", false));
            o.put("sens", Detector.prefs(act).getInt("sens", 1));
            PowerManager pm = (PowerManager) act.getSystemService(android.content.Context.POWER_SERVICE);
            o.put("battery", pm != null && pm.isIgnoringBatteryOptimizations(act.getPackageName()));
            o.put("last", Detector.prefs(act).getString("lastCheck", ""));
            o.put("version", act.getPackageManager().getPackageInfo(act.getPackageName(), 0).versionName);
        } catch (Exception ignored) {}
        return o.toString();
    }

    @JavascriptInterface
    public void openUsageSettings() {
        Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
        i.setData(Uri.parse("package:" + act.getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            act.startActivity(i);
        } catch (Exception e) {
            Intent plain = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(plain);
        }
    }

    @JavascriptInterface
    public void requestNotif() {
        if (Build.VERSION.SDK_INT >= 33) {
            act.runOnUiThread(() -> act.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1));
        } else {
            openNotifSettings();
        }
    }

    @JavascriptInterface
    public void openNotifSettings() {
        Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, act.getPackageName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        act.startActivity(i);
    }

    /** Garde l'écran allumé pendant un exercice, pour qu'il ne s'arrête pas en cours. */
    @JavascriptInterface
    public void keepAwake(boolean on) {
        act.runOnUiThread(() -> {
            if (on) act.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else act.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
    }

    /** Demande à Android de ne pas mettre Souffle en sommeil, pour que la détection continue. */
    @JavascriptInterface
    @SuppressWarnings("BatteryLife")
    public void openBatterySettings() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + act.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Exception e) {
            Intent i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        }
    }

    @JavascriptInterface
    public void setEnabled(boolean on) {
        Detector.prefs(act).edit().putBoolean("enabled", on).apply();
        if (on) Detector.schedule(act);
        else Detector.cancel(act);
    }

    @JavascriptInterface
    public void setSens(int s) {
        if (s < 0 || s > 2) return;
        Detector.prefs(act).edit().putInt("sens", s).apply();
    }

    @JavascriptInterface
    public String checkNow() {
        return Detector.check(act, false).toString();
    }

    @JavascriptInterface
    public void testAlert() {
        Detector.notifyStress(act, "Ceci est un essai : voilà à quoi ressemblera une alerte.", "test", "soupir", true);
    }

    @JavascriptInterface
    public String alerts() {
        return Detector.prefs(act).getString("alerts", "[]");
    }

    @JavascriptInterface
    public void rateAlert(String id, String verdict) {
        Detector.rate(act, id, verdict);
    }

    @JavascriptInterface
    public String consumeLaunch() {
        JSONObject o = new JSONObject();
        try {
            if (pendingTech != null) {
                o.put("tech", pendingTech);
                o.put("alert", pendingAlert == null ? "" : pendingAlert);
            }
        } catch (Exception ignored) {}
        pendingTech = null;
        pendingAlert = null;
        return o.toString();
    }

    @JavascriptInterface
    public void vibrate(int ms) {
        try {
            android.os.Vibrator v = (android.os.Vibrator) act.getSystemService(android.content.Context.VIBRATOR_SERVICE);
            if (v != null && v.hasVibrator()) {
                v.vibrate(android.os.VibrationEffect.createOneShot(Math.max(10, Math.min(ms, 200)), android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Exception ignored) {}
    }
}
