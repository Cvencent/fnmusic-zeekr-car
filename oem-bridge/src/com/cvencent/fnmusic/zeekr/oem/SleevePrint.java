package com.cvencent.fnmusic.zeekr.oem;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Small vector prints used only until the host supplies artwork. Stable across pages. */
final class SleevePrint extends View {
  static final int[][] COLORS={
    {0xff322036,0xffed7555,0xffffd08b}, {0xff17283d,0xff478598,0xfff7d69a},
    {0xff342131,0xffc88387,0xfffce0bb}, {0xff122e33,0xff699b88,0xffeadcaa},
    {0xff2d1f39,0xff9c7caa,0xfffac1a2}, {0xff38252b,0xffbd713e,0xffffdaa2}
  };
  final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
  final Path contour=new Path();
  final int[] palette;
  final int style,x,y;
  final Shader sky;
  SleevePrint(Context context,String key){
    super(context);
    int hash=key.hashCode();int seed=((hash ^ (hash>>>16))*0x45d9f3b)&0x7fffffff;
    palette=COLORS[(seed/17)%COLORS.length];style=seed%4;x=27+(seed/7)%46;y=25+(seed/31)%19;
    sky=new LinearGradient(0,0,15,84,palette[0],palette[1],Shader.TileMode.CLAMP);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }
  protected void onDraw(Canvas c){
    c.save();c.scale(getWidth()/100f,getHeight()/100f);
    brush.setStyle(Paint.Style.FILL);brush.setColor(palette[0]);brush.setShader(sky);c.drawRect(0,0,100,100,brush);brush.setShader(null);
    brush.setColor(palette[2]);
    if(style==0 || style==2){
      c.drawCircle(x,y,style==0?14:23,brush);
      for(int k=0;k<4;k++){
        float h=44+k*13;contour.rewind();contour.moveTo(-2,h+10);
        if(style==0){contour.lineTo(x-10,h-7+k*2);contour.lineTo(x+7,h+3);contour.lineTo(102,h-14+k*3);}
        else contour.cubicTo(24,h-25,68,h+27,102,h-7);
        contour.lineTo(102,102);contour.lineTo(-2,102);contour.close();
        brush.setColor(palette[0]);brush.setAlpha(90+k*45);c.drawPath(contour,brush);
      }
    }else if(style==1){
      c.rotate(-24,50,50);brush.setStyle(Paint.Style.STROKE);
      for(int i=0;i<9;i++){
        brush.setStrokeWidth(i==3?6:1.4f);brush.setAlpha(i==3?240:144);
        float r=11+i*6;c.drawRoundRect(50-r,45-r,50+r,150,r,r,brush);
      }
    }else{
      c.drawCircle(x,y,8,brush);brush.setStyle(Paint.Style.STROKE);brush.setStrokeWidth(1.35f);
      for(int i=0;i<19;i++){
        contour.rewind();contour.moveTo(-3,35+i*4);contour.cubicTo(27,100+i,63,3+i*5,103,42+i*3);
        brush.setAlpha(220-i*7);c.drawPath(contour,brush);
      }
    }
    c.restore();
  }
}
