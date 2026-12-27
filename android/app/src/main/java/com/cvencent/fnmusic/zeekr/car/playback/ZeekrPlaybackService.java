package com.cvencent.fnmusic.zeekr.car.playback;

import static android.support.v4.media.session.PlaybackStateCompat.*;

import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.support.v4.media.*;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.media.MediaBrowserServiceCompat;
import androidx.media.session.MediaButtonReceiver;
import com.cvencent.fnmusic.zeekr.car.R;
import com.cvencent.fnmusic.zeekr.car.config.ConnectionConfig;
import com.cvencent.fnmusic.zeekr.car.fnos.*;
import com.cvencent.fnmusic.zeekr.car.media.*;
import com.cvencent.fnmusic.zeekr.car.ui.EventLog;
import com.cvencent.fnmusic.zeekr.car.ui.MainActivity;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import okhttp3.Request;

/**
 * Queue, session and player state are owned by the main looper. Workers return immutable results.
 */
public final class ZeekrPlaybackService extends MediaBrowserServiceCompat {
  public static final String RESET = "com.cvencent.fnmusic.zeekr.car.RESET";
  private static final String CHANNEL = "fnmusic_zeekr_playback", ROOT = "root";
  private static final int NOTIFICATION = 102, PAGE = 80;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newFixedThreadPool(3);
  private final ExecutorService artworkWorker = Executors.newSingleThreadExecutor();
  private final AudioAttributes attrs =
      new AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_MEDIA)
          .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
          .build();
  private final LinkedHashMap<String, List<Track>> catalogs = new LinkedHashMap<>();
  private MediaSessionCompat session;
  private PendingIntent launch;
  private ConnectionConfig config;
  private FnApi api;
  private ArtworkCache artwork;
  private AudioManager audio;
  private AudioFocusRequest focus;
  private CarMediaLink car;
  private MediaPlayer player;
  private Bitmap cover;
  private Uri uri;
  private List<Track> queue = Collections.emptyList();
  private List<LrcParser.Line> lines = Collections.emptyList();
  private int at = -1,
      state = STATE_NONE,
      repeat = REPEAT_MODE_ALL,
      loadNumber,
      requestNumber,
      account,
      pageNumber;
  private boolean ready, destroyed, restore, wantPlay, test, started;
  private long duration, playingTicket;
  private String lrc = "", line = "", carState = "检查音源服务", lastError = "";

  private Track track() {
    return at >= 0 && at < queue.size() ? queue.get(at) : null;
  }

  private final BroadcastReceiver noisy =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
          pause(false);
        }
      };

  @Override
  public void onCreate() {
    super.onCreate();
    config = new ConnectionConfig(this);
    api = new FnApi(config);
    artwork = new ArtworkCache(this, api);
    audio = (AudioManager) getSystemService(AUDIO_SERVICE);
    focus =
        new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(this::focusChanged, main)
            .build();
    launch =
        PendingIntent.getActivity(
            this,
            0,
            new Intent(this, MainActivity.class),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    getSystemService(NotificationManager.class)
        .createNotificationChannel(
            new NotificationChannel(CHANNEL, "飞牛音乐", NotificationManager.IMPORTANCE_LOW));
    session = new MediaSessionCompat(this, "FnMusicZeekr");
    session.setSessionActivity(launch);
    session.setCallback(new Controls(), main);
    session.setFlags(
        MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS
            | MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);
    setSessionToken(session.getSessionToken());
    session.setActive(true);
    ContextCompat.registerReceiver(
        this,
        noisy,
        new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
        ContextCompat.RECEIVER_NOT_EXPORTED);
    car =
        new CarMediaLink(
            this,
            session.getController().getTransportControls(),
            launch,
            text -> {
              carState = text;
              extras();
            });
    extras();
    state(STATE_NONE);
    car.start();
    EventLog.log("APP", "播放服务已连接");
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    if (intent != null && Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction()))
      MediaButtonReceiver.handleIntent(session, intent);
    if (!started && track() == null) {
      stopSelfResult(startId);
    }
    return START_NOT_STICKY;
  }

  @Override
  public void onDestroy() {
    destroyed = true;
    loadNumber++;
    requestNumber++;
    account++;
    main.removeCallbacksAndMessages(null);
    io.shutdownNow();
    artworkWorker.shutdownNow();
    unregisterReceiver(noisy);
    releasePlayer();
    audio.abandonAudioFocusRequest(focus);
    car.close();
    session.setActive(false);
    session.release();
    if (uri != null) revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
    super.onDestroy();
  }

  private void releasePlayer() {
    ready = false;
    if (player != null) {
      player.release();
      player = null;
    }
  }

  @Override
  public BrowserRoot onGetRoot(@NonNull String caller, int uid, Bundle hints) {
    boolean own = uid == android.os.Process.myUid();
    boolean allowed =
        own
            || uid == android.os.Process.SYSTEM_UID
            || getPackageManager().checkSignatures(uid, android.os.Process.SYSTEM_UID)
                == android.content.pm.PackageManager.SIGNATURE_MATCH;
    if (!allowed && CarMediaLink.CENTER.equals(caller)) {
      try {
        android.content.pm.ApplicationInfo info = getPackageManager().getApplicationInfo(caller, 0);
        allowed =
            info.uid == uid && (info.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0;
      } catch (Exception ignored) {
      }
    }
    EventLog.log(own ? "APP" : "BROWSER", caller + (allowed ? " 已连接" : " 未授权"));
    return allowed ? new BrowserRoot(ROOT, null) : null;
  }

  private MediaBrowserCompat.MediaItem item(
      String id, String title, String subtitle, boolean folder) {
    MediaDescriptionCompat info =
        new MediaDescriptionCompat.Builder()
            .setMediaId(id)
            .setTitle(title)
            .setSubtitle(subtitle)
            .build();
    return new MediaBrowserCompat.MediaItem(
        info,
        folder
            ? MediaBrowserCompat.MediaItem.FLAG_BROWSABLE
            : MediaBrowserCompat.MediaItem.FLAG_PLAYABLE);
  }

  @Override
  public void onLoadChildren(
      @NonNull String parent, @NonNull Result<List<MediaBrowserCompat.MediaItem>> result) {
    if (ROOT.equals(parent)) {
      List<MediaBrowserCompat.MediaItem> dirs = new ArrayList<>();
      if (config.isConfigured()) {
        dirs.add(item("all", "曲库", "", true));
        dirs.add(item("favorites", "收藏", "", true));
        dirs.add(item("recent", "最近播放", "", true));
        dirs.add(item("playlists", "歌单", "", true));
      }
      dirs.add(item("test", "离线试音", "", true));
      result.sendResult(dirs);
      return;
    }
    result.detach();
    fetch(parent, result);
  }

  @Override
  public void onSearch(
      @NonNull String query,
      Bundle extra,
      @NonNull Result<List<MediaBrowserCompat.MediaItem>> result) {
    result.detach();
    fetch("search:" + query.trim(), result);
  }

  private void fetch(String parent, Result<List<MediaBrowserCompat.MediaItem>> result) {
    final int epoch = account;
    io.execute(
        () -> {
          try {
            String name = parent;
            int number = 1;
            if (parent.startsWith("page:")) {
              String[] p = parent.split(":", 3);
              number = Integer.parseInt(p[1]);
              name = p[2];
            }
            if (number < 1 || number > 10000 || name.length() > 1024)
              throw new IllegalArgumentException("无效的曲库页");
            String id = name;
            int page = number;
            List<Track> loaded =
                id.equals("test") ? SoundCheck.tracks() : api.browse(id, page, PAGE);
            main.post(
                () -> {
                  if (destroyed || epoch != account) {
                    result.sendResult(Collections.emptyList());
                    return;
                  }
                  List<MediaBrowserCompat.MediaItem> rows = new ArrayList<>();
                  String key = remember(loaded, id.equals("test"));
                  for (int i = 0; i < loaded.size(); i++) {
                    Track song = loaded.get(i);
                    boolean folder = "playlists".equals(id);
                    rows.add(
                        item(
                            folder ? "playlist:" + song.guid : key + ":" + i,
                            song.title,
                            folder ? "打开歌单" : song.artist,
                            folder));
                  }
                  if (loaded.size() == PAGE)
                    rows.add(item("page:" + (page + 1) + ":" + id, "下一页", "", true));
                  if (page > 1) rows.add(item("page:" + (page - 1) + ":" + id, "上一页", "", true));
                  result.sendResult(rows);
                  EventLog.log("LIST", "已加载 " + loaded.size() + " 项");
                });
          } catch (Exception e) {
            main.post(
                () -> {
                  if (!destroyed && epoch == account) {
                    lastError = FnApi.reason(e);
                    EventLog.log("LIST", lastError);
                    extras();
                  }
                  result.sendResult(null);
                });
          }
        });
  }

  private String remember(List<Track> tracks, boolean offline) {
    String key = (offline ? "local" : "nas") + (++pageNumber);
    catalogs.put(key, tracks);
    while (catalogs.size() > 24) catalogs.remove(catalogs.keySet().iterator().next());
    return key;
  }

  private void select(List<Track> list, int index, boolean offline) {
    if (list == null || index < 0 || index >= list.size()) {
      error("列表已过期，请重新打开分类");
      return;
    }
    requestNumber++;
    test = offline;
    queue = list;
    at = index;
    List<MediaSessionCompat.QueueItem> published = new ArrayList<>();
    for (int i = 0; i < list.size(); i++) {
      Track t = list.get(i);
      MediaDescriptionCompat d =
          new MediaDescriptionCompat.Builder()
              .setMediaId(t.guid)
              .setTitle(t.title)
              .setSubtitle(t.artist)
              .build();
      published.add(new MediaSessionCompat.QueueItem(d, i));
    }
    session.setQueue(published);
    startTrack();
  }

  private final class Controls extends MediaSessionCompat.Callback {
    @Override
    public void onPlay() {
      if (track() == null) playQuery("all");
      else if (state == STATE_ERROR || state == STATE_STOPPED || player == null) startTrack();
      else {
        wantPlay = true;
        if (ready) begin();
      }
    }

    @Override
    public void onPause() {
      pause(false);
    }

    @Override
    public void onStop() {
      stopPlayback(false);
    }

    @Override
    public void onSkipToNext() {
      skip(1);
    }

    @Override
    public void onSkipToPrevious() {
      skip(-1);
    }

    @Override
    public void onSkipToQueueItem(long id) {
      if (id >= 0 && id < queue.size()) {
        at = (int) id;
        startTrack();
      }
    }

    @Override
    public void onSetRepeatMode(int mode) {
      if (mode >= 0 && mode <= 2) {
        repeat = mode;
        session.setRepeatMode(mode);
      }
    }

    @Override
    public void onSeekTo(long value) {
      if (ready && player != null) {
        player.seekTo(Math.max(0, Math.min(duration, value)), MediaPlayer.SEEK_CLOSEST);
        EventLog.log("CTRL", "调整进度");
      }
    }

    @Override
    public void onPlayFromMediaId(String id, Bundle extras) {
      if (id == null) return;
      try {
        int pos = id.lastIndexOf(':');
        String key = id.substring(0, pos);
        select(catalogs.get(key), Integer.parseInt(id.substring(pos + 1)), key.startsWith("local"));
      } catch (RuntimeException e) {
        error("歌曲编号无效，请刷新后选择");
      }
    }

    @Override
    public void onPlayFromSearch(String query, Bundle b) {
      if (query != null && query.length() > 160) return;
      VoiceQuery voice = new VoiceQuery(query, b);
      String q = voice.keyword();
      EventLog.log("SEARCH", voice.ticket == 0 ? "收到安卓点播请求" : "收到车机点播请求");
      if (q.isEmpty()) {
        onPlay();
        return;
      }
      if (!voice.structured()) {
        if (q.equals("下一首")) {
          skip(1);
          return;
        }
        if (q.equals("上一首")) {
          skip(-1);
          return;
        }
        if (q.equals("暂停")) {
          pause(false);
          return;
        }
        if (q.matches("(?:我|我的)?(?:收藏|喜欢的歌)")) {
          playQuery("favorites", voice);
          return;
        }
        if (q.matches("最近播放|播放历史")) {
          playQuery("recent", voice);
          return;
        }
      }
      playQuery("search:" + q, voice);
    }

    @Override
    public void onCustomAction(@NonNull String action, Bundle b) {
      switch (action) {
        case RESET:
          stopPlayback(true);
          break;
        case "CONTROL_NEXT":
          onSkipToNext();
          break;
        case "CONTROL_PREVIOUS":
          onSkipToPrevious();
          break;
        case "CONTROL_PLAY":
          onPlay();
          break;
        case "CONTROL_PAUSE":
          onPause();
          break;
        case "MUSIC_REPLAY":
          onSeekTo(0);
          onPlay();
          break;
        case "MUSIC_SET_PROGRESS":
          if (b != null) onSeekTo(b.getLong("progress", 0));
          break;
        case "MUSIC_PLAY_COLLECT":
          playQuery("favorites");
          break;
        case "MUSIC_PLAY_HISTORY":
          playQuery("recent");
          break;
        case "MUSIC_SEARCH":
        case "MUSIC_PLAY_SEARCH":
        case "MUSIC_PLAY":
        case "MUSIC_SEARCH_ARTIST":
        case "MUSIC_SEARCH_SONG":
          onPlayFromSearch("", b);
          break;
        default:
          EventLog.log("CTRL", "未支持的动作");
      }
    }

    @Override
    public boolean onMediaButtonEvent(Intent i) {
      EventLog.log("KEY", "媒体按键事件");
      return super.onMediaButtonEvent(i);
    }
  }

  private void playQuery(String id) {
    playQuery(id, null);
  }

  private void playQuery(String id, VoiceQuery voice) {
    final int request = ++requestNumber;
    final long ticket = voice == null ? 0 : voice.ticket;
    io.execute(
        () -> {
          try {
            List<Track> candidates;
            if (voice != null && id.startsWith("search:")) {
              // A local match always wins, even if an extension injects online results.
              candidates = voice.matches(api.browse("all", 1, PAGE));
              if (candidates.isEmpty()) candidates = voice.matches(api.browse(id, 1, PAGE));
            } else candidates = api.browse(id, 1, PAGE);
            List<Track> found = candidates;
            main.post(
                () -> {
                  if (destroyed || request != requestNumber) return;
                  if (found.isEmpty()) {
                    notice("没有找到匹配的歌曲");
                    car.finishSearch(ticket, "没有找到匹配的歌曲");
                    return;
                  }
                  EventLog.log("SEARCH", "已匹配 " + found.size() + " 首，等待解码");
                  select(found, 0, false);
                  playingTicket = ticket;
                  if (state == STATE_ERROR) finishPending("暂时无法播放");
                });
          } catch (Exception e) {
            main.post(
                () -> {
                  if (!destroyed && request == requestNumber) {
                    notice(FnApi.reason(e));
                    car.finishSearch(ticket, "飞牛音乐查询失败");
                  }
                });
          }
        });
  }

  private void finishPending(String msg) {
    if (playingTicket != 0) {
      car.finishSearch(playingTicket, msg);
      playingTicket = 0;
    }
  }

  private void skip(int inc) {
    if (queue.isEmpty()) return;
    at = Math.floorMod(at + inc, queue.size());
    EventLog.log("CTRL", inc > 0 ? "下一首" : "上一首");
    startTrack();
  }

  private void startTrack() {
    Track song = track();
    if (song == null || destroyed) return;
    finishPending("点播已切换");
    requestNumber++;
    int load = ++loadNumber;
    boolean offline = test;
    main.removeCallbacks(progress);
    main.removeCallbacks(timeout);
    releasePlayer();
    if (uri != null) revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
    uri = null;
    cover = null;
    line = "";
    lrc = "";
    lastError = "";
    duration = song.durationMs;
    lines = Collections.emptyList();
    restore = false;
    wantPlay = true;
    extras();
    metadata();
    state(STATE_BUFFERING);
    try {
      if (!started) {
        ContextCompat.startForegroundService(this, new Intent(this, ZeekrPlaybackService.class));
        started = true;
      }
      notifyPlayer();
    } catch (RuntimeException e) {
      error("系统未允许后台播放，请打开应用后重试");
      return;
    }
    main.postDelayed(timeout, 25000);
    io.execute(
        () -> {
          try {
            File local = offline ? SoundCheck.file(this, song) : null;
            Request stream = offline ? null : api.authenticated("/track/stream", "guid", song.guid);
            main.post(
                () -> {
                  if (valid(load)) prepare(local, stream);
                });
          } catch (Exception e) {
            main.post(
                () -> {
                  if (valid(load)) error(FnApi.reason(e));
                });
          }
        });
    io.execute(
        () -> {
          try {
            String text = offline ? SoundCheck.CAPTIONS : api.lyricText(song.guid);
            List<LrcParser.Line> parsed = LrcParser.parse(text);
            main.post(
                () -> {
                  if (valid(load)) {
                    lrc = text;
                    lines = parsed;
                    line = parsed.isEmpty() ? "暂无同步歌词" : LrcParser.currentText(lines, pos());
                    EventLog.log("LRC", parsed.isEmpty() ? "没有时间轴" : "已读取 " + parsed.size() + " 行同步歌词");
                    extras();
                    publish();
                  }
                });
          } catch (Exception ignored) {
            main.post(
                () -> {
                  if (valid(load)) {
                    EventLog.log("LRC", "未能读取歌词，请检查曲目和连接");
                    line = "暂无同步歌词";
                    extras();
                  }
                });
          }
        });
    artworkWorker.execute(
        () -> {
          try {
            Uri local = artwork.getArtworkUri(song);
            Bitmap bmp = artwork.decode(local);
            main.post(
                () -> {
                  if (!valid(load)) return;
                  uri = local;
                  cover = bmp;
                  if (uri != null)
                    try {
                      grantUriPermission(
                          CarMediaLink.CENTER, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (RuntimeException ignored) {
                    }
                  metadata();
                  publish();
                  if (started) notifyPlayer();
                });
          } catch (Exception ignored) {
            EventLog.log("ART", "封面不可用，继续播放");
          }
        });
  }

  private boolean valid(int load) {
    return !destroyed && load == loadNumber;
  }

  private void prepare(File local, Request stream) {
    MediaPlayer p = new MediaPlayer();
    player = p;
    try {
      p.setAudioAttributes(attrs);
      p.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
      p.setOnPreparedListener(
          mp -> {
            if (mp != player) return;
            main.removeCallbacks(timeout);
            ready = true;
            if (mp.getDuration() > 0) duration = mp.getDuration();
            metadata();
            if (wantPlay) begin();
            else state(STATE_PAUSED);
          });
      p.setOnSeekCompleteListener(
          mp -> {
            if (mp == player && ready) {
              state(state);
              updateLine();
            }
          });
      p.setOnErrorListener(
          (mp, what, extra) -> {
            if (mp == player) error("无法播放，检查网络、登录和音频格式（" + what + " / " + extra + "）");
            return true;
          });
      p.setOnCompletionListener(
          mp -> {
            if (mp != player || !ready) return;
            if (test || (at == queue.size() - 1 && repeat == REPEAT_MODE_NONE)) {
              stopPlayback(false);
              return;
            }
            if (repeat == REPEAT_MODE_ONE) startTrack();
            else skip(1);
          });
      if (local != null) p.setDataSource(local.getAbsolutePath());
      else {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cookie", stream.header("Cookie"));
        headers.put("android-allow-cross-domain-redirect", "0");
        p.setDataSource(this, Uri.parse(stream.url().toString()), headers);
      }
      p.prepareAsync();
    } catch (Exception e) {
      error("音频初始化失败 · " + e.getClass().getSimpleName());
    }
  }

  private void begin() {
    if (player == null || !ready) return;
    try {
      if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
        pause(false);
        notice("当前未取得音频焦点，请稍后再播放");
        return;
      }
      restore = false;
      wantPlay = true;
      player.setVolume(1, 1);
      player.start();
      state(STATE_PLAYING);
      notifyPlayer();
      if (player.isPlaying()) finishPending("正在播放" + track().title);
      main.removeCallbacks(progress);
      main.post(progress);
      EventLog.log("PLAY", test ? "离线试音已启动" : "已开始解码飞牛音频");
    } catch (RuntimeException e) {
      error("系统播放器启动失败 · " + e.getClass().getSimpleName());
    }
  }

  private void focusChanged(int change) {
    if (destroyed) return;
    if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
      if (ready) player.setVolume(.2f, .2f);
    } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
      if (wantPlay) pause(true);
    } else if (change == AudioManager.AUDIOFOCUS_LOSS) pause(false);
    else if (change == AudioManager.AUDIOFOCUS_GAIN) {
      if (ready) player.setVolume(1, 1);
      if (restore) {
        wantPlay = true;
        if (ready) begin();
      }
    }
  }

  private void pause(boolean transientLoss) {
    requestNumber++;
    restore = transientLoss;
    wantPlay = false;
    if (track() == null || state == STATE_STOPPED || state == STATE_ERROR) return;
    if (ready && player.isPlaying()) player.pause();
    main.removeCallbacks(progress);
    if (!transientLoss) audio.abandonAudioFocusRequest(focus);
    state(STATE_PAUSED);
    if (started) notifyPlayer();
  }

  private void stopPlayback(boolean clear) {
    finishPending("点播已停止");
    loadNumber++;
    requestNumber++;
    main.removeCallbacks(progress);
    main.removeCallbacks(timeout);
    releasePlayer();
    restore = false;
    wantPlay = false;
    audio.abandonAudioFocusRequest(focus);
    if (clear) {
      account++;
      catalogs.clear();
      queue = Collections.emptyList();
      at = -1;
      duration = 0;
      line = "";
      lrc = "";
      lines = Collections.emptyList();
      lastError = "";
      if (uri != null) revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
      uri = null;
      cover = null;
      session.setMetadata(null);
      session.setQueue(Collections.emptyList());
      extras();
      notifyChildrenChanged(ROOT);
    }
    state(STATE_STOPPED);
    endForeground();
  }

  private void endForeground() {
    if (started) {
      started = false;
      stopForeground(STOP_FOREGROUND_REMOVE);
      stopSelf();
    }
  }

  private void notice(String message) {
    lastError = message;
    EventLog.log("INFO", message);
    extras();
  }

  private void error(String message) {
    loadNumber++;
    main.removeCallbacks(progress);
    main.removeCallbacks(timeout);
    releasePlayer();
    restore = false;
    wantPlay = false;
    audio.abandonAudioFocusRequest(focus);
    finishPending("播放失败，请检查飞牛连接");
    notice(message);
    state(STATE_ERROR);
    endForeground();
  }

  private long pos() {
    if (!ready || player == null) return 0;
    try {
      return Math.max(0, player.getCurrentPosition());
    } catch (IllegalStateException ignored) {
      return 0;
    }
  }

  private final Runnable timeout = () -> error("缓冲超时，请检查车机网络和 NAS 地址");
  private final Runnable progress =
      new Runnable() {
        @Override
        public void run() {
          if (destroyed || state != STATE_PLAYING || !ready) return;
          session.setPlaybackState(snapshot());
          updateLine();
          main.postDelayed(this, 650);
        }
      };

  private void updateLine() {
    if (lines.isEmpty()) return;
    String text = LrcParser.currentText(lines, pos());
    if (!line.equals(text)) {
      line = text;
      extras();
    }
  }

  private void extras() {
    Bundle b = new Bundle();
    b.putString("line", line);
    b.putString("oem", carState);
    b.putString("notice", lastError);
    session.setExtras(b);
  }

  private void state(int value) {
    state = value;
    session.setPlaybackState(snapshot());
    publish();
  }

  private PlaybackStateCompat snapshot() {
    PlaybackStateCompat.Builder b =
        new PlaybackStateCompat.Builder()
            .setActions(
                ACTION_PLAY
                    | ACTION_PAUSE
                    | ACTION_PLAY_PAUSE
                    | ACTION_STOP
                    | ACTION_SEEK_TO
                    | ACTION_SKIP_TO_NEXT
                    | ACTION_SKIP_TO_PREVIOUS
                    | ACTION_SKIP_TO_QUEUE_ITEM
                    | ACTION_PLAY_FROM_MEDIA_ID
                    | ACTION_PLAY_FROM_SEARCH
                    | ACTION_SET_REPEAT_MODE)
            .setActiveQueueItemId(at)
            .setState(state, pos(), state == STATE_PLAYING ? 1 : 0, SystemClock.elapsedRealtime());
    if (state == STATE_ERROR) b.setErrorMessage(ERROR_CODE_APP_ERROR, lastError);
    return b.build();
  }

  private void publish() {
    Track t = track();
    if (car == null) return;
    car.update(
        new CarMediaLink.Info(
            t == null ? "" : t.guid,
            t == null ? "" : t.title,
            t == null ? "" : t.artist,
            t == null ? "" : t.album,
            duration,
            pos(),
            state == STATE_PLAYING,
            uri,
            lrc));
  }

  private void metadata() {
    Track t = track();
    if (t == null) return;
    MediaMetadataCompat.Builder b =
        new MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, t.guid)
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, t.title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, t.artist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, t.album)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration)
            .putLong(MediaMetadataCompat.METADATA_KEY_TRACK_NUMBER, at + 1)
            .putLong(MediaMetadataCompat.METADATA_KEY_NUM_TRACKS, queue.size());
    if (cover != null) b.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, cover);
    if (uri != null) b.putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI, uri.toString());
    session.setMetadata(b.build());
  }

  private PendingIntent key(long action) {
    return MediaButtonReceiver.buildMediaButtonPendingIntent(this, action);
  }

  private void notifyPlayer() {
    Track t = track();
    if (t == null) return;
    boolean running = state == STATE_PLAYING || state == STATE_BUFFERING;
    Notification n =
        new NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(t.title)
            .setContentText(t.artist)
            .setLargeIcon(cover)
            .setOnlyAlertOnce(true)
            .setOngoing(running)
            .setContentIntent(launch)
            .setDeleteIntent(key(ACTION_STOP))
            .addAction(android.R.drawable.ic_media_previous, "上一首", key(ACTION_SKIP_TO_PREVIOUS))
            .addAction(
                running ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                running ? "暂停" : "播放",
                key(running ? ACTION_PAUSE : ACTION_PLAY))
            .addAction(android.R.drawable.ic_media_next, "下一首", key(ACTION_SKIP_TO_NEXT))
            .setStyle(
                new androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(session.getSessionToken())
                    .setShowActionsInCompactView(0, 1, 2))
            .build();
    startForeground(NOTIFICATION, n);
  }
}
