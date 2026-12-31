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
  static final int DIM=0xffd7cbd0, ACCENT=0xffffb2a0, PANEL=0xff28232b;
  final ImageView ambient;
  ImageView panorama;
  int drawnMode;
  Bitmap thumbArt;
  // Only validated 100px track crops. Never recycle on eviction: Deck may still display one.
  final android.util.LruCache<String,Bitmap> listCovers=new android.util.LruCache<>(64);
  private static final java.util.regex.Pattern UNKNOWN_ARTIST=java.util.regex.Pattern.compile("(?i)未知(歌手|艺术家)?|unknown( artist)?|<unknown>|-");
  private static final java.util.regex.Pattern ARTIST_BREAK=java.util.regex.Pattern.compile("\\s+[·•|–—-]\\s+");
  private static final java.util.regex.Pattern TRACK_COUNT=java.util.regex.Pattern.compile("\\d+\\s*首.*");
  static String coverKey(String title,String artist){
    if(title==null || artist==null)return "";
    title=title.trim();artist=artist.trim();
    if(title.isEmpty() || artist.isEmpty() || title.contains("\n") || artist.contains("\n") ||
        UNKNOWN_ARTIST.matcher(artist).matches())return "";
    return "track/"+title+"\n"+artist;
  }
  static String rowCoverKey(Entry e){
    String[] lines=songKey(e).split("\n",3);
    return lines.length<2?"":coverKey(e.title(),ARTIST_BREAK.split(lines[1],2)[0]);
  }
  Bitmap matchedCover(String title,String artist){
    Bitmap bmp=listCovers.get(coverKey(title,artist));
    return bmp==null || bmp.isRecycled()?null:bmp;
  }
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
  final Map<TextView,FrameLayout> artSlots=new HashMap<>();
  private final Set<TextView> albumRows=new HashSet<>();
  final Map<TextView,Entry> categoryArt=new LinkedHashMap<>();
  final ImageView liveCover;
  final PlayingMark playingMark;
  final class PlayingMark extends View {
    final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    PlayingMark(){super(d.host);paint.setColor(ACCENT);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
    protected void onDraw(Canvas canvas){
      boolean moving=d.b.playing() && isShown() && getWindowVisibility()==VISIBLE && d.glass.motion();
      double t=moving?SystemClock.uptimeMillis()*.006:0;
      float w=getWidth()/9f,h=getHeight();
      for(int i=0;i<4;i++){
        float span=h*(float)(.28+.13*Math.sin(t*(1+i*.22)+i*2.1));float x=(.4f+2.2f*i)*w;
        canvas.drawRoundRect(x,h*.5f-span,x+w,h*.5f+span,w/2,w/2,paint);
      }
      if(moving)postInvalidateDelayed(90);
    }
  }
  final EditText query;
  final LinearLayout searchBar;
  String submitted="",pendingPlay="";
  final SearchState searchState=new SearchState();
  void resetSearch(){
    cancelDismiss();searchState.clear();submitted=queuedQuery="";fingerprint="";
  }
  int restoreSteps,restoreMode,restorePhase;
  boolean fromSets;
  String firstLabel="";
  long restoreDeadline,restoreStable;
  String restoreFrame="",restoreTitle="";
  boolean active,small,manual,disabled;
  int mode,goal,steps,unit,ww,hh,lastWidth,lastHeight;
  long after,unknownSince,routeDeadline;
  int leaving, candidate, selectedTab,preview;
  final Page[] cached=new Page[5];
  String queuedLabel="",queuedQuery="";
  boolean queuedTap;
  private Page previewPage;
  void discardPreview(){previewPage=null;preview=0;queuedTap=false;queuedLabel=queuedQuery="";}
  void forgetPages(){Arrays.fill(cached,null);discardPreview();}
  void previewTab(int dest){
    int actual=mode;preview=dest;fingerprint="";mode=dest;
    try{
      if(dest==SEARCH){submitted="";query.setText("");drawPage(new Page());}
      else if(cached[dest]!=null){drawPage(cached[dest]);previewPage=cached[dest];}
      else if(dest==LIB){
        Page layout=new Page();
        for(String name:CATEGORIES)layout.items.add(new Entry(-1,1,name,new Rect(),false));
        drawPage(layout);
      }else{
        header.removeAllViews();content.removeAllViews();clearGrid();
        heading.setText(dest==SETS?"我的歌单":"首页");heading.setPadding(0,0,0,0);header.addView(heading,d.weight());
      }
    }finally{mode=actual;}
  }
  void resolvePreview(Page p){
    String label=queuedLabel,q=queuedQuery;boolean act=queuedTap;
    discardPreview();
    if(mode==SEARCH){
      if(!q.isEmpty()){int serial=editSerial;post(()->{if(serial==editSerial && mode==SEARCH && goal==0 && q.equals(query.getText().toString().trim()))submit();});}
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
  private String detailCoverKey="",albumArtist="";
  Bitmap detailArt;
  FrameLayout detailSlot;
  final Runnable watch=new Runnable(){public void run(){
    if(!isAttachedToWindow() || d.b.queueBusy()) return;
    try{if((!small || (d.originalWide() && d.original.isShown())) && getWindowVisibility()==VISIBLE && d.host.hasWindowFocus() && !d.full) sync();}
    catch(ReflectiveOperationException | RuntimeException | LinkageError ex){
      disabled=true;active=false;show();EventLog.log("UI","保留飞牛原页 "+ex.getClass().getSimpleName());return;
    }
    long now=SystemClock.uptimeMillis();
    boolean busy=goal!=0 || leaving!=0;
    if(active && !manual && !d.originalWide() && unknownSince!=0){schedule(160);return;}
    if(!busy && loading.getVisibility()==VISIBLE)navPending(false);
    boolean quiet=d.originalWide() && !busy && !d.b.voiceBusy();
    long delay=active?390:750;
    if(quiet)delay=active?1300:650;
    else if(busy || now<fastUntil)delay=Math.max(32,after-now);
    else if(active && mode==SEARCH && isShown() && !manual && !returning && !d.b.voiceBusy() && pendingPlay.isEmpty()){
      // A tap or an edit schedules its own wake-up. Check the host more closely
      // while awaiting a reply, less often once the visible art has settled.
      if(searchState.status==SearchState.Status.LOADING)delay=150;
      else if(searchState.status==SearchState.Status.RESULTS && now>transitionUntil && covers==null && coverRechecks==0)delay=780;
    }
    if(scrollDeadline>0 && isShown() && d.host.hasWindowFocus())delay=Math.min(delay,Math.max(after-now,Math.min(64,Math.max(16,scrollDeadline-now))));
    schedule(delay);
  }};
  Cockpit(Deck deck){
    super(deck.host);d=deck;surface=new MusicSurface(d.flutter);
    liveCover=new ImageView(getContext());liveCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
    playingMark=new PlayingMark();
    setBackgroundColor(NIGHT);
    ambient=new ImageView(getContext());ambient.setScaleType(ImageView.ScaleType.CENTER_CROP);addView(ambient,d.fill());
    root=d.col();root.setClickable(true);addView(root,d.fill());
    LinearLayout work=d.row();root.addView(work,new LinearLayout.LayoutParams(-1,0,1));
    rail=d.col();rail.setGravity(Gravity.CENTER_HORIZONTAL);work.addView(rail,d.fixed(120,1));
    rail.setBackground(d.round(0x4014101d,27));
    ImageView logo=new ImageView(getContext());logo.setImageDrawable(d.host.getApplicationInfo().loadIcon(d.host.getPackageManager()));logo.setContentDescription("飞牛音乐");rail.addView(logo,d.fixed(58,58));
    String[] names={"首页","曲库","搜索","歌单"};
    for(int i=0;i<4;i++){
      final int dest=i+1;LinearLayout item=d.row();item.setGravity(Gravity.CENTER);item.setFocusable(true);item.setOnClickListener(v->go(dest));
      item.addView(new Icon(dest),d.fixed(28,28));TextView t=d.label(names[i],18,INK);t.setGravity(Gravity.CENTER);item.addView(t,d.fixed(60,48));
      rail.addView(item,new LinearLayout.LayoutParams(-1,0,1));nav[i]=item;d.glass.press(item);
    }
    original=d.button("更多",v->more());rail.addView(original,d.wide(54));
    original.setOnLongClickListener(v->{d.adjustDock();return true;});
    main=d.col();work.addView(main,d.weight());header=d.row();main.addView(header,d.wide(80));
    heading=d.label("",34,INK);heading.setTypeface(Typeface.DEFAULT_BOLD);sub=d.label("",17,DIM);
    FrameLayout panel=new FrameLayout(getContext());main.addView(panel,new LinearLayout.LayoutParams(-1,0,1));
    content=new FrameLayout(getContext());panel.addView(content,d.fill());
    loading=new ProgressBar(getContext(),null,android.R.attr.progressBarStyleHorizontal);
    loading.setIndeterminate(true);loading.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT));
    loading.setVisibility(GONE);panel.addView(loading,new FrameLayout.LayoutParams(-1,d.dp(5),Gravity.TOP));
    meter=new ProgressBar(getContext(),null,android.R.attr.progressBarStyleHorizontal);meter.setMax(10000);meter.setProgressTintList(android.content.res.ColorStateList.valueOf(RED));meter.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff403740));root.addView(meter,d.wide(4));
    bar=d.row();bar.setBackground(d.glass.panel(26));root.addView(bar,d.wide(90));
    LinearLayout meta=d.row();meta.setOnClickListener(v->open(0));meta.setBackground(d.ripple(0,12));bar.addView(meta,d.weight());
    thumb=new ImageView(getContext());thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);thumb.setBackground(d.round(PANEL,9));thumb.setClipToOutline(true);meta.addView(thumb,d.fixed(60,60));
    LinearLayout text=d.col();text.setGravity(Gravity.CENTER_VERTICAL);meta.addView(text,d.weight());song=d.label("",20,INK);song.setTypeface(Typeface.DEFAULT_BOLD);by=d.label("",15,DIM);text.addView(song,wrap());text.addView(by,wrap());
    bar.addView(d.new Transport(-1,"上一首",v->d.controls.getChildAt(1).callOnClick()),d.fixed(80,68));
    play=d.new Transport(0,"播放",v->d.b.playPressed());bar.addView(play,d.fixed(60,60));
    bar.addView(d.new Transport(1,"下一首",v->d.controls.getChildAt(3).callOnClick()),d.fixed(80,68));
    bar.addView(d.button("歌词",v->open(1)),d.fixed(92,56));bar.addView(d.button("队列",v->open(2)),d.fixed(92,56));
    searchBar=d.row();query=new EditText(new android.view.ContextThemeWrapper(getContext(),android.R.style.Theme_Material_NoActionBar));
    query.setOnTouchListener((v,event)->{if(event.getActionMasked()==MotionEvent.ACTION_DOWN)cancelDismiss();return false;});
    query.addTextChangedListener(new android.text.TextWatcher(){
      public void beforeTextChanged(CharSequence s,int start,int count,int after){}
      public void onTextChanged(CharSequence s,int start,int before,int count){}
      public void afterTextChanged(android.text.Editable text){
        if(searchState.term.isEmpty() || searchState.term.equals(text.toString().trim()))return;
        resetSearch();
        redrawSearch();
      }
    });
    query.setSingleLine(true);query.setHint("搜索歌曲、歌手或歌单");query.setTextColor(INK);query.setHintTextColor(DIM);query.setBackground(d.glass.surface(28,false));query.setPadding(d.dp(20),0,d.dp(16),0);
    query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH|android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
    query.setOnEditorActionListener((v,id,event)->{if(id==3 || (event!=null && event.getKeyCode()==66 && event.getAction()==0)){submit();return true;}return false;});
    searchBar.addView(query,d.weight());searchBar.addView(d.button("清空",v->{cancelDismiss();query.setText("");query.requestFocus();keyboard(true);}),d.fixed(75,54));
    searchBar.addView(action("搜索",v->submit(),true),d.fixed(105,54));
    setVisibility(GONE);
  }
  void start(){d.root.post(watch);}
  protected void onDetachedFromWindow(){d.root.removeCallbacks(watch);removeCallbacks(watch);super.onDetachedFromWindow();}
  int u(float n){return Math.round(n*unit/100f);}
  LinearLayout.LayoutParams wrap(){return new LinearLayout.LayoutParams(-1,-2);}
  LinearLayout.LayoutParams box(int w,int h){return new LinearLayout.LayoutParams(u(w),u(h));}
  LinearLayout.LayoutParams line(int h){return new LinearLayout.LayoutParams(-1,u(h));}
  // Scale ink only. Keep cell dimensions, host crop coordinates and hit areas intact.
  private float inkScale=1f;
  void font(TextView t,int n){d.size(t,inkScale*u(n)/d.uiScale);}
  TextView text(String s,int n,int color){TextView t=d.label(s,16,color);font(t,n);return t;}
  private int lastTop=-1,lastBottom,lastRight,lastFont;
  private float lastScale;
  void resize(boolean minimal){
    small=minimal;int w=d.root.getWidth(),h=d.root.getHeight();
    if(small || d.full){show();return;}
    d.glass.refreshAmbient();
    int available=h-d.insetTop-d.insetBottom, width=w-d.insetRight;
    // Repeated insets and returning from full screen need a visibility update,
    // not a new layout for every rail item and footer button.
    if(width==lastWidth && available==lastHeight && lastTop==d.insetTop && lastBottom==d.insetBottom
        && lastRight==d.insetRight && lastScale==d.uiScale && lastFont==d.fontPercent){show();return;}
    lastWidth=width;lastHeight=available;lastTop=d.insetTop;lastBottom=d.insetBottom;
    lastRight=d.insetRight;lastScale=d.uiScale;lastFont=d.fontPercent;fingerprint="";previewPage=null;
    unit=Math.round(100*d.uiScale);
    loading.getLayoutParams().height=u(5);
    query.setPadding(u(20),0,u(16),0);
    boolean tight=available<u(520)||width<u(980);
    float scale=tight?1f:.86f;
    if(inkScale!=scale){inkScale=scale;fingerprint="";for(View item:nav)((ViewGroup)item).getChildAt(0).invalidate();}
    int rw=u(tight?94:154),bh=u(tight?68:90),top=d.insetTop+u(tight?1:12),bottom=d.insetBottom;
    root.setPadding(0,top,d.insetRight,bottom);rail.setLayoutParams(new LinearLayout.LayoutParams(rw,-1));rail.setPadding(u(9),u(6),u(9),u(6));
    rail.getChildAt(0).setLayoutParams(box(52,tight?0:70));
    for(View v:nav){LinearLayout item=(LinearLayout)v;item.getChildAt(0).setVisibility(tight?GONE:VISIBLE);item.getChildAt(0).setLayoutParams(box(24,24));item.getChildAt(1).setLayoutParams(box(62,46));font((TextView)item.getChildAt(1),19);}
    original.setLayoutParams(line(tight?48:62));font(original,19);
    main.setPadding(u(16),0,u(30),u(12));int headerHeight=u(tight?60:86);header.setLayoutParams(line(tight?60:86));
    font(heading,tight?26:33);font(sub,16);
    ww=w-rw-u(46)-d.insetRight;hh=h-top-bottom-headerHeight-bh-d.dp(4)-u(12);
    LinearLayout.LayoutParams strip=new LinearLayout.LayoutParams(-1,bh);strip.setMargins(u(14),0,u(14),0);bar.setLayoutParams(strip);
    LinearLayout.LayoutParams track=d.wide(4);track.setMargins(u(44),0,u(44),0);meter.setLayoutParams(track);
    bar.setPadding(u(16),0,u(16),0);
    int room=available-bh-d.dp(4)-(top-d.insetTop)-u(tight?60:144);
    int space=Math.max(0,(room/4-u(68))/2);
    for(View v:nav){LinearLayout.LayoutParams pos=new LinearLayout.LayoutParams(-1,0,1);pos.setMargins(0,space,0,space);v.setLayoutParams(pos);}
    int edge=tight?49:61;thumb.setLayoutParams(box(edge,edge));((View)song.getParent()).setPadding(u(16),0,u(12),0);font(song,19);font(by,15);
    for(int i=1;i<6;i++){View v=bar.getChildAt(i);v.setLayoutParams(box(i==2?edge:tight?62:91,i==2?edge:tight?54:68));if(i>3)font((TextView)v,18);}
    show();requestLayout();
  }
  void show(){
    boolean on=active&&!small&&!d.full&&!manual&&!disabled&&!d.originalWide();
    d.setImportantForAccessibility(on?IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS:IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    setVisibility(on?VISIBLE:GONE);
    // This opaque full-window layer covers the entire second player. Keep its
    // measurements and session alive, but don't composite its backdrop underneath.
    float deckAlpha=on?0f:1f;
    if(d.getAlpha()!=deckAlpha){
      d.setAlpha(deckAlpha);
      if(!on)d.updateSeek(d.b.position());
    }
    d.syncMotion();
    d.flutter.setImportantForAccessibility(on||d.full?IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS:IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    if(!d.full){
      String action=manual?"车机":"全屏";
      if(!action.contentEquals(d.expand.getText()))d.expand.setText(action);
    }
    if(!on && !d.full && !manual && !small && mode==0) d.hint.setText("登录飞牛音乐，打开你的车载曲库");
    d.header.setVisibility(!on && d.b.title.isEmpty() && !manual && !d.full ? INVISIBLE : VISIBLE);
  }
  void more(){
    if(d.menu!=null && d.menu.isShowing())return;
    keyboard(false);
    DriveMenu menu=new DriveMenu(d,"更多");
    menu.item("切到飞牛音源","切换   ›",false,d.b::switchSource);
    menu.item("车机连接状态","查看   ›",false,d::diagnostics);
    menu.item("飞牛设置","缓存与版本   ›",false,()->NativeSettings.open(this));
    menu.item("底栏高度",(d.dockPercent==0?"系统":d.dockPercent+"%")+"   ›",false,d::adjustDock);
    menu.item("显示与歌词","调整   ›",false,d::displayOptions);
    menu.item(d.widePreferred?"大按钮布局":"原版横屏布局","切换   ›",false,()->d.switchLayout(!d.widePreferred));
    if(!d.widePreferred)menu.item("飞牛原版页面","全宽打开   ›",false,this::nativePage);
    menu.show();
  }
  boolean returning, automaticFallback;
  long transitionUntil;
  void fallback(){
    nativePage();automaticFallback=true;
  }
  int returnSteps;
  long returnUntil;
  String lastReturnPage="";
  void nativePage(){
    if(d.b.queueBusy()){d.b.nativeQueue.cancel();return;}
    if(d.b.nativeQueue!=null)d.b.nativeQueue.invalidate();
    keyboard(false);forgetPages();manual=true;automaticFallback=false;returning=false;goal=leaving=0;pendingPlay="";navPending(false);
    d.fit();d.render();
  }
  void resumeCar(){
    if(!manual)return;
    keyboard(false);manual=false;fingerprint="";active=mode!=0;unknownSince=0;after=0;
    returning=true;returnSteps=0;lastReturnPage="";returnUntil=SystemClock.uptimeMillis()+4500;
    d.fit();d.render();schedule(80);
  }
  void restorePage(Page p,long now){
    if(now>=returnUntil || returnSteps>=6){
      returning=false;nativePage();d.b.toast("请先返回飞牛首页，再点「返回车机」");return;
    }
    String key=p.key();if(key.isEmpty()||key.equals(lastReturnPage))return;
    Entry back=p.tabs()?p.action("首页"):p.back();
    if(back!=null && surface.doAction(back,AccessibilityNodeInfo.ACTION_CLICK)){
      lastReturnPage=key;returnSteps++;after=now+220;
    }
  }
  void open(int page){d.change(page);if(!d.full)d.toggle();}
  int coverRechecks;
  long nextCoverCheck;
  void clearGrid(){
    previewPage=null;coverRechecks=0;
    if(covers!=null)covers.cancel();
    detailSlot=null;if(mode!=DETAIL)detailArt=null;
    displayed.clear();artSlots.clear();albumRows.clear();categoryArt.clear();panorama=null;
    if(playingMark.getParent()!=null)((ViewGroup)playingMark.getParent()).removeView(playingMark);
    if(liveCover.getParent()!=null)((ViewGroup)liveCover.getParent()).removeView(liveCover);
    liveCover.animate().cancel();liveCover.setTag(null);liveCover.setImageDrawable(null);
  }
  void playState(){
    if(song==null)return;
    boolean ready=!d.b.title.isEmpty();
    TextView activeName=null;int matches=0;
    // Artist play-all can omit ALBUM. Only use the exact artist shown by the
    // album header in that case, and never guess between two same-title rows.
    TextView albumMatch=null;
    if(ready && !albumRows.isEmpty() && (d.b.album.isEmpty()
        ? !albumArtist.isEmpty() && albumArtist.equals(d.b.artist)
        : d.b.album.equals(detail.isEmpty()?requested:detail))){
      for(TextView name:albumRows)if(d.b.title.contentEquals(name.getText())){
        if(albumMatch!=null){albumMatch=null;break;}
        albumMatch=name;
      }
    }
    for(Map.Entry<TextView,Entry> row:displayed.entrySet()){
      Entry e=row.getValue();
      boolean highlight=albumRows.contains(row.getKey())?albumMatch==row.getKey():
          ready && d.b.title.equals(e.title()) && (d.b.artist.isEmpty() || e.sub().contains(d.b.artist));
      if(mode==SEARCH && artSlots.containsKey(row.getKey())){
        View cell=(View)artSlots.get(row.getKey()).getParent();
        if(cell!=null && cell.isSelected()!=highlight){
          cell.setSelected(highlight);cell.setBackground(highlight?d.glass.surface(16,true):d.ripple(0,12));
        }
      }
      if(highlight){activeName=row.getKey();matches++;}
      int color=highlight?ACCENT:INK;if(row.getKey().getCurrentTextColor()!=color)row.getKey().setTextColor(color);
    }
    FrameLayout slot=matches==1?artSlots.get(activeName):null;
    LinearLayout cell=slot==null?null:(LinearLayout)slot.getParent();
    if(playingMark.getParent()!=cell){
      if(playingMark.getParent()!=null)((ViewGroup)playingMark.getParent()).removeView(playingMark);
      if(cell!=null){LinearLayout.LayoutParams mark=box(21,22);mark.leftMargin=u(10);cell.addView(playingMark,1,mark);}
    }
    playingMark.setVisibility(d.b.playing()?VISIBLE:GONE);
    if(cell!=null)playingMark.invalidate();
    Bitmap currentArt=d.b.art;
    if(currentArt==null || currentArt.isRecycled())currentArt=matchedCover(d.b.title,d.b.artist);
    // A captured row already owns its image. Only fill an empty sleeve for an exact match.
    if(slot!=null && (currentArt==null || slot.getTag() instanceof Bitmap ||
        !coverKey(d.b.title,d.b.artist).equals(mode==SEARCH?rowCoverKey(displayed.get(activeName)):slot.getTag())))slot=null;
    if(liveCover.getParent()!=slot){
      if(liveCover.getParent()!=null)((ViewGroup)liveCover.getParent()).removeView(liveCover);
      if(slot!=null)slot.addView(liveCover,d.fill());
    }
    Bitmap image=slot==null?null:currentArt;
    if(liveCover.getTag()!=image){liveCover.setTag(image);liveCover.setImageBitmap(image);if(image!=null)d.glass.enter(liveCover,0,190);}
    String title=ready?d.b.title:"飞牛音乐";
    if(!title.contentEquals(song.getText())){song.setText(title);d.glass.enter(song,5,210);}subtitle();
    if(thumbArt!=currentArt || thumb.getDrawable()==null){
      thumbArt=currentArt;
      if(thumbArt!=null && !thumbArt.isRecycled())thumb.setImageBitmap(thumbArt);
      else if(d.sky.getDrawable() instanceof BitmapDrawable)thumb.setImageBitmap(((BitmapDrawable)d.sky.getDrawable()).getBitmap());
      d.glass.enter(thumb,0,230);
    }
    for(int i=1;i<=3;i++){
      View button=bar.getChildAt(i);
      boolean enabled=button==play || (ready && d.b.controls!=null);
      button.setEnabled(enabled);button.setAlpha(enabled?1:.45f);
    }
    play.setContentDescription(d.b.pauseAvailable()?"暂停":ready?"继续播放":"播放");play.invalidate();progress(d.b.position());
    if(!d.full && !manual)d.header.setVisibility(ready||(!active && mode!=0)?VISIBLE:INVISIBLE);
    if(!ready && !active && mode!=0 && !d.full)d.hint.setText("可在左侧继续操作，返回曲库后恢复横屏");
  }
  void subtitle(){
    String text=d.b.playHint();
    if(text.isEmpty())text=d.b.title.isEmpty()?"选择歌曲开始播放":d.b.liveLine.isEmpty()?d.b.artist:d.b.liveLine;
    if(!text.contentEquals(by.getText()))by.setText(text);
  }
  void progress(long p){meter.setProgress(d.b.length>0?(int)(p*10000/d.b.length):0);}
  void go(int dest){
    if(dest==goal)return;
    d.b.cancelStart();
    if(d.b.queueBusy())d.b.nativeQueue.cancel();
    if(mode==dest && goal==0 && leaving==0){
      if(dest==SEARCH && !d.b.searching()){query.requestFocus();keyboard(true);}
      return;
    }
    cancelDismiss();if(mode==SEARCH || preview==SEARCH){resetSearch();keyboard(false);}
    discardPreview();goal=dest;steps=0;after=0;pendingPlay="";goalDeadline=SystemClock.uptimeMillis()+12000;
    searchAnchor=null;searchWaitUntil=0;
    // Dispatch stable host tabs before building their preview. If a route is
    // moving or the target changed, the normal watch will resolve it instead.
    boolean direct=(mode==HOME || mode==LIB) && leaving==0 && active && !returning && !manual
        && isShown() && d.host.hasWindowFocus() && !d.b.searching();
    if(direct && mode!=dest && (dest==HOME || dest==LIB)){
      String label=dest==HOME?"首页":"媒体库";
      Entry old=current.action(label);
      Page fresh=null;
      try{fresh=surface.snapshot();}catch(ReflectiveOperationException | RuntimeException unavailable){/* normal route below */}
      if(old!=null && fresh!=null && fresh.editors==0 && !fresh.has("对话框") && !fresh.has("退出登录") && identify(fresh)==mode){
        Entry target=fresh.action(label);
        if(target!=null && target.id==old.id && target.label.equals(old.label) && target.rect.equals(old.rect)){
          steps++;move(target,mode,fresh);
          if(goal==0)return;
        }
      }
    }
    if(direct && dest==SEARCH){
      searchAnchor=searchButton(current);
      if(searchAnchor!=null){
        Page fresh=null;
        try{fresh=surface.snapshot();}catch(ReflectiveOperationException | RuntimeException unavailable){/* Observe again below. */}
        Entry target=fresh!=null && identify(fresh)==mode?searchButton(fresh):null;
        boolean ready=sameSearchButton(target);
        searchAnchor=null;
        if(ready){
          steps++;move(target,mode,fresh);
          if(goal==0)return;
        }
      }
    }
    selectTab(dest);previewTab(dest);navPending(true);schedule(0);
  }
  private Entry searchButton(Page p){
    if(p.editors!=0 || !p.tabs() || p.has("对话框") || p.has("退出登录"))return null;
    Entry icon=p.glass();
    return icon==null?p.action("搜索"):icon;
  }
  private boolean sameSearchButton(Entry e){
    return e!=null && searchAnchor!=null && searchAnchor.id==e.id && searchAnchor.rect.equals(e.rect)
        && searchAnchor.label.equals(e.label);
  }
  public boolean onInterceptTouchEvent(MotionEvent ev){
    if(ev.getActionMasked()==MotionEvent.ACTION_DOWN){
      ++d.b.searchSerial;
      if(d.b.searching())d.b.cancelVoice();
    }
    return preview==0 && (goal!=0 || leaving!=0) && ev.getX()>=rail.getRight() && ev.getY()<bar.getTop();
  }
  boolean tap(Entry e){
    pendingPlay="";d.b.cancelVoice();d.b.cancelStart();
    if(preview!=0 && goal!=0){if(e!=null && !e.label.isEmpty()){queuedLabel=e.label;queuedTap=true;}return false;}
    if(e==null)return false;
    if(mode==SEARCH){
      if(searchTab(e)){chooseCategory(SearchState.category(e.label));return true;}
      if(searchState.status!=SearchState.Status.RESULTS || !searchCategory().equals(searchState.target()) || !coverPage(current))return false;
      if(!"单曲".equals(searchCategory())){
        Page fresh=searchPageFor(e,searchState.request());
        if(fresh==null)return false;
        requested=e.title();detailCoverKey=imageKey(e);return dispatchTap(e,false,fresh);
      }
    }
    Entry roam=mode==HOME?current.action("漫游"):null;
    boolean playRequest=mode==SEARCH || activeAlbumRow(current,e) || (roam!=null && roam.id==e.id) || e.label.matches("播放|播放全部|随机|漫游") ||
        (mode!=SETS && e.label.contains("\n") && !e.sub().matches("\\d+\\s*首.*") && !e.title().matches("单曲|歌曲|歌手|专辑|歌单|综合"));
    if(!playRequest)return dispatchTap(e,false);
    int page=mode,serial=d.b.searchSerial,request=searchState.request();
    d.b.beforeTouchPlay(()->{
      if(!touchPageReady(page,serial)){d.b.toast("页面已变化，请重新选择");return;}
      Page fresh=page==SEARCH?searchPageFor(e,request):null;
      if(page==SEARCH && fresh==null){d.b.toast("页面已变化，请重新选择");return;}
      dispatchTap(e,true,fresh);
    });
    return true;
  }
  void voiceTap(Entry e,com.cvencent.fnmusic.zeekr.car.playback.RequestMatch req){
    voiceTap(e,req,null);
  }
  void voiceTap(Entry e,com.cvencent.fnmusic.zeekr.car.playback.RequestMatch req,Entry first){
    int page=mode;
    d.b.beforePlay(()->{
      if(!d.b.pending(req))return;
      if(first!=null){
        try{
          Page fresh=surface.snapshot();ArrayList<Entry> rows=tracks(fresh);
          if(identify(fresh)!=page || rows.isEmpty() || !first.label.equals(rows.get(0).label)){
            d.b.endRequest(req,"曲库列表已更新，请重新点歌");return;
          }
        }catch(ReflectiveOperationException | RuntimeException unavailable){d.b.endRequest(req,"未能核对曲库列表");return;}
      }
      if(readyForVoice() && mode==page && !manual && musicVisible() && dispatchTap(e,true)){
        if(first==null)d.b.dispatched(req);else d.b.playlistDispatched(req,first.title());
      }else d.b.endRequest(req,"选歌结果已变化，请重新搜索");
    });
  }
  boolean touchPageReady(int page,int serial){
    return readyForVoice() && musicVisible() && !manual && !d.full && mode==page && preview==0 && serial==d.b.searchSerial;
  }
  long homeDrawnAt;
  boolean playFirstVisible(){
    long now=SystemClock.uptimeMillis();
    // A visible split-screen player can lose window focus to the system card.
    if(d.originalWide())return visiblePlayer() && d.original!=null && d.original.firstVisible();
    if(!visiblePlayer() || !isShown() || manual || d.full || mode!=HOME || preview!=0 ||
        drawnMode!=HOME || returning || unknownSince!=0 ||
        !pendingPlay.isEmpty() || d.b.queueBusy() || d.b.searching() || now<after || now-homeDrawnAt<210 ||
        loading.getVisibility()==VISIBLE || d.menu!=null || !current.home())return false;
    try{
      Page p=surface.snapshot();
      if(!p.home() || p.editors!=0 || identify(p)!=HOME || !fingerprint.equals(HOME+"/"+p.key()))return false;
      if(cached[HOME]==null)return false;
      ArrayList<Entry> rows=tracks(p),rendered=tracks(cached[HOME]);
      if(rows.isEmpty() || rendered.isEmpty())return false;
      Entry first=rows.get(0);
      if(first.id!=rendered.get(0).id)return false;
      if(first.title().isEmpty() || first.sub().isEmpty() || first.sub().matches("\\d+\\s*首.*") ||
          !new Rect(0,0,p.width,p.height).contains(first.rect))return false;
      // FN exposes both a shortcut and a section called 最近播放. The section
      // is the bounding rectangle of its rows, not a label above them.
      boolean history=false;
      for(Entry e:p.items){
        if(!e.rect.contains(first.rect))continue;
        if(e.label.equals("最近播放") && e.rect.top<first.rect.top)history=true;
        if(e.label.matches("收藏|最近添加.*|漫游|推荐.*|歌单"))return false;
      }
      if(!history)return false;
      for(Map.Entry<TextView,Entry> cell:displayed.entrySet()){
        Entry shown=cell.getValue();TextView name=cell.getKey();
        if(first.id==shown.id && first.label.equals(shown.label) && first.rect.equals(shown.rect) &&
            first.title().contentEquals(name.getText()) && name.isShown() && name.getGlobalVisibleRect(new Rect()))
          return dispatchTap(first,true);
      }
    }catch(ReflectiveOperationException | RuntimeException | LinkageError unavailable){return false;}
    return false;
  }
  private int dispatchedGeneration=-1;
  boolean dispatchTap(Entry e,boolean playRequest){return dispatchTap(e,playRequest,null);}
  private boolean dispatchTap(Entry e,boolean playRequest,Page fresh){
    // A repeated source acknowledgement must not replay a successful Flutter tap.
    // Explicit new play requests have their own generation, even for the same row.
    int generation=d.b.playGeneration();
    if(playRequest && generation==dispatchedGeneration)return true;
    boolean clicked=fresh==null?surface.doAction(e,AccessibilityNodeInfo.ACTION_CLICK)
        :surface.doAction(fresh,e,AccessibilityNodeInfo.ACTION_CLICK);
    if(!clicked){goal=0;d.b.toast("页面已更新，请重新选择");fingerprint="";return false;}
    if(playRequest){
      dispatchedGeneration=generation;
      if(d.b.nativeQueue!=null)d.b.nativeQueue.invalidate();
    }
    unknownSince=0;after=SystemClock.uptimeMillis()+32;fastUntil=after+550;
    transitionUntil=after+5500;schedule(32);return true;
  }
  void back(){if(leaving!=0)return;goal=0;pendingPlay="";pop();}
  void pop(){
    Entry target=current.search()?current.action("取消"):current.back();
    if(target==null){goal=0;nativePage();return;}
    move(target,identify(current));
  }
  void move(Entry target,int from){move(target,from,null);}
  private void move(Entry target,int from,Page fresh){
    if(dispatchTap(target,false,fresh)){leaving=from;candidate=0;routeDeadline=SystemClock.uptimeMillis()+5500;}
    else {discardPreview();selectTab(mode);navPending(false);}
  }
  private Entry searchAnchor;
  private long searchWaitUntil;
  void route(Page p,int next){
    if(next==goal){goal=0;searchAnchor=null;navPending(false);return;}
    long now=SystemClock.uptimeMillis();
    if(steps>8 || now>=goalDeadline){goal=0;d.b.toast("请从飞牛原页继续");nativePage();return;}
    if(next==0){searchAnchor=null;return;}
    if(!p.tabs()){
      searchAnchor=null;steps++;pop();return;
    }
    if(goal==SEARCH){
      // At startup the bottom tabs and song rows can precede the toolbar.
      // Never treat an incomplete toolbar as a request to reselect the library.
      if(p.editors!=0 || p.has("对话框") || p.has("退出登录")){searchAnchor=null;return;}
      Entry e=searchButton(p);
      if(e!=null){
        // Only the fresh entry is actionable. A moving icon must settle first.
        if(!sameSearchButton(e)){
          searchAnchor=e;after=now+48;return;
        }
        searchAnchor=null;steps++;move(e,next,p);return;
      }
      searchAnchor=null;
      if(searchWaitUntil==0)searchWaitUntil=now+700;
      if(now<searchWaitUntil)return;
      if(next==LIB){
        if(d.originalWide()){
          goal=0;navPending(false);d.b.cancelVoice();d.b.toast("请在飞牛页面打开搜索后重试");
        }
        return;
      }
      if(p.action("媒体库")==null)return;
    }
    steps++;
    if(goal==SETS && p.library()){move(p.action("歌单"),next);return;}
    move(p.action(goal==HOME?"首页":"媒体库"),next);
  }
  private boolean artistPage(Page p){
    return !searchState.term.isEmpty() && "歌手".equals(searchCategory()) && !requested.isEmpty()
        && p.editors==0 && p.has(requested) && p.has("歌曲") && p.has("专辑") && p.has("播放全部");
  }
  private void artistAlbums(){
    try{
      Page fresh=surface.snapshot();
      if(!artistPage(fresh))return;
      Entry albums=fresh.action("专辑");
      if(albums!=null && albums.tap())surface.doAction(fresh,albums,AccessibilityNodeInfo.ACTION_CLICK);
      nativePage();
    }catch(ReflectiveOperationException | RuntimeException unavailable){nativePage();}
  }
  int identify(Page p){
    if(p.editors>=2)return 0;
    if(p.search())return SEARCH;
    if(p.tabs())return p.library()?LIB:p.home()?HOME:0;
    if(p.has("新建歌单"))return SETS;
    boolean recent=requested.equals("最近播放"),batch=p.has("批量选择");
    if(recent && (p.has("最近播放") || batch))return TRACKS;
    boolean hasRows=recent && hasTrack(p);
    if(hasRows)return TRACKS;
    if(artistPage(p))return DETAIL;
    if(p.has("播放") && p.has("随机") && (p.has("更多")||batch||!requested.isEmpty()))return DETAIL;
    boolean collection=p.has("全部歌曲")||p.has("最近播放")||p.has("收藏")||p.has("已下载");
    if(collection && (p.has("排序")||batch))return TRACKS;
    boolean backToList=collection || ((requested.equals("全部歌曲")||recent||requested.equals("收藏")||requested.equals("已下载")) && p.back()!=null);
    if((backToList || (batch && (mode==DETAIL||mode==TRACKS))) && !recent && hasTrack(p))return backToList?TRACKS:mode;
    return 0;
  }
  private long scrollDeadline;
  private Page scrollCandidate;
  private boolean settling(Page p,int next,long now){
    if(scrollDeadline==0)return false;
    if(now<scrollDeadline && next==mode && goal==0 && leaving==0 && !manual && !returning && pendingPlay.isEmpty() && !d.originalWide()){
      // Require a changed row set and stable bounds on consecutive observations.
      // A slow host still gets the original 350 ms settling window.
      if(p.scroll==null || p.songList==null || current.songList==null || p.listOffset==current.listOffset || p.key().equals(current.key())){scrollCandidate=null;return true;}
      if(!p.sameViewport(scrollCandidate)){scrollCandidate=p;return true;}
    }
    scrollCandidate=null;scrollDeadline=0;return false;
  }
  void sync()throws ReflectiveOperationException{
    long now=SystemClock.uptimeMillis();if(now<after)return;
    Page p=surface.snapshot();int next=identify(p);
    if(settling(p,next,now))return;
    if(manual){
      if(!automaticFallback || (next==0 && p.editors<=1))return;
      manual=automaticFallback=false;unknownSince=0;fingerprint="";d.fit();
    }
    if(p.editors>1){listCovers.evictAll();if(active||mode!=0){active=false;returning=false;mode=goal=leaving=0;clearHistory();forgetPages();clearGrid();requested=detail=count=fingerprint=submitted=pendingPlay="";query.setText("");current=new Page();header.removeAllViews();content.removeAllViews();show();}return;}
    if(d.originalWide() && !returning && goal==0 && leaving==0 && pendingPlay.isEmpty() && !d.b.voiceBusy()){
      // The stock Flutter tree is itself the display. No Android mirror, bitmap
      // crops, artificial page navigation or hidden queue taps on this path.
      if(next!=0){active=true;mode=next;}
      current=p;
      d.original.observePage(p,next,now);
      if(d.b.nativeQueue!=null)d.b.nativeQueue.observeOpenSheet(p);
      return;
    }
    if(returning && next==0){restorePage(p,now);return;}
    returning=false;current=p;
    if(leaving!=0){
      // The playlist tab passes through the library. If the first rendered
      // frame arrives late, keep the original destination until its deadline.
      boolean viaLibrary=goal==SETS && leaving!=LIB && now<goalDeadline && (next==LIB || next==leaving || next==0);
      // Manual searches have no voice request. Keep both kinds of search alive
      // until the same goal deadline, without tapping the old page a second time.
      boolean awaitingSearch=goal==SEARCH && (next==SEARCH || now<goalDeadline);
      if(now>=routeDeadline && !viaLibrary && !awaitingSearch){
        boolean voiceSearch=goal==SEARCH && d.b.searching();
        goal=leaving=0;fingerprint="";discardPreview();navPending(false);
        if(next==0){if(voiceSearch)fallback();else nativePage();return;}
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
    if(!pendingPlay.isEmpty() && restoreCollection(p,next,now))return;
    if(next==0){
      if(unknownSince==0)unknownSince=now;
      if(active && now-unknownSince>900 && now>transitionUntil){fingerprint="";fallback();}
      else if(active && now-unknownSince>140)loading.setVisibility(VISIBLE);
      return;
    }
    unknownSince=0;
    String key;
    ArrayList<Entry> results=null;
    if(next==SEARCH && !searchState.term.isEmpty()){
      results=new ArrayList<>();
      SearchState.Frame frame=searchFrame(p,results);
      boolean matches=surface.hasQuery(p,searchState.term);
      SearchState.Status before=searchState.status;
      searchState.observe(matches,frame,now);
      if(submittedEdit==editSerial && matches && dismissInput==null &&
          ((before==SearchState.Status.LOADING && searchState.status!=before) ||
           (Build.VERSION.SDK_INT>=30 && getRootWindowInsets()!=null && getRootWindowInsets().isVisible(WindowInsets.Type.ime()))))
        hideAfterSubmission(searchState.term,submittedEdit);
      if(matches && !searchState.ready(frame,now).isEmpty() && switchCategory(p,frame,now))return;
      // Keyboard, mini-player and progress labels do not change the result grid.
      key=searchKey();
      if(searchState.status==SearchState.Status.RESULTS){
        key+="/"+frame.tabs+"/"+frame.rows+"/"+(p.scroll==null?"":p.scroll.id+"-"+p.scroll.actions);
        fastUntil=0;
      }
    }else{
      key=next==LIB?libraryKey(p):next+"/"+p.key();
      // A single-line album row may arrive before the corresponding media callback.
      if(next==DETAIL && "专辑".equals(searchCategory()))key+="/"+d.b.title;
    }
    if(key.equals(fingerprint)&&active){
      if(results!=null && searchState.status==SearchState.Status.RESULTS)refreshRowBounds(results,now);
      // Flutter may finish its route animation or decode images without a
      // semantics change. Recheck missing sleeves using the settled bounds.
      if(covers==null && coverRechecks>0 && now>=nextCoverCheck && isShown() && coverPage(p)){
        --coverRechecks;nextCoverCheck=now+(mode==SEARCH?1200:2200);
        // Flutter may still be fading from a loading glyph when the first crop
        // succeeds. Check once after it settles, then retry only missing artwork.
        if(mode==DETAIL && detailSlot!=null && !detail.isEmpty() && (detailArt==null || coverRechecks==3))
          requestDetailCover(p,p.named(detail));
        boolean missing=false;
        for(Map.Entry<TextView,Entry> row:(categoryArt.isEmpty()?displayed:categoryArt).entrySet()){
          FrameLayout slot=artSlots.get(row.getKey());Entry old=row.getValue();
          if(slot==null || !(slot.getTag() instanceof String))continue;
          missing=true;
          if(!slot.isShown() || liveCover.getParent()==slot)continue;
          for(Entry item:p.items)if(item.id==old.id && item.label.equals(old.label) && item.tap() && !item.edit){
            cover(item,slot);break;
          }
        }
        if(mode==SEARCH && !missing)coverRechecks=0;
        startSongCovers(p);
      }
      return;
    }
    boolean changed=mode!=next;
    if(changed){fromSets=mode==SETS && next==DETAIL;firstLabel="";albumArtist="";}
    mode=next;active=true;fingerprint=key;
    if(mode!=DETAIL || changed)detailArt=null;
    if(changed && mode==DETAIL && !searchState.term.isEmpty() && !detailCoverKey.isEmpty() && p.has(requested))
      detailArt=listCovers.get(detailCoverKey);
    if(mode!=DETAIL && mode!=SEARCH)detailCoverKey="";
    if(mode!=DETAIL && mode!=TRACKS){detail="";count="";}
    if(changed)clearHistory();
    if(mode!=SEARCH && mode!=DETAIL && mode!=TRACKS && (!searchState.term.isEmpty() || query.length()>0)){resetSearch();query.setText("");}
    if(mode==SEARCH && changed && searchState.term.isEmpty())submitted="";
    if(mode==HOME||mode==LIB||mode==SETS)cached[mode]=p;
    // The row snapshot is valid for this sync only. Keep an attached, unchanged
    // search bar and tab strip in place, including their scroll and focus state.
    // Keep an already drawn preview only when every bound target still
    // agrees with the real page. Preview taps are resolved against p below.
    boolean reuse=preview==mode && drawnMode==mode && previewPage!=null && isShown() && !d.originalWide()
        && ((mode==LIB && key.equals(libraryKey(previewPage))) || (mode==HOME && p.sameViewport(previewPage)));
    if(reuse){
      if(mode==HOME)for(Map.Entry<TextView,Entry> row:displayed.entrySet()){
        FrameLayout slot=artSlots.get(row.getKey());
        if(slot!=null && slot.getTag() instanceof String)cover(row.getValue(),slot);
      }
      show();
    }else if(!changed && results!=null && !d.originalWide() && !searchState.category.isEmpty()
        && !searchState.tabs.isEmpty() && tabStrip!=null && tabStrip.isShown()
        && tabStrip.getParent() instanceof LinearLayout && tabLayout.equals(searchTabLayout())){
      LinearLayout column=clearSearchResults();
      updateTabSelection();
      bindResults(p,column,results);
    }else{
      drawPage(p,results);
      show();
    }
    playState();
    if((!artSlots.isEmpty() || (detailSlot!=null && detailArt==null)) && Build.VERSION.SDK_INT>=26){
      coverRechecks=(mode==SEARCH || mode==DETAIL)?4:2;nextCoverCheck=now+850;
    }
    if(preview==mode)resolvePreview(p);else discardPreview();
    startSongCovers(p);
  }
  private void startSongCovers(Page page){
    // The first visible song rows are bound in this very sync. Start copying
    // now, before traversal. Completion always validates a fresh host snapshot.
    CoverBatch batch=covers;
    if(batch==null || mode!=SEARCH || !"单曲".equals(searchCategory()) || !isShown()
        || batch.round!=0 || batch.inFlight!=0 || !batch.pending.isEmpty() || !batch.valid())return;
    batch.frames.removeFrameCallback(batch);
    batch.advance(page);
  }
  void selectTab(int dest){
    int selected=dest==DETAIL || dest==TRACKS?(!searchState.term.isEmpty()?SEARCH:dest==DETAIL?SETS:LIB):dest;
    if(selectedTab==selected)return;
    selectedTab=selected;
    for(int i=0;i<nav.length;i++){
      boolean on=i+1==selected;LinearLayout item=(LinearLayout)nav[i];item.setSelected(on);
      ((TextView)item.getChildAt(1)).setTextColor(on?ACCENT:DIM);item.getChildAt(0).invalidate();
      item.setBackground(on?d.glass.surface(21,true):d.ripple(0,21));
    }
  }
  void drawPage(Page p){drawPage(p,null);}
  private void drawPage(Page p,ArrayList<Entry> capturedRows){
    // EVA uses the host semantics even in stock landscape. The driver grid is
    // hidden and may not have been measured yet. Don't build or crop it here.
    if(d.originalWide())return;
    selectTab(mode);
    if(drawnMode!=mode){drawnMode=mode;d.glass.enter(content,12,210);}
    content.removeAllViews();clearGrid();
    if(mode==SEARCH){
      if(searchBar.getParent()==null){
        header.removeAllViews();header.addView(searchBar,line(54));
        post(()->focusSearch());postDelayed(()->focusSearch(),320);postDelayed(()->focusSearch(),850);
      }
      font(query,20);for(int i=1;i<searchBar.getChildCount();i++){TextView btn=(TextView)searchBar.getChildAt(i);font(btn,17);btn.setLayoutParams(box(i==1?74:106,52));}
      results(p,capturedRows!=null?capturedRows:searchRows(p));return;
    }
    header.removeAllViews();
    if(mode>=DETAIL)header.addView(action("‹  返回",v->back(),false),box(96,52));
    String detailHeading=!searchState.term.isEmpty() && !"单曲".equals(searchCategory())?searchCategory()+"详情":"歌单详情";
    heading.setText(new String[]{"","首页","我的曲库","搜索","我的歌单",detailHeading,"歌曲"}[mode]);
    header.addView(heading,d.weight());
    heading.setPadding(mode>=DETAIL?u(20):0,0,0,0);
    if(mode==TRACKS && requested.equals("最近播放")){
      for(String name:new String[]{"播放","随机"}){
        header.addView(action(name.equals("播放")?"播放全部":name,v->playCollection(name),name.equals("播放")),box(110,50));
      }
    }
    if(mode==HOME||mode==LIB){header.addView(action("搜索歌曲、歌手、歌单",v->go(SEARCH),false),box(254,52));}
    else header.addView(action("更多操作",v->more(),false),box(118,50));
    if(mode==HOME)home(p);else if(mode==LIB)library(p);else if(mode==SETS)sets(p);else results(p,tracks(p));
    invalidate();
  }
  void focusSearch(){
    // Do not resize the Flutter viewport with the IME while its toolbar is
    // being matched. The preview still accepts manual focus and early input.
    if(preview!=0 || mode!=SEARCH || goal!=0 || !isShown() || !searchState.term.isEmpty() || !submitted.isEmpty() || !queuedQuery.isEmpty() || query.hasFocus() || d.b.searching())return;
    query.requestFocus();keyboard(true);
  }
  private Runnable dismissInput;
  private int editSerial,submittedEdit=-1;
  private void cancelDismiss(){
    editSerial++;
    if(dismissInput!=null){removeCallbacks(dismissInput);dismissInput=null;}
  }
  private void hideAfterSubmission(String term,int serial){
    if(serial!=editSerial)return;
    if(dismissInput!=null)removeCallbacks(dismissInput);
    // The hidden host editor can request the IME again on its next Flutter frame.
    dismissInput=new Runnable(){
      int attempts;
      public void run(){
        if(this!=dismissInput)return;
        if(serial!=editSerial || !isShown() || manual || mode!=SEARCH || !term.equals(query.getText().toString().trim())){dismissInput=null;return;}
        // Remove the input connection after the host accepts Search. A new user touch cancels dismissal.
        searchBar.setFocusableInTouchMode(true);
        if(!searchBar.isFocused())searchBar.requestFocus();
        // A hidden IME needs no extra Binder traffic on every result/tab change.
        // Still check again for the host editor reopening it on a later frame.
        if(Build.VERSION.SDK_INT<30 || getWindowInsetsController()==null)keyboard(false);
        else if(attempts==0 || getRootWindowInsets()==null || getRootWindowInsets().isVisible(WindowInsets.Type.ime()))
          getWindowInsetsController().hide(WindowInsets.Type.ime());
        if(++attempts<3)postDelayed(this,attempts==1?150:320);else dismissInput=null;
      }
    };
    dismissInput.run();
  }
  void keyboard(boolean show){
    if(show)cancelDismiss();
    android.view.inputmethod.InputMethodManager imm=(android.view.inputmethod.InputMethodManager)getContext().getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
    if(show)imm.showSoftInput(query,0);else imm.hideSoftInputFromWindow(getWindowToken(),0);
  }
  int voiceSerial;
  // Never treat a playlist name as a fuzzy song query. Match one visible card, then
  // verify the actual detail heading and first track again after the source grant.
  private void namedPlaylist(com.cvencent.fnmusic.zeekr.car.playback.RequestMatch req,boolean browse,int serial){
    go(SETS);
    long deadline=SystemClock.uptimeMillis()+16000;
    d.root.post(new Runnable(){
      boolean opened;
      Page inspected;
      String lastCards="";
      long stableCardsSince;
      public void run(){
        if(serial!=voiceSerial || !d.b.pending(req))return;
        long now=SystemClock.uptimeMillis();
        if(now>=deadline || manual || !isAttachedToWindow()){
          d.b.endRequest(req,"未能确认指定歌单，请在飞牛音乐中查看");return;
        }
        if(goal==0 && leaving==0 && active && musicVisible() && d.host.hasWindowFocus()){
          if(!opened && mode==SETS && current!=inspected){
            // The creation tile is available before the server returns any playlists.
            // Only count a miss across fresh snapshots of a stable, populated list.
            inspected=current;
            Entry found=null;
            StringBuilder cards=new StringBuilder();
            if(current.albums() && current.editors==0 && !current.has("对话框"))for(Entry e:current.items){
              if(!e.tap() || e.edit || e.rect.height()<=d.flutterPx(82) || e.label.isEmpty() || e.label.equals("新建歌单") || e.label.equals("歌单"))continue;
              String name=e.title();
              if(name.isEmpty())continue;
              cards.append(e.id).append(':').append(name).append('\n');
              if(!req.playlist.equals(name))continue;
              if(found!=null){d.b.endRequest(req,"存在同名歌单，请手动选择");return;}
              found=e;
            }
            if(found!=null){
              requested=req.playlist;
              if(!dispatchTap(found,false)){d.b.endRequest(req,"歌单已更新，请重新选择");return;}
              opened=true;
            }else if(cards.length()==0 || !lastCards.contentEquals(cards)){
              lastCards=cards.toString();stableCardsSince=now;
            }else if(now-stableCardsSince>=2000){d.b.endRequest(req,"当前页面未找到指定歌单");return;}
          }else if(opened && mode==DETAIL && req.playlist.equals(detail) && current.has(req.playlist)){
            if(browse){d.b.endRequest(req,"已打开歌单"+detail);return;}
            Entry play=current.collectionAction("播放");
            ArrayList<Entry> rows=tracks(current);
            if(play!=null && !rows.isEmpty()){
              Entry first=rows.get(0);
              d.b.beforePlay(()->{
                if(!d.b.pending(req))return;
                if(serial==voiceSerial && d.b.screen==d && !manual && mode==DETAIL && goal==0 && leaving==0 && musicVisible() && d.host.hasWindowFocus()){
                  try{
                    Page page=surface.snapshot();Entry button=page.collectionAction("播放");
                    ArrayList<Entry> fresh=tracks(page);
                    if(page.has(req.playlist) && button!=null && button.id==play.id && !fresh.isEmpty() && first.label.equals(fresh.get(0).label) && dispatchTap(button,true)){
                      d.b.playlistDispatched(req,first.title());return;
                    }
                  }catch(ReflectiveOperationException|RuntimeException ignored){}
                }
                d.b.endRequest(req,"歌单已变化，请重新选择");
              });
              return;
            }
          }
        }
        d.root.postDelayed(this,160);
      }
    });
  }
  boolean musicVisible(){return isShown() || (d.originalWide() && d.flutter.isShown());}
  boolean readyForVoice(){return visiblePlayer() && d.host.hasWindowFocus();}
  private boolean visiblePlayer(){
    return d.b.screen==d && d.b.foreground && isAttachedToWindow() && getWindowVisibility()==VISIBLE &&
        !d.host.isFinishing() && !d.host.isDestroyed() &&
        active && (!small || (d.originalWide() && d.original.isShown())) && !disabled && goal==0 && leaving==0;
  }
  void voice(com.cvencent.fnmusic.zeekr.car.playback.RequestMatch req,String group,boolean browse){
    if(d.full)d.toggle();
    if(manual)resumeCar();
    int serial=++voiceSerial;
    if(!req.playlist.isEmpty()){namedPlaylist(req,browse,serial);return;}
    int dest=group.isEmpty()?SEARCH:LIB;
    go(dest);
    long deadline=SystemClock.uptimeMillis()+com.cvencent.fnmusic.zeekr.car.media.CarMediaLink.SEARCH_TIMEOUT-(req.listOnly?1200:6000);
    d.root.postDelayed(new Runnable(){
      boolean submittedVoice,retried,waitingInput;long waitUntil;
      int inputAttempt,inputSerial;
      String previousResults,albumFrame;
      long albumSince;
      int albumSamples;
      boolean albumReady(Page p,String results,long now){
        // The IME can be gone before Flutter expands the list. A clipped old
        // result set can also look new when it loses its last visible rows.
        WindowInsets insets=getRootWindowInsets();
        if(Build.VERSION.SDK_INT>=30 && insets!=null && insets.isVisible(WindowInsets.Type.ime())){
          albumFrame=null;
          if(inputSerial==editSerial && getWindowInsetsController()!=null)getWindowInsetsController().hide(WindowInsets.Type.ime());
          return false;
        }
        String key=p.width+"/"+p.height+"/"+p.listOffset+"/"+p.listEnd+"/"+(p.songList==null?"":p.songList.rect)+"/"+results;
        if(!key.equals(albumFrame)){albumFrame=key;albumSince=now;albumSamples=1;return false;}
        // Give a still-scrollable viewport more time to regain its full height.
        return ++albumSamples>=3 && now-albumSince>=(p.listEnd>p.listOffset+1?1400:350);
      }
      String resultKey(Page page){StringBuilder key=new StringBuilder();for(Entry row:tracks(page))key.append(row.label).append('\u0001');return key.toString();}
      public void run(){
        if(serial!=voiceSerial || !d.b.pending(req) || !isAttachedToWindow())return;
        if(manual){d.b.endRequest(req,group.isEmpty()?"请在飞牛原页继续搜索":"请在「"+group+"」中手动选择歌曲");return;}
        long now=SystemClock.uptimeMillis();
        if(now>=deadline){d.b.endRequest(req,"搜索超时，尚未确认匹配歌曲");return;}
        if(readyForVoice() && musicVisible()){
          if(!submittedVoice && mode==dest){
            if(group.isEmpty()){
              String term=req.keyword();
              if(previousResults==null)previousResults=term.equals(submitted)?"":resultKey(current);
              // Search-as-you-type can populate the official list before the IME acknowledges
              // submission. Observe it independently and bind results to the actual host editor.
              if(inputAttempt>0 && !term.contentEquals(query.getText())){d.b.endRequest(req,"搜索词已更改");return;}
              if(inputAttempt>0 && surface.hasQuery(current,term) && !previousResults.equals(resultKey(current))){
                VoiceChoices matching=new VoiceChoices(Cockpit.this,req,tracks(current));
                if(!matching.items.isEmpty()){
                  waitingInput=false;submittedVoice=true;submitted=term;waitUntil=now;hideAfterSubmission(term,inputSerial);
                  if(browse){d.b.endRequest(req,"已打开搜索");return;}
                  d.root.post(this);return;
                }
              }
              if(!waitingInput && inputAttempt<2){
                if(!term.contentEquals(query.getText()))query.setText(term);
                if(inputAttempt==0){
                  cancelDismiss();inputSerial=editSerial;
                  searchState.begin(term,term.equals(submitted)?null:searchFrame(current),now);
                  fingerprint="";
                }
                int attempt=++inputAttempt;
                keyboard(false);
                waitingInput=surface.search(term,()->waitingInput && attempt==inputAttempt && serial==voiceSerial && d.b.pending(req) && mode==SEARCH && goal==0 && term.contentEquals(query.getText()),ok->{
                  waitingInput=false;
                  if(ok){submitted=term;hideAfterSubmission(term,inputSerial);fingerprint="";schedule(60);submittedVoice=true;waitUntil=SystemClock.uptimeMillis()+200;
                    if(browse)d.b.endRequest(req,"已打开搜索");}
                });
                if(!waitingInput)inputAttempt--;
              }
              d.root.postDelayed(this,150);return;
            }else{
              Entry item=current.action(group);if(item==null || !dispatchTap(item,false)){d.b.endRequest(req,"曲库暂时没有这个分类");return;}
              requested=group;
            }
            submittedVoice=true;waitUntil=now+600;
            if(browse){d.b.endRequest(req,"已打开搜索");return;}
          }else if(submittedVoice && now>=waitUntil){
            if(group.isEmpty() && (mode!=SEARCH || !query.getText().toString().equals(req.keyword())))return;
            Page resultsPage=current;
            if(group.isEmpty()){
              // Read the host directly. Its accessibility tree can already be current while the
              // landscape list still awaits its next render on the UI thread.
              try{resultsPage=surface.snapshot();}catch(ReflectiveOperationException|RuntimeException ignored){resultsPage=null;}
              if(resultsPage==null || !surface.hasQuery(resultsPage,req.keyword())){albumFrame=null;d.root.postDelayed(this,150);return;}
              String results=resultKey(resultsPage);
              boolean album=req.ticket!=0 && req.albumSearch();
              if(results.isEmpty() || previousResults.equals(results) || (album && previousResults.startsWith(results))){
                albumFrame=null;
                if(!retried && now-waitUntil>=2000){retried=true;submittedVoice=false;EventLog.log("搜索","结果尚未更新，重新提交一次");}
                d.root.postDelayed(this,150);return;
              }
              if(album && !albumReady(resultsPage,results,now)){d.root.postDelayed(this,150);return;}
            }
            if(!group.isEmpty()){
              if((mode==TRACKS || mode==DETAIL) && requested.equals(group)){
                ArrayList<Entry> rows=tracks(resultsPage);
                if(!rows.isEmpty()){
                  Entry first=rows.get(0),playAll=resultsPage.collectionAction("播放");
                  voiceTap(playAll==null?first:playAll,req,first);return;
                }
              }
              if(now-waitUntil>=4000){d.b.endRequest(req,"未在「"+group+"」中找到可播放的歌曲");return;}
            }else{
              ArrayList<Entry> rows=tracks(resultsPage);
              if(req.ticket!=0){
                VoiceChoices choices=new VoiceChoices(Cockpit.this,req,rows);
                if(choices.items.size()>1 || ((req.listOnly || req.albumSearch()) && !choices.items.isEmpty())){
                  d.b.offer(req,choices);return;
                }
                if(req.albumSearch() && !rows.isEmpty() && now-waitUntil>1200){
                  d.b.endRequest(req,"专辑结果与指定歌手不匹配，请在曲库中确认");return;
                }
              }
              for(Entry entry:rows){
                VoiceChoices.Row row=new VoiceChoices.Row(entry);
                if(req.accepts(row.title,row.artist,row.album)){voiceTap(entry,req);return;}
              }
            }
          }
        }
        d.root.postDelayed(this,180);
      }
    },180);
  }
  String searchKey(){return SEARCH+"/"+searchState.request()+"/"+searchState.status+"/"+searchState.target();}
  String searchCategory(){return searchState.category.isEmpty()?"单曲":searchState.category;}
  boolean searchTab(Entry e){return e.tap() && !e.edit && e.rect.height()<=d.flutterPx(52) && !SearchState.category(e.label).isEmpty();}
  boolean searchItemReady(Entry item,int request){return searchPageFor(item,request)!=null;}
  private Page searchPageFor(Entry item,int request){
    if(!searchState.current(request) || searchState.status!=SearchState.Status.RESULTS || !searchCategory().equals(searchState.target()))return null;
    try{
      Page fresh=surface.snapshot();
      if(!coverPage(fresh) || identify(fresh)!=SEARCH)return null;
      for(Entry tab:fresh.items)if(searchTab(tab) && tab.selected && !searchCategory().equals(SearchState.category(tab.label)))return null;
      for(Entry row:fresh.items)if(row.id==item.id && row.label.equals(item.label) && row.rect.equals(item.rect) && searchRow(fresh,row))return fresh;
    }catch(ReflectiveOperationException | RuntimeException unavailable){return null;}
    return null;
  }
  ArrayList<Entry> searchRows(Page p){
    ArrayList<Entry> rows=new ArrayList<>();
    for(Entry e:p.items)if(searchRow(p,e))rows.add(e);
    return rows;
  }
  SearchState.Frame searchFrame(Page p){return searchFrame(p,null);}
  private SearchState.Frame searchFrame(Page p,ArrayList<Entry> rows){
    SearchState.Frame frame=new SearchState.Frame();
    int tabHeight=d.flutterPx(52),bodyHeight=d.flutterPx(150);
    for(Entry e:p.items){
      if(e.edit)continue;
      if(e.tap() && e.rect.height()<=tabHeight)frame.tab(e.label,e.selected);
      // The host puts progress, failure and no-match labels on the tappable body.
      if(!e.tap() || e.rect.height()>bodyHeight)frame.label(e.id,e.label);
      if(searchRow(p,e)){
        frame.rows.add(e.id+"/"+e.label);
        if(rows!=null)rows.add(e);
      }
    }
    return frame;
  }
  // A Flutter animation can move rows without changing the result fingerprint.
  // Refresh the native click binding, never the snapshot captured by a pending tap.
  private void refreshRowBounds(List<Entry> rows,long now){
    Map<TextView,Entry> bindings=categoryArt.isEmpty()?displayed:categoryArt;
    for(Map.Entry<TextView,Entry> binding:bindings.entrySet()){
      Entry old=binding.getValue();
      for(Entry fresh:rows)if(fresh.id==old.id){
        if(fresh.label.equals(old.label) && !fresh.rect.equals(old.rect)){
          binding.setValue(fresh);
          FrameLayout slot=artSlots.get(binding.getKey());
          if(slot!=null && slot.getTag() instanceof String){
            coverRechecks=Math.max(1,coverRechecks);nextCoverCheck=now;
          }
        }
        break;
      }
    }
  }
  private LinearLayout clearSearchResults(){
    LinearLayout col=(LinearLayout)tabStrip.getParent();
    int start=col.indexOfChild(tabStrip)+1;
    clearGrid();
    if(start<col.getChildCount())col.removeViews(start,col.getChildCount()-start);
    return col;
  }
  void chooseCategory(String name){
    if(mode!=SEARCH || preview!=0 || manual || goal!=0 || leaving!=0 || !searchState.tabs.containsKey(name)
        || name.equals(searchState.target()) || !coverPage(current))return;
    d.b.cancelVoice();d.b.cancelStart();searchState.queue(name);
    updateTabSelection();fingerprint="";
    // Start the host transition before rendering another frame of the old grid.
    // While a tab is in flight, sync coalesces any further taps to the last one.
    if(searchState.status==SearchState.Status.RESULTS && !name.equals(searchState.category) && isShown() && d.host.hasWindowFocus()){
      Page fresh=null;
      try{fresh=surface.snapshot();}catch(ReflectiveOperationException | RuntimeException unavailable){/* Recheck in sync. */}
      if(fresh!=null && identify(fresh)==SEARCH && coverPage(fresh)){
        SearchState.Frame frame=searchFrame(fresh);
        long now=SystemClock.uptimeMillis();
        if((frame.selected.isEmpty() || frame.selected.equals(searchState.category)) && !frame.rows.isEmpty()
            && !searchState.ready(frame,now).isEmpty() && switchCategory(fresh,frame,now))return;
      }
    }
    schedule(0);
  }
  boolean switchCategory(Page p,SearchState.Frame frame,long now){
    if(mode!=SEARCH || preview!=0 || manual || goal!=0 || leaving!=0 || !coverPage(p))return false;
    String name=searchState.target();
    for(Entry tab:p.items)if(searchTab(tab) && name.equals(SearchState.category(tab.label))){
      searchState.queue(searchState.category);
      if(!dispatchTap(tab,false,p))return false;
      searchState.select(name,frame,now);
      fingerprint=searchKey();
      // Leave the header and tabs attached during a host switch. Only the results
      // become unavailable. Never allow a tap on the preceding category's rows.
      if(tabStrip!=null && tabStrip.isShown() && tabStrip.getParent() instanceof LinearLayout){
        LinearLayout col=clearSearchResults();
        TextView wait=text(SearchState.Status.LOADING.message,21,DIM);wait.setGravity(Gravity.CENTER);
        col.addView(wait,new LinearLayout.LayoutParams(-1,0,1));
      }else drawPage(p);
      return true;
    }
    return false;
  }
  void redrawSearch(){
    if((preview==0?mode:preview)!=SEARCH)return;
    int actual=mode;
    try{mode=SEARCH;drawPage(new Page());}finally{mode=actual;}
    fingerprint="";
  }
  void inputFailed(int request){
    if(!searchState.current(request))return;
    searchState.failed(request);fingerprint="";schedule(0);
  }
  void submit(){
    voiceSerial++;d.b.cancelVoice();
    String q=query.getText().toString().trim();if(q.isEmpty()){d.b.toast("请输入关键词");return;}
    cancelDismiss();int serial=editSerial;submittedEdit=serial;keyboard(false);
    int request=searchState.begin(q,searchFrame(current),SystemClock.uptimeMillis());
    redrawSearch();
    if(preview==SEARCH){queuedQuery=q;return;}
    if(!surface.search(q,()->searchState.current(request) && !manual && mode==SEARCH && goal==0 && leaving==0 && q.equals(query.getText().toString().trim()),ok->{
      if(!ok){inputFailed(request);return;}
      submitted=q;hideAfterSubmission(q,serial);after=SystemClock.uptimeMillis()+60;fastUntil=after+650;fingerprint="";schedule(60);
    },page->searchState.beforeInput(searchFrame(page))))inputFailed(request);
  }
  TextView action(String label,OnClickListener click,boolean hot){TextView t=d.button(label,click);t.setBackground(hot?d.ripple(INK,30):d.glass.surface(30,false));if(hot){t.setTextColor(NIGHT);t.setTypeface(Typeface.DEFAULT_BOLD);}font(t,17);return t;}
  LinearLayout section(){LinearLayout col=d.col();content.addView(col,d.fill());return col;}
  ScrollView scroll(){ScrollView sc=new ScrollView(getContext());sc.setVerticalScrollBarEnabled(false);sc.setFillViewport(true);return sc;}
  void home(Page p){
    homeDrawnAt=SystemClock.uptimeMillis();
    LinearLayout col=section();LinearLayout top=d.row();col.addView(top,new LinearLayout.LayoutParams(-1,Math.max(u(96),Math.round(hh*.43f))));
    FrameLayout art=new FrameLayout(getContext());art.setBackground(d.round(PANEL,26));art.setClipToOutline(true);top.addView(art,d.weight());
    panorama=new ImageView(getContext());panorama.setScaleType(ImageView.ScaleType.CENTER_CROP);
    if(d.sky.getDrawable() instanceof BitmapDrawable)panorama.setImageBitmap(((BitmapDrawable)d.sky.getDrawable()).getBitmap());
    art.addView(panorama,d.fill());
    View mask=new View(getContext());mask.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0xe017101d,0x3a1a101b,0x07100a12}));art.addView(mask,d.fill());
    boolean dense=hh<u(390);int gap=u(dense?7:16),sideWidth=Math.min(ww/2,Math.max(u(198),Math.round(ww*.235f)));
    LinearLayout poster=d.col();poster.setGravity(Gravity.CENTER_VERTICAL);poster.setPadding(u(dense?20:34),0,u(8),0);
    art.addView(poster,new LayoutParams(ww-sideWidth-gap,-1));
    if(!dense && hh>=u(440)){TextView mark=text("FN MUSIC   /   DRIVE",13,INK);mark.setLetterSpacing(.16f);poster.addView(mark,line(30));}
    TextView title=text("一路好音乐",dense?25:42,INK);title.setTypeface(Typeface.DEFAULT_BOLD);poster.addView(title,wrap());
    Entry roam=p.action("漫游");TextView cta=text(roam==null?"打开曲库  ›":"开始漫游  ›",17,NIGHT);
    cta.setGravity(Gravity.CENTER);cta.setTypeface(Typeface.DEFAULT_BOLD);cta.setBackground(d.round(INK,26));
    LinearLayout.LayoutParams action=box(138,dense?39:48);action.topMargin=u(dense?5:14);poster.addView(cta,action);
    poster.setOnClickListener(v->{if(roam==null)go(LIB);else tap(roam);});d.glass.press(poster);
    LinearLayout side=d.col();int height=Math.max(u(96),Math.round(hh*.43f));
    art.addView(side,new LayoutParams(sideWidth,Math.min(u(182),height-gap*2),Gravity.END|Gravity.CENTER_VERTICAL));
    side.setPadding(0,0,gap,0);
    for(String name:new String[]{"收藏","最近播放"}){
      boolean heart=name.equals("收藏");Entry e=p.action(name);LinearLayout tile=d.row();tile.setPadding(u(16),0,u(5),0);
      tile.setBackground(d.glass.shortcut(panorama,tile));tile.setForeground(d.ripple(0,18));tile.addView(new Icon(heart?11:12),box(24,24));
      TextView t=text((heart?"我的收藏":name)+"     ›",18,INK);t.setPadding(u(12),0,0,0);tile.addView(t,d.weight());
      tile.setOnClickListener(v->{if(e==null)go(LIB);else{requested=name;tap(e);}});d.glass.press(tile);
      side.addView(tile,new LinearLayout.LayoutParams(-1,0,1));if(heart)side.addView(new View(getContext()),line(dense?6:12));
    }
    ArrayList<Entry> rows=recent(tracks(p),false);
    TextView recent=text(p.has("最近播放")&&rows.size()>0?"最近播放":"最近添加",22,INK);recent.setTypeface(Typeface.DEFAULT_BOLD);col.addView(recent,line(hh<u(380)?42:64));
    if(rows.isEmpty()){col.addView(action("打开曲库选歌",v->go(LIB),false),line(56));return;}
    grid(col,rows,ww>u(820)*d.fontPercent/100?3:2,false,null);
  }
  static final String[] CATEGORIES={"全部歌曲","全部歌手","全部专辑","全部风格","文件夹","歌单","收藏","最近播放","已下载"};
  // Only these actions are bound into the library grid. Host mini-player
  // progress and metadata update independently. Retain exact unlabeled targets.
  private String libraryKey(Page p){
    StringBuilder key=new StringBuilder("library");
    for(String name:CATEGORIES){
      key.append('/');Entry e=p.action(name);if(e==null)continue;
      key.append(e.id).append(':').append(e.actions).append(':').append(e.edit);
      if(e.label.isEmpty())key.append('@').append(e.rect);
    }
    return key.toString();
  }
  void library(Page p){
    ArrayList<Entry> entries=new ArrayList<>();for(String name:CATEGORIES){Entry e=p.action(name);if(e!=null)entries.add(e);}
    LinearLayout area=section();ScrollView sc=scroll();area.addView(sc,new LinearLayout.LayoutParams(-1,-1));LinearLayout col=d.col();sc.addView(col);
    LinearLayout row=null;int columns=ww>u(620)?3:2;
    for(int i=0;i<entries.size();i++){
      if(i%columns==0){row=d.row();col.addView(row,new LinearLayout.LayoutParams(-1,Math.max(u(86),hh/((entries.size()+columns-1)/columns))));}
      Entry e=entries.get(i);LinearLayout cell=d.row();cell.setPadding(u(19),0,u(8),0);cell.setBackground(d.glass.surface(20,i==0));d.glass.press(cell);
      cell.addView(new Icon(5+i),box(34,34));TextView t=text(e.label,20,INK);t.setPadding(u(16),0,0,0);cell.addView(t,d.weight());
      cell.setOnClickListener(v->{requested=e.label;tap(e);});LinearLayout.LayoutParams lp=d.weight();lp.setMargins(0,u(6),u(14),u(6));row.addView(cell,lp);
    }
    if(row!=null)while(row.getChildCount()<columns)row.addView(new View(getContext()),d.weight());
  }
  final ArrayList<Set<String>> historyPages=new ArrayList<>();
  int historyIndex;
  void clearHistory(){historyPages.clear();historyIndex=0;}
  private static final java.util.regex.Pattern HISTORY_TIME=java.util.regex.Pattern.compile(
      "(刚刚|[0-9]+\\s*(分钟|小时|天|秒)前|今天|昨天|前天|[0-9]{4}[-./年][0-9]{1,2}[-./月][0-9]{1,2}日?)(\\s+.*)?|[0-9]{1,2}:[0-9]{2}(:[0-9]{2})?");
  static String songKey(Entry e){
    String[] parts=e.label.split("\n");StringBuilder key=new StringBuilder(parts[0].trim());
    for(int i=1;i<parts.length;i++){
      String part=parts[i].trim();
      if(HISTORY_TIME.matcher(part).matches())continue;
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
  // FN can keep the last playing indicator after a restart, before a session
  // exists. Identify the title-only row by its place in the album, independently
  // of the playback metadata used by playState() to decide whether to highlight it.
  private boolean activeAlbumRow(Page p,Entry e){
    if(mode!=DETAIL || !"专辑".equals(searchCategory()) || requested.isEmpty() || (!requested.equals(detail) && !p.has(requested))
        || e.label.isEmpty() || e.label.contains("\n") || !e.tap() || e.edit || e.rect.width()<p.width*.9f
        || e.rect.height()<d.flutterPx(46) || e.rect.height()>d.flutterPx(60))return false;
    Entry shuffle=p.collectionAction("随机");
    if(e.rect.top<(shuffle==null?d.flutterPx(80):shuffle.rect.bottom))return false;
    if(shuffle!=null && e.rect.top-shuffle.rect.bottom<=d.flutterPx(32))return true;
    for(Entry other:p.items){
      if(other.edit || !other.tap() || !other.title().matches("-|[0-9]{1,3}") || other.sub().isEmpty()
          || other.rect.left!=e.rect.left || other.rect.right!=e.rect.right)continue;
      if(Math.abs(other.rect.top-e.rect.bottom)<=2 || Math.abs(e.rect.top-other.rect.bottom)<=2)return true;
    }
    return e.label.equals(d.b.title);
  }
  private static final java.util.regex.Pattern SECTION_LABEL=java.util.regex.Pattern.compile("歌曲|歌手|专辑|歌单|单曲|综合");
  private boolean track(Page p,Entry e){
    if(!e.tap()||e.edit||e.label.isEmpty()||e.rect.height()<d.flutterPx(42)||e.rect.height()>d.flutterPx(132))return false;
    if(activeAlbumRow(p,e))return true;
    int pos=e.label.indexOf('\n');
    if(pos<0 || SECTION_LABEL.matcher(e.title()).matches())return false;
    // Flutter labels are trimmed. A fourth separator would give five lines.
    for(int i=1;i<=3;i++){pos=e.label.indexOf('\n',pos+1);if(pos<0)return true;}
    return false;
  }
  private boolean hasTrack(Page p){for(Entry e:p.items)if(track(p,e))return true;return false;}
  ArrayList<Entry> tracks(Page p){
    ArrayList<Entry> result=new ArrayList<>();
    for(Entry e:p.items)if(track(p,e))result.add(e);
    return result;
  }
  void sets(Page p){
    LinearLayout col=section();ArrayList<Entry> rows=new ArrayList<>();
    for(Entry e:p.items)if(e.tap() && e.rect.height()>d.flutterPx(82) && !e.label.isEmpty() && !e.label.equals("歌单"))rows.add(e);
    if(rows.isEmpty())col.addView(action("查看或新建歌单",v->nativePage(),false),line(60));
    else grid(col,rows,ww>u(800)?4:2,true,p.scroll);
  }
  void playCollection(String name){
    d.b.cancelVoice();d.b.cancelStart();
    restoreMode=mode;restoreTitle=mode==DETAIL?detail:"";
    restoreDeadline=SystemClock.uptimeMillis()+18000;
    restoreFrame="";pendingPlay=name;restoreSteps=restorePhase=0;schedule(0);
  }
  private boolean sameFirst(Page p){
    if(firstLabel.isEmpty())return true;
    ArrayList<Entry> rows=tracks(p);
    return !rows.isEmpty() && firstLabel.equals(rows.get(0).label);
  }
  private boolean restoreCollection(Page p,int next,long now){
    boolean reopening=restorePhase!=0 && next==SETS;
    if(now>=restoreDeadline || restoreSteps>=30 || (next!=0 && next!=restoreMode && !reopening)){
      EventLog.log("歌单","未确认顶部操作，翻页 "+restoreSteps+" 次");
      pendingPlay="";d.b.toast("请返回歌单顶部播放");return false;
    }
    // During a fling Flutter can expose neither direction for one frame, or a
    // clipped header that disappears on the next frame. Never use the footer.
    fastUntil=now+500;after=now+100;
    if(next==0 || p.has("对话框")){restoreFrame="";return true;}
    if(restorePhase==1){
      if(next!=SETS)return true;
      Entry card=null;
      for(Entry e:p.items){
        if(!e.tap() || e.rect.height()<=d.flutterPx(82) || !restoreTitle.equals(e.title()) || e.label.equals("新建歌单"))continue;
        if(card!=null){pendingPlay="";d.b.toast("存在同名歌单，请手动选择");return false;}
        card=e;
      }
      if(card==null)return true;
      if(!dispatchTap(card,false)){pendingPlay="";return false;}
      restorePhase=2;restoreFrame="";after=now+280;return true;
    }
    if(reopening)return true;
    Entry button=p.collectionAction(pendingPlay);
    Entry scroll=p.scroll;
    boolean back=scroll!=null && (scroll.actions&32)!=0;
    boolean visible=button!=null && button.rect.top>=d.flutterPx(48) && (restoreTitle.isEmpty() || p.has(restoreTitle));
    String frame=(visible?button.id+"/"+button.rect.toShortString():"-")+"/"+(scroll==null?"":scroll.id+"/"+scroll.actions)+"/"+p.listOffset;
    if(!frame.equals(restoreFrame)){restoreFrame=frame;restoreStable=now;return true;}
    if(now-restoreStable<150)return true;
    if(!visible || !sameFirst(p)){
      // Some host lists acknowledge scroll-back without moving. Re-enter only
      // from the known playlist route and never replay a cached node ID.
      if(restorePhase==0 && fromSets && !restoreTitle.isEmpty() && !firstLabel.isEmpty() && p.back()!=null){
        if(dispatchTap(p.back(),false)){
          restorePhase=1;restoreFrame="";after=now+280;return true;
        }
      }
      if(restorePhase==2)return true;
      if(back && surface.doAction(scroll,AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)){
        ++restoreSteps;restoreFrame="";after=now+350;
      }
      return true;
    }
    String operation=pendingPlay,expected=restoreTitle;int page=restoreMode,serial=d.b.searchSerial;
    pendingPlay="";
    d.b.beforeTouchPlay(()->{
      if(!touchPageReady(page,serial)){d.b.toast("页面已变化，请重新选择歌单");return;}
      try{
        Page fresh=surface.snapshot();Entry action=fresh.collectionAction(operation);
        if(identify(fresh)==page && action!=null && action.id==button.id && action.rect.equals(button.rect) &&
            (expected.isEmpty() || fresh.has(expected)) && sameFirst(fresh)){
          dispatchTap(action,true);return;
        }
      }catch(ReflectiveOperationException|RuntimeException ignored){}
      d.b.toast("歌单已变化，请重新选择");
    });
    return true;
  }
  private android.widget.HorizontalScrollView tabStrip;
  private String tabLayout="";
  private final Map<String,TextView> tabButtons=new LinkedHashMap<>();
  private String searchTabLayout(){return unit+"/"+inkScale+"/"+d.fontPercent+"/"+searchState.tabs;}
  private void addSearchTabs(LinearLayout col){
    String layout=searchTabLayout();
    if(!layout.equals(tabLayout)){
      tabLayout=layout;tabButtons.clear();
      tabStrip=new android.widget.HorizontalScrollView(getContext());
      tabStrip.setHorizontalScrollBarEnabled(false);
      LinearLayout filters=d.row();
      for(Map.Entry<String,String> filter:searchState.tabs.entrySet()){
        String label=filter.getValue(),name=filter.getKey();
        TextView category=action(label,v->chooseCategory(name),false);
        tabButtons.put(name,category);
        LinearLayout.LayoutParams tab=box(100,48);
        tab.width=Math.max(tab.width,(int)Math.ceil(category.getPaint().measureText(label))+u(36));
        tab.rightMargin=u(12);filters.addView(category,tab);
      }
      tabStrip.addView(filters,new FrameLayout.LayoutParams(-2,-1));
    }
    updateTabSelection();
    if(tabStrip.getParent()!=null)((ViewGroup)tabStrip.getParent()).removeView(tabStrip);
    col.addView(tabStrip,line(64));
  }
  private void updateTabSelection(){
    for(Map.Entry<String,TextView> tab:tabButtons.entrySet()){
      TextView button=tab.getValue();boolean on=tab.getKey().equals(searchState.target());
      if(button.isSelected()!=on){
        button.setSelected(on);button.setBackground(d.glass.surface(24,on));button.setTextColor(on?ACCENT:INK);
      }
    }
  }
  private void requestDetailCover(Page p,Entry title){
    if(title==null || title.edit || !title.title().equals(detail) || title.rect.top<=d.flutterPx(255)
        || Math.abs(title.rect.centerX()-p.width/2)>p.width/5 || detailSlot==null)return;
    int side=Math.min(Math.min(p.width/2,d.flutterPx(240)),title.rect.top-d.flutterPx(124));
    copyCover(title,detailSlot,(p.width-side)/2,title.rect.top-d.flutterPx(18)-side,side,400);
  }
  private void bindAlbumCover(FrameLayout slot,Bitmap art){
    View first=slot.getChildAt(0);
    if(first instanceof ImageView && first!=liveCover){
      if(slot.getTag()!=art){((ImageView)first).setImageBitmap(art);slot.setTag(art);}
      return;
    }
    slot.removeAllViews();
    ImageView cover=new ImageView(getContext());cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
    cover.setImageBitmap(art);slot.setTag(art);slot.addView(cover,d.fill());
  }
  private void results(Page p,ArrayList<Entry> rows){
    LinearLayout row=d.row();content.addView(row,d.fill());
    if(mode==DETAIL){
      if(firstLabel.isEmpty() && !rows.isEmpty() && p.collectionAction("播放")!=null)firstLabel=rows.get(0).label;
      Entry albumName=null;
      for(int i=0;i<p.items.size();i++){
        Entry e=p.items.get(i);if(e.label.matches("(共\\s*)?\\d+\\s*首.*")){
          count=e.label;
          Entry selected=requested.isEmpty()?null:p.named(requested);
          if(selected!=null && !selected.edit && selected.rect.bottom<=e.rect.top)albumName=selected;
          if(albumName==null)for(int j=i-1;j>=0;j--){Entry before=p.items.get(j);if(!before.tap() && !before.label.isEmpty()){albumName=before;break;}}
          if(albumName!=null)detail=albumName.title();
          if("专辑".equals(searchCategory()) && requested.equals(detail)){
            Entry play=p.collectionAction("播放");
            if(play!=null)for(Entry credit:p.items){
              if(credit.edit || credit.label.isEmpty() || credit.rect.top<e.rect.bottom || credit.rect.bottom>play.rect.top)continue;
              if(Math.abs(credit.rect.centerX()-p.width/2)<p.width/5){albumArtist=credit.title();break;}
            }
          }
          break;
        }
      }
      LinearLayout left=d.col();left.setGravity(Gravity.CENTER);int width=Math.min(ww/3,u(330));row.addView(left,new LinearLayout.LayoutParams(width,-1));
      int edge=Math.min(width-u(38),hh-u(163));if(edge>u(68)){
        FrameLayout art=sleeve(detail.isEmpty()?requested:detail,2);left.addView(art,new LinearLayout.LayoutParams(edge,edge));
        detailSlot=art;
        if(detailArt!=null)showArtwork(art,detailArt,false);
        if(detailArt==null || detailArt.getWidth()<400)requestDetailCover(p,albumName);
      }
      TextView name=text(detail.isEmpty()?requested:detail,24,INK);name.setGravity(Gravity.CENTER);name.setTypeface(Typeface.DEFAULT_BOLD);left.addView(name,line(48));
      if(!count.isEmpty()){TextView n=text(count,16,DIM);n.setGravity(Gravity.CENTER);left.addView(n,line(33));}
      LinearLayout transport=d.row();left.addView(transport,new LinearLayout.LayoutParams(width-u(14),u(60)));
      boolean artist=artistPage(p);
      for(String s:new String[]{"播放",artist?"专辑":"随机"}){
        TextView t=action(s.equals("播放")?"播放全部":s,v->{
          if(!artist){playCollection(s);return;}
          if(s.equals("专辑")){artistAlbums();return;}
          Entry play=current.action("播放全部");
          if(artistPage(current) && play!=null && play.tap())tap(play);else nativePage();
        },s.equals("播放"));
        LinearLayout.LayoutParams lp=d.weight();lp.setMargins(u(4),u(4),u(4),u(4));transport.addView(t,lp);
      }
    }else if(mode==TRACKS){for(String s:new String[]{"全部歌曲","最近播放","收藏"})if(p.has(s))requested=s;heading.setText(requested);}
    boolean history=mode==TRACKS && requested.equals("最近播放");
    boolean repeated=false;
    if(history && !rows.isEmpty()){rows=recent(rows,true);repeated=rows.isEmpty();}
    LinearLayout col=d.col();row.addView(col,d.weight());
    if(repeated){col.addView(text("本页歌曲已在前面显示",19,DIM),line(56));grid(col,rows,1,false,p.scroll);return;}
    if(mode==SEARCH && !searchState.category.isEmpty() && !searchState.tabs.isEmpty())addSearchTabs(col);
    bindResults(p,col,rows);
  }
  private void bindResults(Page p,LinearLayout col,ArrayList<Entry> rows){
    if(mode==SEARCH && searchState.status!=SearchState.Status.RESULTS)rows.clear();
    if(rows.isEmpty()){
      String message=mode==SEARCH?searchState.status.message:"暂无可显示的歌曲";
      if(mode!=SEARCH)for(Entry e:p.items)if(e.label.contains("未找到")||e.label.contains("无结果")||e.label.contains("暂无")||e.label.contains("没有找到"))message=e.label;
      LinearLayout empty=d.col();empty.setGravity(Gravity.CENTER);col.addView(empty,new LinearLayout.LayoutParams(-1,0,1));
      TextView t=text(message,21,DIM);t.setGravity(Gravity.CENTER);empty.addView(t,line(70));
      if(mode!=SEARCH || searchState.status!=SearchState.Status.LOADING)empty.addView(action("查看飞牛原页",v->nativePage(),false),box(170,54));
    }else{
      int listWidth=ww-(mode==DETAIL?Math.min(ww/3,u(330)):0);
      // The host may expose only two tracks below a tall playlist header.
      boolean fitsSingle=(mode==SEARCH || mode==DETAIL) && rows.size()<=8 && rows.size()*u(80)<=hh-u(mode==DETAIL?58:122);
      grid(col,rows,fitsSingle || listWidth<u(670)*d.fontPercent/100?1:2,false,p.scroll);
    }
  }
  void grid(LinearLayout parent,List<Entry> rows,int columns,boolean albums,Entry scroll){
    ScrollView sc=scroll();parent.addView(sc,new LinearLayout.LayoutParams(-1,0,1));LinearLayout col=d.col();col.setGravity(Gravity.TOP);sc.addView(col);LinearLayout row=null;
    boolean pagedGrid=mode==SEARCH || mode==DETAIL;
    int rowCount=(rows.size()+columns-1)/columns;
    int room=hh-(mode==SEARCH && tabStrip!=null && tabStrip.getParent()==parent?u(64):0);
    int minimum=Math.max(u(mode==SEARCH?64:77),u(60)*d.fontPercent/100);
    int directions=scroll==null?0:scroll.actions&48;
    boolean pagerVisible=!fingerprint.isEmpty() && (directions!=0 || (pagedGrid && rowCount>1 && rowCount*minimum>room));
    if(pagerVisible)room-=u(54);
    int height=u(77);
    for(int i=0;i<rows.size();i++){
      if(i%columns==0){
        if(mode==SEARCH || mode==DETAIL)
          height=DriveLayout.rowHeight(room,rowCount,minimum,u(mode==DETAIL?114:108),i/columns);
        row=d.row();col.addView(row,new LinearLayout.LayoutParams(-1,albums?Math.min(ww/columns+u(72),u(335)):height));
      }
      Entry e=rows.get(i);LinearLayout cell=albums?d.col():d.row();cell.setGravity(albums?Gravity.CENTER:Gravity.CENTER_VERTICAL);cell.setBackground(d.ripple(0,12));cell.setFocusable(true);d.glass.press(cell);
      boolean category=mode==SEARCH && !"单曲".equals(searchCategory());
      cell.setPadding(u(5),u(6),u(12),u(6));boolean set=albums||category||TRACK_COUNT.matcher(e.sub()).matches();
      int edge=albums?Math.min(ww/columns-u(26),u(244)):mode==SEARCH?Math.min(u(76),height-u(21)):u(56);
      // Album tracks expose a track number (or dash) followed by the song name.
      // Keep the original label for the host action and never crop the number as artwork.
      boolean numbered=mode==DETAIL && "专辑".equals(searchCategory()) && e.title().matches("-|[0-9]{1,3}") && !e.sub().isEmpty();
      boolean albumRow=numbered || activeAlbumRow(current,e);
      String[] songParts=numbered?e.label.split("\n",3):null;
      String title=numbered?songParts[1].trim():e.title();
      String subtitle=albumRow?(numbered && songParts.length==3?songParts[2].trim():detail.isEmpty()?requested:detail):e.sub();
      FrameLayout image=sleeve(title,i);cell.addView(image,new LinearLayout.LayoutParams(edge,edge));
      if(albumRow){
        if(detailArt!=null)bindAlbumCover(image,detailArt);
        else {image.removeAllViews();TextView number=text(!numbered || "-".equals(e.title())?"♪":e.title(),18,DIM);number.setGravity(Gravity.CENTER);image.addView(number,d.fill());}
      }else if(!albums && (!set || category)){
        // Attach the song image as part of the initial grid layout. Updating a
        // crop can then reuse this view instead of inserting a new child.
        if(mode==SEARCH && !category){
          ImageView art=new ImageView(getContext());art.setScaleType(ImageView.ScaleType.CENTER_CROP);
          image.addView(art,d.fill());
        }
        cover(e,image);
      }
      else if(albums)playlistCover(e,image);
      LinearLayout meta=d.col();meta.setGravity(Gravity.CENTER_VERTICAL);meta.setPadding(albums?u(6):u(16),albums?u(7):0,0,0);cell.addView(meta,albums?new LinearLayout.LayoutParams(edge,u(66)):d.weight());
      TextView name=text(title,19,INK);
      if(!set || category){
        (category?categoryArt:displayed).put(name,e);artSlots.put(name,image);
        if(albumRow)albumRows.add(name);
      }
      name.setTypeface(Typeface.DEFAULT_BOLD);
      meta.addView(name,wrap());meta.addView(text(subtitle,15,DIM),wrap());
      if(mode==SEARCH && artSlots.containsKey(name)){
        int request=searchState.request();
        cell.setOnClickListener(v->{
          if(mode!=SEARCH || !searchState.current(request) || !v.isShown())return;
          Entry bound=(category?categoryArt:displayed).get(name);
          if(bound!=null && bound.id==e.id && bound.label.equals(e.label))tap(bound);
        });
      }else cell.setOnClickListener(v->{if(set)requested=e.title();tap(e);});
      row.addView(cell,d.weight());
    }
    if(row!=null)while(row.getChildCount()<columns)row.addView(new View(getContext()),d.weight());
    if(pagerVisible){
      LinearLayout pager=d.row();pager.setGravity(Gravity.CENTER);parent.addView(pager,line(54));
      for(int i=0;i<2;i++){
        boolean next=i==1;int what=next?AccessibilityNodeInfo.ACTION_SCROLL_FORWARD:AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
        TextView btn=action(next?"下一页  ›":"‹  上一页",v->{
          // A single host viewport can span several screens at the driver's text size.
          int direction=next?1:-1;
          if(pagedGrid && sc.canScrollVertically(direction)){
            sc.scrollBy(0,direction*sc.getHeight());return;
          }
          if(scroll!=null && (directions&(next?16:32))!=0 && surface.doAction(scroll,what)){
            if(mode==TRACKS && requested.equals("最近播放"))historyIndex=Math.max(0,Math.min(historyPages.size(),historyIndex+direction));
            long now=SystemClock.uptimeMillis();
            boolean observe=current.songList!=null && current.songList.id==scroll.id;
            scrollCandidate=null;scrollDeadline=observe?now+350:0;
            int delay=observe?112:350;
            after=now+delay;fingerprint="";schedule(delay);
          }else d.b.toast("已到列表边界");
        },false);
        pager.addView(btn,box(132,48));
      }
      Runnable refresh=()->{
        for(int i=0;i<2;i++){
          boolean enabled=(directions&(i==1?16:32))!=0 || (pagedGrid && sc.canScrollVertically(i==1?1:-1));
          View button=pager.getChildAt(i);button.setEnabled(enabled);button.setAlpha(enabled?1:.4f);
        }
      };
      refresh.run();
      if(pagedGrid){
        sc.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->refresh.run());
        sc.setOnScrollChangeListener((v,x,y,oldX,oldY)->refresh.run());
      }
    }
  }
  FrameLayout sleeve(String name,int i){
    FrameLayout wrap=new FrameLayout(getContext());wrap.setBackground(d.round(PANEL,10));wrap.setClipToOutline(true);
    wrap.addView(new SleevePrint(getContext(),name),d.fill());return wrap;
  }
  static SurfaceView findSurface(View v){if(v instanceof SurfaceView)return (SurfaceView)v;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){SurfaceView s=findSurface(g.getChildAt(i));if(s!=null)return s;}}return null;}
  void playlistCover(Entry e,FrameLayout slot){
    if(e.rect.height()<e.rect.width()||e.rect.width()>current.width*.65f)return;
    copyCover(e,slot,e.rect.left,e.rect.top,e.rect.width(),360);
  }
  String imageKey(Entry e){
    if(mode==SEARCH){
      // Rebuilt tabs can allocate new IDs. Keep first-page reuse but isolate later
      // pages and same-name recordings, even when the old row has left the tree.
      String key="search/"+searchState.term+"\n"+searchCategory()+"\n"+e.label;
      if(current.listOffset>0 || (current.scroll!=null && (current.scroll.actions&32)!=0))
        return key+"\n@"+Math.round(current.listOffset)+"#"+e.id;
      for(Entry other:current.items)if(other.id!=e.id && other.label.equals(e.label) && other.tap())return key+"\n#"+e.id;
      return key;
    }
    return rowCoverKey(e);
  }
  boolean coverPage(Page p){
    if(p.has("退出登录") || p.has("对话框"))return false;
    if(mode!=SEARCH)return p.editors==0;
    return p.search() && !searchState.term.isEmpty() && surface.hasQuery(p,searchState.term)
        && searchState.term.equals(query.getText().toString().trim()) && !d.b.searching();
  }
  boolean searchRow(Page p,Entry e){
    if(e.edit || !e.tap() || (e.actions&12)!=0 || e.rect.width()<p.width*.85f || e.title().isEmpty()
        || e.rect.height()<d.flutterPx(56) || e.rect.height()>d.flutterPx(92) || p.editor==null)return false;
    // Validate the host header once for all rows and crop checks in this frame.
    if(p.searchTop<0){
      p.searchTop=Integer.MAX_VALUE;
      if(!p.search())return false;
      for(Entry tab:p.items)if(tab.rect.top>=p.editor.rect.bottom-1 && tab.rect.bottom<=p.editor.rect.bottom+d.flutterPx(96) && searchTab(tab)){
        p.searchTop=tab.rect.bottom;break;
      }
    }
    return p.searchTop<=e.rect.top+1;
  }
  void cover(Entry e,FrameLayout slot){
    String key=imageKey(e);
    if(!key.isEmpty()){
      Bitmap cached=listCovers.get(key);
      if(cached!=null && !cached.isRecycled()){
        slot.setTag(cached);showArtwork(slot,cached,false);
        if(slot.getChildAt(0) instanceof SleevePrint)slot.getChildAt(0).setVisibility(INVISIBLE);
        return;
      }
      slot.setTag(key);
    }
    if(mode==SEARCH){
      if(!searchRow(current,e))return;
      int edge=d.flutterPx(42);
      copyCover(e,slot,e.rect.left+d.flutterPx(19),e.rect.centerY()-edge/2,edge,100);return;
    }
    if(e.rect.height()<d.flutterPx(60))return;
    int edge=d.flutterPx(46);
    copyCover(e,slot,e.rect.left+d.flutterPx(17),e.rect.centerY()-edge/2,edge,100);
  }
  void showArtwork(FrameLayout slot,Bitmap bmp,boolean animate){
    View old=slot.getChildAt(1);
    if(old instanceof ImageView && old!=liveCover){
      ImageView art=(ImageView)old;
      if(!(art.getDrawable() instanceof BitmapDrawable) || ((BitmapDrawable)art.getDrawable()).getBitmap()!=bmp)
        art.setImageBitmap(bmp);
      return;
    }
    ImageView art=new ImageView(getContext());art.setImageBitmap(bmp);art.setScaleType(ImageView.ScaleType.CENTER_CROP);
    slot.addView(art,1,d.fill());if(animate)d.glass.enter(art,0,195);
  }
  boolean clearCrop(Page page,Entry entry,Rect area){
    // Flutter keeps rows under its pinned toolbar in the semantics tree.
    if(mode==SEARCH){
      if(!searchRow(page,entry) || area.bottom>page.height || area.left<0 || area.right>page.width ||
          page.editor==null || area.top<=page.editor.rect.bottom || !entry.rect.contains(area))return false;
      for(Entry item:page.items)if(item!=entry && (item.edit || (item.actions&12)!=0) && Rect.intersects(item.rect,area))return false;
    }else{
      // The host may restore a floating mini-player before it reports a song.
      // Keep its rounded edges out of the row cache even when title is empty.
      int inset=d.flutterPx(mode==DETAIL?100:88);
      if(area.top<d.flutterPx(80) || area.bottom>page.height-inset)return false;
    }
    Entry back=page.back();
    if(back!=null && area.top<back.rect.bottom+d.flutterPx(10))return false;
    for(Entry other:page.items){
      if(other.id==entry.id || !other.tap() || other.rect.width()>page.width*.4f)continue;
      if(Rect.intersects(other.rect,area))return false;
    }
    return true;
  }
  // Flat loading tiles, note glyphs and text on a toolbar have little distributed detail.
  final int[] cropPixels=new int[100*100],bins=new int[512];
  boolean isTrackCrop(Bitmap bmp){
    bmp.getPixels(cropPixels,0,100,0,0,100,100);
    Arrays.fill(bins,0);int distinct=0,peak=0,texture=0;
    for(int by=0;by<4;by++)for(int bx=0;bx<4;bx++){
      int low=255,high=0;
      for(int y=0;y<4;y++)for(int x=0;x<4;x++){
        int c=cropPixels[((by*4+y)*6+5)*100+(bx*4+x)*6+5];
        if(Color.alpha(c)<240)return false;
        int r=Color.red(c),g=Color.green(c),b=Color.blue(c);
        int bin=(r>>5)*64+(g>>5)*8+(b>>5);
        if(++bins[bin]==1)distinct++;
        peak=Math.max(peak,bins[bin]);
        int l=(r+2*g+b)/4;low=Math.min(low,l);high=Math.max(high,l);
      }
      if(high-low>=18)texture++;
    }
    if(peak<202 && distinct>=6 && texture>=7)return true;
    // Minimalist covers can have very few edges. Require two substantial, distinct
    // chromatic regions so a grey loading tile or a single icon cannot qualify.
    if(peak>=202)return false;
    for(int i=0;i<bins.length;i++)if(bins[i]>=34){
      int r=i>>6,g=(i>>3)&7,b=i&7;
      if(Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<3)continue;
      for(int j=i+1;j<bins.length;j++)if(bins[j]>=34){
        int x=j>>6,y=(j>>3)&7,z=j&7;
        if(Math.max(x,Math.max(y,z))-Math.min(x,Math.min(y,z))>=3 && Math.abs(x-r)+Math.abs(y-g)+Math.abs(z-b)>=6)return true;
      }
    }
    return false;
  }
  boolean validCrop(Page page,Entry e,Rect crop){
    if(e.edit)return false;
    for(Entry item:page.items)if(item.id==e.id)
      return !item.edit && item.label.equals(e.label) && item.rect.equals(e.rect) && clearCrop(page,item,crop);
    return false;
  }
  CoverBatch covers;
  // Keep crop validation on the UI thread, without waiting behind an unrelated
  // traversal barrier when the copied surface is already available.
  private final Handler coverHandler=Build.VERSION.SDK_INT>=28
      ?Handler.createAsync(Looper.getMainLooper()):new Handler(Looper.getMainLooper());
  final class CoverJob {
    final Entry entry;final Rect crop;final int size;
    final ArrayList<FrameLayout> slots=new ArrayList<>();
    Bitmap result,previous;
    CoverJob(Entry e,Rect area,int resolution){entry=e;crop=area;size=resolution;}
    // A valid crop can still contain a blending placeholder. Only retain it
    // across pages when a later frame of the same host row agrees pixel for pixel.
    boolean settled(Bitmap bmp){
      // An exact match inherits the earlier crop's validation. Avoid reading
      // 10,000 pixels or rescaling the same album again on the UI thread.
      return previous!=null && previous.sameAs(bmp);
    }
    boolean visible(){
      slots.removeIf(slot->!slot.isShown() || (size==100 && (!artSlots.containsValue(slot) || slot.getTag() instanceof Bitmap)));
      return !slots.isEmpty();
    }
    boolean publish(){
      Bitmap bmp=result;result=null;
      if(bmp==null)return false;
      if(size==100){
        boolean confirmed=settled(bmp),bound=false;
        if(!confirmed){
          if(!isTrackCrop(bmp)){previous=null;return false;}
          previous=bmp;
        }
        String id=imageKey(entry);
        for(FrameLayout slot:slots){
          if(!id.isEmpty() && !id.equals(slot.getTag()))continue;
          // Preview immediately, without another fade. Leave the identity tag
          // in place so the same job can replace the preview without layering.
          if(!confirmed){
            if(liveCover.getParent()!=slot){
              showArtwork(slot,bmp,false);
              if(slot.getChildAt(0) instanceof SleevePrint)slot.getChildAt(0).setVisibility(INVISIBLE);
            }
            continue;
          }
          bmp=previous;bound=true;slot.setTag(bmp);
          if(liveCover.getParent()==slot)slot.removeView(liveCover);
          showArtwork(slot,bmp,false);
          // The opaque, confirmed image now covers the vector print. Avoid
          // drawing dozens of paths underneath it on every animation frame.
          if(slot.getChildAt(0) instanceof SleevePrint)slot.getChildAt(0).setVisibility(INVISIBLE);
        }
        if(!confirmed)return false;
        if(!bound)return true;
        if(!id.isEmpty())listCovers.put(id,bmp);
        if(mode==SEARCH && "单曲".equals(searchCategory())){
          id=rowCoverKey(entry);
          if(!id.isEmpty()){
            for(Entry other:displayed.values())if(other.id!=entry.id && other.title().equals(entry.title()) && id.equals(rowCoverKey(other)))return true;
            listCovers.put(id,bmp);
          }
        }
        if(!id.isEmpty() && id.equals(coverKey(d.b.title,d.b.artist)))d.b.offerListCover();
      }else{
        int rgb=bmp.getPixel(size/4,size/4);
        if(Math.abs(Color.red(rgb)-Color.green(rgb))<6 && Math.abs(Color.blue(rgb)-Color.red(rgb))<7 && Color.red(rgb)<75)return false;
        for(FrameLayout slot:slots){
          if(slot==detailSlot && mode==DETAIL){
            if(detailArt!=null && detailArt.sameAs(bmp))return true;
            if(!settled(bmp)){
              if(!isTrackCrop(Bitmap.createScaledBitmap(bmp,100,100,true))){previous=null;return false;}
              previous=bmp;
              if(detailArt==null)showArtwork(slot,bmp,false);
              return false;
            }
            bmp=previous;detailArt=bmp;showArtwork(slot,bmp,false);
            for(TextView name:albumRows)bindAlbumCover(artSlots.get(name),bmp);
          }else showArtwork(slot,bmp,true);
        }
      }
      return true;
    }
  }
  // Main thread only. A fresh snapshot validates the previous frame's results and
  // the next requests together. Never reuse a snapshot across frames or actions.
  final class CoverBatch implements Choreographer.FrameCallback {
    final String key=fingerprint;
    final int pageMode=mode;
    final Choreographer frames=Choreographer.getInstance();
    final ArrayDeque<CoverJob> queue=new ArrayDeque<>(),retry=new ArrayDeque<>();
    final ArrayList<CoverJob> pending=new ArrayList<>(3);
    SurfaceView source;Surface buffer;int width,height,inFlight,round;boolean columnFailed;
    long previewDue;
    final Runnable confirmPreview=this::advance;
    boolean valid(){
      // sync assigns a new fingerprint object on redraw, even for identical labels.
      return covers==this && key==fingerprint && pageMode==mode && mode!=0 && active && !manual && goal==0 && leaving==0 && (mode==SEARCH?current.search():current.editors==0);
    }
    void cancel(){
      frames.removeFrameCallback(this);
      coverHandler.removeCallbacks(confirmPreview);
      if(covers==this)covers=null;
      queue.clear();retry.clear();pending.clear();
    }
    // Copy aligned song sleeves together, never the full page or title column.
    // Each crop is still validated against a new host frame before publication.
    void requestColumn(Page page){
      // Retry a successful copy of immature covers as a column too. Only a
      // transport error needs the individual PixelCopy fallback.
      if(columnFailed || queue.size()<2)return;
      ArrayList<CoverJob> group=new ArrayList<>();
      Rect strip=new Rect();
      for(CoverJob job:queue){
        Rect r=job.crop;
        if(job.size!=100 || r.width()!=r.height() || r.right>width || r.bottom>height || !job.visible() || !validCrop(page,job.entry,r))continue;
        if(!strip.isEmpty() && (r.left!=strip.left || r.right!=strip.right || r.top<strip.bottom || r.bottom-strip.top>r.width()*24))break;
        // Outside search only join adjacent host rows. Never span an unrelated section.
        if(pageMode!=SEARCH && !group.isEmpty() && job.entry.rect.top>group.get(group.size()-1).entry.rect.bottom+1)break;
        strip.union(r);group.add(job);
        if(group.size()==12)break;
      }
      if(group.size()<2)return;
      float scale=100f/strip.width();
      Bitmap column=Bitmap.createBitmap(100,Math.round(strip.height()*scale),Bitmap.Config.ARGB_8888);
      try{
        PixelCopy.request(source,strip,column,code->{
          if(!valid()){cancel();return;}
          if(code==PixelCopy.SUCCESS){
            for(CoverJob job:group){
              int top=Math.round((job.crop.top-strip.top)*scale);
              if(top>=0 && top+100<=column.getHeight())job.result=Bitmap.createBitmap(column,0,top,100,100);
            }
          }else columnFailed=true;
          // PixelCopy calls back asynchronously on the UI handler. Revalidate
          // the live surface and publish now, before the next traversal.
          --inFlight;advance();
        },coverHandler);
        queue.removeAll(group);pending.addAll(group);++inFlight;
      }catch(RuntimeException unavailable){/* Individual requests below remain available. */}
    }
    void request(CoverJob job){
      pending.add(job);
      Bitmap bmp=Bitmap.createBitmap(job.size,job.size,Bitmap.Config.ARGB_8888);
      inFlight++;
      try{
        PixelCopy.request(source,new Rect(job.crop),bmp,code->{
          if(!valid()){cancel();return;}
          if(code==PixelCopy.SUCCESS)job.result=bmp;
          if(--inFlight==0)advance();
        },coverHandler);
      }catch(RuntimeException unavailable){inFlight--;}
    }
    public void doFrame(long time){advance(null);}
    private void advance(){advance(null);}
    private void advance(Page sameTurn){
      if(!valid()){cancel();return;}
      if(inFlight!=0)return;
      // Semantics traversal and missing-art rechecks need not be in screen
      // order. Group by geometry before the first copy instead of copying
      // separate fragments of the same column across multiple GPU round trips.
      if(round==0 && pending.isEmpty() && queue.size()>1){
        ArrayList<CoverJob> ordered=new ArrayList<>(queue);
        ordered.sort(Comparator.comparingInt((CoverJob j)->j.crop.left).thenComparingInt(j->j.crop.top));
        queue.clear();queue.addAll(ordered);
      }
      try{
        SurfaceView s=findSurface(d.flutter);
        if(s==null || !s.getHolder().getSurface().isValid()){cancel();return;}
        Surface target=s.getHolder().getSurface();
        if(source!=null && (source!=s || buffer!=target || width!=s.getWidth() || height!=s.getHeight())){cancel();return;}
        source=s;buffer=target;width=s.getWidth();height=s.getHeight();
        Page page=sameTurn!=null?sameTurn:surface.snapshot();
        if(!coverPage(page) || identify(page)!=pageMode){cancel();return;}
        if(pageMode==SEARCH){
          for(Entry tab:page.items)if(tab.selected && searchTab(tab) && !searchCategory().equals(SearchState.category(tab.label))){cancel();return;}
        }
        for(CoverJob job:pending){
          if(!job.visible() || !validCrop(page,job.entry,job.crop))continue;
          Bitmap prior=job.previous;
          if(!job.publish() && round<(pageMode==SEARCH?4:3)){
            retry.add(job);
            if(pageMode==SEARCH && job.previous!=null && job.previous!=prior)
              previewDue=SystemClock.uptimeMillis()+320;
          }
        }
        pending.clear();
        requestColumn(page);
        if(inFlight!=0)return;
        while(!queue.isEmpty() && pending.size()<3){
          CoverJob job=queue.remove();Rect r=job.crop;
          if(!job.visible() || r.right>s.getWidth() || r.bottom>s.getHeight() || !validCrop(page,job.entry,r))continue;
          request(job);
        }
        if(inFlight!=0)return;
        if(!pending.isEmpty())frames.postFrameCallback(this);
        else if(!retry.isEmpty()){
          ++round;queue.addAll(retry);retry.clear();
          // Start the 320 ms guard at the last new preview, not after every
          // column finishes. A second copy still has to pass all row checks
          // and match the preview pixel for pixel. Blank/error rounds back off.
          if(previewDue!=0){
            coverHandler.postAtTime(confirmPreview,previewDue);
            previewDue=0;
            return;
          }
          int delay=round==1?320:round==2?550:950;
          if(pageMode==SEARCH){
            delay=round==1?120:round==2?240:round==3?400:700;
            for(CoverJob job:queue)if(job.previous!=null){delay=Math.max(320,delay);break;}
          }
          frames.postFrameCallbackDelayed(this,delay);
        }else cancel();
      }catch(ReflectiveOperationException|RuntimeException unavailable){cancel();}
    }
  }
  void copyCover(Entry e,FrameLayout slot,int x,int y,int edge,int resolution){
    if(Build.VERSION.SDK_INT<26 || fingerprint.isEmpty() || edge<=0 || x<0 || y<0 || e.edit || (mode==SEARCH?!current.search():current.editors!=0))return;
    Rect area=new Rect(x,y,x+edge,y+edge);
    if(resolution==100 && !e.rect.contains(area))return;
    if(covers!=null && !covers.valid())covers.cancel();
    if(covers==null){
      covers=new CoverBatch();
      // Prioritize the first song results. Avoid reading a transient category
      // while the driver is still moving through tabs or the host is sliding.
      if(mode==SEARCH && "单曲".equals(searchCategory()))covers.frames.postFrameCallback(covers);
      else covers.frames.postFrameCallbackDelayed(covers,mode==SEARCH?140:130);
    }
    for(CoverJob job:covers.queue){
      if(job.entry.id==e.id && job.size==resolution && job.crop.equals(area) && job.entry.label.equals(e.label) && job.entry.rect.equals(e.rect)){
        if(!job.slots.contains(slot))job.slots.add(slot);
        return;
      }
    }
    CoverJob job=new CoverJob(e,area,resolution);job.slots.add(slot);covers.queue.add(job);
  }
  final class Icon extends View {
    final int id;final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    Icon(int value){super(d.host);id=value;p.setStrokeWidth(1.8f);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);p.setStyle(Paint.Style.STROKE);}
    final Path a=new Path();
    protected void onDraw(Canvas c){c.scale(inkScale,inkScale,getWidth()*.5f,getHeight()*.5f);c.scale(getWidth()/24f,getHeight()/24f);p.setColor(id>4||((View)getParent()).isSelected()?ACCENT:DIM);p.setAlpha(255);a.rewind();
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
