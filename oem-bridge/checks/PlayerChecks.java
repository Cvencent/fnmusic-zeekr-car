package com.cvencent.fnmusic.zeekr.oem;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ListView;
import android.widget.TextView;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Run after DriveChecks has bound its two-song test session on a landscape AVD. */
final class PlayerChecks {
  static void run(DriveChecks t) throws Exception {
    Deck d=OemBridge.live.screen;
    // Keep the simulated session in the two-pane player. An already signed-in
    // Flutter home otherwise covers the player as soon as the library loads.
    main(t,()->{d.root.removeCallbacks(d.cockpit.watch);d.cockpit.disabled=true;d.cockpit.show();d.fit();d.render();});
    t.expect("player fixture",()->!d.cockpit.isShown() && d.host.hasWindowFocus() && d.tabs[0].isShown() && d.b.lines.size()==4 && d.b.queue.size()==2
        && d.glass.stage!=null && d.glass.fallback!=null);
    cycle(t,d,"split");
    cycle(t,d,"split-repeat");
    main(t,()->require(d.expand.performClick(),"expand"));
    t.expect("full width",()->d.full && d.getWidth()==d.root.getWidth() && d.tabs[0].getWidth()>0);
    cycle(t,d,"full");
    t.shot("tabs-player");
    tap(t,d,1);t.shot("tabs-lyrics");
    tap(t,d,2);t.shot("tabs-queue");
    tap(t,d,1);
    main(t,()->t.metadata(true));
    t.expect("second song without lyrics or art",()->"海岸线".equals(d.b.title) && d.b.lines.isEmpty()
        && d.intro.isShown() && !d.lyricList.isShown() && !d.queueList.isShown() && d.b.art==null);
    main(t,()->{
      noImport(d);
      require(d.hero.isShown() && d.hero.length()>0,"missing lyric placeholder");
      require(d.queueList.getCount()==2,"lost queue after lyric reset");
      fallback(d);
    });
    t.shot("tabs-empty");
    tap(t,d,0);
    Bitmap red=solid(0xffee2030),blue=solid(0xff1845ef);
    try {
      paint(t,d,red);
      int warm=highlight(d.glass.stage);
      require(Color.red(warm)>Color.blue(warm)+20,"red cover missing warm light");
      t.shot("tabs-red");
      paint(t,d,blue);
      int cool=highlight(d.glass.stage);
      require(Color.blue(cool)>Color.red(cool)+20,"blue cover missing cool light");
      t.shot("tabs-blue");
      for(int color:new int[]{Color.BLACK,Color.WHITE}){
        paint(t,d,solid(color));
        require(d.glass.stage.sameAs(d.glass.fallback),"neutral cover retained previous hue");
      }
      // A single UI turn queues all slow jobs before any of their results can apply.
      paint(t,d,red,blue,red,null);
      main(t,()->fallback(d));
      paint(t,d,red,null,red,blue);
      require(highlight(d.glass.stage)==cool,"stale stage after rapid cover changes");
      t.result.append("stage red/blue=").append(Integer.toHexString(warm)).append('/')
          .append(Integer.toHexString(cool)).append(" black, white, absent and rapid changes OK\n");
    } finally {paint(t,d,(Bitmap)null);}
  }

  private static void cycle(DriveChecks t,Deck d,String layout)throws Exception{
    long[] us=new long[24];
    for(int i=0;i<us.length;i++)us[i]=tap(t,d,(i+1)%3);
    t.result.append(layout).append(" UP to first target onDraw (us), lyrics/queue/player ").append(Arrays.toString(us));
    Arrays.sort(us);
    t.result.append(" median=").append((us[11]+us[12])/2).append(" p95=").append(us[22]).append(" max=").append(us[23]).append('\n');
  }

  // Window traversal starts before GPU composition. Ignore pressed-state draws on the old page.
  private static long tap(DriveChecks t,Deck d,int page)throws Exception{
    CountDownLatch drawn=new CountDownLatch(1);
    long[] times=new long[2];
    ViewTreeObserver.OnDrawListener listener=()->{
      if(times[1]==0 && d.page==page && d.tabs[page].isSelected()){
        times[1]=System.nanoTime();drawn.countDown();
      }
    };
    try {
      main(t,()->{
        Rect hit=new Rect();
        require(d.page!=page && d.tabs[page].getLocalVisibleRect(hit),"unreachable tab "+page);
        d.offsetDescendantRectToMyCoords(d.tabs[page],hit);
        long down=SystemClock.uptimeMillis();
        touch(d,down,MotionEvent.ACTION_DOWN,hit);
        d.getViewTreeObserver().addOnDrawListener(listener);
        times[0]=System.nanoTime();
        touch(d,down,MotionEvent.ACTION_UP,hit);
      });
      require(drawn.await(3,TimeUnit.SECONDS),"no target draw for tab "+page);
      main(t,()->verifyPage(d,page));
      return (times[1]-times[0])/1000;
    } finally {main(t,()->d.getViewTreeObserver().removeOnDrawListener(listener));}
  }

  private static void touch(Deck d,long down,int action,Rect hit){
    MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,hit.exactCenterX(),hit.exactCenterY(),0);
    try {require(d.dispatchTouchEvent(e),"unhandled tab touch "+action);} finally {e.recycle();}
  }

  private static void verifyPage(Deck d,int page){
    require(d.page==page && d.footer.isShown() && !d.intro.isShown(),"wrong content "+page);
    require(d.body.getAlpha()>=.99f && Math.abs(d.body.getTranslationY())<.1f,"tab is still fading in");
    for(int i=0;i<3;i++)require(d.tabs[i].isSelected()==(i==page),"tab selection "+i);
    require(d.lyricList!=d.queueList && d.lyricList.getAdapter()==d.lyrics && d.queueList.getAdapter()==d.songs,"shared list or adapter");
    require(d.lyricList.isShown()==(page==1) && d.queueList.isShown()==(page==2),"wrong visible list");
    if(page==0){
      require(d.player.isShown() && d.player.getWidth()==d.body.getWidth() && d.b.title.contentEquals(d.title.getText()),"wrong player");
      return;
    }
    ListView rows=page==1?d.lyricList:d.queueList;
    require(d.list==rows && rows.getCount()==(page==1?4:2) && rows.getChildCount()>0,"missing rows "+page);
    for(int i=0;i<rows.getChildCount();i++){
      int pos=rows.getFirstVisiblePosition()+i;
      String expected=page==1?d.b.lines.get(pos).text:String.valueOf(d.b.queue.get(pos).getDescription().getTitle());
      require(((TextView)rows.getChildAt(i)).getText().toString().contains(expected),"stale row "+pos);
    }
    if(page==1){require(d.lastLine>=0 && d.lastLine<4,"missing lyric focus");noImport(d);}
  }

  private static void noImport(View v){
    String label=String.valueOf(v.getContentDescription())+(v instanceof TextView?((TextView)v).getText().toString():"");
    require(!label.contains("导入") && !label.contains("歌词文件") && !label.contains("选择文件") && !label.contains(".lrc"),"manual lyric entry "+label);
    if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)noImport(g.getChildAt(i));}
  }

  private static Bitmap solid(int color){
    Bitmap b=Bitmap.createBitmap(128,128,Bitmap.Config.ARGB_8888);b.eraseColor(color);return b;
  }
  private static int highlight(Bitmap stage){
    int light=stage.getPixel(stage.getWidth()/3,stage.getHeight()/3);
    int dark=stage.getPixel(stage.getWidth()*4/5,stage.getHeight()/2);
    require(Color.luminance(light)>Color.luminance(dark)+.02,"flat background");
    return light;
  }
  private static void fallback(Deck d){
    require(d.glass.stage==null && d.glass.album==null && d.glass.fallback!=null && d.backdrop.getTag()==d.glass.fallback,"stale background without art");
  }
  private static void paint(DriveChecks t,Deck d,Bitmap... images)throws Exception{
    Bitmap last=images[images.length-1];
    main(t,()->{for(Bitmap image:images){d.b.art=image;d.render();}});
    // The bridge's single IO executor posts completion to the main queue before this barrier.
    d.b.io.submit(()->{}).get(10,TimeUnit.SECONDS);
    main(t,()->{
      require(d.b.art==last && d.currentArt==last,"wrong cover");
      if(last==null)fallback(d);
      else require(d.glass.stage!=null && d.backdrop.getTag()==d.glass.stage && d.backdrop.isShown(),"missing stage");
    });
  }
  private static void main(DriveChecks t,Runnable r)throws Exception{
    FutureTask<Void> task=new FutureTask<>(r,null);t.runOnMainSync(task);task.get();
  }
  private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
