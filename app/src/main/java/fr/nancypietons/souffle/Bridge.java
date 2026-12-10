package fr.nancypietons.souffle;

import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.view.WindowManager;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
                applyVoiceSettings();
            }
        });
    }

    /** Voix, vitesse et ton choisis par l'utilisateur. Par défaut : un peu plus lent et un peu plus grave. */
    private void applyVoiceSettings() {
        if (tts == null) return;
        android.content.SharedPreferences p = Detector.prefs(act);
        tts.setSpeechRate(p.getFloat("voiceRate", 0.85f));
        tts.setPitch(p.getFloat("voicePitch", 0.95f));
        String name = p.getString("voiceName", "");
        if (!name.isEmpty()) {
            try {
                for (Voice v : tts.getVoices()) {
                    if (name.equals(v.getName())) { tts.setVoice(v); break; }
                }
            } catch (Exception ignored) {}
        }
    }

    private List<Voice> frenchVoices() {
        List<Voice> out = new ArrayList<>();
        try {
            for (Voice v : tts.getVoices()) {
                Locale l = v.getLocale();
                if (l != null && "fr".equals(l.getLanguage()) && !v.getFeatures().contains("notInstalled")) out.add(v);
            }
        } catch (Exception ignored) {}
        Collections.sort(out, (a, b) -> {
            int na = a.isNetworkConnectionRequired() ? 1 : 0, nb = b.isNetworkConnectionRequired() ? 1 : 0;
            if (na != nb) return na - nb;
            return a.getName().compareTo(b.getName());
        });
        return out;
    }

    /** Les voix françaises du téléphone, et les réglages actuels. */
    @JavascriptInterface
    public String voices() {
        JSONObject o = new JSONObject();
        try {
            JSONArray arr = new JSONArray();
            if (ttsReady && tts != null) {
                for (Voice v : frenchVoices()) {
                    JSONObject j = new JSONObject();
                    j.put("name", v.getName());
                    j.put("country", v.getLocale().getCountry());
                    j.put("net", v.isNetworkConnectionRequired());
                    arr.put(j);
                }
            }
            android.content.SharedPreferences p = Detector.prefs(act);
            String cur = p.getString("voiceName", "");
            if (cur.isEmpty() && tts != null && tts.getVoice() != null) cur = tts.getVoice().getName();
            o.put("ready", ttsReady);
            o.put("list", arr);
            o.put("current", cur);
            o.put("rate", p.getFloat("voiceRate", 0.85f));
            o.put("pitch", p.getFloat("voicePitch", 0.95f));
        } catch (Exception ignored) {}
        return o.toString();
    }

    @JavascriptInterface
    public void setVoice(String name) {
        Detector.prefs(act).edit().putString("voiceName", name == null ? "" : name).apply();
        applyVoiceSettings();
    }

    @JavascriptInterface
    public void setVoiceParams(float rate, float pitch) {
        rate = Math.max(0.5f, Math.min(rate, 1.3f));
        pitch = Math.max(0.6f, Math.min(pitch, 1.4f));
        Detector.prefs(act).edit().putFloat("voiceRate", rate).putFloat("voicePitch", pitch).apply();
        applyVoiceSettings();
    }

    /** Ouvre les réglages Android de synthèse vocale, pour installer d'autres voix. */
    @JavascriptInterface
    public void openTtsSettings() {
        try {
            act.startActivity(new Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            act.startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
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
