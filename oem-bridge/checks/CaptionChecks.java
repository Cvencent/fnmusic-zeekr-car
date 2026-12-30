package com.cvencent.fnmusic.zeekr.oem;

import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.support.v4.media.MediaMetadataCompat;
import android.view.WindowManager;
import android.widget.TextView;
import static android.support.v4.media.MediaMetadataCompat.*;

/** Runs against DriveChecks' local MediaSession and MockCenter on a disposable AVD. */
final class CaptionChecks {
  private static final String FIRST="窗外的灯光", SECOND="远处的海岸", TIMED="潮水退去";

  private static boolean visible(LyricWindow w,String text){
    TextView v=w.view;
    return v!=null && w.visible() && v.isAttachedToWindow() && v.isShown() && v.getWidth()>0 && v.getHeight()>0
        && text.contentEquals(v.getText()) && (w.params.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)!=0;
  }

  private static void caption(DriveChecks t,String line,String lrc){
    MediaMetadataCompat metadata=frame(line,lrc);
    t.runOnMainSync(()->t.session.setMetadata(metadata));
  }
  private static MediaMetadataCompat frame(String line,String lrc){
    MediaMetadataCompat.Builder m=new MediaMetadataCompat.Builder()
        .putString(METADATA_KEY_MEDIA_ID,"b").putString(METADATA_KEY_TITLE,"海岸线")
        .putString(METADATA_KEY_DISPLAY_TITLE,"海岸线 - 北岸乐队")
        .putString(METADATA_KEY_ARTIST,line.isEmpty()?"北岸乐队":line)
        .putString(METADATA_KEY_DISPLAY_SUBTITLE,line).putString(METADATA_KEY_ALBUM,"沿海日记")
        // A distinct duration lets the test observe delivery of an empty callback.
        .putLong(METADATA_KEY_DURATION,line.isEmpty()?197999:198000);
    if(lrc!=null)m.putString("lyrics",lrc);
    return m.build();
  }

  static void run(DriveChecks t)throws Exception{
    OemBridge b=OemBridge.live;
    LyricWindow w=b.overlay;
    if(!Build.HARDWARE.matches("ranchu|goldfish") || !Settings.canDrawOverlays(b.ctx))
      throw new AssertionError("overlay-player needs a disposable AVD with SYSTEM_ALERT_WINDOW allowed");
    android.util.DisplayMetrics panel=new android.util.DisplayMetrics();
    panel.widthPixels=2560;panel.heightPixels=1440;panel.density=1;
    if(LyricWindow.displayScale(panel)<1.6f)throw new AssertionError("low density 2K panel");
    boolean hadEnabled=w.prefs.contains("localOverlay"),enabled=w.enabled();
    boolean hadSplit=w.prefs.contains("overlayInPlayer"),split=w.inPlayer();
    try{
      t.expect("foreground split player ready",()->w.foreground && b.screen!=null && b.screen.host.hasWindowFocus()
          && b.screen.getWidth()<b.screen.root.getWidth() && b.playing() && t.center.lyric.contains("第一段"));
      t.runOnMainSync(()->w.enable(b.screen.host,true));
      t.expect("split overlay follows playback without taking focus",()->w.inPlayer() && w.foreground
          && b.screen.host.hasWindowFocus() && visible(w,"第二段 · 山海之间"));
      TextView initial=w.view;
      t.runOnMainSync(()->w.enable(b.screen.host,false));
      t.expect("independent mode removes foreground window",()->w.enabled() && !w.inPlayer() && w.foreground
          && b.playing() && w.view==null && !initial.isAttachedToWindow() && w.status().contains("桌面"));
      if(!t.getUiAutomation().performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
        throw new AssertionError("HOME failed");
      t.expect("independent overlay on launcher",()->!w.foreground && !b.screen.host.hasWindowFocus()
          && visible(w,"第二段 · 山海之间"));
      TextView onHome=w.view;
      t.runOnMainSync(()->b.controls.pause());
      t.expect("paused window detached",()->!b.playing() && w.view==null && !onHome.isAttachedToWindow() && w.enabled());
      t.runOnMainSync(()->b.controls.play());
      t.expect("resume restores timed line",()->b.playing() && visible(w,"第二段 · 山海之间"));
      t.runOnMainSync(()->{
        long next=b.position()/1000+2;
        String stamp=String.format(java.util.Locale.ROOT,"[%02d:%02d.00]",next/60,next%60);
        if(!b.setLyrics(stamp+TIMED))throw new AssertionError("timed intro fixture");
        w.run();
        if(w.view!=null || !w.status().contains("下一句"))throw new AssertionError("stale intro window");
      });
      t.expect("intro ends without another media callback",()->visible(w,TIMED));
      t.runOnMainSync(()->t.metadata(true));
      t.expect("track without lyrics clears timed text",()->b.id.equals("b") && b.lines.isEmpty() && w.view==null
          && w.status().contains("等待飞牛发送歌词") && t.center.title.equals("海岸线") && t.center.lyric.isEmpty());

      caption(t,FIRST,null);
      t.expect("live caption reaches window and vehicle",()->visible(w,FIRST) && b.artist.equals("北岸乐队")
          && t.center.lyric.contains(FIRST));
      TextView live=w.view;
      // Schedule the replacement on the same main looper as the 700 ms timeout.
      // Round trips through the instrumentation process can themselves exceed the gap.
      java.util.concurrent.CompletableFuture<Boolean> survived=new java.util.concurrent.CompletableFuture<>();
      t.runOnMainSync(()->{
        b.metadata(frame("",null));
        b.main.postDelayed(()->{
          survived.complete(b.length==197999 && w.view==live && visible(w,FIRST) && FIRST.equals(b.liveLine));
          b.metadata(frame(SECOND,null));
        },180);
      });
      if(!survived.get(8,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("short gap removed live window");
      t.result.append("short gap keeps same attached window OK\n");
      t.expect("same track appends timed subtitles",()->w.view==live && visible(w,SECOND) && FIRST.equals(b.previousLine)
          && t.center.lyric.contains(FIRST) && t.center.lyric.indexOf(SECOND)>t.center.lyric.indexOf(FIRST));
      SystemClock.sleep(800);
      t.expect("old gap timer cannot erase replacement",()->w.view==live && visible(w,SECOND) && SECOND.equals(b.liveLine));
      caption(t,"",null);
      t.expect("long silence detaches window but retains vehicle timeline",()->b.playing() && b.liveLine.isEmpty()
          && w.view==null && !live.isAttachedToWindow() && t.center.lyric.contains(FIRST) && t.center.lyric.contains(SECOND));
      caption(t,SECOND,null);
      t.expect("subtitle after silence reopens window",()->visible(w,SECOND));
      TextView beforeChange=w.view;
      t.runOnMainSync(()->t.session.setMetadata(new MediaMetadataCompat.Builder()
          .putString(METADATA_KEY_MEDIA_ID,"other-recording").putString(METADATA_KEY_TITLE,"海岸线")
          .putString(METADATA_KEY_ARTIST,"北岸乐队").putLong(METADATA_KEY_DURATION,198000).build()));
      t.expect("same title with a different ID clears live history",()->b.id.equals("other-recording")
          && b.liveLine.isEmpty() && b.previousLine.isEmpty() && w.view==null && !beforeChange.isAttachedToWindow()
          && t.center.lyric.isEmpty());
      caption(t,SECOND,null);
      t.expect("returning track starts a fresh timeline",()->visible(w,SECOND) && b.previousLine.isEmpty()
          && t.center.lyric.contains(SECOND) && !t.center.lyric.contains(FIRST));
      caption(t,SECOND,"[00:00.00]开场\n[00:40.00]"+TIMED+"\n[02:30.00]尾声");
      t.expect("same track LRC replaces live timeline",()->b.id.equals("b") && b.lines.size()==3 && visible(w,TIMED)
          && t.center.lyric.contains(TIMED) && !t.center.lyric.contains(SECOND));
      caption(t,FIRST,null);
      t.expect("subtitle refresh preserves full LRC",()->FIRST.equals(b.liveLine) && visible(w,TIMED)
          && b.lines.size()==3 && t.center.lyric.contains(TIMED));

      long before=b.position();
      try{
        t.overlayAccess(false);
        t.expect("denied overlay retains audio and OEM lyrics",()->!Settings.canDrawOverlays(b.ctx) && w.view==null
            && w.label().equals("待授权") && b.playing() && b.position()>before+500 && t.center.lyric.contains(TIMED));
      }finally{t.overlayAccess(true);}
      t.expect("overlay permission restored",()->Settings.canDrawOverlays(b.ctx));
      t.expect("regrant restores overlay without a playback callback",()->!w.foreground && visible(w,TIMED));
      TextView restored=w.view;
      t.runOnMainSync(()->restored.performLongClick());
      t.expect("long press disables local window only",()->!w.enabled() && !w.inPlayer() && w.view==null
          && !restored.isAttachedToWindow() && b.playing() && t.center.lyric.contains(TIMED));
      t.runOnMainSync(()->t.metadata(false));
      t.expect("closed overlay stays off across track changes",()->b.id.equals("a") && b.liveLine.isEmpty()
          && b.previousLine.isEmpty() && w.view==null && t.center.lyric.contains("第一段") && !t.center.lyric.contains(TIMED));
    }finally{
      t.runOnMainSync(()->{
        w.disable();
        OemBridge.release(t);
        SharedPreferences.Editor prefs=w.prefs.edit();
        if(hadEnabled)prefs.putBoolean("localOverlay",enabled);else prefs.remove("localOverlay");
        if(hadSplit)prefs.putBoolean("overlayInPlayer",split);else prefs.remove("overlayInPlayer");
        prefs.apply();
      });
    }
  }
}
