package com.cvencent.fnmusic.zeekr.oem;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import com.cvencent.fnmusic.zeekr.oem.MusicSurface.Entry;
import com.cvencent.fnmusic.zeekr.oem.MusicSurface.Page;
import java.util.function.Predicate;

/** Disposable emulator with library_fixture.py only. Never inject session or UI state. */
final class OriginalUiChecks {
  final DriveChecks t;
  final int[] origin=new int[2];
  OemBridge b;
  Deck d;
  Page page;
  String song;
  boolean isolated;
  OriginalUiChecks(DriveChecks checks){t=checks;}

  static void run(DriveChecks t)throws Exception{
    if(!Build.HARDWARE.matches("ranchu|goldfish"))throw new AssertionError("emulator only");
    OriginalUiChecks check=new OriginalUiChecks(t);
    try{check.exercise();}
    catch(Exception|AssertionError failure){
      if(check.isolated)try{check.record("failure");}catch(Exception|AssertionError ignored){}
      throw failure;
    }
  }

  Page read(){
    page=null;
    t.runOnMainSync(()->{
      b=OemBridge.live;d=b==null?null:b.screen;
      if(d==null || !d.originalWide() || !d.flutter.isShown() || !d.host.hasWindowFocus())return;
      try{
        MusicSurface.find(d.flutter).getLocationOnScreen(origin);
        Page p=d.cockpit.surface.snapshot();
        if(p.width>p.height && p.editors==0 && !p.has("退出登录") && !p.has("对话框"))page=p;
      }catch(ReflectiveOperationException|RuntimeException ignored){}
    });
    return page;
  }

  Page waitFor(String label,Predicate<Page> ready)throws Exception{
    long end=SystemClock.elapsedRealtime()+(isolated?15000:45000);
    do{
      Page p=read();
      if(p!=null && ready.test(p)){t.result.append(label).append(" OK\n");return p;}
      SystemClock.sleep(160);
    }while(SystemClock.elapsedRealtime()<end);
    throw new AssertionError(label);
  }

  void state(String phase){
    t.runOnMainSync(()->{
      t.result.append(phase).append(" title=").append(b.title).append(" ms=").append(b.position())
          .append(" state=").append(b.state==null?-1:b.state.getState())
          .append(" bufferedMs=").append(b.state==null?-1:b.state.getBufferedPosition()).append('\n');
    });
  }

  void record(String phase)throws Exception{
    if(read()==null)return;
    t.shot("original-"+phase);
    Page p=read();if(p==null)return;
    state(phase);
    t.result.append("Flutter ").append(p.width).append('x').append(p.height).append('\n');
    for(Entry e:p.items){
      String s=e.label.replace('\n','|');
      t.result.append(e.id).append(e.tap()?"+":"-").append(e.rect.toShortString()).append(' ')
          .append(s,0,Math.min(65,s.length())).append('\n');
    }
  }

  static Entry album(Page p,String title){
    for(Entry e:p.items)if(e.tap() && e.title().equals(title) && e.sub().contains("4 首"))return e;
    return null;
  }
  static Entry row(Page p,String title){
    for(Entry e:p.items)if(e.tap() && (e.title().equals(title) || e.label.contains("\n"+title+"\n") || e.label.endsWith("\n"+title)))return e;
    return p.action(title);
  }

  void gesture(int x,int y,int endY){gesture(x,y,endY,false);}
  void gesture(int x,int y,int endY,boolean settle){
    if(!isolated || read()==null || x<0 || y<0 || x>=page.width || y>=page.height || endY<0 || endY>=page.height)
      throw new AssertionError("fixture target not visible");
    long start=SystemClock.uptimeMillis();int steps=endY==y?1:14;
    // Keep sending stationary moves at the endpoint to clear Flutter's fling velocity.
    int release=steps+(settle?10:0);
    for(int i=0;i<=release;i++){
      if(i>0)SystemClock.sleep(steps==1?55:18);
      int action=i==0?MotionEvent.ACTION_DOWN:i==release?MotionEvent.ACTION_UP:MotionEvent.ACTION_MOVE;
      MotionEvent ev=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,origin[0]+x,origin[1]+y+(endY-y)*Math.min(i,steps)/steps,0);
      ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
      try{t.sendPointerSync(ev);}finally{ev.recycle();}
    }
  }
  void tap(Entry e){
    if(e==null || !e.tap())throw new AssertionError("missing tappable fixture control");
    gesture(e.rect.centerX(),e.rect.centerY(),e.rect.centerY());
  }

  static boolean matches(int got,int want){
    return Math.abs(Color.red(got)-Color.red(want))<14 && Math.abs(Color.green(got)-Color.green(want))<14
        && Math.abs(Color.blue(got)-Color.blue(want))<14;
  }
  // Locate the two halves together, above the album caption or inside the merged tile.
  boolean cover(Bitmap image,Entry tile,int left,int right){
    Rect r=tile.rect;int w=r.width();
    for(int y=Math.max(0,r.top-w);y<Math.min(page.height,r.bottom)-12;y+=4){
      int x=origin[0]+r.centerX(),py=origin[1]+y;
      int dx=Math.max(6,w/5);
      if(x<dx || x+dx>=image.getWidth() || py<0 || py+12>=image.getHeight())continue;
      if(matches(image.getPixel(x-dx,py),left) && matches(image.getPixel(x+dx,py),right)
          && matches(image.getPixel(x-dx,py+12),left) && matches(image.getPixel(x+dx,py+12),right))return true;
    }
    return false;
  }
  boolean covers(Page p){
    Entry a=album(p,"沿海日记"),c=album(p,"天际线");if(a==null || c==null)return false;
    Bitmap image=t.getUiAutomation().takeScreenshot();if(image==null)return false;
    try{return cover(image,a,0x1754bc,0xff9e35) && cover(image,c,0x108a79,0xef4678);}
    finally{image.recycle();}
  }
  Entry mini(Page p){
    for(Entry control:p.items)if(control.tap() && control.label.equals("暂停") && control.rect.centerY()>p.height*.65)
      for(Entry e:p.items)if(e.tap() && e.label.contains(song) && e.rect.right<=control.rect.left
          && Math.abs(e.rect.centerY()-control.rect.centerY())<control.rect.height()/3)return e;
    return null;
  }
  int lyricLines(Page p){
    int count=0;
    for(Entry e:p.items)for(String line:e.label.split("\n"))if(line.contains("测试字幕 "+(song.equals("海岸线")?"B":"A")))count++;
    return count;
  }
  // A populated semantics tree does not prove the Flutter image finished decoding.
  // In this fixture the song image has a bright sunset above a dark road. Check
  // detail in the jacket and tint variation outside both controls and lyrics.
  boolean playerImage(Page p){
    if(!song.equals(b.title) || p.tabs() || !p.has("暂停"))return false;
    Bitmap image=t.getUiAutomation().takeScreenshot();if(image==null)return false;
    try{
      int low=255,high=0,warm=0,shadeLow=765,shadeHigh=0;
      for(int j=15;j<55;j+=2)for(int i=14;i<36;i++){
        int c=image.getPixel(origin[0]+p.width*i/100,origin[1]+p.height*j/100);
        int r=Color.red(c),g=Color.green(c),blue=Color.blue(c);
        int y=(r+g*2+blue)/4;low=Math.min(low,y);high=Math.max(high,y);
        if(r>g+30 && r>blue+15)warm++;
      }
      for(int j=12;j<85;j+=2)for(int i=46;i<55;i++){
        int c=image.getPixel(origin[0]+p.width*i/100,origin[1]+p.height*j/100);
        int sum=Color.red(c)+Color.green(c)+Color.blue(c);
        shadeLow=Math.min(shadeLow,sum);shadeHigh=Math.max(shadeHigh,sum);
      }
      t.result.append("player pixels range=").append(high-low).append(" warm=").append(warm)
          .append(" background=").append(shadeHigh-shadeLow).append(" sessionArt=").append(b.art!=null).append('\n');
      // The fixture album has green/pink halves. Wait for the actual track
      // jacket (dark road at the bottom) before accepting the transitioned UI.
      int road=image.getPixel(origin[0]+p.width*24/100,origin[1]+p.height*51/100);
      return high-low>50 && warm>12 && shadeHigh-shadeLow>9 && Color.green(road)<105 && Color.red(road)<150;
    }finally{image.recycle();}
  }
  void exercise()throws Exception{
    Page p=waitFor("wide Flutter fixture home",x->x.home() && ((row(x,"暮色公路")!=null && row(x,"海岸线")!=null)
        || (album(x,"天际线")!=null && album(x,"归途")!=null)));
    isolated=true;record("home");
    p=page;
    for(int i=0;i<6;i++){
      if(!p.home())throw new AssertionError("lost home");
      Entry a=album(p,"沿海日记"),c=album(p,"天际线");
      int limit=p.height*35/100,dy=limit;
      if(a!=null && c!=null){
        // Semantics clips tiles at either viewport edge. Recompute after each drag.
        int top=Math.min(a.rect.top,c.rect.top),bottom=Math.max(a.rect.bottom,c.rect.bottom);
        dy=(top+bottom-p.height)/2;
        if(Math.abs(dy)<=p.height/14)break;
        dy=Math.max(-limit,Math.min(limit,dy));
      }
      int startY=p.height*(dy>0?67:32)/100;
      gesture(p.width/2,startY,startY-dy,true);SystemClock.sleep(650);
      p=waitFor("home scroll",Page::home);
    }
    record("recent");
    p=waitFor("two distinct recent album covers",x->x.home() && covers(x));
    boolean header=false;
    for(Entry e:p.items)if(e.label.matches("最近添加.*专辑.*|最新添加.*专辑.*"))header=true;
    t.result.append("recent album header visible=").append(header).append('\n');
    song="海岸线".equals(b.title)?"暮色公路":"海岸线";
    String album=song.equals("海岸线")?"天际线":"沿海日记";
    tap(album(p,album));
    waitFor("official album detail",x->!x.home() && row(x,song)!=null);
    record("album");state("before tap");
    tap(row(page,song));state("after tap");
    t.expect("selected track playing",()->song.equals(b.title) && b.playing());
    state("playing");long pos=b.position();
    t.expect("track advances",()->song.equals(b.title) && b.playing() && b.position()>pos+750);
    record("mini");
    if(mini(page)!=null)tap(mini(page));
    waitFor("official player",x->mini(x)==null && !x.tabs() && x.collectionAction("播放")==null
        && x.items.stream().anyMatch(e->e.label.contains(song)) && (x.has("暂停") || x.has("下一首") || lyricLines(x)>0));
    waitFor("official jacket and tinted backdrop",this::playerImage);
    record("player");
    if(lyricLines(page)<2){
      Entry lyrics=page.action("歌词");
      if(lyrics==null)for(Entry e:page.items)if(e.tap() && (e.label.contains("测试字幕") || e.label.equals("封面"))){lyrics=e;break;}
      if(lyrics!=null)tap(lyrics);
      else t.result.append("No named lyric control, checking visible lyric lines only\n");
    }
    waitFor("official multiline lyrics",x->lyricLines(x)>=2);
    record("lyrics");
  }
}
