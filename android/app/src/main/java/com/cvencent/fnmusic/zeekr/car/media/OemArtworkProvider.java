package com.cvencent.fnmusic.zeekr.car.media;

import android.database.Cursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;

import androidx.core.content.FileProvider;

import com.cvencent.fnmusic.zeekr.car.ui.EventLog;

import java.io.FileNotFoundException;

/**
 * 对齐 Apple Music 样本中的 icu.itdog.amcompat.OemArtworkProvider：
 * 向车机媒体中心暴露本地缓存封面，同时记录访问日志供实车验收。
 */
public class OemArtworkProvider extends FileProvider {
    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        EventLog.log("OEM-ART", "媒体中心读取封面 " + uri.getLastPathSegment());
        return super.openFile(uri, mode);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        EventLog.log("OEM-ART", "媒体中心查询封面 " + uri.getLastPathSegment());
        return super.query(uri, projection, selection, selectionArgs, sortOrder);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
                        String sortOrder, CancellationSignal cancellationSignal) {
        EventLog.log("OEM-ART", "媒体中心查询封面 " + uri.getLastPathSegment());
        return super.query(uri, projection, selection, selectionArgs, sortOrder, cancellationSignal);
    }
}
