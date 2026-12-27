package com.cvencent.fnmusic.zeekr.car.media;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.net.Uri;
import android.text.TextUtils;
import androidx.core.content.FileProvider;
import com.cvencent.fnmusic.zeekr.car.fnos.FnApi;
import com.cvencent.fnmusic.zeekr.car.fnos.Track;
import com.cvencent.fnmusic.zeekr.car.ui.EventLog;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 封面本地化缓存。带 music-token Cookie 的远程封面 URL 无法直接交给车机媒体中心， 因此下载到应用私有缓存目录，再通过 OemArtworkProvider
 * (FileProvider) 提供 content:// URI。
 */
public final class ArtworkCache {
  private final Context context;
  private final FnApi api;
  private final File dir;
  private final Map<String, Uri> memory = new ConcurrentHashMap<>();

  public ArtworkCache(Context context, FnApi api) {
    this.context = context.getApplicationContext();
    this.api = api;
    this.dir = new File(this.context.getCacheDir(), "zeekr-artwork");
    if (!dir.exists() && !dir.mkdirs()) {
      EventLog.log("ART", "创建封面缓存目录失败: " + dir);
    }
  }

  public Uri getArtworkUri(Track track) {
    String key =
        (track == null)
            ? "__default__"
            : (!TextUtils.isEmpty(track.coverId) ? track.coverId : "track:" + track.guid);
    File file = new File(dir, FnApi.sha256Hex(key) + ".jpg");
    Uri cached = memory.get(key);
    if (cached != null && file.length() > 64) return cached;
    if (!file.exists() || file.length() < 64) {
      byte[] bytes = null;
      if (track != null && !TextUtils.isEmpty(track.coverId)) {
        try {
          bytes = api.coverBytes(track.coverId);
        } catch (Exception e) {
          EventLog.log("ART", "封面下载失败 · " + e.getClass().getSimpleName());
        }
      }
      if (bytes == null || bytes.length < 64) {
        bytes = fallbackArtwork(track == null ? "" : track.title);
      }
      try (FileOutputStream fos = new FileOutputStream(file)) {
        fos.write(bytes);
      } catch (Exception e) {
        EventLog.log("ART", "写入封面失败: " + e.getMessage());
        return null;
      }
    }
    Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".oem.artwork", file);
    memory.put(key, uri);
    return uri;
  }

  /** 当 NAS 无封面时生成一张可辨识的本地默认封面，保证仪表盘/HUD 不空白。 */
  private byte[] fallbackArtwork(String title) {
    Bitmap bmp = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888);
    Canvas c = new Canvas(bmp);
    c.drawColor(Color.rgb(24, 34, 56));
    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    p.setColor(Color.rgb(60, 130, 246));
    c.drawCircle(160, 130, 72, p);
    p.setColor(Color.WHITE);
    p.setTextAlign(Paint.Align.CENTER);
    p.setTextSize(56);
    c.drawText("♪", 160, 152, p);
    p.setTextSize(22);
    String t = TextUtils.isEmpty(title) ? "FnMusic" : title;
    if (t.length() > 14) t = t.substring(0, 14);
    c.drawText(t, 160, 255, p);
    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
    bmp.compress(Bitmap.CompressFormat.JPEG, 85, bos);
    bmp.recycle();
    return bos.toByteArray();
  }

  public Bitmap decode(Uri uri) {
    if (uri == null) return null;
    try (java.io.InputStream input = context.getContentResolver().openInputStream(uri)) {
      android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
      bounds.inJustDecodeBounds = true;
      android.graphics.BitmapFactory.decodeStream(input, null, bounds);
      if (bounds.outWidth <= 0
          || bounds.outHeight <= 0
          || Math.max(bounds.outWidth, bounds.outHeight) > 16000) return null;
      bounds.inJustDecodeBounds = false;
      bounds.inSampleSize = 1;
      while (Math.max(bounds.outWidth, bounds.outHeight) / bounds.inSampleSize > 320)
        bounds.inSampleSize *= 2;
      try (java.io.InputStream image = context.getContentResolver().openInputStream(uri)) {
        return android.graphics.BitmapFactory.decodeStream(image, null, bounds);
      }
    } catch (Exception e) {
      return null;
    }
  }
}
