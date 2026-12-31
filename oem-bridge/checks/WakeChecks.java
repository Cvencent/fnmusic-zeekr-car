package com.cvencent.fnmusic.zeekr.oem;

import android.os.SystemClock;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import java.util.concurrent.FutureTask;
import static android.support.v4.media.session.PlaybackStateCompat.*;

/** Isolated DriveChecks case. Only the decoder responses and connectivity events are scripted. */
final class WakeChecks extends MediaSessionCompat.Callback {
  private final DriveChecks t;
  private final OemBridge b=OemBridge.live;
  private int plays,pauses;
  private long firstRetry,secondRetry;

  private WakeChecks(DriveChecks test){t=test;}
  private void main(Runnable action)throws Exception{
    FutureTask<Void> task=new FutureTask<>(action,null);
    t.runOnMainSync(task);task.get();
  }
  private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
  public void onPlay(){
    ++plays;
    if(plays==2)firstRetry=SystemClock.elapsedRealtime();
    if(plays==3){secondRetry=SystemClock.elapsedRealtime();t.state(true);return;}
    t.session.setPlaybackState(new PlaybackStateCompat.Builder().setActions(ACTION_PLAY|ACTION_PAUSE)
        .setActiveQueueItemId(1).setState(STATE_ERROR,42000+plays,0).build());
  }
  // Leave ERROR visible so a subsequent PAUSED state cannot mask a missed cancellation.
  public void onPause(){++pauses;}

  private void failedRequest(int call)throws Exception{
    main(()->{b.network.changed(false);b.beforePlay(b::playCurrent);});
    t.expect("failed play "+call,()->plays==call && b.state.getState()==STATE_ERROR
        && b.state.getPosition()==42000+call && b.network.interrupted && b.network.track.equals(b.id));
    main(()->check(!b.network.online && t.center.owner.equals("com.trim.music"),"unexpected network or source"));
  }
  private void recover()throws Exception{
    failedRequest(1);
    int requests=t.center.requests,reads=t.center.ownerReads;
    SystemClock.sleep(1800);
    long up=SystemClock.elapsedRealtime();
    main(()->{check(plays==1,"retried offline");b.network.changed(true);});
    t.expect("first retry failed",()->plays==2 && b.state.getState()==STATE_ERROR
        && b.state.getPosition()==42002 && b.network.interrupted);
    t.expect("second retry playing",()->plays==3 && b.playing() && !b.network.interrupted && b.network.track.isEmpty());
    main(()->{
      check(firstRetry-up>=1450 && secondRetry-up>=4900,"play retries too early");
      check(t.center.ownerReads>=reads+2 && t.center.requests==requests,"retry skipped owner checks or reclaimed source");
      check(plays==3 && b.activeId()==1,"wrong track or extra play");
      t.result.append("wake ERROR ERROR PLAYING, retry ms="+(firstRetry-up)+","+(secondRetry-up)+" source claims=0\n");
    });
  }
  private void cancel(boolean other,int call)throws Exception{
    failedRequest(call);
    int requests=t.center.requests;
    main(()->b.network.changed(true));
    if(other)t.center.other();else main(b::pausePlayback);
    String label=other?"source loss":"explicit pause";
    t.expect(label+" cancels wake",()->!b.network.interrupted && b.network.track.isEmpty() && (other || pauses>0));
    main(()->{b.network.changed(false);b.network.changed(true);});
    SystemClock.sleep(2100);
    main(()->{
      check(plays==call && !b.playing() && t.center.requests==requests,label+" revived playback");
      if(other)check(t.center.owner.equals("another.app"),"foreign source lost");
      t.result.append("wake "+label+" cancelled, extra plays=0 source claims=0\n");
    });
  }
  static void run(DriveChecks t)throws Exception{
    WakeChecks test=new WakeChecks(t);
    OemBridge b=test.b;
    t.expect("wake initial session",()->b.playing() && b.activeId()==1 && t.center.registered && t.center.published>0);
    test.main(()->{
      check(b.network.registered && b.prefs.getBoolean("resumeNetwork",true),"network recovery disabled");
      b.pausePlayback();
    });
    t.expect("wake paused before request",()->b.state.getState()==STATE_PAUSED);
    test.main(()->t.session.setCallback(test));
    test.recover();
    test.main(()->t.state(false));
    t.expect("paused before cancellation checks",()->b.state.getState()==STATE_PAUSED);
    test.cancel(false,4);
    test.cancel(true,5);
  }
}
