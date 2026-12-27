package com.cvencent.fnmusic.zeekr.oem;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.support.v4.media.*;
import android.support.v4.media.session.*;
import android.support.v4.media.session.MediaSessionCompat.QueueItem;
import android.view.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static android.support.v4.media.MediaMetadataCompat.*;
import static android.support.v4.media.session.PlaybackStateCompat.*;

/** Test AVD only. Default: blank login + simulated session. Opt-in local-library: isolated server with generated test tone. */
public final class DriveChecks extends Instrumentation {
  private MediaSessionCompat session;
  private OemBridge b;
  private Deck d;
  private volatile long selected = -1;
  private volatile boolean paused, resumed, next, previous;
  private volatile long seek = -1;
  private final StringBuilder result = new StringBuilder();
  private Bitmap art;
  boolean fixture;
  public void onCreate(Bundle args) { super.onCreate(args); fixture=args!=null && "local-library".equals(args.getString("fixture")); start(); }
  View lookup(View v,String label){
    if(v.getVisibility()!=View.VISIBLE)return null;
    if(v instanceof android.widget.TextView && label.contentEquals(((android.widget.TextView)v).getText()))return v;
    if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View item=lookup(g.getChildAt(i),label);if(item!=null)return item;}}
    return null;
  }
  void click(String label) throws Exception {
    expect("available "+label,()->lookup(d.cockpit,label)!=null);
    runOnMainSync(()->{View v=lookup(d.cockpit,label);while(v!=null && !v.isClickable())v=(View)v.getParent();if(v!=null)v.performClick();});
  }
  void library() throws Exception {
    expect("isolated library fixture",()->{b=OemBridge.live;return b!=null && (d=b.screen)!=null && d.cockpit!=null && d.cockpit.isShown() && d.cockpit.mode==Cockpit.HOME && lookup(d.cockpit,"暮色公路")!=null && lookup(d.cockpit,"沿海日记")!=null;});
    Cockpit c=d.cockpit;
    shot("home22");click("曲库");expect("library controls visible",()->c.nav[1].isSelected() && lookup(c,"全部歌曲")!=null);expect("library",()->c.mode==Cockpit.LIB && c.goal==0 && lookup(c,"全部歌曲")!=null);shot("library22");
    click("全部歌曲");expect("all songs",()->c.mode==Cockpit.TRACKS && lookup(c,"海岸线")!=null);shot("tracks22");
    click("歌单");expect("playlists",()->c.mode==Cockpit.SETS && c.goal==0 && lookup(c,"沿海自驾")!=null);shot("sets22");
    click("沿海自驾");expect("playlist detail",()->c.mode==Cockpit.DETAIL && lookup(c,"播放全部")!=null && lookup(c,"海岸线")!=null);shot("detail22");
    click("下一页  ›");expect("page forward",()->c.mode==Cockpit.DETAIL && lookup(c,"夜行列车")!=null);
    click("播放全部");expect("official playlist playback",()->b.playing() && b.title.equals("暮色公路") && b.position()>800);
    expect("artist and live caption separated",()->b.artist.equals("旅人") && b.liveLine.startsWith("测试字幕 A") && b.liveLine.contentEquals(c.by.getText()));
    click("搜索");expect("search box ready",()->c.nav[2].isSelected() && c.query.isShown() && c.query.hasFocus());expect("search keyboard",()->c.mode==Cockpit.SEARCH && c.goal==0 && c.query.isShown() && c.query.hasFocus());
    runOnMainSync(()->{c.query.setText("Drive");c.submit();});
    expect("host search results",()->c.isShown() && c.mode==Cockpit.SEARCH && lookup(c,"海岸线")!=null);shot("search22");
    click("海岸线");expect("search to host playback",()->b.playing() && b.title.equals("海岸线") && b.position()>1400 && c.song.getText().toString().equals(b.title));
    runOnMainSync(()->c.bar.getChildAt(0).performClick());expect("player",()->d.full && d.getWidth()==d.root.getWidth());
    expect("cover background and record",()->b.art!=null && d.backdrop.getDrawable()!=null && d.cover.spinning && d.cover.record.getRotation()>0);
    shot("full22");
    expect("track B subtitle and artist",()->b.liveLine.startsWith("测试字幕 B") && b.artist.equals("北岸乐队") && !b.previousLine.contains("字幕 A") && b.liveLine.contentEquals(d.artist.getText()));
    runOnMainSync(()->d.tabs[1].performClick());
    expect("live tab",()->d.showingLive && d.captions.isShown() && b.liveLine.contentEquals(d.current.getText()) && !d.intro.isShown());
    String before=b.liveLine;
    expect("next live caption",()->!b.liveLine.equals(before) && b.previousLine.startsWith("测试字幕 B") && b.liveLine.contentEquals(d.current.getText()));
    shot("live221");
    runOnMainSync(()->{d.tabs[2].performClick();d.tabs[0].performClick();d.tabs[1].performClick();});
    expect("player tabs",()->d.page==1 && d.showingLive && d.captions.isShown());
    runOnMainSync(()->d.expand.performClick());expect("return to search",()->!d.full && c.isShown() && lookup(c,"海岸线")!=null && c.query.getText().toString().equals("Drive"));
    runOnMainSync(()->c.play.performClick());expect("pause real session",()->!b.playing());
    runOnMainSync(()->{c.nav[0].performClick();c.nav[3].performClick();c.nav[1].performClick();});
    expect("rapid tabs last wins",()->c.isShown() && c.mode==Cockpit.LIB && c.goal==0 && c.nav[1].isSelected());
    runOnMainSync(()->{c.nav[3].performClick();c.postDelayed(()->c.nav[0].performClick(),90);});
    expect("redirect in flight",()->c.isShown() && c.mode==Cockpit.HOME && c.goal==0 && c.nav[0].isSelected());
    click("最近播放     ›");
    expect("recent tracks",()->c.isShown() && c.mode==Cockpit.TRACKS && lookup(c,"暮色公路")!=null);
    shot("recent221");
    expect("one row per recent song",()->{int count=0;for(MusicSurface.Entry e:c.displayed.values())if(e.title().equals("暮色公路"))count++;return count==1;});
    runOnMainSync(()->{b.setLyrics("[00:00]时间轴测试一\n[00:02]时间轴测试二");b.publish();c.open(1);});
    expect("record stops when paused",()->!d.cover.spinning);
    expect("LRC takes precedence",()->d.list.isShown() && !d.captions.isShown() && d.list.getCount()==2);
    runOnMainSync(()->{b.setLyrics("");b.publish();});
    expect("live resumes without LRC",()->d.showingLive && d.captions.isShown());
    runOnMainSync(()->d.expand.performClick());click("暮色公路");
    expect("recent row plays correct track",()->b.playing() && b.title.equals("暮色公路") && b.liveLine.startsWith("测试字幕 A"));
    runOnMainSync(()->{c.nav[2].performClick();c.query.setText("Drive");c.submit();});
    expect("early search submission",()->c.mode==Cockpit.SEARCH && c.goal==0 && lookup(c,"海岸线")!=null);
    runOnMainSync(()->b.controls.pause());
  }
  void expect(String label, BooleanSupplier condition) throws Exception {
    long started=SystemClock.elapsedRealtime();
    CountDownLatch pass = new CountDownLatch(1);
    Handler h = new Handler(Looper.getMainLooper());
    Runnable probe = new Runnable() {
      public void run() { if (condition.getAsBoolean()) pass.countDown(); else h.postDelayed(this,100); }
    };
    h.post(probe);
    boolean ok = pass.await(40, TimeUnit.SECONDS); h.removeCallbacks(probe);
    if (!ok) {
      if(fixture && d!=null){Cockpit c=d.cockpit;result.append("mode="+c.mode+" goal="+c.goal+" steps="+c.steps+" original="+c.manual+" focused="+c.query.hasFocus()+" shown="+c.isShown()+" hostSearch="+c.current.search()+"\n");shot("failure22");}
      throw new AssertionError(label);
    }
    result.append(label).append(" OK ").append(SystemClock.elapsedRealtime()-started).append(" ms\n");
  }
  int emptyLogin(android.view.accessibility.AccessibilityNodeInfo node) {
    if (node == null) return 0;
    if ("android.widget.EditText".contentEquals(String.valueOf(node.getClassName()))) return android.text.TextUtils.isEmpty(node.getText()) || node.isShowingHintText() ? 1 : -10;
    int n=0;
    for(int i=0;i<node.getChildCount();i++) n+=emptyLogin(node.getChild(i));
    return n;
  }
  void shot(String name) throws Exception {
    long deadline = SystemClock.elapsedRealtime() + 45000;
    Bitmap image;
    do {
      // Playback advances every 300 ms. Wait for a composed frame, not accessibility silence.
      CountDownLatch frame = new CountDownLatch(1);
      runOnMainSync(() -> {Deck screen=OemBridge.live.screen;if(screen!=null)screen.postOnAnimationDelayed(frame::countDown, fixture ? 2100 : 420);else frame.countDown();});
      if(OemBridge.live.screen==null)throw new AssertionError("host window closed");
      if (!frame.await(8, TimeUnit.SECONDS)) throw new AssertionError("frame timeout");
      image = getUiAutomation().takeScreenshot();
      boolean ready = Color.red(image.getPixel(image.getWidth()*3/4,image.getHeight()/2)) > 5;
      if (name.equals("login") || name.equals("player")) {
        int x = OemBridge.live.screen.flutter.getWidth()/2;
        boolean logo = false;
        for (int y=70; y<image.getHeight()/3; y+=3) {
          int color = image.getPixel(x,y);
          if (Color.red(color)>165 && Color.green(color)<105) { logo = true; break; }
        }
        ready &= logo;
      }
      if (ready) break;
      image.recycle();
      if (SystemClock.elapsedRealtime() > deadline) throw new AssertionError("no rendered frame");
    } while (true);
    try (java.io.FileOutputStream out = new java.io.FileOutputStream(new java.io.File(getTargetContext().getExternalFilesDir(null),name+".png"))) {
      image.compress(Bitmap.CompressFormat.PNG,100,out);
    }
    image.recycle();
  }
  void state(boolean play) {
    session.setPlaybackState(new PlaybackStateCompat.Builder().setActions(ACTION_SEEK_TO|ACTION_SKIP_TO_QUEUE_ITEM|ACTION_PLAY|ACTION_PAUSE|ACTION_SKIP_TO_NEXT|ACTION_SKIP_TO_PREVIOUS|ACTION_SET_REPEAT_MODE)
      .setActiveQueueItemId(1).setState(play?STATE_PLAYING:STATE_PAUSED,42000,play?1:0).build());
  }
  void metadata(boolean second) {
    MediaMetadataCompat.Builder m = new MediaMetadataCompat.Builder().putString(METADATA_KEY_MEDIA_ID,second?"b":"a")
        .putString(METADATA_KEY_TITLE,second?"海岸线":"暮色公路").putString(METADATA_KEY_ARTIST,"旅人").putString(METADATA_KEY_ALBUM,"沿海日记").putLong(METADATA_KEY_DURATION,198000);
    if (!second) m.putBitmap(METADATA_KEY_ALBUM_ART,art).putString("lyrics","[00:00.00]第一段 · 出发\n[00:40.00]第二段 · 山海之间\n[01:20.00]第三段 · 沿岸\n[02:00.00]第四段 · 夜色");
    session.setMetadata(m.build());
  }
  public void onStart() {
    Bundle out = new Bundle(); int code = Activity.RESULT_CANCELED;
    try {
      Context ctx = getTargetContext();
      ctx.startActivity(new Intent().setClassName(ctx,"com.trim.music.SplashActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      if(fixture){getUiAutomation();library();code=Activity.RESULT_OK;return;}
      // Stop if this is not the blank login screen of the test device.
      android.app.UiAutomation ui = getUiAutomation();
      long until = SystemClock.elapsedRealtime()+45000;
      while (emptyLogin(ui.getRootInActiveWindow()) < 3) {
        if (SystemClock.elapsedRealtime()>until) throw new AssertionError("blank login screen required");
        ui.waitForIdle(500, 5000);
      }
      result.append("blank login inputs OK\n");
      shot("login");
      expect("official host, controller and split", () -> { b=OemBridge.live; return b!=null && (d=b.screen)!=null && b.controls!=null && d.isShown() && d.getWidth()>0 && d.flutter.getWidth()+d.getWidth()==d.root.getWidth(); });
      try (java.io.InputStream in=ctx.getAssets().open("zeekr-road.png")) {
        BitmapFactory.Options opts=new BitmapFactory.Options(); opts.inSampleSize=4; Bitmap road=BitmapFactory.decodeStream(in,null,opts);
        art=Bitmap.createBitmap(road,road.getWidth()-road.getHeight(),0,road.getHeight(),road.getHeight());
      }
      runOnMainSync(() -> {
        session=new MediaSessionCompat(ctx,"test-session");
        session.setCallback(new MediaSessionCompat.Callback(){
          public void onPause(){ paused=true; state(false); }
          public void onPlay(){ resumed=true; state(true); }
          public void onSkipToQueueItem(long id){selected=id;}
          public void onSkipToNext(){next=true;}
          public void onSkipToPrevious(){previous=true;}
          public void onSeekTo(long value){seek=value;}
        });
        session.setQueue(Arrays.asList(new QueueItem(new MediaDescriptionCompat.Builder().setTitle("暮色公路").setSubtitle("旅人").setMediaId("a").build(),1),new QueueItem(new MediaDescriptionCompat.Builder().setTitle("海岸线").setSubtitle("旅人").setMediaId("b").build(),2)));
        b.bind(this,session); metadata(false); state(true);
      });
      expect("metadata, art and progress", () -> b.art!=null && d.title.getText().toString().equals("暮色公路") && b.position()>42250 && d.seek.getProgress()>0 && d.cover.getHeight()>0);
      shot("player");
      runOnMainSync(() -> d.play.performClick()); expect("pause", () -> paused && !b.playing());
      runOnMainSync(() -> d.play.performClick()); expect("resume", () -> resumed && b.playing());
      runOnMainSync(() -> { d.expand.performClick(); d.tabs[1].performClick(); });
      expect("focus, lyrics and time index", () -> d.full && d.getWidth()==d.root.getWidth() && d.list.getCount()==4 && d.lastLine==1);
      shot("lyrics");
      runOnMainSync(() -> { d.list.performItemClick(null,2,2); d.controls.getChildAt(1).performClick(); d.controls.getChildAt(3).performClick(); });
      expect("lyric seek, previous, next", () -> seek==80000 && next && previous);
      runOnMainSync(() -> d.tabs[0].performClick());
      expect("full player", () -> d.full && d.player.getWidth()==d.body.getWidth());
      shot("focus");
      runOnMainSync(() -> { d.expand.performClick(); d.tabs[2].performClick(); });
      expect("split and queue", () -> !d.full && d.getWidth()<d.root.getWidth() && d.list.getCount()==2);
      runOnMainSync(() -> b.search("播放旅人的海岸线",new Bundle()));
      expect("voice to selected queue ID", () -> selected==2);
      runOnMainSync(() -> metadata(true));
      expect("track change clears obsolete lyrics and cover", () -> b.title.equals("海岸线") && b.lines.isEmpty() && b.art==null);
      runOnMainSync(() -> OemBridge.release(this));
      expect("session released", () -> b.controls==null && b.queue.isEmpty() && b.title.isEmpty());
      code=Activity.RESULT_OK;
    } catch(Throwable e){result.append(android.util.Log.getStackTraceString(e));}
    finally { if(session!=null) runOnMainSync(() -> session.release()); out.putString("stream",result.toString()); finish(code,out); }
  }
}
