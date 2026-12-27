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
  private static final int[] VOICE = {
    33554433, 33554434, 33554436, 33554440, 67108865, 67108866, 67108868, 67108872
  };
  public interface Search { void request(String query, Bundle fields); }
  public Search search;
  private long nextVoice;
  private volatile long pendingVoice;
  private Link pendingOwner;
  public static final String REQUEST = "fn.voice.request";

  /** Called after the player confirms start, never at HTTP submission time. */
  public void finishSearch(long id, String message) {
    if (id == 0 || closed) return;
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
                    .put("contentIdList", new JSONArray())
                    .put("chosenContentId", "")
                    .put("contentType", "song")
                    .put("searchResult", "");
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

  public static final class Info {
    final String id, title, artist, album, lrc;
    final long length, position, stamp;
    final boolean playing;
    final Uri cover;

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

    long elapsed() {
      long p = position + (playing ? SystemClock.elapsedRealtime() - stamp : 0);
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
    int user = android.os.Process.myUid() / 100000;
    identity = ctx.getPackageName() + (user == 0 ? "" : ":" + user);
    thread.start();
    worker = new Handler(thread.getLooper());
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
          status("媒体中心已断开 · 应用仍可播放");
        }

        @Override
        public void onBindingDied(ComponentName name) {
          link = null;
          status("媒体服务已更新 · 请重新打开应用");
        }

        @Override
        public void onNullBinding(ComponentName name) {
          link = null;
          status("媒体中心未提供连接 · 应用仍可播放");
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
      status(bound ? "正在连接极氪媒体中心" : "车机不接受连接 · 应用仍可播放");
      main.postDelayed(
          () -> {
            if (bound && link == null && !closed) status("媒体中心未响应 · 应用仍可播放");
          },
          8000);
    } catch (PackageManager.NameNotFoundException e) {
      status("标准安卓播放 · 未检测到极氪媒体服务");
    } catch (RuntimeException e) {
      status("车机未允许连接 · 应用仍可播放");
    }
  }

  public void update(Info value) {
    Info previous = latest;
    latest = value;
    Link active = link;
    if (active == null || !active.ready || closed) return;
    boolean select = value.playing && (!previous.playing || !value.id.equals(previous.id));
    worker.post(
        () -> {
          if (active.current() && active.ready) active.publish(select && latest.playing);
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

  private final class Link {
    final IBinder router;
    volatile IBinder token, media;
    volatile boolean ready, ended;
    boolean sent, requesting;

    Link(IBinder router) {
      this.router = router;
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
          if (!current() || getCallingUid() != centerUid || in.dataSize() > 262144) return false;
          in.enforceInterface(descriptor);
          try {
            return dispatch.accept(code, in, out);
          } catch (Exception e) {
            EventLog.log("OEM", "忽略不匹配的媒体回调");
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
        if (!target.transact(code, data, reply, 0)) return false;
        reply.readException();
        return (code != 7 && code != 5) || reply.readInt() != 0;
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
          fail("媒体接口不匹配 · 应用仍可播放");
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
        worker.postDelayed(
            () -> {
              if (current() && !ready) fail("音源注册超时 · 应用仍可播放");
            },
            8500);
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
        status("音源已注册 · 等待车机选择");
        if (!latest.id.isEmpty()) publish(latest.playing);
        worker.postDelayed(tick, 1000);
        if (current()) registerVoice();
      } catch (Exception e) {
        fail("音源登记失败 · 应用仍可播放");
      }
    }

    private final Runnable tick =
        new Runnable() {
          @Override
          public void run() {
            if (!current() || !ready) return;
            if (latest.playing)
              try {
                if (!send(11, p -> p.writeLong(latest.elapsed()))) throw new RemoteException();
              } catch (Exception e) {
                fail("车机进度通道断开");
                return;
              }
            worker.postDelayed(this, 1000);
          }
        };

    void publish(boolean select) {
      try {
        if (select && !send(9, p -> p.writeInt(SOURCE))) {
          fail("车机未接受音源切换");
          return;
        }
        IBinder fields = callback(MEDIA + "IMusicPlaybackInfo", this::readInfo);
        if (!send(7, p -> p.writeStrongBinder(fields))) {
          fail("车机未接受播放信息");
          return;
        }
        if (!sent) {
          sent = true;
          status("车机已接收播放信息 · 请核对仪表");
        }
      } catch (Exception e) {
        fail("车机播放信息同步中断");
      }
    }

    boolean transport(int action) {
      if (!current() || !ready || action < 1 || action > 4) return false;
      return main.post(
          () -> {
            if (!current() || !ready) return;
            EventLog.log("OEM", "车机控制 " + action);
            switch (action) {
              case 1:
                controls.play();
                break;
              case 2:
                controls.pause();
                break;
              case 3:
                controls.skipToNext();
                break;
              case 4:
                controls.skipToPrevious();
                break;
            }
          });
    }

    boolean command(int op, Parcel data, Parcel reply) {
      if (op == 25) {
        String selected = data.readString();
        if (selected != null
            && !selected.isEmpty()
            && !selected.equals(identity)
            && !selected.equals(ctx.getPackageName())) transport(2);
        ack(reply);
        return true;
      }
      if (reply == null) return false;
      if (op == 8) {
        boolean ok = data.readInt() == SOURCE && transport(1);
        reply.writeNoException();
        reply.writeInt(ok ? 1 : 0);
        return true;
      }
      if (op >= 41 && op <= 44) {
        data.readInt();
        int screen = data.readInt();
        data.readStrongBinder();
        if (screen != 0) {
          reply.writeNoException();
          reply.writeInt(0);
          return true;
        }
        op -= 40;
      }
      if (op >= 1 && op <= 4) {
        reply.writeNoException();
        reply.writeInt(transport(op) ? 1 : 0);
        return true;
      }
      if (op < 10 || op > 14) return false;
      reply.writeNoException();
      switch (op) {
        case 10:
          reply.writeStrongBinder(callback(MEDIA + "IMusicPlaybackInfo", this::readInfo));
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
          reply.writeInt(-1);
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
          if (field >= 39 && data.readInt() != 0) {
            reply.writeInt(0);
            break;
          }
          reply.writeInt(1);
          open.writeToParcel(reply, 0);
          break;
        case 2:
          reply.writeString(v.title);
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
          reply.writeInt(v.id.isEmpty() ? 3 : (v.playing ? 1 : 0));
          break;
        case 12:
          reply.writeString(v.lrc);
          EventLog.log("OEM", "车机查询歌词，长度 " + v.lrc.length());
          break;
        case 16:
          reply.writeInt(v.cover == null ? 0 : 1);
          if (v.cover != null) v.cover.writeToParcel(reply, 0);
          break;
        case 24:
          reply.writeString(v.id);
          break;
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
          reply.writeInt(-1);
          break;
        case 37:
          reply.writeString("SONG");
          break;
        case 42:
          reply.writeLong(v.elapsed());
          break;
        case 47:
          reply.writeInt(7);
          break;
        case 52:
          reply.writeString("{}");
          break;
        case 5:
        case 6:
        case 14:
        case 26:
        case 30:
        case 35:
        case 38:
        case 45:
        case 46:
        case 54:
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
        for (int i = 0; i < VOICE.length; i++)
          if (semantic == VOICE[i]) {
            EventLog.log("VR", "收到语音指令 " + semantic);
            if (i < 4) {
              transport(i + 1);
              return;
            }
            final long id = ++nextVoice;
            pendingOwner = this;
            pendingVoice = id;
            if (!q.optString("chosenContentId", "").isEmpty() || q.optInt("userSelect", 0) == 1) {
              finishSearch(id, "请直接说出歌名");
              return;
            }
            String title = q.optString("titleName", "").trim();
            String artist = q.optString("artistName", "").trim();
            String album = q.optString("albumName", "").trim();
            String term = q.optString("searchQuery", "").trim();
            if (term.isEmpty())
              term = !title.isEmpty() ? title : !artist.isEmpty() ? artist : album;
            if (term.isEmpty() || term.length() > 160) {
              finishSearch(id, "请说出歌名或歌手");
              return;
            }
            Bundle argsBundle = new Bundle();
            argsBundle.putLong(REQUEST, id);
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
            worker.postDelayed(() -> finishSearch(id, "暂未确认播放，请查看飞牛音乐"), 18000);
            return;
          }
      } catch (Exception ignored) {
        EventLog.log("VR", "未识别的语音参数");
      }
    }
  }
}
