package com.cvencent.fnmusic.zeekr.oem;

import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import com.cvencent.fnmusic.zeekr.oem.MusicSurface.Entry;
import com.cvencent.fnmusic.zeekr.oem.MusicSurface.Page;
import org.json.JSONObject;

/** Run each case separately on a landscape AVD signed in to library_fixture.py only. */
final class WideMediaChecks {
  private static final String[] SONGS={"暮色公路","海岸线","沿海日记","潮汐","北岸来信","山海之间","余晖","风的去向",
      "晚霞","灯塔","渡口","夜行列车","启程","雾中的桥","清晨","海风"};
  private final DriveChecks t;
  private final OriginalUiChecks ui;
  private final OemBridge b;
  private final Deck d;

  private WideMediaChecks(DriveChecks checks)throws Exception{
    if(!Build.HARDWARE.matches("ranchu|goldfish"))throw new AssertionError("emulator only");
    t=checks;ui=new OriginalUiChecks(t);
    Page home=ui.waitFor("wide fixture home",p->p.home() && OriginalUiChecks.row(p,SONGS[0])!=null
        && OriginalUiChecks.row(p,SONGS[1])!=null && p.action("媒体库")!=null);
    b=ui.b;d=ui.d;ui.isolated=true;
    t.expect("wide rail and mock center",()->wide() && t.center.registered);
    ui.tap(home.action("媒体库"));
    ui.tap(ui.waitFor("library",p->p.library() && p.action("全部歌曲")!=null).action("全部歌曲"));
    ui.waitFor("fixture tracks",p->!p.tabs() && first(p)!=null && OriginalUiChecks.row(p,SONGS[1])!=null);
    SystemClock.sleep(450);
    ui.song=SONGS[0];
    ui.tap(first(ui.waitFor("first visible song",p->!p.tabs() && first(p)!=null)));
    t.expect("first song playing",()->wide() && SONGS[0].equals(b.title) && "旅人".equals(b.artist)
        && b.playing() && b.position()>800 && SONGS[0].equals(t.center.title) && !b.queueBusy());
  }
  private static Entry first(Page p){
    Entry e=OriginalUiChecks.row(p,SONGS[0]);
    return e!=null && !e.edit && e.rect.centerY()<p.height*.78?e:null;
  }
  private boolean wide(){
    return d.originalWide() && d.original!=null && d.original.isShown() && d.flutter.isShown() && d.host.hasWindowFocus();
  }
  static void voice(DriveChecks t)throws Exception{new WideMediaChecks(t).requestSong();}
  static void queue(DriveChecks t)throws Exception{new WideMediaChecks(t).scrollQueue();}
  static void continuous(DriveChecks t)throws Exception{new WideMediaChecks(t).playThrough();}

  // Let the stock player reach the end of a real 180 s fixture. Do not seek,
  // inject metadata, or touch the transport until the second track advances.
  private void playThrough()throws Exception{
    final long start=SystemClock.elapsedRealtime();
    long lastAdvance=start, best=-1, longest=0;
    int track=0, samples=0;
    long[] raw={-1}; String[] title={""}; boolean[] playing={false};
    while(true){
      t.runOnMainSync(()->{
        raw[0]=b.state==null?-1:b.state.getPosition();
        title[0]=b.title;playing[0]=b.playing() && !b.loading();
      });
      long now=SystemClock.elapsedRealtime();
      if(++samples%10==1)t.result.append("sample ").append(now-start).append(" ms ").append(title[0])
          .append(" raw=").append(raw[0]).append(" playing=").append(playing[0]).append('\n');
      if(now-lastAdvance>12000 || now-start>220000)
        throw new AssertionError("playback stalled: "+title[0]+" raw="+raw[0]+" last="+best);
      if(track==0 && SONGS[1].equals(title[0]) && playing[0]){
        if(best<170000 || now-start<165000)throw new AssertionError("premature advance at "+best);
        t.result.append("automatic transition after ").append(now-start).append(" ms, first peak=").append(best).append('\n');
        track=1;best=-1;
      }
      if(playing[0] && SONGS[track].equals(title[0]) && raw[0]>best){
        longest=Math.max(longest,now-lastAdvance);lastAdvance=now;best=raw[0];
        if(samples==1 && best>12000)throw new AssertionError("fixture did not start near zero");
        if(track==1 && best>=5000)break;
      }
      SystemClock.sleep(1000);
    }
    t.result.append("consecutive samples=").append(samples).append(" max interval between advances=")
        .append(longest).append(" ms, second raw=").append(best).append('\n');
    t.expect("natural next track published",()->wide() && SONGS[1].equals(t.center.title) && SONGS[1].equals(b.title) && b.playing());
    for(int index:new int[]{2,1}){
      String button=index==2?"下一首":"上一首";
      WideControlsChecks.tapRail(t,d,button);
      long until=SystemClock.elapsedRealtime()+12000;
      long first=-1;
      while(true){
        t.runOnMainSync(()->{
          boolean correct=SONGS[index].equals(b.title) && SONGS[index].equals(t.center.title);
          raw[0]=correct && b.playing() && !b.loading() && b.state!=null?b.state.getPosition():-1;
        });
        if(SystemClock.elapsedRealtime()>until)throw new AssertionError("late switch to "+SONGS[index]);
        if(first<0 && raw[0]>=0 && raw[0]<10000)first=raw[0];
        if(first>=0 && raw[0]>first+800)break;
        SystemClock.sleep(250);
      }
      t.result.append("after auto advance ").append(button).append(" OK raw=").append(raw[0]).append('\n');
    }
  }

  private void requestSong()throws Exception{
    t.center.other();
    t.expect("wide paused before EVA",()->wide() && !b.playing() && !b.loading() && d.cockpit.readyForVoice());
    int before=t.center.requests;
    t.center.speak(0x4000008,new JSONObject().put("titleName",SONGS[1]).put("artistName","北岸乐队"));
    t.expect("EVA selected stock track and reclaimed source",()->wide() && t.center.requests>before
        && SONGS[1].equals(b.title) && "北岸乐队".equals(b.artist) && b.playing() && !b.voiceBusy()
        && b.title.equals(t.center.title) && t.center.answer.contains(b.title) && t.center.lyric.contains("测试字幕 B"));
    long position=b.position();
    t.expect("EVA playback advances",()->wide() && SONGS[1].equals(b.title) && b.playing() && b.position()>position+750);
    t.expect("EVA retains active stock controls",()->wide() && !d.cockpit.disabled && d.cockpit.readyForVoice());
  }

  private Entry queueButton(Page p){
    Entry mini=ui.mini(p);
    if(mini==null)return null;
    for(Entry control:p.items)if(control.tap() && "暂停".equals(control.label)
        && Math.abs(control.rect.centerY()-mini.rect.centerY())<control.rect.height()/3){
      Rect r=control.rect;
      for(Entry e:p.items)if(e.tap() && e.label.isEmpty() && e.rect.left>=r.right && e.rect.left-r.right<r.height()
          && Math.abs(e.rect.centerY()-r.centerY())<r.height()/3 && e.rect.width()==r.width() && e.rect.height()==r.height())return e;
    }
    return null;
  }
  private boolean sheet(Page p){
    return wide() && p!=null && p.has("对话框") && p.has("关闭") && p.has("清空") && p.songList!=null && p.listEnd>1;
  }
  // OriginalUiChecks intentionally rejects dialogs. Only drag inside the visible native queue.
  private void drag(Page p){
    Rect r=new Rect(p.songList.rect);
    if(!r.intersect(0,0,p.width,p.height))throw new AssertionError("queue outside Flutter viewport");
    int x=ui.origin[0]+r.centerX(),y=ui.origin[1]+r.top+r.height()*3/4;
    long start=SystemClock.uptimeMillis();
    for(int i=0;i<=17;i++){
      if(i>0)SystemClock.sleep(i==17?130:18); // Stop before lifting to suppress flings and preserve overlap.
      int action=i==0?MotionEvent.ACTION_DOWN:i==17?MotionEvent.ACTION_UP:MotionEvent.ACTION_MOVE;
      MotionEvent e=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,x,y-r.height()*Math.min(i,16)/32,0);
      e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
      try{t.sendPointerSync(e);}finally{e.recycle();}
    }
  }
  private boolean rendered(Page p){
    if(!sheet(p))return false;
    int count=0;
    for(Entry e:p.items)if(!e.edit && e.label.contains("\n") && !e.rect.isEmpty() && p.songList.rect.contains(e.rect)){
      if(!e.tap() || e.title().isEmpty() || e.sub().isEmpty())return false;
      count++;
    }
    return count>0;
  }
  private static Object field(Object owner,String name)throws ReflectiveOperationException{
    java.lang.reflect.Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);
  }
  private void traceQueue(){
    t.runOnMainSync(()->{
      Cockpit c=d.cockpit;NativeQueue n=b.nativeQueue;Page p=c.current;
      if(n==null || p==null)return;
      try{
        Object v=field(n,"visit");
        int seen=v==null?-1:((java.util.List<?>)field(v,"seen")).size();
        long age=v==null?-1:SystemClock.elapsedRealtime()-(Long)field(v,"last");
        Entry first=OriginalUiChecks.row(p,SONGS[0]);
        t.result.append("pending rows=").append(seen).append(" age=").append(age)
            .append(" ready=").append(n.ready()).append(" active=").append(c.active).append(" small=").append(c.small)
            .append(" focus=").append(d.host.hasWindowFocus()).append(" foreground=").append(b.foreground)
            .append(" manual=").append(c.manual).append(" disabled=").append(c.disabled).append(" returning=").append(c.returning)
            .append(" goal=").append(c.goal).append(" leaving=").append(c.leaving).append(" using=").append(n.usingRows())
            .append(" matchArtist=").append(first!=null && first.sub().equals(b.artist)).append(" dirty=").append(field(n,"dirty"))
            .append(" activeId=").append(n.currentId()).append(" published=").append(t.center.queueCount).append('\n');
      }catch(ReflectiveOperationException ex){throw new AssertionError(ex);}
    });
  }
  private void logFrame(Page p){
    traceQueue();
    if(p==null || p.songList==null)return;
    t.result.append("queue scroll ").append(p.listOffset).append('/').append(p.listEnd).append('\n');
    t.result.append("list ").append(p.songList.id).append(' ').append(p.songList.rect.toShortString());
    for(Entry e:p.items)if(e.label.contains("\n") || e.label.contains("·") || e.label.equals("清空") || e.label.equals("关闭") || e.label.equals("对话框"))
      t.result.append(' ').append(e.id).append(':').append(e.title()).append(e.tap()?"+":"-").append(e.rect.toShortString());
    t.result.append('\n');
  }
  private void scrollQueue()throws Exception{
    t.expect("session only before opening queue",()->wide() && b.sessionQueue.size()<=1 && b.queue.size()<=1 && t.center.queueCount<=1);
    ui.tap(queueButton(ui.waitFor("stock queue button",p->queueButton(p)!=null)));
    // Read the host's own last poll. Never call observeOpenSheet or schedule a scan from the test.
    t.expect("long queue starts at top",()->rendered(d.cockpit.current) && d.cockpit.current.listOffset<=1
        && OriginalUiChecks.row(d.cockpit.current,SONGS[0])!=null);
    for(int i=0;i<SONGS.length;i++){
      Page p=d.cockpit.current;
      logFrame(p);
      if(p.listOffset>=p.listEnd-1)break;
      boolean[] partial={false};
      t.runOnMainSync(()->partial[0]=!sheet(d.cockpit.current) || b.queueBusy() || b.queue.size()>1 || t.center.queueCount>1);
      if(partial[0])throw new AssertionError("queue interrupted or published before end");
      drag(p);
      // The latest poll can still describe a MOVE. Require another host poll
      // with restored row actions after UP before starting the next gesture.
      Page[] released=new Page[1];
      t.runOnMainSync(()->released[0]=d.cockpit.current);
      logFrame(released[0]);
      t.expect("visible queue advanced",()->{
        Page next=d.cockpit.current;
        return next!=released[0] && rendered(next) && next.songList.id==p.songList.id && next.listOffset>p.listOffset+1;
      });
    }
    try{t.expect("passive full queue at visible end",()->{
      Page p=d.cockpit.current;
      return sheet(p) && p.listOffset>=p.listEnd-1 && OriginalUiChecks.row(p,SONGS[15])!=null
          && !b.queueBusy() && b.nativeQueue!=null && b.nativeQueue.usingRows() && b.queue.size()==SONGS.length
          && t.center.queueCount==SONGS.length && b.activeId()==b.queue.get(0).getQueueId() && b.playing() && SONGS[0].equals(b.title);
    });}finally{logFrame(d.cockpit.current);}
    SystemClock.sleep(650);
    traceQueue();
    if(b.queue.size()!=SONGS.length || t.center.queueCount!=SONGS.length || !b.nativeQueue.usingRows())
      throw new AssertionError("settled queue lost after overscroll");
    for(int i=0;i<SONGS.length;i++)if(!SONGS[i].contentEquals(b.queue.get(i).getDescription().getTitle()))
      throw new AssertionError("unexpected queue title at "+i);
    if(t.center.number(8)!=0 || !t.center.text(24).equals(t.center.text(30)+":0"))throw new AssertionError("published active item");
  }
}
