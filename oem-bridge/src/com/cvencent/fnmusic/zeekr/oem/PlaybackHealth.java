package com.cvencent.fnmusic.zeekr.oem;

import android.os.SystemClock;
import android.support.v4.media.session.MediaControllerCompat.TransportControls;
import java.util.function.BiConsumer;
import static android.support.v4.media.session.PlaybackStateCompat.*;

/** Main-thread skip confirmation shared by screen, widget and voice requests. */
final class PlaybackHealth {
  private final OemBridge b;
  private Skip pending;
  PlaybackHealth(OemBridge bridge){b=bridge;}

  void skip(boolean forward,BiConsumer<Boolean,String> done){
    if(b.controls==null){done.accept(false,"飞牛播放服务未连接，请打开曲库重新选歌");return;}
    if(pending!=null && pending.forward==forward && pending.current() && pending.track.equals(b.id)){
      done.accept(false,"正在等待飞牛切歌，请稍候");return;
    }
    Skip request=new Skip(forward,done);
    pending=request;
    b.beforePlay(request::dispatch,error->request.finish(false,error));
  }

  private final class Skip implements Runnable {
    final TransportControls target=b.controls;
    final String track=b.id;
    final boolean forward;
    final BiConsumer<Boolean,String> done;
    final int generation=b.playGeneration()+1; // beforePlay increments once, even in Android mode
    long sentAt;
    boolean checked;
    Skip(boolean forward,BiConsumer<Boolean,String> done){this.forward=forward;this.done=done;}
    boolean current(){return pending==this && target==b.controls && generation==b.playGeneration();}
    void finish(boolean ok,String message){
      if(pending==this)pending=null;
      b.endSkip(generation);
      done.accept(ok,message);
    }
    void dispatch(){
      if(!current() || !track.equals(b.id)){finish(false,"播放请求已取消");return;}
      sentAt=SystemClock.elapsedRealtime();
      b.beginSkip(generation);
      try{
        if(forward)target.skipToNext();else target.skipToPrevious();
      }catch(RuntimeException unavailable){finish(false,"无法发送切歌指令，请重新打开飞牛曲库");return;}
      b.main.postDelayed(this,100);
    }
    public void run(){
      if(!current()){finish(false,"播放请求已取消");return;}
      long age=SystemClock.elapsedRealtime()-sentAt;
      // A session can play for minutes without callbacks. Only reconcile a pending
      // command. Never infer a stall from elapsed position or replay a relative skip.
      if((!checked && age>=2200 || age>=12000) && (b.id.isEmpty() || track.equals(b.id))){
        checked=true;
        try{b.refreshSession();}catch(RuntimeException unavailable){finish(false,"无法读取飞牛播放状态，请重新打开曲库");return;}
        if(!current()){finish(false,"播放请求已取消");return;}
      }
      int code=b.state==null?STATE_NONE:b.state.getState();
      if(!b.id.isEmpty() && !track.equals(b.id) && code!=STATE_ERROR){finish(true,"已切歌");return;}
      if(age>=12000){
        String hint=code==STATE_ERROR?"飞牛播放出错，请检查曲库连接后重新选歌":
            code==STATE_BUFFERING || code==STATE_CONNECTING?"歌曲仍在缓冲，请检查车机网络":
            "飞牛未确认切歌，请打开播放列表直接选歌";
        EventLog.log("切歌",hint);
        finish(false,hint);return;
      }
      b.main.postDelayed(this,age<2000?160:500);
    }
  }
}
