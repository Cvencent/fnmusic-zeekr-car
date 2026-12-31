package com.cvencent.fnmusic.zeekr.oem;

import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import com.cvencent.fnmusic.zeekr.oem.MusicSurface.Entry;
import com.cvencent.fnmusic.zeekr.oem.MusicSurface.Page;
import java.util.function.Function;
import java.util.function.Predicate;

/** Run separately on a landscape test AVD signed in to library_fixture.py only. */
final class WideControlsChecks {
  private final DriveChecks t;
  private OemBridge b;
  private Deck d;
  private final int[] point=new int[2];
  private WideControlsChecks(DriveChecks checks){t=checks;}

  static void run(DriveChecks t)throws Exception{
    if(!Build.HARDWARE.matches("ranchu|goldfish"))throw new AssertionError("emulator only");
    new WideControlsChecks(t).exercise();
  }

  // Use the normal Flutter and car UI with the real fixture stream. The
  // synthetic center accepts cards but switches independently of owner reads.
  static void source(DriveChecks t)throws Exception{
    WideControlsChecks check=new WideControlsChecks(t);
    check.sourceHandoff();
  }
  private void sourceHandoff()throws Exception{
    t.expect("source home",()->{
      b=OemBridge.live;d=b==null?null:b.screen;
      return t.center.registered && page(p->p.home() && track(p,"暮色公路")!=null && track(p,"海岸线")!=null);
    });
    if(t.center.requests!=0)throw new AssertionError("idle claim on open");
    t.center.acceptForeignCard=true;t.center.keepOther=true;
    rail("更多");menu("切到飞牛音源");
    t.expect("foreign card accepted, no play",()->t.center.requests==1 && t.center.published>0 && t.center.selectedCards==0
        && b.playbackReport().contains("其他音源") && !b.playing());
    t.center.owner="com.trim.music";
    t.expect("manual transfer refreshed paused card",()->t.center.selectedCards==1 && t.center.requests==1 && !b.playing());
    // The Binder status changes before the asynchronous loss callback reaches the player.
    int[] serial=new int[1];
    t.runOnMainSync(()->serial[0]=b.playGeneration());
    t.center.other();
    t.expect("user selected another app",()->b.playGeneration()!=serial[0] && !b.playing() && !b.loading() && b.playbackReport().contains("切换到其他"));
    t.center.keepOther=false;
    String title="暮色公路".equals(b.title)?"海岸线":"暮色公路";
    t.runOnMainSync(()->serial[0]=b.playGeneration());
    flutter(title,p->track(p,title));
    t.expect("stock tap observed",()->b.playGeneration()!=serial[0]);
    t.expect("stock tap selected FN",()->t.center.requests==2 && "com.trim.music".equals(t.center.owner));
    t.expect("stock tap reclaims source",()->b.playing() && title.equals(b.title) && b.position()>1000 && t.center.requests==2
        && title.equals(t.center.title) && b.playbackReport().contains("当前音源为飞牛"));
    t.runOnMainSync(()->serial[0]=b.playGeneration());
    t.center.other();
    t.expect("takeover pauses real playback",()->b.playGeneration()!=serial[0] && !b.playing() && !b.loading() && b.playbackReport().contains("切换到其他"));
    rail("更多");menu("大按钮布局");
    String next=title.equals("暮色公路")?"海岸线":"暮色公路";
    t.expect("large home target",()->{
      View row=t.lookup(d.cockpit,next);
      return d.cockpit.isShown() && d.cockpit.mode==Cockpit.HOME && row!=null && target(row,row.getWidth()/2,row.getHeight()/2);
    });
    tap();
    t.expect("large tap reclaims source",()->b.playing() && next.equals(b.title) && b.position()>1000 && t.center.requests==3
        && next.equals(t.center.title) && b.playbackReport().contains("当前音源为飞牛"));
    t.runOnMainSync(()->{d.diagnostics();t.result.append(b.playbackReport()).append('\n');});
    t.expect("diagnostic details visible",()->{
      if(d.menu==null || !d.menu.isShowing() || d.menu.rows.getChildCount()<2)return false;
      boolean confirmed=false;
      for(int i=0;i<d.menu.rows.getChildCount();i++){
        View row=d.menu.rows.getChildAt(i);
        if(!(row instanceof android.widget.TextView) || row.isClickable())return false;
        confirmed|=((android.widget.TextView)row).getText().toString().contains("本次查询 飞牛");
      }
      return confirmed;
    });
    if(t.center.requests!=3 || !b.playing())throw new AssertionError("diagnosis changed playback");
    t.shot("source-diagnostics");
    t.runOnMainSync(()->{d.menu.dismiss();b.pausePlayback();});
  }

  static void actions(DriveChecks t)throws Exception{
    if(!Build.HARDWARE.matches("ranchu|goldfish"))throw new AssertionError("emulator only");
    new WideControlsChecks(t).stockActions();
  }
  private void stockActions()throws Exception{
    t.expect("stock actions fixture home",()->{
      b=OemBridge.live;d=b==null?null:b.screen;
      return t.center.registered && page(p->p.home() && track(p,"暮色公路")!=null && track(p,"海岸线")!=null);
    });
    flutter("媒体库",p->p.home()?p.action("媒体库"):null);
    shuffleCollection("全部专辑","沿海日记",0);
    shuffleCollection("歌单","沿海自驾",1);
    flutter("首页",p->p.library()?p.action("首页"):null);
    t.expect("home with roam",()->page(p->p.home() && p.action("漫游")!=null));
    SystemClock.sleep(500);
    t.expect("mode and browsing stay paused on other source",()->!b.playing() && !b.loading()
        && t.center.requests==2 && "another.app".equals(t.center.owner));
    flutter("漫游",p->p.home()?p.action("漫游"):null);
    t.expect("roam claims source",()->t.center.requests==3 && "com.trim.music".equals(t.center.owner));
    SystemClock.sleep(1200);
    if(t.center.requests!=3)throw new AssertionError("duplicate roam claim");
    t.result.append("roam requests=1 (fixture checks source only)\n");
    t.center.other();
  }
  private void changeMode()throws Exception{
    // The tab bar collapses the player to artwork. Open the queue on the detail page.
    flutter("队列",p->{
      Entry play=mini(p,"播放");if(play==null)return null;
      Rect r=play.rect;
      for(Entry e:p.items)if(e.tap() && e.label.isEmpty() && e.rect.left>=r.right && e.rect.left-r.right<r.height()
          && Math.abs(e.rect.centerY()-r.centerY())<r.height()/3 && e.rect.width()==r.width() && e.rect.height()==r.height())return e;
      return null;
    });
    t.expect("stock shuffle mode",()->queueTarget("随机播放",false));
    SystemClock.sleep(450);
    t.expect("settled queue header",()->queueTarget("随机播放",false));tap();
    t.expect("mode changed",()->queueTarget("列表循环|单曲循环|顺序播放",true));tap();
    t.expect("queue closed",()->page(p->!p.tabs() && p.collectionAction("播放")!=null && mini(p,"播放")!=null));
    if(t.center.requests!=2 || b.playing())throw new AssertionError("mode change claimed source");
  }
  private boolean queueTarget(String modes,boolean close){
    if(!wide())return false;
    try{
      Page p=d.cockpit.surface.snapshot();
      if(!p.has("对话框") || !p.has("清空") || !p.has("关闭"))return false;
      for(Entry e:p.items)if(e.tap() && e.label.matches("("+modes+")\\s*·\\s*16")){
        if(!close)return target(MusicSurface.find(d.flutter),e.rect.centerX(),e.rect.centerY());
        // Flutter reports the whole dismissible backdrop as Close. Its center
        // overlaps a track, so tap the exposed area above the queue instead.
        Entry backdrop=p.action("关闭");
        int x=e.rect.centerX(),y=e.rect.top/2;
        return backdrop!=null && backdrop.tap() && backdrop.rect.contains(x,y) && y>0 && y<e.rect.top-e.rect.height()
            && target(MusicSurface.find(d.flutter),x,y);
      }
    }catch(ReflectiveOperationException|RuntimeException unavailable){return false;}
    return false;
  }
  private void shuffleCollection(String category,String name,int before)throws Exception{
    flutter(category,p->p.library()?p.action(category):null);
    t.expect(category+" list",()->page(p->!p.tabs() && track(p,name)!=null));
    SystemClock.sleep(450);
    flutter(name,p->!p.tabs()?track(p,name):null);
    t.expect(name+" play and shuffle",()->page(p->!p.tabs() && p.collectionAction("播放")!=null));
    SystemClock.sleep(450);
    if(t.center.requests!=before)throw new AssertionError("browse claimed source: "+name);
    flutter(name+" 随机",p->p.collectionAction("播放")!=null?p.collectionAction("随机"):null);
    t.expect(name+" shuffle claims once and plays",()->t.center.requests==before+1 && b.playing() && b.position()>1000
        && !b.title.isEmpty() && b.title.equals(t.center.title) && "com.trim.music".equals(t.center.owner));
    t.center.other();
    t.expect(name+" takeover pauses",()->!b.playing() && !b.loading() && page(p->mini(p,"播放")!=null));
    if(category.equals("歌单"))changeMode();
    rail("返回");
    t.expect(category+" list restored",()->page(p->!p.tabs() && p.collectionAction("播放")==null && track(p,name)!=null));
    SystemClock.sleep(450);rail("返回");
    t.expect(category+" back to library",()->page(Page::library));
  }

  private boolean wide(){
    return d!=null && d.originalWide() && d.original!=null && d.original.isShown()
        && d.original.getWidth()>0 && d.original.getRight()<=d.flutter.getLeft()
        && d.flutter.isShown() && d.host.hasWindowFocus() && d.menu==null;
  }
  private boolean page(Predicate<Page> ready){
    if(!wide())return false;
    try{
      Page p=d.cockpit.surface.snapshot();
      return p.width>p.height && p.editors==0 && !p.has("对话框") && ready.test(p);
    }catch(ReflectiveOperationException|RuntimeException unavailable){return false;}
  }
  private static Entry track(Page p,String title){
    for(Entry e:p.items)if(e.tap() && !e.edit && e.rect.centerY()<p.height*.78
        && (e.title().equals(title) || e.label.contains("\n"+title+"\n")))return e;
    return null;
  }
  private static Entry mini(Page p,String label){
    for(Entry e:p.items)if(e.tap() && label.equals(e.label) && e.rect.centerY()>p.height*.65)return e;
    return null;
  }
  private View key(String label){
    View text=t.lookup(d.original,label);
    if(text!=null)return text;
    for(int i=0;i<d.original.getChildCount();i++){
      View v=d.original.getChildAt(i);
      if(label.equals(v.getContentDescription()))return v;
    }
    return null;
  }
  private boolean target(View v,int x,int y){
    Rect visible=new Rect();
    if(v==null || !v.isShown() || !v.isEnabled() || !v.hasWindowFocus() || !v.getGlobalVisibleRect(visible))return false;
    v.getLocationInWindow(point);if(!visible.contains(point[0]+x,point[1]+y))return false;
    v.getLocationOnScreen(point);point[0]+=x;point[1]+=y;return true;
  }
  private void tap(){
    long start=SystemClock.uptimeMillis();
    for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
      if(action==MotionEvent.ACTION_UP)SystemClock.sleep(55);
      MotionEvent event=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,point[0],point[1],0);
      event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
      try{t.sendPointerSync(event);}finally{event.recycle();}
    }
  }
  static void tapRail(DriveChecks t, Deck deck, String label)throws Exception{
    WideControlsChecks check=new WideControlsChecks(t);
    check.d=deck;check.b=deck.b;check.rail(label);
  }
  private void rail(String label)throws Exception{
    t.expect("rail "+label,()->{
      if(!wide())return false;
      View v=key(label);
      return v!=null && v.isClickable() && target(v,v.getWidth()/2,v.getHeight()/2);
    });
    tap();
  }
  private void flutter(String label,Function<Page,Entry> choose)throws Exception{
    t.expect("Flutter "+label,()->page(p->{
      Entry e=choose.apply(p);
      return e!=null && e.tap() && !e.edit && target(MusicSurface.find(d.flutter),e.rect.centerX(),e.rect.centerY());
    }));
    tap();
  }
  private void menu(String label)throws Exception{
    // A short screen can put a menu row below the scroll fold.
    t.expect("menu "+label,()->{
      if(d.menu==null || !d.menu.isShowing())return false;
      View text=t.lookup(d.menu.panel,label);
      return text!=null && ((View)text.getParent()).performClick();
    });
  }
  private void playing(String title)throws Exception{
    t.expect("playing "+title,()->title.equals(b.title) && b.playing() && wide() && key("暂停")!=null
        && page(p->mini(p,"暂停")!=null));
  }
  private void paused(String title)throws Exception{
    t.expect("paused "+title,()->title.equals(b.title) && !b.playing() && !b.loading() && wide()
        && key("播放")!=null && page(p->mini(p,"播放")!=null));
  }
  // End-to-end tab readiness, not a frame-rate estimate. Use the same host,
  // pointer injection, semantic state and probes for both layouts. Exclude
  // layout changes and one warm-up round in each layout from the medians.
  static void compare(DriveChecks t)throws Exception{
    WideControlsChecks check=new WideControlsChecks(t);
    t.expect("comparison fixture home",()->{
      check.b=OemBridge.live;check.d=check.b==null?null:check.b.screen;
      return check.page(p->p.home() && track(p,"暮色公路")!=null);
    });
    check.laps(false);
    check.rail("更多");check.menu("大按钮布局");
    t.expect("comparison large home",()->check.tabReady(true,false));
    check.laps(true);
  }
  private boolean tabReady(boolean large,boolean library){
    Cockpit c=d.cockpit;
    if(large){
      if(!c.isShown() || c.goal!=0 || c.leaving!=0 || c.preview!=0 || d.menu!=null
          || c.mode!=(library?Cockpit.LIB:Cockpit.HOME) || t.lookup(c,library?"全部歌曲":"暮色公路")==null)return false;
    }else if(!wide())return false;
    try{
      Page p=c.surface.snapshot();
      return p.tabs() && (library?p.library() && p.action("全部歌曲")!=null:p.home() && track(p,"暮色公路")!=null);
    }catch(ReflectiveOperationException|RuntimeException unavailable){return false;}
  }
  private void laps(boolean large)throws Exception{
    for(int lap=0;lap<4;lap++)for(boolean library:new boolean[]{true,false}){
      String label=library?"媒体库":"首页";
      t.expect("tab touch "+label,()->{
        if(!tabReady(large,!library))return false;
        if(large){
          View v=d.cockpit.nav[library?1:0];return target(v,v.getWidth()/2,v.getHeight()/2);
        }
        return page(p->{Entry e=p.action(label);return e!=null && e.tap()
            && target(MusicSurface.find(d.flutter),e.rect.centerX(),e.rect.centerY());});
      });
      long start=SystemClock.elapsedRealtime();tap();
      t.expect("tab settled "+label,()->tabReady(large,library));
      t.result.append("nav layout="+(large?"large":"stock")+" lap="+lap+" tab="+label+" ms="+(SystemClock.elapsedRealtime()-start)+"\n");
    }
  }
  private void exercise()throws Exception{
    t.expect("wide fixture home with separate rail",()->{
      b=OemBridge.live;d=b==null?null:b.screen;
      return page(p->p.home() && track(p,"暮色公路")!=null && track(p,"海岸线")!=null)
          && key("上一首")!=null && key("下一首")!=null && key("返回")!=null;
    });
    rail("更多");menu("飞牛设置");menu("进入飞牛设置");
    t.expect("stock settings in wide layout",()->page(p->p.tabs() && p.items.stream().anyMatch(e->e.tap() && e.title().equals("自动缓存歌曲")) && p.has("音质偏好")));
    flutter("首页",p->p.tabs()?p.action("首页"):null);
    t.expect("home after settings",()->page(Page::home));
    rail("更多");menu("大按钮布局");
    t.expect("large controls replace rail",()->!d.widePreferred && !d.original.isShown() && d.cockpit.isShown()
        && d.cockpit.mode==Cockpit.HOME && d.host.hasWindowFocus() && d.menu==null);
    t.expect("large controls more",()->{
      View more=t.lookup(d.cockpit.rail,"更多");
      return more!=null && target(more,more.getWidth()/2,more.getHeight()/2);
    });
    tap();menu("原版横屏布局");
    t.expect("wide home restored",()->page(Page::home) && !d.cockpit.isShown());

    // All songs gives the stock player a multi-track queue, even on a fresh login.
    flutter("媒体库",p->p.home()?p.action("媒体库"):null);
    flutter("全部歌曲",p->p.library()?p.action("全部歌曲"):null);
    t.expect("fixture song list",()->page(p->!p.tabs() && track(p,"暮色公路")!=null && track(p,"海岸线")!=null));
    String song="暮色公路".equals(b.title)?"海岸线":"暮色公路";
    // A route animation can expose a label before the row reaches its final position.
    // Sample the same row twice and send one real tap, without retrying on failure.
    Entry[] prior=new Entry[1];
    long[] since=new long[1];
    t.expect("stable Flutter row "+song,()->page(p->{
      Entry row=p.tabs()?null:track(p,song);
      if(row==null || !new Rect(0,0,p.width,p.height).contains(row.rect)){
        prior[0]=null;return false;
      }
      Entry old=prior[0];
      if(old==null || old.id!=row.id || !old.label.equals(row.label) || !old.rect.equals(row.rect)){
        prior[0]=row;since[0]=SystemClock.uptimeMillis();
        t.result.append("song id=").append(row.id).append(" bounds=").append(row.rect.toShortString())
            .append(" viewport=").append(p.width).append('x').append(p.height).append('\n');
        return false;
      }
      return SystemClock.uptimeMillis()-since[0]>=450
          && target(MusicSurface.find(d.flutter),row.rect.centerX(),row.rect.centerY());
    }));
    t.result.append("single screen tap ").append(point[0]).append(',').append(point[1]).append('\n');
    int[] generation=new int[1];
    t.runOnMainSync(()->generation[0]=b.playGeneration());
    long touchStart=SystemClock.uptimeMillis();
    tap();
    long injected=SystemClock.uptimeMillis()-touchStart;
    t.runOnMainSync(()->t.result.append("gesture injection ms=").append(injected)
        .append(" generation before=").append(generation[0]).append(" after=").append(b.playGeneration()).append('\n'));
    playing(song);
    t.expect("single tap observed by bridge",()->b.playGeneration()!=generation[0]);
    flutter("暂停",p->mini(p,"暂停"));paused(song);
    flutter("播放",p->mini(p,"播放"));playing(song);
    rail("暂停");paused(song);rail("播放");playing(song);
    rail("下一首");
    t.expect("next changes track",()->b.playing() && !b.title.isEmpty() && !song.equals(b.title) && !b.loading());
    String next=b.title;
    rail("上一首");playing(song);
    t.result.append("rail skips ").append(song).append(" -> ").append(next).append(" -> ").append(song).append('\n');
    long position=b.position();
    t.expect("progress after skips",()->song.equals(b.title) && b.playing() && b.position()>position+750);
    rail("返回");
    t.expect("rail back to library during playback",()->page(Page::library) && song.equals(b.title) && b.playing());
    rail("暂停");
    t.expect("session paused after returning to library",()->song.equals(b.title) && wide() && !b.loading() && key("播放")!=null
        && b.state!=null && b.state.getState()==android.support.v4.media.session.PlaybackStateCompat.STATE_PAUSED);
    flutter("首页",p->p.library()?p.action("首页"):null);
    t.expect("wide home after controls",()->page(Page::home));
  }
}
