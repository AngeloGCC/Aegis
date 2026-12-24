package com.aegis.rpg;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

public class AegisCheckinWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_TOGGLE_TASK = "com.aegis.rpg.ACTION_TOGGLE_TASK";
    public static final String EXTRA_TASK_ID = "extra_task_id";
    public static final String EXTRA_TASK_DATE = "extra_task_date";
    public static final String KEY_PENDING_TOGGLES = "widget_pending_toggles_v1";

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent != null && ACTION_TOGGLE_TASK.equals(intent.getAction())) {
            String taskId = intent.getStringExtra(EXTRA_TASK_ID);
            String taskDate = intent.getStringExtra(EXTRA_TASK_DATE);
            if (taskId != null && !taskId.isEmpty()) {
                handleTaskToggle(context, taskId, taskDate);
            }
        }
    }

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
        if (ids.length > 0) {
            mgr.notifyAppWidgetViewDataChanged(ids, R.id.wc_tasks_list);
        }
    }

    private static void handleTaskToggle(Context context, String taskId, String taskDate) {
        SharedPreferences prefs = context.getSharedPreferences(AegisStatusWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
        String raw = prefs.getString(AegisStatusWidgetProvider.KEY_SNAPSHOT, null);
        if (raw == null) return;
        try {
            JSONObject data = new JSONObject(raw);
            String snapDate = data.optString("updatedDate", taskDate != null ? taskDate : "");
            JSONArray todoArr = data.optJSONArray("todoTasks");
            if (todoArr == null) return;

            boolean matched = false;
            boolean newDone = false;
            int doneCount = 0;
            JSONArray newPending = new JSONArray();

            for (int i = 0; i < todoArr.length(); i++) {
                JSONObject item = todoArr.optJSONObject(i);
                if (item == null) continue;
                boolean curDone = item.optBoolean("done", false);
                if (taskId.equals(item.optString("id", ""))) {
                    curDone = !curDone;
                    item.put("done", curDone);
                    newDone = curDone;
                    matched = true;
                }
                if (curDone) {
                    doneCount++;
                } else if (newPending.length() < 5) {
                    newPending.put(item);
                }
            }
            if (!matched) return;

            data.put("checkinDone", doneCount);
            data.put("checkinTotal", todoArr.length());
            data.put("pendingTasks", newPending);

            // Enfileira a alteração para o app aplicar XP/pontos/Portais assim que aberto (ou na hora se vivo)
            String queueRaw = prefs.getString(KEY_PENDING_TOGGLES, "[]");
            JSONArray queue;
            try {
                queue = new JSONArray(queueRaw);
            } catch (Exception e) {
                queue = new JSONArray();
            }
            JSONArray nextQueue = new JSONArray();
            for (int i = 0; i < queue.length(); i++) {
                JSONObject q = queue.optJSONObject(i);
                if (q != null && !taskId.equals(q.optString("id", ""))) {
                    nextQueue.put(q);
                }
            }
            JSONObject entry = new JSONObject();
            entry.put("id", taskId);
            entry.put("desiredDone", newDone);
            entry.put("date", snapDate);
            nextQueue.put(entry);

            prefs.edit()
                    .putString(AegisStatusWidgetProvider.KEY_SNAPSHOT, data.toString())
                    .putString(KEY_PENDING_TOGGLES, nextQueue.toString())
                    .apply();

            updateAll(context);
            AegisStatusWidgetProvider.updateAll(context);
            MainActivity.notifyLiveWidgetToggle();
        } catch (Exception ignored) {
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

                if (total == 0) {
                    views.setTextViewText(R.id.wc_empty_view, "☐ Nenhuma tarefa agendada para hoje.\nToque no cabeçalho para abrir o AEGIS.");
                } else if (done >= total) {
                    views.setTextViewText(R.id.wc_sub, "🎉 Todas concluídas! Role para revisar ou desmarcar");
                } else {
                    views.setTextViewText(R.id.wc_sub, "Toque na tarefa para marcar • Role para ver todas");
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

        // Conecta a ListView rolável ao RemoteViewsService
        Intent serviceIntent = new Intent(context, AegisCheckinWidgetService.class);
        serviceIntent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        serviceIntent.setData(Uri.parse(serviceIntent.toUri(Intent.URI_INTENT_SCHEME)));
        views.setRemoteAdapter(R.id.wc_tasks_list, serviceIntent);
        views.setEmptyView(R.id.wc_tasks_list, R.id.wc_empty_view);

        // Template de toque nas tarefas individuais (precisa FLAG_MUTABLE no Android 12+ para fillInIntent)
        Intent toggleIntent = new Intent(context, AegisCheckinWidgetProvider.class);
        toggleIntent.setAction(ACTION_TOGGLE_TASK);
        toggleIntent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        int mutFlag = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent toggleTemplatePi = PendingIntent.getBroadcast(context, 202 + widgetId, toggleIntent, mutFlag);
        views.setPendingIntentTemplate(R.id.wc_tasks_list, toggleTemplatePi);

        // Tocar no cabeçalho, estado vazio ou rodapé abre o app direto no Check-in
        Intent openIntent = new Intent(context, MainActivity.class);
        openIntent.putExtra("open_tab", "checkin");
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                context,
                102,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        views.setOnClickPendingIntent(R.id.wc_header_row, openPi);
        views.setOnClickPendingIntent(R.id.wc_empty_view, openPi);
        views.setOnClickPendingIntent(R.id.wc_rust_alert, openPi);

        mgr.updateAppWidget(widgetId, views);
    }
}
