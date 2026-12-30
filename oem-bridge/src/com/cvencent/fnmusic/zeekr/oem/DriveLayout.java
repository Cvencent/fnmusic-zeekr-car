package com.cvencent.fnmusic.zeekr.oem;

/** Geometry in window pixels, independent of the official page's devicePixelRatio. */
final class DriveLayout {
  private DriveLayout() {}
  static final boolean DEFAULT_OFFICIAL = false;

  static float scale(float density,int width,int height){
    // Some head units report mdpi even at 2560x1600. Limit by the shorter
    // available dimension so split windows retain all navigation and controls.
    return Math.max(density,Math.min(width/1040f,height/530f));
  }

  static int libraryWidth(int width,int height,float scale){
    return Math.min(Math.round(width*.48f),Math.round(Math.max(400*scale,Math.min(540*scale,height*.66f))));
  }
}
