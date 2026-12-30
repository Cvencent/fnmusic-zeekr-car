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
  float lastScale;
  boolean requesting,missingEntry;
  long retryAt,createdAt;
  boolean allowed(){
    try{return Build.VERSION.SDK_INT<23 || Settings.canDrawOverlays(b.ctx);}
    catch(RuntimeException denied){return false;}
  }
  String label(){return !enabled()?"跟随车机":!allowed()?"待授权":inPlayer()?"分屏也显示":"独立浮窗";}
  boolean visible(){
    return view!=null && view.isAttachedToWindow() && view.isShown() && view.getWindowVisibility()==View.VISIBLE
        && view.getWidth()>0 && view.getHeight()>0 && view.getGlobalVisibleRect(new Rect());
  }
  String status(){
    if(!enabled())return "本地浮窗已关闭";
    if(!allowed())return missingEntry?"车机未提供浮窗授权入口":"待授权 · 请允许飞牛显示在其他应用上层";
    if(b.overlaySourceLost())return "已切换音源，浮窗隐藏";
    if(!b.playing() || b.title.isEmpty())return "已授权 · 等待飞牛播放";
    if(foreground && !inPlayer())return "已授权 · 返回桌面或切换应用后显示";
    if(retryAt>android.os.SystemClock.uptimeMillis())return "已授权 · 系统未能创建浮窗";
    if(visible())return "浮窗已挂载 · "+view.getWidth()+"×"+view.getHeight();
    if(view!=null)return "已授权 · 窗口暂不可见";
    return b.lines.isEmpty()?"已授权 · 等待飞牛发送歌词":"已授权 · 等待下一句";
  }
  void disable(){
    requesting=missingEntry=false;
    prefs.edit().putBoolean("localOverlay",false).putBoolean("overlayInPlayer",false).apply();
    hide();
  }
  void reportChoice(){
    b.main.postDelayed(()->{
      if(!enabled() || !foreground)return;
      run();
      b.toast(visible()?"悬浮歌词已开启，拖动可调整位置":status());
    },500);
  }
  void resumed(){
    boolean returning=requesting;
    requesting=false;retryAt=0;run();
    if(returning && enabled())reportChoice();
  }
  void enable(Activity host,boolean inPlayer){
    prefs.edit().putBoolean("localOverlay",true).putBoolean("overlayInPlayer",inPlayer).apply();
    retryAt=0;missingEntry=false;requesting=false;
    run();
    if(allowed()){reportChoice();return;}
    Uri app=Uri.fromParts("package",host.getPackageName(),null);
    Intent[] options={new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,app),
        new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,app)};
    for(Intent intent:options){
      try{host.startActivity(intent);requesting=true;return;}
      catch(RuntimeException unavailable){ /* Some car builds expose only the global permission list. */ }
    }
    missingEntry=true;b.toast(status());EventLog.log("歌词",status());
  }
  void settings(Deck d){
    Activity host=d.host;
    DriveMenu menu=new DriveMenu(d,"悬浮歌词");
    boolean allowed=allowed();
    menu.note(status()+"\n"+(allowed?"":"请在系统设置中选择飞牛音乐，允许显示在其他应用上层，返回后自动生效。\n")
        +"分屏也显示适用于前后台。独立浮窗仅在后台显示。暂停或没有歌词时隐藏。拖动调整位置，长按关闭。系统歌词由车机控制。");
    boolean background=enabled() && !inPlayer(), both=enabled() && inPlayer();
    menu.item("分屏也显示",!allowed?"去授权   ›":both?"当前":"前台和后台",both && allowed,()->enable(host,true));
    menu.item("独立浮窗",!allowed?"去授权   ›":background?"当前":"仅后台",background && allowed,()->enable(host,false));
    menu.item("跟随车机",!enabled()?"当前":"关闭本地浮窗",!enabled(),this::disable);
    menu.item("重置位置","",false,()->{prefs.edit().remove("lyricX").remove("lyricY").apply();hide();run();});
    menu.show();
  }
  String current(){
    List<LrcParser.Line> lines=b.lines;
    if(lines.isEmpty())return b.recentCaptions().isEmpty()?"":b.liveLine;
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
  static float displayScale(DisplayMetrics dm){
    // Some head units advertise mdpi even on 2K panels. Limit height on wide, shallow displays.
    float fit=Math.min(dm.widthPixels/1400f,dm.heightPixels/780f);
    return Math.max(.75f,Math.min(dm.heightPixels/380f,Math.max(dm.density,fit)));
  }
  void create(DisplayMetrics dm){
    lastWidth=dm.widthPixels;lastHeight=dm.heightPixels;float scale=lastScale=displayScale(dm);
    lastDensity=dm.densityDpi;lastSize=prefs.getInt("lyricSize",100);lastDock=prefs.getInt("bottomPercent",12);
    float factor=lastSize/100f;
    int width=Math.min(Math.round(lastWidth*.64f),Math.round(670*scale)), height=Math.round(64*scale*factor);
    params=new WindowManager.LayoutParams(width,height,Build.VERSION.SDK_INT>=26?WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY:WindowManager.LayoutParams.TYPE_PHONE,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,PixelFormat.TRANSLUCENT);
    params.gravity=Gravity.TOP|Gravity.LEFT;params.setTitle("飞牛音乐悬浮歌词");
    params.x=Math.round(prefs.getFloat("lyricX",.5f)*(lastWidth-width));params.y=Math.round(prefs.getFloat("lyricY",.72f)*lastHeight);clamp();
    view=new TextView(b.ctx);view.setGravity(Gravity.CENTER);view.setTextColor(Deck.INK);
    view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,22*factor*scale);view.setMaxLines(2);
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
    createdAt=android.os.SystemClock.uptimeMillis();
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
    if(!enabled() || (foreground && !inPlayer()) || !b.playing() || b.title.isEmpty() || b.overlaySourceLost()){hide();return;}
    // A permission change need not generate a session callback. Only watch during eligible playback.
    if(!allowed()){hide();b.main.postDelayed(this,1500);return;}
    long clock=android.os.SystemClock.uptimeMillis();
    if(clock<retryAt){b.main.postDelayed(this,retryAt-clock);return;}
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
        // Live subtitles arrive via metadata. A timed intro or blank stanza needs its own clock.
        if(live)return;
      }else{
        DisplayMetrics dm=new DisplayMetrics();wm.getDefaultDisplay().getMetrics(dm);
        if(dm.widthPixels!=lastWidth || dm.heightPixels!=lastHeight || dm.densityDpi!=lastDensity ||
            lastSize!=prefs.getInt("lyricSize",100) || lastDock!=prefs.getInt("bottomPercent",12))hide();
        if(view!=null && !view.isAttachedToWindow() && clock-createdAt>1500)hide();
        if(view==null)create(dm);
        retryAt=0;
        Deck deck=b.screen;
        updateTint(deck!=null && deck.currentArt==b.art?deck.glass.album:null,lastScale);
        if(!line.contentEquals(view.getText()))view.setText(line);
        liveId=live?b.id:null;liveTitle=live?b.title:null;gapDeadline=0;
      }
      b.main.postDelayed(this,320);
    }catch(RuntimeException unavailable){
      hide();
      if(retryAt==0)EventLog.log("歌词","浮窗创建失败 · "+unavailable.getClass().getSimpleName());
      retryAt=clock+5000;b.main.postDelayed(this,5000);
    }
  }
}
