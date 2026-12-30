package com.cvencent.fnmusic.zeekr.oem;

import android.os.SystemClock;
import com.cvencent.fnmusic.zeekr.car.playback.RequestMatch;
import java.util.*;
import org.json.*;

/** A short-lived selection is valid only on the original host search page. */
final class VoiceChoices {
  static final class Row {
    final String title,artist,album,label;
    final int node;
    Row(MusicSurface.Entry e){
      label=e.label;node=e.id;title=e.title();
      String[] parts=e.sub().split("\\s+[·•|–-]\\s+",2);
      artist=parts[0];album=parts.length>1?parts[1]:"";
    }
  }
  final String searchId="fn:"+UUID.randomUUID();
  final LinkedHashMap<String,Row> items=new LinkedHashMap<>();
  final long expires=SystemClock.elapsedRealtime()+60000;
  final String query;
  final Cockpit host;
  VoiceChoices(Cockpit host,RequestMatch request,List<MusicSurface.Entry> entries){
    this.host=host;query=request.keyword();
    for(MusicSurface.Entry e:entries){
      Row row=new Row(e);
      if(row.title.isEmpty() || row.label.length()>320)continue;
      if(!request.accepts(row.title,row.artist,row.album) && !request.candidateOnly(row.artist,row.album))continue;
      items.put(searchId+":"+items.size(),row);
      if(items.size()==18)break;
    }
  }
  JSONArray ids(){return new JSONArray(items.keySet());}
  String payload(String pkg)throws JSONException{
    JSONArray songs=new JSONArray();
    for(Map.Entry<String,Row> item:items.entrySet()){
      Row song=item.getValue();
      songs.put(new JSONObject().put("id",item.getKey()).put("songName",song.title)
          .put("singerName",song.artist).put("albumName",song.album).put("albumPic","").put("vip",false));
    }
    return new JSONObject().put("appName","飞牛音乐").put("packageName",pkg).put("domain","music").put("code",0)
        .put("data",new JSONObject().put("searchId",searchId).put("mediaItems",songs)).toString();
  }
  MusicSurface.Entry resolve(Cockpit current,String search,String chosen){
    Row row=items.get(chosen);
    if(row==null || current!=host || SystemClock.elapsedRealtime()>=expires || (!search.isEmpty() && !searchId.equals(search))
        || current.manual || current.goal!=0 || current.leaving!=0 || current.mode!=Cockpit.SEARCH || !current.musicVisible()
        || !current.d.host.hasWindowFocus() || !query.equals(current.submitted) || !query.contentEquals(current.query.getText()))return null;
    try{
      MusicSurface.Page page=current.surface.snapshot();
      if(current.surface.hasQuery(page,query))for(MusicSurface.Entry e:current.tracks(page))if(e.id==row.node && row.label.equals(e.label))return e;
    }catch(ReflectiveOperationException|RuntimeException ignored){}
    return null;
  }
}
