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
  private final HashSet<String> checked=new HashSet<>();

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

  String read(Context context){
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
      String[] keys=(String[])type.getMethod("allKeys").invoke(store);
      if(keys==null || keys.length>8192)return "";
      Method size=type.getMethod("getValueSize",String.class),decode=type.getMethod("decodeBytes",String.class);
      long until=SystemClock.uptimeMillis()+60;
      int bytes=0,visited=0;
      boolean complete=true;
      for(String key:keys){
        if(key==null || checked.contains(key) || !RESPONSE.matcher(key).matches())continue;
        if(visited>=384 || bytes>=2048*1024 || SystemClock.uptimeMillis()>until){complete=false;break;}
        visited++;
        checked.add(key);
        int n=((Number)size.invoke(store,key)).intValue();
        if(n<80 || n>MAX_RESPONSE)continue;
        bytes+=n;
        byte[] value=(byte[])decode.invoke(store,key);
        if(value==null || value.length>MAX_RESPONSE || !contains(value,TRACK) || !contains(value,CONTENT))continue;
        String text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(value)).toString();
        if(!text.contains(track))continue;
        String lyrics=parse(text,track);
        if(!lyrics.isEmpty())return lyrics;
      }
      // An initially empty response may be replaced in place, under the same key.
      if(complete)checked.clear();
    }catch(Exception | LinkageError | StackOverflowError ignored){}
    return "";
  }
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

  static String parse(String text,String track){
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
      String result="";
      for(int i=0;i<rows.length();i++){
        JSONObject row=rows.optJSONObject(i);
        if(row==null || !track.equals(row.optString("trackGUID","")))continue;
        if(!preferred.isEmpty() && !preferred.equals(row.optString("guid","")))continue;
        if(!(row.opt("content") instanceof String))continue;
        String lyrics=row.getString("content").trim().replace("\r\n","\n").replace('\r','\n');
        String offset=row.isNull("offset")?"0":row.optString("offset","0");
        if(!offset.matches("[+-]?[0-9]{1,6}"))continue;
        int ms=Integer.parseInt(offset);
        if(ms!=0)lyrics="[offset:"+ms+"]\n"+lyrics;
        if(!NativeLyrics.plain(lyrics))continue;
        if(!result.isEmpty() && !result.equals(lyrics))return "";
        result=lyrics;
      }
      return result;
    }catch(Exception | StackOverflowError ignored){return "";}
  }
}
