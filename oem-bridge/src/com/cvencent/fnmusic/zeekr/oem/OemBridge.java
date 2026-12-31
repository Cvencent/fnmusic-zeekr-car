package com.cvencent.fnmusic.zeekr.oem;

import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.*;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.*;
import android.support.v4.media.session.MediaSessionCompat.QueueItem;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import com.cvencent.fnmusic.zeekr.car.fnos.LrcParser;
import com.cvencent.fnmusic.zeekr.car.media.CarMediaLink;
import com.cvencent.fnmusic.zeekr.car.playback.RequestMatch;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static android.support.v4.media.MediaMetadataCompat.*;
import static android.support.v4.media.session.PlaybackStateCompat.*;

/** One official playback session drives both the landscape player and the vehicle. */
public final class OemBridge {
  static OemBridge live;
  final Context ctx;
  final Handler main = new Handler(Looper.getMainLooper());
  final ExecutorService io = Executors.newSingleThreadExecutor();
  private Object owner;
  private CarMediaLink link;
  NetworkResume network;
  void resumeOwner(NetworkResume source,int token){
    CarMediaLink active=link;
    if(active!=null)active.ifOwner(()->{
      if(active!=link || network!=source || !source.pending(token) || !refreshSession())return;
      if(source.consume(token)){
        EventLog.log("网络","已确认飞牛音源，尝试续播当前曲目");
        try{controls.play();}catch(RuntimeException unavailable){EventLog.log("网络","播放服务暂不可用");}
      }
    });
  }
  void playCurrent(){
    if(network!=null && link!=null)network.requested();
    controls.play();
  }
  private MediaControllerCompat controller;
  private MediaControllerCompat.Callback callback;
  private RequestMatch pending;
  private boolean dispatched;
  private String selectedId="";
  private VoiceChoices choices;
  void cancelVoice(){
    choices=null;
    if(pending!=null){
      if(link!=null)link.finishSearch(pending.ticket,"已取消点歌");
      pending=null;
    }
  }
  void dispatched(RequestMatch req){if(pending(req))dispatched=true;}
  void offer(RequestMatch req,VoiceChoices rows){
    if(!pending(req) || req.ticket==0)return;
    choices=rows;pending=null;
    try{link.respond(req.ticket,"-10000","",rows.ids(),rows.payload(ctx.getPackageName()));}
    catch(org.json.JSONException invalid){choices=null;link.finishSearch(req.ticket,"无法发送候选歌曲");}
  }
  String collectionStart;
  private String playlistFirst="";
  private long playlistPosition;
  void playlistDispatched(RequestMatch req,String first){
    if(!pending(req))return;
    playlistFirst=first;
    playlistPosition=position();
    collectionStart=playing()?id:null;
    dispatched=true;
  }
  private boolean matchesPlayback(RequestMatch req){
    if(!playlistFirst.isEmpty()){
      return !id.isEmpty() && title.equals(playlistFirst) &&
          (!id.equals(collectionStart) || position()+500<playlistPosition);
    }
    return collectionStart!=null ? !id.isEmpty() && !id.equals(collectionStart) : req.accepts(title,artist,album);
  }
  private volatile long revision;
  private volatile int artSequence;
  private final ArtworkCheck artworkCheck=new ArtworkCheck();
  private boolean listArt;
  private volatile int lyricGeneration;
  private boolean fallbackStarted;
  private Map<String,Object> lyricPayload=Collections.emptyMap();
  private String lyricTrack="",lyricArtKey="";
  private Runnable retryLyrics;
  private static final int[] RETRY_MS={350,1000,1700,3200,5200,8500,14000,20000};
  private int lyricSlices;
  private int nextCueCount;
  private boolean awaitingCues;
  private void cancelLyricsRead(){
    ++lyricGeneration;lyricSlices=0;awaitingCues=false;nextCueCount=2;
    if(retryLyrics!=null){main.removeCallbacks(retryLyrics);retryLyrics=null;}
  }
  private boolean acceptLyrics(String text,boolean fallback){
    if(text.isEmpty() || text.equals(raw))return false;
    List<LrcParser.Line> next=LrcParser.parse(text);
    if(next.isEmpty() || next.size()<lines.size())return false;
    if(next.size()==lines.size()){
      if(fallback && !NativeLyrics.broader(next,lines))return false;
      if(NativeLyrics.broader(lines,next))return false;
      boolean identical=true;
      for(int i=0;i<next.size();i++)if(next.get(i).timeMs!=lines.get(i).timeMs || !next.get(i).text.equals(lines.get(i).text)){
        identical=false;break;
      }
      if(identical)return false;
    }
    lines=next;raw=text;vehicleTimeline=timeline(next);return true;
  }
  private void readLyrics(MediaMetadataCompat item,HostLyricCache cache,int generation,int attempt){
    if(owner==null || generation!=lyricGeneration || !NativeLyrics.window(lines))return;
    retryLyrics=null;awaitingCues=false;
    // Capture the live lines on the session thread. Only the I/O worker touches MMKV.
    HostLyricCache.Match evidence=new HostLyricCache.Match(title,artist,album,length,receivedLines);
    if(!cache.partial() && receivedLines.size()>=nextCueCount)nextCueCount*=2;
    io.execute(()->{
      if(generation!=lyricGeneration)return;
      String direct=item!=null?NativeLyrics.readOffline(ctx,item):"";
      if(generation!=lyricGeneration)return;
      String timed=direct.isEmpty() || NativeLyrics.window(LrcParser.parse(direct))?cache.read(ctx,evidence):"";
      main.post(()->{
        if(owner==null || generation!=lyricGeneration || !NativeLyrics.window(lines))return;
        boolean updated=acceptLyrics(direct,true);
        if(acceptLyrics(timed,true) || updated)publish();
        if(!NativeLyrics.window(lines) || !cache.eligible() || ++lyricSlices>=256)return;
        if(cache.partial()){
          retryLyrics=()->readLyrics(null,cache,generation,attempt);
          main.postDelayed(retryLyrics,48);
          return;
        }
        // Exhausted timer retries can still be woken by a late vocal intro.
        // A cue can advance a lookup only at 2, 4 and 8 lines, never at every line.
        awaitingCues=nextCueCount<=8;
        if(!awaitingCues && attempt>=RETRY_MS.length)return;
        retryLyrics=()->readLyrics(null,cache,generation,attempt+1);
        if(attempt<RETRY_MS.length)main.postDelayed(retryLyrics,RETRY_MS[attempt]);
        checkCues();
      });
    });
  }
  private void checkCues(){
    if(!awaitingCues || receivedLines.size()<nextCueCount || retryLyrics==null)return;
    awaitingCues=false;
    main.removeCallbacks(retryLyrics);main.post(retryLyrics);
  }
  private Bitmap cachedRow(){
    return screen==null || screen.cockpit==null?null:screen.cockpit.matchedCover(title,artist);
  }
  void offerListCover(){
    if(owner==null || id.isEmpty() || (art!=null && !art.isRecycled()))return;
    Bitmap row=cachedRow();if(row==null)return;
    listArt=true;installArt(row);
  }
  private void installArt(Bitmap image){
    art=image;
    long token=++revision;
    refresh();
    io.execute(()->writeCover(image,token));
  }
  private static int edge(Bitmap image){return Math.min(image.getWidth(),image.getHeight());}
  private void readArtwork(MediaMetadataCompat metadata,String key){
    Bitmap previous=art;
    ArrayList<Bitmap> choices=new ArrayList<>(3);
    for(String field:new String[]{METADATA_KEY_ALBUM_ART,METADATA_KEY_ART,METADATA_KEY_DISPLAY_ICON}){
      Bitmap image=metadata.getBitmap(field);
      if(image==null || image.isRecycled() || image==previous || choices.contains(image))continue;
      if(previous!=null && !previous.isRecycled() && (edge(image)<edge(previous) ||
          (!listArt && !key.isEmpty() && key.equals(artworkKey) && edge(image)==edge(previous))))continue;
      choices.add(image);
    }
    LinkedHashSet<String> cached=new LinkedHashSet<>();
    if(previous==null || listArt){
      for(String field:new String[]{METADATA_KEY_ALBUM_ART_URI,METADATA_KEY_ART_URI,METADATA_KEY_DISPLAY_ICON_URI}){
        String value=field(metadata,field);
        if(value.startsWith("file:/") || value.startsWith("/"))cached.add(value);
      }
    }
    if(choices.isEmpty() && cached.isEmpty())return;
    int sequence=++artSequence;
    io.execute(()->{
      if(sequence!=artSequence)return;
      Bitmap best=null;
      for(Bitmap image:choices)if((best==null || edge(image)>edge(best)) && artworkCheck.usable(ctx,image))best=image;
      for(String local:cached){
        if(best!=null || sequence!=artSequence)break;
        best=artworkCheck.cached(ctx,local);
      }
      if(best==null)return;
      final Bitmap candidate=best;
      try{if(previous!=null && !previous.isRecycled() && candidate.sameAs(previous))return;}catch(RuntimeException unreadable){}
      main.post(()->{
        if(sequence!=artSequence || owner==null || candidate.isRecycled())return;
        if(art!=null && !art.isRecycled() && edge(art)>edge(candidate))return;
        artworkKey=key;listArt=false;installArt(candidate);
      });
    });
  }
  private Uri cover;
  private String raw = "", vehicleTimeline="", liveTimeline="", vehicleTranslation="";
  private static String cleanLine(String text){
    return text.substring(0,Math.min(512,text.length())).replace('\r',' ').replace('\n',' ').replace('\t',' ').trim();
  }
  private static void appendTimed(StringBuilder out,long ms,String text){
    long minutes=ms/60000, seconds=ms/1000%60, fraction=ms%1000;
    out.append('[');if(minutes<10)out.append('0');out.append(minutes).append(':');
    if(seconds<10)out.append('0');out.append(seconds).append('.');
    if(fraction<100)out.append('0');if(fraction<10)out.append('0');
    out.append(fraction).append(']').append(text).append('\n');
  }
  static String timeline(List<LrcParser.Line> parsed){
    StringBuilder out=new StringBuilder();
    for(LrcParser.Line line:parsed){
      String text=cleanLine(line.text);
      if(text.isEmpty())continue;
      if(out.length()+text.length()+24>65536)break;
      appendTimed(out,line.timeMs,text);
    }
    return out.toString();
  }
  String liveLine = "", previousLine = "";
  private long lastPosition = -1;
  private String artworkKey = "";
  static String liveArtist(String title, String display, String artist, String subtitle) {
    String prefix = title + " - ";
    if (title.isEmpty() || !display.startsWith(prefix) || subtitle.isEmpty() || !subtitle.equals(artist)) return "";
    String name = display.substring(prefix.length()).trim();
    return name.equals(subtitle) || subtitle.equals(title) ? "" : name;
  }
  private final Runnable clearGap=this::endCaption;
  private void endCaption(){
    if(liveLine.isEmpty())return;
    resetLive();
    if(screen!=null)screen.updateCaption();
  }
  void resetLive(){gapPending=false;main.removeCallbacks(clearGap);liveLine=previousLine="";lastPosition=-1;}
  private boolean gapPending;
  void updateLine(String value){
    if(value.isEmpty()){
      if(!liveLine.isEmpty() && !gapPending){gapPending=true;main.postDelayed(clearGap,700);}
      return;
    }
    gapPending=false;main.removeCallbacks(clearGap);
    if(!liveLine.equals(value)){
      long now=position();previousLine=lastPosition>=0 && now>=lastPosition && now-lastPosition<18000?liveLine:"";
      liveLine=value;lastPosition=now;
      receivedLines.put(now,cleanLine(value));
      while(receivedLines.size()>100){
        if(receivedLines.firstKey()==now)receivedLines.pollLastEntry();else receivedLines.pollFirstEntry();
      }
      liveTimeline="";
      checkCues();
    }
  }
  List<String> recentCaptions(){
    if(liveLine.isEmpty() || lastPosition<0 || position()+650<lastPosition)return Collections.emptyList();
    LinkedList<String> rows=new LinkedList<>();rows.add(liveLine);
    long newest=lastPosition;
    for(Map.Entry<Long,String> row:receivedLines.headMap(lastPosition,false).descendingMap().entrySet()){
      if(rows.size()==4 || newest-row.getKey()>18000)break;
      if(!row.getValue().equals(rows.getFirst()))rows.addFirst(row.getValue());
      newest=row.getKey();
    }
    return rows;
  }
  String lyricsStatus(){
    return !lines.isEmpty()?"时间轴歌词 "+lines.size()+" 行":!liveLine.isEmpty()?"飞牛实时字幕":"等待飞牛发送歌词";
  }
  String id = "", title = "", artist = "", album = "", status = "等待飞牛音乐启动播放服务";
  Bitmap art;
  long length;
  List<LrcParser.Line> lines = Collections.emptyList();
  List<QueueItem> queue = Collections.emptyList();
  MediaControllerCompat.TransportControls controls;
  PlaybackStateCompat state;
  Deck screen;
  int repeat, shuffle;
  NativeQueue nativeQueue;
  List<QueueItem> sessionQueue=Collections.emptyList();
  boolean searching(){return pending!=null && pending(pending);}
  boolean voiceBusy(){return searching() || choices!=null && SystemClock.elapsedRealtime()<choices.expires;}
  boolean queueBusy(){return nativeQueue!=null && nativeQueue.busy();}
  long activeId(){return nativeQueue!=null && nativeQueue.usingRows()?nativeQueue.currentId():state==null?-1:state.getActiveQueueItemId();}
  int modeIndex(){return nativeQueue!=null?nativeQueue.mode:shuffle>0?2:repeat==1?1:repeat==2?0:3;}

  boolean foreground;
  final SharedPreferences prefs;
  private OemBridge(Context context) { ctx = context.getApplicationContext();prefs=ctx.getSharedPreferences("drive_layout",0); }
  final TreeMap<Long,String> receivedLines=new TreeMap<>();
  String vehicleLyrics(){
    if(!raw.isEmpty())return vehicleTimeline;
    if(liveTimeline.isEmpty() && !receivedLines.isEmpty()){
      StringBuilder text=new StringBuilder();
      for(Map.Entry<Long,String> e:receivedLines.entrySet())appendTimed(text,e.getKey(),e.getValue());
      liveTimeline=text.toString();
    }
    // Gaps between subtitles don't invalidate the lyrics for this track.
    return liveTimeline;
  }
  public static void attach(Context context) {
    if (live != null) return;
    live = new OemBridge(context);
    ((Application) live.ctx).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
      public void onActivityCreated(Activity a, Bundle saved) {
        if (a.getClass().getName().equals("com.trim.music.MainActivity"))
          a.getWindow().getDecorView().post(() -> {
            if (a.isDestroyed() || a.isFinishing()) return;
            try { Deck.install(a, live); } catch (RuntimeException e) { EventLog.log("UI", "保留原始页面 " + e.getClass().getSimpleName()); }
          });
      }
      public void onActivityDestroyed(Activity a) {
        if (live.screen != null && live.screen.getContext() == a) live.screen = null;
      }
      public void onActivityStarted(Activity a) {if(a.getClass().getName().equals("com.trim.music.MainActivity")){live.foreground=true;}}
      public void onActivityResumed(Activity a) {if(a.getClass().getName().equals("com.trim.music.MainActivity"))live.foreground=true;}
      public void onActivityPaused(Activity a) {}
      public void onActivityStopped(Activity a) {if(live.screen!=null && live.screen.host==a){live.foreground=false;}}
      public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    });
  }
  public static void quiet(Notification notification) {
    if(notification==null)return;
    notification.flags|=Notification.FLAG_ONLY_ALERT_ONCE;
    notification.defaults=0;notification.sound=null;notification.vibrate=null;
    notification.priority=Notification.PRIORITY_LOW;notification.fullScreenIntent=null;
    if(notification.actions!=null)for(Notification.Action action:notification.actions){
      if(action==null || action.title==null)continue;
      switch(action.title.toString().trim().toLowerCase(Locale.ROOT)){
        case "previous": case "skip to previous": action.title="上一首";break;
        case "next": case "skip to next": action.title="下一首";break;
        case "pause":action.title="暂停";break;
        case "play":action.title="播放";break;
        case "stop":action.title="停止";break;
      }
    }
  }
  private int playSerial;
  int playGeneration(){return playSerial;}
  private volatile boolean standard;
  private String playNote="";
  private long noteUntil;
  boolean standardMode(){return standard;}
  void inspectSource(java.util.function.Consumer<String> show){
    CarMediaLink active=link;
    if(active!=null && !standard)active.inspectOwner(result->{if(active==link && !standard)show.accept(result);});
  }
  String playbackReport(){
    String source=standard?"标准安卓播放 · 已断开车机联动":link==null?"等待车机连接":link.ownership();
    String transport=controls==null?"未连接播放器":state==null?"等待播放器状态":playing()?"正在播放":
        state.getState()==STATE_ERROR?"播放器错误 "+state.getErrorCode():state.getState()==STATE_BUFFERING?"缓冲中":title.isEmpty()?"还未选择曲目":"已暂停";
    String card=link==null?"":link.cardReport();
    return (card.isEmpty()?source+"\n":"")+status+"\n"+transport+"    队列 "+queue.size()+" 首    "+lyricsStatus()
        +card+"\n封面 "+(art==null?"暂无":listArt?"曲库缩略图":"播放器")+" · "+CoverProvider.status(cover)+" · 进度 "+position()/1000+" 秒"
        +"\n系统歌词 · 跟随车机"
        +"\n本次运行点播提交 "+touchDispatches+" 次 · 已略过后台点击音 "+hiddenClicks+" 次"
        +(playNote.isEmpty()?"":"\n"+playNote);
  }
  private enum Load {
    IDLE(""), SOURCE("正在切换音源…"), START("正在加载歌曲…"), BUFFER("正在缓冲…");
    final String hint;
    Load(String hint){this.hint=hint;}
  }
  private Load load=Load.IDLE;
  private String playingBeforeTap;
  private int touchLoadSerial=-1;
  private final Runnable loadTimeout=this::expireLoading;
  boolean loading(){return load!=Load.IDLE;}
  boolean startPending(){return loading() || buffering(playbackCode());}
  private void syncAutoPlay(){if(link!=null)link.setPlayable(can(ACTION_PLAY) && !startPending());}
  String playHint(){return loading()?load.hint:SystemClock.elapsedRealtime()<noteUntil?playNote:"";}
  private void showLoading(Load next){
    if(next==load)return;
    load=next;
    syncAutoPlay();
    if(screen!=null)screen.refreshLoading();
  }
  private void beginLoading(Load next,int serial){
    main.removeCallbacks(loadTimeout);
    touchLoadSerial=serial;
    playingBeforeTap=playing()?id:null;
    noteUntil=0;
    showLoading(next);
    main.postDelayed(loadTimeout,20000);
  }
  // Observation only. Flutter already receives the original gesture.
  void originalPlayTapped(){
    if(network!=null)network.cancel();
    playNote="";
    beginLoading(Load.START,++playSerial);
  }
  void cancelLoading(){
    main.removeCallbacks(loadTimeout);
    touchLoadSerial=-1;playingBeforeTap=null;
    showLoading(Load.IDLE);
  }
  private void expireLoading(){
    boolean touch=touchLoadSerial>=0 && touchLoadSerial==playSerial;
    Load expired=load;
    // A long HLS gap can outlive the startup timer. Keep both play buttons
    // consistent while the session still reports an active buffer. Do not
    // re-arm the timer or submit a second start. A long press cancels it.
    if(expired==Load.BUFFER && buffering(playbackCode())){
      if(foreground)feedback("仍在缓冲，请检查网络，长按播放键可停止等待");
      return;
    }
    cancelLoading();
    if(!touch && expired!=Load.BUFFER)return;
    if(expired==Load.SOURCE)cancelStart();
    if(!foreground)return;
    if(expired==Load.SOURCE)feedback("车机未确认切源，请检查车机连接状态");
    else if(expired==Load.BUFFER)feedback("歌曲正在缓冲，请检查车机网络");
    else if(controls==null)feedback("飞牛播放服务未连接，请打开原版页面检查");
    else feedback("飞牛尚未开始播放，请检查原版页面和曲库连接");
  }
  private static boolean buffering(int code){return code==STATE_BUFFERING || code==STATE_CONNECTING;}
  private int playbackCode(){return state==null?STATE_NONE:state.getState();}
  private void updateLoading(int previous){
    if(load==Load.SOURCE)return; // callbacks still belong to the previous track
    int code=playbackCode();
    if(buffering(code)){
      // A stream of position updates must not extend or restart a timed-out wait.
      if(load==Load.START)showLoading(Load.BUFFER);
      else if(!loading() && !buffering(previous))beginLoading(Load.BUFFER,-1);
    }else if(load==Load.BUFFER || (load==Load.START && (code==STATE_ERROR || code!=previous ||
        (playing() && !id.equals(playingBeforeTap)))))cancelLoading();
  }
  private void feedback(String message){
    playNote=message;noteUntil=SystemClock.elapsedRealtime()+6500;
    EventLog.log("播放",message);
    if(foreground){toast(message);refresh();main.postDelayed(this::refresh,6600);}
  }
  void toggleCarMode(){
    standard=!standard;
    resetLink();
    feedback(standard?"标准安卓播放已开启，系统小窗联动已暂停":"已恢复车机联动");
  }
  private void resetLink(){
    cancelVoice();cancelStart();
    if(link!=null)link.close();
    link=null;
    if(standard){++revision;clearCover();status="使用飞牛原播放器";return;}
    if(controls==null){status="等待飞牛播放服务";return;}
    createLink(owner);link.setQueue(queue);syncAutoPlay();link.update(vehicleInfo());link.start();
    if(cover==null && art!=null && !art.isRecycled()){
      Bitmap image=art;long token=++revision;
      io.execute(()->writeCover(image,token));
    }
  }
  void switchSource(){
    if(controls==null){feedback("播放服务尚未就绪，请先打开飞牛曲库");return;}
    if(standard || link==null || link.unavailable()){standard=false;resetLink();}
    CarMediaLink active=link;
    beforePlay(()->{
      if(active.registered())feedback("切源请求已提交，可在车机连接状态查看结果");
      else feedback("未连接车机媒体中心，仍可在飞牛点歌");
    },error->{if(!error.equals("播放请求已取消"))feedback("切源未确认，请查看车机连接状态");});
  }
  int touchDispatches,hiddenClicks;
  public static void flutterClick(android.view.View view,int effect){
    OemBridge bridge=live;
    Deck d=bridge==null?null:bridge.screen;
    if(effect==android.view.SoundEffectConstants.CLICK && d!=null && d.cockpit!=null &&
        !d.cockpit.manual && d.host.getWindow().getDecorView()==view &&
        (d.cockpit.isShown() || (d.full && d.isShown()))){
      // The visible Android button has already provided feedback. The Flutter
      // page underneath is operated by the bridge, including queue open/close.
      bridge.hiddenClicks++;
      return;
    }
    view.playSoundEffect(effect);
  }
  boolean cancelWait(){
    if(!loading())return false;
    boolean submitted=load!=Load.SOURCE;
    if(submitted && controls!=null && (can(ACTION_PAUSE) || playing()))pausePlayback();
    else pauseRequested();
    feedback(submitted?"已停止等待，播放状态以飞牛播放器为准":"已取消本次播放");
    return true;
  }
  void beginSkip(int generation){if(generation==playSerial)beginLoading(Load.START,generation);}
  void endSkip(int generation){
    if(generation!=playSerial || touchLoadSerial!=generation || load!=Load.START)return;
    // An unchanged buffering state need not produce a fresh callback after skip.
    if(buffering(playbackCode()))beginLoading(Load.BUFFER,-1);
    else cancelLoading();
  }
  boolean skipAvailable(boolean forward){
    // The session can temporarily clear metadata while it still accepts transport commands.
    return controls!=null && (!title.isEmpty() || !queue.isEmpty() ||
        can(forward?ACTION_SKIP_TO_NEXT:ACTION_SKIP_TO_PREVIOUS));
  }
  void playPressed(){
    if(load==Load.SOURCE || load==Load.START)return;
    if(pauseAvailable()){pausePlayback();return;}
    if(buffering(playbackCode())){
      refreshSession();
      if(buffering(playbackCode()))feedback("飞牛仍在缓冲，可切换歌曲或检查网络");
      return;
    }
    cancelVoice();
    beforeTouchPlay(()->playCurrentOrRecent(false));
  }
  boolean playCurrentOrRecent(){return playCurrentOrRecent(true);}
  private boolean playCurrentOrRecent(boolean notifyStart){
    if(buffering(playbackCode())){
      if(load==Load.BUFFER && link!=null && network!=null)network.joinBuffer();
      return true;
    }
    if(playing() || (notifyStart && loading()))return true;
    if(!title.isEmpty() && controls!=null){
      if(notifyStart)beginLoading(Load.START,playSerial);
      playCurrent();return true;
    }
    if(screen!=null && screen.cockpit!=null && screen.cockpit.playFirstVisible()){
      if(notifyStart && link!=null)link.playingSoon();
      return true;
    }
    feedback("没有可继续的曲目，请在飞牛首页点选一首歌");return false;
  }
  void beforeTouchPlay(Runnable action){
    EventLog.log("播放",standard?"手动点播 · 标准安卓":"手动点播 · 等待音源");
    int serial=++playSerial;
    beginLoading(Load.SOURCE,serial);
    requestSource(serial,()->{
      playNote="";noteUntil=0;
      beginLoading(Load.START,serial);
      ++touchDispatches;
      action.run();
      if(serial!=playSerial)return;
      if(!playNote.isEmpty()){cancelLoading();return;}
      if(link!=null)link.playingSoon();
      EventLog.log("播放","已向飞牛提交播放操作");
    },error->{
      if(touchLoadSerial==serial)cancelLoading();
      if(error.equals("播放请求已取消"))return;
      feedback("车机未确认切源，请在更多中点「切到飞牛音源」");
    });
  }
  void beforePlay(Runnable action){
    RequestMatch request=pending;
    beforePlay(action,error->{
      if(request!=null)endRequest(request,error);
      else if(!error.equals("播放请求已取消"))toast(error);
    });
  }
  void beforePlay(Runnable action,java.util.function.Consumer<String> rejected){
    if(touchLoadSerial>=0 && load!=Load.BUFFER)cancelLoading();
    requestSource(++playSerial,action,rejected);
  }
  private void requestSource(int serial,Runnable action,java.util.function.Consumer<String> rejected){
    if(network!=null)network.cancel();
    CarMediaLink active=link;
    if(active==null){action.run();return;}
    java.util.concurrent.atomic.AtomicBoolean completed=new java.util.concurrent.atomic.AtomicBoolean();
    active.beforePlay(granted->{
      if(!completed.compareAndSet(false,true))return;
      if(active!=link || serial!=playSerial){rejected.accept("播放请求已取消");return;}
      if(!granted){rejected.accept("车机未确认切换到飞牛音乐");return;}
      action.run();
    });
  }
  final PlaybackHealth health=new PlaybackHealth(this);
  void samplePlaybackState(){
    MediaControllerCompat target=controller;
    if(target==null || callback==null)return;
    try{
      PlaybackStateCompat latest=target.getPlaybackState();
      if(target==controller && callback!=null && latest!=null && (state==null ||
          latest.getLastPositionUpdateTime()>=state.getLastPositionUpdateTime()))callback.onPlaybackStateChanged(latest);
    }catch(RuntimeException unavailable){EventLog.log("播放","暂时无法核对播放状态");}
  }
  boolean refreshSession(){
    MediaControllerCompat target=controller;
    if(target==null || callback==null)return false;
    try{
      MediaMetadataCompat info=target.getMetadata();PlaybackStateCompat latest=target.getPlaybackState();
      if(target!=controller || callback==null || info==null || latest==null)return false;
      if(!field(info,METADATA_KEY_TITLE).equals(title) ||
          (!field(info,METADATA_KEY_MEDIA_ID).isEmpty() && !field(info,METADATA_KEY_MEDIA_ID).equals(id)))metadata(info);
      if(state==null || latest.getState()!=state.getState() || latest.getLastPositionUpdateTime()>state.getLastPositionUpdateTime())
        callback.onPlaybackStateChanged(latest);
      return target==controller;
    }catch(RuntimeException unavailable){EventLog.log("播放","暂时无法读取当前会话");return false;}
  }
  void originalSourceRequest(){
    if(link==null)return;
    int serial=playSerial;
    CarMediaLink active=link;
    active.beforePlay(granted->{
      if(active!=link || serial!=playSerial)return;
      if(granted)active.playingSoon();
      else if(active.registered())feedback("车机未确认音源，可在更多中查看车机连接状态");
    });
  }
  void skip(boolean forward){
    health.skip(forward,(ok,msg)->{if(!ok && !"播放请求已取消".equals(msg))feedback(msg);});
  }
  void cancelStart(){
    if(network!=null)network.cancel();
    pendingSelection=0;
    ++playSerial;
    if(load!=Load.BUFFER)cancelLoading();
    if(link!=null)link.cancelStart();
    if(nativeQueue!=null)nativeQueue.cancelSelection();
  }
  private int pauseGeneration,explicitPauseSerial=-1;
  private boolean pauseConfirmed;
  // A late buffer after an acknowledged Pause is not an in-flight Play. Only
  // an explicit resume can wait for it, and only on this paused transport.
  boolean deferResume(Runnable resume,java.util.function.Consumer<String> rejected){
    if(!pauseConfirmed || explicitPauseSerial!=playSerial || !buffering(playbackCode()) || id.isEmpty())return false;
    int serial=playSerial;
    String track=id;
    MediaControllerCompat.TransportControls target=controls;
    long checkAt=SystemClock.elapsedRealtime()+1500,deadline=checkAt+1500;
    main.postDelayed(new Runnable(){
      boolean sampled;
      private boolean current(){return serial==playSerial && target==controls && track.equals(id);}
      public void run(){
        if(!current()){rejected.accept("播放请求已取消");return;}
        // A queued PAUSED notification may be behind a long frame. Read the
        // live session once, then allow its callback the remaining grace period.
        long now=SystemClock.elapsedRealtime();
        if(!sampled && now>=checkAt && now<deadline && buffering(playbackCode())){
          sampled=true;refreshSession();
          if(!current()){rejected.accept("播放请求已取消");return;}
          now=SystemClock.elapsedRealtime();
        }
        if(now>=deadline){rejected.accept("飞牛仍在等待播放状态确认");return;}
        if(buffering(playbackCode())){main.postDelayed(this,Math.min(80,deadline-now));return;}
        if(playbackCode()!=STATE_PAUSED && !playing()){rejected.accept("当前播放状态已变化");return;}
        resume.run();
      }
    },80);
    return true;
  }
  boolean pauseAvailable(){
    return playing() || (state!=null && state.getState()==STATE_BUFFERING && can(ACTION_PAUSE));
  }
  void pausePlayback(){
    pauseRequested();
    if(controls==null)return;
    int generation=++pauseGeneration,serial=playSerial;
    explicitPauseSerial=serial;pauseConfirmed=false;
    String track=id;
    MediaControllerCompat.TransportControls target=controls;
    long until=SystemClock.elapsedRealtime()+2400;
    target.pause();
    // The host may drop a pause during the first HLS buffer transition. Only
    // retry an unacknowledged pause on the same transport and the same track.
    main.postDelayed(new Runnable(){
      int retries;
      public void run(){
        if(generation!=pauseGeneration || serial!=playSerial || target!=controls || track.isEmpty() ||
            !track.equals(id) || !pauseAvailable() || SystemClock.elapsedRealtime()>until)return;
        target.pause();
        if(++retries<2)main.postDelayed(this,750);
      }
    },450);
  }
  void pauseRequested(){
    cancelLoading();
    ++searchSerial;cancelVoice();cancelStart();
    if(screen!=null && screen.cockpit!=null)screen.cockpit.pendingPlay="";
    if(network!=null)network.paused();
  }
  public static boolean back(Activity host) {
    Deck d=live==null?null:live.screen;
    if(d==null || d.host!=host || d.cockpit==null)return false;
    if(d.cockpit.manual){d.cockpit.resumeCar();return true;}
    if(d.full){d.toggle();return true;}
    return false;
  }
  public static void onAudioService(Object service) {
    try {
      MediaSessionCompat session = (MediaSessionCompat) service.getClass().getField("y").get(service);
      if (live != null && session != null) live.bind(service, session);
    } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
      EventLog.log("MEDIA", "无法连接播放服务 " + e.getClass().getSimpleName());
    }
  }
  // The destination is registered privately with the car's recovery service.
  public static final class Recovery extends BroadcastReceiver {
    static int operation(Context ctx, Intent intent) {
      if(intent==null || !CarMediaLink.RECOVER.equals(intent.getAction()) ||
          !ctx.getPackageName().equals(intent.getPackage()))return 0;
      try {
        String op=intent.getStringExtra("operation");
        if("bootRecovery".equals(op) || "onStrExit".equals(op))return 1;
        boolean display="onSourceSelectedWithDisplayId".equals(op);
        if(!display && !"onSourceSelected".equals(op))return 0;
        String data=intent.getStringExtra("operationData");
        if(data==null || data.length()>2048)return 0;
        org.json.JSONObject args=new org.json.JSONObject(data);
        if(args.getInt("sourceType")!=6 || (display || args.has("displayId")) && args.getInt("displayId")!=0)return 0;
        args.getInt("from");
        return 2;
      } catch(Exception badRequest){return 0;}
    }
    public void onReceive(Context ctx,Intent intent){
      int op=operation(ctx,intent);
      if(op==0 || live==null)return;
      live.recover(op==2);
    }
  }
  long pendingSelection;
  ServiceConnection recoveryConnection;
  void recover(boolean selected){
    if(standard)return;
    if(link!=null){link.recover(selected);return;}
    if(selected)pendingSelection=SystemClock.elapsedRealtime()+10000;
    if(recoveryConnection!=null)return;
    ServiceConnection lease=new ServiceConnection(){
      public void onServiceConnected(ComponentName c,IBinder binder){}
      public void onServiceDisconnected(ComponentName c){}
    };
    try {
      Intent start=new Intent("android.media.browse.MediaBrowserService")
          .setClassName(ctx,"com.ryanheise.audioservice.AudioService");
      if(!ctx.bindService(start,lease,Context.BIND_AUTO_CREATE))return;
      recoveryConnection=lease;
      main.postDelayed(()->{
        try{ctx.unbindService(lease);}catch(RuntimeException ignored){}
        if(recoveryConnection==lease)recoveryConnection=null;
      },12500);
    } catch(RuntimeException denied){EventLog.log("OEM","系统未允许恢复播放服务");}
  }
  public static void release(Object service) {
    if (live != null && service == live.owner) live.detach();
  }
  void detach() {
    cancelLoading();cancelStart();owner = null;choices=null;++searchSerial;
    if(nativeQueue!=null){nativeQueue.cancel();nativeQueue=null;}
    sessionQueue=Collections.emptyList();
    if(network!=null){network.close();network=null;}
    if (controller != null && callback != null) controller.unregisterCallback(callback);
    if (link != null) link.close();
    controller = null; controls = null; link = null; state = null; pending = null;
    queue = Collections.emptyList(); status = "播放服务已停止";
    metadata(null);
  }
  void bind(Object service, MediaSessionCompat session) {
    if (controller != null) detach();
    owner = service;
    nativeQueue="com.ryanheise.audioservice.AudioService".equals(service.getClass().getName())?new NativeQueue(this):null;
    controller = session.getController();
    controls = controller.getTransportControls();
    if(!standard)createLink(service);else status="使用飞牛原播放器";
    network=new NetworkResume(this);
    callback = new MediaControllerCompat.Callback() {
      public void onMetadataChanged(MediaMetadataCompat m) { if (owner == service) metadata(m); }
      public void onPlaybackStateChanged(PlaybackStateCompat s) {
        if(owner!=service)return;
        PlaybackStateCompat old=state;long predicted=position();
        state=s;
        updateLoading(old==null?STATE_NONE:old.getState());
        if(playing() && (old==null || old.getState()!=STATE_PLAYING)){
          noteUntil=0;playNote="";EventLog.log("播放","官方播放器已开始播放");
        }
        if(s!=null && s.getState()==STATE_ERROR && (old==null || old.getState()!=STATE_ERROR))
          EventLog.log("播放","官方播放器错误码 "+s.getErrorCode());
        if(explicitPauseSerial==playSerial && !buffering(playbackCode())){
          pauseConfirmed=playbackCode()==STATE_PAUSED;
          if(!pauseConfirmed)explicitPauseSerial=-1;
        }
        if(!pauseAvailable())++pauseGeneration;
        network.state(s);
        // Normal progress is already extrapolated by the deck and the vehicle timer.
        // Rebuilding the entire view for every clock tick can starve the input connection.
        if(old!=null && s!=null && old.getState()==s.getState() && old.getActions()==s.getActions()
            && old.getActiveQueueItemId()==s.getActiveQueueItemId() && old.getPlaybackSpeed()==s.getPlaybackSpeed()
            && Math.abs(position()-predicted)<700 && (pending==null || !dispatched))return;
        publish();
      }
      public void onQueueChanged(List<QueueItem> items) { if (owner == service) updateQueue(items); }
      public void onRepeatModeChanged(int mode) { if (owner == service) { repeat = mode; publish(); } }
      public void onShuffleModeChanged(int mode) { if (owner == service) { shuffle = mode; publish(); } }
      public void onSessionDestroyed() { release(service); }
    };
    controller.registerCallback(callback, main);
    state = controller.getPlaybackState();
    updateLoading(STATE_NONE);
    repeat = controller.getRepeatMode(); shuffle = controller.getShuffleMode();
    updateQueue(controller.getQueue());
    metadata(controller.getMetadata());
    if(playing())network.state(state);
    if(link!=null){
      syncAutoPlay();
      if(pendingSelection>SystemClock.elapsedRealtime())link.recover(true);
      link.start();
    }
    pendingSelection=0;
    EventLog.log("MEDIA", "已连接飞牛播放器");
  }
  private void createLink(Object service){
    Intent launch=ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
    PendingIntent open=PendingIntent.getActivity(ctx,0,launch,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    link=new CarMediaLink(ctx,controls,open,text->status=text);
    link.selectionPlay=this::playCurrent;
    link.sourceLost=()->{if(owner==service){pauseRequested();if(nativeQueue!=null)nativeQueue.cancel();}};
    link.search=this::search;
    link.commands=new CarCommands(this,link)::run;
  }
  // FN's one-item session alternates between (title, artist) and
  // (title - artist, current lyric). Do not rotate the vehicle's list ID for a caption.
  static QueueItem stableRow(QueueItem item,String id,String title,String artist){
    if(item==null || id.isEmpty() || title.isEmpty() || artist.isEmpty())return item;
    android.support.v4.media.MediaDescriptionCompat d=item.getDescription();
    if(!id.equals(d.getMediaId()) || !(title+" - "+artist).equals(Objects.toString(d.getTitle(),"")))return item;
    return new QueueItem(new android.support.v4.media.MediaDescriptionCompat.Builder()
        .setMediaId(id).setTitle(title).setSubtitle(artist).setDescription(d.getDescription())
        .setExtras(d.getExtras()).setIconUri(d.getIconUri()).setIconBitmap(d.getIconBitmap())
        .setMediaUri(d.getMediaUri()).build(),item.getQueueId());
  }
  void updateQueue(List<QueueItem> items) {
    if(nativeQueue!=null && items!=null && items.size()==1){
      QueueItem row=stableRow(items.get(0),id,title,artist);
      if(row!=items.get(0))items=Collections.singletonList(row);
    }
    if(nativeQueue!=null && items!=null && items.size()==1 && sessionQueue.size()==1){
      QueueItem old=sessionQueue.get(0),next=items.get(0);
      if(old!=null && next!=null && old.getQueueId()==next.getQueueId() &&
          Objects.equals(old.getDescription().getMediaId(),next.getDescription().getMediaId()) &&
          Objects.equals(old.getDescription().getTitle(),next.getDescription().getTitle()) &&
          Objects.equals(old.getDescription().getSubtitle(),next.getDescription().getSubtitle()) &&
          Objects.equals(old.getDescription().getDescription(),next.getDescription().getDescription()))return;
    }
    sessionQueue=items==null?Collections.emptyList():new ArrayList<>(items);
    if(nativeQueue!=null && nativeQueue.usingRows() && sessionQueue.size()<=1)return;
    showQueue(sessionQueue);
  }
  void showQueue(List<QueueItem> items){
    if(queue==items)return;
    queue=items;
    if(link!=null)link.setQueue(queue);
    refresh();
  }
  int ratingStyle(){return controller==null?0:controller.getRatingType();}
  Boolean favorite(){
    MediaMetadataCompat m=controller==null?null:controller.getMetadata();
    android.support.v4.media.RatingCompat r=m==null?null:m.getRating(METADATA_KEY_USER_RATING);
    return r==null || !r.isRated()?null:r.hasHeart();
  }
  boolean playing() { return state != null && state.getState() == STATE_PLAYING; }
  boolean can(long action) { return state != null && (state.getActions() & action) != 0; }
  long position() {
    if (state == null) return 0;
    long t = state.getPosition(), stamp = state.getLastPositionUpdateTime();
    if (playing() && stamp > 0 && t>=0) {
      long age=Math.max(0,SystemClock.elapsedRealtime()-stamp);
      // At startup the host can report PLAYING before it has decoded any audio.
      // While no decoded buffer is ahead of the start position, display only
      // the host sample. Adding a tick here amplifies the first buffer correction.
      // Always accept the new raw position, including seeks, replay and track changes.
      if(t<2000 && state.getBufferedPosition()<=t)age=0;
      t+=(long)(age*state.getPlaybackSpeed());
    }
    return Math.max(0, length > 0 ? Math.min(t, length) : t);
  }
  void refresh() { if (screen != null) screen.render(); }
  String translated="";
  List<LrcParser.Line> translations=Collections.emptyList();
  String translationAt(long stamp){
    int lo=0,hi=translations.size();
    while(lo<hi){int mid=(lo+hi)>>>1;if(translations.get(mid).timeMs<stamp-150)lo=mid+1;else hi=mid;}
    return lo<translations.size() && translations.get(lo).timeMs<=stamp+150?translations.get(lo).text:"";
  }
  boolean heartSupported,liked;
  CarMediaLink.Info vehicleInfo(){
    return new CarMediaLink.Info(id,title,artist,album,length,position(),playing(),cover,vehicleLyrics())
        .session(activeId(),state==null?0:state.getActions(),
            modeIndex()==2?2:modeIndex()==1?1:0,nativeQueue!=null?nativeQueue.mode>=0:can(ACTION_SET_REPEAT_MODE)||can(ACTION_SET_SHUFFLE_MODE),
            heartSupported && can(ACTION_SET_RATING),liked,vehicleTranslation).liveLyrics(raw.isEmpty())
        .timing(lines,state==null?1f:state.getPlaybackSpeed());
  }
  void publish() {
    if (link != null) {
      syncAutoPlay();
      link.update(vehicleInfo());
    }
    if (pending != null && pending(pending) && dispatched && playing() && matchesPlayback(pending)) {
      long ticket=pending.ticket;
      pending=null;
      if(ticket!=0 && link!=null)link.respond(ticket,"正在播放"+title,selectedId,null,"");
      // The metadata-triggered scan can fire while a voice request still owns the UI.
      if(nativeQueue!=null)nativeQueue.request();
    }
    refresh();
  }
  static String field(MediaMetadataCompat m, String key) {
    return m == null ? "" : Objects.toString(m.getString(key), "").trim();
  }
  void metadata(MediaMetadataCompat m) {
    String oldTitle=title, oldArtist=artist, oldAlbum=album, oldLine=liveLine;
    long oldLength=length;
    Bitmap oldArt=art;
    List<LrcParser.Line> oldLines=lines;
    String display=field(m,METADATA_KEY_DISPLAY_TITLE), sub=field(m,METADATA_KEY_DISPLAY_SUBTITLE);
    title = field(m, METADATA_KEY_TITLE);
    if (title.isEmpty()) title = display;
    artist = field(m, METADATA_KEY_ARTIST);
    if (artist.isEmpty()) artist = sub;
    String realArtist=liveArtist(title,display,artist,sub);
    if(!realArtist.isEmpty())artist=realArtist;
    // FN can omit both subtitle and artist between two lines. Keep the artist
    // encoded in its display title so that a derived track ID stays stable.
    else if(artist.isEmpty() && !title.isEmpty() && display.startsWith(title+" - "))
      artist=display.substring(title.length()+3).trim();
    album = field(m, METADATA_KEY_ALBUM);
    length = m == null ? 0 : Math.max(0, m.getLong(METADATA_KEY_DURATION));
    String next = field(m, METADATA_KEY_MEDIA_ID);
    if (next.isEmpty() || next.contains("://") || next.length() > 180) next = title.isEmpty() ? "" : UUID.nameUUIDFromBytes((title + "\n" + artist + "\n" + album).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    String track=field(m,"trackGuid");if(track.isEmpty())track=field(m,"trackGUID");
    String sourceKey=field(m,"artworkCacheKey");
    boolean changed=!id.equals(next) || !title.equals(oldTitle) || m==null
        || (!track.isEmpty() && !lyricTrack.isEmpty() && !track.equals(lyricTrack));
    boolean sourceChanged=!sourceKey.isEmpty() && !sourceKey.equals(lyricArtKey);
    boolean resetLyrics=changed || (!lyricArtKey.isEmpty() && sourceChanged);
    if(changed || (!track.isEmpty() && !track.equals(lyricTrack)) || sourceChanged){
      cancelLyricsRead();fallbackStarted=false;lyricPayload=Collections.emptyMap();
      if(resetLyrics){
        receivedLines.clear();liveTimeline="";setLyrics("");resetLive();
      }
      if(changed || !track.isEmpty())lyricTrack=track;
      if(changed || !sourceKey.isEmpty())lyricArtKey=sourceKey;
    }
    if(changed){
      if(network!=null)network.cancel();
      explicitPauseSerial=-1;
      ++pauseGeneration;vehicleTranslation="";
    }
    if(changed || (!oldArtist.isEmpty() && !artist.isEmpty() && !oldArtist.equals(artist))){
      ++artSequence;clearCover();++revision;artworkKey="";art=null;listArt=false;
    }
    id=next;
    if(changed && !id.isEmpty() && load==Load.START && playing())cancelLoading();
    if(changed && nativeQueue!=null)nativeQueue.changed();
    updateLine(realArtist.isEmpty()?"":sub);
    if(m!=null && !id.isEmpty()){
      if(art==null || art.isRecycled()){art=cachedRow();listArt=art!=null;}
      String key=field(m,"artworkCacheKey");
      if(key.isEmpty())key=field(m,METADATA_KEY_DISPLAY_ICON_URI);
      if(key.isEmpty())key=field(m,METADATA_KEY_ALBUM_ART_URI);
      if(key.isEmpty())key=field(m,METADATA_KEY_ART_URI);
      readArtwork(m,key);
      readFrameLyrics(m);
      if(!fallbackStarted && NativeLyrics.window(lines)){
        fallbackStarted=true;
        readLyrics(m,new HostLyricCache(m),lyricGeneration,0);
      }
    }
    boolean oldHeart=heartSupported,oldLiked=liked;
    String oldTranslation=translated;
    if(resetLyrics)translated="";
    if(m!=null)for(String keyName:m.keySet()){
      if(!TRANSLATION_FIELD.matcher(keyName).matches())continue;
      String value=field(m,keyName);
      if(value.equals(translated))break;
      if(value.length()<=65536 && value.chars().filter(c->c=='[').limit(4097).count()<=4096){
        List<LrcParser.Line> parsed=LrcParser.parse(value);
        if(!parsed.isEmpty()){translated=value;translations=parsed;break;}
      }
    }
    if(translated.isEmpty())translations=Collections.emptyList();
    if(resetLyrics || !translated.equals(oldTranslation)){
      vehicleTranslation=timeline(translations);
      if(screen!=null)screen.lastRows=null;
    }
    heartSupported=m!=null && ratingStyle()==android.support.v4.media.RatingCompat.RATING_HEART;
    liked=heartSupported && Boolean.TRUE.equals(favorite());
    if(!changed && oldHeart==heartSupported && oldLiked==liked && oldTranslation.equals(translated) && oldArt==art && oldLength==length && oldArtist.equals(artist) && oldAlbum.equals(album) && oldLines==lines){
      if(!oldLine.equals(liveLine)){
        if(screen!=null)screen.updateCaption();
        if(link!=null && raw.isEmpty())link.update(vehicleInfo());
      }
      return;
    }
    publish();
    Bitmap bitmap = art;
    if (bitmap != null && (changed || bitmap!=oldArt)) {
      long token=++revision;
      io.execute(() -> writeCover(bitmap, token));
    }
  }
  static final java.util.regex.Pattern LYRIC_FIELD=NativeLyrics.KEY;
  private void readFrameLyrics(MediaMetadataCompat m){
    Bundle item=null;
    Map<String,Object> payload=new HashMap<>();
    for(String name:m.keySet()){
      if(name==null || !("extras".equals(name) || LYRIC_FIELD.matcher(name).matches()))continue;
      if(item==null)item=m.getBundle();
      Object value=item.get(name);
      if(value==null || "".equals(value))continue;
      if("extras".equals(name) && value instanceof Bundle){
        Bundle extras=(Bundle)value;
        for(String key:extras.keySet())if(key!=null && LYRIC_FIELD.matcher(key).matches())payload.put("extras/"+key,extras.get(key));
      }else payload.put(name,value);
    }
    // Subtitle-only callbacks neither cancel a pending full lyric nor restart disk lookup.
    if(payload.isEmpty() || payload.equals(lyricPayload))return;
    lyricPayload=payload;
    if(payload.size()==1 && !payload.containsKey("extras")){
      Object value=payload.values().iterator().next();
      if(raw.equals(value))return;
      if(value instanceof String && NativeLyrics.plain((String)value)){
        acceptLyrics((String)value,false);return;
      }
    }
    int generation=lyricGeneration;
    io.execute(()->{
      if(generation!=lyricGeneration)return;
      String timed=NativeLyrics.read(null,m);
      main.post(()->{
        // A newer caption can arrive before a longer JSON timeline finishes decoding.
        if(owner!=null && generation==lyricGeneration && acceptLyrics(timed,payload!=lyricPayload))publish();
      });
    });
  }
  private static final java.util.regex.Pattern TRANSLATION_FIELD=java.util.regex.Pattern.compile("(?i)(.*[._])?(translatedlyrics|translatedlrc|tlyric|translationlrc)");
  boolean setLyrics(String data) {
    if (data.length() > 65536 || data.chars().filter(c -> c == '[').limit(4097).count() > 4096) return false;
    List<LrcParser.Line> parsed = LrcParser.parse(data);
    if (!data.isEmpty() && parsed.isEmpty()) return false;
    lines=parsed;raw=data;vehicleTimeline=timeline(parsed);return true;
  }
  void clearCover() {
    if (cover != null) {
      CoverProvider.retire(ctx,cover);
      cover = null;
    }
  }
  void writeCover(Bitmap bitmap, long token) {
    // Skip superseded JPEG work before it blocks lyric reads on the same worker.
    if(standard || token!=revision || bitmap.isRecycled())return;
    try {
      File dir = new File(ctx.getCacheDir(), "oem-artwork");
      if (!dir.isDirectory() && !dir.mkdirs()) return;
      // Never assign a cached URI to a different track, even across process restarts.
      File file = new File(dir, "art-" + UUID.randomUUID() + ".jpg");
      try (FileOutputStream stream = new FileOutputStream(file)) {
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream)) return;
      }
      if(standard || token!=revision){file.delete();return;}
      Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".oem.artwork", file);
      int grants=CoverProvider.share(ctx,uri);
      main.post(() -> {
        if (standard || revision != token || owner == null) {CoverProvider.retire(ctx,uri);io.execute(file::delete);return;}
        clearCover();
        CoverProvider.activate(uri,grants);
        cover=uri;publish();
        io.execute(()->{
          if(token!=revision)return;
          File[] stale=dir.listFiles((folder,name)->name.matches("art-([0-4]|[a-f0-9-]{36})[.]jpg"));
          if(stale!=null)for(File old:stale)if(!old.equals(file))old.delete();
        });
      });
    } catch (Exception | LinkageError e) { EventLog.log("ART", "未能分享封面"); }
  }
  void toast(String msg) { Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show(); }
  public static final class VoiceEntry extends Activity {
    protected void onCreate(Bundle state){
      super.onCreate(state);
      try{
        Intent call=getIntent();String action=call.getAction();
        if(live==null || !("android.media.action.MEDIA_PLAY_FROM_SEARCH".equals(action) || "android.intent.action.MEDIA_SEARCH".equals(action)))return;
        Bundle clean=new Bundle();String words="";
        for(String key:new String[]{"query","android.intent.extra.title","android.intent.extra.artist","android.intent.extra.album"}){
          String s=call.getStringExtra(key);if(s==null || s.trim().isEmpty() || s.length()>160)continue;
          clean.putString(key,s.trim());if(words.isEmpty())words=s.trim();
        }
        if(words.isEmpty())return;
        clean.putBoolean("browseOnly","android.intent.action.MEDIA_SEARCH".equals(action));
        if(live.screen==null || !live.foreground){
          Intent launch=getPackageManager().getLaunchIntentForPackage(getPackageName());
          if(launch==null)return;
          startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        live.cancelVoice();live.cancelStart();
        EventLog.log("搜索",clean.getBoolean("browseOnly")?"收到系统浏览请求":"收到系统点歌请求");
        live.waitSearch(words,clean,SystemClock.uptimeMillis()+CarMediaLink.SEARCH_TIMEOUT,++live.searchSerial);
      }catch(RuntimeException unavailable){EventLog.log("VR","搜索入口暂不可用");}finally{finish();}
    }
  }
  int searchSerial;
  void waitSearch(String words,Bundle args,long until,int serial){
    if(serial!=searchSerial)return;
    if(SystemClock.uptimeMillis()>=until){
      EventLog.log("搜索","等待曲库就绪超时");toast("请在飞牛曲库就绪后重新点歌");return;
    }
    Cockpit c=screen==null?null:screen.cockpit;
    if(c!=null && controls!=null && c.readyForVoice()){
      EventLog.log("搜索","曲库已就绪，处理系统请求");search(words,args);return;
    }
    main.postDelayed(()->waitSearch(words,args,until,serial),200);
  }
  void select(QueueItem row) {
    if (controls == null || !queue.contains(row)) return;
    if(nativeQueue!=null && nativeQueue.usingRows()){
      nativeQueue.start(NativeQueue.READ,row,(ok,msg)->{if(!ok)toast(msg);});return;
    }
    if(!can(ACTION_SKIP_TO_QUEUE_ITEM) && (!can(ACTION_PLAY_FROM_MEDIA_ID) || row.getDescription().getMediaId()==null)){
      toast("请在飞牛曲库中选择歌曲");return;
    }
    beforePlay(()->{
      if(!dispatchSelection(row))feedback("队列已更新，请重新选择歌曲");
    });
  }
  // Call only after the current source grant, with an item from the live session queue.
  boolean dispatchSelection(QueueItem row){
    if(controls==null || !queue.contains(row) || (nativeQueue!=null && nativeQueue.usingRows()))return false;
    if(can(ACTION_SKIP_TO_QUEUE_ITEM)){
      final MediaControllerCompat.TransportControls target=controls;
      final int serial=playSerial;
      final PlaybackStateCompat before=state;
      final String prior=id;
      target.skipToQueueItem(row.getQueueId());
      if(before!=null && before.getState()==STATE_PAUSED){
        long until=SystemClock.elapsedRealtime()+5000;
        main.postDelayed(new Runnable(){
          public void run(){
            if(serial!=playSerial || target!=controls || playing() || !queue.contains(row)
                || playbackCode()==STATE_ERROR || SystemClock.elapsedRealtime()>=until)return;
            String requested=row.getDescription().getMediaId();
            boolean explicit=requested!=null && !requested.isEmpty() && !requested.contains("://") && requested.length()<=180;
            boolean same=explicit?requested.equals(id):state!=null && row.getQueueId()!=MediaSessionCompat.QueueItem.UNKNOWN_ID
                && state.getActiveQueueItemId()==row.getQueueId() && title.equals(String.valueOf(row.getDescription().getTitle()));
            if(!same && !id.isEmpty() && !prior.equals(id))return;
            if(same && state!=before && can(ACTION_PLAY) && playbackCode()==STATE_PAUSED){target.play();return;}
            main.postDelayed(this,250);
          }
        },220);
      }
    }else if(can(ACTION_PLAY_FROM_MEDIA_ID) && row.getDescription().getMediaId()!=null){
      controls.playFromMediaId(row.getDescription().getMediaId(),null);
    }else return false;
    return true;
  }
  void search(String words, Bundle fields) {
    if (words == null || words.trim().isEmpty() || words.length() > 160) return;
    if (controls == null) { toast("请先在飞牛音乐中选一首歌"); return; }
    String cmd = words.replaceFirst("^(帮我|请)", "").trim();
    ++searchSerial;
    pending = null;dispatched=false;collectionStart=null;playlistFirst="";
    boolean browse=fields!=null && fields.getBoolean("browseOnly");
    long ticket=fields==null?0:fields.getLong(CarMediaLink.REQUEST);
    selectedId=fields==null?"":fields.getString("fn.chosen","");
    MusicSurface.Entry choice=null;
    if(!selectedId.isEmpty()){
      if(ticket==0 || link==null || !link.awaiting(ticket))return;
      if(choices!=null && screen!=null)choice=choices.resolve(screen.cockpit,fields.getString("fn.searchId",""),selectedId);
      if(choice==null){link.finishSearch(ticket,"选歌结果已失效，请重新搜索");return;}
      VoiceChoices.Row song=choices.items.get(selectedId);
      fields.putString("android.intent.extra.title",song.title);
      fields.putString("android.intent.extra.artist",song.artist);
      fields.putString("android.intent.extra.album",song.album);
      words=song.title;
    }
    choices=null;
    if(ticket==0 && !browse){
      if (cmd.matches("暂停(播放)?")) { pausePlayback();return; }
      if (cmd.matches("继续(播放)?|播放")) {
        if(!startPending())beforePlay(this::playCurrentOrRecent);
        else if(!deferResume(()->{if(!playing())beforePlay(this::playCurrentOrRecent);},ignored->{}) && load==Load.BUFFER)playCurrentOrRecent();
        return;
      }
      if (cmd.matches("下一首(歌)?")) { skip(true);return; }
      if (cmd.matches("上一首(歌)?")) { skip(false);return; }
    }
    if(network!=null)network.cancel();
    RequestMatch req = new RequestMatch(words, fields);
    pending = req;
    main.postDelayed(() -> {
      if (pending == req) endRequest(req,"暂未确认播放，请在飞牛曲库中搜索");
    }, CarMediaLink.SEARCH_TIMEOUT);
    if(choice!=null){
      screen.cockpit.voiceTap(choice,req);
      return;
    }
    if(!req.playlist.isEmpty()){
      browseVoice(req,"",browse);
      return;
    }
    String group=fields==null?"":fields.getString("fn.group","");
    // The host advertises search and queue jumps but can ignore them. Calling play()
    // after such a jump would resume the old track before the requested one is found.
    if(!browse && !req.listOnly && !req.albumSearch() && group.isEmpty() &&
        !req.keyword().trim().isEmpty() && (!foreground || screen==null || !screen.host.hasWindowFocus())){
      restoreForSong(req);
      return;
    }
    QueueItem hit = req.listOnly || browse || req.albumSearch() ? null : req.best(queue);
    collectionStart=group.isEmpty()?null:id;
    if (group.isEmpty() && hit != null && (can(ACTION_SKIP_TO_QUEUE_ITEM) || can(ACTION_PLAY_FROM_MEDIA_ID))) {
      if(nativeQueue!=null && nativeQueue.usingRows()){
        nativeQueue.start(NativeQueue.READ,hit,(ok,msg)->{
          if(!pending(req))return;
          if(!ok){endRequest(req,msg);return;}
          dispatched(req);publish();
        });
        return;
      }
      beforePlay(()->{
        if(!pending(req))return;
        if(controls==null || !queue.contains(hit)){endRequest(req,"队列已更新，请重新点歌");return;}
        if(!dispatchSelection(hit)){browseVoice(req,group,false);return;}
        // A delayed session callback is not a failed dispatch. Never tap again on timeout.
        dispatched(req);publish();
      });
      return;
    }
    browseVoice(req,group,browse);
  }
  private static final String OPEN_FAILED="未能打开飞牛音乐，请在前台重新点歌";
  private void restoreForSong(RequestMatch req){
    if(!pending(req))return;
    cancelStart();
    int serial=searchSerial;
    long until=SystemClock.elapsedRealtime()+6000;
    if(!foreground || screen==null){
      try{
        Intent launch=ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
        if(launch==null){endRequest(req,OPEN_FAILED);return;}
        ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
      }catch(RuntimeException denied){
        EventLog.log("搜索","无法打开曲库 "+denied.getClass().getSimpleName());
        endRequest(req,OPEN_FAILED);return;
      }
    }
    // Android can silently block a background launch. Never retry it or use a stale Deck.
    main.post(new Runnable(){
      public void run(){
        if(!pending(req))return;
        if(serial!=searchSerial || controls==null){endRequest(req,"已取消点歌");return;}
        if(SystemClock.elapsedRealtime()>=until){endRequest(req,OPEN_FAILED);return;}
        Cockpit c=screen==null?null:screen.cockpit;
        if(c!=null && c.readyForVoice() && !queueBusy()){
          EventLog.log("搜索","曲库已回到前台，处理点歌请求");
          c.voice(req,"",false);return;
        }
        main.postDelayed(this,150);
      }
    });
  }
  boolean pending(RequestMatch req){return pending==req && (req.ticket==0 || (link!=null && link.awaiting(req.ticket)));}
  void endRequest(RequestMatch req,String message){
    if(pending!=req)return;
    pending=null;
    if(req.ticket!=0 && link!=null)link.finishSearch(req.ticket,message);else toast(message);
  }
  void browseVoice(RequestMatch req,String group,boolean browse){
    if(screen!=null && screen.cockpit!=null && screen.cockpit.active && screen.host.hasWindowFocus())
      screen.cockpit.voice(req,group,browse);
    else endRequest(req,"请先打开飞牛音乐曲库再点歌");
  }
}
