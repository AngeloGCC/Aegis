package com.aegis.rpg;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class AegisCheckinWidgetService extends RemoteViewsService {

    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new TodoListFactory(getApplicationContext());
    }

    private static class TodoItem {
        String id;
        String title;
        String target;
        String grade;
        boolean done;
        String updatedDate;
    }

    private static class TodoListFactory implements RemoteViewsFactory {
        private final Context context;
        private final List<TodoItem> items = new ArrayList<>();

        TodoListFactory(Context context) {
            this.context = context;
        }

        @Override
        public void onCreate() {
            loadItems();
        }

        @Override
        public void onDataSetChanged() {
            loadItems();
        }

        private void loadItems() {
            items.clear();
            SharedPreferences prefs = context.getSharedPreferences(AegisStatusWidgetProvider.PREFS_NAME, Context.MODE_PRIVATE);
            String raw = prefs.getString(AegisStatusWidgetProvider.KEY_SNAPSHOT, null);
            if (raw == null) return;
            try {
                JSONObject data = new JSONObject(raw);
                String updatedDate = data.optString("updatedDate", "");
                JSONArray todoArr = data.optJSONArray("todoTasks");
                if (todoArr == null) return;
                for (int i = 0; i < todoArr.length(); i++) {
                    JSONObject obj = todoArr.optJSONObject(i);
                    if (obj == null) continue;
                    TodoItem it = new TodoItem();
                    it.id = obj.optString("id", "");
                    it.title = obj.optString("title", "Tarefa");
                    it.target = obj.optString("target", "");
                    it.grade = obj.optString("grade", "");
                    it.done = obj.optBoolean("done", false);
                    it.updatedDate = updatedDate;
                    items.add(it);
                }
            } catch (Exception ignored) {
            }
        }

        @Override
        public void onDestroy() {
            items.clear();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public RemoteViews getViewAt(int position) {
            if (position < 0 || position >= items.size()) return null;
            TodoItem it = items.get(position);
            RemoteViews row = new RemoteViews(context.getPackageName(), R.layout.widget_aegis_checkin_item);

            row.setTextViewText(R.id.wci_check, it.done ? "☑" : "☐");
            row.setTextColor(R.id.wci_check, Color.parseColor(it.done ? "#34D399" : "#38BDF8"));

            row.setTextViewText(R.id.wci_title, it.title);
            row.setTextColor(R.id.wci_title, Color.parseColor(it.done ? "#64748B" : "#F1F5F9"));

            String meta = it.target;
            if (it.grade != null && !it.grade.isEmpty()) {
                meta = meta.isEmpty() ? ("Grau " + it.grade) : (meta + " • " + it.grade);
            }
            row.setTextViewText(R.id.wci_meta, meta);
            row.setTextColor(R.id.wci_meta, Color.parseColor(it.done ? "#475569" : "#94A3B8"));

            Intent fillIntent = new Intent();
            fillIntent.putExtra(AegisCheckinWidgetProvider.EXTRA_TASK_ID, it.id);
            fillIntent.putExtra(AegisCheckinWidgetProvider.EXTRA_TASK_DATE, it.updatedDate);
            row.setOnClickFillInIntent(R.id.wci_row, fillIntent);
            return row;
        }

        @Override
        public RemoteViews getLoadingView() {
            return null;
        }

        @Override
        public int getViewTypeCount() {
            return 1;
        }

        @Override
        public long getItemId(int position) {
            if (position >= 0 && position < items.size() && items.get(position).id != null) {
                return items.get(position).id.hashCode();
            }
            return position;
        }

        @Override
        public boolean hasStableIds() {
            return true;
        }
    }
}
