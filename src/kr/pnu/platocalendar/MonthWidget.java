package kr.pnu.platocalendar;

import android.app.PendingIntent;
import android.appwidget.*;
import android.content.*;
import android.view.View;
import android.widget.RemoteViews;
import java.time.*;
import java.util.*;
import org.json.*;

public class MonthWidget extends AppWidgetProvider {
    static void refresh(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, MonthWidget.class));
        if (ids.length > 0) manager.updateAppWidget(ids, calendar(context));
    }

    @Override public void onUpdate(Context c, AppWidgetManager manager, int[] ids) {
        manager.updateAppWidget(ids, calendar(c));
    }

    private static RemoteViews calendar(Context c) {
        LocalDate today = LocalDate.now(CourseSync.SEOUL);
        YearMonth month = YearMonth.from(today);
        Map<LocalDate, Boolean> completed = new HashMap<>();
        SharedPreferences cache = c.getSharedPreferences("deadline_schedule", 0);
        for (String source : DeadlineReceiver.SOURCES) {
            try {
                JSONArray tasks = new JSONArray(cache.getString(source, "[]"));
                for (int i = 0; i < tasks.length(); i++) {
                    JSONObject task = tasks.optJSONObject(i);
                    if (task == null) continue;
                    String raw = task.optString("dueDate");
                    try {
                        LocalDate day = raw.length() == 10 ? LocalDate.parse(raw)
                            : OffsetDateTime.parse(raw).atZoneSameInstant(CourseSync.SEOUL).toLocalDate();
                        if (YearMonth.from(day).equals(month))
                            completed.merge(day, task.optBoolean("isCompleted"), (a, b) -> a && b);
                    } catch (DateTimeException ignored) {}
                }
            } catch (JSONException ignored) {}
        }
        String pkg = c.getPackageName();
        RemoteViews views = new RemoteViews(pkg, c.getResources().getIdentifier("month_widget", "layout", pkg));
        views.setTextViewText(id(c,"widget_month"), month.getYear()+"년 "+month.getMonthValue()+"월");
        int offset = month.atDay(1).getDayOfWeek().getValue() % 7;
        for (int i = 0; i < 42; i++) {
            int n = i - offset + 1;
            if (i % 7 == 0) views.setViewVisibility(id(c,"widget_week_"+i/7),
                n > month.lengthOfMonth() ? View.GONE : View.VISIBLE);
            int cell = id(c,"widget_day_"+i);
            boolean valid = n >= 1 && n <= month.lengthOfMonth();
            LocalDate date = valid ? month.atDay(n) : null;
            Boolean done = completed.get(date);
            boolean past = valid && date.isBefore(today);
            int background = done == null ? 0xffffffff : past ? 0xffe5e7eb : done ? 0xffd9f5e4 : 0xffffe1e1;
            int ink = done == null ? 0xff334155 : past ? 0xff54606d : done ? 0xff14613c : 0xffa4212d;
            views.setTextViewText(cell, valid ? Integer.toString(n) : "");
            views.setInt(cell,"setBackgroundColor",background);
            views.setTextColor(cell,ink);
            views.setContentDescription(cell,valid ? n+"일"+(done==null?"":past?" 지난 과제":done?" 모두 완료":" 미완료 과제 있음") : "");
        }
        views.setOnClickPendingIntent(id(c,"month_widget"),PendingIntent.getActivity(c,0,
            new Intent(c,CalendarActivity.class),PendingIntent.FLAG_IMMUTABLE));
        return views;
    }

    private static int id(Context c,String name) {
        return c.getResources().getIdentifier(name,"id",c.getPackageName());
    }
}
