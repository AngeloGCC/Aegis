package com.aegis.rpg;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

public class AegisReminderReceiver extends BroadcastReceiver {

    public static final String CHANNEL_ID = "aegis_reminders";
    public static final String KEY_NOTIF_ENABLED = "notif_enabled";
    public static final String KEY_NOTIF_HOUR = "notif_hour";
    public static final String KEY_NOTIF_MIN = "notif_min";

    public static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "Lembretes AEGIS",
                    NotificationManager.IMPORTANCE_DEFAULT
            );
            ch.setDescription("Check-ins pendentes, alertas de nós enferrujando e Julgamento de Domingo");
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    public static void postNotification(Context context, int id, String title, String body, String targetTab) {
        ensureChannel(context);
        Intent intent = new Intent(context, MainActivity.class);
        intent.putExtra("open_tab", targetTab != null ? targetTab : "tree");
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                context,
                id,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(pi);

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(id, builder.build());
            } catch (SecurityException ignored) {
            }
        }
    }

    public static void scheduleDailyAlarm(Context context, boolean enabled, int hour, int minute) {
        SharedPreferences prefs = context.getSharedPreferences(AegisStatusWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putBoolean(KEY_NOTIF_ENABLED, enabled)
                .putInt(KEY_NOTIF_HOUR, hour)
                .putInt(KEY_NOTIF_MIN, minute)
                .apply();

        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent intent = new Intent(context, AegisReminderReceiver.class);
        PendingIntent pi = PendingIntent.getBroadcast(
                context,
                201,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        if (!enabled) {
            am.cancel(pi);
            return;
        }

        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis() + 5000) {
            cal.add(Calendar.DAY_OF_YEAR, 1);
        }

        am.setInexactRepeating(
                AlarmManager.RTC_WAKEUP,
                cal.getTimeInMillis(),
                AlarmManager.INTERVAL_DAY,
                pi
        );
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        SharedPreferences prefs = context.getSharedPreferences(AegisStatusWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_NOTIF_ENABLED, true)) return;

        String raw = prefs.getString(AegisStatusWidgetProvider.KEY_SNAPSHOT, null);
        int pending = 0;
        JSONArray rustArr = null;
        if (raw != null) {
            try {
                JSONObject data = new JSONObject(raw);
                int done = data.optInt("checkinDone", 0);
                int total = data.optInt("checkinTotal", 0);
                pending = Math.max(0, total - done);
                rustArr = data.optJSONArray("rustingNodes");
            } catch (Exception ignored) {
            }
        }

        if (pending > 0) {
            postNotification(
                    context,
                    301,
                    "✅ AEGIS — Check-in Pendente",
                    "Você ainda tem " + pending + " tarefa(s) diária(s) pendente(s) hoje!",
                    "checkin"
            );
        }

        if (rustArr != null && rustArr.length() > 0) {
            JSONObject top = rustArr.optJSONObject(0);
            if (top != null) {
                String msg = top.optString("icon", "⚠️") + " " + top.optString("name", "Nó") +
                        " está há " + top.optInt("days", 14) + " dias sem registro.";
                if (rustArr.length() > 1) {
                    msg += " (+" + (rustArr.length() - 1) + " enferrujando)";
                }
                postNotification(context, 302, "⚠️ AEGIS — Nó Enferrujando!", msg, "tree");
            }
        }

        Calendar now = Calendar.getInstance();
        if (now.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) {
            postNotification(
                    context,
                    303,
                    "⚖️ AEGIS — Julgamento de Domingo",
                    "Hora do fechamento semanal e auditoria da sua disciplina.",
                    "sunday"
            );
        }
    }
}
