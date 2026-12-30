package com.cvencent.fnmusic.zeekr.oem;

/** Plain JVM regression checks. Height excludes the climate strip and status bar. */
public final class DriveLayoutChecks {
  private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
  public static void main(String[] args){
    check(!DriveLayout.DEFAULT_OFFICIAL,"new and untouched installs use driver controls");
    for(int[] size:new int[][]{{2560,1360},{1920,900},{1280,590},{3840,1820}}){
      int width=size[0],height=size[1];
      float scale=DriveLayout.scale(1,width,height);
      check(width/scale>=1039 && height/scale>=529,"preserve both layout axes");
      check(Math.round(19*scale)>=width/62,"readable song title");
      check(Math.round(61*scale)>=width/20,"large play target");
      int left=DriveLayout.libraryWidth(width,height,scale);
      check(left>=Math.round(400*scale) && left<=Math.round(width*.48f),"login and player columns");
    }
    check(DriveLayout.scale(1,960,900)==1,"split width");
    check(DriveLayout.scale(1,2560,500)==1,"short window");
    check(DriveLayout.scale(2,1280,720)==2,"respect system density");
    check(DriveLayout.libraryWidth(720,480,1)==346,"narrow split cap");
  }
}
