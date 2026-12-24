package com.aegis.rpg;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

public class AegisReminderReceiver extends BroadcastReceiver {

    public static final String CHANNEL_ID = "aegis_reminders";
    public static final String KEY_NOTIF_ENABLED = "notif_enabled";
    public static final String KEY_MORNING_HOUR = "notif_morning_hour";
    public static final String KEY_MORNING_MIN = "notif_morning_min";
    public static final String KEY_NOTIF_HOUR = "notif_hour";
    public static final String KEY_NOTIF_MIN = "notif_min";
    public static final String EXTRA_SLOT = "reminder_slot";

    public static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "Lembretes AEGIS",
                    NotificationManager.IMPORTANCE_DEFAULT
            );
            ch.setDescription("Lembrete matinal, tarefas pendentes à noite, nós enferrujando e Julgamento de Domingo");
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    public static int resolveOwlDrawable(String mood) {
        if ("celebrate".equals(mood)) return R.drawable.owl_celebrate;
        if ("focused".equals(mood)) return R.drawable.owl_focused;
        if ("worried".equals(mood)) return R.drawable.owl_worried;
        if ("resting".equals(mood)) return R.drawable.owl_resting;
        return R.drawable.owl_happy;
    }

    public static void postNotification(Context context, int id, String title, String body, String targetTab) {
        postNotificationWithOwl(context, id, title, body, targetTab, "happy");
    }

    public static void postNotificationWithOwl(Context context, int id, String title, String body, String targetTab, String owlMood) {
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
        Bitmap owlBmp = null;
        try {
            owlBmp = BitmapFactory.decodeResource(context.getResources(), resolveOwlDrawable(owlMood));
        } catch (Exception ignored) {
        }
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .setContentIntent(pi);
        if (owlBmp != null) {
            builder.setLargeIcon(owlBmp);
        }

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(id, builder.build());
            } catch (SecurityException ignored) {
            }
        }
    }

    public static void scheduleDailyAlarm(Context context, boolean enabled, int hour, int minute) {
        scheduleMorningAndNight(context, enabled, 8, 0, hour, minute);
    }

    public static void scheduleMorningAndNight(Context context, boolean enabled, int morningHour, int morningMin, int nightHour, int nightMin) {
        SharedPreferences prefs = context.getSharedPreferences(AegisStatusWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putBoolean(KEY_NOTIF_ENABLED, enabled)
                .putInt(KEY_MORNING_HOUR, morningHour)
                .putInt(KEY_MORNING_MIN, morningMin)
                .putInt(KEY_NOTIF_HOUR, nightHour)
                .putInt(KEY_NOTIF_MIN, nightMin)
                .apply();

        scheduleSlot(context, enabled, 200, "morning", morningHour, morningMin);
        scheduleSlot(context, enabled, 201, "night", nightHour, nightMin);
    }

    private static void scheduleSlot(Context context, boolean enabled, int reqCode, String slot, int hour, int minute) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent intent = new Intent(context, AegisReminderReceiver.class);
        intent.putExtra(EXTRA_SLOT, slot);
        PendingIntent pi = PendingIntent.getBroadcast(
                context,
                reqCode,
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

        String slot = intent != null ? intent.getStringExtra(EXTRA_SLOT) : "night";
        String raw = prefs.getString(AegisStatusWidgetProvider.KEY_SNAPSHOT, null);
        int pending = 0;
        int total = 0;
        JSONArray rustArr = null;
        if (raw != null) {
            try {
                JSONObject data = new JSONObject(raw);
                int done = data.optInt("checkinDone", 0);
                total = data.optInt("checkinTotal", 0);
                pending = Math.max(0, total - done);
                rustArr = data.optJSONArray("rustingNodes");
            } catch (Exception ignored) {
            }
        }

        // Lembrete da MANHÃ: lembra de checar suas atividades e missões do dia
        if ("morning".equals(slot)) {
            String msg = total > 0
                    ? "Bom dia! Você tem " + total + " atividade(s) planejada(s) hoje. Confira seu Check-in!"
                    : "Bom dia! Abra o Aegis System para revisar sua árvore e tarefas de hoje.";
            postNotificationWithOwl(context, 300, "🦉 AEGIS — Bom Dia!", msg, "checkin", "focused");
            return;
        }

        // Lembrete da NOITE: só notifica se houver tarefas pendentes!
        if (pending > 0) {
            postNotificationWithOwl(
                    context,
                    301,
                    "🦉 AEGIS — Tarefas Pendentes",
                    "Ainda restam " + pending + " atividade(s) pendente(s) no seu Check-in hoje!",
                    "checkin",
                    "worried"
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
                postNotificationWithOwl(context, 302, "⚠️ AEGIS — Nó Enferrujando!", msg, "tree", "worried");
            }
        }

        Calendar now = Calendar.getInstance();
        if (now.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) {
            postNotificationWithOwl(
                    context,
                    303,
                    "⚖️ AEGIS — Julgamento de Domingo",
                    "Hora do fechamento semanal e auditoria da sua disciplina.",
                    "sunday",
                    "focused"
            );
        }
    }
}
