package com.cvencent.fnmusic.zeekr.oem;

import android.os.Build;
import android.os.SystemClock;
import com.cvencent.fnmusic.zeekr.oem.MusicSurface.Entry;
import com.cvencent.fnmusic.zeekr.oem.MusicSurface.Page;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import org.json.JSONObject;
import static android.support.v4.media.session.PlaybackStateCompat.*;
import static com.cvencent.fnmusic.zeekr.oem.OriginalUiChecks.row;

/** Fresh disposable AVD, official landscape, sequential queue, library_fixture.py --stall-segment 4 --stall-seconds 55. */
final class StreamChecks {
  private final DriveChecks t;
  private final OriginalUiChecks ui;
  private final long origin=SystemClock.elapsedRealtime();
  private String tag,first,second;
  private long pos,raw,buffered;
  private int state;
  private boolean loading;
  private String title;

  private StreamChecks(DriveChecks checks){t=checks;ui=new OriginalUiChecks(t);}
  static void run(DriveChecks t)throws Exception{
    if(!Build.HARDWARE.matches("ranchu|goldfish"))throw new AssertionError("emulator only");
    StreamChecks test=new StreamChecks(t);
    try{test.exercise();}
    finally{if(test.ui.isolated)test.status("end");}
  }

  static JSONObject fixtureStatus()throws Exception{
    if(!Build.HARDWARE.matches("ranchu|goldfish"))throw new AssertionError("emulator only");
    HttpURLConnection conn=(HttpURLConnection)new URL("http://127.0.0.1:18763/_fixture/status").openConnection(Proxy.NO_PROXY);
    conn.setInstanceFollowRedirects(false);conn.setUseCaches(false);
    conn.setConnectTimeout(2000);conn.setReadTimeout(2000);
    try(BufferedReader r=new BufferedReader(new InputStreamReader(conn.getInputStream(),"UTF-8"))){
      return new JSONObject(r.readLine());
    }finally{conn.disconnect();}
  }
  private JSONObject status(String label)throws Exception{
    JSONObject report=fixtureStatus();
    String marker=report.getString("tag");
    if(!marker.matches("[0-9a-f]{6}") || report.getInt("seconds")!=55
        || !"fn22seg04.ts".equals(report.getString("target")) || (tag!=null && !marker.equals(tag)))
      throw new AssertionError("wrong fixture or restarted server");
    tag=marker;
    t.result.append(label).append(' ').append(report).append('\n');
    return report;
  }

  private void sample(String label){
    t.runOnMainSync(()->{
      OemBridge b=OemBridge.live;
      if(b==null){state=-1;pos=raw=buffered=-1;title="missing";loading=false;return;}
      title=first.equals(b.title)?first:second.equals(b.title)?second:"other";
      state=b.state==null?-1:b.state.getState();pos=b.position();loading=b.loading();
      raw=b.state==null?-1:b.state.getPosition();buffered=b.state==null?-1:b.state.getBufferedPosition();
    });
    t.result.append(label).append(" t=").append(SystemClock.elapsedRealtime()-origin).append(" title=").append(title)
        .append(" state=").append(state).append(" ms=").append(pos).append(" rawMs=").append(raw)
        .append(" bufferedMs=").append(buffered).append(" loading=").append(loading).append('\n');
  }

  private void switchTrack(String button,String expected)throws Exception{
    // Exercise the same car controls on the stock album page and in the expanded player.
    WideControlsChecks.tapRail(t,ui.d,button);
    long end=SystemClock.elapsedRealtime()+12000,baseline=-1,baselineRaw=-1;
    do{
      SystemClock.sleep(350);sample(button);
      if(expected.equals(title) && state==STATE_PLAYING && !loading && pos<10000){
        if(baseline<0 && pos>=0 && raw>=0){baseline=pos;baselineRaw=raw;}
        if(baseline>=0 && pos>baseline+800 && raw>baselineRaw+800){status(button+" advanced");return;}
      }
    }while(SystemClock.elapsedRealtime()<end);
    throw new AssertionError(button+" did not advance on "+expected);
  }

  private void exercise()throws Exception{
    if(!status("initial").getString("phase").equals("ready"))throw new AssertionError("restart fixture");
    String album="天际线"+tag;
    first="海岸线"+tag;second="山海之间"+tag;ui.song=first;
    Page p=ui.waitFor("fixture home",x->x.home() && (row(x,album)!=null || row(x,first)!=null));
    ui.isolated=true;
    // A fling can move the album under the pinned header between reading its
    // label and tapping. Use the same stationary release as the wide UI test.
    for(int i=0;i<6;i++){
      Entry tile=OriginalUiChecks.album(p,album);
      int limit=p.height*35/100;
      int dy=tile==null?limit:tile.rect.centerY()-p.height/2;
      if(tile!=null && Math.abs(dy)<=p.height/14)break;
      dy=Math.max(-limit,Math.min(limit,dy));
      int start=p.height*(dy>0?67:32)/100;
      ui.gesture(p.width/2,start,start-dy,true);SystemClock.sleep(650);
      p=ui.waitFor("home scroll",Page::home);
    }
    Entry target=OriginalUiChecks.album(p,album);
    if(target==null || Math.abs(target.rect.centerY()-p.height/2)>p.height/14)
      throw new AssertionError("fresh album not centered");
    ui.tap(target);
    p=ui.waitFor("fresh fixture album",x->!x.home() && row(x,first)!=null);
    JSONObject before=status("before single tap");
    if(!before.getString("phase").equals("ready"))throw new AssertionError("prefetched, restart fixture");
    ui.tap(row(p,first));
    long end=SystemClock.elapsedRealtime()+100000;
    boolean started=false,advanced=false,held=false,recovered=false;
    long startRaw=-1,resumeRaw=-1,resumePos=-1,bufferAt=-1,bufferRaw=-1;
    do{
      SystemClock.sleep(400);sample("stream");
      if(!first.equals(title)){
        if(started)throw new AssertionError("unexpected track change");
        continue;
      }
      boolean playing=state==STATE_PLAYING && !loading;
      if(!started && playing && pos>=1000 && pos<9500 && raw>=0){
        started=true;startRaw=raw;
        status("first playing");
        Page current=ui.read();
        if(current!=null && ui.mini(current)!=null)ui.tap(ui.mini(current));
      }
      if(started && !advanced && playing && raw>startRaw+1000 && raw<38500){
        advanced=true;
        status("raw advanced before buffering");
      }
      // The decoder may hold the preceding segment in reserve. Measure the
      // actual stop using two stationary raw positions and the buffer edge.
      if(advanced && (state==STATE_BUFFERING || state==STATE_CONNECTING)){
        if(!loading)throw new AssertionError("lost loading indicator during active buffer");
        long now=SystemClock.elapsedRealtime();
        if(raw>=20000 && raw<=41000 && raw==pos && Math.abs(raw-buffered)<350){
          if(bufferAt<0 || Math.abs(bufferRaw-raw)>100){bufferAt=now;bufferRaw=raw;}
          if(!held && now-bufferAt>=1200){
            JSONObject hold=status("buffering");
            held="holding".equals(hold.getString("phase")) && hold.getJSONObject("counts").optInt("fn22seg04.ts")>0;
            if(held)t.shot("stream-buffering");
          }
        }else bufferAt=-1;
      }else if(!held)bufferAt=-1;
      if(held && playing && pos>41500 && raw>=40000){
        if(resumeRaw<0 && status("resumed").getString("phase").equals("released")){
          resumeRaw=raw;resumePos=pos;
        }
        if(resumeRaw>=0 && raw>50000 && pos>50000 && raw>resumeRaw+800 && pos>resumePos+800){
          status("advanced beyond segment 04");
          recovered=true;break;
        }
      }
    }while(SystemClock.elapsedRealtime()<end);
    if(!advanced)throw new AssertionError("no confirmed playback before buffering");
    if(!held)throw new AssertionError("MediaSession did not confirm mid-stream buffering during hold");
    if(!recovered)throw new AssertionError("no confirmed playback past segment 04");
    t.shot("stream-resumed");
    JSONObject counts=status("before skips").getJSONObject("counts");
    if(counts.optInt("transcode")!=1 || counts.optInt("fn22seg00.ts")!=1 || counts.optInt("fn22seg02.ts")<1
        || counts.optInt("fn22seg04.ts")<1 || counts.optInt("fn22seg05.ts")<1)
      throw new AssertionError("single playback request or segment progression not confirmed");
    switchTrack("下一首",second);switchTrack("上一首",first);
    t.result.append("single tap, mid-stream buffering, recovery, next and previous OK\n");
  }
}
