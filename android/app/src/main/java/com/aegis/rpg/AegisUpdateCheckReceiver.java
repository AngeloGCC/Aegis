package com.aegis.rpg;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class AegisUpdateCheckReceiver extends BroadcastReceiver {

    public static final String CHANNEL_UPDATES = "aegis_updates";
    private static final String PREFS_UPDATES = "aegis_update_prefs";
    private static final String KEY_LAST_NOTIFIED_VER = "last_notified_version";
    private static final String GITHUB_LATEST_API = "https://api.github.com/repos/AngeloGCC/Aegis/releases/latest";

    public static void ensureUpdateChannel(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_UPDATES,
                    "Atualizações do Aegis System",
                    NotificationManager.IMPORTANCE_HIGH
            );
            ch.setDescription("Avisa automaticamente quando uma nova versão do Aegis System é publicada");
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    public static void schedule(Context context) {
        ensureUpdateChannel(context);
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent intent = new Intent(context, AegisUpdateCheckReceiver.class);
        intent.setAction("com.aegis.rpg.ACTION_CHECK_UPDATE");
        PendingIntent pi = PendingIntent.getBroadcast(
                context,
                401,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        // Checa em segundo plano a cada ~6 horas (econômico em bateria e funciona com o app fechado)
        long firstTrigger = System.currentTimeMillis() + (15L * 60L * 1000L);
        am.setInexactRepeating(
                AlarmManager.RTC_WAKEUP,
                firstTrigger,
                AlarmManager.INTERVAL_HALF_DAY / 2L,
                pi
        );
    }

    public static void postUpdateNotification(Context context, String version, String notes) {
        ensureUpdateChannel(context);
        Intent intent = new Intent(context, MainActivity.class);
        intent.putExtra("open_tab", "config");
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                context,
                402,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        String body = (notes != null && !notes.trim().isEmpty())
                ? notes.trim()
                : "Toque aqui para abrir o Aegis System e atualizar em 1 clique.";
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_UPDATES)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("🚀 Aegis System v" + version + " disponível!")
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pi);

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(402, builder.build());
            } catch (SecurityException ignored) {
            }
        }
    }

    private static int compareSemver(String a, String b) {
        String[] pa = (a == null ? "0" : a.replaceFirst("^[vV]", "")).split("\\.");
        String[] pb = (b == null ? "0" : b.replaceFirst("^[vV]", "")).split("\\.");
        for (int i = 0; i < 3; i++) {
            int na = parsePart(pa, i);
            int nb = parsePart(pb, i);
            if (na != nb) return Integer.compare(na, nb);
        }
        return 0;
    }

    private static int parsePart(String[] parts, int idx) {
        if (idx >= parts.length) return 0;
        String digits = parts[idx].replaceAll("[^0-9].*$", "");
        if (digits.isEmpty()) return 0;
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String getInstalledVersion(Context context) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (pi != null && pi.versionName != null) return pi.versionName;
        } catch (Exception ignored) {
        }
        return "3.4.2";
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            schedule(context);
            SharedPreferences remPrefs = context.getSharedPreferences(AegisStatusWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
            if (remPrefs.getBoolean(AegisReminderReceiver.KEY_NOTIF_ENABLED, true)) {
                AegisReminderReceiver.scheduleDailyAlarm(
                        context,
                        true,
                        remPrefs.getInt(AegisReminderReceiver.KEY_NOTIF_HOUR, 20),
                        remPrefs.getInt(AegisReminderReceiver.KEY_NOTIF_MIN, 0)
                );
            }
            return;
        }

        final PendingResult pr = goAsync();
        final Context appCtx = context.getApplicationContext();
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(GITHUB_LATEST_API);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "AegisSystem-Android-UpdateCheck");
                if (conn.getResponseCode() != 200) return;

                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }

                JSONObject gh = new JSONObject(sb.toString());
                String remoteVer = gh.optString("tag_name", "").replaceFirst("^[vV]", "").trim();
                if (remoteVer.isEmpty()) return;

                String localVer = getInstalledVersion(appCtx);
                if (compareSemver(remoteVer, localVer) <= 0) return;

                SharedPreferences prefs = appCtx.getSharedPreferences(PREFS_UPDATES, Context.MODE_PRIVATE);
                String lastNotified = prefs.getString(KEY_LAST_NOTIFIED_VER, "");
                if (remoteVer.equals(lastNotified)) return;

                prefs.edit().putString(KEY_LAST_NOTIFIED_VER, remoteVer).apply();
                String body = gh.optString("body", "").split("\n")[0];
                if (body.length() > 140) body = body.substring(0, 140) + "…";
                postUpdateNotification(appCtx, remoteVer, body);
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
                pr.finish();
            }
        }).start();
    }
}
