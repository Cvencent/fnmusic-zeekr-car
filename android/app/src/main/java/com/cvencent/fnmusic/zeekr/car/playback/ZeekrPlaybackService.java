package com.cvencent.fnmusic.zeekr.car.playback;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.media.MediaBrowserServiceCompat;
import androidx.media.session.MediaButtonReceiver;

import com.cvencent.fnmusic.zeekr.car.R;
import com.cvencent.fnmusic.zeekr.car.config.ConnectionConfig;
import com.cvencent.fnmusic.zeekr.car.fnos.FnApi;
import com.cvencent.fnmusic.zeekr.car.fnos.LrcParser;
import com.cvencent.fnmusic.zeekr.car.fnos.Track;
import com.cvencent.fnmusic.zeekr.car.media.ArtworkCache;
import com.cvencent.fnmusic.zeekr.car.ui.EventLog;
import com.cvencent.fnmusic.zeekr.car.ui.MainActivity;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 极氪媒体中心原生桥接播放服务。
 * 对应 Apple Music 样本 res/xml/am_oem_media_support.xml 中 <service> 声明的播放服务。
 */
public class ZeekrPlaybackService extends MediaBrowserServiceCompat {

    public static final String MEDIA_ID_ROOT = "__ROOT__";
    public static final String MEDIA_ID_ALL = "all";
    public static final String MEDIA_ID_FAVORITES = "favorites";
    public static final String MEDIA_ID_RECENT = "recent";
    public static final String MEDIA_ID_PLAYLISTS = "playlists";
    public static final String PREFIX_TRACK = "track:";
    public static final String PREFIX_PLAYLIST = "playlist:";
    public static final String PREFIX_SEARCH = "search:";

    public static final String ACTION_STATE_CHANGED = "com.cvencent.fnmusic.zeekr.car.STATE_CHANGED";
    public static final String ACTION_LYRIC_CHANGED = "com.cvencent.fnmusic.zeekr.car.LYRIC_CHANGED";
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_ARTIST = "artist";
    public static final String EXTRA_ALBUM = "album";
    public static final String EXTRA_STATE = "state";
    public static final String EXTRA_POSITION = "position";
    public static final String EXTRA_DURATION = "duration";
    public static final String EXTRA_LYRIC = "lyric";

    private static final int NOTIFICATION_ID = 20261227;
    private static final String CHANNEL_ID = "fnmusic_zeekr_playback";
    private static final long PROGRESS_INTERVAL_MS = 500L;

    private ConnectionConfig config;
    private FnApi api;
    private ArtworkCache artworkCache;
    private MediaSessionCompat session;
    private MediaPlayer player;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private boolean resumeOnFocusGain = false;
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "fnmusic-io");
        t.setDaemon(true);
        return t;
    });
    private final Handler main = new Handler(Looper.getMainLooper());

    private final List<Track> queue = new ArrayList<>();
    private Track current;
    private List<LrcParser.Line> lyrics = new ArrayList<>();
    private String lastLyricText = "";
    private int repeatMode = PlaybackStateCompat.REPEAT_MODE_ALL;
    private boolean notificationPosted = false;

    private final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            if (player != null && player.isPlaying()) {
                updatePlaybackState(PlaybackStateCompat.STATE_PLAYING);
                String line = LrcParser.currentText(lyrics, player.getCurrentPosition());
                if (!line.equals(lastLyricText)) {
                    lastLyricText = line;
                    broadcastLyric(line);
                }
            }
            main.postDelayed(this, PROGRESS_INTERVAL_MS);
        }
    };

    private final BroadcastReceiver headsetReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_HEADSET_PLUG.equals(intent.getAction())
                    && intent.getIntExtra("state", 0) == 0) {
                EventLog.log("HEADSET", "耳机拔出，暂停播放");
                pause();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        config = new ConnectionConfig(this);
        api = new FnApi(config);
        artworkCache = new ArtworkCache(this, api);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        session = new MediaSessionCompat(this, "FnMusicZeekr");
        session.setFlags(MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new SessionCallback());
        session.setActive(true);
        setSessionToken(session.getSessionToken());

        initPlayer();
        createNotificationChannel();
        registerReceiver(headsetReceiver, new IntentFilter(Intent.ACTION_HEADSET_PLUG));
        main.postDelayed(progressTick, PROGRESS_INTERVAL_MS);
        EventLog.log("SVC", "onCreate 完成，MediaSession token 已发布");
    }

    private void initPlayer() {
        player = new MediaPlayer();
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
        player.setOnPreparedListener(mp -> {
            EventLog.log("PLAY", "缓冲完成，开始播放: " + (current == null ? "?" : current.title));
            mp.start();
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING);
            updateMetadata();
            postNotification();
        });
        player.setOnBufferingUpdateListener((mp, percent) -> {
            // 进度条由 buffering 状态反映
        });
        player.setOnCompletionListener(mp -> {
            EventLog.log("PLAY", "播放结束，切换下一首");
            next();
        });
        player.setOnErrorListener((mp, what, extra) -> {
            EventLog.log("PLAY", "播放错误 what=" + what + " extra=" + extra);
            updatePlaybackState(PlaybackStateCompat.STATE_ERROR);
            return true;
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        MediaButtonReceiver.handleIntent(session, intent);
        if (!notificationPosted) {
            postNotification();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(progressTick);
        try {
            unregisterReceiver(headsetReceiver);
        } catch (Exception ignored) {
        }
        try {
            if (player != null) {
                player.stop();
                player.release();
            }
        } catch (Exception ignored) {
        }
        if (session != null) {
            session.setActive(false);
            session.release();
        }
        EventLog.log("SVC", "onDestroy");
        super.onDestroy();
    }

    @Nullable
    @Override
    public BrowserRoot onGetRoot(@NonNull String clientPackageName, int clientUid, @Nullable Bundle rootHints) {
        String caller = callerPackages();
        EventLog.log("HANDSHAKE", "onGetRoot client=" + clientPackageName + " uid=" + clientUid
                + " binder=" + caller + " hints=" + rootHints);
        return new BrowserRoot(MEDIA_ID_ROOT, null);
    }

    @Override
    public void onLoadChildren(@NonNull String parentId, @NonNull Result<List<MediaBrowserCompat.MediaItem>> result) {
        result.detach();
        EventLog.log("BROWSE", "onLoadChildren parent=" + parentId + " binder=" + callerPackages());
        io.execute(() -> {
            try {
                result.sendResult(buildChildren(parentId));
            } catch (Exception e) {
                EventLog.log("BROWSE", "加载失败 " + parentId + ": " + e.getMessage());
                result.sendResult(Collections.emptyList());
            }
        });
    }

    private List<MediaBrowserCompat.MediaItem> buildChildren(String parentId) throws Exception {
        List<MediaBrowserCompat.MediaItem> items = new ArrayList<>();
        if (MEDIA_ID_ROOT.equals(parentId)) {
            items.add(dirItem(MEDIA_ID_ALL, "全部歌曲"));
            items.add(dirItem(MEDIA_ID_FAVORITES, "我的收藏"));
            items.add(dirItem(MEDIA_ID_RECENT, "最近播放"));
            items.add(dirItem(MEDIA_ID_PLAYLISTS, "歌单"));
            return items;
        }
        List<Track> tracks;
        if (MEDIA_ID_ALL.equals(parentId)) {
            tracks = api.listAllTracks(1, 300);
        } else if (MEDIA_ID_FAVORITES.equals(parentId)) {
            tracks = api.listFavorites(1, 300);
        } else if (MEDIA_ID_RECENT.equals(parentId)) {
            tracks = api.listRecent(1, 100);
        } else if (MEDIA_ID_PLAYLISTS.equals(parentId)) {
            for (JSONObject pl : api.listPlaylists(1, 100)) {
                String guid = pl.optString("guid", "");
                String name = pl.optString("name", "未命名歌单");
                if (guid.isEmpty()) continue;
                items.add(dirItem(PREFIX_PLAYLIST + guid, name));
            }
            return items;
        } else if (parentId.startsWith(PREFIX_PLAYLIST)) {
            // 在线歌单与本地歌单均可用搜索/收藏兜底；本地歌单按名称查询
            tracks = api.searchTracks(parentId.substring(PREFIX_PLAYLIST.length()), 1, 100);
        } else if (parentId.startsWith(PREFIX_SEARCH)) {
            tracks = api.searchTracks(parentId.substring(PREFIX_SEARCH.length()), 1, 100);
        } else {
            return items;
        }
        synchronized (queue) {
            queue.clear();
            queue.addAll(tracks);
        }
        for (Track t : tracks) {
            items.add(trackItem(t));
        }
        EventLog.log("BROWSE", "返回 " + items.size() + " 项 (" + parentId + ")");
        return items;
    }

    private MediaBrowserCompat.MediaItem dirItem(String id, String title) {
        MediaDescriptionCompat desc = new MediaDescriptionCompat.Builder()
                .setMediaId(id)
                .setTitle(title)
                .build();
        return new MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_BROWSABLE);
    }

    private MediaBrowserCompat.MediaItem trackItem(Track t) {
        Uri art = artworkCache.getArtworkUri(t);
        MediaDescriptionCompat desc = new MediaDescriptionCompat.Builder()
                .setMediaId(PREFIX_TRACK + t.guid)
                .setTitle(t.title)
                .setSubtitle(t.artist)
                .setDescription(t.album)
                .setIconUri(art)
                .build();
        return new MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE);
    }

    private final class SessionCallback extends MediaSessionCompat.Callback {
        @Override
        public void onPlay() {
            EventLog.log("CTRL", "onPlay binder=" + callerPackages());
            if (current == null) {
                playFromCategory(MEDIA_ID_ALL);
            } else {
                resume();
            }
        }

        @Override
        public void onPause() {
            EventLog.log("CTRL", "onPause binder=" + callerPackages());
            pause();
        }

        @Override
        public void onStop() {
            EventLog.log("CTRL", "onStop binder=" + callerPackages());
            pause();
            updatePlaybackState(PlaybackStateCompat.STATE_STOPPED);
        }

        @Override
        public void onSkipToNext() {
            EventLog.log("CTRL", "onSkipToNext binder=" + callerPackages());
            next();
        }

        @Override
        public void onSkipToPrevious() {
            EventLog.log("CTRL", "onSkipToPrevious binder=" + callerPackages());
            prev();
        }

        @Override
        public void onSeekTo(long pos) {
            EventLog.log("CTRL", "onSeekTo " + pos);
            seek(pos);
        }

        @Override
        public void onSetRepeatMode(int repeatMode) {
            ZeekrPlaybackService.this.repeatMode = repeatMode;
            session.setRepeatMode(repeatMode);
            EventLog.log("CTRL", "onSetRepeatMode " + repeatMode);
        }

        @Override
        public void onPlayFromMediaId(String mediaId, Bundle extras) {
            EventLog.log("VOICE/NAV", "onPlayFromMediaId=" + mediaId + " extras=" + extras
                    + " binder=" + callerPackages());
            if (mediaId == null) return;
            if (mediaId.startsWith(PREFIX_TRACK)) {
                String guid = mediaId.substring(PREFIX_TRACK.length());
                io.execute(() -> {
                    Track found = findInQueue(guid);
                    if (found == null) {
                        try {
                            List<Track> r = api.searchTracks(guid, 1, 10);
                            if (!r.isEmpty()) found = r.get(0);
                        } catch (Exception e) {
                            EventLog.log("PLAY", "按 guid 查找失败: " + e.getMessage());
                        }
                    }
                    if (found != null) playTrack(found);
                });
            } else {
                playFromCategory(mediaId);
            }
        }

        @Override
        public void onPlayFromSearch(String query, Bundle extras) {
            EventLog.log("EVA", "onPlayFromSearch query=" + query + " extras=" + extras
                    + " binder=" + callerPackages());
            String q = query == null ? "" : query.trim();
            String lower = q.toLowerCase(Locale.ROOT);
            if (lower.isEmpty() && extras != null) {
                q = extras.getString("android.intent.extra.user_query", "");
                lower = q.toLowerCase(Locale.ROOT);
            }
            if (lower.contains("下一首") || lower.contains("切歌") || lower.contains("next")) {
                next();
                return;
            }
            if (lower.contains("上一首") || lower.contains("previous")) {
                prev();
                return;
            }
            if (lower.contains("暂停") || lower.contains("pause")) {
                pause();
                return;
            }
            if (lower.contains("收藏") || lower.contains("喜欢")) {
                playFromCategory(MEDIA_ID_FAVORITES);
                return;
            }
            if (lower.contains("最近") || lower.contains("历史")) {
                playFromCategory(MEDIA_ID_RECENT);
                return;
            }
            final String keyword = q.replaceAll("^(播放|放一首|来一首|搜一下|搜索|我想听|帮我播放)", "").trim();
            io.execute(() -> {
                try {
                    List<Track> found = keyword.isEmpty()
                            ? api.listAllTracks(1, 50)
                            : api.searchTracks(keyword, 1, 30);
                    if (found.isEmpty() && !keyword.isEmpty()) {
                        // 语义可能是「歌手 + 歌曲」，拆词再试
                        String[] parts = keyword.split("\\s+");
                        for (String p : parts) {
                            if (p.length() >= 2) {
                                found = api.searchTracks(p, 1, 20);
                                if (!found.isEmpty()) break;
                            }
                        }
                    }
                    if (!found.isEmpty()) {
                        synchronized (queue) {
                            queue.clear();
                            queue.addAll(found);
                        }
                        playTrack(found.get(0));
                        EventLog.log("EVA", "命中 " + found.size() + " 首，播放: " + found.get(0).title);
                    } else {
                        EventLog.log("EVA", "未命中歌曲: " + keyword);
                    }
                } catch (Exception e) {
                    EventLog.log("EVA", "语音搜索失败: " + e.getMessage());
                }
            });
        }

        @Override
        public void onCustomAction(@NonNull String action, @Nullable Bundle extras) {
            EventLog.log("OEM-ACTION", "onCustomAction=" + action + " extras=" + extras
                    + " binder=" + callerPackages());
            String a = action.toUpperCase(Locale.ROOT);
            if (a.contains("PLAY") && !a.contains("PAUSE")) onPlay();
            else if (a.contains("PAUSE")) onPause();
            else if (a.contains("NEXT")) onSkipToNext();
            else if (a.contains("PREVIOUS")) onSkipToPrevious();
            else if (a.contains("PROGRESS") && extras != null) {
                onSeekTo(extras.getLong("progress", extras.getLong("position", 0)));
            }
        }

        @Override
        public boolean onMediaButtonEvent(Intent mediaButtonEvent) {
            EventLog.log("KEY", "onMediaButtonEvent " + mediaButtonEvent
                    + " binder=" + callerPackages());
            return super.onMediaButtonEvent(mediaButtonEvent);
        }
    }

    private void playFromCategory(String category) {
        io.execute(() -> {
            try {
                List<Track> tracks;
                if (MEDIA_ID_FAVORITES.equals(category)) tracks = api.listFavorites(1, 100);
                else if (MEDIA_ID_RECENT.equals(category)) tracks = api.listRecent(1, 100);
                else tracks = api.listAllTracks(1, 100);
                if (tracks.isEmpty()) {
                    EventLog.log("PLAY", "曲库为空，请先检查 NAS 登录与曲库扫描");
                    return;
                }
                synchronized (queue) {
                    queue.clear();
                    queue.addAll(tracks);
                }
                playTrack(tracks.get(0));
            } catch (Exception e) {
                EventLog.log("PLAY", "加载曲库失败: " + e.getMessage());
            }
        });
    }

    private Track findInQueue(String guid) {
        synchronized (queue) {
            for (Track t : queue) {
                if (guid.equals(t.guid)) return t;
            }
        }
        return null;
    }

    private void playTrack(Track track) {
        if (track == null) return;
        main.post(() -> {
            current = track;
            lyrics = new ArrayList<>();
            lastLyricText = "";
            requestFocus();
            try {
                player.reset();
                Map<String, String> headers = new HashMap<>();
                if (!config.getToken().isEmpty()) {
                    headers.put("Cookie", "music-token=" + config.getToken());
                }
                player.setDataSource(this, Uri.parse(api.streamUrl(track.guid)), headers);
                player.prepareAsync();
                EventLog.log("PLAY", "请求音频流: " + track.title + " / " + track.artist
                        + " format=" + track.format);
                updateMetadata();
                broadcastState(PlaybackStateCompat.STATE_BUFFERING, 0);
            } catch (Exception e) {
                EventLog.log("PLAY", "setDataSource 失败: " + e.getMessage());
                updatePlaybackState(PlaybackStateCompat.STATE_ERROR);
            }
            io.execute(() -> loadLyric(track));
        });
    }

    private void loadLyric(Track track) {
        try {
            String lrc = api.lyricText(track.guid);
            List<LrcParser.Line> parsed = LrcParser.parse(lrc);
            main.post(() -> {
                if (current != null && track.guid.equals(current.guid)) {
                    lyrics = parsed;
                    EventLog.log("LYRIC", "加载 " + parsed.size() + " 行歌词: " + track.title);
                    broadcastLyric("");
                }
            });
        } catch (Exception e) {
            EventLog.log("LYRIC", "歌词加载失败: " + e.getMessage());
        }
    }

    private void seek(long pos) {
        try {
            if (player != null) player.seekTo((int) pos);
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING);
        } catch (Exception e) {
            EventLog.log("CTRL", "seek 失败: " + e.getMessage());
        }
    }

    private void resume() {
        if (player == null) return;
        requestFocus();
        try {
            if (!player.isPlaying()) player.start();
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING);
            postNotification();
        } catch (Exception e) {
            EventLog.log("PLAY", "恢复播放失败: " + e.getMessage());
        }
    }

    private void pause() {
        if (player != null && player.isPlaying()) {
            player.pause();
            EventLog.log("PLAY", "已暂停 position=" + player.getCurrentPosition());
        }
        updatePlaybackState(PlaybackStateCompat.STATE_PAUSED);
        postNotification();
    }

    private void next() {
        int idx = indexOfCurrent();
        if (idx < 0) {
            playFromCategory(MEDIA_ID_ALL);
            return;
        }
        synchronized (queue) {
            if (queue.isEmpty()) return;
            int next = idx + 1;
            if (next >= queue.size()) {
                if (repeatMode == PlaybackStateCompat.REPEAT_MODE_ONE) next = idx;
                else if (repeatMode == PlaybackStateCompat.REPEAT_MODE_ALL) next = 0;
                else {
                    pause();
                    return;
                }
            }
            playTrack(queue.get(next));
        }
    }

    private void prev() {
        int idx = indexOfCurrent();
        if (idx < 0) return;
        if (player != null && player.getCurrentPosition() > 3000) {
            seek(0);
            return;
        }
        synchronized (queue) {
            if (queue.isEmpty()) return;
            int prev = idx <= 0 ? queue.size() - 1 : idx - 1;
            playTrack(queue.get(prev));
        }
    }

    private int indexOfCurrent() {
        if (current == null) return -1;
        synchronized (queue) {
            for (int i = 0; i < queue.size(); i++) {
                if (current.guid.equals(queue.get(i).guid)) return i;
            }
        }
        return -1;
    }

    private void updateMetadata() {
        if (current == null || session == null) return;
        long duration = current.durationMs > 0 ? current.durationMs
                : (player != null && player.getDuration() > 0 ? player.getDuration() : 0);
        Uri artUri = artworkCache.getArtworkUri(current);
        MediaMetadataCompat.Builder b = new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, PREFIX_TRACK + current.guid)
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, current.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, current.artist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, current.album)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ARTIST, current.artist)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration)
                .putLong(MediaMetadataCompat.METADATA_KEY_TRACK_NUMBER, Math.max(1, indexOfCurrent() + 1))
                .putLong(MediaMetadataCompat.METADATA_KEY_NUM_TRACKS, Math.max(1, queue.size()));
        if (artUri != null) {
            b.putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI, artUri.toString());
            Bitmap bmp = decodeArtwork(artUri);
            if (bmp != null) {
                b.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, bmp);
            }
        }
        session.setMetadata(b.build());
        broadcastState(player != null && player.isPlaying()
                ? PlaybackStateCompat.STATE_PLAYING : PlaybackStateCompat.STATE_PAUSED,
                player != null ? player.getCurrentPosition() : 0);
    }

    private Bitmap decodeArtwork(Uri uri) {
        try {
            String path = uri.getPath();
            if (path == null) return null;
            return BitmapFactory.decodeFile(path);
        } catch (Exception e) {
            return null;
        }
    }

    private void updatePlaybackState(int state) {
        long pos = (state == PlaybackStateCompat.STATE_STOPPED) ? 0
                : (player != null ? player.getCurrentPosition() : 0);
        updatePlaybackState(state, pos);
    }

    private void updatePlaybackState(int state, long pos) {
        PlaybackStateCompat.Builder b = new PlaybackStateCompat.Builder()
                .setActions(PlaybackStateCompat.ACTION_PLAY
                        | PlaybackStateCompat.ACTION_PAUSE
                        | PlaybackStateCompat.ACTION_STOP
                        | PlaybackStateCompat.ACTION_PLAY_PAUSE
                        | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
                        | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackStateCompat.ACTION_SEEK_TO
                        | PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID
                        | PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH
                        | PlaybackStateCompat.ACTION_SET_REPEAT_MODE)
                .setState(state, pos, 1.0f, System.currentTimeMillis());
        if (session != null) {
            session.setPlaybackState(b.build());
        }
        broadcastState(state, pos);
    }

    private void broadcastState(int state, long pos) {
        Intent i = new Intent(ACTION_STATE_CHANGED).setPackage(getPackageName());
        i.putExtra(EXTRA_STATE, state);
        i.putExtra(EXTRA_POSITION, pos);
        i.putExtra(EXTRA_DURATION, current != null ? current.durationMs : 0);
        i.putExtra(EXTRA_TITLE, current != null ? current.title : "");
        i.putExtra(EXTRA_ARTIST, current != null ? current.artist : "");
        i.putExtra(EXTRA_ALBUM, current != null ? current.album : "");
        sendBroadcast(i);
    }

    private void broadcastLyric(String text) {
        Intent i = new Intent(ACTION_LYRIC_CHANGED).setPackage(getPackageName());
        i.putExtra(EXTRA_LYRIC, text);
        sendBroadcast(i);
    }

    private void requestFocus() {
        if (audioManager == null) return;
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(attrs)
                        .setOnAudioFocusChangeListener(focusChange -> {
                            EventLog.log("FOCUS", "音频焦点变化: " + focusChange);
                            if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                                resumeOnFocusGain = false;
                                pause();
                            } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                                    || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                                resumeOnFocusGain = true;
                                pause();
                            } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN && resumeOnFocusGain) {
                                resumeOnFocusGain = false;
                                resume();
                            }
                        })
                        .build();
            }
            audioManager.requestAudioFocus(focusRequest);
        } else {
            audioManager.requestAudioFocus(focus -> {
                if (focus == AudioManager.AUDIOFOCUS_LOSS) pause();
                else if (focus == AudioManager.AUDIOFOCUS_GAIN && resumeOnFocusGain) {
                    resumeOnFocusGain = false;
                    resume();
                } else if (focus == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    resumeOnFocusGain = true;
                    pause();
                }
            }, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
    }

    private void createNotificationChannel() {
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "飞牛音乐车机播放",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("极氪车机原生媒体会话");
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private void postNotification() {
        try {
            PendingIntent pi = PendingIntent.getActivity(this, 0,
                    new Intent(this, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            PendingIntent playPause = PendingIntent.getBroadcast(this, 1,
                    new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(getPackageName())
                            .putExtra(Intent.EXTRA_KEY_EVENT,
                                    new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP,
                                            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            PendingIntent next = MediaButtonReceiver.buildMediaButtonPendingIntent(
                    this, PlaybackStateCompat.ACTION_SKIP_TO_NEXT);
            PendingIntent prev = MediaButtonReceiver.buildMediaButtonPendingIntent(
                    this, PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS);

            NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setContentTitle(current == null ? "飞牛音乐 · 极氪车机" : current.title)
                    .setContentText(current == null ? "等待播放" : current.artist + " · " + current.album)
                    .setContentIntent(pi)
                    .setOnlyAlertOnce(true)
                    .setOngoing(true)
                    .addAction(android.R.drawable.ic_media_previous, "上一首", prev)
                    .addAction(android.R.drawable.ic_media_play, "播放/暂停", playPause)
                    .addAction(android.R.drawable.ic_media_next, "下一首", next)
                    .setStyle(new androidx.media.app.NotificationCompat.MediaStyle()
                            .setMediaSession(session.getSessionToken())
                            .setShowActionsInCompactView(0, 1, 2));
            if (current != null) {
                Uri art = artworkCache.getArtworkUri(current);
                Bitmap bmp = art == null ? null : decodeArtwork(art);
                if (bmp != null) b.setLargeIcon(bmp);
            }
            Notification n = b.build();
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                startForeground(NOTIFICATION_ID, n);
            }
            notificationPosted = true;
        } catch (Exception e) {
            EventLog.log("NOTIF", "前台通知失败: " + e.getMessage());
        }
    }

    /** 当前 binder 调用方包名，用于实车确认极氪媒体中心是否真的发起了调用。 */
    private String callerPackages() {
        try {
            int uid = android.os.Binder.getCallingUid();
            String[] pkgs = getPackageManager().getPackagesForUid(uid);
            if (pkgs == null || pkgs.length == 0) return "uid=" + uid;
            return String.join(",", pkgs);
        } catch (Throwable ignored) {
            return "unknown";
        }
    }
}
