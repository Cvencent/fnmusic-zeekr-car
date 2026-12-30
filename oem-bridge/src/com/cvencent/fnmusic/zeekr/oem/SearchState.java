package com.cvencent.fnmusic.zeekr.oem;

import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** UI state only. The editor action acknowledges input, not completion of the search. */
final class SearchState {
  enum Status {
    IDLE("输入关键词，搜索你的飞牛曲库"), LOADING("正在搜索…"), RESULTS(""),
    EMPTY("暂无匹配结果，试试其他关键词"), FAILED("搜索失败，请重试"),
    DELAYED("尚未收到搜索结果，请重试");
    final String message;
    Status(String message){this.message=message;}
  }
  // Flutter labels contain the total on a second line. Visible songs are only a viewport.
  private static final Pattern TAB=Pattern.compile("(单曲|歌曲|专辑|歌手|歌单|综合)\\s*[（(]?([0-9][0-9,]*\\+?)?[）)]?");
  static String category(String label){
    Matcher m=TAB.matcher(label);
    return m.matches()?("歌曲".equals(m.group(1))?"单曲":m.group(1)):"";
  }
  static String caption(String label){
    Matcher m=TAB.matcher(label);
    return m.matches() && m.group(2)!=null?category(label)+" "+m.group(2):category(label);
  }
  static final class Frame {
    final LinkedHashSet<String> rows=new LinkedHashSet<>();
    final LinkedHashMap<String,String> tabs=new LinkedHashMap<>();
    String selected="";
    void tab(String label,boolean active){
      String name=category(label);
      if(name.isEmpty())return;
      tabs.put(name,caption(label));if(active)selected=name;
    }
    String empty="",failure="";
    boolean loading;
    void label(int id,String label){
      switch(label){
        case "搜索中":case "搜索中…":case "搜索中...":case "加载中":case "加载中…":case "加载中...":loading=true;break;
        case "没有找到相关结果":case "暂无匹配结果":case "暂无搜索结果":case "暂无歌曲":case "暂无专辑":case "暂无歌手":case "暂无歌单":empty=id+label;break;
        case "搜索失败":case "加载失败":case "网络错误":case "网络异常，请检查网络后重试":case "点击重试":case "连不上服务器，请稍后重试":case "搜索索引正在重建中，请稍后重试":failure=id+label;break;
      }
    }
  }
  Status status=Status.IDLE;
  String term="",category="";
  final LinkedHashMap<String,String> tabs=new LinkedHashMap<>();
  private String queued="";
  private boolean switching;
  private Frame previous;
  private long started;
  private int generation;
  int begin(String query,Frame old,long now){
    tabs.clear();queued="";switching=false;
    term=query;category="";previous=old;started=now;status=Status.LOADING;return ++generation;
  }
  void beforeInput(Frame old){previous=old;}
  int request(){return generation;}
  void queue(String name){queued=name.equals(category)?"":name;}
  String target(){return queued.isEmpty()?category:queued;}
  String ready(Frame frame,long now){
    if(queued.isEmpty() || !frame.tabs.containsKey(queued) || (switching && now-started<850))return "";
    return queued;
  }
  void select(String name,Frame old,long now){
    generation++;queued="";switching=true;previous=old;started=now;status=Status.LOADING;category=name;
  }
  void clear(){generation++;tabs.clear();switching=false;queued=term=category="";previous=null;status=Status.IDLE;}
  private void accept(Frame frame,Status result){
    switching=false;previous=null;status=result;
    if(!frame.tabs.isEmpty()){tabs.clear();tabs.putAll(frame.tabs);}
    if(!frame.selected.isEmpty())category=frame.selected;
    else if(category.isEmpty() && !tabs.isEmpty())category=tabs.containsKey("单曲")?"单曲":tabs.keySet().iterator().next();
  }
  boolean current(int request){return generation==request;}
  void failed(int request){if(current(request) && status!=Status.RESULTS)status=Status.FAILED;}
  void observe(boolean editorMatches,Frame frame,long now){
    if(term.isEmpty())return;
    if(editorMatches && (!switching || frame.selected.isEmpty() || category.equals(frame.selected))){
      // A different query may inherit the preceding list (including a clipped subset)
      // or the same empty message until Flutter replaces that subtree.
      // During tab animation the old rows can reappear after one blank frame.
      if(frame.rows.isEmpty() && frame.empty.isEmpty() && frame.failure.isEmpty()
          && (!switching || previous==null || previous.rows.isEmpty()))previous=null;
      if(!frame.failure.isEmpty() && (previous==null || !frame.failure.equals(previous.failure))){accept(frame,Status.FAILED);return;}
      if(!frame.loading){
        String active=!frame.selected.isEmpty()?frame.selected:category;
        if(active.isEmpty() && !frame.tabs.isEmpty())active=frame.tabs.containsKey("单曲")?"单曲":frame.tabs.keySet().iterator().next();
        boolean zero=(active+" 0").equals(frame.tabs.get(active));
        if(!zero && !frame.rows.isEmpty() && (previous==null || !previous.rows.containsAll(frame.rows))){
          accept(frame,Status.RESULTS);return;
        }
        if(frame.rows.isEmpty() && ((zero && (previous==null || switching || !frame.tabs.equals(previous.tabs))) ||
            (!frame.empty.isEmpty() && (previous==null || !frame.empty.equals(previous.empty) || switching && category.equals(frame.selected))))){
          accept(frame,Status.EMPTY);return;
        }
      }
    }
    // Keep accepting a late result. A timeout is never evidence of an empty library.
    if(status==Status.FAILED)return;
    if(status==Status.RESULTS || status==Status.EMPTY)started=now;
    status=now-started>=30000?Status.DELAYED:Status.LOADING;
  }
}
