package com.cvencent.fnmusic.zeekr.oem;

import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import java.util.*;
import static com.cvencent.fnmusic.zeekr.oem.Deck.*;
import static com.cvencent.fnmusic.zeekr.oem.MusicSurface.*;

/** Landscape navigation over the host's own active music pages. Unknown routes stay accessible. */
final class Cockpit extends FrameLayout {
  static final int HOME=1, LIB=2, SEARCH=3, SETS=4, DETAIL=5, TRACKS=6;
  static final int DIM=0xffb9afb8, ACCENT=0xffff899b, PANEL=0xff241e27;
  final Deck d;
  final MusicSurface surface;
  final LinearLayout root,rail,main,bar,header;
  final FrameLayout content;
  final TextView heading,sub,song,by,original;
  final ImageView thumb;
  final Deck.Transport play;
  final ProgressBar meter;
  final View[] nav=new View[4];
  final Map<TextView,Entry> displayed=new HashMap<>();
  final EditText query;
  final LinearLayout searchBar;
  String submitted="",pendingPlay="";
  int restoreSteps;
  boolean active,small,manual,disabled;
  int mode,goal,steps,unit,ww,hh,lastWidth,lastHeight;
  long after,unknownSince,routeDeadline;
  int leaving, candidate, selectedTab,preview;
  final Page[] cached=new Page[5];
  String queuedLabel="",queuedQuery="";
  boolean queuedTap;
  void discardPreview(){preview=0;queuedTap=false;queuedLabel=queuedQuery="";}
  void forgetPages(){Arrays.fill(cached,null);discardPreview();}
  void previewTab(int dest){
    int actual=mode;preview=dest;fingerprint="";mode=dest;
    try{
      if(dest==SEARCH){submitted="";query.setText("");drawPage(new Page());}
      else if(cached[dest]!=null)drawPage(cached[dest]);
      else if(dest==LIB){
        Page layout=new Page();
        for(String name:CATEGORIES)layout.items.add(new Entry(-1,1,name,new Rect(),false));
        drawPage(layout);
      }else{
        header.removeAllViews();content.removeAllViews();displayed.clear();
        heading.setText(dest==SETS?"我的歌单":"首页");heading.setPadding(0,0,0,0);header.addView(heading,d.weight());
      }
    }finally{mode=actual;}
  }
  void resolvePreview(Page p){
    String label=queuedLabel,q=queuedQuery;boolean act=queuedTap;
    discardPreview();
    if(mode==SEARCH){
      if(!q.isEmpty()){query.setText(q);post(()->{if(mode==SEARCH && goal==0 && query.getText().toString().equals(q))submit();});}
      else {focusSearch();postDelayed(()->focusSearch(),400);postDelayed(()->focusSearch(),950);}
    }else if(act){
      Entry match=null;
      for(Entry e:p.items)if(e.tap() && !e.edit && e.label.equals(label)){
        if(match!=null){match=null;break;}match=e;
      }
      if(match!=null)tap(match);else d.b.toast("列表已更新，请重新选择");
    }
  }
  long stableSince, fastUntil, goalDeadline;
  final ProgressBar loading;
  final Runnable showLoading=new Runnable(){public void run(){if(goal!=0 || leaving!=0)loading.setVisibility(VISIBLE);}};
  void schedule(long delay){
    if(disabled)return;
    d.root.removeCallbacks(watch);d.root.postDelayed(watch,delay);
  }
  void navPending(boolean pending){
    main.removeCallbacks(showLoading);
    if(pending){
      if(loading.getVisibility()!=VISIBLE)main.postDelayed(showLoading,140);
    }else loading.setVisibility(GONE);
  }
  Page current=new Page();
  String fingerprint="", requested="", detail="", count="";
  final Runnable watch=new Runnable(){public void run(){
    if(!isAttachedToWindow()) return;
    try{if(!small && getWindowVisibility()==VISIBLE && d.host.hasWindowFocus() && !d.full) sync();}
    catch(ReflectiveOperationException | RuntimeException | LinkageError ex){
      disabled=true;active=false;show();EventLog.log("UI","保留飞牛原页 "+ex.getClass().getSimpleName());return;
    }
    long now=SystemClock.uptimeMillis();
    boolean busy=goal!=0 || leaving!=0;
    if(!busy && loading.getVisibility()==VISIBLE)navPending(false);
    schedule(busy||now<fastUntil ? Math.max(32,after-now) : active?390:750);
  }};
  Cockpit(Deck deck){
    super(deck.host);d=deck;surface=new MusicSurface(d.flutter);
    root=d.col();root.setBackgroundColor(NIGHT);root.setClickable(true);addView(root,d.fill());
    LinearLayout work=d.row();root.addView(work,new LinearLayout.LayoutParams(-1,0,1));
    rail=d.col();rail.setGravity(Gravity.CENTER_HORIZONTAL);work.addView(rail,d.fixed(120,1));
    ImageView logo=new ImageView(getContext());logo.setImageDrawable(d.host.getApplicationInfo().loadIcon(d.host.getPackageManager()));logo.setContentDescription("飞牛音乐");rail.addView(logo,d.fixed(58,58));
    String[] names={"首页","曲库","搜索","歌单"};
    for(int i=0;i<4;i++){
      final int dest=i+1;LinearLayout item=d.row();item.setGravity(Gravity.CENTER);item.setFocusable(true);item.setOnClickListener(v->go(dest));
      item.addView(new Icon(dest),d.fixed(28,28));TextView t=d.label(names[i],18,INK);t.setGravity(Gravity.CENTER);item.addView(t,d.fixed(60,48));
      rail.addView(item,new LinearLayout.LayoutParams(-1,0,1));nav[i]=item;
    }
    original=d.button("更多",v->nativePage());rail.addView(original,d.wide(54));
    main=d.col();work.addView(main,d.weight());header=d.row();main.addView(header,d.wide(80));
    heading=d.label("",34,INK);heading.setTypeface(Typeface.DEFAULT_BOLD);sub=d.label("",17,DIM);
    FrameLayout panel=new FrameLayout(getContext());main.addView(panel,new LinearLayout.LayoutParams(-1,0,1));
    content=new FrameLayout(getContext());panel.addView(content,d.fill());
    loading=new ProgressBar(getContext(),null,android.R.attr.progressBarStyleHorizontal);
    loading.setIndeterminate(true);loading.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT));
    loading.setVisibility(GONE);panel.addView(loading,new FrameLayout.LayoutParams(-1,d.dp(5),Gravity.TOP));
    meter=new ProgressBar(getContext(),null,android.R.attr.progressBarStyleHorizontal);meter.setMax(10000);meter.setProgressTintList(android.content.res.ColorStateList.valueOf(RED));meter.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff403740));root.addView(meter,d.wide(4));
    bar=d.row();bar.setBackgroundColor(0xff1c171f);root.addView(bar,d.wide(90));
    LinearLayout meta=d.row();meta.setOnClickListener(v->open(0));meta.setBackground(d.ripple(0,12));bar.addView(meta,d.weight());
    thumb=new ImageView(getContext());thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);thumb.setBackground(d.round(PANEL,9));thumb.setClipToOutline(true);meta.addView(thumb,d.fixed(60,60));
    LinearLayout text=d.col();text.setGravity(Gravity.CENTER_VERTICAL);meta.addView(text,d.weight());song=d.label("",20,INK);song.setTypeface(Typeface.DEFAULT_BOLD);by=d.label("",15,DIM);text.addView(song,wrap());text.addView(by,wrap());
    bar.addView(d.new Transport(-1,"上一首",v->d.controls.getChildAt(1).performClick()),d.fixed(80,68));
    play=d.new Transport(0,"播放",v->d.play.performClick());bar.addView(play,d.fixed(60,60));
    bar.addView(d.new Transport(1,"下一首",v->d.controls.getChildAt(3).performClick()),d.fixed(80,68));
    bar.addView(d.button("歌词",v->open(1)),d.fixed(92,56));bar.addView(d.button("队列",v->open(2)),d.fixed(92,56));
    searchBar=d.row();query=new EditText(new android.view.ContextThemeWrapper(getContext(),android.R.style.Theme_Material_NoActionBar));
    query.setSingleLine(true);query.setHint("搜索歌曲、歌手或歌单");query.setTextColor(INK);query.setHintTextColor(DIM);query.setBackground(d.round(PANEL,28));query.setPadding(d.dp(20),0,d.dp(16),0);
    query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH|android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
    query.setOnEditorActionListener((v,id,event)->{if(id==3 || (event!=null && event.getKeyCode()==66 && event.getAction()==0)){submit();return true;}return false;});
    searchBar.addView(query,d.weight());searchBar.addView(d.button("清空",v->{query.setText("");query.requestFocus();}),d.fixed(75,54));
    searchBar.addView(action("搜索",v->submit(),true),d.fixed(105,54));searchBar.addView(d.button("语音点歌",v->Picker.open(d.host,true)),d.fixed(126,54));
    setVisibility(GONE);
  }
  void start(){d.root.post(watch);}
  protected void onDetachedFromWindow(){d.root.removeCallbacks(watch);removeCallbacks(watch);super.onDetachedFromWindow();}
  int u(float n){return Math.round(n*unit/100f);}
  LinearLayout.LayoutParams wrap(){return new LinearLayout.LayoutParams(-1,-2);}
  LinearLayout.LayoutParams box(int w,int h){return new LinearLayout.LayoutParams(u(w),u(h));}
  LinearLayout.LayoutParams line(int h){return new LinearLayout.LayoutParams(-1,u(h));}
  void font(TextView t,int n){d.size(t,u(n)/d.scale);}
  TextView text(String s,int n,int color){TextView t=d.label(s,16,color);font(t,n);return t;}
  void resize(boolean minimal){
    small=minimal;int w=d.root.getWidth(),h=d.root.getHeight();
    if(small || d.full){show();return;}
    if(w!=lastWidth||h!=lastHeight){lastWidth=w;lastHeight=h;fingerprint="";}
    unit=Math.round(100*Math.max(d.scale*.88f,Math.min(d.scale*1.55f,Math.min(w/1160f,h/645f))));
    boolean tight=h<u(520)||w<u(980);
    int rw=u(tight?94:154),bh=u(tight?68:90),top=d.insetTop+u(tight?1:12),bottom=d.insetBottom;
    root.setPadding(0,top,d.insetRight,bottom);rail.setLayoutParams(new LinearLayout.LayoutParams(rw,-1));rail.setPadding(u(9),u(6),u(9),u(6));
    rail.getChildAt(0).setLayoutParams(box(52,tight?0:70));
    for(View v:nav){LinearLayout item=(LinearLayout)v;item.getChildAt(0).setVisibility(tight?GONE:VISIBLE);item.getChildAt(0).setLayoutParams(box(24,24));item.getChildAt(1).setLayoutParams(box(62,46));font((TextView)item.getChildAt(1),19);}
    original.setLayoutParams(line(tight?45:62));font(original,16);
    main.setPadding(u(16),0,u(30),u(12));int headerHeight=u(tight?60:86);header.setLayoutParams(line(tight?60:86));
    font(heading,tight?26:33);font(sub,16);
    ww=w-rw-u(46)-d.insetRight;hh=h-top-bottom-headerHeight-bh-d.dp(4)-u(12);
    bar.setLayoutParams(new LinearLayout.LayoutParams(-1,bh));bar.setPadding(u(28),0,u(24),0);
    int edge=tight?49:61;thumb.setLayoutParams(box(edge,edge));((View)song.getParent()).setPadding(u(16),0,u(12),0);font(song,19);font(by,15);
    for(int i=1;i<6;i++){View v=bar.getChildAt(i);v.setLayoutParams(box(i==2?edge:tight?62:91,i==2?edge:tight?54:68));if(i>3)font((TextView)v,18);}
    show();requestLayout();
  }
  void show(){
    boolean on=active&&!small&&!d.full&&!manual&&!disabled;
    d.setImportantForAccessibility(on?IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS:IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    setVisibility(on?VISIBLE:GONE);d.syncMotion();
    d.flutter.setImportantForAccessibility(on||d.full?IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS:IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    if(!d.full)d.expand.setText(manual?"车机":"全屏");
    if(!on && !d.full && !manual && !small && mode==0) d.hint.setText("登录飞牛音乐，打开你的车载曲库");
    d.header.setVisibility(!on && d.b.title.isEmpty() && !manual && !d.full ? INVISIBLE : VISIBLE);
  }
  void nativePage(){forgetPages();manual=true;goal=leaving=0;show();d.hint.setText("点击右上角「车机」回到横屏浏览");}
  void resumeCar(){manual=false;fingerprint="";active=false;show();d.render();after=0;}
  void open(int page){d.change(page);if(!d.full)d.toggle();}
  void playState(){
    if(song==null)return;
    boolean ready=!d.b.title.isEmpty();
    for(Map.Entry<TextView,Entry> row:displayed.entrySet()){
      Entry e=row.getValue();boolean highlight=ready && d.b.title.equals(e.title()) && (d.b.artist.isEmpty()||e.sub().contains(d.b.artist));
      int color=highlight?ACCENT:INK;if(row.getKey().getCurrentTextColor()!=color)row.getKey().setTextColor(color);
    }
    song.setText(ready?d.b.title:"飞牛音乐");subtitle();
    if(d.b.art!=null&&!d.b.art.isRecycled())thumb.setImageBitmap(d.b.art);else thumb.setImageDrawable(d.sky.getDrawable());
    for(int i=1;i<=3;i++){bar.getChildAt(i).setEnabled(ready&&d.b.controls!=null);bar.getChildAt(i).setAlpha(ready?1:.45f);}
    play.setContentDescription(d.b.playing()?"暂停":"继续播放");play.invalidate();progress(d.b.position());
    if(!d.full && !manual)d.header.setVisibility(ready||(!active && mode!=0)?VISIBLE:INVISIBLE);
    if(!ready && !active && mode!=0 && !d.full)d.hint.setText("可在左侧继续操作，返回曲库后恢复横屏");
  }
  void subtitle(){
    String text=d.b.title.isEmpty()?"选择歌曲开始播放":d.b.liveLine.isEmpty()?d.b.artist:d.b.liveLine;
    if(!text.contentEquals(by.getText()))by.setText(text);
  }
  void progress(long p){meter.setProgress(d.b.length>0?(int)(p*10000/d.b.length):0);}
  void go(int dest){
    if(dest==goal)return;
    if(mode==dest && goal==0 && leaving==0){if(dest==SEARCH){query.requestFocus();keyboard(true);}return;}
    if(mode==SEARCH || preview==SEARCH)keyboard(false);
    discardPreview();goal=dest;steps=0;after=0;pendingPlay="";goalDeadline=SystemClock.uptimeMillis()+12000;
    selectTab(dest);previewTab(dest);navPending(true);schedule(0);
  }
  public boolean onInterceptTouchEvent(MotionEvent ev){
    return preview==0 && (goal!=0 || leaving!=0) && ev.getX()>=rail.getRight() && ev.getY()<bar.getTop();
  }
  boolean tap(Entry e){
    if(preview!=0 && goal!=0){if(e!=null && !e.label.isEmpty()){queuedLabel=e.label;queuedTap=true;}return false;}
    return hostTap(e);
  }
  boolean hostTap(Entry e){
    if(!surface.doAction(e,AccessibilityNodeInfo.ACTION_CLICK)){goal=0;d.b.toast("页面已更新，请重新选择");fingerprint="";return false;}
    after=SystemClock.uptimeMillis()+32;fastUntil=after+550;schedule(32);return true;
  }
  void back(){if(leaving!=0)return;goal=0;pendingPlay="";pop();}
  void pop(){
    Entry target=current.search()?current.action("取消"):current.back();
    if(target==null){goal=0;nativePage();return;}
    move(target,identify(current));
  }
  void move(Entry target,int from){
    if(hostTap(target)){leaving=from;candidate=0;routeDeadline=SystemClock.uptimeMillis()+5500;}
    else {discardPreview();selectTab(mode);navPending(false);}
  }
  void route(Page p,int next){
    if(next==goal){goal=0;navPending(false);return;}
    if(steps>8 || SystemClock.uptimeMillis()>goalDeadline){goal=0;d.b.toast("请从飞牛原页继续");nativePage();return;}
    if(next==0)return;
    steps++;
    if(!p.tabs()){
      if(next==0)return;
      pop();return;
    }
    if(goal==SEARCH){Entry e=p.glass();if(e!=null){move(e,next);return;}}
    if(goal==SETS && p.library()){move(p.action("歌单"),next);return;}
    move(p.action(goal==HOME?"首页":"媒体库"),next);
  }
  int identify(Page p){
    if(p.editors>=2)return 0;
    if(p.search())return SEARCH;
    if(p.library())return LIB;
    if(p.home())return HOME;
    if(p.albums())return SETS;
    if(!p.tabs() && requested.equals("最近播放") && (p.has("最近播放") || p.has("批量选择") || !tracks(p).isEmpty()))return TRACKS;
    if(!p.tabs() && p.has("播放") && p.has("随机") && (p.has("更多")||p.has("批量选择")||!requested.isEmpty()))return DETAIL;
    if(!p.tabs() && (p.has("全部歌曲")||p.has("最近播放")||p.has("收藏")) && (p.has("排序")||p.has("批量选择")||!tracks(p).isEmpty()))return TRACKS;
    if(!p.tabs() && p.has("批量选择") && !tracks(p).isEmpty() && (mode==DETAIL||mode==TRACKS))return mode;
    return 0;
  }
  void sync()throws ReflectiveOperationException{
    long now=SystemClock.uptimeMillis();if(now<after)return;
    Page p=surface.snapshot();int next=identify(p);
    if(p.editors>1){if(active||manual||mode!=0){active=false;manual=false;mode=goal=leaving=0;clearHistory();forgetPages();displayed.clear();requested=detail=count=fingerprint=submitted=pendingPlay="";query.setText("");current=new Page();header.removeAllViews();content.removeAllViews();show();}return;}
    if(manual)return;
    current=p;
    if(leaving!=0){
      if(now>=routeDeadline){
        goal=leaving=0;fingerprint="";discardPreview();navPending(false);
        if(next==0){nativePage();return;}
      }else{
        if(next==0 || next==leaving){candidate=0;return;}
        // Only an intermediate hop needs confirmation before another host action.
        if(goal!=0 && next!=goal){
          if(candidate!=next){candidate=next;stableSince=now;return;}
          if(now-stableSince<64)return;
        }
        leaving=0;
      }
    }
    if(goal!=0){pendingPlay="";route(p,next);if(goal!=0 || manual)return;}
    if(!pendingPlay.isEmpty()){
      boolean playable=next==DETAIL || (next==TRACKS && requested.equals("最近播放"));
      if(playable && p.action(pendingPlay)!=null){String op=pendingPlay;pendingPlay="";tap(p.action(op));return;}
      if(!playable || ++restoreSteps>30 || !surface.doAction(p.scroll,AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)){
        pendingPlay="";d.b.toast("请返回歌单顶部播放");
      }else{after=now+480;return;}
    }
    if(next==0){
      if(unknownSince==0)unknownSince=now;
      if(now-unknownSince>640 && active){active=false;fingerprint="";show();playState();}
      return;
    }
    unknownSince=0;
    String key=next+"/"+p.key();if(key.equals(fingerprint)&&active)return;
    boolean changed=mode!=next;mode=next;active=true;fingerprint=key;
    if(mode!=DETAIL && mode!=TRACKS){detail="";count="";}
    if(changed)clearHistory();
    if(mode!=SEARCH && !submitted.isEmpty()){query.setText("");submitted="";}
    if(mode==SEARCH && changed)submitted="";
    if(mode==HOME||mode==LIB||mode==SETS)cached[mode]=p;
    drawPage(p);show();playState();
    if(preview==mode)resolvePreview(p);else discardPreview();
  }
  void selectTab(int dest){
    int selected=dest==DETAIL?SETS:dest==TRACKS?LIB:dest;
    if(selectedTab==selected)return;
    selectedTab=selected;
    for(int i=0;i<nav.length;i++){
      boolean on=i+1==selected;LinearLayout item=(LinearLayout)nav[i];item.setSelected(on);
      ((TextView)item.getChildAt(1)).setTextColor(on?ACCENT:DIM);item.getChildAt(0).invalidate();
      item.setBackground(d.ripple(on?0xff39242f:0,18));
    }
  }
  void drawPage(Page p){
    selectTab(mode);
    content.removeAllViews();displayed.clear();
    if(mode==SEARCH){
      if(searchBar.getParent()==null){
        header.removeAllViews();header.addView(searchBar,line(54));
        post(()->focusSearch());postDelayed(()->focusSearch(),320);postDelayed(()->focusSearch(),850);
      }
      font(query,20);for(int i=1;i<4;i++){TextView btn=(TextView)searchBar.getChildAt(i);font(btn,17);btn.setLayoutParams(box(i==1?68:i==2?96:118,52));}
      results(p);return;
    }
    header.removeAllViews();
    if(mode>=DETAIL)header.addView(action("‹  返回",v->back(),false),box(96,52));
    heading.setText(new String[]{"","首页","我的曲库","搜索","我的歌单","歌单详情","歌曲"}[mode]);
    header.addView(heading,d.weight());
    heading.setPadding(mode>=DETAIL?u(20):0,0,0,0);
    if(mode==TRACKS && requested.equals("最近播放")){
      for(String name:new String[]{"播放","随机"}){
        Entry e=p.action(name);
        header.addView(action(name.equals("播放")?"播放全部":name,v->{if(e!=null)tap(e);else{pendingPlay=name;restoreSteps=0;schedule(0);}},name.equals("播放")),box(110,50));
      }
    }
    if(mode==HOME||mode==LIB){header.addView(action("搜索歌曲、歌手、歌单",v->go(SEARCH),false),box(254,52));}
    else header.addView(action("更多操作",v->nativePage(),false),box(118,50));
    if(mode==HOME)home(p);else if(mode==LIB)library(p);else if(mode==SETS)sets(p);else results(p);
    invalidate();
  }
  void focusSearch(){
    if((preview==0?mode:preview)!=SEARCH || !isShown() || !submitted.isEmpty() || !queuedQuery.isEmpty() || query.hasFocus())return;
    query.requestFocus();keyboard(true);
  }
  void keyboard(boolean show){
    android.view.inputmethod.InputMethodManager imm=(android.view.inputmethod.InputMethodManager)getContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
    if(show)imm.showSoftInput(query,0);else imm.hideSoftInputFromWindow(getWindowToken(),0);
  }
  void submit(){
    String q=query.getText().toString().trim();if(q.isEmpty()){d.b.toast("请输入关键词");return;}
    if(preview==SEARCH){queuedQuery=q;keyboard(false);return;}
    if(!surface.search(q)){nativePage();d.b.toast("请在飞牛搜索框确认搜索");return;}
    submitted=q;keyboard(false);after=SystemClock.uptimeMillis()+60;fastUntil=after+650;fingerprint="";schedule(60);
  }
  TextView action(String label,OnClickListener click,boolean hot){TextView t=d.button(label,click);t.setBackground(d.ripple(hot?RED:PANEL,30));font(t,17);return t;}
  LinearLayout section(){LinearLayout col=d.col();content.addView(col,d.fill());return col;}
  ScrollView scroll(){ScrollView sc=new ScrollView(getContext());sc.setVerticalScrollBarEnabled(false);sc.setFillViewport(true);return sc;}
  void home(Page p){
    LinearLayout col=section();LinearLayout top=d.row();col.addView(top,new LinearLayout.LayoutParams(-1,Math.max(u(96),Math.round(hh*.43f))));
    FrameLayout art=new FrameLayout(getContext());art.setBackground(d.round(PANEL,20));art.setClipToOutline(true);top.addView(art,new LinearLayout.LayoutParams(0,-1,1.8f));
    ImageView image=new ImageView(getContext());image.setScaleType(ImageView.ScaleType.CENTER_CROP);image.setImageDrawable(d.sky.getDrawable());art.addView(image,d.fill());
    View mask=new View(getContext());mask.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0xed190e1c,0x661a101b,0x08100a12}));art.addView(mask,d.fill());
    LinearLayout poster=d.col();poster.setGravity(Gravity.CENTER_VERTICAL);poster.setPadding(u(28),0,u(12),0);art.addView(poster,d.fill());
    if(hh>=u(385)){TextView mark=text("FN MUSIC   /   DRIVE",13,INK);mark.setLetterSpacing(.14f);poster.addView(mark,line(32));}
    TextView title=text("一路好音乐",hh<u(380)?25:38,INK);title.setTypeface(Typeface.DEFAULT_BOLD);poster.addView(title,wrap());
    Entry roam=p.action("漫游");TextView cta=text(roam==null?"打开曲库   ›":"开始漫游   ›",17,ACCENT);poster.addView(cta,line(43));art.setOnClickListener(v->{if(roam==null)go(LIB);else tap(roam);});
    LinearLayout side=d.col();side.setPadding(u(16),0,0,0);top.addView(side,d.weight());
    for(String name:new String[]{"收藏","最近播放"}){
      Entry e=p.action(name);TextView t=text((name.equals("收藏")?"我的收藏":name)+"     ›",20,INK);t.setPadding(u(22),0,0,0);t.setBackground(d.ripple(name.equals("收藏")?0xff502635:0xff293041,16));
      t.setOnClickListener(v->{if(e==null)go(LIB);else{requested=name;tap(e);}});side.addView(t,new LinearLayout.LayoutParams(-1,0,1));if(name.equals("收藏"))side.addView(new View(getContext()),line(12));
    }
    ArrayList<Entry> rows=recent(tracks(p),false);
    TextView recent=text(p.has("最近播放")&&rows.size()>0?"最近播放":"最近添加",22,INK);recent.setTypeface(Typeface.DEFAULT_BOLD);col.addView(recent,line(hh<u(380)?42:64));
    if(rows.isEmpty()){col.addView(action("打开曲库选歌",v->go(LIB),false),line(56));return;}
    grid(col,rows,ww>u(820)?3:2,false,null);
  }
  static final String[] CATEGORIES={"全部歌曲","全部歌手","全部专辑","全部风格","文件夹","歌单","收藏","最近播放","已下载"};
  void library(Page p){
    ArrayList<Entry> entries=new ArrayList<>();for(String name:CATEGORIES){Entry e=p.action(name);if(e!=null)entries.add(e);}
    LinearLayout area=section();ScrollView sc=scroll();area.addView(sc,new LinearLayout.LayoutParams(-1,-1));LinearLayout col=d.col();sc.addView(col);
    LinearLayout row=null;int columns=ww>u(620)?3:2;
    for(int i=0;i<entries.size();i++){
      if(i%columns==0){row=d.row();col.addView(row,new LinearLayout.LayoutParams(-1,Math.max(u(86),hh/((entries.size()+columns-1)/columns))));}
      Entry e=entries.get(i);LinearLayout cell=d.row();cell.setPadding(u(19),0,u(8),0);cell.setBackground(d.ripple(i==0?0xff502635:PANEL,17));
      cell.addView(new Icon(5+i),box(34,34));TextView t=text(e.label,20,INK);t.setPadding(u(16),0,0,0);cell.addView(t,d.weight());
      cell.setOnClickListener(v->{requested=e.label;tap(e);});LinearLayout.LayoutParams lp=d.weight();lp.setMargins(0,u(6),u(14),u(6));row.addView(cell,lp);
    }
    if(row!=null)while(row.getChildCount()<columns)row.addView(new View(getContext()),d.weight());
  }
  final ArrayList<Set<String>> historyPages=new ArrayList<>();
  int historyIndex;
  void clearHistory(){historyPages.clear();historyIndex=0;}
  static String songKey(Entry e){
    String[] parts=e.label.split("\n");StringBuilder key=new StringBuilder(parts[0].trim());
    for(int i=1;i<parts.length;i++){
      String part=parts[i].trim();
      if(part.matches("(刚刚|[0-9]+\\s*(分钟|小时|天|秒)前|今天|昨天|前天|[0-9]{4}[-./年][0-9]{1,2}[-./月][0-9]{1,2}日?)(\\s+.*)?|[0-9]{1,2}:[0-9]{2}(:[0-9]{2})?"))continue;
      key.append('\n').append(part);
    }
    return key.toString();
  }
  ArrayList<Entry> recent(ArrayList<Entry> rows,boolean paged){
    Set<String> seen=new HashSet<>();
    int index=paged?Math.min(historyIndex,historyPages.size()):0;
    for(int i=0;i<index;i++)seen.addAll(historyPages.get(i));
    ArrayList<Entry> unique=new ArrayList<>();Set<String> keys=new HashSet<>();
    for(Entry e:rows){String key=songKey(e);keys.add(key);if(seen.add(key))unique.add(e);}
    if(paged){
      if(index==historyPages.size())historyPages.add(keys);else historyPages.set(index,keys);
    }
    return unique;
  }
  ArrayList<Entry> tracks(Page p){
    ArrayList<Entry> result=new ArrayList<>();
    for(Entry e:p.items){if(!e.tap()||e.edit||e.label.isEmpty()||e.rect.height()<d.dp(42)||e.rect.height()>d.dp(132))continue;
      if(e.label.contains("\n") && !e.title().matches("歌曲|歌手|专辑|歌单|单曲|综合") && e.label.split("\n").length<=4)result.add(e);
    }return result;
  }
  void sets(Page p){
    LinearLayout col=section();ArrayList<Entry> rows=new ArrayList<>();
    for(Entry e:p.items)if(e.tap() && e.rect.height()>d.dp(82) && !e.label.isEmpty() && !e.label.equals("歌单"))rows.add(e);
    if(rows.isEmpty())col.addView(action("查看或新建歌单",v->nativePage(),false),line(60));
    else grid(col,rows,ww>u(800)?4:2,true,p.scroll);
  }
  void results(Page p){
    ArrayList<Entry> rows=tracks(p);LinearLayout row=d.row();content.addView(row,d.fill());
    if(mode==DETAIL){
      Entry albumName=null;
      for(int i=0;i<p.items.size();i++){
        Entry e=p.items.get(i);if(e.label.matches("(共\\s*)?\\d+\\s*首.*")){
          count=e.label;for(int j=i-1;j>=0;j--){Entry before=p.items.get(j);if(!before.tap() && !before.label.isEmpty()){detail=before.title();albumName=before;break;}}break;
        }
      }
      LinearLayout left=d.col();left.setGravity(Gravity.CENTER);int width=Math.min(ww/3,u(330));row.addView(left,new LinearLayout.LayoutParams(width,-1));
      int edge=Math.min(width-u(38),hh-u(163));if(edge>u(68)){
        FrameLayout art=sleeve(detail.isEmpty()?requested:detail,2);left.addView(art,new LinearLayout.LayoutParams(edge,edge));
        if(albumName!=null && albumName.rect.top>d.dp(255)){
          int side=Math.min(p.width/2,albumName.rect.top-d.dp(124));copyCover(albumName,art,(p.width-side)/2,albumName.rect.top-d.dp(18)-side,side,400);
        }
      }
      TextView name=text(detail.isEmpty()?requested:detail,24,INK);name.setGravity(Gravity.CENTER);name.setTypeface(Typeface.DEFAULT_BOLD);left.addView(name,line(48));
      if(!count.isEmpty()){TextView n=text(count,16,DIM);n.setGravity(Gravity.CENTER);left.addView(n,line(33));}
      LinearLayout transport=d.row();left.addView(transport,new LinearLayout.LayoutParams(width-u(14),u(60)));
      for(String s:new String[]{"播放","随机"}){Entry e=p.action(s);TextView t=action(s.equals("播放")?"播放全部":s,v->{if(e!=null)tap(e);else{pendingPlay=s;restoreSteps=0;}},s.equals("播放"));LinearLayout.LayoutParams lp=d.weight();lp.setMargins(u(4),u(4),u(4),u(4));transport.addView(t,lp);}
    }else if(mode==TRACKS){for(String s:new String[]{"全部歌曲","最近播放","收藏"})if(p.has(s))requested=s;heading.setText(requested);}
    boolean history=mode==TRACKS && requested.equals("最近播放");
    boolean repeated=false;
    if(history && !rows.isEmpty()){rows=recent(rows,true);repeated=rows.isEmpty();}
    LinearLayout col=d.col();row.addView(col,d.weight());
    if(repeated){col.addView(text("本页歌曲已在前面显示",19,DIM),line(56));grid(col,rows,1,false,p.scroll);return;}
    if(mode==SEARCH){
      LinearLayout filters=d.row();for(Entry e:p.items)if(e.tap()&&e.title().matches("单曲|歌曲|歌手|专辑|歌单|综合"))filters.addView(action(e.title(),v->tap(e),false),box(92,49));
      if(filters.getChildCount()>0)col.addView(filters,line(58));
    }
    if(rows.isEmpty()){
      String message=mode==SEARCH?(submitted.isEmpty()?"输入关键词，搜索你的飞牛曲库":"暂无匹配结果，试试其他关键词"):"暂无可显示的歌曲";
      for(Entry e:p.items)if(e.label.contains("未找到")||e.label.contains("无结果")||e.label.contains("暂无")||e.label.contains("没有找到"))message=e.label;
      col.setGravity(Gravity.CENTER);TextView t=text(message,21,DIM);t.setGravity(Gravity.CENTER);col.addView(t,line(70));col.addView(action("查看飞牛原页",v->nativePage(),false),box(170,54));
    }else grid(col,rows,mode==DETAIL||ww<u(670)?1:2,false,p.scroll);
  }
  void grid(LinearLayout parent,List<Entry> rows,int columns,boolean albums,Entry scroll){
    ScrollView sc=scroll();parent.addView(sc,new LinearLayout.LayoutParams(-1,0,1));LinearLayout col=d.col();sc.addView(col);LinearLayout row=null;
    for(int i=0;i<rows.size();i++){
      if(i%columns==0){row=d.row();col.addView(row,new LinearLayout.LayoutParams(-1,albums?Math.min(ww/columns+u(72),u(335)):u(77)));}
      Entry e=rows.get(i);LinearLayout cell=albums?d.col():d.row();cell.setGravity(albums?Gravity.CENTER:Gravity.CENTER_VERTICAL);cell.setBackground(d.ripple(0,12));cell.setFocusable(true);
      cell.setPadding(u(5),u(6),u(12),u(6));boolean set=albums||e.sub().matches("\\d+\\s*首.*");
      int edge=albums?Math.min(ww/columns-u(26),u(244)):u(56);
      FrameLayout image=sleeve(e.title(),i);cell.addView(image,new LinearLayout.LayoutParams(edge,edge));
      if(!albums && !set)cover(e,image);
      else if(albums)playlistCover(e,image);
      LinearLayout meta=d.col();meta.setGravity(Gravity.CENTER_VERTICAL);meta.setPadding(albums?u(6):u(16),albums?u(7):0,0,0);cell.addView(meta,albums?new LinearLayout.LayoutParams(edge,u(66)):d.weight());
      TextView name=text(e.title(),19,INK);if(!set)displayed.put(name,e);name.setTypeface(Typeface.DEFAULT_BOLD);meta.addView(name,line(29));meta.addView(text(e.sub(),15,DIM),line(24));
      cell.setOnClickListener(v->{if(set)requested=e.title();tap(e);});row.addView(cell,d.weight());
    }
    if(row!=null)while(row.getChildCount()<columns)row.addView(new View(getContext()),d.weight());
    if(scroll!=null && (scroll.actions&48)!=0 && !fingerprint.isEmpty()){
      LinearLayout pager=d.row();pager.setGravity(Gravity.CENTER);parent.addView(pager,line(54));
      for(int i=0;i<2;i++){
        boolean next=i==1;int what=next?AccessibilityNodeInfo.ACTION_SCROLL_FORWARD:AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
        TextView btn=action(next?"下一页  ›":"‹  上一页",v->{if(surface.doAction(scroll,what)){
          if(mode==TRACKS && requested.equals("最近播放"))historyIndex=Math.max(0,Math.min(historyPages.size(),historyIndex+(next?1:-1)));
          after=SystemClock.uptimeMillis()+350;fingerprint="";schedule(350);
        }else d.b.toast("已到列表边界");},false);
        btn.setEnabled((scroll.actions&(next?16:32))!=0);btn.setAlpha(btn.isEnabled()?1:.4f);pager.addView(btn,box(132,48));
      }
    }
  }
  FrameLayout sleeve(String name,int i){
    FrameLayout wrap=new FrameLayout(getContext());int[] colors={0xffb64d42,0xff546f86,0xff87546d,0xff596e59,0xff957342};
    GradientDrawable bg=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{colors[i%5],0xff211621});bg.setCornerRadius(u(10));wrap.setBackground(bg);wrap.setClipToOutline(true);
    View disc=new View(getContext()){
      protected void onDraw(Canvas c){float w=getWidth(),r=w*.41f;Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);ink.setColor(0xcc18141d);c.drawCircle(w*.62f,w*.55f,r,ink);ink.setStyle(Paint.Style.STROKE);ink.setStrokeWidth(w*.005f);ink.setColor(0x30fff1eb);for(int k=1;k<=5;k++)c.drawCircle(w*.62f,w*.55f,r*(.44f+k*.09f),ink);ink.setStyle(Paint.Style.FILL);ink.setColor(ACCENT);c.drawCircle(w*.62f,w*.55f,r*.28f,ink);ink.setColor(NIGHT);c.drawCircle(w*.62f,w*.55f,r*.05f,ink);}
    };wrap.addView(disc,d.fill());return wrap;
  }
  static SurfaceView findSurface(View v){if(v instanceof SurfaceView)return (SurfaceView)v;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){SurfaceView s=findSurface(g.getChildAt(i));if(s!=null)return s;}}return null;}
  void playlistCover(Entry e,FrameLayout slot){
    if(e.rect.height()<e.rect.width()||e.rect.width()>current.width*.65f)return;
    copyCover(e,slot,e.rect.left,e.rect.top,e.rect.width(),360);
  }
  void cover(Entry e,FrameLayout slot){
    if(mode==SEARCH||e.rect.height()<d.dp(60))return;
    int edge=d.dp(46);
    copyCover(e,slot,e.rect.left+d.dp(17),e.rect.centerY()-edge/2,edge,100);
  }
  void copyCover(Entry e,FrameLayout slot,int x,int y,int edge,int resolution){
    if(Build.VERSION.SDK_INT<26)return;
    String key=fingerprint;
    slot.postDelayed(()->{
      if(!slot.isShown() || !key.equals(fingerprint) || !active || goal!=0 || leaving!=0 || manual || current.editors!=0)return;
      try{
        Page p=surface.snapshot();if(identify(p)!=mode || p.editors!=0)return;
        boolean match=false;for(Entry item:p.items)if(item.id==e.id && item.label.equals(e.label)&&item.rect.equals(e.rect))match=true;
        if(!match)return;
        SurfaceView s=findSurface(d.flutter);if(s==null || !s.getHolder().getSurface().isValid())return;
        if(x<0 || y<d.dp(80)||x+edge>s.getWidth()||y+edge>s.getHeight()-d.dp(88))return;
        Bitmap bmp=Bitmap.createBitmap(resolution,resolution,Bitmap.Config.ARGB_8888);
        PixelCopy.request(s,new Rect(x,y,x+edge,y+edge),bmp,code->{if(code==PixelCopy.SUCCESS && slot.isShown() && key.equals(fingerprint)){
          int rgb=bmp.getPixel(resolution/4,resolution/4);if(Math.abs(Color.red(rgb)-Color.green(rgb))<6 && Math.abs(Color.blue(rgb)-Color.red(rgb))<7 && Color.red(rgb)<75)return;
          ImageView art=new ImageView(getContext());art.setImageBitmap(bmp);art.setScaleType(ImageView.ScaleType.CENTER_CROP);slot.addView(art,d.fill());
        }},d.b.main);
      }catch(ReflectiveOperationException|RuntimeException ignored){}
    },1050);
  }
  final class Icon extends View {
    final int id;final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    Icon(int value){super(d.host);id=value;p.setStrokeWidth(1.8f);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);p.setStyle(Paint.Style.STROKE);}
    protected void onDraw(Canvas c){c.scale(getWidth()/24f,getHeight()/24f);p.setColor(id>4||((View)getParent()).isSelected()?ACCENT:DIM);p.setAlpha(255);Path a=new Path();
      switch(id){
        case 1:a.moveTo(3,10);a.lineTo(12,3);a.lineTo(21,10);a.lineTo(21,21);a.lineTo(14,21);a.lineTo(14,15);a.lineTo(10,15);a.lineTo(10,21);a.lineTo(3,21);a.close();c.drawPath(a,p);break;
        case 2:case 8:for(int i=0;i<4;i++){int x=3+10*(i%2),y=3+10*(i/2);c.drawRoundRect(x,y,x+7,y+7,1.5f,1.5f,p);}break;
        case 3:c.drawCircle(10,10,7,p);c.drawLine(15,15,21,21,p);break;
        case 6:c.drawCircle(12,7,4,p);c.drawArc(4,14,20,26,180,180,false,p);break;
        case 7:c.drawCircle(12,12,9,p);c.drawCircle(12,12,2,p);c.drawArc(6,6,18,18,185,65,false,p);break;
        case 9:a.moveTo(3,6);a.lineTo(9,6);a.lineTo(11,8);a.lineTo(21,8);a.lineTo(21,20);a.lineTo(3,20);a.close();c.drawPath(a,p);break;
        case 11:a.moveTo(12,21);a.cubicTo(-6,9,6,-1,12,7);a.cubicTo(18,-1,30,9,12,21);c.drawPath(a,p);break;
        case 12:c.drawCircle(12,12,9,p);c.drawLine(12,6,12,12,p);c.drawLine(12,12,16,14,p);break;
        case 13:c.drawLine(12,3,12,16,p);c.drawLine(7,11,12,16,p);c.drawLine(17,11,12,16,p);c.drawLine(4,21,20,21,p);break;
        default:c.drawCircle(15,18,3,p);c.drawLine(18,18,18,4,p);c.drawLine(18,4,21,6,p);for(int i=0;i<3;i++)c.drawLine(3,5+i*5,i==2?7:12,5+i*5,p);
      }
    }
  }
}
