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
  // Build once on the artwork worker. The player only needs to scale this texture.
  static Bitmap stage(Bitmap src){
    final int w=480,h=288;
    int[] pixels=new int[w*h];
    float[] hues=stageHues(src);
    Bitmap out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
    Canvas canvas=new Canvas(out);
    canvas.drawColor(Color.HSVToColor(new float[]{hues[0],.36f,.105f}));
    Paint paint=new Paint();
    // Let the spill reach the record rim, leaving the center-right lyrics in shadow.
    spill(canvas,paint,92,132,258,207,hues[0],.57f,.39f);
    spill(canvas,paint,153,99,132,105,hues[0],.56f,.55f);
    spill(canvas,paint,4,184,132,108,hues[1],.60f,.40f);
    spill(canvas,paint,394,-12,207,109,hues[2],.52f,.32f);
    spill(canvas,paint,264,292,201,77,hues[1],.49f,.22f);
    // Deterministic fine grain dithers the long ramps without flicker on reload.
    out.getPixels(pixels,0,w,0,0,w,h);
    int seed=1729;
    for(int y=0,i=0;y<h;y++){
      float dy=(y-134f)/157f;
      for(int x=0;x<w;x++,i++){
        float dx=(x-223f)/255f;
        float shade=1f-.20f*dx*dx-.26f*dy*dy;
        seed=seed*1664525+1013904223;
        float grain=(seed>>>24)/64f-1.5f;
        int c=pixels[i];
        pixels[i]=Color.rgb((int)(Color.red(c)*shade+grain),
            (int)(Color.green(c)*shade+grain),(int)(Color.blue(c)*shade+grain));
      }
    }
    out.setPixels(pixels,0,w,0,0,w,h);
    return out;
  }
  private static void spill(Canvas canvas,Paint paint,float x,float y,float rx,float ry,
                            float hue,float saturation,float value){
    int color=Color.HSVToColor(new float[]{hue,saturation,value});
    paint.setShader(new RadialGradient(0,0,1,new int[]{color,(color&0xffffff)|0x80000000,color&0xffffff},
        new float[]{0,.43f,1},Shader.TileMode.CLAMP));
    canvas.save();canvas.translate(x,y);canvas.scale(rx,ry);
    canvas.drawRect(-1,-1,1,1,paint);canvas.restore();
  }
  private static float[] stageHues(Bitmap src){
    final int n=48,bins=24;
    float[] hues={28f,9f,42f};
    if(src==null || src.isRecycled())return hues;
    Bitmap sample=Bitmap.createBitmap(n,n,Bitmap.Config.ARGB_8888);
    Bitmap input=Build.VERSION.SDK_INT>=26 && src.getConfig()==Bitmap.Config.HARDWARE
        ?src.copy(Bitmap.Config.ARGB_8888,false):src;
    if(input==null)return hues;
    new Canvas(sample).drawBitmap(input,null,new Rect(0,0,n,n),new Paint(Paint.FILTER_BITMAP_FLAG));
    if(input!=src)input.recycle();
    int[] colors=new int[n*n];sample.getPixels(colors,0,n,0,0,n,n);sample.recycle();
    float[][] scores=new float[3][bins];
    float[] hsv=new float[3];
    float total=0;
    for(int i=0;i<colors.length;i++){
      int c=colors[i];Color.colorToHSV(c,hsv);
      // Absolute chroma suppresses near-black noise and large off-white borders.
      float chroma=hsv[1]*hsv[2]-.045f;
      if(chroma<=0)continue;
      float weight=chroma*chroma*(Color.alpha(c)/255f);
      total+=weight;
      float x=(i%n)/(n-1f),y=(i/n)/(n-1f);
      float bin=hsv[0]/15f;
      for(int j=(int)bin-1;j<=(int)bin+2;j++){
        int k=(j+bins)%bins;
        float vote=weight*(1f-.5f*Math.abs(j-bin));
        scores[0][k]+=vote;
        scores[1][k]+=vote*(.06f+(1-x)*y);
        scores[2][k]+=vote*(.06f+x*(1-y));
      }
    }
    if(total<n*n*.001f)return hues;
    for(int zone=0;zone<hues.length;zone++){
      float best=-1;
      for(int j=0;j<bins;j++){
        float score=scores[zone][j];
        float distance=Math.abs(j*15f-hues[0]);
        if(zone!=0 && Math.min(distance,360-distance)<30)score*=.45f;
        if(score>best){best=score;hues[zone]=j*15f;}
      }
      if(zone!=0 && hues[zone]==hues[0])hues[zone]=(hues[0]+(zone==1?342:16))%360;
    }
    return hues;
  }
  // Downsample before applying two short box filters. Never blur a full-size texture per frame.
  static Bitmap ambient(Bitmap src){return blur(src,80);}
  // Keep the cover recognizable after a wide CENTER_CROP. Use a smaller kernel than the menu blur.
  static Bitmap backdrop(Bitmap src){return blur(src,320);}
  private static Bitmap blur(Bitmap src,int edge){
    int radius=edge==320?1:3,span=radius*2+1;
    float ratio=(float)edge/Math.max(src.getWidth(),src.getHeight());
    int w=Math.max(1,Math.round(src.getWidth()*ratio)),h=Math.max(1,Math.round(src.getHeight()*ratio));
    Bitmap small=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
    new Canvas(small).drawBitmap(src,null,new Rect(0,0,w,h),new Paint(Paint.FILTER_BITMAP_FLAG));
    int[] a=new int[w*h],b=new int[a.length];small.getPixels(a,0,w,0,0,w,h);
    for(int pass=0;pass<4;pass++){
      for(int i=0;i<h;i++)for(int j=0;j<w;j++){
        int red=0,green=0,blue=0;
        for(int k=-radius;k<=radius;k++){
          int color=a[i*w+Math.max(0,Math.min(w-1,j+k))];red+=Color.red(color);green+=Color.green(color);blue+=Color.blue(color);
        }
        b[j*h+i]=Color.rgb(red/span,green/span,blue/span);
      }
      int[] t=a;a=b;b=t;int swap=w;w=h;h=swap;
    }
    small.setPixels(a,0,w,0,0,w,h);return small;
  }
}
