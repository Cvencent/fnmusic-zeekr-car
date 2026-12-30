package com.cvencent.fnmusic.zeekr.oem;

/** Plain JVM regression checks. Height excludes the climate strip and status bar. */
public final class DriveLayoutChecks {
  private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
  public static void main(String[] args){
    check(!DriveLayout.DEFAULT_OFFICIAL,"new and untouched installs use driver controls");
    for(int height:new int[]{1080,1440}){
      float host=CarViewport.fit(Math.round(height*.66f),height,1.25f);
      check(Math.round((530+3*64+100)*host)<=height,"three rows above restored mini-player");
    }
    check(CarViewport.fit(1920,1080,1.25f)==1080/640f,"preserve full-width host density");
    check(CarViewport.fit(713,1080,2f)==2f,"keep the density floor");
    for(int[] size:new int[][]{{2560,1360},{1920,900},{1280,590},{3840,1820}}){
      int width=size[0],height=size[1];
      float scale=DriveLayout.scale(1,width,height);
      check(width/scale>=1039 && height/scale>=529,"preserve both layout axes");
      check(Math.round(19*scale)>=width/62,"readable song title");
      check(Math.round(61*scale)>=width/20,"large play target");
      int left=DriveLayout.libraryWidth(width,height,scale);
      check(left>=Math.round(400*scale) && left<=Math.round(width*.48f),"login and player columns");
    }
    for(int[] grid:new int[][]{{272,4,77,114,3},{273,5,77,114,3},{326,4,77,114,4},
        {208,7,64,108,3},{483,5,137,203,3},{641,6,176,260,3},{151,2,77,114,1}}){
      int room=grid[0],rows=grid[1],minimum=grid[2],maximum=grid[3],visible=grid[4];
      for(int first=0;first+visible<=rows;first++){
        int used=0;
        for(int i=first;i<first+visible;i++){
          int height=DriveLayout.rowHeight(room,rows,minimum,maximum,i);
          check(height>=minimum,"retain tap target");used+=height;
        }
        check(used==room,"complete rows at both scroll limits");
      }
    }
    check(DriveLayout.rowHeight(0,4,0,0,0)==0,"unmeasured grid during stock EVA search");
    check(DriveLayout.rowHeight(360,1,77,114,0)==114,"single result stays compact");
    check(DriveLayout.rowHeight(55,4,77,114,0)==77,"short window retains scrolling");
    check(DriveLayout.scale(1,960,900)==1,"split width");
    check(DriveLayout.scale(1,2560,500)==1,"short window");
    check(DriveLayout.scale(2,1280,720)==2,"respect system density");
    check(DriveLayout.libraryWidth(720,480,1)==346,"narrow split cap");
  }
}
