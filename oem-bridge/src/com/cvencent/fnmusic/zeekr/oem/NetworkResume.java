package com.cvencent.fnmusic.zeekr.oem;

import android.content.Context;
import android.net.*;
import android.os.SystemClock;
import android.support.v4.media.session.PlaybackStateCompat;
import static android.support.v4.media.session.PlaybackStateCompat.*;

/** One retry per interrupted track. Never infer a network failure from a pause. */
final class NetworkResume extends ConnectivityManager.NetworkCallback {
  final OemBridge bridge;
  final ConnectivityManager network;
  boolean registered,online,interrupted;
  private long lostAt,restoredAt;
  private int generation;
  private boolean checkingOwner;
  private final Runnable expire=this::cancel;
  String track="";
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
  void changed(boolean up){
    if(!registered || online==up)return;
    online=up;
    if(!up){
      cancel();
      if(bridge.playing() && !bridge.id.isEmpty() && enabled()){
        generation=bridge.playGeneration();track=bridge.id;lostAt=SystemClock.elapsedRealtime();
        bridge.main.postDelayed(expire,600000);
      }
    }else if(!track.isEmpty()){
      // The decoder may report a failed segment after connectivity returns.
      restoredAt=SystemClock.elapsedRealtime();
      bridge.main.removeCallbacks(expire);
      bridge.main.postDelayed(expire,15000);
      if(interrupted)bridge.main.postDelayed(retry,1500);
    }
  }
  private boolean enabled(){return bridge.overlay.prefs.getBoolean("resumeNetwork",true);}
  void state(PlaybackStateCompat state){
    if(track.isEmpty())return;
    int s=state==null?STATE_NONE:state.getState();
    if(!track.equals(bridge.id) || generation!=bridge.playGeneration()){cancel();return;}
    if(s==STATE_ERROR){
      if(online && !interrupted)bridge.main.postDelayed(retry,1500);
      interrupted=true;
    }else if(s==STATE_PLAYING && !online)interrupted=false;
    else if(s!=STATE_BUFFERING && s!=STATE_CONNECTING)cancel();
  }
  void cancel(){
    bridge.main.removeCallbacks(expire);bridge.main.removeCallbacks(retry);
    track="";interrupted=false;checkingOwner=false;
  }
  private boolean eligible(){
    long now=SystemClock.elapsedRealtime();
    return registered && online && interrupted && !track.isEmpty() && track.equals(bridge.id)
        && generation==bridge.playGeneration() && now-lostAt<=600000 && now-restoredAt<=15000
        && bridge.controls!=null && bridge.can(ACTION_PLAY) && bridge.state.getState()==STATE_ERROR && enabled();
  }
  void resume(){
    if(checkingOwner)return;
    if(!eligible()){cancel();return;}
    checkingOwner=true;
    bridge.resumeOwner(this);
  }
  // Called only inside ifOwner after the latest controller state has been read.
  boolean consume(){
    if(!checkingOwner)return false;
    boolean allowed=eligible();cancel();return allowed;
  }
  void close(){
    cancel();if(!registered)return;registered=false;
    try{network.unregisterNetworkCallback(this);}catch(RuntimeException ignored){}
  }
}
