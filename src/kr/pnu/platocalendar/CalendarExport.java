package kr.pnu.platocalendar;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.widget.Toast;
import org.json.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

final class CalendarExport {
    static final String READ=android.Manifest.permission.READ_CALENDAR, WRITE=android.Manifest.permission.WRITE_CALENDAR;
    private static final ExecutorService worker=Executors.newSingleThreadExecutor();
    private static boolean choosing;
    static boolean allowed(Context c){
        return c.checkSelfPermission(READ)==PackageManager.PERMISSION_GRANTED && c.checkSelfPermission(WRITE)==PackageManager.PERMISSION_GRANTED;
    }
    static boolean enabled(Context c){
        SharedPreferences prefs=c.getSharedPreferences("export",0);
        return prefs.getBoolean("enabled",prefs.contains("calendar"));
    }
    static void disable(Context c){c.getSharedPreferences("export",0).edit().putBoolean("enabled",false).apply();}
    static void enable(Activity a,Runnable changed){
        if(!allowed(a)||choosing||a.isFinishing()||a.isDestroyed())return;
        SharedPreferences prefs=a.getSharedPreferences("export",0);
        if(prefs.contains("calendar")){prefs.edit().putBoolean("enabled",true).apply();sync(a);changed.run();return;}
        choosing=true;
        List<Long> ids=new ArrayList<>();
        List<String> labels=new ArrayList<>();
        try(Cursor rows=a.getContentResolver().query(Calendars.CONTENT_URI,new String[]{Calendars._ID,Calendars.CALENDAR_DISPLAY_NAME,Calendars.ACCOUNT_NAME},
                Calendars.VISIBLE+"=1 AND "+Calendars.CALENDAR_ACCESS_LEVEL+">=?",new String[]{String.valueOf(Calendars.CAL_ACCESS_CONTRIBUTOR)},null)){
            while(rows!=null && rows.moveToNext()){ids.add(rows.getLong(0));labels.add(rows.getString(1)+" · "+rows.getString(2));}
        }catch(RuntimeException error){choosing=false;return;}
        if(ids.isEmpty()){choosing=false;Toast.makeText(a,"삼성 캘린더에 쓰기 가능한 캘린더를 추가해 주세요.",Toast.LENGTH_LONG).show();return;}
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle("과제를 등록할 캘린더").setItems(labels.toArray(new String[0]),(d,i)->{
            prefs.edit().putLong("calendar",ids.get(i)).putBoolean("enabled",true).apply();sync(a);
        }).setNegativeButton("나중에",null).create();
        dialog.setOnDismissListener(d->{choosing=false;changed.run();});dialog.show();
    }
    static void removeSource(Context context,String site){
        Context c=context.getApplicationContext();
        if(!enabled(c)||!allowed(c))return;
        worker.execute(()->{
            if(!enabled(c))return;
            try{c.getContentResolver().delete(Events.CONTENT_URI,Events.CUSTOM_APP_PACKAGE+"=? AND "+Events.CUSTOM_APP_URI+" LIKE ?",
                new String[]{c.getPackageName(),"platocalendar://event/"+site+"/%"});}
            catch(RuntimeException ignored){}
        });
    }
    static void sync(Context context){
        Context c=context.getApplicationContext();
        if(!enabled(c)||!allowed(c))return;
        worker.execute(()->{
            long cal=c.getSharedPreferences("export",0).getLong("calendar",-1);
            if(cal<0||!enabled(c)||!allowed(c))return;
            try{
                reconcile(c,cal);
            }catch(RuntimeException|JSONException error){
                android.util.Log.w("PlatoCalendar","Calendar provider sync did not finish",error);
            }
        });
    }
    private static void reconcile(Context c,long cal)throws JSONException{
        ContentResolver resolver=c.getContentResolver();
        Map<String,Long> existing=new HashMap<>();
        String owner=Events.CALENDAR_ID+"=? AND "+Events.CUSTOM_APP_PACKAGE+"=? AND "+Events.DELETED+"=0";
        String[] args={String.valueOf(cal),c.getPackageName()};
        try(Cursor rows=resolver.query(Events.CONTENT_URI,new String[]{Events._ID,Events.CUSTOM_APP_URI},owner,args,null)){
            if(rows==null)return;
            while(rows.moveToNext())existing.put(rows.getString(1),rows.getLong(0));
        }
        SharedPreferences state=c.getSharedPreferences("deadline_schedule",0);
        Set<String> activeKeys=new HashSet<>();
        for(String source:DeadlineReceiver.SOURCES){
            JSONArray tasks=new JSONArray(state.getString(source,"[]"));
            for(int i=0;i<tasks.length();i++){
                if(!enabled(c))return;
                JSONObject t=tasks.getJSONObject(i);
                String link=t.optString("link");
                if(link.isEmpty())continue;
                String key="platocalendar://event/"+source+"/"+Uri.encode(t.optString("calendarKey",link));
                activeKeys.add(key);
                Long id=existing.get(key);
                Uri item=id==null?null:ContentUris.withAppendedId(Events.CONTENT_URI,id);
                if(t.optBoolean("isCompleted")){
                    if(item!=null){resolver.delete(item,owner,args);existing.remove(key);}continue;
                }
                String due=t.optString("dueDate","");
                boolean dayOnly=due.length()==10;
                long start;
                try{start=dayOnly?LocalDate.parse(due).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli():
                        OffsetDateTime.parse(due).toInstant().toEpochMilli();}
                catch(DateTimeException invalid){continue;}
                ContentValues v=new ContentValues();
                v.put(Events.TITLE,t.optString("displayTitle",t.optString("title")));
                v.put(Events.DESCRIPTION,source+" · 과제 마감\n"+link);
                v.put(Events.DTSTART,start);v.put(Events.DTEND,start+(dayOnly?86400000L:60000L));
                v.put(Events.ALL_DAY,dayOnly?1:0);v.put(Events.EVENT_TIMEZONE,dayOnly?"UTC":"Asia/Seoul");
                if(item==null){
                    v.put(Events.CALENDAR_ID,cal);v.put(Events.CUSTOM_APP_PACKAGE,c.getPackageName());v.put(Events.CUSTOM_APP_URI,key);
                    Uri inserted=resolver.insert(Events.CONTENT_URI,v);
                    if(inserted!=null)existing.put(key,ContentUris.parseId(inserted));
                }else resolver.update(item,v,owner,args);
            }
        }
        for(Map.Entry<String,Long> entry:existing.entrySet()){
            if(!enabled(c))return;
            String key=entry.getKey();
            if(key!=null && key.startsWith("platocalendar://event/") && !activeKeys.contains(key))
                resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI,entry.getValue()),owner,args);
        }
    }
}
