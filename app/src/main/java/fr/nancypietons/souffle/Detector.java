package fr.nancypietons.souffle;

import android.Manifest;
import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Process;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

/**
 * Détection du stress à partir de l'usage du téléphone.
 * Tout est calculé sur le téléphone. Rien n'est envoyé ailleurs.
 *
 * Signaux sur les 15 dernières minutes :
 *  - changements rapides d'application, comparés à ta moyenne personnelle ;
 *  - déverrouillages répétés ;
 *  - usage prolongé la nuit (23 h - 5 h).
 */
public final class Detector {
    static final String PREFS = "souffle";
    static final String CHANNEL = "stress";
    static final int JOB_ID = 4242;
    static final long WINDOW = 15 * 60 * 1000L;

    // Sensibilité : 0 = douce, 1 = normale, 2 = attentive
    static final double[] FACTOR = {3.0, 2.2, 1.6};
    static final int[] MIN_SWITCH = {14, 10, 7};
    static final int[] MIN_UNLOCK = {8, 6, 4};
    static final long[] NIGHT_MIN = {12, 9, 6};
    static final long[] COOLDOWN_MIN = {120, 90, 60};

    // Codes d'événements Android (valeurs fixes de UsageEvents.Event)
    static final int EV_FOREGROUND = 1;
    static final int EV_SCREEN_ON = 15;
    static final int EV_SCREEN_OFF = 16;
    static final int EV_UNLOCK = 18;

    private Detector() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean hasUsage(Context c) {
        AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
        int mode;
        if (Build.VERSION.SDK_INT >= 29) {
            mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
        } else {
            mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
        }
        if (mode == AppOpsManager.MODE_DEFAULT) {
            return c.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED;
        }
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    static boolean hasNotif(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        return nm.areNotificationsEnabled();
    }

    static void ensureChannel(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Moments de stress", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("Une proposition de pratique quand ton usage du téléphone s'agite.");
        nm.createNotificationChannel(ch);
    }

    static void schedule(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(c, DetectJob.class))
                .setPeriodic(WINDOW)
                .setPersisted(true)
                .build();
        js.schedule(job);
    }

    static void cancel(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        js.cancel(JOB_ID);
    }

    static boolean isScheduled(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        return js.getPendingJob(JOB_ID) != null;
    }

    /** Analyse les 15 dernières minutes. Renvoie le relevé en JSON. */
    static synchronized JSONObject check(Context c, boolean allowAlert) {
        JSONObject out = new JSONObject();
        SharedPreferences p = prefs(c);
        long now = System.currentTimeMillis();
        try {
            out.put("t", now);
            if (!hasUsage(c)) {
                out.put("err", "permission");
                p.edit().putString("lastCheck", out.toString()).apply();
                return out;
            }
            long from = now - WINDOW;
            UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
            UsageEvents events = usm.queryEvents(from, now);
            UsageEvents.Event e = new UsageEvents.Event();

            int switches = 0, unlocks = 0, foregrounds = 0;
            String last = null;
            long screenStart = -1, useMs = 0;
            boolean sawScreen = false;
            String self = c.getPackageName();

            while (events.hasNextEvent()) {
                events.getNextEvent(e);
                int type = e.getEventType();
                if (type == EV_FOREGROUND) {
                    String pkg = e.getPackageName();
                    foregrounds++;
                    if (last != null && !pkg.equals(last) && !pkg.equals(self)) switches++;
                    last = pkg;
                } else if (type == EV_UNLOCK) {
                    unlocks++;
                } else if (type == EV_SCREEN_ON) {
                    sawScreen = true;
                    if (screenStart < 0) screenStart = e.getTimeStamp();
                } else if (type == EV_SCREEN_OFF) {
                    sawScreen = true;
                    long start = screenStart < 0 ? from : screenStart;
                    useMs += Math.max(0, e.getTimeStamp() - start);
                    screenStart = -1;
                }
            }
            if (screenStart >= 0) useMs += now - screenStart;
            if (!sawScreen && foregrounds > 0) useMs = WINDOW;

            int sens = p.getInt("sens", 1);
            float base = p.getFloat("base", -1f);
            int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            boolean night = hour >= 23 || hour < 5;

            int needSwitch = Math.max(MIN_SWITCH[sens], (int) Math.ceil((base < 0 ? 0 : base) * FACTOR[sens]));
            String reason = null;
            String kind = null;
            if (switches >= needSwitch) {
                reason = "Tu passes très vite d'une application à l'autre : " + switches + " changements en 15 minutes.";
                kind = "switch";
            } else if (unlocks >= MIN_UNLOCK[sens]) {
                reason = "Tu déverrouilles souvent ton téléphone : " + unlocks + " fois en 15 minutes.";
                kind = "unlock";
            } else if (night && useMs >= NIGHT_MIN[sens] * 60000L) {
                reason = "Tu es sur ton téléphone tard dans la nuit.";
                kind = "night";
            }

            // Moyenne personnelle des changements d'application, mise à jour quand le téléphone sert
            if (foregrounds > 0) {
                base = base < 0 ? switches : base * 0.9f + switches * 0.1f;
                p.edit().putFloat("base", base).apply();
            }

            out.put("sw", switches);
            out.put("un", unlocks);
            out.put("use", Math.round(useMs / 60000.0));
            out.put("base", Math.round(base * 10) / 10.0);
            out.put("need", needSwitch);
            out.put("night", night);
            if (reason != null) out.put("reason", reason);

            if (reason != null && allowAlert && p.getBoolean("enabled", false)) {
                long lastAlert = p.getLong("lastAlert", 0);
                if (now - lastAlert >= COOLDOWN_MIN[sens] * 60000L) {
                    notifyStress(c, reason, kind, night ? "coherence" : "soupir", false);
                    out.put("alerted", true);
                }
            }
            p.edit().putString("lastCheck", out.toString()).apply();
        } catch (Exception ex) {
            try { out.put("err", String.valueOf(ex.getMessage())); } catch (Exception ignored) {}
        }
        return out;
    }

    static void notifyStress(Context c, String reason, String kind, String tech, boolean test) {
        SharedPreferences p = prefs(c);
        long now = System.currentTimeMillis();
        String id = "a" + now;
        try {
            JSONArray arr = new JSONArray(p.getString("alerts", "[]"));
            JSONObject a = new JSONObject();
            a.put("id", id);
            a.put("ts", now);
            a.put("reason", reason);
            a.put("kind", kind);
            a.put("tech", tech);
            a.put("test", test);
            JSONArray next = new JSONArray();
            next.put(a);
            for (int i = 0; i < arr.length() && i < 199; i++) next.put(arr.get(i));
            SharedPreferences.Editor ed = p.edit().putString("alerts", next.toString());
            if (!test) ed.putLong("lastAlert", now);
            ed.apply();
        } catch (Exception ignored) {}

        Intent open = new Intent(c, MainActivity.class)
                .putExtra("tech", tech)
                .putExtra("alert", id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, (int) (now % 100000), open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("30 secondes pour souffler ?")
                .setContentText(reason)
                .setStyle(new Notification.BigTextStyle().bigText(reason))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            nm.notify(1, n);
        } catch (SecurityException ignored) {}
    }

    static void rate(Context c, String id, String verdict) {
        SharedPreferences p = prefs(c);
        try {
            JSONArray arr = new JSONArray(p.getString("alerts", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject a = arr.getJSONObject(i);
                if (id.equals(a.optString("id"))) a.put("verdict", verdict);
            }
            p.edit().putString("alerts", arr.toString()).apply();
        } catch (Exception ignored) {}
    }
}
