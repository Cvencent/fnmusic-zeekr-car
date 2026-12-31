package com.cvencent.fnmusic.zeekr.oem;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.session.MediaSessionCompat.QueueItem;
import android.text.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import com.cvencent.fnmusic.zeekr.car.fnos.LrcParser;
import java.io.*;
import java.util.*;
import static android.support.v4.media.session.PlaybackStateCompat.*;

/** Keep the original Flutter surface attached. Resize its viewport before laying out the player. */
final class Deck extends FrameLayout {
  static final int INK = 0xfffff8f4, SOFT = 0xffe1d4d6, RED = 0xffff907e, NIGHT = 0xff110f16;
  final Glass glass=new Glass(this);
  final TextView credits;
  int styledPage=-1, shadeStyle=-1;
  final Activity host;
  final OemBridge b;
  final float scale;
  float uiScale;
  int flutterPx(float n){return Math.round(n*CarViewport.density(flutter,scale));}
  final ImageView sky, backdrop;
  final AlbumSleeve cover;
  final View shade;
  final FrameLayout body;
  final LinearLayout header, controls, player, intro, footer;
  final TextView title, artist, start, end, expand, hero, hint, source;
  final ModeButton mode;
  final Transport play;
  final TextView[] tabs = new TextView[3];
  final LinearLayout captions;
  final TextView current;
  final TextView[] history = new TextView[3];
  TextView lyricProbe;
  Object lastTranslations;
  boolean showingLive;
  final SeekBar seek;
  final ListView lyricList, queueList;
  ListView list;
  final Rows lyrics = new Rows(true), songs = new Rows(false);
  Object lastSongs;
  String rowTrack="";
  long rowActive=-1;
  boolean rowFull, rowCompact;
  int rowFont, rowLyric;
  boolean rowTranslate,rowPaired;
  private final Runnable requestRows=this::loadVisibleQueue;
  private int queueRetries;
  private void loadVisibleQueue(){
    if(b.screen!=this || page!=2 || !isShown() || b.nativeQueue==null)return;
    if(b.nativeQueue.requestVisible() && queueRetries++<4)postDelayed(requestRows,350);
  }
  final View flutter;
  final FrameLayout root;
  Cockpit cockpit;
  OriginalControls original;
  boolean widePreferred;
  boolean originalWide(){return widePreferred && !full && cockpit!=null && !cockpit.manual;}
  void refreshLoading(){
    if(original!=null)original.refresh();
    if(play!=null)play.invalidate();
    if(cockpit!=null && !originalWide()){cockpit.play.invalidate();cockpit.subtitle();}
  }
  void switchLayout(boolean wide){
    if(b.queueBusy()){b.toast("正在更新播放队列，请稍后切换");return;}
    widePreferred=wide;dockPrefs().edit().putBoolean("officialLandscape",wide).apply();
    cockpit.manual=false;cockpit.automaticFallback=false;cockpit.returning=false;
    cockpit.goal=cockpit.leaving=0;cockpit.active=false;cockpit.fingerprint="";
    cockpit.forgetPages();cockpit.clearGrid();cockpit.navPending(false);
    full=false;fit();render();cockpit.schedule(0);
  }
  final LinearLayout nativeHeader;
  final TextView returnCar;
  boolean full, tracking, compact;
  int page, lastLine = -2, insetTop, insetBottom, insetRight, paneWidth, paneHeight;
  // The car launcher can draw its climate strip without reporting a navigation inset.
  static final int DEFAULT_DOCK = 10;
  int dockPercent, reportedBottom;
  int lyricPercent=100,fontPercent=100,sidePercent=100;
  boolean pairedLyrics=true,motionEnabled=true,showTranslation=true;
  void readDisplay(){
    SharedPreferences p=dockPrefs();
    lyricPercent=p.getInt("lyricSize",100);fontPercent=p.getInt("fontSize",100);sidePercent=p.getInt("sideSize",100);
    pairedLyrics=p.getBoolean("pairedLyrics",true);motionEnabled=p.getBoolean("motion",true);showTranslation=p.getBoolean("translation",true);
  }
  void applyDisplay(){
    readDisplay();cockpit.fingerprint="";fit();render();cockpit.schedule(0);
  }
  DriveMenu menu;
  void displayOptions(){
    String[] labels={"车机文字","歌词字号","侧栏封面","歌词双栏","界面与唱片动画","显示译文","断网后尝试续播"};
    String[] keys={"fontSize","lyricSize","sideSize","pairedLyrics","motion","translation","resumeNetwork"};
    SharedPreferences p=dockPrefs();DriveMenu options=new DriveMenu(this,"显示与歌词");
    for(int i=0;i<keys.length;i++){
      String key=keys[i],name=labels[i];
      if(i<3){
        int[] values=i==1?new int[]{80,90,100,110,125,140}:new int[]{90,100,110,120};
        int value=p.getInt(key,100);
        options.item(name,value+"%   ›",false,()->{
          String[] sizes=new String[values.length];int selected=-1;
          for(int k=0;k<values.length;k++){sizes[k]=values[k]+"%";if(values[k]==value)selected=k;}
          new DriveMenu(this,name).choose(sizes,selected,k->{p.edit().putInt(key,values[k]).apply();applyDisplay();displayOptions();});
        });
      }else{
        boolean on=p.getBoolean(key,true);
        options.item(name,on?"开":"关",false,()->{p.edit().putBoolean(key,!on).apply();applyDisplay();displayOptions();});
      }
    }
    options.item("恢复默认","",false,()->{SharedPreferences.Editor edit=p.edit();for(String key:keys)edit.remove(key);edit.apply();applyDisplay();});
    options.show();
  }
  long manualScroll;
  Object lastRows;
  String currentId = "";
  Bitmap currentArt;
  private volatile int artGeneration;
  private boolean backgroundRequested;
  final Runnable tick = new Runnable() {
    public void run() {
      if (!isAttachedToWindow() || getWindowVisibility()!=VISIBLE || getVisibility()!=VISIBLE)return;
      clock();if(android.os.SystemClock.uptimeMillis()>=nextPowerCheck)syncMotion();postDelayed(this, b.playing() ? 300 : 950);
    }
  };
  private void loadBackground(){
    if(backgroundRequested)return;
    backgroundRequested=true;
    b.io.execute(()->{
      try(InputStream f=b.ctx.getAssets().open("zeekr-road.png")){
        BitmapFactory.Options o=new BitmapFactory.Options();o.inSampleSize=2;
        Bitmap bitmap=BitmapFactory.decodeStream(f,null,o);
        if(bitmap==null)return;
        Bitmap haze=AlbumSleeve.ambient(bitmap),fallback=AlbumSleeve.stage(null);
        b.main.post(()->{
          if(b.screen!=this)return;
          sky.setImageBitmap(bitmap);glass.road=haze;glass.fallback=fallback;glass.refresh();
          if(cockpit!=null){
            if(cockpit.panorama!=null)cockpit.panorama.setImageBitmap(bitmap);
            if(b.art==null)cockpit.thumb.setImageBitmap(bitmap);
          }
        });
      }catch(IOException ignored){}
    });
  }
  static void install(Activity a, OemBridge bridge) {
    View content = a.findViewById(android.R.id.content);
    if (!(content instanceof FrameLayout)) { EventLog.log("UI", "未知窗口类型"); return; }
    FrameLayout root = (FrameLayout) content;
    if (root.getChildCount() < 1 || root.getChildAt(0) instanceof Deck) return;
    Deck deck = new Deck(a, bridge, root);
    root.addView(deck, new LayoutParams(1, -1, Gravity.RIGHT));
    bridge.screen = deck;
    deck.cockpit = new Cockpit(deck);
    root.addView(deck.cockpit, deck.fill());
    // Older builds only persisted an explicit switch, never their default.
    deck.widePreferred=deck.dockPrefs().getBoolean("officialLandscape",DriveLayout.DEFAULT_OFFICIAL);
    deck.original=new OriginalControls(deck);
    root.addView(deck.original,new LayoutParams(deck.dp(80),-1,Gravity.LEFT|Gravity.TOP));
    deck.cockpit.start();
    root.addOnLayoutChangeListener((v,l,t,r,d,ol,ot,or,od) -> {
      if (r-l != or-ol || d-t != od-ot) { deck.fit(); deck.render(); }
    });
    deck.fit(); deck.render(); deck.requestApplyInsets();
    EventLog.log("UI", "已打开横屏播放器");
  }
  Deck(Activity a, OemBridge bridge, FrameLayout parent) {
    super(a); host = a; b = bridge; root = parent; flutter = root.getChildAt(0);
    scale = getResources().getDisplayMetrics().density;readDisplay();
    uiScale=DriveLayout.scale(scale,parent.getWidth(),parent.getHeight());
    setBackgroundColor(NIGHT); setClickable(true);
    sky = new ImageView(a); sky.setScaleType(ImageView.ScaleType.CENTER_CROP); addView(sky, fill());
    backdrop=new ImageView(a);backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);addView(backdrop,fill());
    shade = new View(a); addView(shade, fill());
    LinearLayout stack = col(); addView(stack, fill());
    header = row(); stack.addView(header, wide(64));
    String[] labels = {"播放", "歌词", "队列"};
    for (int i=0;i<3;i++) {
      int index = i;
      TextView t=label(labels[i],18,INK);t.setGravity(Gravity.CENTER);t.setFocusable(true);
      StateListDrawable selector=new StateListDrawable();
      selector.addState(new int[]{android.R.attr.state_selected},glass.surface(24,true));
      selector.addState(new int[0],ripple(0,24));t.setBackground(selector);
      t.setOnClickListener(v->change(index));tabs[i]=t;header.addView(t,fixed(84,52));
    }
    header.addView(new View(a), weight());
    TextView diag = button("连接状态", v -> diagnostics()); header.addView(diag, fixed(100,48));
    expand = button("全屏", v -> toggle()); header.addView(expand, fixed(72,48));
    // Keep header hit rectangles fixed even while the body is animating.
    header.setMotionEventSplittingEnabled(false);
    for(TextView tab:tabs)headerTouch(tab);
    headerTouch(expand);headerTouch(diag);
    body = new FrameLayout(a); stack.addView(body, new LinearLayout.LayoutParams(-1,0,1));
    intro = col(); intro.setGravity(Gravity.BOTTOM | Gravity.LEFT); body.addView(intro, fill());
    source = label("FN  MUSIC     /     DRIVE", 14, INK); source.setLetterSpacing(.16f);
    intro.addView(source, wide(32));
    hero = label("一路好音乐", 44, INK); hero.setTypeface(Typeface.DEFAULT_BOLD);
    intro.addView(hero, new LinearLayout.LayoutParams(-1,-2));
    hint = label("在左侧选一首歌，开始播放", 18, SOFT); intro.addView(hint,wide(52));
    player = row(); body.addView(player, fill());
    cover = new AlbumSleeve(this);
    cover.setOnClickListener(v -> toggle()); cover.setContentDescription("切换全屏播放");
    player.addView(cover, fixed(200,200));
    LinearLayout info = col(); info.setGravity(Gravity.CENTER_VERTICAL); player.addView(info, weight());
    title = label("", 34, INK); title.setTypeface(Typeface.DEFAULT_BOLD); title.setSingleLine(false); title.setMaxLines(2);
    artist = label("", 19, SOFT);
    credits=label("",21,SOFT);
    info.addView(title, new LinearLayout.LayoutParams(-1,-2));info.addView(credits,wide(44));info.addView(artist, wide(48));
    glass.press(cover);
    lyricList=makeList(lyrics);queueList=makeList(songs);list=lyricList;
    queueList.setBackground(glass.surface(24,false));queueList.setClipToOutline(true);
    lyricList.setOnTouchListener((v,e)->{
      int action=e.getActionMasked();
      manualScroll=action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL
          ?android.os.SystemClock.elapsedRealtime()+4800:Long.MAX_VALUE;
      return false;
    });
    lyricList.addOnLayoutChangeListener((v,l,t,r,d,ol,ot,or,od)->{
      if(r-l!=or-ol || d-t!=od-ot)v.post(()->{
        if(page==1 && !b.lines.isEmpty()){
          lyrics.notifyDataSetChanged();centerLyric(false);
        }
      });
    });
    lyricList.setOnItemClickListener((v,child,i,key)->{
      if(page!=1 || b.controls==null || i<0 || i>=b.lines.size())return;
      if(b.can(ACTION_SEEK_TO)){
        b.controls.seekTo(b.lines.get(i).timeMs);
        manualScroll=1;
      }else b.toast("当前曲目不支持跳转");
    });
    queueList.setOnItemClickListener((v,child,i,key)->{
      if(page==2 && b.controls!=null && i>=0 && i<b.queue.size())b.select(b.queue.get(i));
    });
    captions=col();body.addView(captions,fill());
    // Measure all history lines, then clip the oldest first on short displays.
    LinearLayout past=new LinearLayout(a){
      protected void onMeasure(int width,int height){
        super.onMeasure(width,MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
        setMeasuredDimension(getMeasuredWidth(),resolveSize(getMeasuredHeight(),height));
      }
    };
    past.setOrientation(LinearLayout.VERTICAL);past.setGravity(Gravity.BOTTOM);
    captions.addView(past,new LinearLayout.LayoutParams(-1,0,1));
    for(int i=0;i<history.length;i++){
      TextView line=history[i]=label("",20,SOFT);
      line.setPadding(0,dp(5),0,dp(5));past.addView(line,new LinearLayout.LayoutParams(-1,-2));
    }
    current=label("",32,INK);current.setTypeface(Typeface.DEFAULT_BOLD);current.setSingleLine(false);
    captions.addView(current,new LinearLayout.LayoutParams(-1,-2));
    current.setLineSpacing(dp(3),1f);
    captions.addView(new Space(a),new LinearLayout.LayoutParams(-1,0,1));
    footer = col();footer.setBackground(glass.panel(30));stack.addView(footer, new LinearLayout.LayoutParams(-1,-2));
    expand.setBackground(glass.surface(24,false));
    LinearLayout time = row(); footer.addView(time, wide(48));
    start = label("0:00", 15, SOFT); end = label("0:00",15,SOFT); end.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
    time.addView(start,fixed(58,48)); seek = new SeekBar(new android.view.ContextThemeWrapper(a,android.R.style.Theme_Material_NoActionBar)); seek.setMax(10000);
    seek.setThumbTintList(ColorStateList.valueOf(INK)); seek.setProgressTintList(ColorStateList.valueOf(RED));
    seek.setProgressBackgroundTintList(ColorStateList.valueOf(0x50ffffff)); time.addView(seek,weight()); time.addView(end,fixed(58,48));
    seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      public void onStartTrackingTouch(SeekBar s) { tracking=true;displayedSecond=-1; }
      public void onProgressChanged(SeekBar s, int value, boolean user) { if (user) updateText(start,fmt(b.length*value/10000)); }
      public void onStopTrackingTouch(SeekBar s) {
        tracking = false;
        if (b.controls != null && b.can(ACTION_SEEK_TO)) b.controls.seekTo(b.length*s.getProgress()/10000);
      }
    });
    // Two equal slots on each side of play. Leave the outer right edge untappable.
    controls = row(); controls.setWeightSum(4); footer.addView(controls, wide(84));
    mode = new ModeButton(); controls.addView(mode,weight());
    controls.addView(new Transport(-1,"上一首",v -> b.skip(false)), weight());
    play = new Transport(0,"播放", v -> b.playPressed());
    controls.addView(play, fixed(72,72));
    controls.addView(new Transport(1,"下一首",v -> b.skip(true)),weight());
    root.setBackgroundColor(NIGHT);
    nativeHeader=row();nativeHeader.setBackgroundColor(NIGHT);nativeHeader.setVisibility(GONE);
    returnCar=button("‹  返回车机",v->cockpit.resumeCar());size(returnCar,21);returnCar.setTypeface(Typeface.DEFAULT_BOLD);
    returnCar.setBackground(ripple(0xffa92542,28));nativeHeader.addView(returnCar,fixed(182,56));
    TextView nativeTitle=label("飞牛原版页面",19,SOFT);nativeTitle.setPadding(dp(22),0,0,0);
    nativeHeader.addView(nativeTitle,weight());
    parent.addView(nativeHeader,new LayoutParams(-1,dp(80),Gravity.TOP));
    dockPercent = dockPrefs().getInt("bottomPercent", DEFAULT_DOCK);
    setOnApplyWindowInsetsListener((v,in) -> {
      int top = Math.min(dp(52),in.getSystemWindowInsetTop());
      int right = Math.min(dp(80),in.getSystemWindowInsetRight());
      int bottom = navigationBottom(in);
      if (top != insetTop || bottom != reportedBottom || right != insetRight) {
        insetTop = top; reportedBottom = bottom; insetRight = right; fit(); render();
      }
      return in;
    });
  }
  SharedPreferences dockPrefs() { return host.getSharedPreferences("drive_layout", Context.MODE_PRIVATE); }
  void adjustDock() {
    int[] values = {0, 8, 10, 12, 14, 16, 18};
    String[] labels = new String[values.length];
    int selected=-1;
    for (int i=0; i<values.length; i++) {
      int n=values[i];if(n==dockPercent)selected=i;
      labels[i]=n==0?"跟随系统底栏":n+"%"+(n==DEFAULT_DOCK?"（默认）":"");
    }
    DriveMenu options=new DriveMenu(this,"底栏高度");
    options.note("如果空调栏挡住了播放条，选更大的比例让播放条上移。");
    options.choose(labels,selected,i->{
      dockPercent=values[i];dockPrefs().edit().putInt("bottomPercent",dockPercent).apply();fit();render();
    });
  }
  static int navigationBottom(WindowInsets in) {
    if (in == null) return 0;
    // Exclude the soft keyboard, which shares the legacy system-window bottom.
    if (android.os.Build.VERSION.SDK_INT >= 30)
      return in.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars() | WindowInsets.Type.displayCutout()).bottom;
    return in.getStableInsetBottom();
  }
  static int safeBottom(int height, int percent, int navigation, int alreadyExcluded) {
    int target = Math.max(Math.round(height*percent/100f), navigation);
    return Math.max(0, target - alreadyExcluded);
  }
  private void headerTouch(TextView button){
    final int slop=Math.max(dp(10),ViewConfiguration.get(host).getScaledTouchSlop());
    button.setOnTouchListener(new OnTouchListener(){
      int pointer=-1;
      public boolean onTouch(View view,MotionEvent e){
        if(!view.isEnabled())return false;
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
          pointer=e.getPointerId(0);view.drawableHotspotChanged(e.getX(),e.getY());view.setPressed(true);
          return true;
        }
        if(pointer<0)return true;
        int index=e.findPointerIndex(pointer);
        boolean cancel=action==MotionEvent.ACTION_CANCEL || e.getPointerCount()!=1 || index<0 ||
            e.getX(index)<-slop || e.getY(index)<-slop || e.getX(index)>=view.getWidth()+slop || e.getY(index)>=view.getHeight()+slop;
        if(cancel || action==MotionEvent.ACTION_UP){
          pointer=-1;view.setPressed(false);
          if(!cancel && view.isShown())view.performClick();
        }
        return true;
      }
    });
  }
  void fit() {
    lastGeometry=-1;
    int w = root.getWidth(), h = root.getHeight(); if (w<=0 || h<=0) return;
    View decor = root.getRootView();
    int[] location = new int[2]; root.getLocationInWindow(location);
    int excluded = Math.max(0, decor.getHeight()-location[1]-h);
    int navigation = Math.max(reportedBottom, navigationBottom(root.getRootWindowInsets()));
    insetBottom = safeBottom(h+excluded, dockPercent, navigation, excluded);
    int usableWidth=w-insetRight, usableHeight=h-insetTop-insetBottom;
    float nextScale=DriveLayout.scale(scale,usableWidth,usableHeight);
    if(nextScale!=uiScale){uiScale=nextScale;rowFont=rowLyric=-1;}
    boolean small = usableWidth < dp(650) || usableHeight < dp(272) || h > w;
    int left = small ? Math.max(1,usableWidth) : DriveLayout.libraryWidth(usableWidth,h,uiScale);
    if (small) {
      full = false;
      flutter.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }
    LayoutParams lp = (LayoutParams)flutter.getLayoutParams();
    boolean nativeMode=cockpit!=null && cockpit.manual;
    boolean wide=originalWide();
    int rail=wide && w>=dp(500) && w>=h && h-insetTop-insetBottom>=dp(200)
        ?Math.min(dp(88),Math.max(dp(56),w/10)):0;
    if(original!=null)original.fit(rail,h-insetTop-insetBottom);
    int top=nativeMode?insetTop+dp(76):0;
    // In a narrow split the Flutter page is the only visible player.
    int bottom=nativeMode || wide || small?insetBottom:0;
    if(wide)left=Math.max(1,w-insetRight-rail);
    if(nativeMode){
      left=w-insetRight;
      nativeHeader.setPadding(dp(20),insetTop,dp(20)+insetRight,0);
      returnCar.setLayoutParams(fixed(182,56));size(returnCar,21);
      TextView nativeTitle=(TextView)nativeHeader.getChildAt(1);
      nativeTitle.setPadding(dp(22),0,0,0);size(nativeTitle,19);
      nativeHeader.getLayoutParams().height=top;nativeHeader.requestLayout();
    }
    nativeHeader.setVisibility(nativeMode?VISIBLE:GONE);
    if(lp.width!=left || lp.leftMargin!=rail || lp.topMargin!=top || lp.bottomMargin!=bottom || lp.gravity!=(Gravity.LEFT|Gravity.TOP)){
      lp.width=left;lp.leftMargin=rail;lp.topMargin=top;lp.bottomMargin=bottom;lp.gravity=Gravity.LEFT|Gravity.TOP;flutter.setLayoutParams(lp);
    }
    boolean shown=!small && !nativeMode && !wide;
    if(shown)loadBackground();
    if(shown!=(getVisibility()==VISIBLE)){
      setVisibility(shown?VISIBLE:GONE);
      removeCallbacks(tick);
      if(shown)post(tick);else cover.motion(false);
    }
    if(wide){cockpit.small=small;cockpit.show();return;}
    if(nativeMode){cockpit.resize(small);return;}
    int width = full ? w : w-left;
    if(cockpit!=null) cockpit.resize(small);
    if (small) return;
    if (getLayoutParams().width != width) setLayoutParams(new LayoutParams(width,-1,Gravity.RIGHT));
    paneWidth = width - insetRight; paneHeight = h-insetTop-insetBottom;
    compact = paneHeight < dp(465) || paneWidth < dp(515);
    int margin = Math.min(dp(60), Math.round(paneWidth*.053f));
    LinearLayout stack = (LinearLayout)header.getParent();
    stack.setPadding(margin, insetTop+dp(compact ? 0:12),margin+insetRight,insetBottom+dp(compact ? 0:18));
    int unit = Math.min(dp(full?124:94), (paneWidth-2*margin)/6);
    int hit=dp(compact?50:68);
    for(TextView tab:tabs){tab.getLayoutParams().width=unit;tab.getLayoutParams().height=hit;}
    header.getChildAt(4).setLayoutParams(new LinearLayout.LayoutParams(unit*2,hit));
    expand.getLayoutParams().width=unit;expand.getLayoutParams().height=hit;
    header.getLayoutParams().height=hit;
    int pad=dp(compact?10:26);
    footer.setPadding(pad,dp(compact?0:5),pad,dp(compact?2:12));
    controls.getLayoutParams().height = dp(compact?56:84);
    play.getLayoutParams().width = play.getLayoutParams().height = dp(compact?52:72);
    for (int i=0;i<header.getChildCount();i++) if (header.getChildAt(i) instanceof TextView)
      playerSize((TextView)header.getChildAt(i), unit<dp(58)?13:full && i<3?20:17);
    playerSize(hero,compact?27:Math.min(56,paneWidth/uiScale*.061f)); playerSize(hint,compact?14:18);
    source.setLayoutParams(wide(32));playerSize(source,14);hint.setLayoutParams(wide(52));
    for(int i=0;i<controls.getChildCount();i++)controls.getChildAt(i).invalidate();
    int inset=Math.round(play.getLayoutParams().width*(1-playerScale())/2);
    play.setBackground(new android.graphics.drawable.InsetDrawable(ripple(INK,60),inset));
    footer.getChildAt(0).setLayoutParams(wide(48));
    for(TextView stamp:new TextView[]{start,end}){stamp.setLayoutParams(fixed(compact?68:84,48));playerSize(stamp,compact?13:15);}
    credits.setLayoutParams(wide(compact?30:40));artist.setLayoutParams(wide(compact?30:38));
    current.setLineSpacing(dp(3),1f);
    for(TextView line:history)line.setPadding(0,dp(5),0,dp(5));
    source.setVisibility(compact ? GONE : VISIBLE);
    expand.setText(full ? (cockpit!=null && cockpit.active ? "返回" : "分屏") : cockpit!=null && cockpit.manual ? "车机" : "全屏");
    stack.requestLayout();
  }
  void toggle() {
    if(!full && cockpit!=null && cockpit.manual){cockpit.resumeCar();return;}
    full = !full;
    if (full) {
      android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)host.getSystemService(Context.INPUT_METHOD_SERVICE);
      imm.hideSoftInputFromWindow(getWindowToken(),0);
    }
    flutter.setImportantForAccessibility(full ? IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    fit(); render();
    if(full){glass.enter(body,16,290);glass.enter(footer,8,230);}
    else if(cockpit!=null)glass.enter(cockpit.main,10,210);
  }
  private ListView makeList(Rows adapter){
    ListView view=new ListView(host);view.setDivider(null);view.setSelector(new ColorDrawable(0x22ffffff));
    view.setVisibility(GONE);view.setAdapter(adapter);body.addView(view,fill());return view;
  }
  void change(int index) {
    if(index<0 || index>=tabs.length)return;
    removeCallbacks(requestRows);
    if(page!=index){
      body.animate().cancel();body.setAlpha(1);body.setTranslationY(0);
      page=index;
      if(page==1){lastLine=-2;manualScroll=0;}
      render(true);
    }
    if(index==2 && b.nativeQueue!=null){queueRetries=0;postOnAnimationDelayed(requestRows,48);}
  }
  private static void updateText(TextView view,String value){
    if(!value.contentEquals(view.getText()))view.setText(value);
  }
  private static void albumMargin(View view,int width){
    LayoutParams params=(LayoutParams)view.getLayoutParams();
    if(params.leftMargin!=width){params.leftMargin=width;view.requestLayout();}
  }
  // fit() invalidates geometry for every window or preference change. Ordinary
  // media callbacks only need to relayout if a panel changes shape or visibility.
  private int lastGeometry=-1,layoutLyric,layoutFont,layoutSide;
  void render(){render(false);}
  private void layoutPanels(boolean ready,Bitmap image){
    int geometry=page | (ready?4:0) | (image!=null?8:0) | (!b.lines.isEmpty()?16:0)
        | (!b.queue.isEmpty()?32:0) | (page==1 && !b.liveLine.isEmpty()?64:0) | (full?128:0);
    if(pairedLyrics)geometry|=256;
    if(lastGeometry==geometry && layoutLyric==lyricPercent && layoutFont==fontPercent && layoutSide==sidePercent)return;
    lastGeometry=geometry;layoutLyric=lyricPercent;layoutFont=fontPercent;layoutSide=sidePercent;
    boolean hasRows = page == 1 ? !b.lines.isEmpty() : page == 2 && !b.queue.isEmpty();
    boolean idle = page==0 && !ready;
    if(styledPage!=page){
      styledPage=page;
      for(int i=0;i<tabs.length;i++){
        tabs[i].setTextColor(i==page ? INK : SOFT);
        tabs[i].setSelected(i==page);
      }
      list=page==2?queueList:lyricList;
    }
    boolean immersive=full && ready && image!=null;
    int style=idle?0:immersive?3:image!=null?1:2;
    if(shadeStyle!=style){
      shadeStyle=style;
      GradientDrawable vertical=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        idle ? new int[]{0x99100813,0x060d0610,0x180d0610,0xe808050e} : immersive ?
        new int[]{0x9c090811,0x42090811,0x58090811,0xc008060e} : new int[]{0x4a0a090f,0x21090811,0x34090810,0x8408060e});
      shade.setBackground(immersive?new LayerDrawable(new Drawable[]{vertical,
          new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{0x1a0a0912,0x510a0912,0x670a0912})}):vertical);
      glass.refreshBackdrop();
    }
    showingLive=page==1 && ready && !hasRows && !b.liveLine.isEmpty();
    captions.setVisibility(showingLive?VISIBLE:GONE);
    intro.setVisibility(hasRows || showingLive || (ready && page==0) ? GONE : VISIBLE);
    intro.setGravity((idle ? Gravity.BOTTOM : Gravity.CENTER_VERTICAL) | Gravity.LEFT);
    intro.setPadding(0,0,0, idle ? dp(compact?12:44):0);
    updateText(hero,page==1 ? (ready?"等待歌词":"请先播放歌曲") : page==2 ? "队列为空" : "一路好音乐");
    hint.setVisibility(page==1 && ready ? GONE : VISIBLE);
    updateText(hint,idle && !full ? "登录飞牛音乐，打开你的车载曲库" : page==1 && ready ? "" :
        page==2 && ready ? "飞牛尚未共享播放队列" : full ? "点右上角返回曲库选歌" : "在左侧选一首歌，开始播放");
    boolean paired = full && (page!=1 || pairedLyrics) && (hasRows || showingLive) && ready && !compact && paneWidth >= dp(860);
    int albumColumn = paired ? Math.round(paneWidth*.355f*sidePercent/100f) : 0;
    albumMargin(list,albumColumn);
    albumMargin(captions,albumColumn);
    int align=lyricGravity();
    lyricSize(current,lyricPoints(true));current.setGravity(align|Gravity.CENTER_VERTICAL);
    if(current.getMaxLines()!=(compact?2:4))current.setMaxLines(compact?2:4);
    int gap=dp(compact?4:9);current.setPadding(0,gap,0,gap);
    captions.setPadding(dp(12),0,dp(12),0);
    for(TextView line:history){lyricSize(line,lyricPoints(false));line.setGravity(align|Gravity.CENTER_VERTICAL);}
    // Keep the first screen of available rows laid out in the compatibility
    // player. Invisible lists neither draw nor receive touches, and returning to
    // a tab doesn't recreate the first set of text layouts during the gesture.
    lyricList.setVisibility(b.lines.isEmpty()?GONE:page==1?VISIBLE:INVISIBLE);
    queueList.setVisibility(b.queue.isEmpty()?GONE:page==2?VISIBLE:INVISIBLE);
    player.setVisibility((page==0 || paired) && ready ? VISIBLE : GONE);
    player.setOrientation(paired ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
    player.setGravity(paired ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
    int playerWidth=paired ? albumColumn-dp(40) : -1;
    if(player.getLayoutParams().width!=playerWidth){player.getLayoutParams().width=playerWidth;player.requestLayout();}
    int edge = paired ? Math.max(dp(88), Math.min(albumColumn-dp(80), paneHeight-dp(424)))
        : Math.max(dp(64),Math.min((int)(paneWidth*.39f), (int)(paneHeight*(compact?.30f:.47f))));
    int coverWidth=b.art==null?edge:Math.min(Math.round(1.38f*edge),paired?albumColumn-dp(44):Math.round(.48f*paneWidth));
    ViewGroup.LayoutParams artParams=cover.getLayoutParams();
    if(artParams.height!=edge || artParams.width!=coverWidth){
      artParams.height=edge;artParams.width=coverWidth;cover.requestLayout();
    }
    View info = player.getChildAt(1);
    if(info.getLayoutParams().width!=(paired?-1:0))info.setLayoutParams(paired?new LinearLayout.LayoutParams(-1,-2):weight());
    info.setPadding(paired ? 0 : dp(compact?14:32),paired ? dp(12) : 0,0,0);
    title.setGravity(paired ? Gravity.CENTER:Gravity.LEFT|Gravity.CENTER_VERTICAL);
    artist.setGravity(title.getGravity());
    if(title.getMaxLines()!=(paired?1:2))title.setMaxLines(paired?1:2);
    playerSize(title,paired?24:compact?21:full?42:32); playerSize(artist,compact?14:paired?16:19);
    footer.setVisibility(ready ? VISIBLE : GONE);
  }
  private void render(boolean tabOnly) {
    refreshLoading();
    if(originalWide() || (cockpit!=null && cockpit.manual))return;
    boolean ready=!b.title.isEmpty();
    Bitmap image=b.art!=null&&!b.art.isRecycled()?b.art:null;
    layoutPanels(ready,image);
    if (!currentId.equals(b.id)) { currentId = b.id; lastLine = -2; tracking = false; manualScroll = 0; }
    if (currentArt != image || (image!=null && cover.jacket.getDrawable()==null)) {
      int generation=++artGeneration;
      currentArt=image;cover.art(image);
      glass.album=glass.stage=glass.artwork=null;
      glass.refresh();
      if(image!=null && full)glass.enter(cover.jacket,6,280);
      if(image!=null)b.io.execute(()->{
        if(generation!=artGeneration || image.isRecycled())return;
        Bitmap input=image;
        try{
          if(android.os.Build.VERSION.SDK_INT>=26 && image.getConfig()==Bitmap.Config.HARDWARE)
            input=image.copy(Bitmap.Config.ARGB_8888,false);
          if(input==null)return;
          Bitmap stage=AlbumSleeve.stage(input);
          if(generation!=artGeneration)return;
          Bitmap ambient=AlbumSleeve.ambient(input),artwork=AlbumSleeve.backdrop(input);
          b.main.post(()->{
            if(b.screen!=this || generation!=artGeneration || b.art!=image || image.isRecycled())return;
            glass.album=ambient;glass.stage=stage;glass.artwork=artwork;glass.refresh();
          });
        }catch(RuntimeException unavailable){
          // The neutral fallback is already visible if decoding fails or the cover is released.
        }finally{if(input!=null && input!=image)input.recycle();}
      });
    }
    syncMotion();
    if(!b.title.contentEquals(title.getText()))title.setText(b.title);
    updateCaption();
    if(tabOnly){clock();return;}
    if (ready) {
      if(durationSecond!=b.length/1000){durationSecond=b.length/1000;updateText(end,fmt(b.length));}
      boolean canSeek=b.can(ACTION_SEEK_TO) && b.length>0;
      if(seek.isEnabled()!=canSeek)seek.setEnabled(canSeek);
      String action=b.loading()?"正在加载":b.pauseAvailable()?"暂停":"继续播放";
      if(!TextUtils.equals(action,play.getContentDescription()))play.setContentDescription(action);
    }
    mode.confirm(ready?b.modeIndex():-1);
    boolean resized=rowCompact!=compact || rowFull!=full;
    boolean updateLyrics=lastRows!=b.lines || lastTranslations!=b.translations || resized || rowLyric!=lyricPercent || rowTranslate!=showTranslation || rowPaired!=pairedLyrics;
    rowPaired=pairedLyrics;
    lastTranslations=b.translations;
    boolean newQueue=lastSongs!=b.queue;
    long active=b.activeId();
    if(newQueue || resized || rowFont!=fontPercent || rowActive!=active || !rowTrack.equals(b.id)){
      rowActive=active;rowTrack=b.id;lastSongs=b.queue;songs.notifyDataSetChanged();
      if(newQueue)queueList.setSelection(0);
    }
    if(updateLyrics){lastRows=b.lines;lastLine=-2;manualScroll=0;}
    rowCompact=compact;rowFull=full;rowLyric=lyricPercent;rowFont=fontPercent;rowTranslate=showTranslation;
    if(updateLyrics && (page!=1 || b.lines.isEmpty()))lyrics.notifyDataSetChanged();
    clock();
    if(cockpit!=null && !full)cockpit.playState();
  }
  void updateCaption(){
    if(originalWide() || (cockpit!=null && cockpit.manual))return;
    boolean live=page==1 && !b.title.isEmpty() && b.lines.isEmpty() && !b.liveLine.isEmpty();
    if(showingLive!=live){render();return;}
    String credit=b.artist+(b.album.isEmpty()?"":"  ·  "+b.album);
    String subtitle=page==0 && !b.liveLine.isEmpty()?b.liveLine:credit;
    boolean hasLyric=page==0 && !b.liveLine.isEmpty();
    credits.setVisibility(hasLyric && !credit.isEmpty() && paneHeight>=dp(400)?VISIBLE:GONE);
    if(!credit.contentEquals(credits.getText()))credits.setText(credit);
    playerSize(credits,compact?15:full?22:18);
    int color=hasLyric?0xffffd1bf:SOFT;
    if(artist.getCurrentTextColor()!=color)artist.setTextColor(color);
    if(!subtitle.contentEquals(artist.getText())){artist.setText(subtitle);if(full && page==0)glass.enter(artist,5,190);}
    if(showingLive){
      List<String> recent=b.recentCaptions();
      for(int i=0;i<history.length;i++){
        int index=recent.size()-1-history.length+i;
        String text=index<0?"":recent.get(index);
        TextView line=history[i];
        if(!text.contentEquals(line.getText()))line.setText(text);
        line.setVisibility(text.isEmpty()?GONE:VISIBLE);
      }
    }
    if(!b.liveLine.contentEquals(current.getText())){current.setText(b.liveLine);if(showingLive && full)glass.enter(current,9,240);}
    if(cockpit!=null)cockpit.subtitle();
  }
  void updateSeek(long p){
    if(tracking || b.title.isEmpty() || getVisibility()!=VISIBLE || getWindowVisibility()!=VISIBLE || getAlpha()==0f)return;
    if(displayedSecond!=p/1000){displayedSecond=p/1000;updateText(start,fmt(p));}
    int progress=b.length<=0?0:(int)(p*10000/b.length);
    if(seek.getProgress()!=progress)seek.setProgress(progress);
  }
  void clock() {
    if (b.title.isEmpty() || originalWide() || (cockpit!=null && cockpit.manual)) return;
    long p = b.position();
    if(cockpit!=null && cockpit.getVisibility()==VISIBLE)cockpit.progress(p);
    // Keep lyric adapter notifications below even when the footer is hidden.
    updateSeek(p);
    if (page != 1 || b.lines.isEmpty()) return;
    int lo=0, hi=b.lines.size();
    while (lo<hi) { int mid=(lo+hi)>>>1; if (b.lines.get(mid).timeMs<=p+150) lo=mid+1; else hi=mid; }
    boolean resume = manualScroll>0 && android.os.SystemClock.elapsedRealtime()>=manualScroll;
    if (lo-1!=lastLine || resume) {
      int old=lastLine;
      boolean advance=old>=0 && lo-1==old+1 && !resume;
      lastLine=lo-1;
      // New rows, resizing and tab changes set -2. A clock tick only changes two highlights.
      if(old==-2 || lyricList.getCount()!=b.lines.size())lyrics.notifyDataSetChanged();
      else if(old!=lastLine){
        refreshLyricRow(old);refreshLyricRow(lastLine);
      }
      if(resume)manualScroll=0;
      centerLyric(advance);
    }
  }
  private void refreshLyricRow(int index){
    if(index<0 || index>=b.lines.size())return;
    View row=lyricList.getChildAt(index-lyricList.getFirstVisiblePosition());
    if(row instanceof TextView)bindLyric((TextView)row,index);
  }
  int lyricGravity(){return full && !pairedLyrics?Gravity.CENTER_HORIZONTAL:Gravity.START;}
  int lyricPoints(boolean active){
    if(compact)return active?23:17;
    return full?(active?34:23):(active?28:20);
  }
  void centerLyric(boolean advance){
    int height=lyricList.getHeight(),width=lyricList.getWidth();
    if(manualScroll!=0 || height<=0 || width<=0 || lastLine>=b.lines.size())return;
    if(lastLine<0){lyricList.setSelection(0);return;}
    // Use the very same wrapping, translation spans and edge insets as the adapter.
    lyricProbe=(TextView)lyrics.getView(lastLine,lyricProbe,lyricList);
    measureLyric(lyricProbe,width);
    int offset=Math.max(0,(height-lyricProbe.getMeasuredHeight()
        -lyricProbe.getPaddingTop()+lyricProbe.getPaddingBottom())/2);
    if(advance && glass.motion())lyricList.smoothScrollToPositionFromTop(lastLine,offset,180);
    else lyricList.setSelectionFromTop(lastLine,offset);
  }
  void measureLyric(TextView v,int width){
    v.measure(MeasureSpec.makeMeasureSpec(width,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
  }
  void bindLyric(TextView v,int i){
    LrcParser.Line line=b.lines.get(i);
    boolean active=i==lastLine;
    String translated=showTranslation?b.translationAt(line.timeMs):"";
    v.setSingleLine(false);v.setMaxLines(Integer.MAX_VALUE);v.setEllipsize(null);
    v.setGravity(lyricGravity()|Gravity.CENTER_VERTICAL);
    v.setTypeface(active?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
    v.setTextColor(active?INK:SOFT);lyricSize(v,lyricPoints(active));
    v.setLineSpacing(dp(2),1f);
    if(translated.isEmpty() || translated.equals(line.text))v.setText(line.text);
    else{
      SpannableString pair=new SpannableString(line.text+"\n"+translated);
      int start=line.text.length()+1;
      pair.setSpan(new android.text.style.RelativeSizeSpan(active?.68f:.85f),start,pair.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      pair.setSpan(new android.text.style.ForegroundColorSpan(active?0xffffd1bf:0xffc9bec2),start,pair.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      v.setText(pair);
    }
    int pad=dp(compact?4:7),side=dp(12);
    // Edge space belongs to the row so adapter positions still match seek timestamps.
    boolean first=i==0,last=i==b.lines.size()-1;
    v.setMinHeight(first || last?0:dp(compact?44:50));v.setPadding(side,pad,side,pad);
    if((first || last) && lyricList.getWidth()>0){
      measureLyric(v,lyricList.getWidth());
      int extra=Math.max(0,(lyricList.getHeight()-v.getMeasuredHeight())/2);
      v.setPadding(side,pad+(first?extra:0),side,pad+(last?extra:0));
    }
  }
  void playbackMode() {
    if (b.controls == null) return;
    if(b.nativeQueue!=null){
      b.nativeQueue.start(NativeQueue.CYCLE_UI,null,(ok,msg)->b.toast(msg));
      return;
    }
    boolean repeat=b.can(ACTION_SET_REPEAT_MODE),shuffle=b.can(ACTION_SET_SHUFFLE_MODE);
    if(!repeat && !shuffle){b.toast("请在飞牛播放页切换播放模式");return;}
    int next=(b.modeIndex()+1)%NativeQueue.MODES.length;
    if(!repeat && next<2)next=2;
    if(!shuffle && next==2)next=3;
    if(shuffle)b.controls.setShuffleMode(next==2?1:0);
    if(repeat)b.controls.setRepeatMode(next==1?1:next==0?2:0);
  }
  void diagnostics() {
    DriveMenu options=new DriveMenu(this,"车机连接状态");
    String version=NativeSettings.versions(host).split("\n")[0]+"    "+(b.standardMode()?"标准安卓播放":"车机联动");
    TextView report=options.note(version+"\n"+b.playbackReport());
    options.note(EventLog.recent());options.show();
    b.inspectSource(owner->{
      if(menu==options && options.isShowing())report.setText(version+"    本次查询 "+owner+"\n"+b.playbackReport());
    });
  }
  final class Rows extends BaseAdapter {
    final boolean timed;
    Rows(boolean timed){this.timed=timed;}
    public int getCount(){return timed?b.lines.size():b.queue.size();}
    public Object getItem(int i){return timed?b.lines.get(i):b.queue.get(i);}
    public long getItemId(int i){return i;}
    public View getView(int i, View convert, ViewGroup parent){
      TextView v = convert instanceof TextView ? (TextView)convert : label("",20,INK);
      if(timed){
        // The measurement probe is reused outside ListView, before ListView can supply layout params.
        if(v.getLayoutParams()==null)v.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1,-2));
        bindLyric(v,i);return v;
      }
      QueueItem item=b.queue.get(i); MediaDescriptionCompat d=item.getDescription();
      boolean active=(item.getQueueId()>=0 && item.getQueueId()==rowActive) || (!b.id.isEmpty() && b.id.equals(d.getMediaId()));
      v.setText((i<9?"0":"")+(i+1)+"     "+Objects.toString(d.getTitle(),"未命名")+"    "+Objects.toString(d.getSubtitle(),""));playerSize(v,compact?16:20);
      v.setPadding(dp(14),dp(8),dp(14),dp(8)); v.setMinHeight(dp(compact?50:64));
      v.setTypeface(active?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);v.setTextColor(active?0xffffc1ac:SOFT);
      v.setBackground(active?round(0x29ffad96,16):null);return v;
    }
  }
  long nextPowerCheck;
  boolean conserve;
  void syncMotion(){
    if(cover==null)return;
    boolean visible=motionEnabled && b.playing() && currentArt!=null && (cockpit==null || !cockpit.isShown()) && cover.isShown();
    if(getWindowVisibility()==VISIBLE && android.os.SystemClock.uptimeMillis()>=nextPowerCheck){
      nextPowerCheck=android.os.SystemClock.uptimeMillis()+5000;
      try{
        android.os.PowerManager power=(android.os.PowerManager)host.getSystemService(Context.POWER_SERVICE);
        conserve=power.isPowerSaveMode() || (android.os.Build.VERSION.SDK_INT>=29 && power.getCurrentThermalStatus()>=android.os.PowerManager.THERMAL_STATUS_MODERATE);
      }catch(RuntimeException ignored){conserve=false;}
    }
    cover.motion(visible && glass.motion());
    if(cockpit!=null && cockpit.playingMark.isShown())cockpit.playingMark.invalidate();
  }
  protected void onWindowVisibilityChanged(int v){ super.onWindowVisibilityChanged(v);syncMotion(); if (tick!=null) {removeCallbacks(tick); if(v==VISIBLE) post(tick);} }
  protected void onDetachedFromWindow(){removeCallbacks(requestRows);removeCallbacks(tick);super.onDetachedFromWindow();}
  int dp(float n){return Math.round(n*uiScale);}
  void size(TextView v,float n){v.setTextSize(TypedValue.COMPLEX_UNIT_PX,n*uiScale*fontPercent/100f);}
  float playerScale(){return full?.83f:1f;}
  void playerSize(TextView v,float n){size(v,n*playerScale());}
  void lyricSize(TextView v,float n){v.setTextSize(TypedValue.COMPLEX_UNIT_PX,n*playerScale()*uiScale*lyricPercent/100f);}
  private long displayedSecond=-1,durationSecond=Long.MIN_VALUE;
  String fmt(long t){long sec=t/1000%60;return t/60000+(sec<10?":0":":")+sec;}
  LayoutParams fill(){return new LayoutParams(-1,-1);}
  LinearLayout.LayoutParams weight(){return new LinearLayout.LayoutParams(0,-1,1);}
  LinearLayout.LayoutParams wide(int h){return new LinearLayout.LayoutParams(-1,dp(h));}
  LinearLayout.LayoutParams fixed(int w,int h){return new LinearLayout.LayoutParams(dp(w),dp(h));}
  LinearLayout row(){LinearLayout l=new LinearLayout(host);l.setGravity(Gravity.CENTER_VERTICAL);l.setBaselineAligned(false);return l;}
  LinearLayout col(){LinearLayout l=row();l.setOrientation(LinearLayout.VERTICAL);return l;}
  TextView label(String text,float n,int color){TextView v=new TextView(host);v.setText(text);size(v,n);v.setSingleLine(true);v.setEllipsize(TextUtils.TruncateAt.END);v.setTextColor(color);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
  GradientDrawable round(int color,int radius){GradientDrawable d=new GradientDrawable();d.setCornerRadius(dp(radius));d.setColor(color);return d;}
  Drawable ripple(int color,int radius){return new RippleDrawable(ColorStateList.valueOf(0x35ffffff),round(color,radius),round(INK,radius));}
  TextView button(String text,OnClickListener click){TextView v=label(text,17,INK);v.setGravity(Gravity.CENTER);v.setBackground(ripple(0,28));v.setOnClickListener(click);v.setFocusable(true);glass.press(v);return v;}
  final class ModeButton extends View {
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path icon=new Path();
    private int index=-2;
    ModeButton(){
      super(Deck.this.host);
      setOnClickListener(v->playbackMode());setFocusable(true);setBackground(ripple(0,28));glass.press(this);
      pen.setStyle(Paint.Style.STROKE);pen.setStrokeWidth(2.3f);
      pen.setStrokeCap(Paint.Cap.ROUND);pen.setStrokeJoin(Paint.Join.ROUND);
      confirm(-1);
    }
    public CharSequence getAccessibilityClassName(){return "android.widget.Button";}
    private void arrow(float x,float y,float dx){
      icon.moveTo(x-dx,y-3.5f);icon.lineTo(x,y);icon.lineTo(x-dx,y+3.5f);
    }
    void confirm(int actual){
      if(index==actual)return;
      index=actual;icon.rewind();pen.setColor(index<0?SOFT:INK);
      setContentDescription(index<0?"切换播放模式":NativeQueue.MODES[index]);
      if(index==0 || index==1){
        icon.moveTo(-12,2);icon.lineTo(-12,-3);icon.quadTo(-12,-8,-7,-8);icon.lineTo(8,-8);arrow(8,-8,4);
        icon.moveTo(12,-2);icon.lineTo(12,3);icon.quadTo(12,8,7,8);icon.lineTo(-8,8);arrow(-8,8,-4);
        if(index==1){icon.moveTo(-2,-2);icon.lineTo(1,-4);icon.lineTo(1,4);}
      }else if(index==2){
        icon.moveTo(-12,8);icon.cubicTo(0,8,-2,-8,8,-8);icon.lineTo(12,-8);arrow(12,-8,4);
        icon.moveTo(-12,-8);icon.quadTo(-7,-8,-4,-4);
        icon.moveTo(2,4);icon.quadTo(5,8,8,8);icon.lineTo(12,8);arrow(12,8,4);
      }else{
        for(int y=-8;y<=8;y+=8){icon.moveTo(-12,y);icon.lineTo(y==0?0:5,y);}
        if(index==3){icon.moveTo(5,0);icon.lineTo(13,0);arrow(13,0,4);}
        else {icon.moveTo(8,0);icon.lineTo(8.3f,0);icon.moveTo(13,0);icon.lineTo(13.3f,0);}
      }
      invalidate();
    }
    protected void onDraw(Canvas c){
      float s=Math.min(getWidth(),getHeight())/66f*playerScale();
      c.save();c.translate(getWidth()/2f,getHeight()/2f);c.scale(s,s);c.drawPath(icon,pen);c.restore();
    }
  }
  final class Transport extends View {
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Path triangle = new Path();
    final int direction;
    Transport(int direction, String label, OnClickListener click) {
      super(Deck.this.host); this.direction=direction; setContentDescription(label); setOnClickListener(click);
      if(direction==0)setOnLongClickListener(v->b.cancelWait());
      setBackground(ripple(direction==0 ? INK : 0,60));setFocusable(true);paint.setColor(direction==0?NIGHT:INK);glass.press(this);
      triangle.moveTo(-8,-12); triangle.lineTo(11,0); triangle.lineTo(-8,12); triangle.close();
    }
    public CharSequence getAccessibilityClassName() { return "android.widget.Button"; }
    public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info){
      super.onInitializeAccessibilityNodeInfo(info);
      if(direction==0 && b.loading())info.setContentDescription(b.playHint());
    }
    protected void onDraw(Canvas c) {
      c.save(); c.translate(getWidth()/2f,getHeight()/2f);
      float s = Math.min(getWidth(),getHeight()) / (direction==0 ? 58f : 78f);
      if(getParent()==controls)s*=playerScale();
      c.scale(direction<0 ? -s:s,s);
      if (direction==0 && b.loading()) {
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(3.4f);paint.setStrokeCap(Paint.Cap.ROUND);
        int alpha=paint.getAlpha();paint.setAlpha(alpha/5);
        c.drawCircle(0,0,12,paint);paint.setAlpha(alpha);
        float angle=(android.os.SystemClock.uptimeMillis()%960L)*.375f;
        c.drawArc(-12,-12,12,12,angle,105,false,paint);
        paint.setStyle(Paint.Style.FILL);
        if(isShown() && getWindowVisibility()==VISIBLE)postInvalidateDelayed(32);
      } else if (direction==0 && b.pauseAvailable()) {
        c.drawRoundRect(-9,-11,-3,11,1.8f,1.8f,paint);
        c.drawRoundRect(3,-11,9,11,1.8f,1.8f,paint);
      } else {
        if (direction!=0) { c.drawRoundRect(7,-11,11,11,1.5f,1.5f,paint); c.translate(-3,0); }
        c.drawPath(triangle,paint);
      }
      c.restore();
    }
  }
}
