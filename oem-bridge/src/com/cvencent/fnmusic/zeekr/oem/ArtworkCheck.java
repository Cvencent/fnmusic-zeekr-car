package com.cvencent.fnmusic.zeekr.oem;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;

/** Compare against the host's own placeholder assets, never against genre or colour heuristics. IO thread only. */
final class ArtworkCheck {
  private final ArrayList<int[]> stock=new ArrayList<>();
  private boolean loaded;
  private static final int SIZE=24;
  private static int[] pixels(Bitmap source){
    Bitmap soft=source;
    if(Build.VERSION.SDK_INT>=26 && source.getConfig()==Bitmap.Config.HARDWARE)
      soft=source.copy(Bitmap.Config.ARGB_8888,false);
    if(soft==null)return null;
    Bitmap sample=Bitmap.createBitmap(SIZE,SIZE,Bitmap.Config.ARGB_8888);
    try{
      new Canvas(sample).drawBitmap(soft,null,new Rect(0,0,SIZE,SIZE),new Paint(Paint.FILTER_BITMAP_FLAG));
      int[] out=new int[SIZE*SIZE];sample.getPixels(out,0,SIZE,0,0,SIZE,SIZE);return out;
    }finally{sample.recycle();if(soft!=source)soft.recycle();}
  }
  private void load(Context ctx){
    if(loaded)return;
    loaded=true;
    for(String path:new String[]{"player/player_empty_icon.png","logo/fn_music_logo.png"}){
      try(InputStream stream=ctx.getAssets().open("flutter_assets/packages/trim_music/assets/images/"+path)){
        Bitmap icon=BitmapFactory.decodeStream(stream);
        if(icon==null)continue;
        try{int[] data=pixels(icon);if(data!=null)stock.add(data);}finally{icon.recycle();}
      }catch(IOException | RuntimeException unavailable){/* Other host builds can omit a reference. */}
    }
  }
  boolean usable(Context ctx,Bitmap image){
    if(image==null || image.isRecycled() || image.getWidth()<8 || image.getHeight()<8)return false;
    try{
      load(ctx);
      int[] data=pixels(image);if(data==null)return false;
      int visible=0;for(int c:data)if(Color.alpha(c)>32)visible++;
      if(visible<data.length/20)return false;
      for(int[] ref:stock){
        int diff=0,outliers=0;
        for(int i=0;i<data.length;i++){
          int a=data[i],b=ref[i];
          int error=Math.abs(Color.red(a)-Color.red(b))+Math.abs(Color.green(a)-Color.green(b))+
              Math.abs(Color.blue(a)-Color.blue(b))+Math.abs(Color.alpha(a)-Color.alpha(b));
          diff+=error;if(error>95)outliers++;
        }
        if(diff<=data.length*25 && outliers<=data.length/16)return false;
      }
      return true;
    }catch(RuntimeException unavailable){return false;}
  }
}
