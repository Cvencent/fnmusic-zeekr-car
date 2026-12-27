package com.cvencent.fnmusic.zeekr.car;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import com.cvencent.fnmusic.zeekr.car.config.ConnectionConfig;
import com.cvencent.fnmusic.zeekr.car.fnos.FnApi;
import com.cvencent.fnmusic.zeekr.car.fnos.LrcParser;
import com.cvencent.fnmusic.zeekr.car.fnos.Track;
import com.cvencent.fnmusic.zeekr.car.media.MediaContractChecks;
import com.cvencent.fnmusic.zeekr.car.playback.VoiceQueryChecks;
import com.cvencent.fnmusic.zeekr.car.playback.ZeekrPlaybackService;
import com.cvencent.fnmusic.zeekr.car.ui.MainActivity;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;

/**
 * Only runs against a dedicated Android test device. No credentials, track names or lyrics in
 * results.
 */
public final class PlaybackChecks extends Instrumentation {
  private Bundle args;
  private final StringBuilder summary = new StringBuilder();
  private final Handler main = new Handler(Looper.getMainLooper());
  private MediaBrowser browser;
  private MediaController controller;

  @Override
  public void onCreate(Bundle arguments) {
    args = arguments;
    start();
  }

  private void ok(String label) {
    summary.append(label).append(" PASS\n");
  }

  private void require(boolean b, String name) {
    if (!b) throw new AssertionError(name);
  }

  private void expect(String label, Predicate<PlaybackState> f) throws Exception {
    CountDownLatch done = new CountDownLatch(1);
    MediaController.Callback cb =
        new MediaController.Callback() {
          @Override
          public void onPlaybackStateChanged(PlaybackState state) {
            if (state != null && f.test(state)) done.countDown();
          }
        };
    controller.registerCallback(cb, main);
    try {
      PlaybackState current = controller.getPlaybackState();
      if (current == null || !f.test(current))
        require(done.await(30, TimeUnit.SECONDS), label + " timed out");
      ok(label);
    } finally {
      controller.unregisterCallback(cb);
    }
  }

  private List<MediaBrowser.MediaItem> rows(String key) throws Exception {
    CompletableFuture<List<MediaBrowser.MediaItem>> future = new CompletableFuture<>();
    runOnMainSync(
        () ->
            browser.subscribe(
                key,
                new MediaBrowser.SubscriptionCallback() {
                  @Override
                  public void onChildrenLoaded(String id, List<MediaBrowser.MediaItem> list) {
                    future.complete(list);
                  }

                  @Override
                  public void onError(String id) {
                    future.completeExceptionally(new AssertionError("browse failure"));
                  }
                }));
    List<MediaBrowser.MediaItem> list = future.get(30, TimeUnit.SECONDS);
    runOnMainSync(() -> browser.unsubscribe(key));
    return list;
  }

  private void browseAndPlay(String category, boolean offline) throws Exception {
    List<MediaBrowser.MediaItem> items = rows(category);
    require(items.size() >= 2, "need 2 tracks");
    controller.getTransportControls().playFromMediaId(items.get(0).getMediaId(), null);
    expect(
        category + " decode+clock",
        s ->
            s.getState() == PlaybackState.STATE_PLAYING
                && s.getPosition() > 1300
                && s.getActiveQueueItemId() == 0);
    require(controller.getQueue().size() >= 2, "queue");
    require(
        items
            .get(0)
            .getDescription()
            .getTitle()
            .toString()
            .equals(controller.getMetadata().getString(MediaMetadata.METADATA_KEY_TITLE)),
        "wrong title");
    ok(category + " title+queue");
    controller.getTransportControls().skipToNext();
    expect(
        category + " next",
        s ->
            s.getActiveQueueItemId() == 1
                && s.getState() == PlaybackState.STATE_PLAYING
                && s.getPosition() > 700);
    controller.getTransportControls().pause();
    expect(category + " pause", s -> s.getState() == PlaybackState.STATE_PAUSED);
    controller.getTransportControls().play();
    expect(category + " resume", s -> s.getState() == PlaybackState.STATE_PLAYING);
    controller.getTransportControls().skipToPrevious();
    expect(
        category + " previous",
        s ->
            s.getState() == PlaybackState.STATE_PLAYING
                && s.getActiveQueueItemId() == 0
                && s.getPosition() > 1300);
    controller.getTransportControls().pause();
    expect(category + " pause again", s -> s.getState() == PlaybackState.STATE_PAUSED);
    if (offline) {
      require(
          controller.getMetadata().getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) != null,
          "bitmap");
      require(!controller.getExtras().getString("line", "").isEmpty(), "captions");
      ok("cover+timed captions");
    }
  }

  private void verifyNasMedia(FnApi api, List<Track> tracks, MediaContractChecks harness)
      throws Exception {
    int timed = 0, originals = 0;
    for (int i = 0; i < 2; i++) {
      Track t = tracks.get(i);
      if (i == 1) {
        controller.getTransportControls().skipToNext();
        expect("switch NAS track", s -> s.getState() == PlaybackState.STATE_PLAYING
            && s.getActiveQueueItemId() == 1 && s.getPosition() > 1300);
        controller.getTransportControls().pause();
        expect("pause for timed seek", s -> s.getState() == PlaybackState.STATE_PAUSED);
      }
      require(t.guid.equals(controller.getMetadata().getString(MediaMetadata.METADATA_KEY_MEDIA_ID)),
          "selected NAS track");
      String lrc = api.lyricText(t.guid);
      List<LrcParser.Line> lines = LrcParser.parse(lrc);
      summary.append("NAS sample ").append(i + 1).append(" timed lines=").append(lines.size())
          .append(" first ms=").append(lines.isEmpty() ? -1 : lines.get(0).timeMs)
          .append(" paused ms=").append(controller.getPlaybackState().getPosition()).append('\n');
      byte[] original = t.coverId.isEmpty() ? null : api.coverBytes(t.coverId);
      if (original != null) {
        MediaMetadata m = controller.getMetadata();
        String url = m.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI);
        require(url != null && m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) != null,
            "decoded cover and URI");
        try (java.io.InputStream input = getTargetContext().getContentResolver()
            .openInputStream(android.net.Uri.parse(url))) {
          java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
          byte[] buffer = new byte[8192];
          for (int n; (n = input.read(buffer)) >= 0; ) bytes.write(buffer, 0, n);
          require(Arrays.equals(original, bytes.toByteArray()), "cached cover differs from NAS");
        }
        originals++;
        ok("decoded cover and exact NAS image bytes");
      } else summary.append("SKIP no NAS cover for this sample\n");
      if (lines.size() < 2) {
        summary.append("SKIP no usable two-line timeline for this sample\n");
        continue;
      }
      int verified = 0;
      String previous = controller.getExtras().getString("line", "");
      long duration = controller.getMetadata().getLong(MediaMetadata.METADATA_KEY_DURATION);
      for (int k = 0; k + 1 < lines.size() && verified < 2; k++) {
        LrcParser.Line start = lines.get(k);
        long end = Math.min(duration, lines.get(k + 1).timeMs);
        if (end - start.timeMs < 2200 || previous.equals(start.text)) continue;
        long target = (start.timeMs + end) / 2;
        if (Math.abs(controller.getPlaybackState().getPosition() - target) < 1000) continue;
        CompletableFuture<Boolean> hit = new CompletableFuture<>();
        MediaController.Callback callback = new MediaController.Callback() {
          @Override public void onExtrasChanged(Bundle b) {
            if (b != null && start.text.equals(b.getString("line"))) hit.complete(true);
          }
        };
        controller.registerCallback(callback, main);
        try {
          controller.getTransportControls().seekTo(target);
          expect("timed seek " + target, s -> s.getState() == PlaybackState.STATE_PAUSED
              && Math.abs(s.getPosition() - target) < 850);
          if (!start.text.equals(controller.getExtras().getString("line"))) hit.get(8, TimeUnit.SECONDS);
          require(start.text.equals(controller.getExtras().getString("line")), "wrong current line");
          harness.verifyLyrics(t, lrc);
          ok("NAS line and OEM timeline match");
          previous = start.text;
          verified++;
        } finally {
          controller.unregisterCallback(callback);
        }
      }
      require(verified == 2, "two distinct timed positions required");
      timed++;
    }
    summary.append("NAS verified timelines=").append(timed).append(" original covers=")
        .append(originals).append('\n');
    if ("true".equals(args.getString("requireLyrics"))) require(timed > 0, "no NAS LRC verified");
  }

  private void checkFocus(Context ctx) throws Exception {
    android.media.AudioManager audio = ctx.getSystemService(android.media.AudioManager.class);
    android.media.AudioFocusRequest guidance = new android.media.AudioFocusRequest.Builder(
        android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(new android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setOnAudioFocusChangeListener(change -> {}, main).build();
    controller.getTransportControls().play();
    expect("playing before focus change", s -> s.getState() == PlaybackState.STATE_PLAYING);
    try {
      require(audio.requestAudioFocus(guidance) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED,
          "test navigation focus denied");
      expect("transient focus pauses player", s -> s.getState() == PlaybackState.STATE_PAUSED);
    } finally {
      audio.abandonAudioFocusRequest(guidance);
    }
    expect("restored focus resumes player", s -> s.getState() == PlaybackState.STATE_PLAYING);
    controller.getTransportControls().pause();
    expect("manual pause after focus", s -> s.getState() == PlaybackState.STATE_PAUSED);
  }

  private void rapidVoice(Track first, Track last) throws Exception {
    MediaController.TransportControls controls = controller.getTransportControls();
    controls.playFromSearch("播放" + first.artist + "的" + first.title, null);
    controls.playFromSearch("播放" + last.artist + "的" + last.title, null);
    expect("latest of two voice requests wins", s -> s.getState() == PlaybackState.STATE_PLAYING
        && s.getPosition() > 2400 && last.guid.equals(
            controller.getMetadata().getString(MediaMetadata.METADATA_KEY_MEDIA_ID)));
    controls.pause();
    expect("rapid voice pause", s -> s.getState() == PlaybackState.STATE_PAUSED);
  }

  private void testSpeechButton(Activity activity, Track t) throws Exception {
    android.view.View button = activity.getWindow().getDecorView().findViewWithTag("speech");
    if (button == null) {
      summary.append("SKIP no system recognizer installed\n");
      return;
    }
    // Return a canned recognition result locally. No actual audio capture or recognition service.
    Intent data = new Intent().putStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS,
        new ArrayList<>(Collections.singletonList("播放" + t.artist + "的" + t.title)));
    ActivityMonitor monitor = addMonitor(
        new android.content.IntentFilter(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH),
        new ActivityResult(Activity.RESULT_OK, data), true);
    try {
      runOnMainSync(button::performClick);
      require(monitor.getHits() == 1, "speech intent not intercepted");
      expect("manual speech button with simulated transcript", s -> s.getState() == PlaybackState.STATE_PLAYING
          && s.getPosition() > 1000 && t.guid.equals(
              controller.getMetadata().getString(MediaMetadata.METADATA_KEY_MEDIA_ID)));
      controller.getTransportControls().pause();
      expect("speech button pause", s -> s.getState() == PlaybackState.STATE_PAUSED);
    } finally {
      removeMonitor(monitor);
    }
  }

  private void sendVoice(Track t, boolean fields) throws Exception {
    Intent voice =
        new Intent("android.media.action.MEDIA_PLAY_FROM_SEARCH")
            .setPackage(getTargetContext().getPackageName())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    if (fields)
      voice
          .putExtra("android.intent.extra.title", t.title)
          .putExtra("android.intent.extra.artist", t.artist);
    else voice.putExtra("query", "播放" + t.artist + "的" + t.title);
    getTargetContext().startActivity(voice);
    expect(
        fields ? "structured Android voice request" : "spoken text Android voice request",
        s ->
            s.getState() == PlaybackState.STATE_PLAYING
                && s.getPosition() > 1000
                && controller.getMetadata() != null
                && t.guid.equals(
                    controller.getMetadata().getString(MediaMetadata.METADATA_KEY_MEDIA_ID)));
    controller.getTransportControls().pause();
    expect("voice pause", s -> s.getState() == PlaybackState.STATE_PAUSED);
  }

  @Override
  public void onStart() {
    Bundle result = new Bundle();
    int outcome = Activity.RESULT_CANCELED;
    try {
      Context ctx = getTargetContext();
      VoiceQueryChecks.run();
      ok("artist, duet, title variants, album and command matching");
      MediaContractChecks harness = new MediaContractChecks();
      harness.install();
      Activity activity =
          startActivitySync(
              new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      require(activity != null, "launch");
      ok("activity cold start");
      CompletableFuture<MediaController> connected = new CompletableFuture<>();
      runOnMainSync(
          () -> {
            browser =
                new MediaBrowser(
                    ctx,
                    new ComponentName(ctx, ZeekrPlaybackService.class),
                    new MediaBrowser.ConnectionCallback() {
                      @Override
                      public void onConnected() {
                        connected.complete(new MediaController(ctx, browser.getSessionToken()));
                      }

                      @Override
                      public void onConnectionFailed() {
                        connected.completeExceptionally(new AssertionError("no session"));
                      }
                    },
                    null);
            browser.connect();
          });
      controller = connected.get(15, TimeUnit.SECONDS);
      ok("Android MediaBrowser and MediaSession");
      browseAndPlay("test", true);
      checkFocus(ctx);
      if ("true".equals(args.getString("nas"))) {
        ConnectionConfig cfg = new ConnectionConfig(ctx);
        require(cfg.isConfigured() && !cfg.getToken().isEmpty(), "saved session required");
        ok("restored session");
        FnApi api = new FnApi(cfg);
        List<Track> local = api.browse("all", 1, 80);
        require(
            local.size() >= 2
                && !local.get(0).guid.startsWith("online:")
                && !local.get(1).guid.startsWith("online:"),
            "requires two NAS-local tracks");
        for (String key : new String[] {"favorites", "recent", "playlists"})
          ok(key + " count=" + rows(key).size());
        browseAndPlay("all", false);
        verifyNasMedia(api, local, harness);
        sendVoice(local.get(1), true);
        sendVoice(local.get(0), false);
        rapidVoice(local.get(0), local.get(1));
        testSpeechButton(activity, local.get(0));
        String name = controller.getMetadata().getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        controller.getTransportControls().playFromSearch("不存在的曲目_5df84f", null);
        CompletableFuture<Boolean> wrong = new CompletableFuture<>();
        MediaController.Callback listener =
            new MediaController.Callback() {
              @Override
              public void onExtrasChanged(Bundle b) {
                if (!b.getString("notice", "").isEmpty()) wrong.complete(true);
              }
            };
        controller.registerCallback(listener, main);
        if (controller.getExtras().getString("notice", "").isEmpty())
          wrong.get(32, TimeUnit.SECONDS);
        controller.unregisterCallback(listener);
        require(
            controller.getPlaybackState().getState() == PlaybackState.STATE_PAUSED
                && name.equals(
                    controller.getMetadata().getString(MediaMetadata.METADATA_KEY_MEDIA_ID)),
            "wrong song");
        ok("unmatched voice preserves selection");
        harness.verify(controller, local.get(1));
        ok("in-process OEM stand-in: registration, lyric, voice, metadata, result");
      }
      outcome = Activity.RESULT_OK;
    } catch (Throwable e) {
      summary
          .append("FAIL ")
          .append(e.getClass().getSimpleName())
          .append(" ")
          .append(e instanceof AssertionError ? e.getMessage() : "see test line")
          .append("\n");
      for (StackTraceElement s : e.getStackTrace())
        if (s.getClassName().startsWith("com.cvencent")) summary.append(s.toString()).append("\n");
    } finally {
      if (controller != null) controller.getTransportControls().stop();
      if (browser != null) runOnMainSync(() -> browser.disconnect());
      result.putString("stream", "\n" + summary.toString());
      finish(outcome, result);
    }
  }
}
