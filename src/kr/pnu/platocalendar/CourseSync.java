package kr.pnu.platocalendar;

import org.jsoup.*;
import org.jsoup.nodes.*;
import org.jsoup.select.Elements;
import org.json.*;
import java.io.IOException;
import java.net.*;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import java.util.concurrent.*;

class CourseSync {
    static final String[] NAMES={"PLATO","NESPA","Moodle"};
    static final String[] ROOT={"https://plato.pusan.ac.kr","https://emerald.pusan.ac.kr","https://practice.leafmill.com"};
    static final String[] LOGIN={"/login/index.php","/ds2026/login/","/login/index.php"};
    static final String[] HOME={"/local/ubion/allcourse/regular/index.php","/ds2026/submission_list/","/course/view.php?id=6"};
    static final ZoneId SEOUL=ZoneId.of("Asia/Seoul");
    final int site;
    private final Connection session=Jsoup.newSession().timeout(18000).maxBodySize(8*1024*1024).followRedirects(false);
    private boolean signed;
    CourseSync(int i){site=i;}
    private String safe(String value)throws IOException{
        URI uri=URI.create(ROOT[site]).resolve(value);
        if(!"https".equals(uri.getScheme())||!URI.create(ROOT[site]).getAuthority().equals(uri.getRawAuthority()))
            throw new IOException("다른 인증 사이트로 연결되었습니다. 추가 인증이 필요합니다.");
        return uri.toString();
    }
    Document request(String value,Map<String,String> fields,String referer)throws IOException{
        String url=safe(value);
        for(int redirects=0;redirects<8;redirects++){
            if(Thread.currentThread().isInterrupted())throw new IOException("동기화 중단");
            Connection req=session.newRequest().url(url);
            if(fields!=null)req.method(Connection.Method.POST).data(fields).referrer(referer);
            Connection.Response response=req.execute();
            if(response.statusCode()/100!=3)return response.parse();
            if(fields!=null && response.statusCode()>=307)throw new IOException("로그인 주소가 변경되었습니다.");
            String location=response.header("Location");
            if(location==null)throw new IOException("페이지 이동 실패");
            url=safe(URI.create(url).resolve(location).toString());fields=null;
        }
        throw new IOException("로그인 이동이 반복됩니다.");
    }
    private Document get(String path)throws IOException{return request(path,null,null);}
    private boolean authenticated(Document doc){
        return doc.selectFirst("a[href*=logout],form[action*=logout],body.loggedin:not(.notloggedin)")!=null;
    }
    static class LoginFailure extends IOException {
        LoginFailure(String message){super(message);}
    }
    // Owned by one sync job, so a manual refresh always reads fresh site data.
    static final class SyncPages {
        Document home;
        final Map<String,Document> reports=new HashMap<>();
    }
    JSONArray run(JSONObject account,YearMonth month,JSONArray previous,Runnable onAuthenticated)throws Exception{
        return run(account,month,previous,onAuthenticated,new SyncPages());
    }
    JSONArray run(JSONObject account,YearMonth month,JSONArray previous,Runnable onAuthenticated,SyncPages pages)throws Exception{
        Document home=pages.home;
        if(home==null && signed)home=get(HOME[site]);
        if(home==null || !authenticated(home)){
            signed=false;
            Document login=get(LOGIN[site]);
            if(!authenticated(login)){
                Element form=login.selectFirst(new String[]{"form#form-login-sso","form:has(input[name=user_id]):has(input[name=password])","form#login"}[site]);
                if(form==null || !"post".equalsIgnoreCase(form.attr("method")))throw new IOException("로그인 양식을 확인할 수 없습니다.");
                Map<String,String> data=new LinkedHashMap<>();
                for(Element input:form.select("input[type=hidden][name]"))data.put(input.attr("name"),input.val());
                data.put(site==1?"user_id":"username",account.getString("id"));
                data.put("password",account.getString("pw"));
                String action=safe(form.absUrl("action"));
                if(!URI.create(action).getPath().replaceAll("/$","").equals(LOGIN[site].replaceAll("/$","")))
                    throw new IOException("로그인 양식 주소를 확인해 주세요.");
                request(action,data,login.location());
            }
            home=get(HOME[site]);
            if(!authenticated(home)){
                if(home.selectFirst("form:has(input[type=password])")!=null)
                    throw new LoginFailure("아이디·비밀번호 또는 추가 인증을 확인해 주세요.");
                throw new IOException("로그인 상태를 확인할 수 없습니다.");
            }
            signed=true;
        }
        pages.home=home;
        onAuthenticated.run();
        Map<String,JSONObject> old=new LinkedHashMap<>();
        for(int i=0;i<previous.length();i++){JSONObject t=previous.getJSONObject(i);old.put(t.optString("link"),t);}
        if(site==1)return nespa(home,old);
        if(site==2)return moodle(home,old);
        return plato(home,month,old,pages);
    }
    static String course(String s){
        return s.replaceFirst("^(?:\\[?\\d{4}(?:년도?|[-_])\\s*\\d+학기\\]?\\s*)?(?:(?:교과)?과정\\s*(?:학부|대학원)\\s*)?","")
            .replaceFirst("\\s*[(（]\\s*\\d{1,3}(?:분반)?\\s*[)）].*$","").trim();
    }
    private JSONObject task(String name,String course,String link,String due,boolean completed)throws JSONException,IOException{
        String label=course(course);
        return new JSONObject().put("title",name).put("courseName",label).put("displayTitle",label.isEmpty()?name:label+" - "+name)
            .put("link",safe(link)).put("dueDate",due==null?JSONObject.NULL:due).put("isCompleted",completed);
    }
    static String date(String text,int year){
        Matcher m=Pattern.compile("(?:(\\d{4})\\s*[-./년]\\s*)?(\\d{1,2})\\s*[-./월]\\s*(\\d{1,2})(?:일)?(?:\\s*\\([^)]*\\))?\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?").matcher(text);
        if(!m.find())return null;
        try{return LocalDate.of(m.group(1)==null?year:Integer.parseInt(m.group(1)),Integer.parseInt(m.group(2)),Integer.parseInt(m.group(3)))
            .atStartOfDay().plusHours(Integer.parseInt(m.group(4))).plusMinutes(Integer.parseInt(m.group(5))).plusSeconds(m.group(6)==null?0:Integer.parseInt(m.group(6))).atOffset(ZoneOffset.ofHours(9)).toString();}
        catch(DateTimeException ex){return null;}
    }
    static String moodleDue(String value){
        Matcher m=Pattern.compile("(\\d{1,2})\\s+(\\d{1,2})월\\s+(\\d{4}),\\s*(\\d{1,2}):(\\d{2})\\s*(AM|PM)",Pattern.CASE_INSENSITIVE).matcher(value);
        if(!m.find())return date(value,LocalDate.now(SEOUL).getYear());
        return LocalDateTime.of(Integer.parseInt(m.group(3)),Integer.parseInt(m.group(2)),Integer.parseInt(m.group(1)),
            Integer.parseInt(m.group(4))%12+("PM".equalsIgnoreCase(m.group(6))?12:0),Integer.parseInt(m.group(5))).atOffset(ZoneOffset.ofHours(9)).toString();
    }
    private static List<String> headers(Element table){return table.select("thead th").eachText();}
    private static String cell(Element row,int index){return index<0||index>=row.childrenSize()?"":row.child(index).text();}
    private Document detail(String link)throws IOException{
        Document doc=get(link);
        if(doc.selectFirst("form:has(input[type=password])")!=null)throw new LoginFailure("로그인 세션이 만료되었습니다.");
        return doc;
    }
    private static final ExecutorService detailWorkers=Executors.newFixedThreadPool(3,r->{
        Thread t=new Thread(r,"calendar-detail");t.setDaemon(true);return t;
    });
    static List<JSONObject> loadDetails(List<Callable<JSONObject>> jobs)throws Exception{
        List<JSONObject> results=new ArrayList<>(jobs.size());
        Deque<Future<JSONObject>> pending=new ArrayDeque<>();
        Iterator<Callable<JSONObject>> remaining=jobs.iterator();
        try{
            while(remaining.hasNext() || !pending.isEmpty()){
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                while(pending.size()<3 && remaining.hasNext())pending.addLast(detailWorkers.submit(remaining.next()));
                results.add(pending.getFirst().get());
                pending.removeFirst();
            }
        }catch(ExecutionException failure){
            Throwable cause=failure.getCause();
            if(cause instanceof Exception)throw (Exception)cause;
            throw new IllegalStateException(cause);
        }finally{for(Future<?> job:pending)job.cancel(true);}
        return results;
    }
    private JSONArray nespa(Document doc,Map<String,JSONObject> old)throws Exception{
        Element table=doc.select("table").stream().filter(t->headers(t).contains("제출마감")).findFirst().orElse(null);
        if(table==null)throw new IOException("과제 제출 현황 표를 읽지 못했습니다.");
        List<String> cols=headers(table);
        List<Callable<JSONObject>> jobs=new ArrayList<>();
        for(Element row:table.select("tbody tr")){
            Element a=row.selectFirst("a[href*=submission_detail]");if(a==null)continue;
            String link=a.absUrl("href"),score=cell(row,cols.indexOf("채점점수"));
            String name=cell(row,cols.indexOf("#"))+"."+cell(row,cols.indexOf("과제명"));
            String deadline=date(cell(row,cols.indexOf("제출마감")),2026);
            jobs.add(()->{
                JSONObject prior=old.get(link);
                boolean done=prior!=null && prior.optBoolean("isCompleted");
                if(score.matches("\\d+(?:\\.\\d+)?(?:\\s*(?:점|%|/\\s*\\d+))?"))done=true;
                else if(score.equals("미제출"))done=false;
                else{
                    Document history=detail(link);
                    for(Element h:history.select("table")){
                        List<String> labels=headers(h);
                        for(int j=0;j<labels.size();j++)if(labels.get(j).matches("제출\\s*(시간|일시|일자|일|시각)|(?i:submission (date|time)|submitted at)")){
                            final int col=j;
                            Elements rows=h.select("tbody tr");
                            if(rows.isEmpty())done=false;
                            if(rows.stream().anyMatch(r->cell(r,col).matches(".*\\d{1,4}[-./]\\d{1,2}.*")))done=true;
                        }
                    }
                    if(history.text().matches(".*제출\\s*(내역|기록)이?\\s*없습니다.*"))done=false;
                }
                JSONObject task=task(name,"자료구조",link,deadline,done);
                if(prior!=null && prior.has("calendarKey"))task.put("calendarKey",prior.getString("calendarKey"));
                return task;
            });
        }
        return new JSONArray(loadDetails(jobs));
    }
    private JSONArray moodle(Document doc,Map<String,JSONObject> old)throws Exception{
        List<Callable<JSONObject>> jobs=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        String course=doc.title().replaceFirst("^(강좌|Course)\\s*:\\s*","").split("\\|")[0].trim();
        for(Element a:doc.select("a[href]")){
            String link=a.absUrl("href");
            if(!link.matches("https://practice\\.leafmill\\.com/mod/(assign|vpl)/view\\.php\\?id=\\d+") || a.text().isEmpty() || !seen.add(link))continue;
            String title=a.text();
            jobs.add(()->{
                Document detail=detail(link);
                String due=null;
                for(Element label:detail.select("strong,b,th"))if(label.text().matches("(?i)(due date|제출 기한|마감일)\\s*:?")){
                    due=moodleDue(label.parent().text());if(due!=null)break;
                }
                boolean done=old.containsKey(link)&&old.get(link).optBoolean("isCompleted");
                if(detail.selectFirst(".submissionstatussubmitted")!=null)done=true;
                if(detail.selectFirst(".submissionstatusdraft,.submissionstatusnew,.submissionstatusnosubmission")!=null)done=false;
                if(detail.selectFirst("a[href*=submissionview.php]")!=null){
                    String query=URI.create(link).getQuery();
                    Document submission=detail("/mod/vpl/forms/submissionview.php?"+query);
                    if(submission.selectFirst("a[href*=downloadsubmission.php][href*=submissionid]")!=null)done=true;
                    else if(submission.select(".alert,.notifyproblem,#notice").text().matches("(?is).*(no submission|아직 제출하지|제출물이 없습니다).*"))done=false;
                }
                return task(title,course,link,due,done);
            });
        }
        if(jobs.isEmpty())throw new IOException("Moodle 강좌의 과제 목록 확인 필요");
        return new JSONArray(loadDetails(jobs));
    }
    private JSONArray plato(Document home,YearMonth month,Map<String,JSONObject> old,SyncPages pages)throws Exception{
        long timestamp=month.atDay(1).atTime(12,0).atZone(SEOUL).toEpochSecond();
        Document calendar=detail("/calendar/view.php?view=month&time="+timestamp);
        Element grid=calendar.selectFirst("table.calendarmonth,table.calendartable,[data-region=month-view] table");
        if(grid==null){
            Element day=calendar.selectFirst("td.day");
            if(day!=null)grid=day.closest("table");
        }
        if(grid==null)throw new IOException("PLATO 월간 일정표 확인 필요");
        Map<String,JSONObject> tasks=new LinkedHashMap<>();
        for(JSONObject record:old.values()){
            if(!record.optString("dueDate").startsWith(month.toString()))tasks.put(record.optString("link"),record);
        }
        Map<String,String> courseNames=new HashMap<>();
        for(Element c:home.select("a[href*=/course/view.php]")){
            Element name=c.selectFirst("h5,.coursename,.course-name");
            courseNames.putIfAbsent(c.absUrl("href"),name==null?c.text():name.text());
        }
        List<Callable<JSONObject>> jobs=new ArrayList<>();
        for(Element event:grid.select("li[data-region=event-item]")){
            Element td=event.closest("td"),a=event.selectFirst("a[href*=/mod/]");
            if(td==null||a==null||td.hasClass("othermonth")||td.hasClass("noday"))continue;
            String link=a.absUrl("href");if(!link.startsWith(ROOT[0]+"/mod/"))continue;
            Element day=td.selectFirst(".day-number");
            String n=day!=null?day.text():td.attr("data-day");
            if(!n.matches("\\d{1,2}"))continue;
            String title=(a.hasAttr("title")?a.attr("title"):a.text()).replaceFirst("\\s*기한$","").trim();
            Element fallbackCourse=event.selectFirst("a[href*=/course/view.php]");
            jobs.add(()->{
                Document page=detail(link);
                Element dueEl=page.selectFirst(".timeclose");
                if(dueEl==null)for(Element row:page.select("li.cml-item"))if(row.select(".cml-label").text().contains("종료"))dueEl=row.selectFirst(".cml-text");
                String due=dueEl==null?null:date(dueEl.text(),month.getYear());
                if(due==null)due=month.atDay(Integer.parseInt(n)).toString();
                Elements crumbs=page.select(".breadcrumb a[href*=/course/view.php],#page-navbar a[href*=/course/view.php]");
                Element courseLink=crumbs.last();if(courseLink==null)courseLink=fallbackCourse;
                String courseName=courseLink==null?"PLATO":courseLink.text();
                if(courseLink!=null){
                    String href=courseLink.absUrl("href");
                    courseName=courseNames.getOrDefault(href,courseName);
                }
                boolean done=page.selectFirst(".submissionstatussubmitted")!=null ||
                    page.select("#csms-mod-completion .text").text().equals("완료");
                return task(title,courseName,link,due,done);
            });
        }
        for(JSONObject item:loadDetails(jobs))tasks.put(item.getString("link"),item);
        // Some course activities appear in the personal activity report only.
        Map<String,String> courses=new LinkedHashMap<>();
        for(Element a:home.select("a[href*=/course/view.php?id=]")){
            Matcher id=Pattern.compile("[?&]id=(\\d+)").matcher(a.absUrl("href"));
            Element heading=a.selectFirst("h5,.coursename,.course-name");
            if(id.find())courses.put(id.group(1),heading==null?a.text():heading.text());
        }
        for(Map.Entry<String,String> c:courses.entrySet()){
            Document report=pages.reports.get(c.getKey());
            if(report==null){
                try{report=detail("/report/ublogs/student/activity.php?id="+c.getKey());}
                catch(LoginFailure expired){throw expired;}
                catch(IOException e){if(Thread.currentThread().isInterrupted())throw e;continue;}
                pages.reports.put(c.getKey(),report);
            }
            for(Element row:report.select("tr")){
                Element a=row.selectFirst("td a[href*=/mod/]");
                if(a==null)continue;
                String link=a.absUrl("href");
                if(!link.startsWith(ROOT[0]+"/mod/"))continue;
                JSONObject t=tasks.get(link);
                Element status=row.selectFirst(".td-status");
                String state=status==null?"":status.text();
                if(t==null){
                    Matcher range=Pattern.compile("(\\d{1,2})[./월]\\s*(\\d{1,2})일?\\s*~\\s*(\\d{1,2})[./월]\\s*(\\d{1,2})").matcher(row.text());
                    if(!range.find()||Integer.parseInt(range.group(3))!=month.getMonthValue())continue;
                    Document page=detail(link);
                    Element close=page.selectFirst(".timeclose");
                    String time=close==null?null:date(close.text(),month.getYear());
                    if(time==null)time=month.atDay(Integer.parseInt(range.group(4))).toString();
                    t=task(a.text(),c.getValue(),link,time,page.selectFirst(".submissionstatussubmitted")!=null);
                    tasks.put(link,t);
                }
                String label=course(c.getValue());
                if(!label.isEmpty())t.put("courseName",label).put("displayTitle",label+" - "+t.optString("title"));
                if(state.matches(".*(?:제출 완료|학습 완료|응시 완료|출석인정).*|완료|출석|100\\s*%"))t.put("isCompleted",true);
            }
        }
        return new JSONArray(tasks.values());
    }
}
