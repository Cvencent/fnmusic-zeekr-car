package com.cvencent.fnmusic.zeekr.oem;

import android.view.View;

/** Scale only this Flutter surface. Touch coordinates and Android insets stay in pixels. */
public final class CarViewport {
  private CarViewport() {}

  public static float density(View view, float system) {
    return fit(view.getWidth(), view.getHeight(), system);
  }

  static float fit(int width, int height, float system) {
    if (width <= 0 || height <= 0 || system <= 0) return system;
    // Keep the full login column and enough vertical space for the stock controls.
    // Recompute from the view on resize, never from previously adjusted metrics.
    // A wide home has a carousel above recent songs and a floating dock below.
    // The portrait host column needs room for the detail header, three complete
    // track rows and the floating player, even before a session is connected.
    float target = Math.min(width / 400f, height / (width > height ? 640f : 860f));
    return Math.max(system, Math.min(4f, target));
  }
}
