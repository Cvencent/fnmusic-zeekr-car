package com.cvencent.fnmusic.zeekr.oem;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaControllerCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import android.util.Log;
import androidx.core.content.FileProvider;
import com.cvencent.fnmusic.zeekr.car.media.CarMediaLink;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;

/**
 * Injected into the official FN Music Android shell. It never replaces the Flutter UI, the FnID
 * login or the official audio engine; it only bridges the official MediaSession to the Zeekr media
 * center.
 */
public final class OemBridge {
  private static final String TAG = "FnZeekrOem";
  private static volatile OemBridge instance;

  private final Context ctx;
  private final Handler main = new Handler(Looper.getMainLooper());
  private volatile CarMediaLink link;
  private volatile MediaControllerCompat controller;
  private String lastId = "";
  private String lastTitle = "";
  private String lastArtist = "";
  private String lastAlbum = "";
  private long lastLength;
  private long lastPosition;
  private boolean lastPlaying;
  private long lastStamp;

  private OemBridge(Context context) {
    this.ctx = context.getApplicationContext();
  }

  /** Called from com.trim.music.App.onCreate. */
  public static void attach(Context context) {
    try {
      instance = new OemBridge(context);
      Log.i(TAG, "attach pkg=" + context.getPackageName());
    } catch (Throwable t) {
      Log.w(TAG, "attach failed", t);
    }
  }

  /** Called from com.ryanheise.audioservice.AudioService.onCreate. */
  public static void onAudioService(Object service) {
    OemBridge self = instance;
    if (self == null) return;
    try {
      Field field = service.getClass().getField("y");
      MediaSessionCompat session = (MediaSessionCompat) field.get(service);
      self.bind(session);
    } catch (Throwable t) {
      Log.w(TAG, "bind session failed", t);
    }
  }

  private void bind(MediaSessionCompat session) {
    if (session == null || link != null) return;
    MediaControllerCompat c = session.getController();
    if (c == null) {
      Log.w(TAG, "official MediaSession has no controller");
      return;
    }
    controller = c;
    try {
      Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
      int flags = PendingIntent.FLAG_UPDATE_CURRENT;
      if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_IMMUTABLE;
      PendingIntent open = PendingIntent.getActivity(ctx, 0, launch, flags);
      link = new CarMediaLink(ctx, c.getTransportControls(), open, msg -> Log.i(TAG, msg));
      link.start();
      Log.i(TAG, "bound official MediaSession");
      main.postDelayed(this::sync, 600);
    } catch (Throwable t) {
      Log.w(TAG, "bind bridge failed", t);
    }
  }

  private void sync() {
    MediaControllerCompat c = controller;
    CarMediaLink current = link;
    if (c == null || current == null) return;
    try {
      MediaMetadataCompat m = c.getMetadata();
      PlaybackStateCompat s = c.getPlaybackState();
      String id = m == null ? "" : str(m.getString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID));
      String title = m == null ? "" : str(m.getString(MediaMetadataCompat.METADATA_KEY_TITLE));
      String artist = m == null ? "" : str(m.getString(MediaMetadataCompat.METADATA_KEY_ARTIST));
      String album = m == null ? "" : str(m.getString(MediaMetadataCompat.METADATA_KEY_ALBUM));
      long duration = m == null ? 0 : m.getLong(MediaMetadataCompat.METADATA_KEY_DURATION);
      long position = s == null ? 0 : s.getPosition();
      boolean playing = s != null && s.getState() == PlaybackStateCompat.STATE_PLAYING;
      if (!id.equals(lastId)
          || !title.equals(lastTitle)
          || !artist.equals(lastArtist)
          || !album.equals(lastAlbum)
          || duration != lastLength
          || playing != lastPlaying
          || Math.abs(position - lastPosition) > 2500) {
        lastId = id;
        lastTitle = title;
        lastArtist = artist;
        lastAlbum = album;
        lastLength = duration;
        lastPosition = position;
        lastPlaying = playing;
        lastStamp = SystemClock.elapsedRealtime();
        current.update(
            new CarMediaLink.Info(
                id, title, artist, album, duration, position, playing, coverUri(m), ""));
        Log.i(
            TAG,
            "sync title=" + title + " artist=" + artist + " playing=" + playing
                + " pos=" + position + "/" + duration);
      }
    } catch (Throwable t) {
      Log.w(TAG, "sync failed", t);
    }
    main.postDelayed(this::sync, 600);
  }

  private Uri coverUri(MediaMetadataCompat m) {
    if (m == null) return null;
    try {
      Bitmap art = m.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART);
      if (art == null) return null;
      File dir = new File(ctx.getCacheDir(), "oem-artwork");
      if (!dir.exists() && !dir.mkdirs()) return null;
      File file = new File(dir, "cover.png");
      try (FileOutputStream out = new FileOutputStream(file)) {
        if (!art.compress(Bitmap.CompressFormat.PNG, 100, out)) return null;
      }
      Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".oem.artwork", file);
      ctx.grantUriPermission("com.zeekr.mediacenter", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
      return uri;
    } catch (Throwable t) {
      return null;
    }
  }

  private static String str(String s) {
    return s == null ? "" : s;
  }
}
