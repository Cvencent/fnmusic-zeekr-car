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
    SystemClock.sleep(450);
    String song="暮色公路".equals(b.title)?"海岸线":"暮色公路";
    flutter(song,p->!p.tabs()?track(p,song):null);
    playing(song);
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
