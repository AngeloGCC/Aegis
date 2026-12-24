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

public class AegisStatusWidgetProvider extends AppWidgetProvider {

    public static final String PREFS_NAME = "aegis_widget_prefs";
    public static final String KEY_SNAPSHOT = "snapshot_json";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int appWidgetId : appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId);
        }
    }

    public static void updateAll(Context context) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(context);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(context, AegisStatusWidgetProvider.class));
        for (int id : ids) {
            updateWidget(context, mgr, id);
        }
    }

    static String formatRustText(JSONArray rustArr) {
        if (rustArr == null || rustArr.length() == 0) {
            return "✨ Tudo em dia — nenhum nó enferrujando!";
        }
        StringBuilder sb = new StringBuilder("⚠️ Enferrujando: ");
        int limit = Math.min(3, rustArr.length());
        for (int i = 0; i < limit; i++) {
            JSONObject r = rustArr.optJSONObject(i);
            if (r == null) continue;
            if (i > 0) sb.append(" • ");
            String icon = r.optString("icon", "");
            String name = r.optString("name", "Nó");
            int days = r.optInt("days", 0);
            sb.append(icon).append(" ").append(name).append(" (").append(days).append("d)");
        }
        if (rustArr.length() > limit) {
            sb.append(" +").append(rustArr.length() - limit);
        }
        return sb.toString();
    }

    private static void updateWidget(Context context, AppWidgetManager mgr, int widgetId) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_aegis_status);
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_SNAPSHOT, null);

        if (raw != null) {
            try {
                JSONObject data = new JSONObject(raw);
                String owlMood = data.optString("owlMood", "happy");
                views.setImageViewResource(R.id.ws_owl_icon, AegisReminderReceiver.resolveOwlDrawable(owlMood));
                views.setTextViewText(R.id.ws_global_rank, "RANK " + data.optString("globalRank", "F"));
                views.setTextViewText(R.id.ws_wallet, "🪙 " + data.optInt("wallet", 0));
                views.setTextViewText(R.id.ws_alma, "✨ Alma " + data.optString("almaRank", "F"));
                views.setTextViewText(R.id.ws_mente, "🧠 Mente " + data.optString("menteRank", "F"));
                views.setTextViewText(R.id.ws_corpo, "⚔️ Corpo " + data.optString("corpoRank", "F"));

                int done = data.optInt("checkinDone", 0);
                int total = data.optInt("checkinTotal", 0);
                views.setTextViewText(R.id.ws_checkin_summary, "✅ Check-in hoje: " + done + " / " + total);

                JSONArray rustArr = data.optJSONArray("rustingNodes");
                views.setTextViewText(R.id.ws_rust_alert, formatRustText(rustArr));
                if (rustArr != null && rustArr.length() > 0) {
                    views.setTextColor(R.id.ws_rust_alert, Color.parseColor("#FDBA74"));
                } else {
                    views.setTextColor(R.id.ws_rust_alert, Color.parseColor("#6EE7B7"));
                }
            } catch (Exception ignored) {
            }
        }

        Intent intent = new Intent(context, MainActivity.class);
        intent.putExtra("open_tab", "tree");
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                context,
                101,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        views.setOnClickPendingIntent(R.id.widget_status_root, pi);
        mgr.updateAppWidget(widgetId, views);
    }
}
