package com.cvencent.fnmusic.zeekr.car.media;

import android.media.MediaMetadata;
import android.media.session.*;
import android.os.*;
import com.cvencent.fnmusic.zeekr.car.fnos.Track;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.json.JSONObject;

/**
 * In-process responder for the application's optional media transport. Never installed as a system
 * service.
 */
public final class MediaContractChecks {
  private static final String MEDIA = "com.zeekr.sdk.mediacenter.";
  private static final String SUPPORT = "com.zeekr.sdk.base.internal.IZeekrSupportService";
  private final IBinder token = new Binder();
  private volatile IBinder control, voice, info;
  private final CompletableFuture<String> result = new CompletableFuture<>();
  private final CompletableFuture<Boolean> vr = new CompletableFuture<>();
  private volatile boolean hasCaption, hasSource;

  public void install() {
    CarMediaLink.connector = target -> target.attach(android.os.Process.myUid(), router);
  }

  private static void check(boolean ok, String label) {
    if (!ok) throw new AssertionError(label);
  }

  private static Parcel invoke(IBinder endpoint, int code, Consumer<Parcel> writer)
      throws RemoteException {
    Parcel in = Parcel.obtain(), out = Parcel.obtain();
    try {
      in.writeInterfaceToken(endpoint.getInterfaceDescriptor());
      writer.accept(in);
      check(endpoint.transact(code, in, out, 0), "callback " + code);
      out.readException();
      return out;
    } finally {
      in.recycle();
    }
  }

  private static String field(IBinder data, int id) throws RemoteException {
    Parcel p = invoke(data, id, d -> {});
    try {
      return p.readString();
    } finally {
      p.recycle();
    }
  }

  private static IBinder bind(IBinder data, int id) throws RemoteException {
    Parcel p = invoke(data, id, d -> {});
    try {
      return p.readStrongBinder();
    } finally {
      p.recycle();
    }
  }

  private final Binder endpoint =
      new Binder() {
        {
          attachInterface(null, MEDIA + "IMediaCenterSvc");
        }

        @Override
        protected boolean onTransact(int op, Parcel in, Parcel out, int flags)
            throws RemoteException {
          in.enforceInterface(MEDIA + "IMediaCenterSvc");
          check(in.readStrongBinder() == token, "missing source token");
          out.writeNoException();
          switch (op) {
            case 5:
              out.writeInt(1);
              break;
            case 7:
              info = in.readStrongBinder();
              if (field(info, 12).contains("[00:00")) hasCaption = true;
              out.writeInt(1);
              break;
            case 8:
              hasSource = in.createIntArray()[0] == 6;
              break;
            case 9:
              check(in.readInt() == 6, "source type");
              break;
            case 11:
              check(in.readLong() >= 0, "progress");
              break;
            default:
              return false;
          }
          return true;
        }
      };
  private final Binder router =
      new Binder() {
        {
          attachInterface(null, SUPPORT);
        }

        @Override
        protected boolean onTransact(int op, Parcel in, Parcel out, int flags)
            throws RemoteException {
          check(op == 3, "transport");
          in.enforceInterface(SUPPORT);
          check(in.readInt() == 1, "envelope");
          check(
              "mediacenter".equals(in.readString())
                  && "ZeekrMediaCenterAPI".equals(in.readString()),
              "channel");
          String method = in.readString();
          byte[] bytes = in.createByteArray();
          in.createByteArray();
          IBinder cb = in.readStrongBinder();
          try {
            switch (method) {
              case "mediaCenterRegisterMusicNew":
                check(
                    new String(bytes, StandardCharsets.UTF_8)
                        .contains("com.cvencent.fnmusic.zeekr.car"),
                    "identity");
                control = bind(cb, 2);
                invoke(bind(cb, 1), 1, p -> p.writeStrongBinder(token)).recycle();
                break;
              case "mediaCenterUpdateMediaContentNew":
                check(bind(cb, 1) == token, "token round trip");
                invoke(cb, 2, p -> p.writeStrongBinder(endpoint)).recycle();
                break;
              case "registerEx":
                voice = cb;
                break;
              case "declareVrSemanticsCapability":
                check(cb == token, "VR lease");
                JSONObject msg = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                check(
                    msg.getJSONObject("vrChannelInfo").getInt("channelDataType") == 0
                        && msg.getJSONArray("semanticsTypes").length() >= 4,
                    "VR fields");
                vr.complete(true);
                break;
              case "sendVrTtsActionResult":
                check(cb == token, "reply lease");
                result.complete(
                    new JSONObject(new String(bytes, StandardCharsets.UTF_8)).getString("msg"));
                break;
              default:
                return false;
            }
            out.writeNoException();
            out.writeInt(1);
            out.writeInt(200);
            return true;
          } catch (org.json.JSONException e) {
            throw new AssertionError("reply JSON");
          }
        }
      };

  public void verifyLyrics(Track local, String expected) throws RemoteException {
    check(info != null && local.guid.equals(field(info, 24)), "current OEM track");
    check(!expected.isEmpty() && expected.equals(field(info, 12)), "current OEM lyrics");
  }

  public void verify(MediaController controller, Track local) throws Exception {
    check(vr.get(8, TimeUnit.SECONDS) && hasSource && hasCaption, "VR registration or test LRC");
    JSONObject q =
        new JSONObject()
            .put("semantic", 67108872)
            .put("playUseScreen", 0)
            .put("titleName", local.title)
            .put("artistName", local.artist);
    invoke(
            voice,
            1,
            p -> {
              p.writeInt(2);
              p.writeString("voice");
              p.writeString(q.toString());
              p.writeStrongBinder(null);
            })
        .recycle();
    check(result.get(25, TimeUnit.SECONDS).contains(local.title), "confirmed voice response");
    check(controller.getPlaybackState().getState() == PlaybackState.STATE_PLAYING, "player state");
    check(
        local.guid.equals(controller.getMetadata().getString(MediaMetadata.METADATA_KEY_MEDIA_ID)),
        "voice selection");
    check(local.title.equals(field(info, 2)) && local.artist.equals(field(info, 3)), "car fields");
    Parcel ack = invoke(control, 2, p -> {});
    try {
      check(ack.readInt() == 1, "pause accepted");
    } finally {
      ack.recycle();
    }
  }
}
