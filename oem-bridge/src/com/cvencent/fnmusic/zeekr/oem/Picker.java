package com.cvencent.fnmusic.zeekr.oem;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import java.io.*;
import java.util.*;

/** Private result receiver keeps file and speech requests separate from Flutter plugins. */
public final class Picker extends Activity {
  static void open(Activity host, boolean voice) {
    host.startActivity(new Intent(host, Picker.class).putExtra("voice", voice).putExtra("song", OemBridge.live.id));
  }
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    if (saved != null) return;
    boolean voice = getIntent().getBooleanExtra("voice", false);
    Intent i = voice ? new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN").putExtra(RecognizerIntent.EXTRA_PROMPT, "请说歌名、歌手或播放指令")
        : new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
    try { startActivityForResult(i, voice ? 1 : 2); }
    catch (RuntimeException e) { OemBridge.live.toast(voice ? "系统未提供语音识别，请用车机语音或曲库搜索" : "系统未提供文件选择器"); finish(); }
  }
  protected void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    finish();
    if (result != RESULT_OK || data == null) return;
    OemBridge b = OemBridge.live;
    if (code == 1) {
      ArrayList<String> words = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
      if (words != null && !words.isEmpty()) b.search(words.get(0), new Bundle());
    } else if (code == 2 && data.getData() != null && "content".equals(data.getData().getScheme())) {
      final String song = getIntent().getStringExtra("song");
      b.io.execute(() -> {
        try (InputStream in = b.ctx.getContentResolver().openInputStream(data.getData())) {
          ByteArrayOutputStream buf = new ByteArrayOutputStream();
          byte[] chunk = new byte[4096]; int count;
          while ((count = in.read(chunk)) > 0) {
            if (buf.size() + count > 131072) throw new IOException();
            buf.write(chunk, 0, count);
          }
          String text = buf.toString("UTF-8").replace("\ufeff", "");
          b.main.post(() -> {
            if (b.id.isEmpty() || !b.id.equals(song)) { b.toast("歌曲已切换，请重新选择"); return; }
            if (text.trim().isEmpty() || !b.setLyrics(text)) b.toast("请选择带时间标签的 UTF-8 歌词");
            else { b.publish(); b.toast("已为当前歌曲载入歌词"); }
          });
        } catch (Exception e) { b.main.post(() -> b.toast("无法读取歌词，请检查文件格式和大小")); }
      });
    }
  }
}
