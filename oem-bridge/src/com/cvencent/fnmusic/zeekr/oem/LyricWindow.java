package com.cvencent.fnmusic.zeekr.oem;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.*;
import android.widget.*;
import java.util.*;
import com.cvencent.fnmusic.zeekr.car.fnos.LrcParser;

/** Optional local overlay for firmware without an OEM lyric strip. Never requests focus. */
final class LyricWindow implements Runnable {
  final OemBridge b;
  final SharedPreferences prefs;
  final WindowManager wm;
  TextView view;
  WindowManager.LayoutParams params;
  int lastWidth,lastHeight,lastDensity,lastSize,lastDock;
  boolean foreground;
  LyricWindow(OemBridge owner){
    b=owner;prefs=b.ctx.getSharedPreferences("drive_layout",0);
    wm=(WindowManager)b.ctx.getSystemService(Context.WINDOW_SERVICE);
  }
  boolean enabled(){return prefs.getBoolean("localOverlay",false);}
  boolean inPlayer(){return prefs.getBoolean("overlayInPlayer",false);}
  String label(){return !enabled()?"跟随车机":!Settings.canDrawOverlays(b.ctx)?"待授权":inPlayer()?"分屏也显示":"独立浮窗";}
  void disable(){
    prefs.edit().putBoolean("localOverlay",false).putBoolean("overlayInPlayer",false).apply();
    hide();
  }
  void enable(Activity host,boolean inPlayer){
    prefs.edit().putBoolean("localOverlay",true).putBoolean("overlayInPlayer",inPlayer).apply();
    if(!Settings.canDrawOverlays(host)){
      try{host.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+host.getPackageName())));}
      catch(RuntimeException ex){b.toast("此车机没有提供浮窗授权入口，仍向系统发送歌词");}
    }
    run();
  }
  void settings(Deck d){
    Activity host=d.host;
    DriveMenu menu=new DriveMenu(d,"悬浮歌词");
    menu.note("默认向车机发送同步歌词。独立浮窗仅在飞牛退到后台时显示。选择“分屏也显示”后，前后台均显示。暂停时隐藏，拖动调整位置，长按关闭。");
    menu.item("跟随车机",!enabled()?"当前":"",!enabled(),this::disable);
    boolean allowed=Settings.canDrawOverlays(host);
    boolean background=enabled() && !inPlayer(), both=enabled() && inPlayer();
    menu.item("独立浮窗",!allowed?"去授权   ›":background?"当前":"",background && allowed,()->enable(host,false));
    menu.item("分屏也显示",!allowed?"去授权   ›":both?"当前":"",both && allowed,()->enable(host,true));
    menu.item("重置位置","",false,()->{prefs.edit().remove("lyricX").remove("lyricY").apply();hide();run();});
    menu.show();
  }
  String current(){
    List<LrcParser.Line> lines=b.lines;
    if(lines.isEmpty())return b.liveLine;
    long pos=b.position()+100;int lo=0,hi=lines.size();
    while(lo<hi){int m=(lo+hi)>>>1;if(lines.get(m).timeMs<=pos)lo=m+1;else hi=m;}
    if(lo==0)return "";
    LrcParser.Line line=lines.get(lo-1);
    String translation=prefs.getBoolean("translation",true)?b.translationAt(line.timeMs):"";
    return line.text.isEmpty() || translation.isEmpty() || translation.equals(line.text)
        ? line.text : line.text+"\n"+translation;
  }
  String liveId,liveTitle;
  long gapDeadline;
  void hide(){
    liveId=liveTitle=null;gapDeadline=0;
    b.main.removeCallbacks(this);
    if(view!=null){try{wm.removeViewImmediate(view);}catch(RuntimeException ignored){}view=null;}
  }
  void clamp(){
    params.x=Math.max(0,Math.min(params.x,lastWidth-params.width));
    int max=Math.round(lastHeight*(1-Math.max(10,prefs.getInt("bottomPercent",12))/100f))-params.height;
    params.y=Math.max(0,Math.min(params.y,max));
  }
  void create(DisplayMetrics dm){
    lastWidth=dm.widthPixels;lastHeight=dm.heightPixels;float scale=dm.density;
    lastDensity=dm.densityDpi;lastSize=prefs.getInt("lyricSize",100);lastDock=prefs.getInt("bottomPercent",12);
    float factor=lastSize/100f;
    int width=Math.min(Math.round(lastWidth*.64f),Math.round(670*scale)), height=Math.round(64*scale*factor);
    params=new WindowManager.LayoutParams(width,height,Build.VERSION.SDK_INT>=26?WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY:WindowManager.LayoutParams.TYPE_PHONE,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,PixelFormat.TRANSLUCENT);
    params.gravity=Gravity.TOP|Gravity.LEFT;params.setTitle("飞牛音乐悬浮歌词");
    params.x=Math.round(prefs.getFloat("lyricX",.5f)*(lastWidth-width));params.y=Math.round(prefs.getFloat("lyricY",.72f)*lastHeight);clamp();
    view=new TextView(b.ctx);view.setGravity(Gravity.CENTER);view.setTextColor(Deck.INK);
    view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,22*factor);view.setMaxLines(2);
    view.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));view.setIncludeFontPadding(false);
    view.setEllipsize(android.text.TextUtils.TruncateAt.END);view.setPadding(Math.round(18*scale),0,Math.round(18*scale),0);
    view.setShadowLayer(2*scale,0,scale,0x990e0b11);
    if(Build.VERSION.SDK_INT>=26)view.setAutoSizeTextTypeUniformWithConfiguration(Math.round(16*factor*scale),Math.round(22*factor*scale),1,android.util.TypedValue.COMPLEX_UNIT_PX);
    // Use album colour only. Do not capture navigation or keep a reference to the Activity.
    updateTint(null,scale);
    view.setOnLongClickListener(v->{disable();return true;});
    view.setOnTouchListener(new View.OnTouchListener(){
      float x,y;int left,top;boolean drag;
      public boolean onTouch(View v,MotionEvent e){
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN){x=e.getRawX();y=e.getRawY();left=params.x;top=params.y;drag=false;return false;}
        if(e.getActionMasked()==MotionEvent.ACTION_MOVE && view==v){
          int dx=Math.round(e.getRawX()-x),dy=Math.round(e.getRawY()-y);
          if(Math.abs(dx)+Math.abs(dy)>8*scale)drag=true;
          if(drag){v.cancelLongPress();params.x=left+dx;params.y=top+dy;clamp();try{wm.updateViewLayout(v,params);}catch(RuntimeException ex){hide();}}
        }
        if(drag && e.getActionMasked()==MotionEvent.ACTION_UP)prefs.edit().putFloat("lyricX",params.x/(float)Math.max(1,lastWidth-width)).putFloat("lyricY",params.y/(float)lastHeight).apply();
        return false;
      }
    });
    wm.addView(view,params);
  }
  void updateTint(Bitmap haze,float scale){
    if(view.getBackground()!=null && view.getTag()==haze)return;
    int tone=Deck.NIGHT;
    if(haze!=null && !haze.isRecycled())tone=haze.getPixel(haze.getWidth()/2,haze.getHeight()/2);
    int accent=Color.argb(232,34+Color.red(tone)/6,27+Color.green(tone)/6,36+Color.blue(tone)/6);
    GradientDrawable bg=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{accent,0xed19161e});
    bg.setCornerRadius(18*scale);bg.setStroke(Math.max(1,Math.round(scale)),0x57ffe7dd);
    view.setBackground(bg);view.setTag(haze);
  }
  public void run(){
    b.main.removeCallbacks(this);
    if(!enabled() || (foreground && !inPlayer()) || !b.playing() || b.title.isEmpty() || !Settings.canDrawOverlays(b.ctx)){hide();return;}
    try{
      String line=current();
      boolean live=b.lines.isEmpty();
      if(line.isEmpty()){
        if(live && view!=null && b.id.equals(liveId) && b.title.equals(liveTitle)){
          // OemBridge already holds an empty live caption for 700 ms.
          long now=android.os.SystemClock.uptimeMillis();
          if(gapDeadline==0)gapDeadline=now+500;
          if(now<gapDeadline){b.main.postDelayed(this,Math.min(320L,gapDeadline-now));return;}
        }
        hide();
      }else{
        DisplayMetrics dm=new DisplayMetrics();wm.getDefaultDisplay().getMetrics(dm);
        if(dm.widthPixels!=lastWidth || dm.heightPixels!=lastHeight || dm.densityDpi!=lastDensity ||
            lastSize!=prefs.getInt("lyricSize",100) || lastDock!=prefs.getInt("bottomPercent",12))hide();
        if(view==null)create(dm);
        Deck deck=b.screen;
        updateTint(deck!=null && deck.currentArt==b.art?deck.glass.album:null,dm.density);
        if(!line.contentEquals(view.getText()))view.setText(line);
        liveId=live?b.id:null;liveTitle=live?b.title:null;gapDeadline=0;
      }
      b.main.postDelayed(this,320);
    }catch(RuntimeException unavailable){hide();EventLog.log("歌词","系统未允许独立浮窗");}
  }
}
