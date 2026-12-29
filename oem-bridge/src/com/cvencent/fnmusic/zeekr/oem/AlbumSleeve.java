package com.cvencent.fnmusic.zeekr.oem;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.Build;
import android.view.*;
import android.widget.*;

/** A stationary jacket and a separately composited record. Only rotate the visible record. */
final class AlbumSleeve extends FrameLayout {
  final ImageView jacket;
  final Record record;
  boolean spinning;
  AlbumSleeve(Deck deck){
    super(deck.host);
    record=new Record(getContext());addView(record);
    jacket=new ImageView(getContext());jacket.setScaleType(ImageView.ScaleType.CENTER_CROP);
    jacket.setBackground(deck.round(0xff241921,14));jacket.setClipToOutline(true);jacket.setElevation(deck.dp(5));addView(jacket);
  }
  void art(Bitmap bmp){
    if(bmp==null)jacket.setImageDrawable(getContext().getApplicationInfo().loadIcon(getContext().getPackageManager()));
    else jacket.setImageBitmap(bmp);
    record.setVisibility(bmp==null?GONE:VISIBLE);
    requestLayout();
  }
  protected void onMeasure(int ws,int hs){
    int w=MeasureSpec.getSize(ws),h=MeasureSpec.getSize(hs);
    int edge=Math.min(h,record.getVisibility()==VISIBLE?Math.round(w/1.38f):w);
    int s=MeasureSpec.makeMeasureSpec(edge,MeasureSpec.EXACTLY);
    int r=MeasureSpec.makeMeasureSpec(Math.round(edge*.96f),MeasureSpec.EXACTLY);
    jacket.measure(s,s);record.measure(r,r);setMeasuredDimension(w,h);
  }
  protected void onLayout(boolean changed,int l,int t,int r,int b){
    int s=jacket.getMeasuredWidth(),v=record.getMeasuredWidth(),y=(getHeight()-s)/2;
    int x=record.getVisibility()==VISIBLE?0:(getWidth()-s)/2;
    jacket.layout(x,y,x+s,y+s);y=(getHeight()-v)/2;
    record.layout(getWidth()-v,y,getWidth(),y+v);
  }
  void motion(boolean enabled){
    enabled=enabled && record.getVisibility()==VISIBLE && isShown() && getWindowVisibility()==VISIBLE
        && (Build.VERSION.SDK_INT<26 || ValueAnimator.areAnimatorsEnabled());
    if(enabled==spinning)return;
    spinning=enabled;
    if(enabled){record.animate().rotationBy(360f).setDuration(24000).setInterpolator(new android.view.animation.LinearInterpolator()).withEndAction(()->{
      if(!spinning)return;
      record.setRotation(record.getRotation()%360f);spinning=false;motion(true);
    }).start();}else record.animate().cancel();
  }
  protected void onDetachedFromWindow(){motion(false);super.onDetachedFromWindow();}
  static final class Record extends View {
    final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    final SweepGradient sheen=new SweepGradient(0,0,new int[]{0xff101017,0xff474550,0xff1f1c24,0xff09090c,0xff24222b,0xff514e58,0xff141319,0xff101017},null);
    Record(Context c){super(c);}
    protected void onDraw(Canvas c){
      float radius=getWidth()*.5f;c.translate(radius,radius);c.scale(radius,radius);
      p.setStyle(Paint.Style.FILL);p.setShader(sheen);c.drawCircle(0,0,.99f,p);p.setShader(null);
      p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(.007f);p.setColor(0x58ffffff);c.drawCircle(0,0,.985f,p);
      for(int i=0;i<38;i++){
        p.setColor(i%6==0?0x70000000:0x22ffffff);p.setStrokeWidth(i%6==0?.012f:.003f);
        c.drawCircle(0,0,.38f+i*.015f,p);
      }
      p.setStyle(Paint.Style.FILL);p.setColor(0xffdf5267);c.drawCircle(0,0,.33f,p);
      p.setColor(0xff1d1721);c.drawCircle(0,0,.055f,p);p.setColor(0xfffbe9dd);c.drawCircle(.18f,0,.028f,p);
    }
  }
  // Downsample before applying two short box filters. Never blur a full-size texture per frame.
  static Bitmap ambient(Bitmap src){
    float ratio=80f/Math.max(src.getWidth(),src.getHeight());
    int w=Math.max(1,Math.round(src.getWidth()*ratio)),h=Math.max(1,Math.round(src.getHeight()*ratio));
    Bitmap small=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
    new Canvas(small).drawBitmap(src,null,new Rect(0,0,w,h),new Paint(Paint.FILTER_BITMAP_FLAG));
    int[] a=new int[w*h],b=new int[a.length];small.getPixels(a,0,w,0,0,w,h);
    for(int pass=0;pass<4;pass++){
      for(int i=0;i<h;i++)for(int j=0;j<w;j++){
        int red=0,green=0,blue=0;
        for(int k=-3;k<=3;k++){
          int color=a[i*w+Math.max(0,Math.min(w-1,j+k))];red+=Color.red(color);green+=Color.green(color);blue+=Color.blue(color);
        }
        b[j*h+i]=Color.rgb(red/7,green/7,blue/7);
      }
      int[] t=a;a=b;b=t;int swap=w;w=h;h=swap;
    }
    small.setPixels(a,0,w,0,0,w,h);return small;
  }
}
