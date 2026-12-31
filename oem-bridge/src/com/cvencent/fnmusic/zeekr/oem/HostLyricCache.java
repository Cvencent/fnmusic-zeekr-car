package com.cvencent.fnmusic.zeekr.oem;

import android.content.Context;
import android.os.SystemClock;
import android.support.v4.media.MediaMetadataCompat;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Read the host's existing lyric-list response on the bridge I/O thread. No login data or network. */
final class HostLyricCache {
  private static final String UUID="[a-fA-F0-9]{8}-(?:[a-fA-F0-9]{4}-){3}[a-fA-F0-9]{12}";
  private static final Pattern GUID=Pattern.compile("(?<![a-fA-F0-9])"+UUID+"(?![a-fA-F0-9])");
  private static final Pattern PARTITION=Pattern.compile("("+UUID+")_("+UUID+")_api_cache");
  private static final Pattern RESPONSE=Pattern.compile("trim_music_[a-fA-F0-9]{32}");
  private static final int MAX_RESPONSE=384*1024;
  private final String track,artKey;
  private String partition;
  private String[] keys;
  private int cursor;
  private Match scan;
  private void resetScan(){keys=null;cursor=0;scan=null;}
  private static final Pattern HEADER=Pattern.compile("(?im)^\\s*\\[(ti|ar|al):([^\\]\\r\\n]{1,240})\\]");
  private static String normalize(String s){return s.trim().toLowerCase(Locale.ROOT).replace(" ","").replace("　","");}

  // Some servers omit trackGUID in every row. Never infer a song from the
  // newest entry, the lyric GUID alone, or the fact that only one file exists.
  static final class Match {
    final String title,artist,album;
    final long duration;
    final java.util.SortedMap<Long,String> cues=new java.util.TreeMap<>();
    String best="";
    int rank;
    boolean conflict;
    Match(String title,String artist,String album,long duration,java.util.NavigableMap<Long,String> live){
      this.title=normalize(title);this.artist=normalize(artist);this.album=normalize(album);this.duration=duration;
      for(java.util.Map.Entry<Long,String> cue:live.descendingMap().entrySet()){
        String value=normalize(cue.getValue());
        if(value.length()>=2 && !cues.containsValue(value))cues.put(cue.getKey(),value);
        if(cues.size()==4)break;
      }
    }
    void consider(String text,int score){
      if(score<=0 || score<rank)return;
      if(score>rank){rank=score;best=text;conflict=false;}
      else if(!text.equals(best))conflict=true;
    }
    String result(){return conflict?"":best;}
    int score(String lrc){
      String ti="",ar="",al="";
      Matcher tags=HEADER.matcher(lrc.substring(0,Math.min(1600,lrc.length())));
      while(tags.find()){
        String name=tags.group(1),s=normalize(tags.group(2));
        if(name.equalsIgnoreCase("ti"))ti=s;
        else if(name.equalsIgnoreCase("ar"))ar=s;
        else al=s;
      }
      // Two recordings can share an intro and timing. Cues only fill missing
      // tags, they must never override an explicitly different recording.
      if((!ti.isEmpty() && !title.isEmpty() && !title.equals(ti))
          || (!ar.isEmpty() && !artist.isEmpty() && !artist.equals(ar))
          || (!al.isEmpty() && !album.isEmpty() && !album.equals(al)))return 0;
      boolean named=!title.isEmpty() && !artist.isEmpty() && title.equals(ti) && artist.equals(ar);
      if(!named){
        if(cues.size()<2)return 0;
        String folded=normalize(lrc);int hits=0;
        for(String cue:cues.values())if(folded.contains(cue) && ++hits==2)break;
        if(hits<2)return 0;
      }
      if(lrc.chars().filter(c->c=='[').limit(4097).count()>4096)return 0;
      java.util.List<com.cvencent.fnmusic.zeekr.car.fnos.LrcParser.Line> rows=
          com.cvencent.fnmusic.zeekr.car.fnos.LrcParser.parse(lrc);
      if(rows.isEmpty() || (duration>0 && rows.get(rows.size()-1).timeMs>duration+5000))return 0;
      int matches=0,chars=0;long last=-1;
      for(java.util.Map.Entry<Long,String> cue:cues.entrySet()){
        for(com.cvencent.fnmusic.zeekr.car.fnos.LrcParser.Line line:rows){
          if(line.timeMs>cue.getKey()+1250)break;
          if(line.timeMs<=last || line.timeMs<cue.getKey()-2400 || !cue.getValue().equals(normalize(line.text)))continue;
          ++matches;chars+=cue.getValue().length();last=line.timeMs;break;
        }
      }
      if(matches>=2 && chars>=8)return 10+matches+(named?1:0);
      return named && (cues.size()<2 || matches>0)?1+matches:0;
    }
  }

  HostLyricCache(MediaMetadataCompat item){
    String id=OemBridge.field(item,"trackGuid");
    track=id.isEmpty()?OemBridge.field(item,"trackGUID"):id;
    artKey=OemBridge.field(item,"artworkCacheKey");
  }
  boolean eligible(){return GUID.matcher(track).matches() && !artKey.isEmpty() && artKey.length()<=2048;}

  // The player includes the user GUID in the artwork key. Refuse ambiguous server or account matches.
  static String select(String track,String art,String[] names){
    if(names==null || names.length>512 || !GUID.matcher(track).matches() || art.length()>2048)return "";
    HashSet<String> ids=new HashSet<>();
    Matcher id=GUID.matcher(art);
    while(id.find())if(!id.group().equalsIgnoreCase(track))ids.add(id.group().toLowerCase(Locale.ROOT));
    String result="";
    for(String name:names){
      Matcher p=PARTITION.matcher(name);
      if(p.matches() && ids.contains(p.group(2).toLowerCase(Locale.ROOT))){
        if(!result.isEmpty())return "";
        result=name;
      }
    }
    return result;
  }

  boolean partial(){return scan!=null;}
  String read(Context context,Match evidence){
    if(!eligible())return "";
    try{
      File root=new File(context.getFilesDir(),"mmkv").getCanonicalFile();
      String scope=select(track,artKey,root.list((dir,name)->name.endsWith("_api_cache")));
      if(scope.isEmpty() || (partition!=null && !scope.equals(partition)))return "";
      File data=new File(root,scope);
      if(!data.isFile() || !data.equals(data.getCanonicalFile()) || !new File(root,scope+".crc").isFile())return "";
      partition=scope;
      // Use the host library, never reinitialize or close a shared store, and never read deleted records.
      Class<?> type=Class.forName("com.tencent.mmkv.MMKV");
      Object store=type.getMethod("mmkvWithID",String.class).invoke(null,scope);
      if(store==null || ((Number)type.getMethod("count").invoke(store)).longValue()>8192)return "";
      // Freeze both the keys and the evidence for a pass. Never enumerate the
      // entire account again just to continue a partially scanned response set.
      if(scan==null){
        keys=(String[])type.getMethod("allKeys").invoke(store);
        if(keys==null || keys.length>8192){resetScan();return "";}
        scan=evidence;
      }
      Method size=type.getMethod("getValueSize",String.class),decode=type.getMethod("decodeBytes",String.class);
      long until=SystemClock.uptimeMillis()+32;
      int bytes=0,visited=0;
      while(cursor<keys.length){
        if(visited>=384 || bytes>=2048*1024 || SystemClock.uptimeMillis()>until)return "";
        String key=keys[cursor++];visited++;
        if(key==null || !RESPONSE.matcher(key).matches())continue;
        int n=((Number)size.invoke(store,key)).intValue();
        if(n<80 || n>MAX_RESPONSE)continue;
        bytes+=n;
        byte[] value=(byte[])decode.invoke(store,key);
        if(value==null || value.length>MAX_RESPONSE || !contains(value,CONTENT))continue;
        if(!contains(value,TRACK) && !contains(value,TRACK_ALT) && !contains(value,PREFERRED) && !contains(value,IS_LRC))continue;
        try{
          String text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(value)).toString();
          String lyrics=parse(text,track,scan);
          if(!lyrics.isEmpty()){resetScan();return lyrics;}
        }catch(java.nio.charset.CharacterCodingException invalid){/* not a JSON response */}
      }
      // Compare all candidates in this account before accepting an unlabelled response.
      String answer=scan.result();resetScan();return answer;
    }catch(Exception | LinkageError | StackOverflowError ignored){resetScan();}
    return "";
  }
  private static final byte[] PREFERRED="\"preferred\"".getBytes(StandardCharsets.US_ASCII);
  private static final byte[] IS_LRC="\"isLRC\"".getBytes(StandardCharsets.US_ASCII);
  private static final byte[] TRACK_ALT="\"trackGuid\"".getBytes(StandardCharsets.US_ASCII);
  private static final byte[] TRACK="\"trackGUID\"".getBytes(StandardCharsets.US_ASCII);
  private static final byte[] CONTENT="\"content\"".getBytes(StandardCharsets.US_ASCII);
  private static boolean contains(byte[] value,byte[] part){
    outer:for(int i=0;i<=value.length-part.length;i++){
      if(value[i]!=part[0])continue;
      for(int j=1;j<part.length;j++)if(value[i+j]!=part[j])continue outer;
      return true;
    }
    return false;
  }

  static String parse(String text,String track){return parse(text,track,null);}
  static String parse(String text,String track,Match match){
    if(text==null || text.length()>MAX_RESPONSE || !GUID.matcher(track).matches())return "";
    try{
      JSONTokener json=new JSONTokener(text);
      Object obj=json.nextValue();
      if(!(obj instanceof JSONObject) || json.nextClean()!=0)return "";
      JSONObject envelope=(JSONObject)obj;
      if(envelope.optInt("code",-1)!=0)return "";
      JSONObject data=envelope.getJSONObject("data");
      JSONArray rows=data.getJSONArray("list");
      if(rows.length()==0 || rows.length()>64)return "";
      String preferred=data.isNull("preferred")?"":data.optString("preferred","");
      boolean anonymous=match!=null;
      for(int i=0;i<rows.length();i++){
        JSONObject row=rows.optJSONObject(i);
        if(row==null || row.has("trackGUID") || row.has("trackGuid")){anonymous=false;break;}
      }
      String result="";
      for(int i=0;i<rows.length();i++){
        JSONObject row=rows.optJSONObject(i);
        if(row==null)continue;
        if(anonymous){
          if(!GUID.matcher(row.optString("guid","")).matches() || !row.optBoolean("isLRC",true))continue;
        }else if(!track.equals(row.optString("trackGUID",row.optString("trackGuid",""))))continue;
        if(!preferred.isEmpty() && !preferred.equals(row.optString("guid","")))continue;
        if(!(row.opt("content") instanceof String))continue;
        String lyrics=row.getString("content").trim().replace("\r\n","\n").replace('\r','\n');
        String offset=row.isNull("offset")?"0":row.optString("offset","0");
        if(!offset.matches("[+-]?[0-9]{1,6}"))continue;
        int ms=Integer.parseInt(offset);
        if(ms!=0)lyrics="[offset:"+ms+"]\n"+lyrics;
        if(anonymous){
          if(lyrics.length()>65536 || lyrics.indexOf('\0')>=0)continue;
          int score=match.score(lyrics);
          if(score>0 && NativeLyrics.plain(lyrics))match.consider(lyrics,score);
          continue;
        }
        if(!NativeLyrics.plain(lyrics))continue;
        if(!result.isEmpty() && !result.equals(lyrics))return "";
        result=lyrics;
      }
      return result;
    }catch(Exception | StackOverflowError ignored){return "";}
  }
}
