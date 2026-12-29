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
  long lostAt;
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
    online=up;bridge.main.removeCallbacks(retry);
    if(!up){
      if(bridge.playing() && !bridge.id.isEmpty()){
        track=bridge.id;lostAt=SystemClock.elapsedRealtime();interrupted=false;
      }
    }else if(!track.isEmpty())bridge.main.postDelayed(retry,1500);
  }
  void state(PlaybackStateCompat state){
    if(track.isEmpty())return;
    int s=state==null?STATE_NONE:state.getState();
    if(s==STATE_ERROR)interrupted=true;
    else if(s==STATE_PAUSED || s==STATE_STOPPED || s==STATE_NONE || (s==STATE_PLAYING && online))cancel();
  }
  void cancel(){bridge.main.removeCallbacks(retry);track="";interrupted=false;}
  void resume(){
    boolean eligible=registered && online && interrupted && !track.isEmpty() && track.equals(bridge.id)
        && SystemClock.elapsedRealtime()-lostAt<=600000 && bridge.can(ACTION_PLAY) && bridge.state.getState()==STATE_ERROR
        && bridge.overlay.prefs.getBoolean("resumeNetwork",true);
    cancel();if(eligible)bridge.resumeOwner(this);
  }
  void close(){
    cancel();if(!registered)return;registered=false;
    try{network.unregisterNetworkCallback(this);}catch(RuntimeException ignored){}
  }
}
