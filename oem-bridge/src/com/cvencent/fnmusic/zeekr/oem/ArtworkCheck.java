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
  // Some sessions supply only a path to an already downloaded image. Never
  // forward the original URI, open a network URL or read outside the app cache.
  Bitmap cached(Context ctx,String value){
    if(value==null || value.isEmpty() || value.length()>4096)return null;
    try{
      android.net.Uri uri=android.net.Uri.parse(value);
      if(uri.getScheme()!=null && !"file".equals(uri.getScheme()))return null;
      String path=uri.getPath();
      if(path==null || !path.startsWith("/"))return null;
      java.io.File f=new java.io.File(path).getCanonicalFile();
      String root=ctx.getCacheDir().getCanonicalPath()+java.io.File.separator;
      if(!f.getPath().startsWith(root) || f.getPath().startsWith(root+"oem-artwork/") || !f.isFile() || f.length()>16*1024*1024)return null;
      BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
      BitmapFactory.decodeFile(f.getPath(),opts);
      if(opts.outWidth<8 || opts.outHeight<8 || opts.outWidth>16384 || opts.outHeight>16384)return null;
      opts.inJustDecodeBounds=false;opts.inSampleSize=1;
      while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>1024)opts.inSampleSize*=2;
      Bitmap decoded=BitmapFactory.decodeFile(f.getPath(),opts);
      if(usable(ctx,decoded))return decoded;
      if(decoded!=null)decoded.recycle();
    }catch(IOException | RuntimeException unavailable){ /* The official cache can be evicted. */ }
    return null;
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
