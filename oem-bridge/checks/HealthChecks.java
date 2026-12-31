package com.cvencent.fnmusic.zeekr.oem;

import android.support.v4.media.session.PlaybackStateCompat;
import static android.support.v4.media.session.PlaybackStateCompat.*;

/** Run on main, in DriveChecks' playing mock session before its network interruption test. */
final class HealthChecks {
  private static PlaybackStateCompat sample(int code){
    return new PlaybackStateCompat.Builder().setActions(ACTION_PLAY).setState(code,42000,0).build();
  }
  static void run(OemBridge b){
    NetworkResume n=b.network;
    if(!b.playing() || b.id.isEmpty() || n==null || !n.registered)throw new AssertionError("missing playing fixture");
    boolean online=n.online;
    try{
      n.online=true;n.changed(false);n.changed(true);
      if(n.interrupted || n.consume(-1))throw new AssertionError("connectivity alone requested playback");
      n.state(sample(STATE_ERROR));
      if(!n.interrupted || !b.main.hasCallbacks(n.retry))throw new AssertionError("late decoder error ignored");
      n.state(sample(STATE_PAUSED));
      if(!n.track.isEmpty() || b.main.hasCallbacks(n.retry) || n.consume(-1))throw new AssertionError("pause retained retry");
      n.paused();n.changed(false);n.state(sample(STATE_BUFFERING));n.changed(true);
      if(n.interrupted || b.main.hasCallbacks(n.retry))throw new AssertionError("buffering after pause requested playback");
      n.state(sample(STATE_PAUSED));n.state(sample(STATE_ERROR));
      if(n.interrupted || b.main.hasCallbacks(n.retry))throw new AssertionError("unrelated error armed retry");
      n.state(sample(STATE_PLAYING));n.state(sample(STATE_ERROR));
      if(!n.interrupted || !b.main.hasCallbacks(n.retry))throw new AssertionError("online playback error ignored");
    }finally{n.cancel();n.online=online;}
  }
}
