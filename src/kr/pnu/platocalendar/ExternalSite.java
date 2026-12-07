package kr.pnu.platocalendar;

import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.*;
import org.jsoup.select.Elements;
import org.json.*;
import java.io.IOException;
import java.net.URI;
import java.time.*;
import java.util.*;

final class ExternalSite {
    final URI list;
    private final Connection session=Jsoup.newSession().timeout(15000).maxBodySize(4*1024*1024).followRedirects(false);
    ExternalSite(String url){
        list=URI.create(url);
        if(!"https".equalsIgnoreCase(list.getScheme())||list.getHost()==null||list.getUserInfo()!=null||list.getFragment()!=null)
            throw new IllegalArgumentException("HTTPS 과제 목록 주소를 입력해 주세요.");
    }
    boolean nespaList(){
        return list.getRawAuthority().equalsIgnoreCase("emerald.pusan.ac.kr")
            && list.getPath().replaceFirst("/$","").equals("/ds2026/submission_list");
    }
    String local(String url)throws IOException{
        URI target=list.resolve(url);
        if(!"https".equalsIgnoreCase(target.getScheme())||!list.getRawAuthority().equalsIgnoreCase(target.getRawAuthority())||target.getUserInfo()!=null)
            throw new IOException("다른 도메인의 로그인 또는 과제 페이지는 지원하지 않습니다.");
        return target.toString();
    }
    Document fetch(String url,Map<String,String> fields)throws IOException{
        return fetch(url,fields,null);
    }
    private Document fetch(String url,Map<String,String> fields,String referrer)throws IOException{
        for(int i=0;i<8;i++){
            if(Thread.currentThread().isInterrupted())throw new IOException("동기화 중단");
            Connection req=session.newRequest().url(local(url));
            if(fields!=null){
                req.method(Connection.Method.POST).data(fields);
                if(referrer!=null)req.referrer(local(referrer));
            }
            Connection.Response res=req.execute();
            if(res.statusCode()/100!=3)return res.parse();
            String next=res.header("Location");
            if(next==null || (fields!=null && res.statusCode()>=307))throw new IOException("로그인 이동을 확인해 주세요.");
            url=URI.create(url).resolve(next).toString();fields=null;
        }
        throw new IOException("로그인이 반복됩니다.");
    }
    private Element passwordForm(Document d){return d.selectFirst("form:has(input[type=password][name])");}
    JSONArray read(String id,String password)throws Exception{
        if(nespaList())return new CourseSync(1).run(new JSONObject().put("id",id).put("pw",password),
            YearMonth.now(CourseSync.SEOUL),new JSONArray(),()->{});
        return parse(login(id,password));
    }
    Document login(String id,String password)throws Exception{
        Document page=fetch(list.toString(),null);
        Element form=passwordForm(page);
        if(form==null){
            Element login=page.selectFirst("a[href*=/login/],a[href$=/login]");
            if(login!=null && page.selectFirst("a[href*=logout]")==null)form=passwordForm(fetch(local(login.absUrl("href")),null));
        }
        if(form==null)throw new IOException("목록에서 로그인 양식을 찾지 못했습니다.");
        {
            Element user=form.selectFirst("input[autocomplete=username],input[name=username],input[name=user_id],input[type=email][name],input[type=text][name],input:not([type])[name]");
            if(user==null || !user.hasAttr("name") || !"post".equalsIgnoreCase(form.attr("method")))throw new IOException("지원하지 않는 로그인 양식입니다.");
            Map<String,String> data=new LinkedHashMap<>();
            for(Element input:form.select("input[type=hidden][name]"))data.put(input.attr("name"),input.val());
            data.put(user.attr("name"),id);data.put(form.selectFirst("input[type=password]").attr("name"),password);
            String action=form.attr("action").isEmpty()?form.ownerDocument().location():form.absUrl("action");
            Document response=fetch(local(action),data,form.ownerDocument().location());
            if(passwordForm(response)!=null)throw new IOException("아이디 또는 비밀번호를 확인해 주세요.");
            page=fetch(list.toString(),null);
        }
        if(passwordForm(page)!=null || page.selectFirst("body.notloggedin")!=null)throw new IOException("계정 또는 추가 인증을 확인해 주세요.");
        if(nespaList() && page.selectFirst("a[href*=logout], form[action*=logout]")==null)
            throw new IOException("NESPA 로그인 상태를 확인할 수 없습니다. 계정을 확인해 주세요.");
        return page;
    }
    static String due(String value){
        String s=value.trim();
        try{return OffsetDateTime.parse(s).toString();}catch(DateTimeException ignored){}
        try{return LocalDateTime.parse(s).atZone(CourseSync.SEOUL).toOffsetDateTime().toString();}catch(DateTimeException ignored){}
        String time=CourseSync.moodleDue(s);
        if(time!=null)return time;
        try{return LocalDate.parse(s).toString();}catch(DateTimeException ignored){return null;}
    }
    private JSONObject task(String link,String title,String course,String deadline,boolean done)throws Exception{
        if(deadline==null)throw new IOException("마감 날짜 형식을 읽을 수 없습니다.");
        return new JSONObject().put("link",local(link)).put("title",title).put("displayTitle",course+" - "+title)
            .put("courseName",course).put("dueDate",deadline).put("isCompleted",done);
    }
    JSONArray collect(String id,String pw,JSONObject rule)throws Exception{
        if(rule==null || rule.length()==0)return read(id,pw);
        if(!rule.has("table"))return applyRule(login(id,pw),rule);
        Document page=login(id,pw);
        JSONArray rows=tableRows(page,rule);
        if(nespaList()){
            // The NESPA adapter also checks submission history for ungraded assignments.
            JSONArray verified=read(id,pw);
            Map<String,JSONObject> byLink=new HashMap<>();
            for(int i=0;i<verified.length();i++)byLink.put(verified.getJSONObject(i).getString("link"),verified.getJSONObject(i));
            for(int i=0;i<rows.length();i++){
                JSONObject row=rows.getJSONObject(i),original=byLink.get(row.getString("link"));
                if(original!=null)row.put("isCompleted",original.optBoolean("isCompleted"))
                    .put("courseName",original.optString("courseName"))
                    .put("displayTitle",original.optString("courseName")+" - "+row.getString("title"));
            }
        }
        return rows;
    }
    JSONArray tableRows(Document page,JSONObject rule)throws Exception{
        Element table=page.selectFirst(rule.getString("table"));
        if(table==null)throw new IOException("선택한 과제 표를 찾지 못했습니다.");
        JSONArray rows=new JSONArray();
        int title=rule.getInt("titleCol"),date=rule.getInt("dateCol"),link=rule.getInt("linkCol");
        for(Element tr:table.select("tr:has(td)")){
            if(tr.closest("table")!=table)continue;
            Elements cells=tr.children();
            if(cells.size()<=Math.max(title,Math.max(date,link)))continue;
            Element a=cells.get(link).selectFirst("a[href]");if(a==null)continue;
            String name=cells.get(title).text(),time=PageRule.value(cells.get(date));
            if(name.isEmpty())throw new IOException("선택한 과제명이 비어 있습니다.");
            rows.put(task(a.absUrl("href"),name,nespaList()?"자료구조":list.getHost(),nespaList()?CourseSync.date(time,2026):due(time),
                tr.selectFirst(".submissionstatussubmitted")!=null));
        }
        if(rows.length()==0)throw new IOException("선택한 열에서 과제를 찾지 못했습니다.");
        return rows;
    }
    JSONArray applyRule(Document page,JSONObject rule)throws Exception{
        List<java.util.concurrent.Callable<JSONObject>> jobs=new ArrayList<>();
        String course=CourseSync.course(page.title().replaceFirst("^(강좌|Course)\\s*:\\s*","").split("\\|",-1)[0].trim());
        for(Element link:PageRule.matches(page,this,rule)){
            String url=local(link.absUrl("href")),title=link.text();
            jobs.add(()->{
                Document detail=fetch(url,null);
                if(passwordForm(detail)!=null)throw new IOException("로그인 세션이 만료되었습니다.");
                return task(url,title,course.isEmpty()?list.getHost():course,PageRule.readDate(detail,rule),
                    detail.selectFirst(".submissionstatussubmitted")!=null);
            });
        }
        if(jobs.isEmpty())throw new IOException("저장한 규칙과 일치하는 과제 링크가 없습니다.");
        return new JSONArray(CourseSync.loadDetails(jobs));
    }
    JSONArray parse(Document page)throws Exception{
        Map<String,JSONObject> tasks=new LinkedHashMap<>();
        String course=CourseSync.course(page.title().replaceFirst("^(강좌|Course)\\s*:\\s*","").split("\\|",-1)[0].trim());
        if(course.isEmpty())course=list.getHost();
        for(Element table:page.select("table")){
            Element head=table.selectFirst("tr:has(th)");if(head==null)continue;
            List<String> cols=head.children().eachText();
            int title=-1,deadline=-1,status=-1;
            for(int i=0;i<cols.size();i++){
                String col=cols.get(i).replaceAll("\\s","").toLowerCase(Locale.ROOT);
                if(col.matches("과제명|과제이름|과제|제목|assignment(name)?|title"))title=i;
                if(col.matches("마감(일시|일|기한)?|제출(마감(일시|일)?|기한)|deadline|duedate"))deadline=i;
                if(col.matches("제출(상태|현황|여부)|status|submissionstatus"))status=i;
            }
            if(title<0||deadline<0)continue;
            for(Element row:table.select("tr:has(td)")){
                Elements cells=row.children();if(cells.size()<=Math.max(title,deadline))continue;
                Element name=cells.get(title),anchor=name.selectFirst("a[href]");
                if(anchor==null)throw new IOException("과제명에 상세 링크가 필요합니다.");
                String link=local(anchor.absUrl("href"));
                boolean done=status>=0 && cells.size()>status && cells.get(status).text().matches("(?i)제출\\s*완료|제출됨|완료|submitted( for grading)?");
                tasks.put(link,task(link,name.text(),course,due(cells.get(deadline).text()),done));
            }
            return new JSONArray(tasks.values());
        }
        for(Element a:page.select("a[href*=/mod/assign/view.php],a[href*=/mod/vpl/view.php]")){
            String link=local(a.absUrl("href"));if(a.text().isEmpty()||tasks.containsKey(link))continue;
            Document detail=fetch(link,null);
            if(passwordForm(detail)!=null)throw new IOException("로그인 세션이 만료되었습니다.");
            String deadline=null;
            for(Element label:detail.select("strong,b,th,td.c0"))if(label.text().matches("(?i)(due date|제출 기한|마감일)\\s*:?")){
                deadline=due(label.parent().text());if(deadline!=null)break;
            }
            if(deadline==null)throw new IOException("이 과제 상세 페이지의 마감 형식을 지원하지 않습니다.");
            tasks.put(link,task(link,a.text(),course,deadline,detail.selectFirst(".submissionstatussubmitted")!=null));
        }
        if(tasks.isEmpty())throw new IOException("지원하는 과제 목록을 찾지 못했습니다.");
        return new JSONArray(tasks.values());
    }
}
