package kr.pnu.platocalendar;

import android.app.*;
import android.os.*;
import android.view.WindowManager;
import android.webkit.*;
import android.widget.*;
import org.jsoup.nodes.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

final class RulePicker {
    interface Save {void accept(JSONObject rule);}
    private final Activity activity;
    private final ExternalSite site;
    private final ExecutorService queue=Executors.newSingleThreadExecutor();
    private final AlertDialog dialog;
    private final WebView browser;
    private final TextView prompt;
    private final List<Element> choices=new ArrayList<>();
    private final Save save;
    private JSONObject rule;
    private Document listing;
    private int matchCount;
    private boolean tableMode;
    private Element sampleRow;
    private int columnStep;
    private final String[] columnKeys={"titleCol","dateCol","linkCol"};
    private final String[] columnHints={"과제명","마감일","상세 링크"};
    private static final Set<String> TAGS=new HashSet<>(Arrays.asList("h1","h2","h3","h4","p","div","span","ul","ol","li","table","thead","tbody","tr","td","th","strong","b","time","section","br"));
    RulePicker(Activity activity,ExternalSite site,Save save){
        this.activity=activity;this.site=site;this.save=save;
        LinearLayout layout=new LinearLayout(activity);layout.setOrientation(LinearLayout.VERTICAL);
        prompt=new TextView(activity);prompt.setTextSize(16);prompt.setTextColor(0xff172635);
        prompt.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        int inset=Math.round(16*activity.getResources().getDisplayMetrics().density);
        prompt.setPadding(inset,inset,inset,inset);prompt.setBackgroundColor(0xfff8f8f8);layout.addView(prompt);
        browser=new WebView(activity);browser.getSettings().setAllowFileAccess(false);browser.getSettings().setAllowContentAccess(false);
        browser.getSettings().setBlockNetworkLoads(true);
        layout.addView(browser,new LinearLayout.LayoutParams(-1,0,1));
        dialog=new AlertDialog.Builder(activity).setView(layout).setNegativeButton("취소",null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d->{queue.shutdownNow();browser.destroy();});
        browser.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){
                if(request.isForMainFrame() && "pick".equals(request.getUrl().getScheme())){
                    try{choose(Integer.parseInt(request.getUrl().getLastPathSegment()));}catch(Exception e){error("항목 선택",e);}
                }
                return true;
            }
        });
    }
    void start(String id,String pw){
        dialog.show();dialog.getWindow().setLayout(-1,-1);prompt.setText("과제 목록을 불러오는 중…");
        queue.execute(()->{
            try{Document page=site.login(id,pw);activity.runOnUiThread(()->{
                if(!dialog.isShowing())return;
                if(page.selectFirst("table tr:has(td)")!=null){
                    listing=page;
                    new AlertDialog.Builder(activity).setTitle("정보를 어디에서 읽을까요?")
                        .setItems(new String[]{"목록 표에서 과제명·마감일 선택","과제 링크와 상세 페이지 마감일 선택"},(d,w)->{
                            tableMode=w==0;display(page,false);
                        }).setOnCancelListener(d->dialog.dismiss()).show();return;
                }
                listing=page;display(page,false);
            });}catch(Exception e){activity.runOnUiThread(()->error("로그인 및 목록 조회",e));}
        });
    }
    private void error(String stage,Exception error){
        if(!dialog.isShowing())return;
        String reason="사이트 응답 또는 페이지 형식을 확인해 주세요.";
        if(error instanceof org.jsoup.HttpStatusException)reason="서버 응답 HTTP "+((org.jsoup.HttpStatusException)error).getStatusCode();
        else if(error instanceof java.net.SocketTimeoutException)reason="서버 응답 시간이 초과되었습니다.";
        else if(error instanceof java.io.IOException && error.getMessage()!=null && error.getMessage().matches(".*[가-힣].*"))reason=error.getMessage();
        prompt.setText(stage+" 실패 · "+reason);
    }
    private void display(Document doc,boolean detail){
        choices.clear();
        StringBuilder html=new StringBuilder("<meta name=viewport content='width=device-width,initial-scale=1'><style>body{font:16px/1.55 sans-serif;color:#172635;background:white;margin:0;padding:16px}a{display:inline-block;padding:8px;color:#2355a0;background:#ededed;border-radius:8px;text-decoration:underline}table{border-collapse:collapse}td,th{padding:6px;border-bottom:1px solid #e5e5e5}th{background:#f8f8f8}</style>");
        append(doc.body(),html,detail);
        prompt.setText(choices.isEmpty()?"선택할 항목을 찾지 못했습니다.":detail?"상세 페이지에서 마감 날짜를 누르세요.":"목록에서 과제 제목 링크 하나를 누르세요.");
        if(tableMode)prompt.setText("한 과제의 같은 행에서 "+columnHints[columnStep]+" 칸을 누르세요.");
        browser.loadDataWithBaseURL(null,html.toString(),"text/html","UTF-8",null);
    }
    private void append(Node node,StringBuilder out,boolean detail){
        if(node instanceof TextNode){out.append(android.text.TextUtils.htmlEncode(((TextNode)node).getWholeText()));return;}
        if(!(node instanceof Element))return;
        Element el=(Element)node;String tag=el.tagName();
        if(Arrays.asList("script","style","form","iframe","noscript","svg","input","button","textarea").contains(tag))return;
        boolean candidate=false;
        if(tableMode){
            boolean cell=(tag.equals("td")||tag.equals("th")) && el.parent()!=null && el.parent().tagName().equals("tr");
            candidate=cell && el.parent().selectFirst("td")!=null && (sampleRow==null || el.parent()==sampleRow)
                && (columnStep!=2 || el.selectFirst("a[href]")!=null);
        }else if(detail){
            boolean hasDate=ExternalSite.due(el.hasAttr("datetime")?el.attr("datetime"):el.ownText())!=null;
            candidate=hasDate && !el.text().isEmpty();
        }else if(tag.equals("a") && el.hasAttr("href") && !el.text().isEmpty()){
            try{site.local(el.absUrl("href"));candidate=true;}catch(Exception ignored){}
        }
        if(candidate){
            if(tableMode)out.append("<td>");
            out.append("<a href='pick://field/").append(choices.size()).append("'>")
                .append(android.text.TextUtils.htmlEncode(el.text())).append("</a> ");choices.add(el);if(tableMode)out.append("</td>");return;
        }
        if(TAGS.contains(tag))out.append("<").append(tag).append(">");
        for(Node child:el.childNodes())append(child,out,detail);
        if(TAGS.contains(tag))out.append("</").append(tag).append(">");
    }
    private void choose(int index)throws Exception{
        if(index<0||index>=choices.size())return;
        Element el=choices.get(index);
        if(tableMode){
            if(columnStep==0){sampleRow=el.parent();rule=new JSONObject().put("table",el.closest("table").cssSelector());}
            rule.put(columnKeys[columnStep],el.elementSiblingIndex());
            if(columnStep<2){columnStep++;display(listing,false);return;}
            site.tableRows(listing,rule);
            dialog.dismiss();save.accept(rule);return;
        }
        if(rule==null){
            rule=PageRule.links(el);matchCount=PageRule.matches(listing,site,rule).size();
            String address=site.local(el.absUrl("href"));choices.clear();prompt.setText("과제 상세 페이지를 불러오는 중…");
            queue.execute(()->{try{Document page=site.fetch(address,null);activity.runOnUiThread(()->{
                if(dialog.isShowing())display(page,true);
            });}catch(Exception e){activity.runOnUiThread(()->error("상세 페이지 조회",e));}});
        }else{
            PageRule.deadline(rule,el);
            String sample=PageRule.readDate(el.ownerDocument(),rule);
            new AlertDialog.Builder(activity).setTitle("수집 규칙 확인")
                .setMessage("일치하는 링크 "+matchCount+"개\n선택한 과제 마감 "+sample+"\n각 링크의 상세 페이지에서 마감을 확인합니다.")
                .setNegativeButton("다시 선택",null).setPositiveButton("적용",(d,w)->{dialog.dismiss();save.accept(rule);}).show();
        }
    }
}
