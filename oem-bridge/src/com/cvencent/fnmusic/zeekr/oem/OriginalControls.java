package com.cvencent.fnmusic.zeekr.oem;

import android.app.Activity;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import static com.cvencent.fnmusic.zeekr.oem.MusicSurface.*;

/** Dedicated driver controls next to the unmodified stock Flutter viewport. */
public final class OriginalControls extends LinearLayout {
  private final Deck d;
  private final Deck.Transport previous,play,next;
  private final TextView more,voice,back;
  private final int[] origin=new int[2];
  private final int slop;
  private int pointer=-1;
  private float downX,downY;
  private long lastScroll,observedAt;
  private Entry first;
  private long firstSince;
  OriginalControls(Deck owner){
    super(owner.host);d=owner;slop=ViewConfiguration.get(d.host).getScaledTouchSlop();
    setOrientation(VERTICAL);setGravity(Gravity.CENTER_HORIZONTAL);setBackgroundColor(0xff141317);
    back=d.button("返回",v->d.host.onBackPressed());
    more=d.button("更多",v->d.cockpit.more());
    more.setOnLongClickListener(v->{d.adjustDock();return true;});
    voice=d.button("语音",v->Picker.voice(d.host));
    for(TextView label:new TextView[]{back,more,voice}){d.size(label,17);label.setTextColor(0xfff6f5f7);}
    addView(back,d.wide(54));addView(new View(d.host),new LayoutParams(1,0,1));
    previous=d.new Transport(-1,"上一首",v->d.b.skip(false));
    play=d.new Transport(0,"播放",v->d.b.playPressed());
    next=d.new Transport(1,"下一首",v->d.b.skip(true));
    play.setBackground(d.ripple(0xffff526e,40));
    for(Deck.Transport key:new Deck.Transport[]{previous,play,next})addView(key,d.fixed(60,60));
    addView(new View(d.host),new LayoutParams(1,0,1));addView(voice,d.wide(54));addView(more,d.wide(54));
    setVisibility(GONE);
  }
  void fit(int width,int space){
    setVisibility(width>0?VISIBLE:GONE);if(width==0)return;
    getLayoutParams().width=width;
    setPadding(0,d.insetTop,0,d.insetBottom);
    voice.setVisibility(space>=d.dp(330)?VISIBLE:GONE);
    back.setVisibility(space>=d.dp(268)?VISIBLE:GONE);
    int n=4+(voice.getVisibility()==VISIBLE?1:0)+(back.getVisibility()==VISIBLE?1:0);
    int edge=Math.min(Math.min(d.dp(68),width-d.dp(8)),space/n);
    for(int i=0;i<getChildCount();i++){
      View v=getChildAt(i);if(v instanceof Deck.Transport)v.getLayoutParams().width=edge;
      if(v instanceof TextView)d.size((TextView)v,19);
      if(v instanceof TextView || v instanceof Deck.Transport)v.getLayoutParams().height=edge;
    }
    requestLayout();refresh();
  }
  void refresh(){
    if(getVisibility()!=VISIBLE)return;
    boolean backAvailable=d.b.skipAvailable(false),forwardAvailable=d.b.skipAvailable(true);
    previous.setEnabled(backAvailable);next.setEnabled(forwardAvailable);
    previous.setAlpha(backAvailable?1f:.38f);next.setAlpha(forwardAvailable?1f:.38f);
    String label=d.b.loading()?"正在加载":d.b.pauseAvailable()?"暂停":"播放";
    if(!label.equals(play.getContentDescription()))play.setContentDescription(label);
    play.invalidate();
  }
  private Entry recent(Page p){
    if(!p.home() || p.editors!=0 || p.has("对话框"))return null;
    ArrayList<Entry> tracks=d.cockpit.tracks(p);
    if(tracks.isEmpty())return null;
    Entry e=tracks.get(0);
    if(!song(e) || !new Rect(0,0,p.width,p.height).contains(e.rect))return null;
    for(Entry region:p.items)if(region.label.equals("最近播放") && region.rect.contains(e.rect) && region.rect.top<e.rect.top)return e;
    return null;
  }
  private boolean same(Entry a,Entry b){return a!=null && b!=null && a.id==b.id && a.label.equals(b.label) && a.rect.equals(b.rect);}
  void observePage(Page p,int mode,long now){
    observedAt=now;
    Entry row=mode==Cockpit.HOME?recent(p):null;
    if(!same(row,first)){first=row;firstSince=now;}
  }
  boolean firstVisible(){
    if(first==null || SystemClock.uptimeMillis()-firstSince<210 || !d.originalWide() || !d.flutter.isShown() || d.menu!=null || d.b.queueBusy())return false;
    try{
      Entry current=recent(d.cockpit.surface.snapshot());
      return same(first,current) && d.cockpit.dispatchTap(current,true);
    }catch(ReflectiveOperationException | RuntimeException unavailable){return false;}
  }
  private boolean song(Entry row){
    return row.tap() && !row.edit && row.label.contains("\n") && !row.title().isEmpty() && !row.sub().isEmpty()
        && !row.sub().matches(".*[0-9]+\\s*首.*") && row.rect.height()>=d.flutterPx(40) && row.rect.height()<=d.flutterPx(112)
        && row.rect.width()>row.rect.height()*2 && !row.title().matches("歌曲|歌手|专辑|歌单|单曲|综合");
  }
  // Observe an actual click without consuming it or injecting another gesture.
  public static void observe(Activity host,MotionEvent event){
    OemBridge b=OemBridge.live;Deck deck=b==null?null:b.screen;
    if(deck==null || deck.host!=host || deck.original==null || !deck.originalWide() || deck.menu!=null)return;
    try{deck.original.gesture(event);}catch(RuntimeException ignored){deck.original.pointer=-1;}
  }
  private void gesture(MotionEvent e){
    int action=e.getActionMasked();
    if(action==MotionEvent.ACTION_DOWN){
      pointer=-1;d.flutter.getLocationInWindow(origin);
      downX=e.getX()-origin[0];downY=e.getY()-origin[1];
      if(downX<0 || downY<0 || downX>=d.flutter.getWidth() || downY>=d.flutter.getHeight())return;
      pointer=e.getPointerId(0);
      if(d.b.voiceBusy()){++d.b.searchSerial;d.b.cancelVoice();d.cockpit.goal=d.cockpit.leaving=0;}
      return;
    }
    if(pointer<0)return;
    float x=e.getX()-origin[0],y=e.getY()-origin[1];
    if(e.getPointerCount()!=1 || e.getPointerId(0)!=pointer || action==MotionEvent.ACTION_CANCEL ||
        Math.abs(x-downX)>slop || Math.abs(y-downY)>slop){
      pointer=-1;lastScroll=e.getEventTime();d.cockpit.schedule(350);return;
    }
    if(action!=MotionEvent.ACTION_UP)return;
    pointer=-1;d.cockpit.schedule(180);
    if(e.getEventTime()-e.getDownTime()>ViewConfiguration.getLongPressTimeout())return;
    Page p=d.cockpit.current;
    if(observedAt<lastScroll || e.getEventTime()-observedAt>400){
      try{p=d.cockpit.surface.snapshot();}
      catch(ReflectiveOperationException unavailable){return;}
    }
    if(p.editors>1 || p.has("对话框") || p.width!=d.flutter.getWidth() || p.height!=d.flutter.getHeight())return;
    int mode=d.cockpit.identify(p);
    Entry roam=p.home()?p.action("漫游"):null;
    Entry shuffle=!p.tabs() && p.collectionAction("播放")!=null?p.collectionAction("随机"):null;
    for(Entry node:p.items){
      if(!node.tap() || node.edit || !node.rect.contains((int)x,(int)y))continue;
      if(node.label.equals("暂停")){d.b.pauseRequested();return;}
      boolean albumRow=!p.tabs() && p.collectionAction("播放")!=null && node.rect.top>=p.collectionAction("播放").rect.bottom
          && node.title().matches("-|[0-9]{1,3}") && node.rect.width()>p.width*.7f;
      if(node==roam || node==shuffle || node.label.matches("播放|播放全部|随机播放|下一首|上一首") ||
          ((albumRow || mode==Cockpit.HOME || mode==Cockpit.SEARCH || mode==Cockpit.TRACKS || mode==Cockpit.DETAIL)
          && song(node) && node.rect.bottom<p.height-d.flutterPx(48) && x<node.rect.right-d.flutterPx(46))){
        d.b.originalPlayTapped();d.b.originalSourceRequest();return;
      }
    }
  }
}
