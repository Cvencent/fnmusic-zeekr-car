package com.cvencent.fnmusic.zeekr.oem;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.support.v4.media.MediaMetadataCompat;
import com.cvencent.fnmusic.zeekr.car.fnos.LrcParser;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Read a single media item's timed lyrics. File and database work belongs on the I/O worker. */
public final class NativeLyrics {
  private NativeLyrics() {}
  private static final int MAX=65536;
  static final Pattern KEY=Pattern.compile("(?i)(?:.*[._])?(?:fullLyrics|ohosAvSessionLyric|lyrics?|lrc|lyricContent|syncedLyrics|lyricLines|lyricList)");
  private static final Pattern STAMP=Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:]\\d{1,3})?\\]");
  private static final Pattern ID=Pattern.compile("[a-zA-Z0-9_-]{1,180}");
  private static final String[] FIELDS={"fullLyrics","ohosAvSessionLyric","lrc","syncedLyrics","lyrics","lyric","lyricContent","lyricLines","lyricList","lines","content","data"};

  // Optional audio_service hook at the branch which otherwise drops Map and List extras.
  public static void preserve(MediaMetadataCompat.Builder builder,String key,Object value) {
    try {
      if(!(value instanceof List || value instanceof Map) || key==null)return;
      if("extras".equals(key)){
        String nested=fromExtras(value);
        if(!nested.isEmpty())builder.putString("extras.lyrics",nested);
      }else if(KEY.matcher(key).matches()){
        String text=decode(value,0);
        if(!text.isEmpty())builder.putString(key,text);
      }
    } catch(RuntimeException | StackOverflowError ignored) {}
  }

  public static String read(Context ctx,MediaMetadataCompat metadata) {
    if(metadata==null)return "";
    try {
      Bundle item=metadata.getBundle();
      String best=fromExtras(item);
      for(String name:item.keySet())if(name!=null && KEY.matcher(name).matches() && !java.util.Arrays.asList(FIELDS).contains(name))
        best=better(best,decode(item.get(name),0));
      best=better(best,fromExtras(item.get("extras")));
      return best.isEmpty()?readOffline(ctx,metadata):best;
    } catch(RuntimeException | StackOverflowError ignored){return "";}
  }

  static String readOffline(Context ctx,MediaMetadataCompat metadata){
    if(ctx==null || metadata==null)return "";
    try {return offline(ctx,metadata.getBundle());}
    catch(IOException | RuntimeException ignored){return "";}
  }

  private static String fromExtras(Object extras){
    if(extras instanceof String){
      String json=(String)extras;
      if(json.length()>MAX || !json.trim().startsWith("{"))return "";
      try {extras=new JSONObject(json);} catch(Exception | StackOverflowError ignored){return "";}
    }
    String best="";
    if(extras!=null)for(String name:FIELDS)if(KEY.matcher(name).matches())
      best=better(best,decode(get(extras,name),0));
    return best;
  }

  private static String better(String current,String candidate){
    if(current.isEmpty())return candidate;
    if(candidate.isEmpty() || candidate.equals(current))return current;
    List<LrcParser.Line> a=LrcParser.parse(current),b=LrcParser.parse(candidate);
    return b.size()>a.size() || (b.size()==a.size() && broader(b,a))?candidate:current;
  }

  // A compact window is valid on its own. Only prefer broader coverage when both exist.
  static boolean window(List<LrcParser.Line> rows){
    return rows.size()<=4 && span(rows)<=18000;
  }
  static boolean broader(List<LrcParser.Line> full,List<LrcParser.Line> shortRows){
    return window(shortRows) && span(full)>=Math.max(45000,span(shortRows)*3);
  }
  private static long span(List<LrcParser.Line> rows){
    return rows.isEmpty()?0:rows.get(rows.size()-1).timeMs-rows.get(0).timeMs;
  }

  private static Object get(Object object,String name){
    if(object instanceof JSONObject)return ((JSONObject)object).opt(name);
    if(object instanceof Map)return ((Map<?,?>)object).get(name);
    if(object instanceof Bundle)return ((Bundle)object).get(name);
    return null;
  }

  private static String decode(Object value,int depth){
    if(value==null || depth>5)return "";
    if(value instanceof CharSequence){
      if(((CharSequence)value).length()>MAX)return "";
      String text=value.toString().trim();
      if(text.startsWith("\ufeff"))text=text.substring(1).trim();
      if(text.startsWith("{") || text.startsWith("[{") || text.startsWith("[\"") || text.startsWith("\"") || text.matches("(?s)^\\[\\s+[\\{\"].*")){
        try {
          JSONTokener json=new JSONTokener(text);
          Object decoded=json.nextValue();
          return json.nextClean()==0?decode(decoded,depth+1):"";
        } catch(Exception | StackOverflowError malformed){return "";}
      }
      return validate(text.replace("\r\n","\n").replace('\r','\n'));
    }
    if(value instanceof List || value instanceof JSONArray){
      int count=value instanceof List?((List<?>)value).size():((JSONArray)value).length();
      if(count<1 || count>4096)return "";
      StringBuilder out=new StringBuilder();
      for(int i=0;i<count;i++){
        Object row=value instanceof List?((List<?>)value).get(i):((JSONArray)value).opt(i);
        if(row instanceof String){
          if(((String)row).length()>MAX || !STAMP.matcher((String)row).find())return "";
          out.append(row);
        }else{
          Object time=get(row,"startTimeMs");
          if(time==null)time=get(row,"timeMs");
          if(time==null)time=get(row,"startMs");
          Object words=get(row,"text");
          if(words==null)words=get(row,"lyric");
          if(words==null)words=get(row,"content");
          // Only explicit milliseconds are convertible. Unitless times are ambiguous.
          if(!(words instanceof String) || ((String)words).length()>MAX || time==null || !time.toString().matches("[0-9]{1,8}"))return "";
          int ms=Integer.parseInt(time.toString());
          if(ms>=60000000 || STAMP.matcher((String)words).find())return "";
          out.append(String.format(Locale.ROOT,"[%02d:%02d.%03d]",ms/60000,ms/1000%60,ms%1000))
              .append(((String)words).replace('\n',' ').replace('\r',' '));
        }
        if(out.length()>=MAX)return "";
        out.append('\n');
      }
      return validate(out.toString());
    }
    for(String name:FIELDS){
      String text=decode(get(value,name),depth+1);
      if(!text.isEmpty())return text;
    }
    return "";
  }

  /** Fast guard for the synchronous metadata path. Leave JSON for read(). */
  public static boolean plain(String data){
    if(data==null || data.length()>MAX)return false;
    String text=data.trim();
    if(text.startsWith("\ufeff"))text=text.substring(1).trim();
    if(!text.startsWith("[") || text.length()<2 || !Character.isLetterOrDigit(text.charAt(1)))return false;
    return !validate(text).isEmpty();
  }

  private static String validate(String text){
    if(text.isEmpty() || text.length()>MAX || text.indexOf('\0')>=0)return "";
    int tags=0;
    for(int i=0;i<text.length();i++)if(text.charAt(i)=='[' && ++tags>4096)return "";
    Matcher m=STAMP.matcher(text);
    while(m.find())if(Integer.parseInt(m.group(2))>=60)return "";
    List<LrcParser.Line> lines=LrcParser.parse(text);
    // A single live caption cannot supply previous/next lines.
    return lines.size()>1 && lines.get(0).timeMs<lines.get(lines.size()-1).timeMs?text:"";
  }

  private static String field(Bundle item,String key){
    Object v=item.get(key);
    return v instanceof String?((String)v).trim():"";
  }

  private static String offline(Context ctx,Bundle item)throws IOException {
    List<File> roots=new ArrayList<>();
    roots.add(ctx.getFilesDir().getCanonicalFile());
    roots.add(ctx.getCacheDir().getCanonicalFile());
    roots.add(new File(ctx.getApplicationInfo().dataDir,"app_flutter").getCanonicalFile());
    File external=ctx.getExternalFilesDir(null);
    if(external!=null)roots.add(external.getCanonicalFile());
    for(String key:new String[]{"lyricPath","lyricsPath","lrcPath"}){
      String path=field(item,key);
      if(path.isEmpty())continue;
      String text=sidecar(roots,new File(path));
      if(!text.isEmpty())return text;
    }
    String id=field(item,"trackGUID");
    if(id.isEmpty())id=field(item,"trackGuid");
    if(id.isEmpty())id=field(item,"musicGuid");
    if(id.isEmpty())id=field(item,MediaMetadataCompat.METADATA_KEY_MEDIA_ID);
    if(!ID.matcher(id).matches())return "";
    String title=field(item,MediaMetadataCompat.METADATA_KEY_TITLE);
    if(title.isEmpty())title=field(item,MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE);
    if(title.isEmpty())return "";
    File dbFile=ctx.getDatabasePath("musicDownloaded.db");
    if(!dbFile.isFile())return "";
    // The official download schema includes guid, title, savePath and saveName.
    // Require one unambiguous row across tables before using a same-stem sidecar.
    File audio=null;
    try(SQLiteDatabase db=SQLiteDatabase.openDatabase(dbFile.getPath(),null,
        SQLiteDatabase.OPEN_READONLY|SQLiteDatabase.NO_LOCALIZED_COLLATORS,corrupt->{ });
        Cursor tables=db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND sql LIKE '%savePath%' AND sql LIKE '%saveName%' AND sql LIKE '%guid%' AND sql LIKE '%title%' LIMIT 33",null)){
      if(tables.getCount()>32)return "";
      while(tables.moveToNext()){
        String table=tables.getString(0).replace("\"","\"\"");
        try(Cursor rows=db.rawQuery("SELECT savePath,saveName FROM \""+table+"\" WHERE guid=? AND title=? LIMIT 2",new String[]{id,title})){
          while(rows.moveToNext()){
            String path=rows.getString(0),name=rows.getString(1);
            if(path==null || name==null || name.isEmpty() || !new File(name).getName().equals(name))return "";
            File candidate=new File(path);
            if(!candidate.isAbsolute())return "";
            if(!candidate.getName().equals(name))candidate=new File(candidate,name);
            if(audio!=null && !audio.equals(candidate))return "";
            audio=candidate;
          }
        }
      }
    }
    if(audio==null || !inside(roots,audio) || !audio.isFile())return "";
    String name=audio.getName();
    int dot=name.lastIndexOf('.');
    String stem=dot>0?name.substring(0,dot):name;
    for(String base:new String[]{stem,name,id}){
      String text=sidecar(roots,new File(audio.getParentFile(),base+".lrc"));
      if(!text.isEmpty())return text;
    }
    return "";
  }

  private static boolean inside(List<File> roots,File file)throws IOException {
    if(!file.isAbsolute())return false;
    String path=file.getCanonicalPath();
    for(File root:roots)if(path.startsWith(root.getPath()+File.separator))return true;
    return false;
  }

  private static String sidecar(List<File> roots,File file)throws IOException {
    if(!inside(roots,file))return "";
    file=file.getCanonicalFile();
    if(!file.getName().toLowerCase(Locale.ROOT).endsWith(".lrc") || !file.isFile())return "";
    long size=file.length();
    if(size<=0 || size>MAX*4)return "";
    byte[] bytes=new byte[(int)size];
    try(FileInputStream input=new FileInputStream(file)){
      for(int at=0;at<bytes.length;){
        int n=input.read(bytes,at,bytes.length-at);
        if(n<=0)return "";
        at+=n;
      }
      if(input.read()!=-1)return "";
    }
    return decode(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)),0);
  }
}
