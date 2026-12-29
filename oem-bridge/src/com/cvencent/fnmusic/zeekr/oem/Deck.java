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
  final ImageView sky, backdrop;
  final AlbumSleeve cover;
  final View shade;
  final FrameLayout body;
  final LinearLayout header, controls, player, intro, footer;
  final TextView title, artist, start, end, mode, expand, hero, hint, source;
  final Transport play;
  final TextView[] tabs = new TextView[3];
  final LinearLayout captions;
  final TextView previous, current;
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
  boolean rowTranslate;
  private final Runnable requestRows=this::loadVisibleQueue;
  private int queueRetries;
  private void loadVisibleQueue(){
    if(b.screen!=this || page!=2 || !isShown() || b.nativeQueue==null)return;
    if(b.nativeQueue.requestVisible() && queueRetries++<4)postDelayed(requestRows,350);
  }
  final View flutter;
  final FrameLayout root;
  Cockpit cockpit;
  final LinearLayout nativeHeader;
  final TextView returnCar;
  boolean full, tracking, compact;
  int page, lastLine = -2, insetTop, insetBottom, insetRight, paneWidth, paneHeight;
  // The car launcher can draw its climate strip without reporting a navigation inset.
  static final int DEFAULT_DOCK = 12;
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
  final Runnable tick = new Runnable() {
    public void run() {
      if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE) return;
      clock();if(android.os.SystemClock.uptimeMillis()>=nextPowerCheck)syncMotion();postDelayed(this, b.playing() ? 300 : 950);
    }
  };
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
    setBackgroundColor(NIGHT); setClickable(true);
    sky = new ImageView(a); sky.setScaleType(ImageView.ScaleType.CENTER_CROP); addView(sky, fill());
    b.io.execute(() -> {
      try (InputStream f = b.ctx.getAssets().open("zeekr-road.png")) {
        BitmapFactory.Options o = new BitmapFactory.Options(); o.inSampleSize = 2;
        Bitmap bitmap = BitmapFactory.decodeStream(f, null, o);
        if(bitmap==null)return;
        Bitmap haze=AlbumSleeve.ambient(bitmap), fallback=AlbumSleeve.stage(null);
        post(() -> {
          if(b.screen!=this)return;
          sky.setImageBitmap(bitmap);glass.road=haze;glass.fallback=fallback;glass.refresh();
          if(cockpit!=null){
            if(cockpit.panorama!=null)cockpit.panorama.setImageBitmap(bitmap);
            if(b.art==null)cockpit.thumb.setImageBitmap(bitmap);
          }
        });
      } catch (IOException ignored) {}
    });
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
    lyricList.setOnTouchListener((v,e)->{manualScroll=android.os.SystemClock.elapsedRealtime()+4800;return false;});
    lyricList.setOnItemClickListener((v,child,i,key)->{
      if(page!=1 || b.controls==null || i<0 || i>=b.lines.size())return;
      if(b.can(ACTION_SEEK_TO))b.controls.seekTo(b.lines.get(i).timeMs);
      else b.toast("当前曲目不支持跳转");
      manualScroll=0;
    });
    queueList.setOnItemClickListener((v,child,i,key)->{
      if(page==2 && b.controls!=null && i>=0 && i<b.queue.size())b.select(b.queue.get(i));
    });
    captions=col();captions.setGravity(Gravity.CENTER_VERTICAL);body.addView(captions,fill());
    previous=label("",20,SOFT);captions.addView(previous,wide(54));
    current=label("",32,INK);current.setTypeface(Typeface.DEFAULT_BOLD);current.setSingleLine(false);current.setMaxLines(3);
    captions.addView(current,new LinearLayout.LayoutParams(-1,-2));
    current.setLineSpacing(dp(5),1f);
    previous.setTextColor(0xbbeee7e1);
    footer = col();footer.setBackground(glass.panel(30));stack.addView(footer, new LinearLayout.LayoutParams(-1,-2));
    expand.setBackground(glass.surface(24,false));
    LinearLayout time = row(); footer.addView(time, wide(48));
    start = label("0:00", 15, SOFT); end = label("0:00",15,SOFT); end.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
    time.addView(start,fixed(58,48)); seek = new SeekBar(new android.view.ContextThemeWrapper(a,android.R.style.Theme_Material_NoActionBar)); seek.setMax(10000);
    seek.setThumbTintList(ColorStateList.valueOf(INK)); seek.setProgressTintList(ColorStateList.valueOf(RED));
    seek.setProgressBackgroundTintList(ColorStateList.valueOf(0x50ffffff)); time.addView(seek,weight()); time.addView(end,fixed(58,48));
    seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
      public void onStartTrackingTouch(SeekBar s) { tracking = true; }
      public void onProgressChanged(SeekBar s, int value, boolean user) { if (user) start.setText(fmt(b.length*value/10000)); }
      public void onStopTrackingTouch(SeekBar s) {
        tracking = false;
        if (b.controls != null && b.can(ACTION_SEEK_TO)) b.controls.seekTo(b.length*s.getProgress()/10000);
      }
    });
    controls = row(); controls.setGravity(Gravity.CENTER); footer.addView(controls, wide(84));
    mode = button("顺序", v -> playbackMode()); controls.addView(mode,weight());
    controls.addView(new Transport(-1,"上一首",v -> b.skip(false)), weight());
    play = new Transport(0,"播放", v -> b.playPressed());
    controls.addView(play, fixed(72,72));
    controls.addView(new Transport(1,"下一首",v -> b.skip(true)),weight());
    controls.addView(button("语音",v -> Picker.voice(host)),weight());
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
    int[] values = {0, 8, 10, DEFAULT_DOCK, 14, 16, 18};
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
  void fit() {
    int w = root.getWidth(), h = root.getHeight(); if (w<=0 || h<=0) return;
    View decor = root.getRootView();
    int[] location = new int[2]; root.getLocationInWindow(location);
    int excluded = Math.max(0, decor.getHeight()-location[1]-h);
    int navigation = Math.max(reportedBottom, navigationBottom(root.getRootWindowInsets()));
    insetBottom = safeBottom(h+excluded, dockPercent, navigation, excluded);
    boolean small = w < dp(650) || h < dp(272) || h > w;
    int left = small ? w : Math.min(Math.round(w*.48f), Math.max(dp(340),Math.min(dp(540),Math.round(h*.66f))));
    if (small) {
      full = false;
      flutter.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }
    LayoutParams lp = (LayoutParams)flutter.getLayoutParams();
    boolean nativeMode=cockpit!=null && cockpit.manual;
    int top=nativeMode?insetTop+dp(76):0;
    int bottom=nativeMode?insetBottom:0;
    if(nativeMode){
      left=w-insetRight;
      nativeHeader.setPadding(dp(20),insetTop,dp(20)+insetRight,0);
      nativeHeader.getLayoutParams().height=top;nativeHeader.requestLayout();
    }
    nativeHeader.setVisibility(nativeMode?VISIBLE:GONE);
    if (lp.width != left || lp.topMargin!=top || lp.bottomMargin!=bottom || lp.gravity != (Gravity.LEFT|Gravity.TOP)) {
      lp.width=left;lp.topMargin=top;lp.bottomMargin=bottom;lp.gravity=Gravity.LEFT|Gravity.TOP;flutter.setLayoutParams(lp);
    }
    setVisibility(small || nativeMode ? GONE : VISIBLE);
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
    int unit = Math.min(dp(full?102:84), (paneWidth-2*margin)/6);
    for(TextView tab:tabs){tab.getLayoutParams().width=unit;tab.getLayoutParams().height=dp(compact?48:54);}
    header.getChildAt(4).getLayoutParams().width = unit*2;
    expand.getLayoutParams().width = unit;
    header.getLayoutParams().height = dp(compact?48:68);
    int pad=dp(compact?10:26);
    footer.setPadding(pad,dp(compact?0:5),pad,dp(compact?2:12));
    controls.getLayoutParams().height = dp(compact?56:84);
    play.getLayoutParams().width = play.getLayoutParams().height = dp(compact?52:72);
    for (int i=0;i<header.getChildCount();i++) if (header.getChildAt(i) instanceof TextView)
      size((TextView)header.getChildAt(i), unit<dp(58)?13:full && i<3?20:17);
    size(hero,compact?27:Math.min(56,paneWidth/scale*.061f)); size(hint,compact?14:18);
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
      render();
    }
    if(index==2 && b.nativeQueue!=null){queueRetries=0;postOnAnimationDelayed(requestRows,48);}
  }
  void render() {
    boolean ready = !b.title.isEmpty();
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
    int style=idle?0:b.art!=null?1:2;
    if(shadeStyle!=style){
      shadeStyle=style;
      shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        idle ? new int[]{0x99100813,0x060d0610,0x180d0610,0xe808050e} : new int[]{0x4a0a090f,0x21090811,0x34090810,0x8408060e}));
      if(currentArt==null)glass.refresh();
    }
    showingLive=page==1 && ready && !hasRows && !b.liveLine.isEmpty();
    captions.setVisibility(showingLive?VISIBLE:GONE);
    intro.setVisibility(hasRows || showingLive || (ready && page==0) ? GONE : VISIBLE);
    intro.setGravity((idle ? Gravity.BOTTOM : Gravity.CENTER_VERTICAL) | Gravity.LEFT);
    intro.setPadding(0,0,0, idle ? dp(compact?12:44):0);
    hero.setText(page==1 ? (ready?"还未收到歌词":"请先播放歌曲") : page==2 ? "队列为空" : "一路好音乐");
    hint.setVisibility(page==1 && ready ? GONE : VISIBLE);
    hint.setText(page==1 && ready ? "" : page==2 && ready ? "飞牛尚未共享播放队列" : full ? "点右上角返回曲库选歌" : "在左侧选一首歌，开始播放");
    if (idle && !full) hint.setText("登录飞牛音乐，打开你的车载曲库");
    boolean paired = full && (page!=1 || pairedLyrics) && (hasRows || showingLive) && ready && !compact && paneWidth >= dp(860);
    int albumColumn = paired ? Math.round(paneWidth*.355f*sidePercent/100f) : 0;
    LayoutParams rowParams = (LayoutParams)list.getLayoutParams();
    rowParams.leftMargin = albumColumn;
    ((LayoutParams)captions.getLayoutParams()).leftMargin=albumColumn;
    lyricSize(current,compact?20:full?34:26);lyricSize(previous,compact?15:full?22:18);
    current.setMaxLines(compact?2:3);
    previous.setVisibility(compact?GONE:VISIBLE);
    lyricList.setVisibility(page==1 && hasRows?VISIBLE:GONE);
    queueList.setVisibility(page==2 && hasRows?VISIBLE:GONE);
    player.setVisibility((page==0 || paired) && ready ? VISIBLE : GONE);
    player.setOrientation(paired ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
    player.setGravity(paired ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
    player.getLayoutParams().width = paired ? albumColumn-dp(40) : -1;
    int edge = paired ? Math.max(dp(88), Math.min(albumColumn-dp(80), paneHeight-dp(424)))
        : Math.max(dp(64),Math.min((int)(paneWidth*.39f), (int)(paneHeight*(compact?.30f:.47f))));
    cover.getLayoutParams().height=edge;
    cover.getLayoutParams().width=b.art==null?edge:Math.min(Math.round(1.38f*edge),paired?albumColumn-dp(44):Math.round(.48f*paneWidth));
    View info = player.getChildAt(1);
    if(info.getLayoutParams().width!=(paired?-1:0))info.setLayoutParams(paired?new LinearLayout.LayoutParams(-1,-2):weight());
    info.setPadding(paired ? 0 : dp(compact?14:32),paired ? dp(12) : 0,0,0);
    title.setGravity(paired ? Gravity.CENTER:Gravity.LEFT|Gravity.CENTER_VERTICAL);
    artist.setGravity(title.getGravity());
    title.setMaxLines(paired?1:2);
    size(title,paired?24:compact?21:full?42:32); size(artist,compact?14:paired?16:19);
    footer.setVisibility(ready ? VISIBLE : GONE);
    if (!currentId.equals(b.id)) { currentId = b.id; lastLine = -2; tracking = false; manualScroll = 0; }
    if (currentArt != b.art || cover.jacket.getDrawable()==null) {
      Bitmap image=b.art!=null&&!b.art.isRecycled()?b.art:null;
      currentArt=image;cover.art(image);
      if(image==null){glass.album=glass.stage=null;glass.refresh();}
      else if(full)glass.enter(cover.jacket,6,280);
      if(image!=null)b.io.execute(()->{
        try{
          Bitmap stage=AlbumSleeve.stage(image);
          Bitmap ambient=AlbumSleeve.ambient(android.os.Build.VERSION.SDK_INT>=26 && image.getConfig()==Bitmap.Config.HARDWARE?stage:image);
          b.main.post(()->{if(b.screen==this && currentArt==image){glass.album=ambient;glass.stage=stage;glass.refresh();}});
        }catch(RuntimeException unavailable){
          b.main.post(()->{if(b.screen==this && currentArt==image){glass.album=glass.stage=null;glass.refresh();}});
        }
      });
    }
    syncMotion();
    if(!b.title.contentEquals(title.getText()))title.setText(b.title);
    updateCaption();
    if (ready) {
      end.setText(fmt(b.length)); seek.setEnabled(b.can(ACTION_SEEK_TO) && b.length>0);
      play.setContentDescription(b.pauseAvailable()?"暂停":"继续播放");
      play.invalidate();
      int index=b.modeIndex();
      mode.setText(index==2?"随机":index==1?"单曲":index==0?"循环":index==3?"顺序":"模式");
    }
    boolean resized=rowCompact!=compact || rowFull!=full;
    boolean updateLyrics=lastRows!=b.lines || resized || rowLyric!=lyricPercent || rowTranslate!=showTranslation;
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
    boolean live=page==1 && !b.title.isEmpty() && b.lines.isEmpty() && !b.liveLine.isEmpty();
    if(showingLive!=live){render();return;}
    String credit=b.artist+(b.album.isEmpty()?"":"  ·  "+b.album);
    String subtitle=page==0 && !b.liveLine.isEmpty()?b.liveLine:credit;
    boolean hasLyric=page==0 && !b.liveLine.isEmpty();
    credits.setVisibility(hasLyric && !credit.isEmpty() && paneHeight>=dp(400)?VISIBLE:GONE);
    if(!credit.contentEquals(credits.getText()))credits.setText(credit);
    size(credits,compact?15:full?22:18);
    artist.setTextColor(hasLyric?0xffffd1bf:SOFT);
    if(!subtitle.contentEquals(artist.getText())){artist.setText(subtitle);if(full && page==0)glass.enter(artist,5,190);}
    if(!b.previousLine.contentEquals(previous.getText()))previous.setText(b.previousLine);
    if(!b.liveLine.contentEquals(current.getText())){current.setText(b.liveLine);if(showingLive && full)glass.enter(current,9,240);}
    if(cockpit!=null)cockpit.subtitle();
  }
  void clock() {
    if (b.title.isEmpty()) return;
    long p = b.position();
    if(cockpit!=null)cockpit.progress(p);
    if (!tracking) { start.setText(fmt(p)); seek.setProgress(b.length<=0 ? 0 : (int)(p*10000/b.length)); }
    if (page != 1 || b.lines.isEmpty()) return;
    int lo=0, hi=b.lines.size();
    while (lo<hi) { int mid=(lo+hi)>>>1; if (b.lines.get(mid).timeMs<=p+150) lo=mid+1; else hi=mid; }
    boolean resume = manualScroll>0 && android.os.SystemClock.elapsedRealtime()>=manualScroll;
    if (lo-1!=lastLine || resume) {
      boolean first=lastLine==-2;
      lastLine=lo-1;lyrics.notifyDataSetChanged();
      if(resume)manualScroll=0;
      if(manualScroll==0){
        int offset=Math.max(0,(lyricList.getHeight()>0?lyricList.getHeight():body.getHeight())/2-dp(30));
        if(lastLine<0)lyricList.setSelection(0);
        else if(!first && glass.motion())lyricList.smoothScrollToPositionFromTop(lastLine,offset,180);
        else lyricList.setSelectionFromTop(lastLine,offset);
      }
    }
  }
  void playbackMode() {
    if (b.controls == null) return;
    if(b.nativeQueue!=null){
      NativeQueue queue=b.nativeQueue;
      new DriveMenu(this,"播放模式").choose(NativeQueue.MODES,b.modeIndex(),index->{
        root.postOnAnimation(new Runnable(){
          int frames;
          public void run(){
            if(b.screen!=Deck.this || b.nativeQueue!=queue || menu!=null)return;
            if(!host.hasWindowFocus() && frames++<12){root.postOnAnimation(this);return;}
            queue.start(index,null,(ok,msg)->b.toast(msg));
          }
        });
      });return;
    }
    if (!b.can(ACTION_SET_REPEAT_MODE) && !b.can(ACTION_SET_SHUFFLE_MODE)) { b.toast("请在飞牛播放页切换播放模式"); return; }
    ArrayList<String> names = new ArrayList<>(); names.add("顺序播放");
    if (b.can(ACTION_SET_REPEAT_MODE)) { names.add("单曲循环"); names.add("列表循环"); }
    if (b.can(ACTION_SET_SHUFFLE_MODE)) names.add("随机播放");
    int selected=names.indexOf(NativeQueue.MODES[b.modeIndex()]);
    new DriveMenu(this,"播放模式").choose(names.toArray(new String[0]),selected,i->{
      if(b.controls==null)return;
      String key=names.get(i);
      if(b.can(ACTION_SET_SHUFFLE_MODE))b.controls.setShuffleMode(key.equals("随机播放")?1:0);
      if(b.can(ACTION_SET_REPEAT_MODE))b.controls.setRepeatMode(key.equals("单曲循环")?1:key.equals("列表循环")?2:0);
    });
  }
  void diagnostics() {
    DriveMenu options=new DriveMenu(this,"车机连接状态");
    options.item(b.standardMode()?"切换到车机联动":"切换到标准安卓播放","切换   ›",false,b::toggleCarMode);
    options.note(b.playbackReport());
    options.item("底栏高度","调整   ›",false,this::adjustDock);
    options.note(EventLog.recent());options.show();
  }
  final class Rows extends BaseAdapter {
    final boolean timed;
    Rows(boolean timed){this.timed=timed;}
    public int getCount(){return timed?b.lines.size():b.queue.size();}
    public Object getItem(int i){return timed?b.lines.get(i):b.queue.get(i);}
    public long getItemId(int i){return i;}
    public View getView(int i, View convert, ViewGroup parent){
      TextView v = convert instanceof TextView ? (TextView)convert : label("",20,INK);
      boolean active;
      if (timed) {
        LrcParser.Line line=b.lines.get(i); active=i==lastLine;
        String translated=showTranslation?b.translationAt(line.timeMs):"";
        v.setSingleLine(false); v.setMaxLines(translated.isEmpty()?3:5); lyricSize(v,compact?19:full?30:24);
        v.setText(translated.isEmpty() || translated.equals(line.text)?line.text:line.text+"\n"+translated);
      } else {
        QueueItem item=b.queue.get(i); MediaDescriptionCompat d=item.getDescription();
        active=(item.getQueueId()>=0 && item.getQueueId()==rowActive) || (!b.id.isEmpty() && b.id.equals(d.getMediaId()));
        v.setText((i<9?"0":"")+(i+1)+"     "+Objects.toString(d.getTitle(),"未命名")+"    "+Objects.toString(d.getSubtitle(),""));size(v,compact?16:20);
      }
      v.setPadding(dp(14),dp(8),dp(14),dp(8)); v.setMinHeight(dp(compact?50:64));
      v.setTypeface(active?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);v.setTextColor(active?(timed?INK:0xffffc1ac):timed?0xbff8edf1:SOFT);
      v.setBackground(active && !timed?round(0x29ffad96,16):null);return v;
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
  int dp(float n){return Math.round(n*scale);}
  void size(TextView v,float n){v.setTextSize(TypedValue.COMPLEX_UNIT_DIP,n*fontPercent/100f);}
  void lyricSize(TextView v,float n){v.setTextSize(TypedValue.COMPLEX_UNIT_DIP,n*lyricPercent/100f);}
  String fmt(long t){return String.format(Locale.ROOT,"%d:%02d",t/60000,t/1000%60);}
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
  final class Transport extends View {
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Path triangle = new Path();
    final int direction;
    Transport(int direction, String label, OnClickListener click) {
      super(Deck.this.host); this.direction=direction; setContentDescription(label); setOnClickListener(click);
      setBackground(ripple(direction==0 ? INK : 0,60));setFocusable(true);paint.setColor(direction==0?NIGHT:INK);glass.press(this);
      triangle.moveTo(-8,-12); triangle.lineTo(11,0); triangle.lineTo(-8,12); triangle.close();
    }
    public CharSequence getAccessibilityClassName() { return "android.widget.Button"; }
    protected void onDraw(Canvas c) {
      c.save(); c.translate(getWidth()/2f,getHeight()/2f);
      float s = Math.min(getWidth(),getHeight()) / (direction==0 ? 58f : 78f);
      c.scale(direction<0 ? -s:s,s);
      if (direction==0 && b.pauseAvailable()) {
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
