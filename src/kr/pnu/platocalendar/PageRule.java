package kr.pnu.platocalendar;

import org.jsoup.nodes.*;
import org.jsoup.select.Elements;
import org.json.*;
import java.net.URI;
import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;

/** Derive repeatable link and deadline rules from elements of the authenticated HTML. */
final class PageRule {
    private static String route(String href){
        URI uri=URI.create(href);
        return uri.getPath().replaceAll("/[0-9]+(?=/|$)","/{id}")+"?"+
            (uri.getQuery()==null?"":uri.getQuery().replaceAll("=[^&]*","="));
    }
    static JSONObject links(Element sample)throws Exception{
        String url=sample.absUrl("href");
        JSONObject rule=new JSONObject().put("route",route(url));
        // Restrict matching to the same list structure without the sample row's index.
        Element parent=sample.parent();
        String selector=parent==null?"a[href]":parent.tagName()+" > a[href]";
        for(String cls:sample.classNames())if(cls.matches("[A-Za-z_][A-Za-z0-9_-]*")){
            selector+="."+cls;break;
        }
        return rule.put("links",selector);
    }
    static List<Element> matches(Document doc,ExternalSite site,JSONObject rule)throws Exception{
        Map<String,Element> found=new LinkedHashMap<>();
        for(Element a:doc.select(rule.getString("links"))){
            String url=a.absUrl("href");
            if(a.text().isEmpty()||url.isEmpty())continue;
            try{site.local(url);if(route(url).equals(rule.getString("route")))found.putIfAbsent(url,a);}
            catch(IOException|IllegalArgumentException ignored){}
        }
        return new ArrayList<>(found.values());
    }
    static String value(Element el){
        return el.hasAttr("datetime")?el.attr("datetime"):el.text();
    }
    static void deadline(JSONObject rule,Element el)throws Exception{
        // Moodle and similar LMSs often put a stable label next to the date.
        Element prev=el.previousElementSibling();
        if(prev!=null && !prev.text().isEmpty() && prev.text().length()<=60)rule.put("label",prev.text());
        String selector=el.cssSelector();
        // Generated IDs may belong to this assignment only. Keep a structural fallback.
        ArrayDeque<String> steps=new ArrayDeque<>();
        for(Element n=el;n!=null && !n.tagName().equals("body") && !(n instanceof Document);n=n.parent()){
            steps.addFirst(n.tagName()+":nth-child("+(n.elementSiblingIndex()+1)+")");
        }
        rule.put("date",selector).put("path","body > "+String.join(" > ",steps));
    }
    static String readDate(Document doc,JSONObject rule)throws Exception{
        String label=rule.optString("label");
        if(!label.isEmpty())for(Element el:doc.getAllElements()){
            if(!el.ownText().isEmpty() && el.text().equals(label) && el.nextElementSibling()!=null){
                String due=ExternalSite.due(value(el.nextElementSibling()));if(due!=null)return due;
            }
        }
        for(String key:new String[]{"date","path"}){
            Element el=doc.selectFirst(rule.getString(key));
            if(el!=null){String due=ExternalSite.due(value(el));if(due!=null)return due;}
        }
        throw new IOException("다른 과제에서 선택한 마감일을 찾지 못했습니다. 규칙을 다시 선택해 주세요.");
    }
}
