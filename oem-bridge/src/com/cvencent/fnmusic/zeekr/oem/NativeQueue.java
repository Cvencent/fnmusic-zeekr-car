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
  static final int CYCLE=4, CYCLE_UI=5, READ=-1;
  private static final Pattern HEADER=Pattern.compile("^(列表循环|单曲循环|随机播放|顺序播放)\\s*·\\s*([1-9][0-9]{0,6})$");
  final OemBridge b;
  int mode=-1;
  // Do not recycle local selection keys on a media-session reconnect.
  private static long sequence=1L<<32;
  private Visit visit;
  private List<String> labels=Collections.emptyList();
  private List<QueueItem> nativeRows=Collections.emptyList();
  private Job job;
  private boolean dirty=true;
  NativeQueue(OemBridge bridge){b=bridge;}
  boolean busy(){return job!=null;}
  boolean usingRows(){return !nativeRows.isEmpty() && b.queue==nativeRows;}
  boolean ready(){
    Deck d=b.screen;
    if(d==null || d.cockpit==null || !d.host.hasWindowFocus() || !b.foreground)return false;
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
    visit=null;dirty=true;mode=-1;
    labels=Collections.emptyList();nativeRows=Collections.emptyList();
    b.showQueue(b.sessionQueue);
  }
  void changed(){
    visit=null;
    if(usingRows() && currentId()<0)invalidate();
    if(dirty && !b.title.isEmpty())schedule();
  }
  final Runnable scan=this::scanIfReady;
  void scanIfReady(){
    if(dirty && !busy() && ready() && !b.screen.originalWide() && !b.voiceBusy() && !b.title.isEmpty() && b.sessionQueue.size()<=1 &&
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
  void cancel(){visit=null;b.main.removeCallbacks(scan);if(job!=null)job.abort=true;}
  void cancelSelection(){if(job!=null && job.song!=null)job.abort=true;}
  void start(int target,QueueItem song,BiConsumer<Boolean,String> reply){
    if(busy() || !ready() || b.title.isEmpty()){
      reply.accept(false,busy()?"队列正在同步，请稍后再试":"请在飞牛音乐前台操作");return;
    }
    if(b.screen.originalWide() && target==READ && song==null){
      reply.accept(false,"请打开飞牛播放队列");return;
    }
    if(song!=null && (!usingRows() || !nativeRows.contains(song) || currentId()<0)){
      reply.accept(false,"队列已更新，请重新选择");return;
    }
    visit=null;b.main.removeCallbacks(scan);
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
        // Flutter rounds each edge independently. At 200 dpi the two 28 dp
        // controls can be 36 and 35 pixels wide on the same row.
        if(e.label.isEmpty() && e.rect.left>=control.rect.right && e.rect.left-control.rect.right<h &&
           Math.abs(e.rect.height()-h)<=1 && Math.abs(e.rect.width()-control.rect.width())<=1){
          if(button!=null)return null;
          button=e;
        }
      }
      if(song && button!=null)return button;
    }
    return null;
  }
  private static Entry header(Page p){
    if(!p.has("清空") || !p.has("关闭") || !p.has("对话框"))return null;
    Entry found=null;int dialogs=0,closes=0,clears=0;
    for(Entry e:p.items){
      if(e.label.equals("对话框"))dialogs++;
      if(e.label.equals("关闭"))closes++;
      if(e.label.equals("清空"))clears++;
      if(e.tap() && HEADER.matcher(e.label).matches()){
        if(found!=null)return null;
        found=e;
      }
    }
    return dialogs==1 && closes==1 && clears==1?found:null;
  }
  // Passive snapshots only. Flutter exposes neither a queue revision nor absolute row indices.
  // Start at the top and require a contiguous suffix of the previous page on every advance.
  private static final class Visit {
    final List<?> identity;
    final List<Entry> seen=new ArrayList<>();
    final Set<Integer> ids=new HashSet<>();
    final Set<List<String>> songs=new HashSet<>();
    int first;
    float offset;
    long last,observedAt,completeAt,fastUntil;
    Visit(List<?> identity){this.identity=identity;}
    boolean append(List<Entry> rows,float position,int expected,boolean end){
      int start=first;
      if(!seen.isEmpty()){
        // Flutter's overscroll stretch can reveal an extra clipped row at the
        // top while settling at the same end offset. Only accept an already
        // complete suffix, with every id and label checked again below.
        if(end && seen.size()==expected && Math.abs(position-offset)<=1){
          start=expected-rows.size();
          if(start<0 || seen.get(start).id!=rows.get(0).id)return false;
        }else if(position<offset)return false;
        while(start<seen.size() && seen.get(start).id!=rows.get(0).id)start++;
        if(start==seen.size() || start+rows.size()<seen.size())return false;
      }
      if(start+rows.size()>expected)return false;
      for(int i=0;i<rows.size();i++){
        Entry row=rows.get(i);
        if(start+i<seen.size()){
          Entry old=seen.get(start+i);
          if(old.id!=row.id || !old.label.equals(row.label))return false;
        }else{
          if(!ids.add(row.id) || !songs.add(Arrays.asList(row.title(),row.sub())))return false;
          seen.add(row);
        }
      }
      if(start!=first || offset!=position)completeAt=0;
      first=start;offset=position;return true;
    }
  }
  // The normal wide-screen poll is 1.3 s apart. Request another host observation
  // after its watch has rescheduled itself, only during a short scroll/settle window.
  private final Runnable sample=this::sampleIfVisible;
  private void sampleIfVisible(){
    if(visit!=null && b.nativeQueue==this && ready() && b.screen.originalWide() && !busy() && !b.voiceBusy())
      b.screen.cockpit.schedule(0);
  }
  void observeOpenSheet(Page p){
    b.main.removeCallbacks(sample);
    Entry h=header(p);
    if(h==null || busy() || b.title.isEmpty() || b.sessionQueue.size()>1 || !ready() || !b.screen.originalWide()){
      visit=null;return;
    }
    Matcher m=HEADER.matcher(h.label);if(!m.matches()){visit=null;return;}
    int expected=Integer.parseInt(m.group(2)),actual=Arrays.asList(MODES).indexOf(m.group(1));
    if(usingRows() && (expected!=labels.size() || actual!=mode || currentId()<0))invalidate();
    if(expected>100 || p.songList==null || !Float.isFinite(p.listOffset) || !Float.isFinite(p.listEnd) ||
        p.listEnd<0 || p.listOffset<0 || p.listOffset>p.listEnd+1){visit=null;return;}
    long now=SystemClock.elapsedRealtime();
    boolean top=p.listOffset<=1,end=p.listOffset>=p.listEnd-1;
    // Flutter revises scrollExtentMax as the last child is laid out. Bind the
    // visit to the actual sheet, list and track, even on a frame without rows.
    List<?> identity=Arrays.asList(b.screen,b.id,b.title,b.artist,h.id,h.label,p.named("关闭").id,
        p.named("清空").id,p.named("对话框").id,p.songList.id,p.width,p.height);
    // A slow drag can suppress tap actions for several seconds. Keep a bounded
    // grace period only while the same sheet is still observed. The next usable
    // frame must overlap the last accepted rows by both node ID and full label.
    if(visit!=null && (!visit.identity.equals(identity) || now-visit.observedAt>3000
        || now-visit.last>12000 || (top && visit.offset>1)))visit=null;
    if(visit!=null)visit.observedAt=now;

    ArrayList<Entry> rows=new ArrayList<>();
    ArrayList<String> visible=new ArrayList<>();
    boolean missingTap=false;
    for(Entry row:p.items)if(!row.edit && row.label.contains("\n") &&
        p.songList.rect.contains(row.rect) && !row.rect.isEmpty()){
      if(!row.tap()){missingTap=true;continue;}
      if(row.title().isEmpty() || row.sub().isEmpty() ||
          (!rows.isEmpty() && rows.get(rows.size()-1).rect.bottom>row.rect.top)){
        visit=null;return;
      }
      rows.add(row);visible.add(row.label);
    }
    // Flutter can suppress all or some tap actions while dragging. A missing
    // frame cannot extend the visit, confirm the end, or contribute any rows.
    if(rows.isEmpty() || missingTap){
      if(visit!=null){visit.completeAt=0;b.main.postDelayed(sample,160);}
      return;
    }
    if(usingRows()){
      int at=Collections.indexOfSubList(labels,visible);
      if(at<0 || (top && at!=0) || (end && at+rows.size()!=expected))invalidate();
    }
    if(visit==null && top)visit=new Visit(identity);
    if(visit==null)return;
    if(visit.seen.isEmpty() || visit.offset!=p.listOffset)visit.fastUntil=now+1200;
    visit.observedAt=visit.last=now;
    if(!visit.append(rows,p.listOffset,expected,end)){visit=null;return;}
    if(!end || visit.seen.size()!=expected){
      visit.completeAt=0;
      if(now<visit.fastUntil)b.main.postDelayed(sample,160);
      return;
    }
    if(usingRows() && mode==actual && labels.size()==expected && !dirty){
      int i=0;
      while(i<expected && labels.get(i).equals(visit.seen.get(i).label))i++;
      if(i==expected)return;
    }
    // Confirm a multi-page result on another poll at the same end position.
    if(p.listEnd>1){
      if(visit.completeAt==0)visit.completeAt=now;
      if(now-visit.completeAt<100){b.main.postDelayed(sample,160);return;}
    }
    mode=actual;install(visit.seen);
    // Unlike a queue job, a passive visit has no finish() to publish the new
    // active item id. Do not wait for the next lyric or metadata callback.
    if(usingRows())b.publish();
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
      if(job!=this || started!=0)return;
      started=SystemClock.elapsedRealtime();deadline=started+9500;
      run();
    }
    // Only verified progress buys more time. Repeated frames cannot renew a deadline.
    void progressed(long now){
      deadline=Math.max(deadline,Math.min(started+21000,now+5000));
    }
    final QueueItem song;
    final BiConsumer<Boolean,String> reply;
    final List<Entry> seen=new ArrayList<>();
    int target,previous=-1,taps,expected=-1,turns,closeId=-1;
    boolean opened,closing,abort,success,selected,atStart,borrowed;
    int borrowedHeader,borrowedList;
    final int initialMode=mode;
    String message="未能读取飞牛播放队列";
    long closeBy,confirmBy;
    float previousOffset=Float.NaN,from=Float.NaN;
    int layoutBottom=-1,scrollId,scrollDirection;
    long scrollAt;
    boolean retriedScroll,scrollMoved;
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
      if(borrowed){finish(ok,msg);return;}
      success=ok;message=msg;
      Entry close=p.action("关闭");
      if(close!=null && close.id==closeId && header(p)!=null && c.surface.doAction(p,close,ACTION_CLICK)){
        // Closing is passive. Give the host animation the same grace as a queue
        // read after a verified mode change, without clicking Close or Mode again.
        closing=true;closeBy=SystemClock.elapsedRealtime()+(song==null?5000:2200);later(85);
      }else finish(false,"队列页面已变化");
    }
    public void run(){
      if(job!=this)return;
      if(b.nativeQueue!=NativeQueue.this || deck!=b.screen || !c.isAttachedToWindow()){finish(false,"播放会话已变化");return;}
      try{
        Page p=c.surface.snapshot();long now=SystemClock.elapsedRealtime();
        Entry head=header(p);
        // Selection may dismiss the sheet itself. Never replay the row or
        // click a stale close button while waiting for playback confirmation.
        if(selected && borrowed){
          boolean playing=b.playing() && usingRows() && currentId()==song.getQueueId();
          if(!playing && !abort && now<confirmBy){later(130);return;}
          finish(playing && !abort,abort?"操作已取消":playing?"正在播放所选歌曲":"尚未确认所选歌曲");return;
        }
        if(selected && !closing){
          if(head!=null){close(p,true,"");return;}
          if(closeBy==0)closeBy=now+2200;
          if((p.has("对话框") || p.items.isEmpty()) && now<closeBy){later(90);return;}
          closing=true;
        }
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
        if(deck.originalWide()){
          if(target==READ && song==null){finish(false,"已停止后台队列扫描");return;}
          if(p.editors!=0 || b.voiceBusy() || !c.pendingPlay.isEmpty() || (head==null && p.has("对话框") && !opened)){
            finish(false,"请先结束输入或关闭其他弹窗");return;
          }
          if(!opened && head!=null){
            borrowed=opened=true;borrowedHeader=head.id;
            borrowedList=p.songList==null?-1:p.songList.id;
          }
        }
        if(borrowed && (head==null || head.id!=borrowedHeader || !deck.originalWide() ||
            (song!=null && (p.songList==null || borrowedList!=p.songList.id)))){
          finish(false,"请保持原版队列打开并稍后重试");return;
        }
        if(!opened){
          // A deferred read can become redundant while waiting for the mini player.
          if(target==READ && song==null && (!dirty || b.sessionQueue.size()>1)){
            finish(true,"队列已同步");return;
          }
          if(target==READ && song==null && (b.voiceBusy() || !c.pendingPlay.isEmpty())){
            finish(false,"点歌优先，已停止队列扫描");return;
          }
          Entry button=opener(p,b.title);
          if(!ready() || abort || !initial.equals(b.id)){finish(false,"页面已切换");return;}
          if(button==null){
            // Closing the previous sheet invalidates the mini player's semantics until the next layout.
            if(now<deadline-7000){later(140);return;}
            finish(false,"当前页面未提供播放队列");return;
          }
          if(!c.surface.doAction(p,button,ACTION_CLICK)){finish(false,"队列入口已更新");return;}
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
        if(song!=null && (actual!=initialMode || currentId()<0 || count!=labels.size())){
          invalidate();close(p,false,"队列已更新，请重新选择");return;
        }
        if(actual==previous){later(85);return;}
        mode=actual;
        // Resolve once from the live sheet, even if the cached mode was unknown.
        if(target==CYCLE_UI)target=(actual+1)%MODES.length;
        else if(target==CYCLE)target=((mode==3?0:mode)+1)%3;
        if(target>=0){
          if(mode==target){close(p,true,"已"+MODES[mode]);return;}
          if(taps>=3 || !c.surface.doAction(p,head,ACTION_CLICK)){close(p,false,"未能确认播放模式");return;}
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
      if(p.songList==null || ++turns>32 || !c.surface.doAction(p,p.songList,direction)){close(p,false,"无法确认完整队列");return;}
      from=p.listOffset;scrollAt=SystemClock.elapsedRealtime();scrollId=p.songList.id;
      scrollDirection=direction;retriedScroll=scrollMoved=false;previousOffset=Float.NaN;later(180);
    }
    // Acknowledging a scroll action is different from rendering the next page.
    // Keep the same request pending across slow frames and transient layouts.
    boolean waitingForScroll(Page p){
      if(Float.isNaN(from))return false;
      if(p.songList==null)return true;
      float distance=scrollDirection==ACTION_SCROLL_FORWARD?p.listOffset-from:from-p.listOffset;
      if(distance>=1){
        // Scrolling from the tail can take longer than opening the sheet. Only
        // the first verified move of this list buys time for row stabilization.
        if(!scrollMoved && p.songList.id==scrollId){
          scrollMoved=true;progressed(SystemClock.elapsedRealtime());
        }
        return false;
      }
      if(!retriedScroll && SystemClock.elapsedRealtime()-scrollAt>=3500 &&
          p.songList.id==scrollId && Math.abs(distance)<1){
        retriedScroll=true;
        if(!c.surface.doAction(p,p.songList,scrollDirection)){
          close(p,false,"队列翻页未确认");return true;
        }
      }
      return true;
    }
    void select(Page p,Entry row,int pos){
      if(!labels.get(pos).equals(row.label) || Collections.frequency(labels,row.label)!=1){
        close(p,false,"队列歌曲无法唯一匹配");return;
      }
      if(currentId()==song.getQueueId()){
        if(b.state!=null && b.state.getState()==android.support.v4.media.session.PlaybackStateCompat.STATE_PAUSED)b.controls.play();
        selected=true;
      }else selected=c.surface.doAction(p,row,ACTION_CLICK);
      confirmBy=SystemClock.elapsedRealtime()+12000;
      if(selected)later(280);
      else close(p,false,"未能选中该歌曲");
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
      for(Entry e:p.items)if(e.tap() && !e.edit && e.label.contains("\n") && !e.title().isEmpty() &&
          (borrowed ? p.songList.rect.contains(e.rect) && !e.sub().isEmpty() : e.rect.width()>p.width*.55f)){
        if(p.songList!=null && !android.graphics.Rect.intersects(e.rect,p.songList.rect))continue;
        page.add(e);frame.append(e.id).append('/').append(e.rect.top).append(':').append(e.label).append('\u0001');
      }
      if(page.isEmpty() || (page.size()<expected && p.songList==null)){later(110);return;}
      // Flutter may scroll to the active song *after* the modal finishes entering.
      // The header position alone cannot distinguish this from a new play queue.
      String key=frame.toString();long now=SystemClock.elapsedRealtime();
      if(!key.equals(priorPage)){priorPage=key;stableSince=now;later(120);return;}
      if(now-stableSince<(atStart?90:205)){later(100);return;}
      // A selection can already be visible on the last page of a long queue.
      // Require the entire visible suffix and unique target, not just a title.
      if(!borrowed && song!=null && p.songList!=null && p.listOffset>1 && Math.abs(p.listOffset-p.listEnd)<=1){
        int start=expected-page.size(),pos=nativeRows.indexOf(song);
        boolean suffix=start>=0 && pos>=start && pos<expected;
        for(int i=0;suffix && i<page.size();i++)suffix=labels.get(start+i).equals(page.get(i).label);
        if(suffix && p.songList.rect.contains(page.get(pos-start).rect)){
          select(p,page.get(pos-start),pos);return;
        }
      }
      if(borrowed){
        // The user owns this window. Never navigate it to expose a requested row.
        ArrayList<String> visible=new ArrayList<>();
        for(Entry row:page)visible.add(row.label);
        int start=Collections.indexOfSubList(labels,visible),pos=nativeRows.indexOf(song);
        if(start<0 || start!=Collections.lastIndexOfSubList(labels,visible) ||
            (p.listOffset<=1 && start!=0) || (p.listOffset>=p.listEnd-1 && start+page.size()!=expected)){
          invalidate();finish(false,"队列已变化，请重新选择");return;
        }
        if(pos<start || pos>=start+page.size()){
          finish(false,"请将所选歌曲滚动到可见区域后重试");return;
        }
        select(p,page.get(pos-start),pos);return;
      }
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
          select(p,page.get(pos-start),pos);return;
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
