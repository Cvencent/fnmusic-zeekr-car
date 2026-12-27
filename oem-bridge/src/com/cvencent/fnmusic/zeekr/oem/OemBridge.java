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
  private MediaControllerCompat controller;
  private MediaControllerCompat.Callback callback;
  private RequestMatch pending;
  private long revision;
  private Uri cover;
  private String raw = "";
  String liveLine = "", previousLine = "";
  private long lastPosition = -1;
  private String artworkKey = "";
  static String liveArtist(String title, String display, String artist, String subtitle) {
    String prefix = title + " - ";
    if (title.isEmpty() || !display.startsWith(prefix) || subtitle.isEmpty() || !subtitle.equals(artist)) return "";
    String name = display.substring(prefix.length()).trim();
    return name.equals(subtitle) || subtitle.equals(title) ? "" : name;
  }
  void resetLive(){liveLine=previousLine="";lastPosition=-1;}
  void updateLine(String value){
    if(value.isEmpty()){resetLive();return;}
    if(!liveLine.equals(value)){
      long now=position();previousLine=lastPosition>=0 && now>=lastPosition && now-lastPosition<18000?liveLine:"";
      liveLine=value;lastPosition=now;
    }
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

  private OemBridge(Context context) { ctx = context.getApplicationContext(); }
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
      public void onActivityStarted(Activity a) {}
      public void onActivityResumed(Activity a) {}
      public void onActivityPaused(Activity a) {}
      public void onActivityStopped(Activity a) {}
      public void onActivitySaveInstanceState(Activity a, Bundle b) {}
    });
  }
  public static void onAudioService(Object service) {
    try {
      MediaSessionCompat session = (MediaSessionCompat) service.getClass().getField("y").get(service);
      if (live != null && session != null) live.bind(service, session);
    } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
      EventLog.log("MEDIA", "无法连接播放服务 " + e.getClass().getSimpleName());
    }
  }
  public static void release(Object service) {
    if (live != null && service == live.owner) live.detach();
  }
  void detach() {
    owner = null;
    if (controller != null && callback != null) controller.unregisterCallback(callback);
    if (link != null) link.close();
    controller = null; controls = null; link = null; state = null; pending = null;
    queue = Collections.emptyList(); status = "播放服务已停止";
    metadata(null);
  }
  void bind(Object service, MediaSessionCompat session) {
    if (controller != null) detach();
    owner = service;
    controller = session.getController();
    controls = controller.getTransportControls();
    Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
    PendingIntent open = PendingIntent.getActivity(ctx, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    link = new CarMediaLink(ctx, controls, open, text -> { status = text; refresh(); });
    link.search = this::search;
    callback = new MediaControllerCompat.Callback() {
      public void onMetadataChanged(MediaMetadataCompat m) { if (owner == service) metadata(m); }
      public void onPlaybackStateChanged(PlaybackStateCompat s) { if (owner == service) { state = s; publish(); } }
      public void onQueueChanged(List<QueueItem> items) { if (owner == service) updateQueue(items); }
      public void onRepeatModeChanged(int mode) { if (owner == service) { repeat = mode; refresh(); } }
      public void onShuffleModeChanged(int mode) { if (owner == service) { shuffle = mode; refresh(); } }
      public void onSessionDestroyed() { release(service); }
    };
    controller.registerCallback(callback, main);
    state = controller.getPlaybackState();
    repeat = controller.getRepeatMode(); shuffle = controller.getShuffleMode();
    updateQueue(controller.getQueue());
    metadata(controller.getMetadata());
    link.start();
    EventLog.log("MEDIA", "已连接飞牛播放器");
  }
  void updateQueue(List<QueueItem> items) {
    queue = items == null ? Collections.emptyList() : new ArrayList<>(items);
    refresh();
  }
  boolean playing() { return state != null && state.getState() == STATE_PLAYING; }
  boolean can(long action) { return state != null && (state.getActions() & action) != 0; }
  long position() {
    if (state == null) return 0;
    long t = state.getPosition(), stamp = state.getLastPositionUpdateTime();
    if (playing() && stamp > 0) t += (long) ((SystemClock.elapsedRealtime() - stamp) * state.getPlaybackSpeed());
    return Math.max(0, length > 0 ? Math.min(t, length) : t);
  }
  void refresh() { if (screen != null) screen.render(); }
  void publish() {
    if (link != null) {
      link.update(new CarMediaLink.Info(id, title, artist, album, length, position(), playing(), cover, raw));
      if (pending != null && playing() && pending.accepts(title, artist, album)) {
        link.finishSearch(pending.ticket, "正在播放" + title);
        pending = null;
      }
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
    album = field(m, METADATA_KEY_ALBUM);
    length = m == null ? 0 : Math.max(0, m.getLong(METADATA_KEY_DURATION));
    String next = field(m, METADATA_KEY_MEDIA_ID);
    if (next.isEmpty() || next.contains("://") || next.length() > 180) next = title.isEmpty() ? "" : UUID.nameUUIDFromBytes((title + "\n" + artist + "\n" + album).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    boolean changed=!id.equals(next) || !title.equals(oldTitle) || m==null;
    if (changed) { setLyrics(""); resetLive(); clearCover(); ++revision; }
    id = next;
    updateLine(realArtist.isEmpty()?"":sub);
    String key=field(m,"artworkCacheKey");
    if(key.isEmpty())key=field(m,METADATA_KEY_DISPLAY_ICON_URI);
    boolean reuse=!changed && oldArt!=null && !oldArt.isRecycled() && !key.isEmpty() && key.equals(artworkKey);
    artworkKey=key;
    art = reuse?oldArt:null;
    if (m != null) {
      if(!reuse)for (String bitmapKey : new String[]{METADATA_KEY_ALBUM_ART, METADATA_KEY_ART, METADATA_KEY_DISPLAY_ICON}) {
        art = m.getBitmap(bitmapKey);
        if (art != null && !art.isRecycled()) break;
        art = null;
      }
      for (String name : m.keySet()) {
        if (!LYRIC_FIELD.matcher(name).matches()) continue;
        Object value = m.getBundle().get(name);
        if (value instanceof String && !((String)value).isEmpty() && (value.equals(raw) || setLyrics((String)value))) break;
      }
    }
    if(!changed && oldArt==art && oldLength==length && oldArtist.equals(artist) && oldAlbum.equals(album) && oldLines==lines){
      if(screen!=null && !oldLine.equals(liveLine))screen.updateCaption();
      return;
    }
    publish();
    Bitmap bitmap = art;
    if (bitmap != null && (changed || bitmap!=oldArt)) {
      long token=++revision;
      io.execute(() -> writeCover(bitmap, token));
    }
  }
  static final java.util.regex.Pattern LYRIC_FIELD=java.util.regex.Pattern.compile("(?i)(.*[._])?(lrc|lyrics?|lyriccontent|syncedlyrics|fulllyrics|ohosavsessionlyric)");
  boolean setLyrics(String data) {
    if (data.length() > 65536 || data.chars().filter(c -> c == '[').limit(4097).count() > 4096) return false;
    List<LrcParser.Line> parsed = LrcParser.parse(data);
    if (!data.isEmpty() && parsed.isEmpty()) return false;
    lines = parsed; raw = data; return true;
  }
  void clearCover() {
    if (cover != null) {
      try { ctx.revokeUriPermission(cover, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (RuntimeException ignored) {}
      cover = null;
    }
  }
  void writeCover(Bitmap bitmap, long token) {
    try {
      File dir = new File(ctx.getCacheDir(), "oem-artwork");
      if (!dir.isDirectory() && !dir.mkdirs()) return;
      File file = new File(dir, "art-" + (token % 5) + ".jpg");
      try (FileOutputStream stream = new FileOutputStream(file)) {
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream)) return;
      }
      Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".oem.artwork", file);
      main.post(() -> {
        if (revision != token || owner == null) return;
        clearCover();
        try {
          android.content.pm.ApplicationInfo target = ctx.getPackageManager().getApplicationInfo(CarMediaLink.CENTER, 0);
          if ((target.flags & (android.content.pm.ApplicationInfo.FLAG_SYSTEM | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) return;
          ctx.grantUriPermission(CarMediaLink.CENTER, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
          cover = uri; publish();
        } catch (Exception e) { EventLog.log("ART", "本机显示封面"); }
      });
    } catch (Exception | LinkageError e) { EventLog.log("ART", "未能分享封面"); }
  }
  void toast(String msg) { Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show(); }
  void select(QueueItem row) {
    if (controls == null) return;
    if (can(ACTION_SKIP_TO_QUEUE_ITEM)) {
      controls.skipToQueueItem(row.getQueueId());
      if (!playing()) controls.play();
    } else if (can(ACTION_PLAY_FROM_MEDIA_ID) && row.getDescription().getMediaId() != null) {
      controls.playFromMediaId(row.getDescription().getMediaId(), null);
    } else toast("请在飞牛曲库中选择歌曲");
  }
  void search(String words, Bundle fields) {
    if (words == null || words.trim().isEmpty() || words.length() > 160) return;
    if (controls == null) { toast("请先在飞牛音乐中选一首歌"); return; }
    String cmd = words.replaceFirst("^(帮我|请)", "").trim();
    pending = null;
    if (cmd.matches("暂停(播放)?")) { controls.pause(); return; }
    if (cmd.matches("继续(播放)?|播放")) { controls.play(); return; }
    if (cmd.matches("下一首(歌)?")) { controls.skipToNext(); return; }
    if (cmd.matches("上一首(歌)?")) { controls.skipToPrevious(); return; }
    RequestMatch req = new RequestMatch(words, fields);
    QueueItem hit = req.best(queue);
    pending = req;
    main.postDelayed(() -> {
      if (pending != req) return;
      pending = null;
      if (req.ticket == 0) toast("暂未确认播放，请在飞牛曲库中搜索");
    }, 15000);
    if (hit != null && (can(ACTION_SKIP_TO_QUEUE_ITEM) || can(ACTION_PLAY_FROM_MEDIA_ID))) select(hit);
    else controls.playFromSearch(words, fields);
  }
}
