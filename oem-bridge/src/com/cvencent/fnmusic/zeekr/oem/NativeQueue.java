package com.cvencent.fnmusic.zeekr.oem;

import android.os.SystemClock;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.session.MediaSessionCompat.QueueItem;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.regex.*;
import static android.view.accessibility.AccessibilityNodeInfo.*;
import static com.cvencent.fnmusic.zeekr.oem.MusicSurface.*;

/** The official player exports just the current song to Android. Read its own queue sheet
 * underneath the car layout. Never infer a play queue from the current library page. */
final class NativeQueue {
  static final String[] MODES={"列表循环","单曲循环","随机播放","顺序播放"};
  static final int CYCLE=4, READ=-1;
  private static final Pattern HEADER=Pattern.compile("^(列表循环|单曲循环|随机播放|顺序播放)\\s*·\\s*([1-9][0-9]{0,6})$");
  final OemBridge b;
  int mode=-1;
  private long sequence=1L<<32;
  private List<String> labels=Collections.emptyList();
  private List<QueueItem> nativeRows=Collections.emptyList();
  private Job job;
  private boolean dirty=true;
  NativeQueue(OemBridge bridge){b=bridge;}
  boolean busy(){return job!=null;}
  boolean usingRows(){return !nativeRows.isEmpty() && b.queue==nativeRows;}
  boolean ready(){
    Deck d=b.screen;
    if(d==null || d.cockpit==null || !d.host.hasWindowFocus() || !b.overlay.foreground)return false;
    Cockpit c=d.cockpit;
    return c.active && !c.manual && !c.disabled && !c.small && !c.returning && c.goal==0 && c.leaving==0 && c.isAttachedToWindow();
  }
  long currentId(){
    long found=-1;
    for(QueueItem row:nativeRows){
      MediaDescriptionCompat song=row.getDescription();
      if(b.title.contentEquals(song.getTitle()) && (b.artist.isEmpty() || b.artist.contentEquals(song.getSubtitle()))){
        if(found!=-1)return -1;
        found=row.getQueueId();
      }
    }
    return found;
  }
  void invalidate(){
    dirty=true;mode=-1;
    labels=Collections.emptyList();nativeRows=Collections.emptyList();
    b.showQueue(b.sessionQueue);
  }
  void changed(){
    if(usingRows() && currentId()<0)invalidate();
    if(dirty && !b.title.isEmpty())schedule();
  }
  final Runnable scan=this::scanIfReady;
  void scanIfReady(){
    if(dirty && !busy() && ready() && !b.voiceBusy() && !b.title.isEmpty() && b.sessionQueue.size()<=1 &&
        b.screen.cockpit.pendingPlay.isEmpty() && (b.screen.full || b.screen.cockpit.mode!=Cockpit.SEARCH))start(READ,null,(ok,msg)->{});
  }
  void schedule(){b.main.removeCallbacks(scan);b.main.postDelayed(scan,600);}
  void request(){if(dirty && !busy())schedule();}
  // An explicit visit to Queue can use the existing rows immediately. Only
  // refresh an incomplete snapshot after the tab has had a chance to draw.
  boolean requestVisible(){
    if(!dirty || busy() || b.title.isEmpty() || b.sessionQueue.size()>1)return false;
    // start() cancels the scheduled scan only once the host is actually ready.
    scanIfReady();
    return dirty && !busy();
  }
  void cancel(){b.main.removeCallbacks(scan);if(job!=null)job.abort=true;}
  void cancelSelection(){if(job!=null && job.song!=null)job.abort=true;}
  void start(int target,QueueItem song,BiConsumer<Boolean,String> reply){
    if(busy() || !ready() || b.title.isEmpty()){
      reply.accept(false,busy()?"队列正在同步，请稍后再试":"请在飞牛音乐前台操作");return;
    }
    b.main.removeCallbacks(scan);
    job=new Job(target,song,reply);
    if(song==null)job.begin();
    else {
      Job request=job;
      b.beforePlay(request::begin,error->request.finish(false,error));
      b.main.postDelayed(()->{if(job==request && request.started==0)request.finish(false,"车机未确认音源");},3100);
    }
  }
  private static Entry opener(Page p,String title){
    // Require the entire mini player structure, including the current title, transport
    // and a matching unlabelled neighbour. A trailing button on a song row is not enough.
    if(p.has("对话框") || p.editors>1 || title.isEmpty())return null;
    for(Entry control:p.items){
      if(!control.tap() || !(control.label.equals("播放")||control.label.equals("暂停")) || control.rect.centerY()<p.height*.65f)continue;
      int h=control.rect.height(),cy=control.rect.centerY();
      if(h<1 || Math.abs(control.rect.width()-h)>h/4)continue;
      Entry button=null;boolean song=false;
      for(Entry e:p.items){
        if(!e.tap() || Math.abs(e.rect.centerY()-cy)>h/4)continue;
        if(e.rect.right<=control.rect.left && control.rect.left-e.rect.right<h && Arrays.asList(e.label.split("\n")).contains(title))song=true;
        if(e.label.isEmpty() && e.rect.left>=control.rect.right && e.rect.left-control.rect.right<h &&
           e.rect.height()==h && e.rect.width()==control.rect.width())button=e;
      }
      if(song && button!=null)return button;
    }
    return null;
  }
  private static Entry header(Page p){
    if(!p.has("清空") || !p.has("关闭") || !p.has("对话框"))return null;
    for(Entry e:p.items)if(e.tap() && HEADER.matcher(e.label).matches())return e;
    return null;
  }
  private void install(List<Entry> rows){
    List<String> names=new ArrayList<>();for(Entry e:rows)names.add(e.label);
    if(!names.equals(labels)){
      List<QueueItem> next=new ArrayList<>();
      for(Entry e:rows){
        long key=++sequence;
        next.add(new QueueItem(new MediaDescriptionCompat.Builder().setMediaId("fn-local:"+key)
          .setTitle(e.title()).setSubtitle(e.sub()).build(),key));
      }
      nativeRows=Collections.unmodifiableList(next);labels=names;
    }
    if(currentId()<0){invalidate();return;}
    dirty=false;b.showQueue(nativeRows);
  }
  private final class Job implements Runnable {
    final Deck deck=b.screen;
    final Cockpit c=deck.cockpit;
    final String initial=b.id;
    long started,deadline;
    void begin(){
      if(job!=this)return;
      started=SystemClock.elapsedRealtime();deadline=started+9500;
      run();
    }
    // Only verified progress buys more time. A blocked or moving sheet never renews itself.
    void progressed(long now){
      deadline=Math.max(deadline,Math.min(started+21000,now+5000));
    }
    final QueueItem song;
    final BiConsumer<Boolean,String> reply;
    final List<Entry> seen=new ArrayList<>();
    int target,previous=-1,taps,expected=-1,turns,closeId=-1;
    boolean opened,closing,abort,success,selected,atStart;
    String message="未能读取飞牛播放队列";
    long closeBy,confirmBy;
    float previousOffset=Float.NaN,from=Float.NaN;
    int layoutBottom=-1,scrollId,scrollDirection;
    long scrollAt;
    boolean retriedScroll;
    String priorPage="";
    long stableSince;
    boolean rescanned;
    Job(int target,QueueItem song,BiConsumer<Boolean,String> reply){this.target=target;this.song=song;this.reply=reply;}
    void later(int delay){b.main.postDelayed(this,delay);}
    void finish(boolean ok,String msg){
      if(job!=this)return;
      job=null;b.main.removeCallbacks(this);
      if(b.nativeQueue==NativeQueue.this){
        if(b.screen==deck){c.unknownSince=0;c.schedule(50);}
        b.publish();
        if(ok && target>=0 && dirty)schedule();
      }
      if(!ok)EventLog.log("队列",msg);
      reply.accept(ok,msg);
    }
    void close(Page p,boolean ok,String msg){
      success=ok;message=msg;
      Entry close=p.action("关闭");
      if(close!=null && close.id==closeId && header(p)!=null && c.surface.doAction(close,ACTION_CLICK)){
        closing=true;closeBy=SystemClock.elapsedRealtime()+(target==READ && song==null?5000:2200);later(85);
      }else finish(false,"队列页面已变化");
    }
    public void run(){
      if(job!=this)return;
      if(b.nativeQueue!=NativeQueue.this || deck!=b.screen || !c.isAttachedToWindow()){finish(false,"播放会话已变化");return;}
      try{
        Page p=c.surface.snapshot();long now=SystemClock.elapsedRealtime();
        Entry head=header(p);
        if(closing){
          if((head!=null || p.has("对话框") || p.items.isEmpty() || (!selected && opener(p,b.title)==null)) && now<closeBy){later(90);return;}
          if(head!=null || p.has("对话框")){
            finish(false,(success?"":message+" · ")+"队列尚未关闭");return;
          }
          if(selected){
            boolean playing=b.playing() && usingRows() && currentId()==song.getQueueId();
            if(!playing && !abort && now<confirmBy){later(130);return;}
            finish(playing && !abort,playing?"正在播放所选歌曲":"尚未确认所选歌曲");return;
          }
          finish(success && !abort,abort?"操作已取消":message);return;
        }
        if(!opened){
          Entry button=opener(p,b.title);
          if(!ready() || abort || !initial.equals(b.id)){finish(false,"页面已切换");return;}
          if(button==null){
            // Closing the previous sheet invalidates the mini player's semantics until the next layout.
            if(now<deadline-7000){later(140);return;}
            finish(false,"当前页面未提供播放队列");return;
          }
          if(!c.surface.doAction(button,ACTION_CLICK)){finish(false,"队列入口已更新");return;}
          opened=true;later(110);return;
        }
        if(head==null){if(now<deadline && closeId==-1){later(95);return;}finish(false,"飞牛队列未就绪");return;}
        if(closeId==-1){
          closeId=p.named("关闭").id;
          if(now<deadline)progressed(now);
        }
        if(closeId!=p.named("关闭").id){finish(false,"队列窗口已更新");return;}
        if(abort){close(p,false,"队列操作已取消");return;}
        if(!initial.equals(b.id)){close(p,false,"播放曲目已变化");return;}
        if(!ready()){close(p,false,deck.host.hasWindowFocus()?"队列页面已切换":"队列窗口已失去焦点");return;}
        if(now>=deadline){close(p,false,"队列读取超时 · 已读取 "+seen.size()+" 首，翻页 "+turns+" 次");return;}
        if(target==READ && song==null && b.voiceBusy()){close(p,false,"语音搜索优先，已停止队列扫描");return;}
        Matcher m=HEADER.matcher(head.label);if(!m.matches()){close(p,false,message);return;}
        int actual=Arrays.asList(MODES).indexOf(m.group(1)),count=Integer.parseInt(m.group(2));
        if(actual==previous){later(85);return;}
        mode=actual;
        if(target==CYCLE)target=((mode==3?0:mode)+1)%3;
        if(target>=0){
          if(mode==target){close(p,true,"已"+MODES[mode]);return;}
          if(taps>=3 || !c.surface.doAction(head,ACTION_CLICK)){close(p,false,"未能确认播放模式");return;}
          if(mode==2 || mode==1){invalidate();mode=actual;}
          taps++;previous=mode;later(95);return;
        }
        if(expected<0){
          expected=count;
          // Budget extra time only for a verified multi-track scan. Never
          // extend a play/skip command or renew time on repeated frames.
          if(song==null && count>1 && count<=100)deadline=Math.max(deadline,started+15000);
        }
        if(count!=expected || (song!=null && (!usingRows() || count!=labels.size() || !nativeRows.contains(song)))){close(p,false,"队列已更新");return;}
        if(count>100){close(p,false,"当前队列超过车机同步上限");return;}
        readRows(p);
      }catch(ReflectiveOperationException|RuntimeException ex){finish(false,"无法确认飞牛队列状态");}
    }
    void scroll(Page p,int direction){
      if(p.songList==null || ++turns>32 || !c.surface.doAction(p.songList,direction)){close(p,false,"无法确认完整队列");return;}
      from=p.listOffset;scrollAt=SystemClock.elapsedRealtime();scrollId=p.songList.id;
      scrollDirection=direction;retriedScroll=false;previousOffset=Float.NaN;later(280);
    }
    // Acknowledging a scroll action is different from rendering the next page.
    // Keep the same request pending across slow frames and transient layouts.
    boolean waitingForScroll(Page p){
      if(Float.isNaN(from))return false;
      if(p.songList==null)return true;
      float distance=scrollDirection==ACTION_SCROLL_FORWARD?p.listOffset-from:from-p.listOffset;
      if(distance>=1)return false;
      if(!retriedScroll && SystemClock.elapsedRealtime()-scrollAt>=3500 &&
          p.songList.id==scrollId && Math.abs(distance)<1){
        retriedScroll=true;
        if(!c.surface.doAction(p.songList,scrollDirection)){
          close(p,false,"队列翻页未确认");return true;
        }
      }
      return true;
    }
    void readRows(Page p){
      // The sheet slides into place while the inner scroll offset is already zero.
      // Wait for the header to settle too, so clipped rows are not skipped on the first page.
      int bottom=header(p).rect.bottom;
      if(layoutBottom!=bottom || Float.isNaN(previousOffset) || Math.abs(previousOffset-p.listOffset)>.5f){
        layoutBottom=bottom;previousOffset=p.listOffset;priorPage="";
      }
      if(waitingForScroll(p)){
        priorPage="";
        if(job==this && !closing)later(130);
        return;
      }
      List<Entry> page=new ArrayList<>();
      StringBuilder frame=new StringBuilder();
      for(Entry e:p.items)if(e.tap() && e.label.contains("\n") && !e.title().isEmpty() && e.rect.width()>p.width*.55f){
        if(p.songList!=null && !android.graphics.Rect.intersects(e.rect,p.songList.rect))continue;
        page.add(e);frame.append(e.id).append('/').append(e.rect.top).append(':').append(e.label).append('\u0001');
      }
      if(page.isEmpty() || (page.size()<expected && p.songList==null)){later(110);return;}
      // Flutter may scroll to the active song *after* the modal finishes entering.
      // The header position alone cannot distinguish this from a new play queue.
      String key=frame.toString();long now=SystemClock.elapsedRealtime();
      if(!key.equals(priorPage)){priorPage=key;stableSince=now;later(120);return;}
      if(now-stableSince<(atStart?90:205)){later(100);return;}
      // A page is stable only after the header, offset, row identities and bounds all agree.
      if(!Float.isNaN(from) && (atStart ? p.listOffset>from+1 : p.listOffset<from-1))progressed(now);
      from=Float.NaN;
      if(!atStart){
        if(p.listOffset>1){scroll(p,ACTION_SCROLL_BACKWARD);return;}
        atStart=true;progressed(now);
      }
      // Match the overlap by node AND label. Never guess missing positions or collapse duplicates.
      int overlap=Math.min(seen.size(),page.size());
      outer:for(;overlap>0;overlap--){
        for(int i=0;i<overlap;i++){
          Entry a=seen.get(seen.size()-overlap+i),z=page.get(i);
          if(a.id!=z.id || !a.label.equals(z.label))continue outer;
        }
        break;
      }
      int start=seen.size()-overlap;
      seen.addAll(page.subList(overlap,page.size()));
      if(seen.size()>expected){close(p,false,"队列位置已变化");return;}
      if(song!=null){
        int pos=nativeRows.indexOf(song);
        for(int i=0;i<seen.size();i++)if(!labels.get(i).equals(seen.get(i).label)){
          if(!rescanned){
            rescanned=true;seen.clear();atStart=false;layoutBottom=-1;priorPage="";
            EventLog.log("队列","重新核对首行与曲序 · 位置 "+i+" · 偏移 "+Math.round(p.listOffset));later(120);return;
          }
          invalidate();close(p,false,"队列已变化，请重新选择");return;
        }
        if(pos>=start && pos<seen.size()){
          if(Collections.frequency(labels,labels.get(pos))!=1){close(p,false,"队列中存在同名同歌手歌曲");return;}
          if(currentId()==song.getQueueId()){
            if(!b.playing())b.controls.play();selected=true;
          }else{
            selected=c.surface.doAction(page.get(pos-start),ACTION_CLICK);
          }
          confirmBy=SystemClock.elapsedRealtime()+12000;
          close(p,selected,"未能选中该歌曲");return;
        }
      }else if(seen.size()==expected && (p.songList==null || p.listOffset>=p.listEnd-1)){
        install(seen);close(p,usingRows(),usingRows()?"队列已同步":"当前歌曲未匹配");return;
      }
      if(p.songList==null || p.listOffset>=p.listEnd-1){
        if(!rescanned && song==null && seen.size()<expected){
          rescanned=true;seen.clear();atStart=false;layoutBottom=-1;later(130);return;
        }
        close(p,false,"队列条目不完整 "+seen.size()+"/"+expected);return;
      }
      scroll(p,ACTION_SCROLL_FORWARD);
    }
  }
}
