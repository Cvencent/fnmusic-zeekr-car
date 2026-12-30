package com.cvencent.fnmusic.zeekr.oem;

import android.support.v4.media.session.PlaybackStateCompat;
import java.util.concurrent.FutureTask;
import static android.support.v4.media.session.PlaybackStateCompat.*;

/** Run against DriveChecks' simulated session, initially playing track a. */
final class LoadingChecks {
  private static void main(DriveChecks t,Runnable action)throws Exception{
    FutureTask<Void> task=new FutureTask<>(action,null);
    t.runOnMainSync(task);task.get();
  }
  private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
  private static void state(DriveChecks t,int code)throws Exception{
    main(t,()->t.session.setPlaybackState(new PlaybackStateCompat.Builder()
        .setActions(ACTION_PLAY|ACTION_PAUSE).setState(code,42000,code==STATE_PLAYING?1:0).build()));
    t.expect("session state "+code,()->OemBridge.live.state.getState()==code);
  }
  static void run(DriveChecks t)throws Exception{
    OemBridge b=OemBridge.live;
    t.expect("playing fixture",()->b.playing() && !b.loading());
    int count=b.touchDispatches;
    main(t,()->{
      b.originalPlayTapped();b.playPressed();
      check(b.loading() && b.playing() && b.touchDispatches==count,"old track caused a second command");
    });
    state(t,STATE_PLAYING);
    main(t,()->{
      check(b.loading(),"old progress dismissed the new request");
      t.metadata(true);
    });
    t.expect("track changed",()->b.id.equals("b") && !b.loading());
    state(t,STATE_PAUSED);
    main(t,()->{
      b.originalPlayTapped();b.playPressed();
      int serial=b.playGeneration();
      b.search("继续播放",null);
      check(b.loading() && b.touchDispatches==count && serial==b.playGeneration(),"duplicate start");
      check(b.screen.play.performLongClick() && !b.loading(),"long press did not stop waiting");
      b.originalPlayTapped();
    });
    state(t,STATE_CONNECTING);
    t.expect("connecting",b::loading);
    int calls=t.playCalls,serial=b.playGeneration();
    main(t,()->{
      b.search("继续播放",null);
      new CarCommands(b,null).run(0x2000001,new org.json.JSONObject(),(ok,msg)->{});
      check(b.playGeneration()==serial && b.loading(),"voice or widget superseded in-flight start");
    });
    t.waitForIdleSync();
    check(t.playCalls==calls,"duplicate transport play while connecting");
    state(t,STATE_BUFFERING);
    main(t,()->{
      int generation=b.playGeneration();
      b.beginSkip(generation);b.endSkip(generation);
      check(b.loading() && b.playHint().contains("缓冲"),"skip ended before same-state buffer");
    });
    t.result.append("voice + widget join start without onPlay, skip preserves buffer OK\n");
    t.expect("buffer hint",()->b.loading() && b.playHint().contains("缓冲") && b.pauseAvailable());
    state(t,STATE_PLAYING);
    t.expect("started",()->!b.loading());
    state(t,STATE_BUFFERING);
    t.expect("mid-stream buffering",b::loading);
    main(t,b::playPressed);
    t.expect("buffer pause",()->!b.loading() && b.state.getState()==STATE_PAUSED);
    main(t,b::originalPlayTapped);
    state(t,STATE_ERROR);
    t.expect("failed",()->!b.loading());
    state(t,STATE_BUFFERING);
    t.expect("retry buffering",b::loading);
    java.lang.reflect.Field timer=OemBridge.class.getDeclaredField("loadTimeout");
    timer.setAccessible(true);
    main(t,(Runnable)timer.get(b));
    state(t,STATE_CONNECTING);
    main(t,()->{
      check(b.loading() && b.touchDispatches==count,"long buffer lost feedback or retriggered playback");
      check(b.cancelWait() && !b.loading(),"long buffer cannot be cancelled");
    });
    state(t,STATE_PAUSED);
    main(t,()->{
      b.originalPlayTapped();
      try{((Runnable)timer.get(b)).run();}catch(IllegalAccessException ex){throw new AssertionError(ex);}
      check(!b.loading() && b.touchDispatches==count,"unconfirmed start did not time out");
      t.metadata(false);t.state(true);
    });
    t.expect("fixture restored",()->b.playing() && b.id.equals("a") && !b.loading());
    main(t,()->{
      String title=b.title;
      java.util.List<android.support.v4.media.session.MediaSessionCompat.QueueItem> queue=b.queue;
      PlaybackStateCompat state=b.state;
      try{
        b.title="";
        b.state=new PlaybackStateCompat.Builder().setState(STATE_BUFFERING,42000,0).setActions(0).build();
        check(!queue.isEmpty() && b.skipAvailable(true) && b.skipAvailable(false),"queue lost transports on empty metadata");
        b.queue=java.util.Collections.emptyList();
        check(!b.skipAvailable(true) && !b.skipAvailable(false),"empty session enabled transports");
        b.state=new PlaybackStateCompat.Builder().setState(STATE_ERROR,42000,0).setActions(ACTION_SKIP_TO_NEXT).build();
        check(b.skipAvailable(true) && !b.skipAvailable(false),"wrong skip direction on error");
        b.state=new PlaybackStateCompat.Builder().setState(STATE_CONNECTING,42000,0).setActions(ACTION_SKIP_TO_PREVIOUS).build();
        check(!b.skipAvailable(true) && b.skipAvailable(false),"wrong skip direction on connecting");
      }finally{b.title=title;b.queue=queue;b.state=state;}
    });
    t.result.append("loading: tap, stale progress, track change, cancel, start, buffer, pause, error, timeout and empty metadata transports OK\n");
  }
}
