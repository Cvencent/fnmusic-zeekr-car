package com.cvencent.fnmusic.zeekr.oem;

import android.accessibilityservice.AccessibilityService;
import android.os.SystemClock;
import android.support.v4.media.MediaMetadataCompat;
import static android.support.v4.media.MediaMetadataCompat.*;

/** Runs against DriveChecks' local MediaSession and MockCenter on a disposable AVD. */
final class CaptionChecks {
  private static final String FIRST="窗外的灯光", SECOND="远处的海岸", TIMED="潮水退去";

  private static void caption(DriveChecks t,String line,String lrc){
    MediaMetadataCompat metadata=frame(line,lrc);
    t.runOnMainSync(()->t.session.setMetadata(metadata));
  }
  private static MediaMetadataCompat frame(String line,String lrc){
    MediaMetadataCompat.Builder m=new MediaMetadataCompat.Builder()
        .putString(METADATA_KEY_MEDIA_ID,"b").putString(METADATA_KEY_TITLE,"海岸线")
        .putString(METADATA_KEY_DISPLAY_TITLE,"海岸线 - 北岸乐队")
        .putString(METADATA_KEY_ARTIST,line.isEmpty()?"北岸乐队":line)
        .putString(METADATA_KEY_DISPLAY_SUBTITLE,line).putString(METADATA_KEY_ALBUM,"沿海日记")
        // A distinct duration lets the test observe delivery of an empty callback.
        .putLong(METADATA_KEY_DURATION,line.isEmpty()?197999:198000);
    if(lrc!=null)m.putString("lyrics",lrc);
    return m.build();
  }

  private static void checkCache()throws Exception{
    String user=java.util.UUID.randomUUID().toString(),server=java.util.UUID.randomUUID().toString();
    String track=java.util.UUID.randomUUID().toString(),other=java.util.UUID.randomUUID().toString();
    String key=user+"_"+track,scope=server+"_"+user+"_api_cache";
    String unrelated=server+"_"+other+"_api_cache",ambiguous=other+"_"+user+"_api_cache";
    if(!scope.equals(HostLyricCache.select(track,key,new String[]{unrelated,scope}))
        || !HostLyricCache.select(track,key,new String[]{unrelated}).isEmpty()
        || !HostLyricCache.select(track,key,new String[]{scope,ambiguous}).isEmpty()
        || !HostLyricCache.select(track,track,new String[]{scope}).isEmpty())throw new AssertionError("account isolation");
    String text="[00:00.00]起点\n[00:42.00]终点";
    org.json.JSONObject row=new org.json.JSONObject().put("guid","main").put("trackGUID",track).put("offset",250).put("content",text);
    org.json.JSONObject alt=new org.json.JSONObject(row.toString()).put("guid","alt").put("content",text+"2");
    org.json.JSONObject data=new org.json.JSONObject().put("list",new org.json.JSONArray().put(alt).put(row)).put("preferred","main");
    org.json.JSONObject obj=new org.json.JSONObject().put("data",data).put("code",0);
    String chosen=HostLyricCache.parse(obj.toString(),track);
    if(!chosen.endsWith(text) || com.cvencent.fnmusic.zeekr.car.fnos.LrcParser.parse(chosen).get(1).timeMs!=42250
        || !HostLyricCache.parse(obj.toString(),other).isEmpty() || !HostLyricCache.parse(obj.toString()+"x",track).isEmpty())throw new AssertionError("preferred track, timing, JSON");
    data.remove("preferred");
    if(!HostLyricCache.parse(obj.toString(),track).isEmpty())throw new AssertionError("ambiguous lyric");
    data.put("preferred","main");row.put("content","[00:00.00]单句");
    if(!HostLyricCache.parse(obj.toString(),track).isEmpty())throw new AssertionError("single caption");
    row.put("content",text);obj.put("code",401);
    if(!HostLyricCache.parse(obj.toString(),track).isEmpty())throw new AssertionError("rejected response");
    obj.put("code",0);row.remove("trackGUID");alt.remove("trackGUID");
    String timed="[00:02.00]"+FIRST+"\n[00:06.00]"+SECOND+"\n[00:20.00]末行";
    row.put("guid",server).put("isLRC",true).put("content",timed).put("offset",0);
    alt.put("guid",other).put("content",timed+"备选").put("isLRC",true);
    data.put("preferred",server);
    java.util.TreeMap<Long,String> cues=new java.util.TreeMap<>();
    cues.put(2340L,FIRST);
    HostLyricCache.Match one=new HostLyricCache.Match("海岸线","北岸乐队","天际线",180000,cues);
    HostLyricCache.parse(obj.toString(),track,one);
    if(!one.result().isEmpty())throw new AssertionError("single cue misidentified a song");
    cues.put(6170L,SECOND);
    HostLyricCache.Match two=new HostLyricCache.Match("海岸线","北岸乐队","天际线",180000,cues);
    HostLyricCache.parse(obj.toString(),track,two);
    if(!timed.equals(two.result()) || two.score(timed.replace("00:06","00:16"))!=0 || two.score(timed.replace("00:20","04:20"))!=0)
      throw new AssertionError("anonymous preferred timing or duration");
    row.put("content",timed+"另一版本");HostLyricCache.parse(obj.toString(),track,two);
    if(!two.result().isEmpty())throw new AssertionError("conflicting anonymous candidates");
    String tagged="[ti:海岸线]\n[ar:北岸乐队]\n[al:天际线]\n"+timed;
    if(one.score(tagged)==0 || one.score(tagged.replace("北岸乐队","其他歌手"))!=0 || one.score(tagged.replace("天际线","其他专辑"))!=0
        || two.score(tagged)==0 || two.score(tagged.replace("海岸线","另一首"))!=0
        || two.score(tagged.replace("北岸乐队","其他歌手"))!=0 || two.score(tagged.replace("天际线","其他专辑"))!=0)
      throw new AssertionError("same title artist/album isolation");
    row.put("trackGUID",other).put("content",tagged);HostLyricCache.parse(obj.toString(),track,one);
    if(!one.result().isEmpty())throw new AssertionError("wrong explicit track accepted");
    android.support.v4.media.session.MediaSessionCompat.QueueItem q=new android.support.v4.media.session.MediaSessionCompat.QueueItem(
        new android.support.v4.media.MediaDescriptionCompat.Builder().setMediaId(track).setTitle("海岸线 - 北岸乐队").setSubtitle(FIRST).build(),9);
    android.support.v4.media.session.MediaSessionCompat.QueueItem fixed=OemBridge.stableRow(q,track,"海岸线","北岸乐队");
    if(fixed.getQueueId()!=9 || !"北岸乐队".contentEquals(fixed.getDescription().getSubtitle()) || OemBridge.stableRow(q,other,"海岸线","北岸乐队")!=q)
      throw new AssertionError("single-item queue stability");
  }
  private static MediaMetadataCompat late(String id,String key,String value){
    MediaMetadataCompat.Builder item=new MediaMetadataCompat.Builder(frame(SECOND,null)).putString(METADATA_KEY_MEDIA_ID,id);
    if(key!=null)item.putString(key,value);
    return item.build();
  }
  private static void checkLate(DriveChecks t,OemBridge b)throws Exception{
    for(String key:new String[]{"lyricList","lyricLines","extras"}){
      String rows="[\"[00:01]开场\",\"[00:04]"+key+"\"]";
      String payload=key.equals("extras")?"{\"lyricLines\":"+rows+"}":rows;
      t.runOnMainSync(()->{
        b.metadata(late(key,null,null));
        if(!b.lines.isEmpty())throw new AssertionError("old lyrics leaked into "+key);
        b.metadata(late(key,key,payload));
        b.metadata(late(key,key,payload));
      });
      t.expect("late short lyrics "+key,()->b.lines.size()==2 && b.vehicleLyrics().contains(key) && t.center.lyric.contains(key));
    }
    String full="[00:01]开场\n[02:45]终场";
    t.runOnMainSync(()->b.metadata(late("extras","lyrics",full)));
    t.expect("full timeline replaces equal-sized short lyrics",()->t.center.lyric.contains("终场"));
    int cards=t.center.published;
    t.runOnMainSync(()->{
      Object current=b.lines;
      b.metadata(late("extras","lyrics","[00:01]开场\n[00:04]中间"));
      b.metadata(late("extras","lyrics","[00:04]中间\n[00:08]下一句"));
      b.metadata(late("extras","lyricList","[00:01.000]开场\n[02:45.000]终场"));
      if(b.lines!=current || t.center.published!=cards)throw new AssertionError("rolling window replaced full timeline");
      b.metadata(late("extras","lyrics",full+"修订"));
    });
    t.expect("equal-sized revision reaches vehicle",()->t.center.lyric.contains("终场修订"));
    t.runOnMainSync(()->{
      b.metadata(late("old","extras","{\"lyrics\":[\"[00:01]旧曲\",\"[00:06]旧词\"]}"));
      b.metadata(late("new",null,null));
    });
    b.io.submit(()->{}).get(8,java.util.concurrent.TimeUnit.SECONDS);
    t.runOnMainSync(()->{
      if(!b.lines.isEmpty())throw new AssertionError("stale asynchronous lyrics");
      MediaMetadataCompat item=late("same-id",null,null);
      b.metadata(new MediaMetadataCompat.Builder(item).putString("artworkCacheKey","scope-A")
          .putString("translatedLyrics",full).build());
      if(b.translations.size()!=2)throw new AssertionError("scope A translation missing");
      b.metadata(new MediaMetadataCompat.Builder(item).putString("artworkCacheKey","scope-B").build());
      if(!b.translated.isEmpty() || !b.translations.isEmpty())throw new AssertionError("translation crossed account scope");
    });
    t.result.append("same media ID, new artwork scope clears translated lyrics OK\n");
  }
  static void run(DriveChecks t)throws Exception{
    checkCache();t.result.append("cache scope, preferred lyric, offset and invalid responses OK\n");
    OemBridge b=OemBridge.live;
    try{
      t.expect("foreground vehicle lyrics ready",()->b.foreground && b.screen!=null && b.screen.host.hasWindowFocus()
          && b.playing() && t.center.lyric.contains("第一段") && t.center.lyric.contains("第二段"));
      if(!t.getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
        throw new AssertionError("HOME failed");
      t.expect("vehicle retains lyrics on launcher",()->!b.foreground && !b.screen.host.hasWindowFocus()
          && b.playing() && t.center.lyric.contains("第二段"));
      t.runOnMainSync(()->b.controls.pause());
      t.expect("background pause",()->!b.playing());
      t.runOnMainSync(()->b.controls.play());
      t.expect("resume retains timed text",()->b.playing() && t.center.lyric.contains("第二段"));
      t.runOnMainSync(()->{
        long next=b.position()/1000+2;
        String stamp=String.format(java.util.Locale.ROOT,"[%02d:%02d.00]",next/60,next%60);
        if(!b.setLyrics(stamp+TIMED))throw new AssertionError("timed intro fixture");
        b.publish();
      });
      t.expect("vehicle receives new timed intro",()->t.center.lyric.contains(TIMED) && !t.center.lyric.contains("第二段"));
      t.expect("intro ends without another media callback",()->b.position()>=b.lines.get(0).timeMs && t.center.lyric.contains(TIMED));
      t.runOnMainSync(()->t.metadata(true));
      t.expect("track without lyrics clears timed text",()->b.id.equals("b") && b.lines.isEmpty()
          && t.center.title.equals("海岸线") && t.center.lyric.isEmpty());

      caption(t,FIRST,null);
      t.expect("live caption reaches vehicle",()->FIRST.equals(b.liveLine) && b.artist.equals("北岸乐队")
          && t.center.lyric.contains(FIRST));
      // Schedule the replacement on the same main looper as the 700 ms timeout.
      java.util.concurrent.CompletableFuture<Boolean> survived=new java.util.concurrent.CompletableFuture<>();
      t.runOnMainSync(()->{
        b.metadata(frame("",null));
        b.main.postDelayed(()->{
          survived.complete(b.length==197999 && FIRST.equals(b.liveLine) && t.center.lyric.contains(FIRST));
          b.metadata(frame(SECOND,null));
        },180);
      });
      if(!survived.get(8,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("short gap removed live caption");
      t.result.append("short gap retains live caption OK\n");
      t.expect("same track appends timed subtitles",()->SECOND.equals(b.liveLine) && FIRST.equals(b.previousLine)
          && t.center.lyric.contains(FIRST) && t.center.lyric.indexOf(SECOND)>t.center.lyric.indexOf(FIRST));
      SystemClock.sleep(800);
      t.expect("old gap timer cannot erase replacement",()->t.center.lyric.contains(SECOND) && SECOND.equals(b.liveLine));
      caption(t,"",null);
      t.expect("long silence retains vehicle timeline",()->b.playing() && b.liveLine.isEmpty()
          && t.center.lyric.contains(FIRST) && t.center.lyric.contains(SECOND));
      caption(t,SECOND,null);
      t.expect("subtitle after silence",()->SECOND.equals(b.liveLine) && t.center.lyric.contains(SECOND));
      t.runOnMainSync(()->t.session.setMetadata(new MediaMetadataCompat.Builder()
          .putString(METADATA_KEY_MEDIA_ID,"other-recording").putString(METADATA_KEY_TITLE,"海岸线")
          .putString(METADATA_KEY_ARTIST,"北岸乐队").putLong(METADATA_KEY_DURATION,198000).build()));
      t.expect("same title with a different ID clears live history",()->b.id.equals("other-recording")
          && b.liveLine.isEmpty() && b.previousLine.isEmpty() && t.center.lyric.isEmpty());
      caption(t,SECOND,null);
      t.expect("returning track starts a fresh timeline",()->SECOND.equals(b.liveLine) && b.previousLine.isEmpty()
          && t.center.lyric.contains(SECOND) && !t.center.lyric.contains(FIRST));
      caption(t,SECOND,"[00:00.00]开场\n[00:40.00]"+TIMED+"\n[02:30.00]尾声");
      t.expect("same track LRC replaces live timeline",()->b.id.equals("b") && b.lines.size()==3
          && t.center.lyric.contains(TIMED) && !t.center.lyric.contains(SECOND));
      caption(t,FIRST,null);
      t.expect("subtitle refresh preserves full LRC",()->FIRST.equals(b.liveLine)
          && b.lines.size()==3 && t.center.lyric.contains(TIMED));
      long before=b.position();
      t.expect("background playback advances with OEM lyrics",()->!b.foreground && b.playing()
          && b.position()>before+500 && t.center.lyric.contains(TIMED));
      checkLate(t,b);
      t.runOnMainSync(()->t.metadata(false));
      t.expect("changing tracks replaces vehicle timeline",()->b.id.equals("a") && b.liveLine.isEmpty()
          && b.previousLine.isEmpty() && t.center.lyric.contains("第一段") && !t.center.lyric.contains(TIMED));
    }finally{
      t.runOnMainSync(()->OemBridge.release(t));
    }
  }
}
