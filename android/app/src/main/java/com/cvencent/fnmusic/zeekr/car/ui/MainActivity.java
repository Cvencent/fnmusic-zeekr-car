package com.cvencent.fnmusic.zeekr.car.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.SearchManager;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.support.v4.media.*;
import android.support.v4.media.session.*;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.cvencent.fnmusic.zeekr.car.config.ConnectionConfig;
import com.cvencent.fnmusic.zeekr.car.fnos.FnApi;
import com.cvencent.fnmusic.zeekr.car.playback.ZeekrPlaybackService;
import java.util.*;
import java.util.concurrent.*;

/** The app and external browsers both play the exact IDs returned by the service. */
public final class MainActivity extends Activity {
  private static final int WHITE = 0xfff4f7ff,
      MUTED = 0xffa7b6cb,
      BLUE = 0xff3861d9,
      PANEL = 0xff1a273b,
      INK = 0xff0d1626;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private final Runnable logUpdate = this::refreshLog;
  private ConnectionConfig config;
  private MediaBrowserCompat browser;
  private MediaControllerCompat controller;
  private String category, pendingVoice;
  private Bundle pendingFields;
  private TextView status, title, subtitle, lyrics, oem, clock, log;
  private ImageView image;
  private ScrollView logScroll;
  private EditText query;
  private LinearLayout list;
  private ScrollView songs;
  private Button settings, play;
  private SeekBar position;
  private boolean dragging;
  private long length;
  private final MediaControllerCompat.Callback events =
      new MediaControllerCompat.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackStateCompat s) {
          render(s);
        }

        @Override
        public void onMetadataChanged(MediaMetadataCompat m) {
          now(m);
        }

        @Override
        public void onExtrasChanged(Bundle b) {
          extras(b);
        }

        @Override
        public void onSessionDestroyed() {
          controller = null;
          status.setText("连接中断，请重新打开应用");
        }
      };
  private final MediaBrowserCompat.SubscriptionCallback items =
      new MediaBrowserCompat.SubscriptionCallback() {
        @Override
        public void onChildrenLoaded(String id, List<MediaBrowserCompat.MediaItem> rows) {
          if (!id.equals(category) || isDestroyed()) return;
          list.removeAllViews();
          int count = 0;
          for (MediaBrowserCompat.MediaItem item : rows) {
            MediaDescriptionCompat d = item.getDescription();
            String detail = TextUtils.isEmpty(d.getSubtitle()) ? "" : "   ·   " + d.getSubtitle();
            Button row =
                button(
                    d.getTitle() + detail,
                    v -> {
                      if (item.isBrowsable()) open(item.getMediaId());
                      else if (controller != null)
                        controller.getTransportControls().playFromMediaId(item.getMediaId(), null);
                    });
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setSingleLine();
            row.setEllipsize(TextUtils.TruncateAt.END);
            list.addView(row, new LinearLayout.LayoutParams(-1, dp(52)));
            if (item.isPlayable()) count++;
          }
          songs.scrollTo(0, 0);
          if (rows.isEmpty()) status.setText("这里还没有内容，请换个分类或检查曲库");
          else if (id.equals("test")) status.setText("离线试音  ·  低音量，点任一行开始");
          else status.setText(id.equals("playlists") ? "选择歌单" : "本页 " + count + " 首  ·  点歌曲播放");
        }

        @Override
        public void onError(String id) {
          if (id.equals(category))
            status.setText(lastNotice.isEmpty() ? "曲库请求失败，打开诊断查看原因" : lastNotice);
        }
      };

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    config = new ConnectionConfig(this);
    View root = layout();
    setContentView(root);
    ViewCompat.setOnApplyWindowInsetsListener(
        root,
        (v, insets) -> {
          androidx.core.graphics.Insets bars =
              insets.getInsets(
                  WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
          v.setPadding(
              bars.left + dp(12), bars.top + dp(8), bars.right + dp(12), bars.bottom + dp(8));
          return insets;
        });
    EventLog.addListener(logUpdate);
    voice(getIntent());
    browser =
        new MediaBrowserCompat(
            this,
            new ComponentName(this, ZeekrPlaybackService.class),
            new MediaBrowserCompat.ConnectionCallback() {
              @Override
              public void onConnected() {
                if (isDestroyed()) return;
                try {
                  controller =
                      new MediaControllerCompat(MainActivity.this, browser.getSessionToken());
                  MediaControllerCompat.setMediaController(MainActivity.this, controller);
                  controller.registerCallback(events, main);
                  now(controller.getMetadata());
                  render(controller.getPlaybackState());
                  extras(controller.getExtras());
                  settings.setText(config.isConfigured() ? "连接设置" : "连接飞牛");
                  open(config.isConfigured() ? "all" : "test");
                  sendVoice();
                } catch (Exception e) {
                  status.setText("无法连接播放器，请重开应用");
                }
              }

              @Override
              public void onConnectionFailed() {
                status.setText("播放服务连接失败");
              }

              @Override
              public void onConnectionSuspended() {
                controller = null;
                status.setText("播放服务已中断");
              }
            },
            null);
    browser.connect();
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    voice(intent);
    sendVoice();
  }

  private void voice(Intent i) {
    if (i == null || !"android.media.action.MEDIA_PLAY_FROM_SEARCH".equals(i.getAction())) return;
    String s = i.getStringExtra(SearchManager.QUERY);
    if (TextUtils.isEmpty(s)) s = i.getStringExtra(SearchManager.USER_QUERY);
    if (TextUtils.isEmpty(s)) s = i.getStringExtra("android.intent.extra.user_query");
    if (TextUtils.isEmpty(s)) s = i.getStringExtra("android.intent.extra.title");
    if (TextUtils.isEmpty(s)) s = i.getStringExtra("android.intent.extra.artist");
    if (TextUtils.isEmpty(s)) s = i.getStringExtra("android.intent.extra.album");
    pendingVoice = null;
    pendingFields = new Bundle();
    for (String k :
        new String[] {
          "android.intent.extra.title",
          "android.intent.extra.artist",
          "android.intent.extra.album",
          "android.intent.extra.focus"
        }) {
      String value = i.getStringExtra(k);
      if (value != null && !value.trim().isEmpty() && value.length() <= 160)
        pendingFields.putString(k, value.trim());
    }
    if (s != null && !s.trim().isEmpty() && s.length() <= 160) pendingVoice = s.trim();
    setIntent(new Intent(Intent.ACTION_MAIN));
  }

  private void sendVoice() {
    if (controller != null && pendingVoice != null) {
      String s = pendingVoice;
      pendingVoice = null;
      if (!config.isConfigured()) {
        status.setText("请先连接飞牛再点播");
        return;
      }
      controller.getTransportControls().playFromSearch(s, pendingFields);
      pendingFields = null;
    }
  }

  private void open(String id) {
    if (browser == null || !browser.isConnected()) {
      status.setText("播放服务正在连接");
      return;
    }
    if (!"test".equals(id) && !config.isConfigured()) {
      login();
      return;
    }
    if (category != null) browser.unsubscribe(category);
    category = id;
    list.removeAllViews();
    status.setText("正在读取…");
    browser.subscribe(id, items);
  }

  private void login() {
    LinearLayout form = box(true);
    form.setPadding(dp(18), dp(6), dp(18), dp(12));
    EditText address = input("NAS 根地址，含 http:// 或 https://");
    address.setText(config.getBaseUrl());
    address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
    EditText name = input("音乐账号");
    name.setText(config.getUsername());
    EditText password = input("音乐密码");
    password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    password.setSaveEnabled(false);
    form.addView(address);
    form.addView(name);
    form.addView(password);
    TextView hint = text("仅在可信内网使用 HTTP。外出请用可达的 HTTPS 地址。应用只保存加密会话。", 14, MUTED);
    form.addView(hint);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(form);
    AlertDialog.Builder dialog =
        new AlertDialog.Builder(this)
            .setTitle("连接飞牛音乐")
            .setView(scroll)
            .setPositiveButton("登录", null)
            .setNegativeButton("取消", null);
    if (config.isConfigured())
      dialog.setNeutralButton(
          "退出账号",
          (d, w) -> {
            config.logout();
            resetCatalog();
            settings.setText("连接飞牛");
            open("test");
          });
    AlertDialog box = dialog.create();
    box.show();
    Button submit = box.getButton(AlertDialog.BUTTON_POSITIVE);
    submit.setOnClickListener(
        v -> {
          String url = address.getText().toString().trim(),
              user = name.getText().toString().trim(),
              pass = password.getText().toString();
          if (url.isEmpty() || user.isEmpty() || pass.isEmpty()) {
            hint.setText("请填写地址、账号和音乐密码");
            return;
          }
          submit.setEnabled(false);
          hint.setText("正在连接…");
          box.setCancelable(false);
          box.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
          Button logout = box.getButton(AlertDialog.BUTTON_NEUTRAL);
          if (logout != null) logout.setEnabled(false);
          worker.execute(
              () -> {
                try {
                  new FnApi(config).login(url, user, pass);
                  main.post(
                      () -> {
                        if (isDestroyed()) return;
                        password.setText("");
                        box.dismiss();
                        settings.setText("连接设置");
                        resetCatalog();
                        open("all");
                      });
                } catch (Exception e) {
                  main.post(
                      () -> {
                        if (isDestroyed()) return;
                        box.setCancelable(true);
                        submit.setEnabled(true);
                        box.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
                        if (logout != null) logout.setEnabled(true);
                        hint.setText(FnApi.reason(e));
                      });
                }
              });
        });
  }

  private void resetCatalog() {
    if (controller != null)
      controller.getTransportControls().sendCustomAction(ZeekrPlaybackService.RESET, null);
    query.setText("");
    now(null);
    lyrics.setText("");
  }

  private static final int SPEECH_REQUEST = 719;

  // This optional, user-initiated route is independent of the car's EVA source routing.
  private Intent speechIntent() {
    Intent request = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
            android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
        .putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "说出歌名或歌手和歌名");
    android.content.pm.ResolveInfo resolved = getPackageManager().resolveActivity(
        request, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
    if (resolved == null || resolved.activityInfo == null || !resolved.activityInfo.exported
        || (resolved.activityInfo.applicationInfo.flags
            & (android.content.pm.ApplicationInfo.FLAG_SYSTEM
                | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) return null;
    return request.setClassName(resolved.activityInfo.packageName, resolved.activityInfo.name);
  }

  private void askForSong() {
    if (!config.isConfigured()) {
      login();
      return;
    }
    try {
      Intent speech = speechIntent();
      if (speech == null) throw new ActivityNotFoundException();
      startActivityForResult(speech, SPEECH_REQUEST);
    } catch (ActivityNotFoundException | SecurityException e) {
      status.setText("系统语音不可用，请在搜索框输入歌名");
    }
  }

  @Override
  protected void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    if (code != SPEECH_REQUEST || result != RESULT_OK || data == null) return;
    ArrayList<String> results = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
    String phrase = results == null || results.isEmpty() ? null : results.get(0);
    if (phrase == null || phrase.trim().isEmpty() || phrase.length() > 160) {
      status.setText("没有识别到歌名，请再试一次");
      return;
    }
    EventLog.log("SEARCH", "收到手动语音识别结果");
    pendingVoice = phrase.trim();
    pendingFields = new Bundle();
    sendVoice();
  }

  private void search() {
    String q = query.getText().toString().trim();
    if (!q.isEmpty() && q.length() <= 160) open("search:" + q);
    else status.setText("请输入歌名或歌手");
  }

  private View layout() {
    LinearLayout root = box(false);
    root.setBackgroundColor(INK);
    LinearLayout left = box(true);
    left.setPadding(dp(6), 0, dp(12), 0);
    LinearLayout head = box(false);
    head.setGravity(Gravity.CENTER_VERTICAL);
    TextView label = text("飞牛音乐", 22, WHITE);
    label.setTypeface(Typeface.DEFAULT_BOLD);
    head.addView(label, weight(false, 1));
    settings = button("连接飞牛", v -> login());
    settings.setBackground(round(BLUE));
    head.addView(settings);
    head.addView(button("诊断", v -> diagnostics()));
    left.addView(head);
    HorizontalScrollView tabs = new HorizontalScrollView(this);
    LinearLayout bar = box(false);
    tabs.addView(bar);
    String[] categories = {"all", "favorites", "recent", "playlists", "test"},
        names = {"曲库", "收藏", "最近", "歌单", "离线试音"};
    for (int n = 0; n < categories.length; n++) {
      String id = categories[n];
      bar.addView(button(names[n], v -> open(id)));
    }
    left.addView(tabs);
    LinearLayout line = box(false);
    query = input("搜索歌名或歌手");
    query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
    query.setOnEditorActionListener(
        (v, a, k) -> {
          search();
          return true;
        });
    line.addView(query, weight(false, 1));
    line.addView(button("搜索", v -> search()));
    try {
      if (speechIntent() != null) {
        Button speech = button("语音点歌", v -> askForSong());
        speech.setTag("speech");
        line.addView(speech);
      }
    } catch (RuntimeException ignored) {
      EventLog.log("SEARCH", "无法确认系统语音服务，保留文字搜索");
    }
    left.addView(line);
    status = text("正在连接播放器…", 14, MUTED);
    left.addView(status);
    list = box(true);
    songs = new ScrollView(this);
    songs.addView(list);
    left.addView(songs, weight(true, 1));
    root.addView(left, new LinearLayout.LayoutParams(0, -1, 1.15f));
    root.setFocusableInTouchMode(true);
    root.requestFocus();
    LinearLayout right = box(true);
    right.setGravity(Gravity.CENTER_HORIZONTAL);
    right.setBackground(round(PANEL));
    right.setPadding(dp(12), dp(6), dp(12), dp(8));
    oem = text("正在检查车机媒体服务", 13, 0xff9cc7fe);
    oem.setMaxLines(2);
    right.addView(oem);
    image = new ImageView(this);
    image.setImageResource(com.cvencent.fnmusic.zeekr.car.R.drawable.ic_launcher_foreground);
    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
    right.addView(image, weight(true, 1));
    title = text("准备播放", 21, WHITE);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    subtitle = text("连接飞牛或使用离线试音", 14, MUTED);
    lyrics = text("", 17, 0xffa7c6ff);
    for (TextView t : new TextView[] {title, subtitle, lyrics}) {
      t.setGravity(Gravity.CENTER);
      t.setMaxLines(t == lyrics ? 2 : 1);
      t.setEllipsize(TextUtils.TruncateAt.END);
      right.addView(t);
    }
    position = new SeekBar(this);
    position.setMax(1000);
    position.setEnabled(false);
    position.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onStartTrackingTouch(SeekBar b) {
            dragging = true;
          }

          public void onStopTrackingTouch(SeekBar b) {
            dragging = false;
            if (controller != null && length > 0)
              controller.getTransportControls().seekTo(length * b.getProgress() / 1000);
          }

          public void onProgressChanged(SeekBar b, int i, boolean user) {
            if (user) showClock(length * i / 1000);
          }
        });
    right.addView(position, new LinearLayout.LayoutParams(-1, dp(34)));
    clock = text("0:00 / 0:00", 13, MUTED);
    right.addView(clock);
    LinearLayout controls = box(false);
    controls.addView(
        button(
            "上一首",
            v -> {
              if (controller != null) controller.getTransportControls().skipToPrevious();
            }),
        weight(false, 1));
    play =
        button(
            "播放",
            v -> {
              if (controller == null) return;
              PlaybackStateCompat s = controller.getPlaybackState();
              if (s != null
                  && (s.getState() == PlaybackStateCompat.STATE_PLAYING
                      || s.getState() == PlaybackStateCompat.STATE_BUFFERING))
                controller.getTransportControls().pause();
              else if ((s == null
                      || s.getState() == PlaybackStateCompat.STATE_NONE
                      || s.getState() == PlaybackStateCompat.STATE_STOPPED)
                  && list.getChildCount() > 0) list.getChildAt(0).performClick();
              else controller.getTransportControls().play();
            });
    play.setBackground(round(BLUE));
    controls.addView(play, weight(false, 1));
    controls.addView(
        button(
            "下一首",
            v -> {
              if (controller != null) controller.getTransportControls().skipToNext();
            }),
        weight(false, 1));
    right.addView(controls);
    root.addView(right, new LinearLayout.LayoutParams(0, -1, 1));
    return root;
  }

  private String lastNotice = "";

  private void extras(Bundle b) {
    if (b == null) return;
    oem.setText(b.getString("oem", "标准媒体会话"));
    lyrics.setText(b.getString("line", ""));
    String msg = b.getString("notice", "");
    if (!msg.isEmpty() && !msg.equals(lastNotice)) status.setText(msg);
    lastNotice = msg;
  }

  private void render(PlaybackStateCompat state) {
    if (state == null) return;
    int s = state.getState();
    play.setText(s == 3 ? "暂停" : s == 6 ? "缓冲中" : s == 7 ? "重试" : "播放");
    if (s == 7 && state.getErrorMessage() != null) status.setText(state.getErrorMessage());
    position.setEnabled(length > 0 && (s == 2 || s == 3));
    if (!dragging) {
      long p = Math.max(0, state.getPosition());
      position.setProgress(length > 0 ? (int) (1000 * p / length) : 0);
      showClock(p);
    }
  }

  private void showClock(long positionMs) {
    clock.setText(getString(com.cvencent.fnmusic.zeekr.car.R.string.playback_clock,
        fmt(positionMs), fmt(length)));
  }

  private void now(MediaMetadataCompat m) {
    length = m == null ? 0 : m.getLong(MediaMetadataCompat.METADATA_KEY_DURATION);
    title.setText(m == null ? "准备播放" : m.getString(MediaMetadataCompat.METADATA_KEY_TITLE));
    subtitle.setText(
        m == null ? "连接飞牛或使用离线试音" : m.getString(MediaMetadataCompat.METADATA_KEY_ARTIST));
    Bitmap art = m == null ? null : m.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART);
    if (art != null) image.setImageBitmap(art);
    else image.setImageResource(com.cvencent.fnmusic.zeekr.car.R.drawable.ic_launcher_foreground);
  }

  private void diagnostics() {
    log = text("", 13, WHITE);
    log.setTextIsSelectable(true);
    log.setPadding(dp(16), dp(6), dp(16), dp(8));
    logScroll = new ScrollView(this);
    logScroll.addView(log);
    AlertDialog d =
        new AlertDialog.Builder(this)
            .setTitle("连接诊断  ·  1.0.2")
            .setView(logScroll)
            .setPositiveButton("关闭", null)
            .setNeutralButton("清空记录", (a, b) -> EventLog.clear())
            .show();
    d.setOnDismissListener(
        x -> {
          log = null;
          logScroll = null;
        });
    refreshLog();
  }

  private void refreshLog() {
    if (log == null) return;
    List<String> lines = EventLog.snapshot();
    log.setText(TextUtils.join("\n", lines.subList(Math.max(0, lines.size() - 70), lines.size())));
    logScroll.post(
        () -> {
          if (logScroll != null) logScroll.fullScroll(View.FOCUS_DOWN);
        });
  }

  private String fmt(long ms) {
    return String.format(Locale.ROOT, "%d:%02d", ms / 60000, ms / 1000 % 60);
  }

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private GradientDrawable round(int color) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(12));
    return d;
  }

  private LinearLayout box(boolean column) {
    LinearLayout v = new LinearLayout(this);
    v.setOrientation(column ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
    return v;
  }

  private LinearLayout.LayoutParams weight(boolean vertical, float w) {
    return new LinearLayout.LayoutParams(vertical ? -1 : 0, vertical ? 0 : -2, w);
  }

  private Button button(String s, View.OnClickListener listener) {
    Button b = new Button(this);
    b.setAllCaps(false);
    b.setText(s);
    b.setTextSize(15);
    b.setTextColor(WHITE);
    b.setMinWidth(dp(56));
    b.setMinimumWidth(dp(56));
    b.setMinHeight(dp(48));
    b.setPadding(dp(10), 0, dp(10), 0);
    b.setBackground(round(0xff25354b));
    b.setOnClickListener(listener);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48));
    p.setMargins(dp(2), dp(2), dp(2), dp(2));
    b.setLayoutParams(p);
    return b;
  }

  private EditText input(String hint) {
    EditText e = new EditText(this);
    e.setHint(hint);
    e.setHintTextColor(MUTED);
    e.setSingleLine();
    e.setTextColor(WHITE);
    e.setMinHeight(dp(48));
    e.setTextSize(15);
    return e;
  }

  private TextView text(String label, int size, int color) {
    TextView t = new TextView(this);
    t.setText(label);
    t.setTextColor(color);
    t.setTextSize(size);
    t.setPadding(dp(4), dp(4), dp(4), dp(4));
    return t;
  }

  @Override
  protected void onDestroy() {
    EventLog.removeListener(logUpdate);
    worker.shutdownNow();
    main.removeCallbacksAndMessages(null);
    if (controller != null) controller.unregisterCallback(events);
    if (browser != null) browser.disconnect();
    super.onDestroy();
  }
}
