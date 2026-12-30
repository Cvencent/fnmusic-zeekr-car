package com.cvencent.fnmusic.zeekr.oem;

import static com.cvencent.fnmusic.zeekr.oem.SearchState.Status.*;
import com.cvencent.fnmusic.zeekr.oem.SearchState.Frame;

/** Standalone JVM regression using labels from FN Music 1.1.3 Flutter snapshots. */
public final class SearchStateChecks {
  static int checks;
  static void check(boolean valid){if(!valid)throw new AssertionError("search check "+(checks+1));checks++;}
  static Frame rows(String row){
    Frame f=new Frame();for(String s:new String[]{"单曲\n16","专辑\n4","歌手\n4","歌单\n4"})f.tab(s,false);
    if(!row.isEmpty())f.rows.add(row);return f;
  }
  public static void main(String[] args){
    SearchState s=new SearchState();Frame wait=new Frame(),none=new Frame(),error=new Frame();
    wait.label(64,"加载中...");none.label(64,"没有找到相关结果");error.label(64,"连不上服务器，请稍后重试");
    Frame songs=rows("84/暮色公路\n旅人");songs.rows.add("88/海岸线\n北岸乐队");
    check(s.status==IDLE);int first=s.begin("Drive",null,0);
    s.observe(false,none,125);check(s.status==LOADING);
    s.observe(true,new Frame(),669);check(s.status==LOADING);
    s.observe(true,wait,6408);check(s.status==LOADING);
    s.observe(true,wait,40000);check(s.status==DELAYED);
    s.observe(true,songs,43000);check(s.status==RESULTS && s.category.equals("单曲"));
    check(songs.tabs.get("单曲").equals("单曲 16") && songs.rows.size()==2);
    String[] names={"专辑","歌手","歌单","单曲"};
    String[] labels={"148/沿海日记\n旅人","162/旅人\n歌曲 4 · 专辑 1","225/沿海自驾\n16 首","184/暮色公路\n旅人"};
    Frame previous=songs;
    for(int i=0;i<names.length;i++){
      s.select(names[i],previous,44000);s.observe(true,previous,44100);check(s.status==LOADING);
      s.observe(true,rows(""),44200);check(s.status==LOADING);
      s.observe(true,previous,44300);check(s.status==LOADING && names[i].equals(s.category));
      previous=rows(labels[i]);s.observe(true,previous,44600);check(s.status==RESULTS && names[i].equals(s.category));
    }
    int repeat=s.begin("Drive",songs,45000);s.failed(first);check(s.status==LOADING);
    s.observe(true,rows("84/暮色公路\n旅人"),45001);check(s.status==LOADING);
    s.beforeInput(new Frame());s.observe(true,songs,48000);check(s.status==RESULTS);
    s.begin("NoMatch229",songs,49000);s.observe(false,songs,49100);check(s.status==LOADING);
    s.observe(true,wait,49500);s.observe(true,none,52900);check(s.status==EMPTY);
    s.begin("Fail229",none,53000);s.observe(true,none,53010);check(s.status==LOADING);
    s.observe(true,wait,53300);s.observe(true,error,57000);check(s.status==FAILED);
    s.clear();s.failed(repeat);s.observe(true,songs,58000);check(s.status==IDLE && s.category.isEmpty());
    int failed=s.begin("Drive",null,59000);s.failed(failed);check(s.status==FAILED);
    s.clear();check(!s.current(failed));
    Frame zero=rows("");zero.tab("单曲\n0",false);
    int emptyQuery=s.begin("专辑名",null,60000);s.observe(true,zero,60100);
    check(s.status==EMPTY && s.category.equals("单曲") && s.tabs.size()==4);
    s.queue("专辑");check(s.ready(zero,60110).equals("专辑"));
    s.select("专辑",zero,60110);check(!s.current(emptyQuery));
    s.queue("歌手");s.queue("歌单");check(s.target().equals("歌单") && s.ready(zero,60120).isEmpty());
    s.observe(true,wait,60140);check(s.tabs.size()==4 && s.status==LOADING);
    Frame stale=rows("old");stale.tab("单曲\n16",true);s.observe(true,stale,60180);
    check(s.status==LOADING && s.target().equals("歌单"));
    Frame albums=rows(labels[0]);s.observe(true,albums,60200);
    check(s.status==RESULTS && s.category.equals("专辑") && s.ready(albums,60200).equals("歌单"));
    s.select("歌单",albums,60210);s.observe(true,none,60300);
    check(s.status==EMPTY && s.category.equals("歌单") && s.tabs.containsKey("单曲"));
    s.queue("单曲");check(s.ready(none,60310).isEmpty() && s.ready(albums,60320).equals("单曲"));
    int pending=s.request();s.begin("新词",albums,60400);
    check(!s.current(pending) && s.tabs.isEmpty() && s.target().isEmpty());
    Frame only=rows("");only.label(64,"暂无歌曲");s.observe(true,only,60500);
    check(s.status==EMPTY && s.tabs.size()==4 && s.category.equals("单曲"));
    System.out.println("SearchStateChecks OK "+checks);
  }
}
