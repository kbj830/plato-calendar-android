package kr.pnu.platocalendar;

import android.app.*;
import android.content.*;
import android.net.Uri;
import org.json.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public class DeadlineReceiver extends BroadcastReceiver {
    private static final String CHANNEL="deadlines";
    private static final String URGENT="deadlines_urgent";
    static final String[] SOURCES={"PLATO","NESPA","Moodle","외부 사이트"};

    static SortedSet<Integer> offsets(Context c){
        SharedPreferences prefs=c.getSharedPreferences("reminders",0);
        SortedSet<Integer> values=new TreeSet<>(Collections.reverseOrder());
        if(prefs.contains("minutes")){
            for(String raw:prefs.getStringSet("minutes",Collections.emptySet()))values.add(Integer.parseInt(raw));
        }else{
            for(int hours:new int[]{72,24,1})if(prefs.getBoolean("hours_"+hours,true))values.add(hours*60);
        }
        return values;
    }
    static boolean emphasized(Context c,int minutes){
        return c.getSharedPreferences("reminders",0).getBoolean("emphasis_"+minutes,minutes<=60);
    }
    static void changeReminder(Context c,Integer previous,Integer offset,boolean emphasis){
        Set<Integer> values=offsets(c);
        SharedPreferences.Editor edit=c.getSharedPreferences("reminders",0).edit();
        if(previous!=null){values.remove(previous);edit.remove("emphasis_"+previous);}
        if(offset!=null){values.add(offset);edit.putBoolean("emphasis_"+offset,emphasis);}
        Set<String> stored=new HashSet<>();
        for(int minutes:values)stored.add(String.valueOf(minutes));
        edit.putStringSet("minutes",stored).apply();
        schedule(c);
    }
    static void channel(Context c){
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        NotificationChannel legacy=manager.getNotificationChannel(CHANNEL);
        if(legacy==null || !"일반 알림".contentEquals(legacy.getName()))
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,"일반 알림",NotificationManager.IMPORTANCE_DEFAULT));
        NotificationChannel urgent=manager.getNotificationChannel(URGENT);
        if(urgent!=null){
            if(!"강조 알림".contentEquals(urgent.getName())){
                urgent.setName("강조 알림");manager.createNotificationChannel(urgent);
            }
            return;
        }
        int importance=legacy!=null && legacy.getImportance()==NotificationManager.IMPORTANCE_NONE
            ? NotificationManager.IMPORTANCE_NONE : NotificationManager.IMPORTANCE_HIGH;
        urgent=new NotificationChannel(URGENT,"강조 알림",importance);
        urgent.enableVibration(true);urgent.setVibrationPattern(new long[]{0,200,120,300});
        manager.createNotificationChannel(urgent);
    }

    static void update(Context c,int source,JSONArray tasks){
        SharedPreferences store=c.getSharedPreferences("deadline_schedule",0);
        String snapshot=tasks.toString();
        if(snapshot.equals(store.getString(SOURCES[source],null)))return;
        store.edit().putString(SOURCES[source],snapshot).apply();
        MonthWidget.refresh(c);
        CalendarExport.sync(c);
        schedule(c);
    }

    private static PendingIntent wakeup(Context c){
        return PendingIntent.getBroadcast(c,0,new Intent(c,DeadlineReceiver.class).setAction("kr.pnu.platocalendar.DEADLINES"),
            PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void schedule(Context c){
        channel(c);
        SharedPreferences state=c.getSharedPreferences("deadline_schedule",0);
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        AlarmManager alarm=c.getSystemService(AlarmManager.class);
        if(!manager.areNotificationsEnabled()){
            alarm.cancel(wakeup(c));return;
        }
        long now=System.currentTimeMillis(),next=Long.MAX_VALUE;
        Set<String> delivered=new HashSet<>(state.getStringSet("delivered",Collections.emptySet()));
        Set<String> active=new HashSet<>(), pendingTasks=new HashSet<>();
        SortedSet<Integer> offsets=offsets(c);
        for(String source:SOURCES){
            try{
                JSONArray tasks=new JSONArray(state.getString(source,"[]"));
                for(int i=0;i<tasks.length();i++){
                    JSONObject task=tasks.optJSONObject(i);
                    if(task==null || task.optBoolean("isCompleted"))continue;
                    long due;
                    try{due=OffsetDateTime.parse(task.optString("dueDate")).toInstant().toEpochMilli();}
                    catch(java.time.DateTimeException invalid){continue;}
                    if(due<=now)continue;
                    String title=task.optString("title");
                    String key=source+"|"+task.optString("calendarKey",task.optString("link",title))+"|"+due;
                    int stage=0;
                    if(!offsets.isEmpty())pendingTasks.add(key+"|notice");
                    for(int minutesBefore:offsets){
                        String stageKey=minutesBefore==60?key:minutesBefore==1440?key+"|24":
                            minutesBefore==4320?key+"|72":key+"|m"+minutesBefore;
                        active.add(stageKey);
                        long at=due-minutesBefore*60000L;
                        if(at>now){next=Math.min(next,at);continue;}
                        if(delivered.add(stageKey))stage=minutesBefore;
                    }
                    if(stage==0)continue;
                    boolean strong=emphasized(c,stage);
                    String channelId=strong?URGENT:CHANNEL;
                    if(manager.getNotificationChannel(channelId).getImportance()==NotificationManager.IMPORTANCE_NONE)continue;
                    long minutes=(due-now+59999)/60000;
                    String remaining=stage<=60?minutes+"분 이내":((minutes+59)/60)+"시간 이내";
                    String heading=stage<=60?"마감 임박":stage<=1440?"마감 알림":"마감 예고";
                    String time=Instant.ofEpochMilli(due).atZone(ZoneId.of("Asia/Seoul")).format(DateTimeFormatter.ofPattern("M월 d일 HH:mm"));
                    Intent open=new Intent(c,CalendarActivity.class).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    Notification notification=new Notification.Builder(c,channelId)
                        .setSmallIcon(c.getResources().getIdentifier("ic_deadline","drawable",c.getPackageName()))
                        .setContentTitle(task.optString("displayTitle",title)).setSubText(heading)
                        .setColor(strong?0xffb42318:0xff2355a0)
                        .setContentText(heading+" · "+remaining+" · "+time+" 마감")
                        .setTimeoutAfter(due-now).setAutoCancel(true)
                        .setContentIntent(PendingIntent.getActivity(c,0,open,PendingIntent.FLAG_IMMUTABLE))
                        .build();
                    manager.cancel(key+"|notice",1);
                    manager.notify(key+"|notice",1,notification);

                }
            }catch(JSONException invalid){continue;}
        }
        for(android.service.notification.StatusBarNotification posted:manager.getActiveNotifications()){
            String tag=posted.getTag();
            if(tag!=null && tag.endsWith("|notice") && !pendingTasks.contains(tag))manager.cancel(tag,posted.getId());
        }
        delivered.retainAll(active);
        state.edit().putStringSet("delivered",delivered).apply();
        if(next==Long.MAX_VALUE)alarm.cancel(wakeup(c));
        else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next,wakeup(c));
    }
    @Override public void onReceive(Context c,Intent intent){schedule(c);}
}
