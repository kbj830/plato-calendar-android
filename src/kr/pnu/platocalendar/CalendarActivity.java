package kr.pnu.platocalendar;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.*;
import android.os.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

public class CalendarActivity extends Activity {
    private final ExecutorService[] queues=new ExecutorService[3];
    private final CourseSync[] clients=new CourseSync[3];
    private final int[] generation=new int[3];
    private final Future<?>[] pending=new Future<?>[3];
    private final String[] errors={"","",""};
    private final boolean[] busy=new boolean[3];
    private Accounts accounts;
    private LinearLayout root;
    private YearMonth month=YearMonth.now(CourseSync.SEOUL);
    private LocalDate selected;
    private boolean pickingAccounts,settingsOpen;
    private SharedPreferences tasks;
    private int dp(float n){return Math.round(getResources().getDisplayMetrics().density*n);}
    private TextView text(String s,int size,int color){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);return t;
    }
    private ImageButton action(String icon,String name,Runnable click){
        ImageButton button=new ImageButton(this);
        button.setImageResource(getResources().getIdentifier("ui_"+icon,"drawable",getPackageName()));
        button.setBackground(buttonSurface(ACCENT));pad(button,12,12);
        if(!"delete".equals(icon))button.setColorFilter(PAPER);
        button.setContentDescription(name);button.setTooltipText(name);
        LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(dp(48),dp(48));size.leftMargin=dp(4);button.setLayoutParams(size);
        button.setOnClickListener(v->click.run());return button;
    }
    private TextView bold(String value,int size){TextView t=text(value,size,INK);t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return t;}
    private static final int INK=0xff172635, ACCENT=0xff2355a0, PAPER=Color.WHITE, MUTED=0xff576778, EDGE=0xffe5e5e5;
    private static final int SUBTLE_SURFACE=0xfff8f8f8, CONTROL_FILL=0xffededed, SAGE=0xff296448, SAGE_WASH=0xffeaf5ef;
    private int monthDirection;
    private static final float OPEN_SHARE=0.43f;
    private float sheetShare;
    private LocalDate sheetDay;
    private ValueAnimator sheetMotion;
    private LinearLayout calendarGrid;
    private ScrollView daySheet;
    private TextView headline(String title,int size,int color){
        TextView view=text(title,size,color);
        view.setTypeface(Typeface.create(size>=20?"sans-serif":"sans-serif-medium",size>=20?Typeface.BOLD:Typeface.NORMAL));
        if(size>=20)view.setLetterSpacing(-0.025f);
        view.setIncludeFontPadding(false);
        return view;
    }
    private void reveal(View view,int horizontal,int vertical){
        if(!android.animation.ValueAnimator.areAnimatorsEnabled())return;
        view.animate().cancel();
        view.setTranslationX(dp(horizontal));view.setTranslationY(dp(vertical));view.setAlpha(0.45f);
        view.animate().alpha(1f).translationX(0).translationY(0).setDuration(240)
            .setInterpolator(new android.view.animation.PathInterpolator(0.2f,0.7f,0.25f,1f)).start();
    }
    private void rule(LinearLayout parent,int color){
        View line=new View(this);line.setBackgroundColor(color);
        parent.addView(line,new LinearLayout.LayoutParams(-1,dp(1)));
    }
    private void stopSheetMotion(){
        if(sheetMotion!=null){
            sheetMotion.removeAllListeners();
            sheetMotion.cancel();
            sheetMotion=null;
        }
    }
    private void selectDay(LocalDate day){
        stopSheetMotion();
        selected=day;
        if(day!=null){
            sheetDay=day;
            YearMonth destination=YearMonth.from(day);
            if(!destination.equals(month)){
                monthDirection=destination.isAfter(month)?1:-1;
                month=destination;
                sync(0);
            }
        }
        float target=day==null?0f:OPEN_SHARE;
        if(!ValueAnimator.areAnimatorsEnabled() || sheetShare==target){
            sheetShare=target;sheetDay=day;render();return;
        }
        render();
        sheetMotion=ValueAnimator.ofFloat(sheetShare,target);
        float distance=Math.abs(target-sheetShare)/OPEN_SHARE;
        sheetMotion.setDuration(Math.max(120,Math.round((day==null?360:400)*distance)));
        sheetMotion.setInterpolator(new android.view.animation.PathInterpolator(0.32f,0f,0.18f,1f));
        sheetMotion.addUpdateListener(animation->{
            sheetShare=(float)animation.getAnimatedValue();
            ((LinearLayout.LayoutParams)calendarGrid.getLayoutParams()).weight=1f-sheetShare;
            ((LinearLayout.LayoutParams)daySheet.getLayoutParams()).weight=sheetShare;
            calendarGrid.requestLayout();daySheet.requestLayout();
        });
        sheetMotion.addListener(new AnimatorListenerAdapter(){
            @Override public void onAnimationEnd(Animator animation){
                sheetMotion=null;
                if(selected==null){sheetDay=null;render();}
            }
        });
        sheetMotion.start();
    }
    private GradientDrawable surface(int fill,int radius,int border){
        GradientDrawable shape=new GradientDrawable();
        shape.setColor(fill);shape.setCornerRadius(dp(radius));
        if(border!=0)shape.setStroke(dp(1),border);
        return shape;
    }
    private void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    private void gap(LinearLayout parent,int size){parent.addView(new Space(this),new LinearLayout.LayoutParams(1,dp(size)));}
    private android.graphics.drawable.Drawable buttonSurface(int fill){
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x44ffffff),surface(fill,10,0),null);
    }
    private TextView control(String label,Runnable click){
        TextView t=bold(label,15);t.setTextColor(PAPER);t.setGravity(Gravity.CENTER);
        t.setBackground(buttonSurface(ACCENT));
        t.setMinHeight(dp(48));pad(t,8,4);t.setFocusable(true);t.setOnClickListener(v->click.run());return t;
    }
    private EditText field(boolean secret){
        EditText input=new EditText(this);input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        input.setTypeface(Typeface.DEFAULT);input.setTextSize(16);input.setTextColor(INK);input.setHintTextColor(MUTED);
        input.setHint(secret?"비밀번호 입력":"아이디 입력");input.setSaveEnabled(false);
        input.setAutofillHints(secret?View.AUTOFILL_HINT_PASSWORD:View.AUTOFILL_HINT_USERNAME);
        android.graphics.drawable.StateListDrawable bg=new android.graphics.drawable.StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused},surface(PAPER,10,ACCENT));
        bg.addState(new int[]{},surface(SUBTLE_SURFACE,10,EDGE));input.setBackground(bg);pad(input,14,8);
        input.setMinHeight(dp(50));return input;
    }
    private void closeAccounts(){
        View focus=getCurrentFocus();
        if(focus!=null)((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(focus.getWindowToken(),0);
        pickingAccounts=false;externalEditors.clear();refreshExternalTabs=null;Arrays.fill(badges,null);getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);showSettings();
    }
    private String deadlineTime(JSONObject task){
        try{return OffsetDateTime.parse(task.optString("dueDate")).atZoneSameInstant(CourseSync.SEOUL)
                .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"));}
        catch(DateTimeException e){return "종일";}
    }
    private LinearLayout vertical(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        accounts=new Accounts(this);
        SharedPreferences settings=getSharedPreferences("native",0);
        if(!settings.contains("optionalSites")){
            Set<String> existing=new HashSet<>();
            for(int i=1;i<CourseSync.NAMES.length;i++)
                if(accounts.contains(CourseSync.NAMES[i]))existing.add(CourseSync.NAMES[i]);
            settings.edit().putStringSet("optionalSites",existing).apply();
        }
        tasks=getSharedPreferences("deadline_schedule",0);
        for(int i=0;i<3;i++){queues[i]=Executors.newSingleThreadExecutor();clients[i]=new CourseSync(i);}
        if(saved!=null){month=YearMonth.parse(saved.getString("month",month.toString()));String day=saved.getString("day");if(day!=null)selected=LocalDate.parse(day);}
        sheetDay=selected;sheetShare=selected==null?0f:OPEN_SHARE;
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        getWindow().setStatusBarColor(PAPER);getWindow().setNavigationBarColor(PAPER);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        root=vertical();root.setBackgroundColor(PAPER);
        root.setOnApplyWindowInsetsListener((v,insets)->{v.setPadding(dp(8)+insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),dp(8)+insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        setContentView(root);render();
        DeadlineReceiver.channel(this);
        root.post(()->{
            if(!getSharedPreferences("native",0).getBoolean("setup",false))showSettings();
            else {permissions();refreshAll();}
        });
    }
    private void permissions(){
        SharedPreferences pref=getSharedPreferences("tasks",0);
        ArrayList<String> ask=new ArrayList<>();
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=0 && !pref.getBoolean("askedNotifications",false)){
            ask.add(android.Manifest.permission.POST_NOTIFICATIONS);pref.edit().putBoolean("askedNotifications",true).apply();}
        CalendarExport.sync(this);
        if(!ask.isEmpty())requestPermissions(ask.toArray(new String[0]),81);
    }
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] r){
        super.onRequestPermissionsResult(code,p,r);
        if(code==81)DeadlineReceiver.schedule(this);
        if(code==82){
            if(CalendarExport.allowed(this))enableCalendar();
            else Toast.makeText(this,"연동하려면 앱 권한에서 캘린더 접근을 허용해 주세요.",Toast.LENGTH_LONG).show();
        }
    }
    private void enableCalendar(){
        CalendarExport.enable(this,()->{if(settingsOpen&&!isDestroyed()&&!pickingAccounts)showSettings();});
    }
    private void closeSettings(){settingsOpen=false;render();}
    private EditText durationField(LinearLayout row,String unit,String description,int digits){
        EditText field=new EditText(this);
        field.setSingleLine(true);field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(digits)});
        field.setGravity(Gravity.CENTER);field.setTextSize(22);field.setTextColor(INK);
        field.setTypeface(Typeface.DEFAULT,Typeface.BOLD);field.setFontFeatureSettings("tnum");
        field.setContentDescription(description);field.setSelectAllOnFocus(true);
        field.setText("00");field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        android.graphics.drawable.StateListDrawable states=new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},surface(PAPER,12,INK));
        states.addState(new int[]{},surface(SUBTLE_SURFACE,12,EDGE));
        field.setBackground(states);pad(field,2,0);
        field.setOnFocusChangeListener((v,focused)->{
            if(!focused){
                String raw=field.getText().toString();
                if(raw.length()<2)field.setText(raw.isEmpty()?"00":"0"+raw);
            }
        });
        row.addView(field,new LinearLayout.LayoutParams(0,dp(52),1));
        TextView suffix=text(unit,15,MUTED);pad(suffix,3,0);row.addView(suffix);
        return field;
    }

    private int durationValue(EditText field){
        String raw=field.getText().toString();
        return raw.isEmpty()?0:Integer.parseInt(raw);
    }

    private String reminderLabel(int offset){
        StringJoiner parts=new StringJoiner(" ");
        if(offset>=1440)parts.add(offset/1440+"일");
        if(offset/60%24!=0)parts.add(offset/60%24+"시간");
        if(offset%60!=0)parts.add(offset%60+"분");
        return parts+" 전";
    }

    private void editReminder(Integer previous){
        String title=previous==null?"마감 알림 추가":"마감 알림 편집";
        Dialog dialog=new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);dialog.setTitle(title);
        LinearLayout card=vertical();card.setBackground(surface(PAPER,22,0));pad(card,20,20);
        card.setFocusableInTouchMode(true);
        card.addView(headline(title,21,INK));gap(card,20);
        LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);card.addView(row);
        EditText days=durationField(row,"일","마감 전 일수",7);
        EditText hours=durationField(row,"시","마감 전 시간",2);
        EditText minutes=durationField(row,"분 전","마감 전 분",2);
        if(previous!=null){
            days.setText(String.format(Locale.ROOT,"%02d",previous/1440));
            hours.setText(String.format(Locale.ROOT,"%02d",previous/60%24));
            minutes.setText(String.format(Locale.ROOT,"%02d",previous%60));
        }
        gap(card,12);
        RadioGroup modes=new RadioGroup(this);modes.setOrientation(LinearLayout.HORIZONTAL);card.addView(modes);
        RadioButton normal=new RadioButton(this),strong=new RadioButton(this);
        normal.setId(View.generateViewId());strong.setId(View.generateViewId());
        normal.setText("일반 알림");strong.setText("강조 알림");
        for(RadioButton option:new RadioButton[]{normal,strong}){
            option.setButtonDrawable((android.graphics.drawable.Drawable)null);
            option.setGravity(Gravity.CENTER);option.setMinHeight(dp(48));option.setTextColor(PAPER);
            LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(0,-2,1);size.rightMargin=dp(4);
            modes.addView(option,size);
        }
        modes.setOnCheckedChangeListener((group,id)->{
            for(RadioButton option:new RadioButton[]{normal,strong}){
                boolean selected=option.getId()==id;
                option.setBackground(buttonSurface(selected?0xff163967:ACCENT));
                option.setText((selected?"✓ ":"")+(option==normal?"일반 알림":"강조 알림"));
            }
        });
        modes.check(previous!=null && DeadlineReceiver.emphasized(this,previous)?strong.getId():normal.getId());
        gap(card,20);
        LinearLayout actions=new LinearLayout(this);card.addView(actions);
        TextView cancel=control("취소",dialog::dismiss);
        actions.addView(cancel,new LinearLayout.LayoutParams(0,-2,1));
        TextView save=control(previous==null?"추가":"저장",()->{
            int h=durationValue(hours),m=durationValue(minutes);
            if(h>23){hours.requestFocus();hours.setError("0~23 사이로 입력해 주세요.");return;}
            if(m>59){minutes.requestFocus();minutes.setError("0~59 사이로 입력해 주세요.");return;}
            long offset=durationValue(days)*1440L+h*60+m;
            if(offset==0){minutes.requestFocus();minutes.setError("1분 이상 입력해 주세요.");return;}
            if(offset>Integer.MAX_VALUE){days.requestFocus();days.setError("더 작은 일수를 입력해 주세요.");return;}
            SortedSet<Integer> current=DeadlineReceiver.offsets(this);
            if(!Objects.equals(previous,(int)offset) && current.contains((int)offset)){minutes.requestFocus();minutes.setError("이미 등록한 알림입니다.");return;}
            DeadlineReceiver.changeReminder(this,previous,(int)offset,strong.isChecked());dialog.dismiss();showSettings();
        });
        LinearLayout.LayoutParams saveSize=new LinearLayout.LayoutParams(0,-2,1);saveSize.leftMargin=dp(8);
        actions.addView(save,saveSize);
        hours.setId(View.generateViewId());minutes.setId(View.generateViewId());
        days.setNextFocusForwardId(hours.getId());
        hours.setNextFocusForwardId(minutes.getId());
        int next=android.view.inputmethod.EditorInfo.IME_ACTION_NEXT;
        days.setImeOptions(next);hours.setImeOptions(next);
        minutes.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        minutes.setOnEditorActionListener((v,id,event)->{
            if(id!=android.view.inputmethod.EditorInfo.IME_ACTION_DONE)return false;
            save.performClick();return true;
        });
        ScrollView scroll=new ScrollView(this);scroll.addView(card);dialog.setContentView(scroll);
        Window window=dialog.getWindow();
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        window.setLayout(Math.min(dp(400),getResources().getDisplayMetrics().widthPixels-dp(32)),-2);
        card.requestFocus();dialog.show();
    }
    private void showSettings(){
        stopSheetMotion();sheetDay=selected;sheetShare=selected==null?0f:OPEN_SHARE;
        settingsOpen=true;root.removeAllViews();
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(headline("설정",26,INK),new LinearLayout.LayoutParams(0,-2,1));
        header.addView(action("close","설정 닫기",this::closeSettings));root.addView(header);rule(root,EDGE);
        ScrollView scroll=new ScrollView(this);LinearLayout body=vertical();pad(body,12,18);scroll.addView(body);root.addView(scroll);
        Switch toggle=new Switch(this);toggle.setText("캘린더에 등록");
        int[][] states={{android.R.attr.state_checked},{}};
        toggle.setTrackTintList(new android.content.res.ColorStateList(states,new int[]{0xff404449,0xffbebebe}));
        toggle.setThumbTintList(android.content.res.ColorStateList.valueOf(PAPER));toggle.setMinHeight(dp(52));
        toggle.setChecked(CalendarExport.enabled(this)&&CalendarExport.allowed(this));body.addView(toggle);
        body.addView(text("끄면 연동을 일시 중지하고 기존 일정은 보관합니다. 다시 켜면 과제 변경 사항을 반영합니다.",14,MUTED));
        toggle.setOnCheckedChangeListener((button,on)->{
            if(!on){CalendarExport.disable(this);return;}
            // Reflect the confirmed state only after permission and calendar selection.
            showSettings();
            if(CalendarExport.allowed(this))enableCalendar();
            else requestPermissions(new String[]{CalendarExport.READ,CalendarExport.WRITE},82);
        });
        gap(body,20);rule(body,EDGE);gap(body,16);
        LinearLayout reminderHeader=new LinearLayout(this);
        reminderHeader.setGravity(Gravity.CENTER_VERTICAL);
        reminderHeader.addView(headline("마감 알림",20,INK),new LinearLayout.LayoutParams(0,-2,1));
        reminderHeader.addView(action("plus","알림 추가",()->editReminder(null)));body.addView(reminderHeader);
        SortedSet<Integer> offsets=DeadlineReceiver.offsets(this);
        for(int minutes:offsets){
            LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setMinimumHeight(dp(48));
            String label=reminderLabel(minutes);
            LinearLayout summary=vertical();summary.addView(text(label,16,INK));
            summary.addView(text(DeadlineReceiver.emphasized(this,minutes)?"강조 알림":"일반 알림",13,MUTED));
            row.addView(summary,new LinearLayout.LayoutParams(0,-2,1));
            row.addView(action("edit",label+" 알림 편집",()->editReminder(minutes)));
            row.addView(action("delete",label+" 알림 삭제",()->{
                DeadlineReceiver.changeReminder(this,minutes,null,false);showSettings();
            }));
            body.addView(row);
        }
        body.addView(text("알림을 전부 삭제하면 알림이 울리지 않습니다.",14,MUTED));
        gap(body,16);rule(body,EDGE);gap(body,16);
        body.addView(control("사이트 계정 관리",this::editAccounts));
    }
    @Override protected void onResume(){super.onResume();DeadlineReceiver.schedule(this);}
    private enum LoginState {
        EMPTY("계정 미입력"), READY("로그인 확인 전"), CHECKING("로그인 확인 중…"),
        OK("로그인 성공"), FAILED("로그인 실패"), UNKNOWN("로그인 확인 불가");
        final String label;
        LoginState(String label){this.label=label;}
    }
    private final LoginState[] login={LoginState.EMPTY,LoginState.EMPTY,LoginState.EMPTY};
    private final String[] loginDetail={"","",""};
    private final TextView[] badges=new TextView[3];
    private final boolean[] edited=new boolean[3];
    private void loginStatus(int site,LoginState state,String message){
        login[site]=state;loginDetail[site]=message;paintStatus(site);
    }
    private void paintStatus(int site){
        TextView badge=badges[site];
        if(!pickingAccounts || badge==null)return;
        LoginState state=edited[site]?LoginState.READY:login[site];
        boolean problem=state==LoginState.FAILED || state==LoginState.UNKNOWN;
        String label=edited[site]?"변경 사항이 있습니다":state.label;
        if(problem && !loginDetail[site].isEmpty())label+=" · "+loginDetail[site];
        badge.setText(label);badge.setTextColor(state==LoginState.OK?SAGE:problem?0xff88382f:MUTED);
        badge.setBackground(surface(state==LoginState.OK?SAGE_WASH:problem?0xffffeeeb:SUBTLE_SURFACE,8,0));
    }
    private final Map<String,LinearLayout> externalEditors=new HashMap<>();
    private Runnable refreshExternalTabs;
    private void editAccounts(){
        if(pickingAccounts)return;
        stopSheetMotion();sheetDay=selected;sheetShare=selected==null?0f:OPEN_SHARE;
        pickingAccounts=true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        root.removeAllViews();
        LinearLayout bar=new LinearLayout(this);bar.setGravity(Gravity.CENTER_VERTICAL);pad(bar,6,6);
        bar.addView(headline("계정 관리",26,INK),new LinearLayout.LayoutParams(0,-2,1));
        bar.addView(action("close","계정 설정 닫기",this::closeAccounts));root.addView(bar);rule(root,EDGE);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout form=vertical();pad(form,8,8);form.setFocusableInTouchMode(true);scroll.addView(form);
        gap(form,8);
        form.addView(bold("연결 사이트",14));gap(form,8);
        LinearLayout tabs=new LinearLayout(this);tabs.setBackground(surface(SUBTLE_SURFACE,12,0));pad(tabs,3,3);HorizontalScrollView siteStrip=new HorizontalScrollView(this);siteStrip.addView(tabs);form.addView(siteStrip);gap(form,14);
        siteStrip.setHorizontalScrollBarEnabled(false);scroll.setBackgroundColor(PAPER);reveal(scroll,0,12);final int[] activeSite={-1};
        LinearLayout externalPanel=vertical();externalPanel.setVisibility(View.GONE);
        EditText[] ids=new EditText[3], passwords=new EditText[3];
        TextView[] switches=new TextView[3];LinearLayout[] panels=new LinearLayout[3];
        for(int i=0;i<3;i++){
            final int site=i;String name=CourseSync.NAMES[i];
            LinearLayout panel=vertical();panels[i]=panel;panel.setBackground(surface(PAPER,16,EDGE));pad(panel,16,16);form.addView(panel);
            TextView title=headline(name,24,INK);panel.addView(title);panel.addView(text(Uri.parse(CourseSync.ROOT[i]).getHost(),13,MUTED));gap(panel,20);
            panel.addView(bold("아이디",14));gap(panel,5);ids[i]=field(false);panel.addView(ids[i]);gap(panel,14);
            panel.addView(bold("비밀번호",14));gap(panel,5);passwords[i]=field(true);panel.addView(passwords[i]);
            CheckBox visible=new CheckBox(this);visible.setText("비밀번호 표시");visible.setTextColor(MUTED);
            visible.setMinHeight(dp(48));panel.addView(visible);
            visible.setOnCheckedChangeListener((button,show)->{
                EditText field=passwords[site];int start=field.getSelectionStart(),end=field.getSelectionEnd();
                field.setTransformationMethod(show?null:android.text.method.PasswordTransformationMethod.getInstance());
                if(start>=0 && end>=0)field.setSelection(start,end);
            });
            JSONObject stored;
            try{stored=accounts.read(name);}catch(Exception ex){stored=new JSONObject();passwords[i].setHint("계정 정보를 다시 입력하세요");}
            final JSONObject baseline=stored;
            ids[i].setText(baseline.optString("id"));passwords[i].setText(baseline.optString("pw"));
            edited[site]=false;
            if(login[site]==LoginState.EMPTY && ids[i].length()>0)login[site]=LoginState.READY;
            TextView badge=text("",14,MUTED);badges[i]=badge;pad(badge,10,7);
            badge.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);panel.addView(badge);paintStatus(i);
            gap(panel,14);
            TextView submit=control("로그인",()->{
                String id=ids[site].getText().toString().trim(),pw=passwords[site].getText().toString();
                if(id.isEmpty()!=pw.isEmpty()){
                    EditText missing=id.isEmpty()?ids[site]:passwords[site];
                    missing.requestFocus();missing.setError("함께 입력해 주세요");return;
                }
                boolean ownerChanged=!id.equals(baseline.optString("id"));
                try{
                    accounts.save(name,id,pw);baseline.put("id",id).put("pw",pw);
                }catch(Exception error){Toast.makeText(this,"계정을 저장하지 못했습니다.",Toast.LENGTH_LONG).show();return;}
                edited[site]=false;
                generation[site]++;busy[site]=false;clients[site]=new CourseSync(site);errors[site]="";
                if(pending[site]!=null)pending[site].cancel(true);
                if(ownerChanged && records(site).length()>0){
                    CalendarExport.removeSource(this,name);DeadlineReceiver.update(this,site,new JSONArray());
                }
                ids[site].setText(id);
                visible.setChecked(false);
                getSharedPreferences("native",0).edit().putBoolean("setup",true).apply();permissions();sync(site);
            });
            panel.addView(submit);submit.setEnabled(false);submit.setAlpha(0.4f);
            android.text.TextWatcher watcher=new android.text.TextWatcher(){
                public void beforeTextChanged(CharSequence s,int start,int count,int after){}
                public void onTextChanged(CharSequence s,int start,int before,int count){boolean changed=!ids[site].getText().toString().trim().equals(baseline.optString("id"))
                        || !passwords[site].getText().toString().equals(baseline.optString("pw"));
                    edited[site]=changed;submit.setEnabled(changed);submit.setAlpha(changed?1f:0.4f);paintStatus(site);}
                public void afterTextChanged(android.text.Editable value){}
            };
            ids[i].addTextChangedListener(watcher);passwords[i].addTextChangedListener(watcher);
            TextView tab=control(name,()->{
                int previous=activeSite[0];activeSite[0]=site;form.requestFocus();externalPanel.setVisibility(View.GONE);
                for(int j=3;j<tabs.getChildCount();j++)tabs.getChildAt(j).setBackground(buttonSurface(ACCENT));
                for(int n=0;n<3;n++){
                    boolean active=n==site;panels[n].setVisibility(active?View.VISIBLE:View.GONE);
                    switches[n].setSelected(active);switches[n].setTextColor(PAPER);
                    switches[n].setBackground(buttonSurface(active?0xff163967:ACCENT));
                }
                if(previous>=0 && previous!=site)reveal(panel,site>previous?16:-16,0);
            });
            switches[i]=tab;tab.setVisibility(siteEnabled(i)?View.VISIBLE:View.GONE);
            tabs.addView(tab,new LinearLayout.LayoutParams(dp(88),-2));
            if(site>0)panel.addView(control("사이트 삭제",()->new AlertDialog.Builder(this)
                .setTitle(name+" 삭제").setMessage("이 사이트의 계정, 가져온 과제와 연동 일정을 삭제할까요?")
                .setNegativeButton("취소",null).setPositiveButton("삭제",(dialog,which)->{
                    try{
                        accounts.save(name,"","");setOptionalSite(site,false);
                        generation[site]++;if(pending[site]!=null)pending[site].cancel(true);
                        clients[site]=new CourseSync(site);busy[site]=false;errors[site]="";
                        CalendarExport.removeSource(this,name);DeadlineReceiver.update(this,site,new JSONArray());
                        baseline.remove("id");baseline.remove("pw");ids[site].setText("");passwords[site].setText("");
                        visible.setChecked(false);loginStatus(site,LoginState.EMPTY,"");
                        tab.setVisibility(View.GONE);switches[0].performClick();
                    }catch(Exception e){Toast.makeText(this,"사이트 삭제 실패",Toast.LENGTH_LONG).show();}
                }).show()));
        }
        switches[0].performClick();gap(form,14);
        form.addView(externalPanel);pad(externalPanel,18,18);externalPanel.setBackground(surface(PAPER,14,EDGE));
        refreshExternalTabs=()->{
            while(tabs.getChildCount()>3)tabs.removeViewAt(3);
            String selectedUrl=(String)externalPanel.getTag();
            boolean restore=externalPanel.getVisibility()==View.VISIBLE;
            for(String address:externalUrls()){
                String siteName=getSharedPreferences("siteNames",0).getString(address,Uri.parse(address).getHost());
                TextView siteTab=control(siteName,()->{});
                siteTab.setOnClickListener(v->{
                    activeSite[0]=-1;form.requestFocus();
                    for(int j=0;j<tabs.getChildCount();j++){
                        View t=tabs.getChildAt(j);t.setSelected(t==siteTab);
                        t.setBackground(buttonSurface(t==siteTab?0xff163967:ACCENT));
                    }
                    for(LinearLayout panel:panels)panel.setVisibility(View.GONE);
                    externalPanel.setTag(address);externalPanel.removeAllViews();externalPanel.setVisibility(View.VISIBLE);
                    externalPanel.addView(headline(siteName,22,INK));
                    externalPanel.addView(text(address,14,MUTED));gap(externalPanel,12);
                    externalPanel.addView(text(externalStatus.getOrDefault(address,"연결됨"),14,MUTED));gap(externalPanel,12);
                    LinearLayout editor=externalEditors.get(address);
                    if(editor==null){editor=externalForm(address);externalEditors.put(address,editor);}
                    externalPanel.addView(editor);
                });
                siteTab.setContentDescription(siteName+" "+address);tabs.addView(siteTab);
                if(restore && address.equals(selectedUrl))siteTab.performClick();
            }
            TextView add=control("＋",()->chooseSite(switches));
            add.setContentDescription("외부 사이트 추가");tabs.addView(add,new LinearLayout.LayoutParams(dp(48),-2));
            if(restore && !externalUrls().contains(selectedUrl))switches[0].performClick();
        };
        refreshExternalTabs.run();
        gap(form,12);form.addView(text("계정 정보는 이 기기에 암호화해 저장합니다.",13,MUTED));
    }
    private boolean siteEnabled(int i){
        return i==0 || getSharedPreferences("native",0).getStringSet("optionalSites",Collections.emptySet()).contains(CourseSync.NAMES[i]);
    }
    private void setOptionalSite(int i,boolean enabled){
        if(i<=0 || i>=CourseSync.NAMES.length)throw new IllegalArgumentException();
        SharedPreferences prefs=getSharedPreferences("native",0);
        Set<String> sites=new HashSet<>(prefs.getStringSet("optionalSites",Collections.emptySet()));
        if(enabled)sites.add(CourseSync.NAMES[i]);else sites.remove(CourseSync.NAMES[i]);
        prefs.edit().putStringSet("optionalSites",sites).apply();
    }
    private void chooseSite(TextView[] switches){
        List<Integer> available=new ArrayList<>();
        List<String> labels=new ArrayList<>();
        for(int i=1;i<CourseSync.NAMES.length;i++)if(!siteEnabled(i)){
            available.add(i);labels.add(CourseSync.NAMES[i]);
        }
        labels.add("다른 사이트 연결");
        new AlertDialog.Builder(this).setTitle("사이트 추가").setItems(labels.toArray(new String[0]),(dlg,index)->{
            if(index==available.size()){externalForm("");return;}
            int site=available.get(index);setOptionalSite(site,true);
            switches[site].setVisibility(View.VISIBLE);switches[site].performClick();
        }).setNegativeButton("취소",null).show();
    }
    private final ExecutorService externalQueue=Executors.newSingleThreadExecutor();
    private final Map<String,Integer> externalTickets=new HashMap<>();
    private final Map<String,String> externalStatus=new HashMap<>();
    private Set<String> externalUrls(){
        return new TreeSet<>(getSharedPreferences("native",0).getStringSet("externalUrls",Collections.emptySet()));
    }
    private void setExternalUrl(String url,boolean include){
        Set<String> urls=externalUrls();
        if(include)urls.add(url);else urls.remove(url);
        getSharedPreferences("native",0).edit().putStringSet("externalUrls",urls).apply();
    }
    private LinearLayout externalForm(String saved){
        boolean adding=saved.isEmpty();
        LinearLayout form=vertical();pad(form,adding?18:0,12);
        if(adding)form.addView(text("연결할 사이트의 과제 목록 주소와 계정을 입력하세요.",14,MUTED));
        EditText name=field(false);name.setHint("사이트 이름 (선택)");
        String originalName=getSharedPreferences("siteNames",0).getString(saved,"");
        name.setText(originalName);
        EditText url=field(false),id=field(false),pw=field(true);
        url.setHint("https://… 과제 목록 주소");url.setText(saved);
        EditText[] fields={name,url,id,pw};String[] labels={"사이트 이름","과제 목록 주소","아이디","비밀번호"};
        for(int i=0;i<fields.length;i++){
            if(!adding && fields[i]==url)continue;
            gap(form,8);form.addView(bold(labels[i],14));gap(form,4);form.addView(fields[i]);
        }
        if(!adding)try{JSONObject credentials=accounts.read(saved);id.setText(credentials.optString("id"));pw.setText(credentials.optString("pw"));}
        catch(Exception ignored){pw.setHint("계정 정보를 다시 입력하세요");}
        String savedId=id.getText().toString(),savedPassword=pw.getText().toString();
        CheckBox visible=new CheckBox(this);visible.setText("비밀번호 표시");form.addView(visible);
        visible.setOnCheckedChangeListener((v,show)->pw.setTransformationMethod(show?null:android.text.method.PasswordTransformationMethod.getInstance()));
        TextView submit=control(adding?"연결 및 불러오기":"로그인",()->{});
        form.addView(submit);
        TextView pick=control("웹페이지에서 수집 규칙 선택",()->{});
        gap(form,8);form.addView(pick);
        if(!adding){
            gap(form,14);
            form.addView(control("사이트 삭제",()->deleteExternal(saved)));
        }
        AlertDialog dialog;
        if(adding){
            ScrollView scroll=new ScrollView(this);scroll.addView(form);
            dialog=new AlertDialog.Builder(this).setTitle("외부 사이트 연결").setView(scroll).setNegativeButton("닫기",null).create();
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);dialog.show();
        }else dialog=null;
        Runnable update=()->{
            boolean accountChanged=!id.getText().toString().trim().equals(savedId)||!pw.getText().toString().equals(savedPassword);
            boolean changed=adding || accountChanged || !name.getText().toString().trim().equals(originalName);
            submit.setEnabled(changed);submit.setAlpha(changed?1f:0.4f);
            if(!adding)submit.setText(!accountChanged && changed?"이름 저장":"로그인");
        };
        android.text.TextWatcher watcher=new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence value,int start,int count,int after){}
            public void onTextChanged(CharSequence value,int start,int before,int count){update.run();}
            public void afterTextChanged(android.text.Editable value){}
        };
        for(EditText field:new EditText[]{name,id,pw})field.addTextChangedListener(watcher);
        update.run();
        pick.setOnClickListener(v->{
            String address=url.getText().toString().trim(),user=id.getText().toString().trim(),secret=pw.getText().toString();
            ExternalSite site;
            try{site=new ExternalSite(address);}catch(IllegalArgumentException e){url.setError("HTTPS 과제 목록 주소를 확인해 주세요.");return;}
            if(user.isEmpty()||secret.isEmpty()){(user.isEmpty()?id:pw).setError("계정을 입력해 주세요.");return;}
            new RulePicker(this,site,rule->{if(dialog!=null)dialog.dismiss();syncExternal(address,user,secret,true,rule,name.getText().toString().trim());}).start(user,secret);
        });
        submit.setOnClickListener(v->{
            String address=url.getText().toString().trim();
            try{new ExternalSite(address);}catch(IllegalArgumentException e){url.setError("HTTPS 과제 목록 주소를 확인해 주세요.");return;}
            if(id.length()==0||pw.length()==0){(id.length()==0?id:pw).setError("계정을 입력해 주세요.");return;}
            String enteredName=name.getText().toString().trim(),user=id.getText().toString().trim(),secret=pw.getText().toString();
            if(!saved.isEmpty() && !originalName.equals(enteredName)){
                try{
                    JSONObject stored=accounts.read(saved);
                    if(user.equals(stored.optString("id")) && secret.equals(stored.optString("pw"))){
                        saveSiteName(saved,enteredName);externalEditors.remove(saved);
                        if(refreshExternalTabs!=null)refreshExternalTabs.run();
                        if(dialog!=null)dialog.dismiss();return;
                    }
                }catch(Exception ignored){}
            }
            syncExternal(address,user,secret,true,enteredName);if(dialog!=null)dialog.dismiss();
        });
        return form;
    }
    private void deleteExternal(String address){
        if(!externalUrls().contains(address))return;
        new AlertDialog.Builder(this).setTitle("사이트 삭제")
            .setMessage(getSharedPreferences("siteNames",0).getString(address,Uri.parse(address).getHost())+
                "의 계정, 수집 규칙, 과제와 연동 일정을 삭제할까요?")
            .setNegativeButton("취소",null).setPositiveButton("삭제",(dialog,which)->{
                try{
                    externalTickets.merge(address,1,Integer::sum);
                    accounts.save(address,"","");setExternalUrl(address,false);saveSiteName(address,"");
                    getSharedPreferences("siteRules",0).edit().remove(address).apply();
                    replaceExternal(address,new JSONArray());
                    externalEditors.remove(address);externalStatus.remove(address);
                    if(refreshExternalTabs!=null)refreshExternalTabs.run();render();
                }catch(Exception e){Toast.makeText(this,"사이트 삭제 실패",Toast.LENGTH_LONG).show();}
            }).show();
    }
    private void replaceExternal(String url,JSONArray result)throws JSONException{
        JSONArray merged=new JSONArray(),previous=records(3);
        for(int i=0;i<previous.length();i++){
            JSONObject item=previous.getJSONObject(i);
            if(!url.equals(item.optString("sourceUrl")))merged.put(item);
        }
        for(int i=0;i<result.length();i++){
            JSONObject item=result.getJSONObject(i);
            item.put("sourceUrl",url).put("calendarKey",url+"|"+item.getString("link"));merged.put(item);
        }
        DeadlineReceiver.update(this,3,merged);
    }
    private void saveSiteName(String url,String name){
        SharedPreferences.Editor editor=getSharedPreferences("siteNames",0).edit();
        if(name.isEmpty())editor.remove(url);else editor.putString(url,name);
        editor.apply();
    }
    private void syncExternal(String url,String id,String pw,boolean connecting,String name){
        String stored=getSharedPreferences("siteRules",0).getString(url,null);
        try{syncExternal(url,id,pw,connecting,stored==null?null:new JSONObject(stored),name);}
        catch(JSONException e){Toast.makeText(this,"수집 규칙을 다시 선택해 주세요.",Toast.LENGTH_LONG).show();}
    }
    private void syncExternal(String url,String id,String pw,boolean connecting,JSONObject rule,String name){
        int ticket=externalTickets.merge(url,1,Integer::sum);
        externalStatus.put(url,"불러오는 중");
        if(connecting)Toast.makeText(this,"외부 사이트 과제를 확인하고 있어요.",Toast.LENGTH_SHORT).show();
        externalQueue.execute(()->{
            try{
                ExternalSite site=new ExternalSite(url);
                JSONArray result=site.collect(id,pw,rule);
                runOnUiThread(()->{
                    if(isDestroyed()||externalTickets.get(url)!=ticket)return;
                    Runnable commit=()->{
                        if(isDestroyed()||externalTickets.get(url)!=ticket)return;
                    try{
                        if(connecting){externalEditors.remove(url);accounts.save(url,id,pw);setExternalUrl(url,true);saveSiteName(url,name);
                            if(rule!=null)getSharedPreferences("siteRules",0).edit().putString(url,rule.toString()).apply();}
                        replaceExternal(url,result);
                        String message="과제 "+result.length()+"개 동기화";
                        externalStatus.put(url,message);if(refreshExternalTabs!=null)refreshExternalTabs.run();
                        if(connecting){
                            getSharedPreferences("native",0).edit().putBoolean("setup",true).apply();
                            Toast.makeText(this,message,Toast.LENGTH_LONG).show();permissions();
                        }
                    }catch(Exception e){externalStatus.put(url,"저장 실패");Toast.makeText(this,"저장 실패",Toast.LENGTH_LONG).show();}
                    render();
                    };
                    if(!connecting){commit.run();return;}
                    externalStatus.remove(url);
                    if(refreshExternalTabs!=null)refreshExternalTabs.run();
                    previewImport(result,commit,()->new RulePicker(this,new ExternalSite(url),
                        revised->syncExternal(url,id,pw,true,revised,name)).start(id,pw));
                });
            }catch(Exception e){
                runOnUiThread(()->{
                    if(isDestroyed()||externalTickets.get(url)!=ticket)return;
                    String msg=e instanceof java.io.IOException && e.getMessage()!=null && e.getMessage().matches(".*[가-힣].*")?e.getMessage():"외부 사이트 접속 또는 목록 확인 실패";
                    externalStatus.put(url,msg);if(refreshExternalTabs!=null)refreshExternalTabs.run();
                    if(connecting)new AlertDialog.Builder(this).setTitle("사이트 연결 실패").setMessage(msg)
                        .setNeutralButton("HTML 요소 선택",(d,w)->new RulePicker(this,new ExternalSite(url),
                            revised->syncExternal(url,id,pw,true,revised,name)).start(id,pw)).setPositiveButton("닫기",null).show();
                    render();
                });
            }
        });
    }
    private JSONArray records(int i){
        try{return new JSONArray(tasks.getString(DeadlineReceiver.SOURCES[i],"[]"));}catch(JSONException e){return new JSONArray();}
    }
    private void refreshAll(){
        for(int i=0;i<3;i++)sync(i);
        for(String url:externalUrls()){
            try{
                JSONObject account=accounts.read(url);
                syncExternal(url,account.optString("id"),account.optString("pw"),false,null);
            }catch(Exception e){externalStatus.put(url,"계정을 다시 연결해 주세요.");}
        }
        render();
    }
    private void sync(int i){
        if(!siteEnabled(i))return;
        final YearMonth target=month;
        List<YearMonth> needed=new ArrayList<>();
        for(int delta:new int[]{0,-1,1}){
            if(delta!=0 && i!=0)continue;
            if(delta==-1 && target.atDay(1).getDayOfWeek()==DayOfWeek.SUNDAY)continue;
            if(delta==1 && target.atEndOfMonth().getDayOfWeek()==DayOfWeek.SATURDAY &&
                !target.equals(YearMonth.now(CourseSync.SEOUL)))continue;
            needed.add(target.plusMonths(delta));
        }
        JSONObject account;
        try{account=accounts.read(CourseSync.NAMES[i]);}catch(Exception e){errors[i]="계정을 다시 저장해 주세요";loginStatus(i,LoginState.UNKNOWN,errors[i]);render();return;}
        if(account.optString("id").isEmpty()){loginStatus(i,LoginState.EMPTY,"");return;}
        final int ticket=++generation[i];
        final CourseSync client=clients[i];
        final JSONArray previous=records(i);
        busy[i]=true;errors[i]="";loginStatus(i,LoginState.CHECKING,"");
        if(pending[i]!=null)pending[i].cancel(true);
        pending[i]=queues[i].submit(()->{
            Runnable authenticated=()->runOnUiThread(()->{
                if(!isDestroyed() && generation[i]==ticket)loginStatus(i,LoginState.OK,"");
            });
            try{
                CourseSync.SyncPages pages=new CourseSync.SyncPages();
                JSONArray result=previous;
                for(YearMonth part:needed){
                    if(Thread.currentThread().isInterrupted())return;
                    try{result=client.run(account,part,result,authenticated,pages);}
                    catch(CourseSync.LoginFailure expired){throw expired;}
                    catch(java.io.IOException unavailable){
                        if(part.equals(target))throw unavailable;
                        if(Thread.currentThread().isInterrupted())return;
                        continue;
                    }
                    final JSONArray snapshot=new JSONArray(result.toString());
                    runOnUiThread(()->{
                        if(isDestroyed()||generation[i]!=ticket)return;
                        DeadlineReceiver.update(this,i,snapshot);
                        render();
                    });
                }
                runOnUiThread(()->{if(!isDestroyed()&&generation[i]==ticket){busy[i]=false;render();}});
            }catch(Exception ex){
                runOnUiThread(()->{if(isDestroyed()||generation[i]!=ticket)return;
                    String message=ex.getMessage();
                    errors[i]=(ex instanceof java.io.IOException && message!=null && message.matches(".*[가-힣].*"))?message:"접속 또는 계정 확인 필요";
                    if(ex instanceof CourseSync.LoginFailure)loginStatus(i,LoginState.FAILED,errors[i]);
                    else if(login[i]==LoginState.CHECKING)loginStatus(i,LoginState.UNKNOWN,errors[i]);
                    busy[i]=false;render();});
            }
        });
    }
    private final class MonthGrid extends LinearLayout {
        private final int touchSlop;
        private float startX, startY;
        private boolean dragging, ignored;

        MonthGrid(){
            super(CalendarActivity.this);
            setOrientation(VERTICAL);
            touchSlop=ViewConfiguration.get(getContext()).getScaledTouchSlop();
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event){
            int action=event.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN){
                startX=event.getX();startY=event.getY();
                dragging=false;ignored=false;
                super.dispatchTouchEvent(event);
                return true;
            }
            if(action==MotionEvent.ACTION_POINTER_DOWN)ignored=true;
            float dx=event.getX()-startX, dy=event.getY()-startY;
            if(!ignored && !dragging && (action==MotionEvent.ACTION_MOVE || action==MotionEvent.ACTION_UP)){
                if(Math.abs(dy)>touchSlop && Math.abs(dy)>=Math.abs(dx))ignored=true;
                else if(Math.abs(dx)>touchSlop && Math.abs(dx)>1.4f*Math.abs(dy)){
                    dragging=true;
                    MotionEvent cancel=MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                }
            }
            if(!dragging)return super.dispatchTouchEvent(event);
            if(action==MotionEvent.ACTION_UP && !ignored && Math.abs(dx)>=dp(48) && Math.abs(dx)>1.4f*Math.abs(dy))
                move(dx<0?1:-1);
            return true;
        }
    }
    private void move(int delta){stopSheetMotion();sheetShare=0f;sheetDay=null;month=month.plusMonths(delta);selected=null;sync(0);monthDirection=delta;render();}
    private void render(){
        if(pickingAccounts||settingsOpen)return;
        root.removeAllViews();
        LinearLayout monthBar=new LinearLayout(this);monthBar.setGravity(Gravity.CENTER_VERTICAL);pad(monthBar,6,4);
        LinearLayout masthead=vertical();pad(masthead,0,6);
        masthead.addView(bold(month.getYear()+"년",13));
        String monthName=month.getMonthValue()+"월";
        TextView monthTitle=headline(monthName,42,INK);
        monthTitle.setSingleLine();monthTitle.setAutoSizeTextTypeUniformWithConfiguration(20,42,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        masthead.addView(monthTitle,new LinearLayout.LayoutParams(-1,dp(54)));
        monthBar.addView(masthead,new LinearLayout.LayoutParams(0,-2,1));
        monthBar.addView(action("previous","이전 달",()->move(-1)));
        monthBar.addView(action("next","다음 달",()->move(1)));
        View separator=new View(this);separator.setBackgroundColor(EDGE);
        monthBar.addView(separator,new LinearLayout.LayoutParams(dp(1),dp(20)));
        boolean syncing=busy[0]||busy[1]||busy[2]||externalStatus.containsValue("불러오는 중");
        ImageButton refresh=action("refresh","과제 새로고침",this::refreshAll);
        refresh.setEnabled(!syncing);refresh.setAlpha(syncing?0.4f:1f);
        monthBar.addView(refresh);
        monthBar.addView(action("settings","설정",this::showSettings));
        root.addView(monthBar);rule(root,EDGE);
        if(syncing){
            ProgressBar progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT));progress.setIndeterminate(true);progress.setContentDescription("과제 동기화 중");
            root.addView(progress,new LinearLayout.LayoutParams(-1,dp(3)));
        }
        for(int i=0;i<3;i++)if(!errors[i].isEmpty()){TextView err=text(CourseSync.NAMES[i]+" · "+errors[i],13,0xff833b34);pad(err,10,6);err.setBackground(surface(0xfffbeae6,10,0));err.setOnClickListener(v->showSettings());root.addView(err);}
        Map<LocalDate,List<JSONObject>> days=new HashMap<>();
        for(int i=0;i<DeadlineReceiver.SOURCES.length;i++){
            if(i<CourseSync.NAMES.length && !siteEnabled(i))continue;
            JSONArray list=records(i);
            for(int n=0;n<list.length();n++){JSONObject t=list.optJSONObject(n);if(t==null)continue;
                String raw=t.optString("dueDate");try{
                    LocalDate day=raw.length()==10?LocalDate.parse(raw):OffsetDateTime.parse(raw).atZoneSameInstant(CourseSync.SEOUL).toLocalDate();
                    days.computeIfAbsent(day,d->new ArrayList<>()).add(t);
                }catch(DateTimeException ignored){}}
        }
        for(List<JSONObject> values:days.values())values.sort(Comparator.comparing(this::deadlineTime));
        LinearLayout weekdays=new LinearLayout(this);weekdays.setBackgroundColor(PAPER);root.addView(weekdays);
        for(String d:new String[]{"일","월","화","수","목","금","토"}){
            TextView w=bold(d,13);w.setTextColor(d.equals("일")?0xff944855:MUTED);w.setGravity(Gravity.CENTER);weekdays.addView(w,new LinearLayout.LayoutParams(0,dp(32),1));}
        LinearLayout grid=new MonthGrid();calendarGrid=grid;daySheet=null;root.addView(grid,new LinearLayout.LayoutParams(-1,0,1f-sheetShare));
        int offset=month.atDay(1).getDayOfWeek().getValue()%7;
        int rows=(month.lengthOfMonth()+offset+6)/7;
        for(int week=0;week<rows;week++){
            LinearLayout row=new LinearLayout(this);grid.addView(row,new LinearLayout.LayoutParams(-1,0,1));
            for(int col=0;col<7;col++){
                int num=week*7+col-offset+1;
                LinearLayout box=vertical();LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-1,1);lp.setMargins(dp(1),dp(1),dp(1),dp(1));row.addView(box,lp);
                LocalDate day=month.atDay(1).plusDays(num-1);
                boolean adjacent=!month.equals(YearMonth.from(day));
                boolean today=day.equals(LocalDate.now(CourseSync.SEOUL)),chosen=day.equals(selected);
                box.setBackground(surface(chosen?CONTROL_FILL:PAPER,8,chosen?0xffababab:0xfff2f2f2));
                box.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
                box.setPadding(dp(1),dp(3),dp(1),0);
                TextView label=headline(String.valueOf(day.getDayOfMonth()),16,today?Color.WHITE:adjacent?MUTED:col==0?0xff944855:INK);
                label.setGravity(Gravity.CENTER);
                if(today){GradientDrawable circle=new GradientDrawable();circle.setShape(GradientDrawable.OVAL);circle.setColor(ACCENT);label.setBackground(circle);}
                box.addView(label,new LinearLayout.LayoutParams(dp(25),dp(25)));
                if(adjacent)label.setAlpha(0.28f);
                List<JSONObject> items=days.getOrDefault(day,Collections.emptyList());
                if(selected==null){
                    for(int n=0;n<Math.min(2,items.size());n++){
                        JSONObject item=items.get(n);boolean done=item.optBoolean("isCompleted");
                        TextView chip=statusText(item.optString("displayTitle",item.optString("title")),done,11,9);
                        chip.setTextColor(done?MUTED:INK);chip.setSingleLine();chip.setEllipsize(TextUtils.TruncateAt.END);
                        chip.setIncludeFontPadding(false);pad(chip,2,1);
                        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);cp.topMargin=dp(2);box.addView(chip,cp);
                    }
                    if(items.size()>2)box.addView(text("+"+(items.size()-2),10,0xff52657b));
                }else if(!items.isEmpty()){
                    int completed=0;
                    for(JSONObject item:items)if(item.optBoolean("isCompleted"))completed++;
                    LinearLayout counts=new LinearLayout(this);counts.setGravity(Gravity.CENTER);
                    if(completed<items.size())counts.addView(statusText(String.valueOf(items.size()-completed),false,10,8));
                    if(completed>0){
                        TextView complete=statusText(String.valueOf(completed),true,10,8);
                        if(completed<items.size())complete.setPadding(dp(3),0,0,0);
                        counts.addView(complete);
                    }
                    box.addView(counts);
                }
                box.setContentDescription(day+" 과제 "+items.size()+"개");box.setOnClickListener(v->selectDay(!adjacent && day.equals(selected)?null:day));
            }
        }
        if(monthDirection!=0){reveal(grid,24*monthDirection,0);reveal(monthTitle,12*monthDirection,0);monthDirection=0;}
        if(sheetDay!=null){
            ScrollView scroll=new ScrollView(this);LinearLayout detail=vertical();scroll.setBackground(surface(SUBTLE_SURFACE,16,0));scroll.addView(detail);
            daySheet=scroll;root.addView(scroll,new LinearLayout.LayoutParams(-1,0,sheetShare));
            detail.setPadding(dp(14),dp(6),dp(14),dp(12));
            LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);
            String dayTitle=sheetDay.format(java.time.format.DateTimeFormatter.ofPattern("M월 d일 EEEE",Locale.KOREAN));
            header.addView(headline(dayTitle,22,INK),new LinearLayout.LayoutParams(0,-2,1));
            ImageButton dismiss=action("close","날짜 상세 닫기",()->selectDay(null));header.addView(dismiss);detail.addView(header);
            List<JSONObject> items=days.getOrDefault(sheetDay,Collections.emptyList());
            if(items.isEmpty())detail.addView(text("마감 일정이 없습니다",14,MUTED));
            for(JSONObject item:items){
                LinearLayout card=taskRow(item,false);
                detail.addView(card);gap(detail,6);
                card.setOnClickListener(v->open(item.optString("link")));card.setFocusable(true);
            }
        }
    }
    private TextView statusText(String label,boolean done,int textSize,int iconSize){
        TextView view=text(label,textSize,done?SAGE:ACCENT);
        String resource=done?"status_complete":"status_pending";
        android.graphics.drawable.Drawable icon=getDrawable(getResources().getIdentifier(resource,"drawable",getPackageName()));
        icon.setBounds(0,0,dp(iconSize),dp(iconSize));view.setCompoundDrawablesRelative(icon,null,null,null);
        view.setCompoundDrawablePadding(dp(iconSize<10?2:4));view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }
    private LinearLayout taskRow(JSONObject item,boolean preview){
        LinearLayout row=new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);pad(row,12,12);
        row.setBackground(surface(PAPER,12,EDGE));
        LinearLayout when=vertical();
        if(preview){
            String raw=item.optString("dueDate");
            try{
                LocalDate day=raw.length()==10?LocalDate.parse(raw):OffsetDateTime.parse(raw).atZoneSameInstant(CourseSync.SEOUL).toLocalDate();
                when.addView(text(day.toString(),12,MUTED));
            }catch(DateTimeException invalid){when.addView(text(raw,12,MUTED));}
        }
        TextView time=headline(deadlineTime(item),18,INK);time.setFontFeatureSettings("tnum");when.addView(time);
        row.addView(when,new LinearLayout.LayoutParams(dp(preview?86:60),-2));
        LinearLayout content=vertical();content.setPadding(dp(10),0,0,0);
        row.addView(content,new LinearLayout.LayoutParams(0,-2,1));
        boolean done=item.optBoolean("isCompleted");
        TextView title=bold(item.optString("displayTitle",item.optString("title")),15);
        title.setTextColor(done?MUTED:INK);content.addView(title);
        gap(content,4);
        content.addView(statusText(done?"제출 완료":preview?"제출 완료 미확인":"완료 미확인",done,12,12));
        return row;
    }
    private void previewImport(JSONArray tasks,Runnable commit,Runnable revise){
        LinearLayout layout=vertical();pad(layout,18,14);
        layout.addView(headline("수집 미리보기",24,INK));gap(layout,4);
        layout.addView(text("가져온 과제 "+tasks.length()+"개",14,MUTED));gap(layout,12);
        ScrollView scroll=new ScrollView(this);LinearLayout list=vertical();scroll.addView(list);
        layout.addView(scroll,new LinearLayout.LayoutParams(-1,-2,1));
        if(tasks.length()==0)list.addView(text("가져온 과제가 없습니다.",14,MUTED));
        for(int i=0;i<tasks.length();i++){
            JSONObject item=tasks.optJSONObject(i);
            if(item!=null){list.addView(taskRow(item,true));gap(list,6);}
        }
        AlertDialog dialog=new AlertDialog.Builder(this).setView(layout).create();
        gap(layout,8);layout.addView(control("확인하고 저장",()->{dialog.dismiss();commit.run();}));
        LinearLayout actions=new LinearLayout(this);layout.addView(actions);
        actions.addView(control("취소",dialog::dismiss),new LinearLayout.LayoutParams(0,-2,1));
        actions.addView(control("HTML 요소 다시 선택",()->{dialog.dismiss();revise.run();}),new LinearLayout.LayoutParams(0,-2,2));
        dialog.show();
    }
    private void open(String link){
        Uri uri=Uri.parse(link);boolean valid=false;
        for(String root:CourseSync.ROOT)if(link.startsWith(root+"/"))valid=true;
        if(!valid)for(String site:externalUrls()){
            try{new ExternalSite(site).local(link);valid=true;break;}catch(Exception ignored){}
        }
        if(!valid)return;
        Intent intent=new Intent(Intent.ACTION_VIEW,uri);
        try{startActivity(intent.setPackage("com.android.chrome"));}catch(ActivityNotFoundException ex){
            try{startActivity(intent.setPackage(null));}catch(ActivityNotFoundException ignored){Toast.makeText(this,"브라우저가 필요합니다",Toast.LENGTH_LONG).show();}}
    }
    @Override protected void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putString("month",month.toString());if(selected!=null)out.putString("day",selected.toString());}
    @Override public void onBackPressed(){if(pickingAccounts)closeAccounts();else if(settingsOpen)closeSettings();else if(selected!=null){selectDay(null);}else super.onBackPressed();}
    @Override protected void onDestroy(){externalQueue.shutdownNow();stopSheetMotion();for(int i=0;i<3;i++){generation[i]++;queues[i].shutdownNow();}super.onDestroy();}
}
