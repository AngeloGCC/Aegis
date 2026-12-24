package com.aegis.rpg;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

public class AegisCheckinWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int appWidgetId : appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId);
        }
    }

    public static void updateAll(Context context) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(context);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(context, AegisCheckinWidgetProvider.class));
        for (int id : ids) {
            updateWidget(context, mgr, id);
        }
    }

    private static void updateWidget(Context context, AppWidgetManager mgr, int widgetId) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_aegis_checkin);
        SharedPreferences prefs = context.getSharedPreferences(AegisStatusWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
        String raw = prefs.getString(AegisStatusWidgetProvider.KEY_SNAPSHOT, null);

        if (raw != null) {
            try {
                JSONObject data = new JSONObject(raw);
                int done = data.optInt("checkinDone", 0);
                int total = data.optInt("checkinTotal", 0);
                String owlMood = data.optString("owlMood", "happy");
                views.setImageViewResource(R.id.wc_owl_icon, AegisReminderReceiver.resolveOwlDrawable(owlMood));
                views.setTextViewText(R.id.wc_header, "✅ To-Do Hoje (" + done + "/" + total + ")");
                views.setTextViewText(R.id.wc_rank, "RANK " + data.optString("globalRank", "F"));

                JSONArray todoArr = data.optJSONArray("todoTasks");
                JSONArray pending = data.optJSONArray("pendingTasks");
                if (total == 0) {
                    views.setTextViewText(R.id.wc_tasks_body, "☐ Nenhuma tarefa agendada para hoje.\nToque para abrir o AEGIS.");
                } else if (todoArr != null && todoArr.length() > 0) {
                    StringBuilder sb = new StringBuilder();
                    int limit = Math.min(6, todoArr.length());
                    for (int i = 0; i < limit; i++) {
                        JSONObject t = todoArr.optJSONObject(i);
                        if (t == null) continue;
                        if (i > 0) sb.append("\n");
                        boolean isDone = t.optBoolean("done", false);
                        sb.append(isDone ? "☑ " : "☐ ")
                          .append(t.optString("title", "Tarefa"))
                          .append(" (").append(t.optString("target", "")).append(")");
                    }
                    views.setTextViewText(R.id.wc_tasks_body, sb.toString());
                } else if (pending == null || pending.length() == 0) {
                    views.setTextViewText(R.id.wc_tasks_body, "🎉 Todas as tarefas de hoje concluídas!");
                } else {
                    StringBuilder sb = new StringBuilder();
                    int limit = Math.min(5, pending.length());
                    for (int i = 0; i < limit; i++) {
                        JSONObject t = pending.optJSONObject(i);
                        if (t == null) continue;
                        if (i > 0) sb.append("\n");
                        sb.append("☐ ").append(t.optString("title", "Tarefa"))
                          .append(" (").append(t.optString("target", "")).append(")");
                    }
                    views.setTextViewText(R.id.wc_tasks_body, sb.toString());
                }

                JSONArray rustArr = data.optJSONArray("rustingNodes");
                views.setTextViewText(R.id.wc_rust_alert, AegisStatusWidgetProvider.formatRustText(rustArr));
                if (rustArr != null && rustArr.length() > 0) {
                    views.setTextColor(R.id.wc_rust_alert, Color.parseColor("#FDBA74"));
                } else {
                    views.setTextColor(R.id.wc_rust_alert, Color.parseColor("#6EE7B7"));
                }
            } catch (Exception ignored) {
            }
        }

        Intent intent = new Intent(context, MainActivity.class);
        intent.putExtra("open_tab", "checkin");
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                context,
                102,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        views.setOnClickPendingIntent(R.id.widget_checkin_root, pi);
        mgr.updateAppWidget(widgetId, views);
    }
}
