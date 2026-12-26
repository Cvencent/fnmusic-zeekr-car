package com.cvencent.fnmusic.zeekr.car.ui;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaControllerCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.cvencent.fnmusic.zeekr.car.config.ConnectionConfig;
import com.cvencent.fnmusic.zeekr.car.fnos.FnApi;
import com.cvencent.fnmusic.zeekr.car.fnos.Track;
import com.cvencent.fnmusic.zeekr.car.playback.ZeekrPlaybackService;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 车机横屏主界面 + 握手探针：
 * - 配置 NAS 连接并登录
 * - 浏览/搜索/播放飞牛曲库（通过标准 MediaSession，与极氪媒体中心走同一条链路）
 * - 显示歌词、实时事件日志与极氪媒体中心探测结果，便于实车验收拍照
 */
public class MainActivity extends Activity {

    private ConnectionConfig config;
    private FnApi api;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "fnmusic-ui-io");
        t.setDaemon(true);
        return t;
    });

    private EditText edBaseUrl, edUser, edPass;
    private CheckBox cbRelay;
    private TextView tvStatus, tvConnect, tvNowPlaying, tvLyric, tvEvents, tvProbe;
    private LinearLayout listContainer, tabsContainer;
    private ScrollView eventsScroll, listScroll;
    private MediaBrowserCompat browser;
    private MediaControllerCompat controller;

    private String currentCategory = ZeekrPlaybackService.MEDIA_ID_ALL;
    private final List<Track> displayedTracks = new ArrayList<>();
    private final Runnable refreshLogs = this::refreshEventLog;

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (ZeekrPlaybackService.ACTION_STATE_CHANGED.equals(intent.getAction())) {
                String title = intent.getStringExtra(ZeekrPlaybackService.EXTRA_TITLE);
                String artist = intent.getStringExtra(ZeekrPlaybackService.EXTRA_ARTIST);
                String album = intent.getStringExtra(ZeekrPlaybackService.EXTRA_ALBUM);
                long pos = intent.getLongExtra(ZeekrPlaybackService.EXTRA_POSITION, 0);
                long dur = intent.getLongExtra(ZeekrPlaybackService.EXTRA_DURATION, 0);
                int state = intent.getIntExtra(ZeekrPlaybackService.EXTRA_STATE, 0);
                String stateName = state == PlaybackStateCompat.STATE_PLAYING ? "播放中"
                        : state == PlaybackStateCompat.STATE_BUFFERING ? "缓冲中"
                        : state == PlaybackStateCompat.STATE_PAUSED ? "暂停"
                        : state == PlaybackStateCompat.STATE_ERROR ? "错误" : "就绪";
                tvNowPlaying.setText((TextUtils.isEmpty(title) ? "未播放" : title + " — " + artist)
                        + "\n" + album + "  |  " + stateName + "  "
                        + fmt(pos) + " / " + fmt(dur));
            } else if (ZeekrPlaybackService.ACTION_LYRIC_CHANGED.equals(intent.getAction())) {
                String lyric = intent.getStringExtra(ZeekrPlaybackService.EXTRA_LYRIC);
                tvLyric.setText(TextUtils.isEmpty(lyric) ? "（暂无歌词）" : lyric);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        config = new ConnectionConfig(this);
        api = new FnApi(config);
        EventLog.log("UI", "MainActivity onCreate");

        IntentFilter filter = new IntentFilter();
        filter.addAction(ZeekrPlaybackService.ACTION_STATE_CHANGED);
        filter.addAction(ZeekrPlaybackService.ACTION_LYRIC_CHANGED);
        registerReceiver(stateReceiver, filter);
        EventLog.addListener(refreshLogs);

        setContentView(buildLayout());
        edBaseUrl.setText(config.getBaseUrl());
        edUser.setText(config.getUsername());
        edPass.setText(config.getPassword());
        cbRelay.setChecked(config.isRelay());

        probeZeekrMediaCenter();
        refreshEventLog();
        connectMediaBrowser();
        if (config.isConfigured()) {
            setStatus("已保存 NAS 配置，正在连接...");
            loadCategory(currentCategory);
        } else {
            setStatus("请填写 NAS 地址与账号后点击「连接并登录」");
        }
    }

    private View buildLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(Color.rgb(18, 22, 30));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setPadding(24, 20, 16, 20);
        left.addView(sectionTitle("飞牛音乐 · 极氪车机桥接  v1.0.1", 20, Color.WHITE));
        tvProbe = smallText("检测中...", Color.rgb(160, 200, 255));
        left.addView(tvProbe);

        left.addView(sectionTitle("NAS 连接", 15, Color.rgb(140, 180, 255)));
        edBaseUrl = input("http://192.168.0.217:5666");
        edUser = input("用户名");
        edPass = input("密码");
        edPass.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        left.addView(edBaseUrl);
        left.addView(edUser);
        left.addView(edPass);
        cbRelay = new CheckBox(this);
        cbRelay.setText("使用 FN Connect 中继（外网场景）");
        cbRelay.setTextColor(Color.rgb(210, 220, 235));
        left.addView(cbRelay);

        Button btnConnect = button("连接并登录", v -> {
            config.setBaseUrl(edBaseUrl.getText().toString());
            config.setUsername(edUser.getText().toString());
            config.setPassword(edPass.getText().toString());
            config.setRelay(cbRelay.isChecked());
            config.setToken("");
            setStatus("正在登录 NAS...");
            io.execute(() -> {
                try {
                    api.login();
                    main.post(() -> {
                        setStatus("登录成功 · token 已就绪");
                        Toast.makeText(this, "飞牛 NAS 登录成功", Toast.LENGTH_SHORT).show();
                    });
                    loadCategory(currentCategory);
                } catch (Exception e) {
                    main.post(() -> setStatus("登录失败: " + e.getMessage()));
                }
            });
        });
        left.addView(btnConnect);

        tvStatus = smallText("未连接", Color.rgb(160, 220, 160));
        left.addView(tvStatus);

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabsContainer = new LinearLayout(this);
        tabsContainer.setOrientation(LinearLayout.HORIZONTAL);
        tabScroll.addView(tabsContainer);
        left.addView(tabScroll);
        addTab(ZeekrPlaybackService.MEDIA_ID_ALL, "全部歌曲");
        addTab(ZeekrPlaybackService.MEDIA_ID_FAVORITES, "我的收藏");
        addTab(ZeekrPlaybackService.MEDIA_ID_RECENT, "最近播放");
        addTab("search", "搜索");

        final EditText edSearch = input("输入歌名 / 歌手后回车搜索");
        left.addView(edSearch);
        edSearch.setOnEditorActionListener((v, actionId, event) -> {
            String q = edSearch.getText().toString().trim();
            if (!q.isEmpty()) {
                currentCategory = ZeekrPlaybackService.PREFIX_SEARCH + q;
                loadCategory(currentCategory);
            }
            return true;
        });
        edSearch.setOnClickListener(v -> {
            if (edSearch.getText().toString().trim().isEmpty()) {
                edSearch.setText("晴天");
            }
        });
        edSearch.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus && edSearch.getText().toString().trim().isEmpty()) {
                edSearch.setText("晴天");
            }
        });

        btnConnect.setWidth(280);
        listScroll = new ScrollView(this);
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(listContainer);
        left.addView(listScroll, new LinearLayout.LayoutParams(520, 0, 1f));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(20, 20, 24, 20);
        right.addView(sectionTitle("当前播放 / 车机媒体会话", 16, Color.rgb(140, 180, 255)));
        tvNowPlaying = new TextView(this);
        tvNowPlaying.setTextColor(Color.WHITE);
        tvNowPlaying.setTextSize(18);
        tvNowPlaying.setPadding(0, 8, 0, 12);
        right.addView(tvNowPlaying);

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.addView(button("上一首", v -> transport(PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS)));
        controls.addView(button("播放 / 暂停", v -> transport(PlaybackStateCompat.ACTION_PLAY_PAUSE)));
        controls.addView(button("下一首", v -> transport(PlaybackStateCompat.ACTION_SKIP_TO_NEXT)));
        right.addView(controls);

        right.addView(sectionTitle("歌词", 15, Color.rgb(140, 180, 255)));
        tvLyric = new TextView(this);
        tvLyric.setTextColor(Color.rgb(230, 236, 245));
        tvLyric.setTextSize(16);
        tvLyric.setPadding(0, 6, 0, 10);
        right.addView(tvLyric, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.2f));

        right.addView(sectionTitle("实车握手事件日志（可拍照回传）", 15, Color.rgb(140, 180, 255)));
        tvEvents = new TextView(this);
        tvEvents.setTextColor(Color.rgb(160, 220, 160));
        tvEvents.setTextSize(11);
        tvEvents.setTypeface(Typeface.MONOSPACE);
        tvEvents.setTextIsSelectable(true);
        eventsScroll = new ScrollView(this);
        eventsScroll.addView(tvEvents);
        right.addView(eventsScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.6f));

        Button btnClear = button("清空日志", v -> {
            EventLog.clear();
            refreshEventLog();
        });
        right.addView(btnClear);

        root.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        root.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.1f));
        return root;
    }

    private void addTab(String id, String label) {
        Button b = button(label, v -> {
            currentCategory = id;
            loadCategory(id);
        });
        tabsContainer.addView(b);
    }

    private TextView sectionTitle(String text, float size, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(size);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, 10, 0, 6);
        return tv;
    }

    private TextView smallText(String text, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(13);
        tv.setPadding(0, 4, 0, 6);
        return tv;
    }

    private EditText input(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setTextColor(Color.WHITE);
        et.setHintTextColor(Color.rgb(120, 130, 145));
        et.setBackgroundColor(Color.rgb(34, 40, 52));
        et.setPadding(12, 10, 12, 10);
        et.setSingleLine(true);
        et.setTextSize(14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 4, 0, 4);
        et.setLayoutParams(lp);
        return et;
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.rgb(38, 96, 210));
        b.setAllCaps(false);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(4, 4, 4, 4);
        b.setLayoutParams(lp);
        return b;
    }

    private void setStatus(String text) {
        tvStatus.setText(text);
        EventLog.log("UI", text);
    }

    private void probeZeekrMediaCenter() {
        boolean found = false;
        String pkg = "com.zeekr.mediacenter";
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(pkg, 0);
            found = true;
            tvProbe.setText("极氪媒体中心已检测到: " + pkg + " v" + pi.versionName);
        } catch (Exception e) {
            tvProbe.setText("非车机环境或未检测到 " + pkg + "（仍可安装并用于握手测试）");
        }
        EventLog.log("PROBE", "mediacenter=" + found + " package=" + getPackageName());
    }

    private void connectMediaBrowser() {
        browser = new MediaBrowserCompat(this, new ComponentName(this, ZeekrPlaybackService.class),
                new MediaBrowserCompat.ConnectionCallback() {
                    @Override
                    public void onConnected() {
                        try {
                            controller = new MediaControllerCompat(MainActivity.this, browser.getSessionToken());
                            MediaControllerCompat.setMediaController(MainActivity.this, controller);
                            controller.registerCallback(new MediaControllerCompat.Callback() {
                                @Override
                                public void onMetadataChanged(MediaMetadataCompat metadata) {
                                    if (metadata != null) {
                                        tvNowPlaying.setText(metadata.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
                                                + " — " + metadata.getString(MediaMetadataCompat.METADATA_KEY_ARTIST));
                                    }
                                }
                            });
                            EventLog.log("SESSION", "已连接 MediaBrowser/MediaController");
                        } catch (Exception e) {
                            EventLog.log("SESSION", "连接 MediaController 失败: " + e.getMessage());
                        }
                    }

                    @Override
                    public void onConnectionFailed() {
                        EventLog.log("SESSION", "MediaBrowser 连接失败");
                    }
                }, null);
        browser.connect();
    }

    private void transport(long action) {
        if (controller == null) {
            EventLog.log("UI", "MediaController 尚未就绪");
            return;
        }
        if (action == PlaybackStateCompat.ACTION_PLAY_PAUSE) {
            PlaybackStateCompat st = controller.getPlaybackState();
            if (st != null && st.getState() == PlaybackStateCompat.STATE_PLAYING) {
                controller.getTransportControls().pause();
            } else {
                controller.getTransportControls().play();
            }
        } else if (action == PlaybackStateCompat.ACTION_SKIP_TO_NEXT) {
            controller.getTransportControls().skipToNext();
        } else if (action == PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS) {
            controller.getTransportControls().skipToPrevious();
        }
    }

    private void loadCategory(String category) {
        setStatus("加载曲库: " + category);
        io.execute(() -> {
            try {
                if (!api.ensureLogin()) {
                    api.login();
                }
                List<Track> tracks;
                if (ZeekrPlaybackService.MEDIA_ID_ALL.equals(category)) {
                    tracks = api.listAllTracks(1, 200);
                } else if (ZeekrPlaybackService.MEDIA_ID_FAVORITES.equals(category)) {
                    tracks = api.listFavorites(1, 200);
                } else if (ZeekrPlaybackService.MEDIA_ID_RECENT.equals(category)) {
                    tracks = api.listRecent(1, 100);
                } else if (category.startsWith(ZeekrPlaybackService.PREFIX_SEARCH)) {
                    tracks = api.searchTracks(category.substring(ZeekrPlaybackService.PREFIX_SEARCH.length()), 1, 100);
                } else {
                    tracks = api.listAllTracks(1, 200);
                }
                main.post(() -> {
                    displayedTracks.clear();
                    displayedTracks.addAll(tracks);
                    renderTrackList();
                    setStatus("加载完成: " + tracks.size() + " 首");
                });
            } catch (Exception e) {
                main.post(() -> setStatus("曲库加载失败: " + e.getMessage()));
            }
        });
    }

    private void renderTrackList() {
        listContainer.removeAllViews();
        for (int i = 0; i < displayedTracks.size(); i++) {
            final Track t = displayedTracks.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(12, 10, 12, 10);
            row.setBackgroundColor(i % 2 == 0 ? Color.rgb(30, 36, 48) : Color.rgb(26, 32, 42));
            TextView line1 = new TextView(this);
            line1.setText((i + 1) + ". " + t.title);
            line1.setTextColor(Color.WHITE);
            line1.setTextSize(14);
            TextView line2 = new TextView(this);
            line2.setText(t.artist + (t.album.isEmpty() ? "" : " · " + t.album)
                    + (t.format.isEmpty() ? "" : " [" + t.format.toUpperCase() + "]"));
            line2.setTextColor(Color.rgb(150, 165, 185));
            line2.setTextSize(11);
            row.addView(line1);
            row.addView(line2);
            row.setOnClickListener(v -> {
                if (controller == null) {
                    EventLog.log("UI", "MediaController 未连接，无法播放");
                    return;
                }
                Bundle extras = new Bundle();
                extras.putString("android.intent.extra.title", t.title);
                controller.getTransportControls().playFromMediaId(
                        ZeekrPlaybackService.PREFIX_TRACK + t.guid, extras);
                EventLog.log("UI", "点击播放 " + t.title);
            });
            listContainer.addView(row);
        }
    }

    private void refreshEventLog() {
        List<String> lines = EventLog.snapshot();
        StringBuilder sb = new StringBuilder();
        int start = Math.max(0, lines.size() - 120);
        for (int i = start; i < lines.size(); i++) {
            sb.append(lines.get(i)).append('\n');
        }
        tvEvents.setText(sb.toString());
        eventsScroll.post(() -> eventsScroll.fullScroll(View.FOCUS_DOWN));
    }

    private static String fmt(long ms) {
        if (ms <= 0) return "0:00";
        long s = ms / 1000;
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(stateReceiver);
        EventLog.removeListener(refreshLogs);
        if (browser != null) browser.disconnect();
        super.onDestroy();
    }
}
