package com.cvencent.fnmusic.zeekr.oem;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.InputDevice;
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
import java.util.function.BooleanSupplier;

/** Run after DriveChecks has bound its two-song test session on a landscape AVD. */
final class PlayerChecks {
  static void run(DriveChecks t) throws Exception {
    Deck d=OemBridge.live.screen;
    // Keep the simulated session in the two-pane player. An already signed-in
    // Flutter home otherwise covers the player as soon as the library loads.
    main(t,()->{d.root.removeCallbacks(d.cockpit.watch);d.cockpit.disabled=true;d.cockpit.show();d.fit();d.render();});
    t.expect("player fixture",()->!d.cockpit.isShown() && d.host.hasWindowFocus() && d.tabs[0].isShown() && d.b.lines.size()==4 && d.b.queue.size()==2
        && d.glass.stage!=null && d.glass.fallback!=null);
    main(t,()->{
      Cockpit c=d.cockpit;
      boolean active=c.active;
      try{
        c.disabled=false;c.active=true;c.show();
        require(c.isShown() && d.getAlpha()==0f,"covered deck is still composited");
        d.seek.setProgress(0);c.active=false;c.show();
        int progress=(int)(d.b.position()*10000/d.b.length);
        require(d.getAlpha()==1f && progress>0 && Math.abs(progress-d.seek.getProgress())<100,"first revealed frame has stale progress");
      }finally{c.disabled=true;c.active=active;c.show();}
    });
    t.result.append("covered deck restores first-frame seek OK\n");
    cycle(t,d,"split");
    cycle(t,d,"split-repeat");
    // Touch immediately after the first full-width draw, during the entry animation.
    toggle(t,d,true,Spot.CENTER);
    toggle(t,d,false,Spot.CENTER);
    for(Spot spot:Spot.values()){
      toggle(t,d,true,Spot.CENTER);
      tap(t,d,1,spot);
      tap(t,d,2,spot);
      tap(t,d,0,spot);
      toggle(t,d,false,spot);
    }
    main(t,()->{
      View window=d.host.getWindow().getDecorView();int[] pos=new int[2];d.tabs[1].getLocationInWindow(pos);
      float x=pos[0]+d.tabs[1].getWidth()/2f,y=pos[1]+d.tabs[1].getHeight()/2f;
      for(int action:new int[]{MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_MOVE}){
        long now=SystemClock.uptimeMillis();touch(window,now,MotionEvent.ACTION_DOWN,x,y,"cancel");
        touch(window,now,action,x+d.tabs[1].getWidth(),y,"cancel");
        if(action==MotionEvent.ACTION_MOVE)touch(window,now,MotionEvent.ACTION_UP,x,y,"return after drag");
        require(d.page==0 && !d.tabs[1].isPressed(),"cancel/drag triggered action");
      }
    });
    t.result.append("window taps: first-frame return, all tabs and return at center and four edges with drift, cancel and drag OK\n");
    toggle(t,d,true,Spot.CENTER);
    cycle(t,d,"full");
    // Repeated identical callbacks in one UI turn. Measure thread CPU, not GPU frame time.
    long[] samples=new long[120];
    for(int block=0;block<13;block++){
      int start=(block-1)*10;
      main(t,()->{
        for(int i=0;i<10;i++){
          long before=android.os.Debug.threadCpuTimeNanos();
          d.render();
          if(start>=0)samples[start+i]=android.os.Debug.threadCpuTimeNanos()-before;
        }
      });
    }
    Arrays.sort(samples);
    t.result.append("player render CPU n=120 medianUs=").append(samples[60]/1000)
        .append(" p95Us=").append(samples[113]/1000).append('\n');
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
      Bitmap bands=Bitmap.createBitmap(192,128,Bitmap.Config.ARGB_8888);
      bands.eraseColor(Color.RED);
      android.graphics.Paint brush=new android.graphics.Paint();brush.setColor(Color.BLUE);
      new android.graphics.Canvas(bands).drawRect(96,0,192,128,brush);
      paint(t,d,bands);
      Bitmap photo=d.glass.artwork;
      int w=photo.getWidth(),y=photo.getHeight()/2;
      require(Math.abs(w*2-photo.getHeight()*3)<=2 && Color.red(photo.getPixel(w/4,y))>230
          && Color.blue(photo.getPixel(3*w/4,y))>230,"cover composition lost");
      int seam=photo.getPixel(w/2,y);
      require(Color.red(seam)>30 && Color.blue(seam)>30,"cover edge not softened");
      main(t,()->{
        String saved=d.b.liveLine;
        try{d.b.liveLine="字幕甲";d.render();d.b.liveLine="字幕乙";d.render();}
        finally{d.b.liveLine=saved;d.render();}
      });
      d.b.io.submit(()->{}).get(10,TimeUnit.SECONDS);
      main(t,()->require(d.backdrop.getTag()==photo,"caption rebuilt backdrop"));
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
    coversAndLyrics(t,d);
  }
  private static void coversAndLyrics(DriveChecks t,Deck d)throws Exception{
    Bitmap icon;
    try(java.io.InputStream in=d.b.ctx.getAssets().open("flutter_assets/packages/trim_music/assets/images/player/player_empty_icon.png")){
      icon=android.graphics.BitmapFactory.decodeStream(in);
    }
    Bitmap thumb=Bitmap.createScaledBitmap(t.art,100,100,true);
    Bitmap large=Bitmap.createScaledBitmap(t.art,320,320,true);
    StringBuilder lrc=new StringBuilder();
    for(int i=0;i<40;i++)lrc.append(String.format(java.util.Locale.ROOT,"[%02d:%02d.000]行程记录  %02d\n",i/30,i*2%60,i+1));
    android.support.v4.media.MediaMetadataCompat.Builder base=new android.support.v4.media.MediaMetadataCompat.Builder()
        .putString("android.media.metadata.MEDIA_ID","check-cover").putString("android.media.metadata.TITLE","沿岸")
        .putString("android.media.metadata.ARTIST","旅人").putString("artworkCacheKey","stable")
        .putLong("android.media.metadata.DURATION",80000).putBitmap("android.media.metadata.ALBUM_ART",icon);
    NativeLyrics.preserve(base,"fullLyrics",java.util.Collections.singletonMap("content",lrc.toString()));
    // Earlier timing loops can run longer than the 80 s test track. Pin this independent test to its middle.
    main(t,()->t.state(false));
    t.expect("fixed mid-track position",()->!d.b.playing() && d.b.position()==42000);
    main(t,()->{
      d.cockpit.listCovers.put(Cockpit.coverKey("沿岸","旅人"),thumb);
      require(d.cockpit.matchedCover("沿岸","同名歌手")==null,"cross-artist cover");
      d.b.metadata(base.build());d.change(1);
    });
    d.b.io.submit(()->{}).get(10,TimeUnit.SECONDS);
    t.expect("row survives stock note, structured timeline and future rows",()->d.b.art==thumb && d.b.lines.size()==40 && d.lastLine>2 && d.lyricList.getChildCount()>=3);
    t.shot("timeline226");
    main(t,()->{
      ListView lv=d.lyricList;int j=d.lastLine-lv.getFirstVisiblePosition();
      require(j>0 && j+1<lv.getChildCount(),"missing surrounding lyrics");
      TextView v=(TextView)lv.getChildAt(j);
      require(v.getTextSize()>1.25f*((TextView)lv.getChildAt(j-1)).getTextSize(),"current lyric not emphasized");
      require(Math.abs(v.getTop()+v.getBottom()+v.getPaddingTop()-v.getPaddingBottom()-lv.getHeight())<=d.dp(8),"lyric not centered");
      d.b.metadata(base.putBitmap("android.media.metadata.ALBUM_ART",large).build());
    });
    t.expect("same-key high resolution upgrade",()->d.b.art==large && d.currentArt==large);
    main(t,()->{
      d.b.metadata(base.putBitmap("android.media.metadata.ALBUM_ART",icon).build());
      d.b.metadata(new android.support.v4.media.MediaMetadataCompat.Builder().putString("android.media.metadata.TITLE","沿岸").putString("android.media.metadata.ARTIST","另一歌手").build());
    });
    d.b.io.submit(()->{}).get(10,TimeUnit.SECONDS);
    main(t,()->require(d.b.art==null && d.b.lines.isEmpty(),"stale art or lyrics"));
  }

  private static void cycle(DriveChecks t,Deck d,String layout)throws Exception{
    long[] us=new long[24];
    for(int i=0;i<us.length;i++){
      try {us[i]=tap(t,d,(i+1)%3);}
      catch(Exception|AssertionError failure){
        t.result.append(layout).append(" failed at tap ").append(i+1).append(" previous us=")
            .append(Arrays.toString(Arrays.copyOf(us,i))).append('\n');
        throw failure;
      }
    }
    t.result.append(layout).append(" UP to first target onDraw (us), lyrics/queue/player ").append(Arrays.toString(us));
    Arrays.sort(us);
    t.result.append(" median=").append((us[11]+us[12])/2).append(" p95=").append(us[22]).append(" max=").append(us[23]).append('\n');
  }

  private enum Spot { CENTER, LEFT, RIGHT, TOP, BOTTOM }

  private static long tap(DriveChecks t,Deck d,int page)throws Exception{
    return tap(t,d,page,Spot.CENTER);
  }

  private static long tap(DriveChecks t,Deck d,int page,Spot spot)throws Exception{
    long us=press(t,d,d.tabs[page],spot,"tab "+page,()->d.page!=page,
        ()->d.page==page && d.tabs[page].isSelected());
    main(t,()->verifyPage(d,page));
    return us;
  }

  private static void toggle(DriveChecks t,Deck d,boolean full,Spot spot)throws Exception{
    press(t,d,d.expand,spot,full?"expand":"return",()->d.full!=full,
        ()->d.full==full && d.tabs[0].isShown() && d.tabs[0].getWidth()>0 && d.getWidth()>0
            && (full?d.getWidth()==d.root.getWidth():d.getWidth()<d.root.getWidth()));
  }

  // Window traversal starts before GPU composition. Ignore pressed-state draws on the old page.
  private static long press(DriveChecks t,Deck d,View target,Spot spot,String name,
      BooleanSupplier before,BooleanSupplier after)throws Exception{
    String label=name+" "+spot;
    CountDownLatch drawn=new CountDownLatch(1);
    long[] times=new long[2];
    java.util.concurrent.atomic.AtomicInteger draws=new java.util.concurrent.atomic.AtomicInteger();
    String[] location={""};
    ViewTreeObserver.OnDrawListener listener=()->{
      draws.incrementAndGet();
      if(times[1]==0 && after.getAsBoolean()){
        times[1]=System.nanoTime();drawn.countDown();
      }
    };
    try {
      main(t,()->{
        int w=target.getWidth(),h=target.getHeight();
        require(before.getAsBoolean() && target.isShown() && w>2 && h>2,"unreachable "+label);
        int[] pos=new int[2];target.getLocationInWindow(pos);
        float x=pos[0]+(spot==Spot.LEFT?1:spot==Spot.RIGHT?w-1:w/2f);
        float y=pos[1]+(spot==Spot.TOP?1:spot==Spot.BOTTOM?h-1:h/2f);
        View decor=d.host.getWindow().getDecorView();
        android.graphics.Rect bounds=new android.graphics.Rect();
        target.getGlobalVisibleRect(bounds);
        location[0]=label+" at "+x+","+y+" visible="+bounds.toShortString()+" focus="+d.host.hasWindowFocus()
            +" root="+d.root.getWidth()+"x"+d.root.getHeight()+" from="+d.page;
        long down=SystemClock.uptimeMillis();
        touch(decor,down,MotionEvent.ACTION_DOWN,x,y,label);
        require(target.isPressed(),"DOWN missed "+location[0]);
        if(spot!=Spot.CENTER){
          // Drift along the edge, staying one pixel inside the original layout bounds.
          float drift=2*target.getResources().getDisplayMetrics().density;
          if(spot==Spot.LEFT || spot==Spot.RIGHT)y+=drift;else x+=drift;
          touch(decor,down,MotionEvent.ACTION_MOVE,x,y,label);
        }
        d.getViewTreeObserver().addOnDrawListener(listener);
        times[0]=System.nanoTime();
        touch(decor,down,MotionEvent.ACTION_UP,x,y,label);
        // Tabs switch synchronously. Expand/return needs the next layout to resize the pane.
        if(target!=d.expand && !after.getAsBoolean())
          throw new AssertionError("UP did not select "+location[0]+" page="+d.page);
      });
      if(!drawn.await(3,TimeUnit.SECONDS))
        throw new AssertionError("no target draw for "+location[0]+" window draws="+draws.get());
      return (times[1]-times[0])/1000;
    } finally {main(t,()->d.getViewTreeObserver().removeOnDrawListener(listener));}
  }

  private static void touch(View decor,long down,int action,float x,float y,String label){
    MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0);
    e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
    try {require(decor.dispatchTouchEvent(e),"unhandled "+label+" action "+action+" at "+x+","+y);} finally {e.recycle();}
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
    require(d.glass.stage==null && d.glass.album==null && d.glass.artwork==null && d.glass.fallback!=null
        && d.backdrop.getTag()==d.glass.fallback && !(d.backdrop.getDrawable() instanceof android.graphics.drawable.TransitionDrawable),"stale background without art");
  }
  private static void paint(DriveChecks t,Deck d,Bitmap... images)throws Exception{
    Bitmap last=images[images.length-1];
    main(t,()->{for(Bitmap image:images){
      boolean changed=d.currentArt!=image;
      d.b.art=image;d.render();
      if(changed)fallback(d);
    }});
    // The bridge's single IO executor posts completion to the main queue before this barrier.
    d.b.io.submit(()->{}).get(10,TimeUnit.SECONDS);
    main(t,()->{
      require(d.b.art==last && d.currentArt==last,"wrong cover");
      if(last==null)fallback(d);
      else require(d.glass.stage!=null && d.glass.artwork!=null && d.backdrop.getTag()==d.glass.artwork
          && d.backdrop.getScaleType()==android.widget.ImageView.ScaleType.CENTER_CROP && d.backdrop.isShown()
          && d.backdrop.getWidth()==d.getWidth() && d.backdrop.getHeight()==d.getHeight(),"missing full cover");
    });
  }
  private static void main(DriveChecks t,Runnable r)throws Exception{
    FutureTask<Void> task=new FutureTask<>(r,null);t.runOnMainSync(task);task.get();
  }
  private static void require(boolean ok,String message){if(!ok)throw new AssertionError(message);}
}
