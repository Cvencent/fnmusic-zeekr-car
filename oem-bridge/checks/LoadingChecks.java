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
  static void resume(DriveChecks t)throws Exception{
    OemBridge b=OemBridge.live;
    t.expect("active session",()->b.playing() && t.center.registered && t.center.published>0);
    for(int code:new int[]{STATE_PAUSED,STATE_BUFFERING,STATE_CONNECTING}){
      t.center.speak(0x2000002,new org.json.JSONObject());
      t.expect("voice pause",()->b.state.getState()==STATE_PAUSED && t.center.answer.contains("暂停"));
      int calls=t.playCalls,requests=t.center.requests;
      if(code!=STATE_PAUSED)state(t,code);
      long sent=android.os.SystemClock.elapsedRealtime();
      t.center.speak(0x4000001,new org.json.JSONObject());
      long dispatched=android.os.SystemClock.elapsedRealtime();
      // Keep the original three-second bound and expose time spent waiting for
      // the main queue separately from the simulated decoder hold.
      main(t,()->{});
      t.result.append("resume input "+code+" binderMs="+(dispatched-sent)+" mainBarrierMs="
          +(android.os.SystemClock.elapsedRealtime()-dispatched)+"\n");
      if(code==STATE_BUFFERING){
        // Publish the simulated decoder transition from the instrumentation
        // thread. A long UI frame must not also delay the simulated decoder.
        long start=android.os.SystemClock.elapsedRealtime();
        android.os.SystemClock.sleep(1650);
        long now=android.os.SystemClock.elapsedRealtime();
        t.result.append("buffer held ms="+(now-start)+" since command ms="+(now-sent)+"\n");
        check(now-start>=1650 && now-sent<3000,"buffer transition outside resume window");
        check(t.center.answer.isEmpty() && t.center.requests==requests && t.playCalls==calls,
            "buffer claimed source or rejected early");
        t.session.setPlaybackState(new PlaybackStateCompat.Builder().setActions(ACTION_PLAY|ACTION_PAUSE)
            .setState(STATE_PAUSED,42000,0).build());
      }else if(code!=STATE_PAUSED){
        check(t.playCalls==calls,"play dispatched inside buffer");
        state(t,STATE_PAUSED);
      }
      t.expect("voice reply",()->!t.center.answer.isEmpty());
      t.result.append("resume from "+code+" play calls="+(t.playCalls-calls)+" source requests="+(t.center.requests-requests)+" reply="+t.center.answer+"\n");
      main(t,()->check(b.playing() && t.center.answer.contains("正在播放") && t.playCalls==calls+1
          && t.center.requests==requests+1,"explicit resume lost or duplicated"));
    }
    // Keep the buffer active until rejection. A late PAUSED must never start audio.
    main(t,b::pausePlayback);t.expect("pause before expiry",()->b.state.getState()==STATE_PAUSED);
    state(t,STATE_BUFFERING);
    int expiredCalls=t.playCalls,expiredRequests=t.center.requests;
    long sent=android.os.SystemClock.elapsedRealtime();
    t.center.speak(0x4000001,new org.json.JSONObject());
    t.expect("resume expired",()->!t.center.answer.isEmpty());
    long waited=android.os.SystemClock.elapsedRealtime()-sent;
    check(waited>=3000 && t.center.answer.contains("等待播放状态确认"),"wrong expiry response");
    state(t,STATE_PAUSED);
    android.os.SystemClock.sleep(350);
    main(t,()->check(!b.playing() && t.playCalls==expiredCalls && t.center.requests==expiredRequests,
        "late pause revived expired resume"));
    t.result.append("expired after ms="+waited+" late pause: play calls=0 source requests=0\n");
    // A newer Pause must cancel any deferred resume.
    main(t,b::pausePlayback);t.expect("pause for cancellation",()->b.state.getState()==STATE_PAUSED);
    state(t,STATE_BUFFERING);int calls=t.playCalls,requests=t.center.requests;
    t.center.widget(41,0,0,"");main(t,b::pausePlayback);
    t.expect("cancelled play callback",()->t.center.widgetCode!=0);
    main(t,()->check(!b.playing() && t.center.widgetCode==400 && t.playCalls==calls && t.center.requests==requests,"resumed after cancel"));
    state(t,STATE_CONNECTING);
    int serial=b.playGeneration();
    t.center.widget(41,0,0,"");main(t,()->{});t.center.other();
    t.expect("another source cancels resume",()->b.playGeneration()!=serial && t.center.widgetCode==400);
    state(t,STATE_PAUSED);
    main(t,()->check(!b.playing() && t.playCalls==calls && t.center.requests==requests,"resumed after loss"));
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
        // A delayed zero-position PLAYING report can precede the first decoder sample.
        long now=android.os.SystemClock.elapsedRealtime();
        b.state=new PlaybackStateCompat.Builder().setState(STATE_PLAYING,0,1f,now-1900).build();
        long estimated=b.position();
        b.state=new PlaybackStateCompat.Builder().setState(STATE_PLAYING,200,1f,now).build();
        long corrected=b.position();
        t.result.append("delayed start display="+estimated+" corrected="+corrected+"\n");
        check(estimated-corrected<=350,"stale zero position ran ahead of playback");
        b.state=new PlaybackStateCompat.Builder().setState(STATE_PLAYING,424,1f,now-1954).build();
        long startup=b.position();
        b.state=new PlaybackStateCompat.Builder().setState(STATE_BUFFERING,107,1f,now-1950).setBufferedPosition(107).build();
        check(startup==424 && b.position()==107 && startup-b.position()<=350,"decoder correction amplified by display");
        b.state=new PlaybackStateCompat.Builder().setState(STATE_PLAYING,1470,1f,now-6128).build();
        check(b.position()>=1470 && b.position()<=1720,"unbuffered start ran ahead of decoder");
        b.state=new PlaybackStateCompat.Builder().setState(STATE_PLAYING,40000,1f,now-1900).build();
        check(b.position()>=41900,"steady playback clock frozen");
        b.state=new PlaybackStateCompat.Builder().setState(STATE_PAUSED,5000,0,now).build();
        check(b.position()==5000,"backward seek ignored");
        b.state=new PlaybackStateCompat.Builder().setState(STATE_BUFFERING,0,0,now).build();
        check(b.position()==0,"replay during buffer ignored");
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
