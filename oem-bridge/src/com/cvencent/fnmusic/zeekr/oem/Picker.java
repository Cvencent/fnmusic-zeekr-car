package com.cvencent.fnmusic.zeekr.oem;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import java.util.ArrayList;

/** Speech results stay separate from Flutter activity results. */
public final class Picker extends Activity {
  static void voice(Activity host) {
    host.startActivity(new Intent(host, Picker.class));
  }
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    if (saved != null) return;
    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN").putExtra(RecognizerIntent.EXTRA_PROMPT, "请说歌名、歌手或播放指令");
    try { startActivityForResult(i, 1); }
    catch (RuntimeException e) { OemBridge.live.toast("系统未提供语音识别，请用车机语音或曲库搜索"); finish(); }
  }
  protected void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    finish();
    if (code != 1 || result != RESULT_OK || data == null) return;
    ArrayList<String> words = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
    if (words != null && !words.isEmpty()) OemBridge.live.search(words.get(0), new Bundle());
  }
}
