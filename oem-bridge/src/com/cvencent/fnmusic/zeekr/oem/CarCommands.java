package com.cvencent.fnmusic.zeekr.oem;

import android.os.SystemClock;
import android.support.v4.media.RatingCompat;
import android.support.v4.media.session.MediaSessionCompat.QueueItem;
import com.cvencent.fnmusic.zeekr.car.media.CarMediaLink;
import java.util.function.*;
import org.json.JSONObject;
import static android.support.v4.media.session.PlaybackStateCompat.*;

/** Shared execution and verification for main-display controls and EVA. */
final class CarCommands {
  final OemBridge b;
  private final CarMediaLink link;
  CarCommands(OemBridge bridge,CarMediaLink mediaLink){b=bridge;link=mediaLink;}
  private JSONObject selection;
  private boolean currentQueue(JSONObject q){
    return link.publishedQueue(q.optString("listId"));
  }
  private QueueItem resolve(long key){
    QueueItem match=null;
    for(QueueItem row:b.queue)if(row!=null && row.getQueueId()==key){
      if(match!=null)return null;
      match=row;
    }
    return match;
  }
  private boolean playingItem(QueueItem row){
    if(!b.playing() || b.activeId()!=row.getQueueId())return false;
    String media=row.getDescription().getMediaId();
    if(media!=null && !media.isEmpty() && media.length()<=180 && !media.contains("://"))return media.equals(b.id);
    CharSequence title=row.getDescription().getTitle();
    return title!=null && title.length()>0 && b.title.contentEquals(title);
  }
  void run(int op, JSONObject q, BiConsumer<Boolean,String> done){
    String id=b.id;
    if(b.controls==null || q.optInt("playUseScreen",0)!=0 || !id.equals(q.optString("expectedMediaId",id))){
      done.accept(false,"当前播放会话已变化");return;
    }
    if(op==-2){
      long key=q.optLong("queueId",-1);
      QueueItem row=key<0?null:resolve(key);
      if(row==null || !currentQueue(q)){done.accept(false,"队列已更新");return;}
      if(b.nativeQueue!=null && b.nativeQueue.usingRows()){b.nativeQueue.start(NativeQueue.READ,row,done);return;}
      if(selection!=null && selection.optLong("queueId")==key && currentQueue(selection)){
        done.accept(false,"正在切换到所选歌曲");return;
      }
      selection=q;
      BiConsumer<Boolean,String> finish=(ok,msg)->{if(selection==q)selection=null;done.accept(ok,msg);};
      b.beforePlay(()->{
        if(selection!=q || b.controls==null || !id.equals(b.id) || !currentQueue(q)){
          finish.accept(false,"当前播放会话已变化");return;
        }
        execute(op,q,id,finish);
      },error->finish.accept(false,error));
      return;
    }
    if(op==0x2000004 || op==0x2000008){b.health.skip(op==0x2000004,done);return;}
    // A second Play joins the in-flight request. Do not supersede its source
    // grant or clear its spinner. Still wait for actual playback to confirm it.
    if(op==0x2000001 && b.startPending()){
      if(b.deferResume(()->{
        if(b.playing())execute(op,q,id,done);
        else run(op,q,done);
      },error->done.accept(false,error)))return;
      execute(op,q,id,done);return;
    }
    if(op==0x2000001 || op==0x4001000){
      if(op==0x4001000 && (!b.can(ACTION_SEEK_TO) || b.length<=0)){
        done.accept(false,"当前歌曲不支持重播");return;
      }
      b.beforePlay(()->{
        if(b.controls==null || !id.equals(b.id)){done.accept(false,"当前播放会话已变化");return;}
        execute(op,q,id,done);
      },error->done.accept(false,error));
      return;
    }
    execute(op,q,id,done);
  }
  private void execute(int op,JSONObject q,String id,BiConsumer<Boolean,String> done){
    String message; BooleanSupplier confirmed;
    boolean firstPlay=op==0x2000001 && b.title.isEmpty();
    try {
      switch(op){
        case 0x10000001: case 0x10000002:
          String reply=op==0x10000001?b.title:b.artist;
          done.accept(!reply.isEmpty(),reply.isEmpty()?"暂未收到歌曲信息":(op==0x10000001?"这首歌叫":"歌手是")+reply);return;
        case 0x2000001:
          if(!b.playCurrentOrRecent()){done.accept(false,"请在飞牛首页选择歌曲");return;}
          confirmed=()->!b.loading() && b.playing() && (!firstPlay || (!b.title.isEmpty() && b.position()>0));message="正在播放";break;
        case 0x2000002: case 0x2002000:
          boolean stop=op==0x2002000 && b.can(ACTION_STOP);
          if(stop){b.pauseRequested();b.controls.stop();}else b.pausePlayback();
          confirmed=()->b.state!=null && (b.state.getState()==STATE_PAUSED || b.state.getState()==STATE_STOPPED);
          message=stop?"已停止播放":"已暂停";break;
        case 0x4001000: case 0x4002000: case 0x4004000: case 0x4020000:
          if(!b.can(ACTION_SEEK_TO) || b.length<=0){done.accept(false,"当前歌曲不支持调整进度");return;}
          String seconds=q.optString("mediaCtrl","");
          if(seconds.isEmpty() && op!=0x4020000)seconds="10";
          if(!seconds.matches("[0-9]{1,7}"))throw new IllegalArgumentException();
          long amount=Long.parseLong(seconds)*1000L;
          long target=op==0x4001000?0:op==0x4002000?b.position()+amount:op==0x4004000?Math.max(0,b.position()-amount):amount;
          if(target>=b.length){done.accept(false,"指定进度超出歌曲时长");return;}
          android.support.v4.media.session.PlaybackStateCompat before=b.state;
          b.controls.seekTo(target);
          if(op==0x4001000 && !b.playing())b.controls.play();
          // A delayed UI tick can overshoot the target even though the session
          // already acknowledged it. Require a fresh sample from the same track.
          confirmed=()->id.equals(b.id) && b.state!=null && b.state!=before && b.state.getPosition()>=0
              && Math.abs(b.state.getPosition()-target)<1800 && (op!=0x4001000 || b.playing());
          message="已调整进度";break;
        case 0x2000400:
          int value=q.getInt("modeType");
          if(value<0 || value>3)throw new IllegalArgumentException();
          if(b.nativeQueue!=null){b.nativeQueue.start(value==3?NativeQueue.CYCLE:value,null,done);return;}
          int mode=value==3?((b.shuffle>0?2:b.repeat==1?1:0)+1)%3:value;
          int repeat=mode==1?1:2,shuffle=mode==2?1:0;
          if((b.repeat!=repeat && !b.can(ACTION_SET_REPEAT_MODE)) || (Math.max(0,b.shuffle)!=shuffle && !b.can(ACTION_SET_SHUFFLE_MODE))){done.accept(false,"飞牛当前未开放这个播放模式");return;}
          if(b.repeat!=repeat)b.controls.setRepeatMode(repeat);
          if(Math.max(0,b.shuffle)!=shuffle)b.controls.setShuffleMode(shuffle);
          confirmed=()->b.repeat==repeat && Math.max(0,b.shuffle)==shuffle;
          message=new String[]{"已列表循环","已单曲循环","已随机播放"}[mode];break;
        case 0x2000010: case 0x2000020:
          boolean like=op==0x2000010;
          if(!b.can(ACTION_SET_RATING) || b.ratingStyle()!=RatingCompat.RATING_HEART || id.isEmpty()){
            done.accept(false,"飞牛未开放收藏控制，请在曲库中操作");return;
          }
          b.controls.setRating(RatingCompat.newHeartRating(like));
          confirmed=()->id.equals(b.id) && b.favorite()!=null && b.favorite()==like;message=like?"已收藏":"已取消收藏";break;
        case -2:
          QueueItem match=resolve(q.getLong("queueId"));
          if(match==null || (b.nativeQueue!=null && b.nativeQueue.usingRows())){done.accept(false,"队列已更新");return;}
          if(!playingItem(match) && !b.dispatchSelection(match)){done.accept(false,"当前会话不支持选歌");return;}
          confirmed=()->playingItem(match);message="正在播放所选歌曲";break;
        default:done.accept(false,"暂不支持这条指令");return;
      }
      // The first HLS request also loads the track and creates the decoder.
      // Dispatch immediately. Only the asynchronous confirmation gets extra time.
      int generation=b.playGeneration();
      boolean transport=op==0x2000001 || op==0x2000002 || op==0x2002000 || op==0x4001000
          || op==0x4002000 || op==0x4004000 || op==0x4020000;
      long started=SystemClock.elapsedRealtime();
      long until=started+(firstPlay?20000:op==-2?12000:transport?9000:5000);
      b.main.postDelayed(new Runnable(){boolean sampled;public void run(){
        if(b.controls==null){done.accept(false,"播放服务已停止");return;}
        if(transport && generation!=b.playGeneration()){done.accept(false,"播放请求已取消");return;}
        // Ask the same controller once if the main-thread callback is delayed.
        // Never repeat the command or confirm merely because it was dispatched.
        if(transport && !sampled && !confirmed.getAsBoolean() && SystemClock.elapsedRealtime()-started>=1200){
          sampled=true;b.samplePlaybackState();
        }
        if(op==-2 && (selection!=q || !currentQueue(q))){done.accept(false,"选歌请求已失效");return;}
        if(confirmed.getAsBoolean()){done.accept(true,message);return;}
        if(SystemClock.elapsedRealtime()>=until)done.accept(false,"尚未确认执行结果");else b.main.postDelayed(this,160);
      }},100);
    }catch(Exception ex){done.accept(false,"指令参数或播放状态不匹配");}
  }
}
