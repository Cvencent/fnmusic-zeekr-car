package com.cvencent.fnmusic.zeekr.car.media;

import android.net.Uri;
import android.os.ParcelFileDescriptor;
import androidx.core.content.FileProvider;
import com.cvencent.fnmusic.zeekr.car.ui.EventLog;
import java.io.FileNotFoundException;

/** Private provider. Each client can read only the individual artwork URI we granted. */
public final class OemArtworkProvider extends FileProvider {
  @Override
  public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
    if (!"r".equals(mode)) throw new FileNotFoundException("Read only");
    ParcelFileDescriptor fd = super.openFile(uri, mode);
    int uid = android.os.Binder.getCallingUid();
    if (uid != android.os.Process.myUid()) EventLog.log("ART", "外部读取封面 UID " + uid);
    return fd;
  }
}
