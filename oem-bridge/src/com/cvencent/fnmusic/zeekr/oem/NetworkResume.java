package com.cvencent.fnmusic.zeekr.oem;

import android.content.Context;
import android.net.*;
import android.os.SystemClock;
import android.support.v4.media.session.PlaybackStateCompat;
import static android.support.v4.media.session.PlaybackStateCompat.*;

/** Main-thread recovery for one known track. Connectivity alone never starts playback. */
final class NetworkResume extends ConnectivityManager.NetworkCallback {
  private static final long[] BACKOFF={1500,3500,7000,14000,28000,45000};
  private static final long STALL=25000, LIFETIME=600000;
  final OemBridge bridge;
  final ConnectivityManager network;
  boolean registered,online,interrupted;
  String track="";
  private int generation,ticket,attempt,probe;
  private long deadline,notBefore,stalledUntil,position,buffered,ownerDeadline;
  private long initialPauseUntil,initialPosition;
  private boolean wasPlaying,paused;
  private final Runnable expire=this::cancel;
  final Runnable retry=this::resume;
  NetworkResume(OemBridge b){
    bridge=b;network=(ConnectivityManager)b.ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
    try{
      network.registerDefaultNetworkCallback(this);registered=true;online=validated();
    }catch(RuntimeException unavailable){EventLog.log("网络","未启用网络恢复监听");}
  }
  boolean validated(){
    try{
      NetworkCapabilities c=network.getNetworkCapabilities(network.getActiveNetwork());
      return c!=null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }catch(RuntimeException ignored){return false;}
  }
  public void onLost(Network n){bridge.main.post(()->changed(validated()));}
  public void onCapabilitiesChanged(Network n,NetworkCapabilities c){bridge.main.post(()->changed(validated()));}
  private boolean enabled(){return registered && bridge.prefs.getBoolean("resumeNetwork",true);}
  private boolean current(){
    return !track.isEmpty() && track.equals(bridge.id) && generation==bridge.playGeneration()
        && SystemClock.elapsedRealtime()<deadline && enabled();
  }
  private void arm(){
    cancel();
    if(!enabled() || bridge.id.isEmpty())return;
    generation=bridge.playGeneration();track=bridge.id;
    deadline=SystemClock.elapsedRealtime()+LIFETIME;
    bridge.main.postDelayed(expire,LIFETIME);
  }
  // A new explicit Play gets a fresh window even after a long suspend. An
  // unchanged PAUSED session is never sufficient evidence of a failure.
  void paused(){cancel();paused=true;}
  void requested(){
    paused=false;arm();
    if(recoverable(bridge.state))state(bridge.state);
    else if(current() && bridge.state!=null && bridge.state.getState()==STATE_PAUSED){
      initialPosition=bridge.state.getPosition();initialPauseUntil=SystemClock.elapsedRealtime()+3000;
    }
  }
  void joinBuffer(){if(!current())requested();}
  void changed(boolean up){
    if(!registered || online==up)return;
    online=up;
    if(!up){
      ++ticket;bridge.main.removeCallbacks(retry);
      if(bridge.playing() && !paused && !current())arm();
    }else if(current() && interrupted){
      notBefore=Math.max(notBefore,SystemClock.elapsedRealtime()+BACKOFF[0]);
      schedule();
    }
  }
  private static boolean recoverable(PlaybackStateCompat state){
    int s=state==null?STATE_NONE:state.getState();
    return s==STATE_ERROR || s==STATE_BUFFERING || s==STATE_CONNECTING;
  }
  private boolean echoedPause;
  void state(PlaybackStateCompat state){
    // Some sessions echo the pre-play position while starting. Ignore that
    // snapshot briefly, never an explicit pause, a seek or a pause after buffering.
    if(initialPauseUntil!=0){
      if(SystemClock.elapsedRealtime()<initialPauseUntil && current() && state!=null
          && state.getState()==STATE_PAUSED && state.getPosition()==initialPosition){echoedPause=true;return;}
      if(echoedPause && SystemClock.elapsedRealtime()>=initialPauseUntil)cancel();
      initialPauseUntil=0;echoedPause=false;
    }
    if(state!=null && state.getState()==STATE_PLAYING){
      if(!track.isEmpty() && (online || interrupted || !current()))cancel();
      wasPlaying=!paused;
      return;
    }
    if(!recoverable(state)){cancel();paused=false;return;}
    if(wasPlaying && track.isEmpty())arm();
    wasPlaying=false;
    if(!current()){cancel();return;}
    long now=SystemClock.elapsedRealtime();
    if(!interrupted)notBefore=now+BACKOFF[0];
    interrupted=true;
    if(state.getState()==STATE_ERROR)stalledUntil=0;
    else if(stalledUntil==0 || state.getPosition()!=position || state.getBufferedPosition()>buffered){
      position=state.getPosition();buffered=state.getBufferedPosition();stalledUntil=now+STALL;
    }
    schedule();
  }
  private void schedule(){
    bridge.main.removeCallbacks(retry);
    if(online && interrupted && attempt<BACKOFF.length)
      bridge.main.postDelayed(retry,Math.max(0,Math.max(notBefore,stalledUntil)-SystemClock.elapsedRealtime()));
  }
  void cancel(){
    bridge.main.removeCallbacks(expire);bridge.main.removeCallbacks(retry);
    ++ticket;track="";interrupted=wasPlaying=echoedPause=false;attempt=probe=0;
    initialPauseUntil=stalledUntil=notBefore=0;
  }
  private void resume(){
    if(!current() || !online || !interrupted || attempt>=BACKOFF.length){cancel();return;}
    // The media center can start much later than the radio. Back off owner
    // queries independently, spending a play attempt only after confirmation.
    int token=++ticket;
    long now=SystemClock.elapsedRealtime();
    ownerDeadline=now+3000;
    probe=Math.min(probe+1,BACKOFF.length-1);
    notBefore=now+BACKOFF[probe];
    schedule();
    bridge.resumeOwner(this,token);
  }
  boolean pending(int token){
    return token==ticket && SystemClock.elapsedRealtime()<ownerDeadline && current() && online && interrupted;
  }
  boolean consume(int token){
    if(!pending(token) || !recoverable(bridge.state) || bridge.controls==null || !bridge.can(ACTION_PLAY)
        || SystemClock.elapsedRealtime()<stalledUntil)return false;
    ++ticket;++attempt;
    probe=Math.min(attempt,BACKOFF.length-1);
    long now=SystemClock.elapsedRealtime();
    notBefore=now+BACKOFF[probe];
    if(bridge.state.getState()!=STATE_ERROR)stalledUntil=now+STALL;
    schedule();
    return true;
  }
  void close(){
    cancel();if(!registered)return;registered=false;
    try{network.unregisterNetworkCallback(this);}catch(RuntimeException ignored){}
  }
}
