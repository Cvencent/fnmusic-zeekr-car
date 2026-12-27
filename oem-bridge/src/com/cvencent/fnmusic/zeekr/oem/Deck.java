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
  static final int INK = 0xfffaf5f2, SOFT = 0xffd2c4c7, RED = 0xffff5269, NIGHT = 0xff120f16;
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
  final TextView previous, current, importFile;
  boolean showingLive;
  final SeekBar seek;
  final ListView list;
  final Rows rows = new Rows();
  final View flutter;
  final FrameLayout root;
  Cockpit cockpit;
  boolean full, tracking, compact;
  int page, lastLine = -2, insetTop, insetBottom, insetRight, paneWidth, paneHeight;
  long manualScroll;
  Object lastRows;
  String currentId = "";
  Bitmap currentArt;
  final Runnable tick = new Runnable() {
    public void run() {
      if (!isAttachedToWindow() || getWindowVisibility() != VISIBLE) return;
      clock(); postDelayed(this, b.playing() ? 300 : 950);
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
    scale = getResources().getDisplayMetrics().density;
    setBackgroundColor(NIGHT); setClickable(true);
    sky = new ImageView(a); sky.setScaleType(ImageView.ScaleType.CENTER_CROP); addView(sky, fill());
    b.io.execute(() -> {
      try (InputStream f = b.ctx.getAssets().open("zeekr-road.png")) {
        BitmapFactory.Options o = new BitmapFactory.Options(); o.inSampleSize = 2;
        Bitmap bitmap = BitmapFactory.decodeStream(f, null, o);
        post(() -> sky.setImageBitmap(bitmap));
      } catch (IOException ignored) {}
    });
    backdrop=new ImageView(a);backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);addView(backdrop,fill());
    shade = new View(a); addView(shade, fill());
    LinearLayout stack = col(); addView(stack, fill());
    header = row(); stack.addView(header, wide(64));
    String[] labels = {"播放", "歌词", "队列"};
    for (int i=0;i<3;i++) {
      int index = i;
      TextView t = button(labels[i], v -> change(index));
      tabs[i] = t; header.addView(t, fixed(72, 48));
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
    info.addView(title, new LinearLayout.LayoutParams(-1,-2)); info.addView(artist, wide(48));
    list = new ListView(a); list.setDivider(null); list.setSelector(new ColorDrawable(0x22ffffff)); list.setAdapter(rows);
    list.setOnTouchListener((v,e) -> { manualScroll = android.os.SystemClock.elapsedRealtime()+4800; return false; });
    list.setOnItemClickListener((v,child,i,key) -> {
      if (b.controls == null) return;
      if (page == 1 && i < b.lines.size()) {
        if (b.can(ACTION_SEEK_TO)) b.controls.seekTo(b.lines.get(i).timeMs);
        else b.toast("当前曲目不支持跳转");
        manualScroll = 0;
      } else if (page == 2 && i < b.queue.size()) b.select(b.queue.get(i));
    });
    body.addView(list, fill());
    captions=col();captions.setGravity(Gravity.CENTER_VERTICAL);body.addView(captions,fill());
    previous=label("",20,SOFT);captions.addView(previous,wide(54));
    current=label("",32,0xffff8798);current.setTypeface(Typeface.DEFAULT_BOLD);current.setSingleLine(false);current.setMaxLines(3);
    captions.addView(current,new LinearLayout.LayoutParams(-1,-2));
    importFile=button("实时歌词   ·   导入完整 LRC",v->Picker.open(host,false));importFile.setTextColor(SOFT);
    captions.addView(importFile,fixed(260,52));
    footer = col(); stack.addView(footer, new LinearLayout.LayoutParams(-1,-2));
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
    controls.addView(new Transport(-1,"上一首",v -> { if (b.controls!=null) b.controls.skipToPrevious(); }), weight());
    play = new Transport(0,"播放", v -> { if (b.controls != null) { if (b.playing()) b.controls.pause(); else b.controls.play(); } });
    controls.addView(play, fixed(72,72));
    controls.addView(new Transport(1,"下一首",v -> { if (b.controls!=null) b.controls.skipToNext(); }),weight());
    controls.addView(button("语音",v -> Picker.open(host,true)),weight());
    setOnApplyWindowInsetsListener((v,in) -> {
      int top = Math.min(dp(52),in.getSystemWindowInsetTop());
      int bottom = Math.min(dp(56),in.getSystemWindowInsetBottom());
      int right = Math.min(dp(80),in.getSystemWindowInsetRight());
      if (top != insetTop || bottom != insetBottom || right != insetRight) {
        insetTop = top; insetBottom = bottom; insetRight = right; fit();
      }
      return in;
    });
  }
  void fit() {
    int w = root.getWidth(), h = root.getHeight(); if (w<=0 || h<=0) return;
    boolean small = w < dp(650) || h < dp(272) || h > w;
    int left = small ? w : Math.min(Math.round(w*.48f), Math.max(dp(340),Math.min(dp(540),Math.round(h*.66f))));
    if (small) {
      full = false;
      flutter.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    }
    LayoutParams lp = (LayoutParams)flutter.getLayoutParams();
    if (lp.width != left || lp.gravity != (Gravity.LEFT|Gravity.TOP)) {
      lp.width = left; lp.gravity = Gravity.LEFT|Gravity.TOP; flutter.setLayoutParams(lp);
    }
    setVisibility(small ? GONE : VISIBLE);
    int width = full ? w : w-left;
    if(cockpit!=null) cockpit.resize(small);
    if (small) return;
    if (getLayoutParams().width != width) setLayoutParams(new LayoutParams(width,-1,Gravity.RIGHT));
    paneWidth = width - insetRight; paneHeight = h-insetTop-insetBottom;
    compact = paneHeight < dp(465) || paneWidth < dp(515);
    int margin = Math.min(dp(60), Math.round(paneWidth*.053f));
    LinearLayout stack = (LinearLayout)header.getParent();
    stack.setPadding(margin, insetTop+dp(compact ? 0:12),margin+insetRight,insetBottom+dp(compact ? 0:18));
    int unit = Math.min(dp(80), (paneWidth-2*margin)/6);
    for (int i=0; i<tabs.length; i++) tabs[i].getLayoutParams().width = unit;
    header.getChildAt(4).getLayoutParams().width = unit*2;
    expand.getLayoutParams().width = unit;
    header.getLayoutParams().height = dp(compact?48:68);
    controls.getLayoutParams().height = dp(compact?56:84);
    play.getLayoutParams().width = play.getLayoutParams().height = dp(compact?52:72);
    for (int i=0;i<header.getChildCount();i++) if (header.getChildAt(i) instanceof TextView)
      size((TextView)header.getChildAt(i), unit<dp(58)?13:17);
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
  }
  void change(int index) {
    if(page==index)return;
    page = index; manualScroll = 0; lastRows = null; lastLine = -2;
    render();
  }
  void render() {
    boolean ready = !b.title.isEmpty();
    boolean hasRows = page == 1 ? !b.lines.isEmpty() : page == 2 && !b.queue.isEmpty();
    boolean idle = page==0 && !ready;
    for (int i=0;i<tabs.length;i++) {
      tabs[i].setTextColor(i==page ? INK : SOFT);
      tabs[i].setBackground(ripple(i==page ? 0x45ffffff:0,28));
      tabs[i].setSelected(i==page);
    }
    shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
      idle ? new int[]{0x99100813,0x060d0610,0x180d0610,0xe808050e} : b.art!=null ? new int[]{0xb5120f18,0x95120f18,0xe90c0911} : new int[]{0xe20d0a11,0xb9190e19,0xfa0c0911}));
    showingLive=page==1 && ready && !hasRows && !b.liveLine.isEmpty();
    captions.setVisibility(showingLive?VISIBLE:GONE);
    intro.setVisibility(hasRows || showingLive || (ready && page==0) ? GONE : VISIBLE);
    intro.setGravity((idle ? Gravity.BOTTOM : Gravity.CENTER_VERTICAL) | Gravity.LEFT);
    intro.setPadding(0,0,0, idle ? dp(compact?12:44):0);
    hero.setText(page==1 ? (ready?"还未收到歌词":"请先播放歌曲") : page==2 ? "队列为空" : "一路好音乐");
    hint.setText(page==1 && ready ? "选择本地 LRC 歌词文件  ›" : page==2 && ready ? "飞牛尚未共享播放队列" : full ? "点右上角「分屏」返回曲库选歌" : "在左侧选一首歌，开始播放");
    hint.setTextColor(page==1 && ready ? 0xffff96a2 : SOFT);
    hint.setOnClickListener(page==1 && ready ? v -> Picker.open(host,false) : null);
    if (idle && !full) hint.setText("登录飞牛音乐，打开你的车载曲库");
    boolean paired = full && (hasRows || showingLive) && ready && !compact && paneWidth >= dp(860);
    int albumColumn = paired ? Math.round(paneWidth*.355f) : 0;
    LayoutParams rowParams = (LayoutParams)list.getLayoutParams();
    rowParams.leftMargin = albumColumn;
    ((LayoutParams)captions.getLayoutParams()).leftMargin=albumColumn;
    size(current,compact?20:full?34:26);size(previous,compact?15:full?22:18);
    current.setMaxLines(compact?2:3);
    previous.setVisibility(compact?GONE:VISIBLE);
    importFile.setVisibility(compact && paneHeight<dp(370)?GONE:VISIBLE);
    player.setVisibility((page==0 || paired) && ready ? VISIBLE : GONE);
    player.setOrientation(paired ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
    player.setGravity(paired ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
    player.getLayoutParams().width = paired ? albumColumn-dp(40) : -1;
    int edge = paired ? Math.max(dp(88), Math.min(albumColumn-dp(80), paneHeight-dp(424)))
        : Math.max(dp(64),Math.min((int)(paneWidth*.39f), (int)(paneHeight*(compact?.30f:.47f))));
    cover.getLayoutParams().height=edge;
    cover.getLayoutParams().width=b.art==null?edge:Math.min(Math.round(1.38f*edge),paired?albumColumn-dp(44):Math.round(.48f*paneWidth));
    View info = player.getChildAt(1);
    info.setLayoutParams(paired ? new LinearLayout.LayoutParams(-1,-2) : weight());
    info.setPadding(paired ? 0 : dp(compact?14:32),paired ? dp(12) : 0,0,0);
    title.setGravity(paired ? Gravity.CENTER:Gravity.LEFT|Gravity.CENTER_VERTICAL);
    artist.setGravity(title.getGravity());
    title.setMaxLines(paired?1:2);
    size(title,paired?24:compact?21:full?42:32); size(artist,compact?14:paired?16:19);
    footer.setVisibility(ready ? VISIBLE : GONE); list.setVisibility(hasRows ? VISIBLE : GONE);
    if (!currentId.equals(b.id)) { currentId = b.id; lastLine = -2; tracking = false; manualScroll = 0; }
    if (currentArt != b.art || cover.jacket.getDrawable()==null) {
      Bitmap image=b.art!=null&&!b.art.isRecycled()?b.art:null;
      currentArt=image;cover.art(image);backdrop.setImageDrawable(null);
      if(image!=null)b.io.execute(()->{
        try{
          Bitmap ambient=AlbumSleeve.ambient(image);
          b.main.post(()->{if(b.screen==this && currentArt==image)backdrop.setImageBitmap(ambient);});
        }catch(RuntimeException ignored){}
      });
    }
    syncMotion();
    title.setText(b.title); updateCaption();
    if (ready) {
      end.setText(fmt(b.length)); seek.setEnabled(b.can(ACTION_SEEK_TO) && b.length>0);
      play.setContentDescription(b.playing()?"暂停":"继续播放");
      play.invalidate();
      mode.setText(b.shuffle>0 ? "随机" : b.repeat==1 ? "单曲" : b.repeat==2 ? "循环" : "顺序");
    }
    Object nextRows = page==1 ? b.lines : b.queue;
    if (hasRows && lastRows != nextRows) { lastRows = nextRows; lastLine = -2; list.setSelection(0); }
    rows.notifyDataSetChanged(); clock();
    if(cockpit!=null)cockpit.playState();
  }
  void updateCaption(){
    boolean live=page==1 && !b.title.isEmpty() && b.lines.isEmpty() && !b.liveLine.isEmpty();
    if(showingLive!=live){render();return;}
    String credit=b.artist+(b.album.isEmpty()?"":"  ·  "+b.album);
    String subtitle=page==0 && !b.liveLine.isEmpty()?b.liveLine:credit;
    if(!subtitle.contentEquals(artist.getText()))artist.setText(subtitle);
    if(!b.previousLine.contentEquals(previous.getText()))previous.setText(b.previousLine);
    if(!b.liveLine.contentEquals(current.getText()))current.setText(b.liveLine);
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
      lastLine = lo-1; rows.notifyDataSetChanged();
      if (resume) manualScroll = 0;
      if (manualScroll==0 && lastLine>=0) list.smoothScrollToPositionFromTop(lastLine, Math.max(0,list.getHeight()/2-dp(30)),240);
    }
  }
  void playbackMode() {
    if (b.controls == null) return;
    if (!b.can(ACTION_SET_REPEAT_MODE) && !b.can(ACTION_SET_SHUFFLE_MODE)) { b.toast("请在飞牛播放页切换播放模式"); return; }
    ArrayList<String> names = new ArrayList<>(); names.add("顺序播放");
    if (b.can(ACTION_SET_REPEAT_MODE)) { names.add("单曲循环"); names.add("列表循环"); }
    if (b.can(ACTION_SET_SHUFFLE_MODE)) names.add("随机播放");
    new AlertDialog.Builder(host,android.R.style.Theme_Material_Dialog_Alert).setTitle("播放模式")
        .setItems(names.toArray(new String[0]),(d,i) -> {
          if (b.controls==null) return;
          String key=names.get(i);
          if (b.can(ACTION_SET_SHUFFLE_MODE)) b.controls.setShuffleMode(key.equals("随机播放") ? 1 : 0);
          if (b.can(ACTION_SET_REPEAT_MODE)) b.controls.setRepeatMode(key.equals("单曲循环")?1:key.equals("列表循环")?2:0);
        }).show();
  }
  void diagnostics() {
    new AlertDialog.Builder(host,android.R.style.Theme_Material_Dialog_Alert).setTitle("飞牛音乐  ·  车机连接")
      .setMessage(b.status+"\n\n"+(b.controls==null?"等待媒体会话":"已连接媒体会话")+"    队列 "+b.queue.size()+" 首    "+b.lyricsStatus()+"\n\n"+EventLog.recent())
      .setPositiveButton("完成",null).show();
  }
  final class Rows extends BaseAdapter {
    public int getCount(){ return page==1?b.lines.size():page==2?b.queue.size():0; }
    public Object getItem(int i){ return page==1?b.lines.get(i):b.queue.get(i); }
    public long getItemId(int i){return i;}
    public View getView(int i, View convert, ViewGroup parent){
      TextView v = convert instanceof TextView ? (TextView)convert : label("",20,INK);
      boolean active;
      if (page==1) {
        LrcParser.Line line=b.lines.get(i); active=i==lastLine; v.setText(line.text);
        v.setSingleLine(false); v.setMaxLines(3); size(v,compact?19:full?30:24);
      } else {
        QueueItem item=b.queue.get(i); MediaDescriptionCompat d=item.getDescription();
        active=(b.state!=null && b.state.getActiveQueueItemId()>=0 && item.getQueueId()==b.state.getActiveQueueItemId()) || (!b.id.isEmpty() && b.id.equals(d.getMediaId()));
        v.setSingleLine(true); v.setText(String.format(Locale.US,"%02d     ",i+1)+Objects.toString(d.getTitle(),"未命名")+"    "+Objects.toString(d.getSubtitle(),"")); size(v,compact?16:20);
      }
      v.setPadding(dp(14),dp(8),dp(14),dp(8)); v.setMinHeight(dp(compact?50:64));
      v.setTypeface(active?Typeface.DEFAULT_BOLD:Typeface.DEFAULT); v.setTextColor(active?0xffff8798:SOFT);
      v.setBackgroundColor(active && page==2 ? 0x22ffffff:0); return v;
    }
  }
  void syncMotion(){if(cover!=null)cover.motion(b.playing() && currentArt!=null && (cockpit==null || !cockpit.isShown()));}
  protected void onWindowVisibilityChanged(int v){ super.onWindowVisibilityChanged(v);syncMotion(); if (tick!=null) {removeCallbacks(tick); if(v==VISIBLE) post(tick);} }
  protected void onDetachedFromWindow(){removeCallbacks(tick);super.onDetachedFromWindow();}
  int dp(float n){return Math.round(n*scale);}
  void size(TextView v,float n){v.setTextSize(TypedValue.COMPLEX_UNIT_DIP,n);}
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
  TextView button(String text,OnClickListener click){TextView v=label(text,17,INK);v.setGravity(Gravity.CENTER);v.setBackground(ripple(0,28));v.setOnClickListener(click);v.setFocusable(true);return v;}
  final class Transport extends View {
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Path triangle = new Path();
    final int direction;
    Transport(int direction, String label, OnClickListener click) {
      super(Deck.this.host); this.direction=direction; setContentDescription(label); setOnClickListener(click);
      setBackground(ripple(direction==0 ? RED : 0, 60)); setFocusable(true); paint.setColor(INK);
      triangle.moveTo(-8,-12); triangle.lineTo(11,0); triangle.lineTo(-8,12); triangle.close();
    }
    public CharSequence getAccessibilityClassName() { return "android.widget.Button"; }
    protected void onDraw(Canvas c) {
      c.save(); c.translate(getWidth()/2f,getHeight()/2f);
      float s = Math.min(getWidth(),getHeight()) / (direction==0 ? 58f : 78f);
      c.scale(direction<0 ? -s:s,s);
      if (direction==0 && b.playing()) {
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
