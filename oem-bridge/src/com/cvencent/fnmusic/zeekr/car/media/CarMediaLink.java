package com.cvencent.fnmusic.zeekr.car.media;

import android.app.PendingIntent;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.support.v4.media.session.MediaControllerCompat;
import com.cvencent.fnmusic.zeekr.oem.EventLog;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Optional 8295 music client. No privileged services, package substitution or vehicle controls. */
public final class CarMediaLink implements AutoCloseable {
  public static final String CENTER = "com.zeekr.mediacenter";
  private static final ComponentName COMPONENT =
      new ComponentName(CENTER, "ecarx.xsf.mediacenter.ZeekrMediaCenterService");
  private static final String SUPPORT = "com.zeekr.sdk.base.internal.IZeekrSupportService";
  private static final String MEDIA = "com.zeekr.sdk.mediacenter.";
  private static final int SOURCE = 6;
  private static final long START_WINDOW=20000;
  private static final int[] VOICE = {
    0x2000001,0x2000002,0x2000004,0x2000008,0x2002000,0x4000001,0x4000002,
    0x4000004,0x4000008,0x4000010,0x4000020,0x4000100,0x4000200,0x4100000,
    0x4200000,0x4400000,0x10000001,0x10000002,0x2000010,0x2000020,0x2000400,
    0x4002000,0x4004000,0x4020000,0x4001000,0x4000040,0x4000080,0x2001000,
    0x2000800,0x1a000001
  };
  public interface Search { void request(String query, Bundle fields); }
  public Search search;
  public interface Commands {
    void run(int semantic, JSONObject args, java.util.function.BiConsumer<Boolean,String> result);
  }
  public Commands commands;
  public Runnable sourceLost,sourceGranted,selectionPlay;
  public void ifOwner(Runnable action){
    Link active=link;
    if(active==null || !active.ready || closed)return;
    int generation=cancelGeneration;
    worker.post(()->{
      if(generation!=cancelGeneration || !active.current() || !active.claimed || active.lost)return;
      int epoch=active.ownerEpoch;
      if(active.reconcileOwner(generation))
        main.post(()->{if(generation==cancelGeneration && epoch==active.ownerEpoch && active.current() && !active.lost && active.claimed && active.confirmedOwner)action.run();});
    });
  }
  private volatile CarQueue queue = new CarQueue(java.util.Collections.emptyList());
  public void setQueue(java.util.List<android.support.v4.media.session.MediaSessionCompat.QueueItem> list){
    CarQueue snapshot=new CarQueue(list);
    if(queue.same(snapshot))return;
    queue=snapshot;
    Link active=link;
    if(active!=null)worker.post(()->{if(active.current() && active.ready && active.claimed && !active.lost)active.publishQueue();});
  }
  public boolean publishedQueue(String listId){
    Link active=link;
    CarQueue snapshot=queue;
    return active!=null && active.canPublish()
        && active.published==snapshot && snapshot.listId.equals(listId);
  }
  // Main-thread ownership. A bound, still registering car is different from ordinary Android.
  private volatile Start pendingStart;
  private volatile int cancelGeneration;
  private final class Start implements Runnable {
    final Consumer<Boolean> result;
    final long deadline=SystemClock.elapsedRealtime()+3000;
    boolean sent;
    Start(Consumer<Boolean> callback){result=callback;}
    boolean valid(){return pendingStart==this && !closed && SystemClock.elapsedRealtime()<deadline;}
    void finish(boolean ok){
      if(pendingStart!=this)return;
      pendingStart=null;main.removeCallbacks(this);result.accept(ok);
    }
    public void run(){
      if(pendingStart!=this)return;
      status("音源申请超时，请重新选择歌曲");finish(false);
    }
    void dispatch(Link active){
      if(sent || !valid() || active==null || !active.current() || !active.ready)return;
      sent=true;
      worker.post(()->{
        if(!valid() || !active.current() || !active.ready)return;
        selectionDeadline=0;
        boolean acknowledged=active.claim(false) && valid();
        if(acknowledged){active.sent=false;active.refreshQueue=true;}
        // Card, queue and clock IPC are optional. A slow card must not hold the
        // user's transport command behind the source deadline.
        main.post(()->finish(acknowledged && active.current() && active.ready && active.claimed && !active.lost));
        if(acknowledged)active.publish(false);
      });
    }
  }
  public void cancelStart(){
    ++cancelGeneration;
    Link current=link;if(current!=null)current.startUntil=0;
    Start request=pendingStart;
    if(request!=null)request.finish(false);
  }
  public void beforePlay(Consumer<Boolean> result){
    // Pair a selection with an immediate Play, but never cross a separate Pause/cancel.
    int previousGeneration=cancelGeneration;
    cancelStart();
    if(closed){result.accept(false);return;}
    Link active=link;
    // Fall back only on ordinary Android. A known car service which declined
    // the binding has not authorised this player to take over the source.
    if(active==null && !bound){result.accept(centerUid<0);return;}
    if(active!=null && !active.current()){result.accept(false);return;}
    // Selection and Play often arrive together. Do not queue the second one
    // behind a slow card if the matching source has just been accepted. Only
    // an already confirmed source with card IPC still in flight may use the
    // longer interval, which is capped by the normal start deadline.
    if(active!=null && active.ready && active.claimed && !active.lost && !active.checkOnPlayback
        && active.claimGeneration==previousGeneration && active.lastRequest>0
        && SystemClock.elapsedRealtime()-active.lastRequest<=(active.confirmedOwner && active.sendingCard?3000:600)){
      active.claimGeneration=cancelGeneration;
      result.accept(true);return;
    }
    Start request=new Start(result);pendingStart=request;
    main.postDelayed(request,3000);
    request.dispatch(active);
  }
  private long nextVoice;
  private volatile long pendingVoice;
  private Link pendingOwner;
  public static final String REQUEST = "fn.voice.request";

  public boolean awaiting(long id) { return !closed && id != 0 && pendingVoice == id; }
  public static final long SEARCH_TIMEOUT = 24000;
  public void finishSearch(long id, String message) { respond(id,message,"",null,""); }
  public void respond(long id,String message,String chosen,JSONArray ids,String result) {
    if (!awaiting(id)) return;
    worker.post(
        () -> {
          if (pendingVoice != id || pendingOwner == null || !pendingOwner.current()) return;
          Link owner = pendingOwner;
          pendingOwner = null;
          pendingVoice = 0;
          try {
            JSONObject response =
                new JSONObject()
                    .put("msg", message)
                    .put("hintId", "")
                    .put("contentIdList", ids!=null?ids:chosen.isEmpty()?new JSONArray():new JSONArray().put(chosen))
                    .put("chosenContentId", chosen)
                    .put("contentType", "song")
                    .put("searchResult", result);
            int code =
                owner.request(
                    "sendVrTtsActionResult",
                    response.toString().getBytes(StandardCharsets.UTF_8),
                    owner.token);
            EventLog.log("VR", "点播结果已提交，返回码 " + code);
          } catch (Exception e) {
            EventLog.log("VR", "结果回传未确认");
          }
        });
  }

  private final Context ctx;
  private final MediaControllerCompat.TransportControls controls;
  private final PendingIntent open;
  private final Consumer<String> report;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final HandlerThread thread = new HandlerThread("fn-oem");
  private final Handler worker;
  private int centerUid = -1;
  private volatile boolean closed;
  private boolean bound;
  private volatile Link link;
  private volatile Info latest = new Info("", "", "", "", 0, 0, false, null, "");
  private final String identity;
  private volatile String ownership="尚未申请飞牛音源";
  public String ownership(){return ownership;}
  public boolean sourceUnavailable(){Link active=link;return active!=null && active.lost;}
  public boolean registered(){Link active=link;return active!=null && active.current() && active.ready;}
  // An explicit diagnostic read must not claim, resume or pause anything.
  public void inspectOwner(Consumer<String> result){
    Link active=link;
    if(active==null || !active.current() || !active.ready)return;
    worker.post(()->{
      if(!active.current() || !active.ready)return;
      int epoch=active.ownerEpoch,generation=cancelGeneration;
      String owner=active.queryOwner();
      String label=owner==null?"不可用":owner.isEmpty()?"未返回":active.ours(owner)?"飞牛":"其他应用";
      main.post(()->{
        if(!active.current() || !active.ready)return;
        result.accept(epoch==active.ownerEpoch && generation==cancelGeneration?label:"切源中，请重新查看");
      });
    });
  }
  public String cardReport(){
    Link active=link;
    if(active==null || !active.current() || !active.ready)return "";
    return "\n"+ownership+" · 申请 "+active.requests+" 次"
        +"\n上次归属查询 "+active.lastQuery+" · 上次切源通知 "+active.lastSelectionReport
        +"\n接收卡片 "+active.pushes+" · 确认后 "+active.selectedPushes+" · 主动查询 "+active.pulls.get()
        +"\n中心读取 "+active.centerReads.get()+" · 系统转读 "+active.systemReads.get()
        +" · 拒绝 "+active.denied.get()+" · 读歌词 "+active.lyricReads.get()+"（非空 "+active.nonemptyReads.get()+"）"
        +"\n图标读取 "+active.imageReads.get(26)+" · 资源号 "+active.imageReads.get(44)+" · 封面地址 "+active.imageReads.get(16);
  }
  // Only explicit player starts may reassert a grant made before audio was ready.
  public void playingSoon(){
    Link active=link;
    if(active==null || !active.ready || !active.claimed || active.lost || !active.current())return;
    active.startFrom=latest.playing?latest.id:"";
    active.startGeneration=cancelGeneration;
    active.startUntil=SystemClock.elapsedRealtime()+START_WINDOW;
  }
  public boolean unavailable(){Link active=link;return active==null || active.ended;}

  public static final class Info {
    final String id, title, artist, album, lrc;
    final long length, position, stamp;
    final boolean playing;
    final Uri cover;
    public boolean hasCover(){return cover!=null;}
    long activeId=-1,actions;
    int mode;
    boolean canFavorite,favorite,canMode,live;
    public Info liveLyrics(boolean value){live=value;return this;}
    private float speed=1f;
    private java.util.List<com.cvencent.fnmusic.zeekr.car.fnos.LrcParser.Line> lines=java.util.Collections.emptyList();
    public Info timing(java.util.List<com.cvencent.fnmusic.zeekr.car.fnos.LrcParser.Line> timeline,float rate){
      lines=timeline;
      if(rate>0 && rate<=8f)speed=rate;
      return this;
    }
    // Wake the display near the next line while leaving both the clock and the LRC unchanged.
    long nextTick(long pos){
      if(!playing || live || lines.isEmpty() || (length>0 && pos>=length))return 1000;
      int lo=0,hi=lines.size();
      while(lo<hi){int mid=(lo+hi)>>>1;if(lines.get(mid).timeMs<=pos+300)lo=mid+1;else hi=mid;}
      if(lo==lines.size())return 1000;
      return Math.max(40,Math.min(1000,(long)Math.ceil((lines.get(lo).timeMs-pos-300)/speed)));
    }
    String translation="";
    public Info session(long active,long allowed,int playMode,boolean modes,boolean likes,boolean liked,String translated){
      activeId=active;actions=allowed;mode=playMode;canMode=modes;canFavorite=likes;favorite=liked;
      translation=translated;return this;
    }

    public Info(
        String id,
        String title,
        String artist,
        String album,
        long length,
        long position,
        boolean playing,
        Uri cover,
        String lrc) {
      this.id = id;
      this.title = title;
      this.artist = artist;
      this.album = album;
      this.length = length;
      this.position = position;
      this.playing = playing;
      this.cover = cover;
      this.lrc = lrc.length() <= 96000 ? lrc : "";
      stamp = SystemClock.elapsedRealtime();
    }

    boolean sameTrackFields(Info other){
      return other!=null && id.equals(other.id) && title.equals(other.title) && artist.equals(other.artist)
          && album.equals(other.album) && length==other.length && playing==other.playing
          && java.util.Objects.equals(cover,other.cover) && translation.equals(other.translation)
          && activeId==other.activeId && actions==other.actions && mode==other.mode && canMode==other.canMode
          && canFavorite==other.canFavorite && favorite==other.favorite;
    }
    long elapsed() {
      long p = position + (playing ? (long)((SystemClock.elapsedRealtime() - stamp)*speed) : 0);
      return Math.max(0, length > 0 ? Math.min(p, length) : p);
    }
  }

  public CarMediaLink(
      Context context,
      MediaControllerCompat.TransportControls controls,
      PendingIntent open,
      Consumer<String> report) {
    this.ctx = context;
    this.controls = controls;
    this.open = open;
    this.report = report;
    // The manifest, card and registration must all name the installed package.
    identity = ctx.getPackageName();
    thread.start();
    worker = new Handler(thread.getLooper());
    worker.post(this::loadIcon);
  }
  private volatile String appIcon="";
  private void loadIcon(){
    // Prefer the host resource, including on launchers with a stale icon cache.
    if(!encodeIcon(true) && !encodeIcon(false))EventLog.log("OEM","车机图标不可用");
  }
  private boolean encodeIcon(boolean direct){
    android.graphics.Bitmap bitmap=null;
    try{
      android.graphics.drawable.Drawable icon=direct?ctx.getResources().getDrawable(ctx.getApplicationInfo().icon,null)
          :ctx.getApplicationInfo().loadIcon(ctx.getPackageManager());
      if(icon==null)return false;
      icon=icon.mutate();
      bitmap=android.graphics.Bitmap.createBitmap(96,96,android.graphics.Bitmap.Config.ARGB_8888);
      int w=Math.max(1,icon.getIntrinsicWidth()),h=Math.max(1,icon.getIntrinsicHeight());
      float scale=96f/Math.max(w,h);int dx=(96-Math.round(w*scale))/2,dy=(96-Math.round(h*scale))/2;
      icon.setBounds(dx,dy,96-dx,96-dy);icon.draw(new android.graphics.Canvas(bitmap));
      ByteArrayOutputStream png=new ByteArrayOutputStream();
      if(!bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,png) || png.size()==0)return false;
      appIcon=android.util.Base64.encodeToString(png.toByteArray(),android.util.Base64.NO_WRAP);
      return true;
    }catch(RuntimeException ex){return false;}
    finally{if(bitmap!=null)bitmap.recycle();}
  }

  private void status(String text) {
    if (closed) return;
    EventLog.log("OEM", text);
    main.post(
        () -> {
          if (!closed) report.accept(text);
        });
  }

  private final ServiceConnection connection =
      new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
          if (closed || !COMPONENT.equals(name)) return;
          attach(centerUid, binder);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
          link = null;
          status("媒体中心已断开 · 暂未确认音源");
        }

        @Override
        public void onBindingDied(ComponentName name) {
          link=null;
          if(closed)return;
          if(bound){try{ctx.unbindService(this);}catch(RuntimeException ignored){}bound=false;}
          ownership="媒体服务已更新 · 等待重新连接";
          status(ownership);
          main.postDelayed(()->{if(!closed && !bound && link==null)connectSystem();},500);
        }

        @Override
        public void onNullBinding(ComponentName name) {
          link = null;
          status("媒体中心未提供连接 · 暂未确认音源");
        }
      };
  // Package-local transport injection for in-process instrumentation. The production path checks
  // the system service and UID.
  static Consumer<CarMediaLink> connector = CarMediaLink::connectSystem;

  public void start() {
    connector.accept(this);
  }

  void attach(int serviceUid, IBinder binder) {
    centerUid = serviceUid;
    ownership="尚未申请飞牛音源";
    Link next = new Link(binder);
    link = next;
    worker.post(next::register);
  }

  private void connectSystem() {
    if (bound || closed) return;
    try {
      ServiceInfo svc = ctx.getPackageManager().getServiceInfo(COMPONENT, 0);
      if (!svc.exported
          || !svc.enabled
          || (svc.applicationInfo.flags
                  & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))
              == 0) {
        status("未发现可用的系统媒体接口");
        return;
      }
      centerUid = svc.applicationInfo.uid;
      Intent intent =
          new Intent("ecarx.xsf.mediacenter.intent.action.ZEEKR_EAS_SUPPORT_SERVICE")
              .setComponent(COMPONENT);
      bound = ctx.bindService(intent, connection, Context.BIND_AUTO_CREATE);
      status(bound ? "正在连接极氪媒体中心" : "车机不接受连接 · 暂未确认音源");
      main.postDelayed(
          () -> {
            if (bound && link == null && !closed) status("媒体中心未响应 · 暂未确认音源");
          },
          8000);
    } catch (PackageManager.NameNotFoundException e) {
      status("标准安卓播放 · 未检测到极氪媒体服务");
    } catch (RuntimeException e) {
      status("车机未允许连接 · 暂未确认音源");
    }
  }

  public static final String RECOVER = "com.trim.music.action.OEM_RECOVER";
  private long selectionDeadline;
  private int selectionGeneration;
  private volatile boolean playable;
  public void setPlayable(boolean value) { playable = value; }

  public void recover(boolean selected) {
    if (closed) return;
    int generation=cancelGeneration;
    worker.post(() -> {
      if(generation!=cancelGeneration)return;
      if(selected){
        selectionGeneration=generation;
        selectionDeadline=SystemClock.elapsedRealtime()+10000;
      }
      EventLog.log("OEM", selected ? "收到主屏选源请求" : "收到系统恢复通知");
      Link active = link;
      if (active != null && active.current() && active.ready) {
        if (selected) active.activate();
        else if (active.reconcileOwner(generation,false,true)) active.refreshGrant(true);
      }
    });
  }

  public void update(Info value) {
    Info previous = latest;
    latest = value;
    Link active = link;
    if (active == null || !active.ready || closed) return;
    boolean select=value.playing && !previous.playing;
    boolean next=value.playing && !value.id.isEmpty() && !value.id.equals(previous.id);
    final int generation=cancelGeneration;
    worker.post(()->{
      if(!active.current() || !active.ready)return;
      if(selectionDeadline!=0){active.activate();return;}
      Info now=latest;
      if(select && now.playing && active.lost){
        main.post(()->{if(active.current() && active.lost && latest.playing)controls.pause();});
        return;
      }
      if(active.lost)return;
      // Playback and metadata arrive independently. The first transition owns
      // the request even if the new title was delivered before the worker ran.
      if(!active.claimed){
        if(select && now.playing && generation==cancelGeneration)active.publish(true);
        return;
      }
      if((select || next) && now.playing && generation==cancelGeneration && value.id.equals(now.id)){
        if(!now.id.isEmpty() && active.startUntil>=SystemClock.elapsedRealtime()
            && active.startGeneration==generation && !active.startFrom.equals(now.id)){
          active.startUntil=0;
          if(active.claim(true))active.publish(false);
          return;
        }
        if(active.checkOnPlayback){
          // The card was accepted before playback, but the center still had
          // another source selected. Do not blindly restore a foreign card.
          if(active.claimGeneration!=generation || SystemClock.elapsedRealtime()-active.lastRequest>=START_WINDOW){
            if(active.reconcileOwner(generation))active.restoreCard();
            else if(!active.lost && active.checkOnPlayback)active.declined(true,generation,"原切源请求已过期，请重新点播");
          }else if(active.claim(true))active.publish(false);
          return;
        }
        active.restoreCard();return;
      }
      if(active.claimed && !active.lost)active.publish(false);
    });
  }

  @Override
  public void close() {
    closed = true;
    main.removeCallbacksAndMessages(null);
    Link last = link;
    link = null;
    worker.removeCallbacksAndMessages(null);
    worker.post(
        () -> {
          if (last != null) last.unregister();
          thread.quitSafely();
        });
    if (bound) {
      try {
        ctx.unbindService(connection);
      } catch (RuntimeException ignored) {
      }
      bound = false;
    }
  }

  private static byte[] textField(String s) {
    byte[] b = s.getBytes(StandardCharsets.UTF_8);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(10);
    int size = b.length;
    while (size > 127) {
      out.write(128 | (size & 127));
      size >>>= 7;
    }
    out.write(size);
    out.write(b, 0, b.length);
    return out.toByteArray();
  }

  private interface Dispatch {
    boolean accept(int code, Parcel input, Parcel output) throws Exception;
  }

  private interface Writer {
    void fill(Parcel p);
  }

  // A transferred PlaybackInfo handle is never a client, token or queue capability.
  static boolean displayField(int field){
    switch(field){
      case 2:case 3:case 4:case 7:case 9:case 11:case 12:case 16:case 24:case 25:case 26:case 27:case 37:case 42:case 44:return true;
      case 5:case 6:case 14:case 35:case 38:case 54:return true; // translated lyric fields
      default:return false;
    }
  }
  static boolean displayApp(int uid,ApplicationInfo app,String home){
    return app!=null && uid==app.uid && app.enabled && app.packageName!=null
        && (app.flags & (ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0
        && ("com.android.systemui".equals(app.packageName) || app.packageName.equals(home));
  }
  // Android checks the URI grant against the UID of the process decoding the image.
  // A grant to Media Center alone does not cover a SystemUI or Home image loader.
  public static java.util.Set<String> coverReaders(Context ctx){
    PackageManager pm=ctx.getPackageManager();
    java.util.Set<String> readers=new java.util.LinkedHashSet<>();
    try{
      ApplicationInfo app=pm.getApplicationInfo(CENTER,0);
      if(!app.enabled || (app.flags & (ApplicationInfo.FLAG_SYSTEM|ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))==0)return readers;
      readers.add(CENTER);
    }catch(PackageManager.NameNotFoundException | RuntimeException absent){return readers;}
    String home=systemHome(pm);
    for(String pkg:new String[]{"com.android.systemui",home}){
      if(pkg==null)continue;
      try{
        ApplicationInfo app=pm.getApplicationInfo(pkg,0);
        if(displayApp(app.uid,app,home) && displayUid(pm,app.uid,home,pkg))readers.add(pkg);
      }catch(PackageManager.NameNotFoundException | RuntimeException absent){ /* Optional display. */ }
    }
    return readers;
  }
  private static String systemHome(PackageManager pm){
    try{
      ResolveInfo resolved=pm.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),PackageManager.MATCH_DEFAULT_ONLY);
      if(resolved!=null && resolved.activityInfo!=null && !"android".equals(resolved.activityInfo.packageName))return resolved.activityInfo.packageName;
    }catch(RuntimeException absent){ /* SystemUI can still display the expanded card. */ }
    return null;
  }
  // Some builds bundle Home and SystemUI under one UID. Every package under
  // that UID must independently qualify, even for a single-file read grant.
  static boolean displayGroup(int uid,ApplicationInfo[] apps,String home){
    if(apps==null || apps.length==0 || apps.length>2)return false;
    for(ApplicationInfo app:apps)if(!displayApp(uid,app,home))return false;
    return apps.length==1 || !apps[0].packageName.equals(apps[1].packageName);
  }
  private static boolean displayUid(PackageManager pm,int uid,String home,String required){
    try{
      String[] names=pm.getPackagesForUid(uid);
      if(names==null || names.length==0 || names.length>2)return false;
      if(required!=null && !java.util.Arrays.asList(names).contains(required))return false;
      ApplicationInfo[] apps=new ApplicationInfo[names.length];
      for(int i=0;i<names.length;i++)apps[i]=pm.getApplicationInfo(names[i],0);
      return displayGroup(uid,apps,home);
    }catch(PackageManager.NameNotFoundException | RuntimeException unavailable){return false;}
  }
  private boolean trustedDisplay(int uid){
    PackageManager pm=ctx.getPackageManager();
    return displayUid(pm,uid,systemHome(pm),null);
  }

  private final class Link {
    final IBinder router;
    volatile IBinder token, media;
    volatile boolean ready, ended;
    boolean sent, requesting;
    volatile boolean claimed;
    volatile boolean lost;
    volatile long lastRequest;
    volatile boolean checkOnPlayback;
    boolean canPublish(){return current() && ready && claimed && !lost && !checkOnPlayback;}
    volatile boolean sendingSource,sendingCard;
    final java.util.concurrent.atomic.AtomicIntegerArray imageReads=new java.util.concurrent.atomic.AtomicIntegerArray(45);
    final java.util.concurrent.atomic.AtomicInteger centerReads=new java.util.concurrent.atomic.AtomicInteger();
    final java.util.concurrent.atomic.AtomicInteger systemReads=new java.util.concurrent.atomic.AtomicInteger();
    final java.util.concurrent.atomic.AtomicInteger denied=new java.util.concurrent.atomic.AtomicInteger();
    final java.util.concurrent.atomic.AtomicInteger nonemptyReads=new java.util.concurrent.atomic.AtomicInteger();
    // The car keeps this handle across title, lyrics and progress queries.
    // The callback still checks both the connection and caller on every read.
    final IBinder playbackInfo=callback(MEDIA+"IMusicPlaybackInfo",this::readInfo);
    volatile int pushes;
    final java.util.concurrent.atomic.AtomicInteger lyricReads=new java.util.concurrent.atomic.AtomicInteger();
    final java.util.concurrent.atomic.AtomicInteger pulls=new java.util.concurrent.atomic.AtomicInteger();
    Info lastCard;
    volatile Info lastLyricRead;
    CarQueue lastCardQueue;
    // Only the worker touches this flag. Repeated progress must not move the deadline.
    private boolean lyricPending;
    private long nextLiveSnapshot, nextMixedSnapshot;
    private final Runnable lyricFallback=this::flushLyrics;
    // Some hosts send a rolling, timestamped excerpt as if it were a replacement LRC.
    // A shorter excerpt entirely behind the playhead does not add a future cue.
    private boolean excerpt(Info card){
      int n=card.lines.size();
      return card.live || (lastCard!=null && !lastCard.live && n>0 && n<lastCard.lines.size()
          && card.lines.get(n-1).timeMs<=card.position);
    }
    private void flushLyrics(){
      lyricPending=false;
      if(!current() || !ready || lost || !claimed || !sent)return;
      Info data=latest,read=lastLyricRead;
      if(!excerpt(data) || !data.sameTrackFields(lastCard) || lastCardQueue!=queue || data.lrc.equals(lastCard.lrc))return;
      // A clock reader and a snapshot window can coexist. A pull only changes
      // the live fallback cadence, never the record of accepted cards.
      boolean pulled=read!=null && read.live==data.live && read.id.equals(data.id) && read.lrc.equals(data.lrc);
      if(pulled && !data.live)return; // Keep the complete snapshot instead of replacing it with history.
      long remaining=(pulled?nextMixedSnapshot:nextLiveSnapshot)-SystemClock.elapsedRealtime();
      if(remaining>0){
        // Recheck in case the clock reader stops while another window stays open.
        lyricPending=worker.postDelayed(lyricFallback,Math.min(6000,remaining));return;
      }
      publish(false,data);
    }
    boolean refreshQueue;
    volatile int startGeneration;
    volatile long startUntil;
    volatile String startFrom="";

    boolean ours(String name) {
      return identity.equals(name) || (identity+":"+(android.os.Process.myUid()/100000)).equals(name);
    }

    private volatile int requests,selectedPushes,ownerEpoch,grantEpoch;
    private int lastRefreshGrant=-1;
    private volatile String lastQuery="未查询",lastSelectionReport="未收到";
    private synchronized void confirmOwner(){
      if(lost)return;
      boolean changed=!confirmedOwner;
      if(changed)++grantEpoch;
      confirmedOwner=true;checkOnPlayback=false;
      ownership="系统当前音源为飞牛";
      if(changed && sourceGranted!=null)main.post(()->{
        if(current() && confirmedOwner && !lost && sourceGranted!=null)sourceGranted.run();
      });
    }
    private int attemptedGrant=-1,refreshSerial;
    private void refreshGrant(){refreshGrant(false);}
    private void refreshGrant(boolean wake){
      int grant=grantEpoch,serial=claimSerial,generation=cancelGeneration;
      if(!current() || !ready || lost || !confirmedOwner)return;
      if(!wake && (lastRefreshGrant==grant || attemptedGrant==grant))return;
      // A waking display may have discarded a previously accepted snapshot.
      // Count only cards delivered since this specific recovery began.
      int refresh=++refreshSerial,baseline=selectedPushes;
      attemptedGrant=grant;
      restoreCard();
      if(selectedPushes==baseline)worker.postDelayed(()->{
        if(current() && ready && !lost && confirmedOwner && grant==grantEpoch && selectedPushes==baseline
            && refresh==refreshSerial && serial==claimSerial && generation==cancelGeneration)restoreCard();
      },500);
    }
    // A recovery check must never request the source. A positive answer can
    // also arrive without callback 25. Reconcile both directions on the worker.
    boolean reconcileOwner(int generation){return reconcileOwner(generation,false);}
    boolean reconcileOwner(int generation,boolean claiming){return reconcileOwner(generation,claiming,false);}
    boolean reconcileOwner(int generation,boolean claiming,boolean wake){
      if(!current() || !ready || (lost && !wake) || generation!=cancelGeneration)return false;
      int epoch=ownerEpoch;
      String actual=ownerName();
      synchronized(this){
        if(!current() || (lost && !wake) || generation!=cancelGeneration)return false;
        // A live grant can finish a pending request, but must not restart
        // a previously interrupted song on a now different selection.
        if(epoch!=ownerEpoch)return claiming && confirmedOwner;
        if(ours(actual)){
          // Only an explicit wake may reconcile a previous loss. Network
          // recovery and a stale or missing reply cannot reopen the link.
          if(wake)lost=false;
          confirmOwner();return true;
        }
        if(actual!=null && !actual.isEmpty() && confirmedOwner && !claiming)
          declined(true,generation,"系统已切换到其他音源");
        return false;
      }
    }
    String ownerName(){
      int epoch=ownerEpoch;
      String name=queryOwner();
      if(epoch!=ownerEpoch){
        lastQuery="已被新通知替代";
        return lost?null:identity;
      }
      lastQuery=name==null?"不可用":name.isEmpty()?"空":ours(name)?"飞牛":"其他应用";
      return name;
    }
    private String queryOwner() {
      Parcel data = Parcel.obtain(), reply = Parcel.obtain();
      try {
        data.writeInterfaceToken(MEDIA + "IMediaCenterSvc");
        data.writeStrongBinder(token);
        if (!media.transact(44, data, reply, 0)) return null;
        reply.readException();
        return reply.readString();
      } catch (Exception unavailable) { return null; }
      finally { data.recycle(); reply.recycle(); }
    }

    void registerRecovery(int attempt) {
      if (!current() || !ready) return;
      String descriptor = MEDIA + "staterecover.IStateRecoverApiSvc";
      Parcel query=Parcel.obtain(), answer=Parcel.obtain(), data=Parcel.obtain(), reply=Parcel.obtain();
      try {
        query.writeInterfaceToken(MEDIA + "IMediaCenterSvc");
        if (!media.transact(33,query,answer,0)) throw new RemoteException();
        answer.readException();
        IBinder service=answer.readStrongBinder();
        if (service==null || !descriptor.equals(service.getInterfaceDescriptor())) throw new RemoteException();
        data.writeInterfaceToken(descriptor);
        data.writeStrongBinder(token);
        data.writeInt(1);
        data.writeString(new JSONObject().put("mAction",RECOVER).put("mPackage",ctx.getPackageName()).toString());
        if (!service.transact(1,data,reply,0)) throw new RemoteException();
        reply.readException();
        if (reply.readInt()!=0) { EventLog.log("OEM","选源恢复入口已登记"); return; }
      } catch (Exception ignored) {
        // Optional on some firmware. Keep the direct music callback available.
      } finally {query.recycle();answer.recycle();data.recycle();reply.recycle();}
      if (attempt<3) worker.postDelayed(()->registerRecovery(attempt+1),1500L*attempt);
      else EventLog.log("OEM","未确认选源恢复入口");
    }

    void activate() {
      if (!current() || !ready || selectionDeadline==0) return;
      int generation=selectionGeneration;
      if(generation!=cancelGeneration){selectionDeadline=0;return;}
      if (SystemClock.elapsedRealtime() >= selectionDeadline) {
        selectionDeadline=0;
        status("选源超时 · 请先在飞牛播放一首歌");return;
      }
      selectionDeadline=0;
      // The user can select FN before the first track exists. Advertise the
      // paused card immediately. Selection alone never invents a song to play.
      if(!claim(false))return;
      sent=false;refreshQueue=true;
      Info atSelection=latest;
      if (!atSelection.playing && playable && !atSelection.title.isEmpty()) {
        main.post(()->{
          if(generation!=cancelGeneration || !current() || !ready || !claimed || lost || latest.playing || !playable || !atSelection.id.equals(latest.id))return;
          if(selectionPlay!=null)selectionPlay.run();else controls.play();
        });
      }
      publish(false);
    }

    final int attempt;
    Link(IBinder router) { this(router,1); }
    Link(IBinder router,int attempt) {
      this.router=router;this.attempt=attempt;
    }
    void registrationTimeout(){
      if(!current() || ready)return;
      if(attempt>=3 || !router.isBinderAlive()){
        fail("音源注册超时 · 暂未确认音源");return;
      }
      // Expire the whole callback set before retrying. Never renew a play
      // deadline or carry an old token into a new registration.
      fail("音源回执超时 · 准备第 "+(attempt+1)+" 次注册");
      main.postDelayed(()->{
        if(closed || link!=this || !router.isBinderAlive())return;
        Link retry=new Link(router,attempt+1);
        link=retry;
        worker.post(retry::register);
      },attempt==1?500:1500);
    }

    boolean current() {
      return !closed && !ended && link == this;
    }

    private IBinder callback(String descriptor, Dispatch dispatch) {
      return new Binder() {
        {
          attachInterface(null, descriptor);
        }

        @Override
        protected boolean onTransact(int code, Parcel in, Parcel out, int flags)
            throws RemoteException {
          if (code == INTERFACE_TRANSACTION) {
            if (out != null) out.writeString(descriptor);
            return true;
          }
          if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION)
            return super.onTransact(code, in, out, flags);
          if (!current() || in.dataSize() > 262144) return false;
          int uid=getCallingUid();
          boolean direct=uid==centerUid;
          if(!direct && (this!=playbackInfo || !displayField(code) || out==null || (flags & IBinder.FLAG_ONEWAY)!=0
              || !canPublish() || !trustedDisplay(uid) || !canPublish())){
            denied.incrementAndGet();return false;
          }
          try {
            in.enforceInterface(descriptor);
            if(!direct && in.dataAvail()!=0){denied.incrementAndGet();return false;}
            boolean handled=dispatch.accept(code, in, out);
            if(this==playbackInfo){
              if(handled){
                (direct?centerReads:systemReads).incrementAndGet();
                if(code==16 || code==26 || code==44)imageReads.incrementAndGet(code);
              }
              else denied.incrementAndGet();
            }
            return handled;
          } catch (Exception e) {
            denied.incrementAndGet();
            return false;
          }
        }
      };
    }

    private int request(String method, byte[] arg, IBinder listener) throws RemoteException {
      Parcel data = Parcel.obtain(), reply = Parcel.obtain();
      try {
        data.writeInterfaceToken(SUPPORT);
        data.writeInt(1);
        data.writeString("mediacenter");
        data.writeString("ZeekrMediaCenterAPI");
        data.writeString(method);
        data.writeByteArray(arg);
        data.writeByteArray(null);
        data.writeStrongBinder(listener);
        if (!router.transact(3, data, reply, 0))
          throw new RemoteException("Unsupported music interface");
        reply.readException();
        return reply.readInt() == 1 ? reply.readInt() : 0;
      } finally {
        data.recycle();
        reply.recycle();
      }
    }

    private boolean send(int code, Writer body) throws RemoteException {
      IBinder target = media, lease = token;
      if (target == null || lease == null) return false;
      Parcel data = Parcel.obtain(), reply = Parcel.obtain();
      try {
        data.writeInterfaceToken(MEDIA + "IMediaCenterSvc");
        data.writeStrongBinder(lease);
        body.fill(data);
        sendingSource=code==6 || code==9 || code==7;
        sendingCard=code==7;
        try{if (!target.transact(code, data, reply, 0)) return false;}
        finally{sendingCard=false;sendingSource=false;}
        reply.readException();
        return (code != 7 && code != 6 && code != 5) || reply.readInt() != 0;
      } finally {
        data.recycle();
        reply.recycle();
      }
    }

    void fail(String message) {
      if (!current()) return;
      status(message);
      ended = true;
      unregister();
    }

    void unregister() {
      ready = false;
      if (media != null && token != null)
        try {
          send(5, p -> {});
        } catch (Exception ignored) {
        }
      token = null;
      media = null;
    }

    private void ack(Parcel out) {
      if (out != null) out.writeNoException();
    }

    void register() {
      if (!current()) return;
      try {
        if (!SUPPORT.equals(router.getInterfaceDescriptor())) {
          fail("媒体接口不匹配 · 暂未确认音源");
          return;
        }
        IBinder grant =
            callback(
                CENTER + ".ITokenCallBack",
                (code, in, out) -> {
                  if (code != 1) return false;
                  IBinder value = in.readStrongBinder();
                  ack(out);
                  worker.post(
                      () -> {
                        if (!current() || requesting) return;
                        token = value;
                        acquire();
                      });
                  return true;
                });
        IBinder client = callback(MEDIA + "IZeekrMusicClient", this::command);
        IBinder registration =
            callback(
                MEDIA + "IRegisterCallBack",
                (code, in, out) -> {
                  if (out == null || (code != 1 && code != 2)) return false;
                  out.writeNoException();
                  out.writeStrongBinder(code == 1 ? grant : client);
                  return true;
                });
        int result = request("mediaCenterRegisterMusicNew", textField(identity), registration);
        if (result != 200) {
          fail("车机拒绝音源注册 · 返回码 " + result);
          return;
        }
        status("音源申请已接收 · 等待媒体服务回执");
        worker.postDelayed(this::registrationTimeout,6000);
      } catch (Exception e) {
        fail("音源注册未完成 · " + e.getClass().getSimpleName());
      }
    }

    void acquire() {
      if (token == null || !token.isBinderAlive()) {
        fail("车机没有返回有效音源凭据");
        return;
      }
      requesting = true;
      try {
        IBinder receiver =
            callback(
                MEDIA + "IMediaCenterSvcCallBack",
                (code, in, out) -> {
                  if (code == 1 && out != null) {
                    out.writeNoException();
                    out.writeStrongBinder(token);
                    return true;
                  }
                  if (code != 2) return false;
                  IBinder value = in.readStrongBinder();
                  ack(out);
                  worker.post(() -> connected(value));
                  return true;
                });
        int result = request("mediaCenterUpdateMediaContentNew", textField(""), receiver);
        if (result != 200) fail("媒体服务申请未通过 · 返回码 " + result);
      } catch (Exception e) {
        fail("未取得媒体服务回执");
      }
    }

    void connected(IBinder value) {
      if (!current() || ready) return;
      try {
        if (value == null || !(MEDIA + "IMediaCenterSvc").equals(value.getInterfaceDescriptor())) {
          fail("车机媒体服务版本不匹配");
          return;
        }
        media = value;
        if (!send(8, p -> p.writeIntArray(new int[] {SOURCE}))) {
          fail("车机不接受该音源类型");
          return;
        }
        ready = true;
        main.post(()->{Start request=pendingStart;if(request!=null)request.dispatch(this);});
        status("音源已注册 · 等待车机选择");
        registerRecovery(1);
        if (selectionDeadline != 0) activate();
        else if (attempt==1 && latest.playing) publish(true);
        else if (!latest.id.isEmpty() && reconcileOwner(cancelGeneration)) refreshGrant();
        scheduleClock();
        if (current()) registerVoice();
      } catch (Exception e) {
        fail("音源登记失败 · 暂未确认音源");
      }
    }

    private final Runnable tick =
        new Runnable() {
          @Override
          public void run() {
            if (!current() || !ready) return;
            if (selectionDeadline != 0) activate();
            if (latest.playing && canPublish())clock();
            else scheduleClock();
          }
        };
    private void scheduleClock(){Info now=latest;scheduleClock(now,now.elapsed(),0);}
    private void scheduleClock(Info sentInfo,long position,long elapsed){
      worker.removeCallbacks(tick);
      if(!current() || !ready)return;
      Info now=latest;
      // Compute from the position actually sent. A slow Binder call may have
      // crossed a lyric boundary before returning to the worker.
      long delay=now==sentInfo?Math.max(40,now.nextTick(position)-elapsed):now.nextTick(now.elapsed());
      worker.postDelayed(tick,canPublish()?delay:1000);
    }

    // Some receivers discard the type and the queue when their card reopens.
    // Restore the type before the card without taking another player's source.
    void restoreCard(){
      if(!current() || !ready || lost)return;
      try{
        if(!send(9,p->p.writeInt(SOURCE))){status("恢复音源类型未确认");return;}
      }catch(Exception ex){status("恢复音源类型失败");return;}
      if(!current() || !ready || lost)return;
      claimed=true;sent=false;refreshQueue=true;publish(false);
    }
    volatile CarQueue published;
    void publishQueue(){
      CarQueue snapshot=queue;
      if((!refreshQueue && published==snapshot) || !canPublish())return;
      refreshQueue=false;
      try{
        if(send(31,p->{p.writeInt(SOURCE);p.writeInt(0);snapshot.write(p);}))published=snapshot;
      }catch(Exception unsupported){EventLog.log("OEM","队列接口不可用");}
    }
    private boolean clockFailed;
    private int claimSerial;
    private volatile boolean confirmedOwner;
    private volatile int claimGeneration;
    private boolean claim(boolean retry) {
      if(!current() || !ready || (retry && lost))return false;
      long now=SystemClock.elapsedRealtime();
      if(!retry && claimed && !lost && !checkOnPlayback && claimGeneration==cancelGeneration
          && lastRequest>0 && now-lastRequest<=600)return true;
      int serial=++claimSerial,generation=cancelGeneration;
      claimGeneration=generation;checkOnPlayback=false;
      // Cancelling a renewal must not revoke a previously accepted source or
      // its live queue. A refusal or a source-loss callback still blocks both.
      // Refresh the fast-path timestamp only after both calls have succeeded.
      if(lost || !claimed){published=null;claimed=false;}
      sent=false;
      if(!retry){lost=false;confirmedOwner=false;}
      try {
        boolean requestSource=!retry;
        if(retry){
          String actual=ownerName();
          if(lost || !current() || generation!=cancelGeneration)return false;
          if(ours(actual))confirmOwner();
          else if(actual!=null && !actual.isEmpty()){
            if(confirmedOwner)return declined(true,generation,"系统已切换到其他音源");
            requestSource=true;
          }else if(!confirmedOwner && latest.playing && startGeneration==generation){
            // Some firmware accepts the pre-play grant but has no owner query.
            // This renewal consumes the explicit start, never a periodic clock.
            requestSource=true;
          }
        }
        if(requestSource){
          requests++;
          if(!send(6,p->{}) && !reconcileOwner(generation,true)){
            if(lost || !current() || generation!=cancelGeneration)return false;
            return declined(retry,generation,"媒体中心未授予音源 · 可重新选择飞牛");
          }
        }
        if(lost || !current() || generation!=cancelGeneration)return false;
        if(!send(9,p->p.writeInt(SOURCE)))return declined(retry,generation,"音源类型未确认");
        if(lost || !current() || generation!=cancelGeneration)return false;
        lastRequest=SystemClock.elapsedRealtime();claimed=true;refreshQueue=true;
        if(retry)startUntil=0;
        ownership=confirmedOwner?"系统当前音源为飞牛":"等待车机确认当前音源";
        EventLog.log("OEM",requestSource?"已提交飞牛音源和类型":"播放后刷新音源类型");
        worker.postDelayed(()->verifyOwner(serial,claimGeneration,retry,0),900);
        return true;
      }catch(Exception e){
        return declined(retry,generation,"申请音源失败 · "+e.getClass().getSimpleName());
      }
    }
    private boolean declined(boolean retry,int generation,String reason){
      if(!current() || generation!=cancelGeneration)return false;
      lost=true;claimed=false;confirmedOwner=false;startUntil=0;
      published=null;sent=false;checkOnPlayback=false;
      ownership=reason;
      if(retry)main.post(()->{
        if(!current() || !lost || generation!=cancelGeneration)return;
        if(sourceLost!=null)sourceLost.run();
        if(latest.playing)controls.pause();
      });
      status(reason);return false;
    }
    private void verifyOwner(int serial,int generation,boolean retried,int read){
      // While paused, a silent selection may complete after both early reads.
      // One final read at 14.4 s accommodates a slow manual handoff. It cannot
      // renew a paused request. A playing retry stays short (0.9 / 1.8 s).
      boolean finalRead=read>=(retried?1:4);
      if(!current() || !ready || lost || !claimed || serial!=claimSerial || generation!=cancelGeneration)return;
      int epoch=ownerEpoch;
      String actual=ownerName();
      boolean renew=false;
      synchronized(this){
        if(!current() || lost || serial!=claimSerial || generation!=cancelGeneration || epoch!=ownerEpoch)return;
        if(ours(actual))confirmOwner();
        else if(actual==null || actual.isEmpty()){
          if(confirmedOwner)return;
          ownership="系统未返回当前音源";
        }else{
          if(confirmedOwner || (retried && finalRead)){
            declined(true,generation,"系统仍选中其他音源 · 可在更多中手动切换");return;
          }
          ownership="系统仍显示其他音源";
          renew=!retried && latest.playing;
          if(renew && SystemClock.elapsedRealtime()-lastRequest>=START_WINDOW){
            declined(true,generation,"原切源请求已过期，请重新点播");return;
          }
          checkOnPlayback=!retried && !renew;
          if(finalRead && !renew)status("系统仍选中其他音源 · 可在更多中手动切换");
        }
      }
      // Never issue IPC under the callback lock. Some clients only subscribe
      // after selection. Replay one full snapshot for this grant, without play.
      if(epoch!=ownerEpoch || generation!=cancelGeneration)return;
      if(ours(actual))refreshGrant();
      else if(renew){if(claim(true))publish(false);}
      else if(!finalRead)worker.postDelayed(()->verifyOwner(serial,generation,retried,read+1),900L<<read);
    }
    private void clock(){
      Info now=latest;
      long started=SystemClock.elapsedRealtime(),position=now.elapsed();
      try{
        if(!send(11,p->p.writeLong(position)))throw new RemoteException();
        clockFailed=false;
      }catch(Exception e){
        if(!clockFailed)EventLog.log("OEM","进度上报失败，保留播放和小窗控制");
        clockFailed=true;
      }finally{scheduleClock(now,position,SystemClock.elapsedRealtime()-started);}
    }
    void publish(boolean select){publish(select,null);}
    void publish(boolean select,Info liveFallback) {
      if(lost || !current() || !ready || (select && !claim(false)))return;
      if(!canPublish())return;
      try {
        Info card=latest;
        CarQueue snapshot=queue;
        // An intervening update owns its own publication, even if its text matches.
        if(liveFallback!=null && (card!=liveFallback || snapshot!=lastCardQueue))return;
        boolean newTrack=lastCard==null || !card.id.equals(lastCard.id) || card.activeId!=lastCard.activeId;
        boolean rolling=excerpt(card);
        if(newTrack || !rolling){
          if(lyricPending){worker.removeCallbacks(lyricFallback);lyricPending=false;}
          nextLiveSnapshot=nextMixedSnapshot=0;
          lastLyricRead=null;
        }
        if(sent && !refreshQueue && lastCardQueue==snapshot && card.sameTrackFields(lastCard)){
          // A dashboard pull of live text does not refresh the system lyric
          // window's cached copy. Notify it once when the full timeline arrives.
          boolean fullArrived=lastCard.live && !card.live && !card.lrc.isEmpty();
          if(!fullArrived && card.lrc.equals(lastCard.lrc)){publishQueue();clock();return;}
          if(rolling && liveFallback==null && !lastCard.lrc.isEmpty() && !card.lrc.isEmpty()){
            clock();
            if(!lyricPending)lyricPending=worker.postDelayed(lyricFallback,320);
            return;
          }
        }
        if(lyricPending){worker.removeCallbacks(lyricFallback);lyricPending=false;}
        int grant=confirmedOwner?grantEpoch:-1;
        if(!send(7,p->p.writeStrongBinder(playbackInfo))){
          sent=false;status("小窗未接收歌曲信息，保留播放");return;
        }
        if(lost || !current())return;
        if(confirmedOwner && grant==grantEpoch){selectedPushes++;lastRefreshGrant=grant;}
        if(card.live){
          long acceptedAt=SystemClock.elapsedRealtime();
          nextMixedSnapshot=acceptedAt+18000;
          if(liveFallback!=null)nextLiveSnapshot=acceptedAt+6000;
        }
        lastCard=card;lastCardQueue=snapshot;pushes++;
        if(!sent){sent=true;status("车机已接收播放信息 · 卡片显示待确认");}
      }catch(Exception e){
        sent=false;status("小窗同步异常 · "+e.getClass().getSimpleName());return;
      }
      if(!current() || lost || !claimed)return;
      publishQueue();clock();
    }

    boolean runControl(int action,JSONObject q,java.util.function.BiConsumer<Boolean,String> reply){
      // A trusted Play can arrive while the media token is still pending.
      // beforePlay handles its timeout and a later Pause cancels it.
      if(!current() || (!ready && action!=0x2000001 && action!=0x2000002 && action!=0x2002000) || commands==null)return false;
      boolean skip=action==0x2000004 || action==0x2000008;
      if(skip && lost)return false;
      if(action==0x2000001)EventLog.log("OEM",ready?"收到车机播放键":"注册中收到播放键");
      return main.post(()->{
        if(!current()){reply.accept(false,"播放会话已更换");return;}
        if(skip && lost){reply.accept(false,"已切换到其他音源");return;}
        if(action==-2 && (lost || !claimed || !queue.listId.equals(q.optString("listId")))){reply.accept(false,"队列已更新");return;}
        commands.run(action,q,(ok,msg)->{if(current())reply.accept(ok,msg);});
      });
    }
    void widgetResult(IBinder callback,String method,boolean ok,String message){
      if(callback==null || !current())return;
      Parcel data=Parcel.obtain();
      try{
        byte[] text=textField(message);text[0]=18;
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();bytes.write(8);
        int code=ok?200:400;bytes.write((code&127)|128);bytes.write(code>>>7);bytes.write(text,0,text.length);
        data.writeInterfaceToken("com.zeekr.sdk.base.internal.IZeekrPlatformCallback");
        data.writeInt(1);data.writeString(method);data.writeByteArray(bytes.toByteArray());data.writeByteArray(null);
        callback.transact(1,data,null,IBinder.FLAG_ONEWAY);
      }catch(Exception ignored){EventLog.log("OEM","小窗回执未确认");}finally{data.recycle();}
    }
    private long lastSelection;
    private synchronized boolean freshSelection(){
      long now=SystemClock.elapsedRealtime();
      if(sendingSource || pendingStart!=null)return false;
      if(!lost && claimed && ((!latest.playing && (now-lastRequest<=600 || now<=startUntil))
          || (lastSelection!=0 && now-lastSelection<=600)))return false;
      lastSelection=now;
      return true;
    }
    // Called from Binder, including reentrant calls during a worker IPC.
    // Never hold this monitor while calling the media service.
    private synchronized void ownerChanged(boolean mine){
      int generation=cancelGeneration;
      lost=!mine;
      if(mine)confirmOwner();
      else{confirmedOwner=false;ownership="系统已切换到其他音源";}
      lastSelectionReport=mine?"飞牛":"其他应用";
      int epoch=++ownerEpoch;
      worker.post(()->{
        if(!current() || !ready || epoch!=ownerEpoch)return;
        if(!mine){
          if(!lost)return;
          ++claimSerial;claimed=false;selectionDeadline=0;sent=false;published=null;startUntil=0;checkOnPlayback=false;
          pendingOwner=null;pendingVoice=0;
          main.post(()->{
            if(!current() || !lost || epoch!=ownerEpoch)return;
            // A new tap can already have been refused by the time this earlier
            // loss reaches main. Keep its result, but still silence old audio.
            if(generation==cancelGeneration && sourceLost!=null)sourceLost.run();
            if(latest.playing)controls.pause();
          });
        }else if(!lost)refreshGrant();
      });
    }
    boolean command(int op, Parcel data, Parcel reply) {
      if (op == 25) {
        String selected = data.readString();
        if(selected!=null && !selected.isEmpty())ownerChanged(ours(selected));
        ack(reply);
        return true;
      }
      if (reply == null) return false;
      if (op == 8) {
        boolean ok = data.readInt() == SOURCE && current();
        // Some centers echo source selection synchronously during 6/9/7.
        // Acknowledge it without starting the previous song or posting another claim.
        if(ok && freshSelection())recover(true);
        reply.writeNoException();
        reply.writeInt(ok ? 1 : 0);
        return true;
      }
      if(op==17){reply.writeNoException();reply.writeInt(data.readInt()==SOURCE?1:0);return true;}
      if(op==15 || op==32 || op==21){
        int type=data.readInt();JSONObject q=new JSONObject();boolean accepted=false;
        try{
          q.put("expectedMediaId",latest.id);
          if(op==21){
            String item=data.readString();CarQueue snap=queue;int index=snap.ids.indexOf(item);
            if(type==SOURCE && snap==published && !lost && claimed && index>=0){
              q.put("queueId",snap.items.get(index).getQueueId()).put("listId",snap.listId);
              accepted=runControl(-2,q,(ok,msg)->{if(!ok)EventLog.log("OEM","旧接口选歌失败 · "+msg);});
            }
          }else{
            boolean like=data.readInt()!=0;
            accepted=latest.canFavorite && runControl(like?0x2000010:0x2000020,q,(ok,msg)->{});
          }
        }catch(org.json.JSONException ignored){}
        reply.writeNoException();reply.writeInt(accepted?1:0);return true;
      }
      if (op>=41 && op<=47) {
        data.readInt(); // caller context, not the music source
        int screen=data.readInt();int value=op>=45?data.readInt():0;
        boolean like=op==45 && data.readInt()!=0;
        String item=op==47?data.readString():null;
        IBinder receiver=data.readStrongBinder();
        int[] actions={0x2000001,0x2000002,0x2000004,0x2000008,like?0x2000010:0x2000020,0x2000400,-2};
        String method=new String[]{"playCtrlPlayV2","playCtrlPauseV2","playCtrlNextV2","playCtrlPreviousV2","playCtrlCollectV2","ctrlPlayTypeV2","selectMediaPlayV2"}[op-41];
        JSONObject q=new JSONObject();
        try{
          q.put("playUseScreen",screen).put("expectedMediaId",latest.id).put("modeType",value);
          if(op==47){
            CarQueue snap=queue;int index=snap.ids.indexOf(item);
            if(value==SOURCE && snap==published && !lost && claimed && index>=0)
              q.put("queueId",snap.items.get(index).getQueueId()).put("listId",snap.listId);
          }
        }catch(Exception invalid){return false;}
        int action=actions[op-41];
        boolean accepted=runControl(action,q,(ok,msg)->worker.post(()->widgetResult(receiver,method,ok,msg)));
        if(!accepted)worker.post(()->widgetResult(receiver,method,false,"车机播放服务未就绪"));
        reply.writeNoException();reply.writeInt(1);return true;
      }
      if(op==18 || op==26 || op==36 || op==7){
        JSONObject q=new JSONObject();
        try{
          if(op==36){long ms=data.readLong();if(ms<0)return false;q.put("mediaCtrl",Long.toString(ms/1000));}
          if(op==7)q.put("modeType",data.readInt());
        }catch(Exception invalid){return false;}
        boolean accepted=runControl(op==18?0x4001000:op==26?0x2002000:op==7?0x2000400:0x4020000,q,(ok,msg)->{});
        reply.writeNoException();reply.writeInt(accepted?1:0);return true;
      }
      if (op >= 1 && op <= 4) {
        reply.writeNoException();
        int action=0x2000000 | (1 << (op-1));
        reply.writeInt(runControl(action,new JSONObject(),(ok,msg)->{}) ? 1 : 0);
        return true;
      }
      if (op < 10 || op > 14) return false;
      reply.writeNoException();
      switch (op) {
        case 10:
          pulls.incrementAndGet();
          reply.writeStrongBinder(playbackInfo);
          break;
        case 11:
          reply.writeIntArray(new int[] {SOURCE});
          break;
        case 12:
          reply.writeInt(SOURCE);
          break;
        case 13:
          reply.writeLong(latest.elapsed());
          break;
        case 14:
          if(data.dataAvail()>=4)data.readInt();
          queue.write(reply);
          break;
      }
      return true;
    }

    boolean readInfo(int field, Parcel data, Parcel reply) {
      if (reply == null || field < 1 || field > 54) return false;
      Info v = latest;
      reply.writeNoException();
      switch (field) {
        case 1:
        case 33:
        case 39:
        case 40:
          if(open==null){reply.writeInt(0);break;}
          reply.writeInt(1);
          open.writeToParcel(reply, 0);
          break;
        case 2:
          reply.writeString(v.title.isEmpty()?"飞牛音乐":v.title);
          break;
        case 3:
          reply.writeString(v.artist);
          break;
        case 4:
          reply.writeString(v.album);
          break;
        case 7:
          reply.writeLong(v.length);
          break;
        case 9:
          reply.writeInt(SOURCE);
          break;
        case 11:
          reply.writeInt(v.playing ? 1 : 0);
          break;
        case 12:
          lyricReads.incrementAndGet();reply.writeString(v.lrc);lastLyricRead=v;
          if(!v.lrc.isEmpty())nonemptyReads.incrementAndGet();
          break;
        case 16:
          reply.writeInt(v.cover == null ? 0 : 1);
          if (v.cover != null) v.cover.writeToParcel(reply, 0);
          break;
        case 8:reply.writeInt(queue.index(v.activeId));break;
        case 18:reply.writeInt(v.mode);break;
        case 20:reply.writeInt(v.canFavorite?1:0);break;
        case 21:reply.writeInt(v.favorite?1:0);break;
        case 24:
          CarQueue currentQueue=queue;int index=currentQueue.index(v.activeId);
          reply.writeString(index<0?v.id:currentQueue.ids.get(index));
          break;
        case 28:reply.writeInt(v.canMode?1:0);break;
        case 25:
          reply.writeString("飞牛音乐");
          break;
        case 27:
          reply.writeString(ctx.getPackageName());
          break;
        case 29:
        case 43:
          reply.writeInt(1);
          break;
        case 31:
        case 32:
          reply.writeInt(0);
          break;
        case 37:
          reply.writeString("SONG");
          break;
        case 42:
          reply.writeLong(v.elapsed());
          break;
        case 44:reply.writeInt(ctx.getApplicationInfo().icon);break;
        case 47:
          reply.writeInt(((v.actions&6)!=0 || v.title.isEmpty()?2:0)|((v.actions&16)!=0?4:0)|((v.actions&32)!=0?1:0));
          break;
        case 48:reply.writeInt((v.actions&256)!=0?1:0);break;
        case 49:case 50:reply.writeInt(3);break;
        case 52:
          reply.writeString("{}");
          break;
        case 26:reply.writeString(appIcon);break;
        case 30:reply.writeString(queue.listId);break;
        case 5:case 6:case 14:case 35:case 38:case 54:
          reply.writeString(v.translation);break;
        case 45:case 46:
          reply.writeString("");
          break;
        default:
          reply.writeInt(0);
      }
      return true;
    }

    void registerVoice() {
      try {
        IBinder voice =
            callback(
                "com.ecarx.eas.xsf.mediacenter.IExCallback",
                (code, in, out) -> {
                  if (out == null || (code != 1 && code != 2)) return false;
                  if (code == 2) {
                    out.writeNoException();
                    out.writeInt(0);
                    return true;
                  }
                  int channel = in.readInt();
                  in.readString();
                  String args = in.readString();
                  in.readStrongBinder();
                  if (channel == 2 && args != null && args.length() <= 16384)
                    worker.post(() -> voiceRequest(args));
                  out.writeNoException();
                  out.writeString(null);
                  return true;
                });
        int result = request("registerEx", identity.getBytes(StandardCharsets.UTF_8), voice);
        if (result != 200) {
          EventLog.log("VR", "语音通道未接收 " + result);
          return;
        }
        JSONObject info =
            new JSONObject()
                .put("mediaPackageName", identity)
                .put("mediaDescription", "飞牛音乐")
                .put(
                    "mediaVersion",
                    ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName)
                .put("channelDataType", 0);
        JSONArray actions = new JSONArray();
        for (int semantic : VOICE) actions.put(semantic);
        JSONObject declaration =
            new JSONObject().put("vrChannelInfo", info).put("semanticsTypes", actions);
        int vr =
            request(
                "declareVrSemanticsCapability",
                declaration.toString().getBytes(StandardCharsets.UTF_8),
                token);
        EventLog.log("VR", "语音声明返回 " + vr + "，等待指令验证");
      } catch (Exception e) {
        EventLog.log("VR", "语音接口未确认，保留安卓搜索入口");
      }
    }

    void voiceRequest(String args) {
      if (!current() || !ready) return;
      try {
        JSONObject q = new JSONObject(args);
        if (q.optInt("playUseScreen", 0) != 0) return;
        int semantic = q.getInt("semantic");
        // The reference advertises this code but neither of its handlers accepts it.
        // Reply explicitly when received, without advertising unsupported playback.
        boolean known=semantic==0x4000400;
        for(int code:VOICE)if(code==semantic)known=true;
        if(known){
            EventLog.log("VR", "收到语音指令 " + semantic);
            final long id = ++nextVoice;
            pendingOwner = this;
            pendingVoice = id;
            if(semantic==0x4000400){finishSearch(id,"飞牛音乐暂不支持这个语音指令");return;}
            boolean target=q.optInt("userSelect",0)==1 || q.optJSONArray("contentIdList")!=null;
            for(String field:new String[]{"titleName","artistName","albumName","playlistName","searchQuery","chosenContentId","contentId","tag","mediaSource"})
              if(!q.optString(field,"").trim().isEmpty())target=true;
            if(semantic==0x2000800)semantic=0x2000002;
            if(semantic==0x2001000 || (semantic==0x4000001 && !target))semantic=0x2000001;
            if(semantic==0x1a000001)semantic=target?0x4000002:0x2000004;
            if(semantic<0x4000000 || semantic>=0x10000000 || semantic==0x4001000 || semantic==0x4002000 || semantic==0x4004000 || semantic==0x4020000){
              if(!runControl(semantic,q,(ok,msg)->finishSearch(id,msg)))finishSearch(id,"播放服务未就绪");
              return;
            }
            String picked=q.optString("chosenContentId","").trim();
            if(picked.isEmpty())picked=q.optString("contentId","").trim();
            JSONArray ids=q.optJSONArray("contentIdList");
            boolean selecting=q.optInt("userSelect",0)==1 || !picked.isEmpty() || (ids!=null && ids.length()>0);
            if(selecting){
              if(picked.isEmpty() && ids!=null && ids.length()==1)picked=ids.optString(0,"");
              if(!picked.startsWith("fn:") || picked.length()>96){finishSearch(id,"选歌结果已失效，请重新搜索");return;}
              Bundle selection=new Bundle();selection.putLong(REQUEST,id);
              selection.putString("fn.chosen",picked);selection.putString("fn.searchId",q.optString("searchId",""));
              main.post(()->{if(current() && awaiting(id) && search!=null)search.request("选歌",selection);});
              worker.postDelayed(()->finishSearch(id,"暂未确认选歌结果"),SEARCH_TIMEOUT);
              return;
            }
            String title = q.optString("titleName", "").trim();
            String artist = q.optString("artistName", "").trim();
            String album = q.optString("albumName", "").trim();
            String group=semantic==0x4000100?"收藏":semantic==0x4000200?"已下载":semantic==0x4100000?"最近播放":"";
            String term = q.optString("searchQuery", "").trim();
            String playlist=q.optString("playlistName","").trim();
            boolean namedList=group.isEmpty() && (!playlist.isEmpty() ||
                q.optString("tag","").toLowerCase(Locale.ROOT).contains("playlist") ||
                q.optString("subFeature","").toLowerCase(Locale.ROOT).contains("playlist"));
            // A local chart is a named playlist. Never play a similarly named track.
            if(group.isEmpty() && (semantic==0x4000080 || semantic==0x4000040) && !namedList){
              for(String field:new String[]{"searchQuery","subTypeName","typeName","titleName","albumName"}){
                playlist=q.optString(field,"").trim();if(!playlist.isEmpty())break;
              }
              if(playlist.isEmpty()){finishSearch(id,"请说出歌单或榜单名称");return;}
              if(semantic==0x4000080 && !playlist.contains("榜"))playlist+="榜";
              namedList=true;
            }
            if(namedList){
              if(playlist.isEmpty())playlist=term.isEmpty()?title:term;
              if(playlist.isEmpty() || playlist.length()>160){finishSearch(id,"请说出歌单名称");return;}
              term=playlist;
            }else if(!group.isEmpty())term=group;
            if(term.isEmpty())term=q.optString("tag","").trim();
            if (term.isEmpty())
              term = !title.isEmpty() ? title : !artist.isEmpty() ? artist : album;
            if (term.isEmpty() || term.length() > 160) {
              finishSearch(id, "请说出歌名或歌手");
              return;
            }
            Bundle argsBundle = new Bundle();
            argsBundle.putLong(REQUEST, id);
            argsBundle.putString("fn.group",group);
            if(namedList){
              argsBundle.putString("fn.playlist",playlist);
              argsBundle.putBoolean("browseOnly",q.optBoolean("listFeedBack",semantic==0x4200000));
            }
            argsBundle.putBoolean("fn.list",group.isEmpty() && q.optBoolean("listFeedBack",true) &&
                (semantic==0x4200000 || semantic==0x4400000 || (title.isEmpty() && (!artist.isEmpty() || !album.isEmpty())) || q.has("listFeedBack")));
            argsBundle.putString("android.intent.extra.title", title);
            argsBundle.putString("android.intent.extra.artist", artist);
            argsBundle.putString("android.intent.extra.album", album);
            String query = term;
            main.post(
                () -> {
                  if (!current() || pendingVoice != id) return;
                  if (search != null) search.request(query, argsBundle);
                  else controls.playFromSearch(query, argsBundle);
                });
            worker.postDelayed(() -> finishSearch(id, "暂未确认播放，请查看飞牛音乐"), SEARCH_TIMEOUT);
            return;
          }
      } catch (Exception ignored) {
        EventLog.log("VR", "未识别的语音参数");
      }
    }
  }
}
