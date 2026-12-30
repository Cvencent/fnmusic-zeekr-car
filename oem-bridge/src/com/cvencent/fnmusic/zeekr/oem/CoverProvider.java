package com.cvencent.fnmusic.zeekr.oem;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;
import androidx.core.content.FileProvider;
import com.cvencent.fnmusic.zeekr.car.media.CarMediaLink;
import java.io.FileNotFoundException;
import java.util.concurrent.atomic.AtomicInteger;

/** Non-exported FileProvider. A read grant covers one immutable image, never its directory. */
public final class CoverProvider extends FileProvider {
  private static volatile Uri current;
  private static volatile int recipients;
  private static final AtomicInteger externalOpens = new AtomicInteger();

  static void activate(Uri uri, int count) {
    externalOpens.set(0);
    recipients = count;
    current = uri;
  }

  static int share(Context ctx, Uri uri) {
    int recipients = 0;
    for (String pkg : CarMediaLink.coverReaders(ctx)) {
      try {
        ctx.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        recipients++;
      } catch (RuntimeException unavailable) {
        EventLog.log("封面", "系统未接受读取授权");
      }
    }
    return recipients;
  }

  static void retire(Context ctx, Uri uri) {
    if (uri.equals(current)) current = null;
    try { ctx.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
    catch (RuntimeException ignored) { /* An expired version stays unreadable. */ }
  }

  static String status(Uri uri) {
    return uri == null || !uri.equals(current) ? "未共享" : "已授权 " + recipients + " · 外部打开 " + externalOpens.get();
  }

  @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    if (!"r".equals(mode) || !uri.equals(current)) throw new FileNotFoundException("Inactive cover");
    ParcelFileDescriptor fd = super.openFile(uri, mode);
    if (Binder.getCallingUid() != android.os.Process.myUid() && uri.equals(current)) externalOpens.incrementAndGet();
    return fd;
  }
}
