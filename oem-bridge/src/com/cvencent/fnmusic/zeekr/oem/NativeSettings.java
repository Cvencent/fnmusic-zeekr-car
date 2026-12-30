package com.cvencent.fnmusic.zeekr.oem;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import com.cvencent.fnmusic.zeekr.oem.MusicSurface.Entry;
import com.cvencent.fnmusic.zeekr.oem.MusicSurface.Page;

final class NativeSettings {
  static void open(Cockpit c){
    DriveMenu menu=new DriveMenu(c.d,"飞牛设置");
    menu.note(versions(c.getContext()));
    menu.item("进入飞牛设置","管理缓存   ›",false,()->enter(c));
    menu.note("点「自动缓存歌曲」可调整「缓存容量上限」和「缓存歌曲数上限」。"+(c.d.originalWide()?"完成后点底部「首页」。":"完成后点「返回车机」。"));
    menu.show();
  }

  private static String versions(Context context){
    try{
      String pkg=context.getPackageName();
      String name=context.getPackageManager().getPackageInfo(pkg,0).versionName;
      if(name!=null && !name.trim().isEmpty()){
        int split=name.indexOf("-drive.");
        if(split>0 && split+7<name.length())
          return "车机版   "+name.substring(split+7)+"\n飞牛音乐原版   "+name.substring(0,split);
        return "应用版本   "+name;
      }
    }catch(PackageManager.NameNotFoundException | RuntimeException ignored){}
    return "暂时无法读取应用版本";
  }

  private static void enter(Cockpit c){
    if(c.d.b.queueBusy()){
      c.d.b.toast("播放队列正在更新，请稍后再试");
      return;
    }
    if(!c.d.originalWide()){
      c.nativePage();
      if(!c.manual)return;
    }
    // Let the dialog release focus and Flutter resize before reading local bounds.
    boolean manual=c.manual;
    int request=++generation;
    c.d.root.postDelayed(new Runnable(){
      int waits;
      public void run(){
        Deck d=c.d;
        if(request!=generation || d.b.screen!=d || d.menu!=null || d.full || c.manual!=manual ||
            d.b.queueBusy() || !d.flutter.isShown() || !d.root.isAttachedToWindow())return;
        View view=MusicSurface.find(d.flutter);
        if(view==null || !view.hasWindowFocus() || view.isLayoutRequested() || !view.isShown()){
          if(++waits<12)d.root.postDelayed(this,80);
          else d.b.toast("请点底部「设置」管理缓存");
          return;
        }
        try{
          Page p=c.surface.snapshot();
          if(p.has("退出登录"))return;
          boolean cache=false,about=false;
          for(Entry e:p.items){
            cache|="自动缓存歌曲".equals(e.title());
            about|="关于飞牛音乐".equals(e.title());
          }
          if(cache && about)return;
          Entry tab=bottomTab(p,"设置");
          if(tab!=null && tab.selected)return;
          if(tab==null && p.editors==0 && !p.has("对话框") && ++waits<12){d.root.postDelayed(this,80);return;}
          if(tab!=null && (p.home() || p.library()) && clickTab(c,view,p,tab))return;
        }catch(ReflectiveOperationException | RuntimeException ignored){}
        d.b.toast("请回到飞牛首页，点「设置」管理缓存");
      }
    },240);
  }
  private static int generation;

  static Entry bottomTab(Page p,String name){
    if(!p.tabs() || p.editors!=0 || p.has("对话框"))return null;
    String[] names={"首页","媒体库","设置"};
    Entry[] row=new Entry[3];
    for(Entry e:p.items){
      Rect r=e.rect;
      if(r.isEmpty() || r.centerY()<p.height*.78f || r.centerY()>=p.height || r.height()>p.height*.25f)continue;
      for(int i=0;i<3;i++)if(names[i].equals(e.label)){
        if(row[i]!=null)return null;
        row[i]=e;
      }
    }
    if(row[0]==null || row[1]==null || row[2]==null)return null;
    // The landscape tab strip is a compact floating pill in the middle of the viewport.
    Rect mid=row[1].rect;
    int left=mid.centerX()-row[0].rect.centerX(),right=row[2].rect.centerX()-mid.centerX();
    if(Math.abs(mid.centerX()-p.width/2)>p.width/10 || left<mid.width()*.75f || right<mid.width()*.75f ||
        Math.abs(left-right)>Math.max(6,mid.width()/4))return null;
    for(Entry e:row)if(Math.abs(e.rect.centerY()-mid.centerY())>Math.max(4,mid.height()/4))return null;
    for(Entry e:row)if(e.label.equals(name))return e;
    return null;
  }

  private static boolean clickTab(Cockpit c,View view,Page p,Entry tab){
    int x=tab.rect.centerX(),y=tab.rect.centerY();
    Entry target=tab.tap()?tab:null;
    for(Entry e:p.items){
      if(e==tab || !e.tap() || !e.rect.contains(x,y) || !e.label.isEmpty())continue;
      if(!e.rect.equals(tab.rect))continue;
      if(target!=null)return false;
      target=e;
    }
    if(target!=null)return target.selected || c.surface.doAction(target,AccessibilityNodeInfo.ACTION_CLICK);
    return tapCenter(view,tab);
  }

  // No semantics action. Send just one gesture to this app's FlutterView.
  static boolean tapCenter(View view,Entry entry){
    int x=entry.rect.centerX(),y=entry.rect.centerY();
    Rect visible=new Rect();
    if(view==null || !view.hasWindowFocus() || !view.getLocalVisibleRect(visible) || !visible.contains(x,y))return false;
    long down=SystemClock.uptimeMillis();
    for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
      MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
      event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
      try{if(!view.dispatchTouchEvent(event))return false;}finally{event.recycle();}
    }
    return true;
  }
}
