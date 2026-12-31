package com.cvencent.fnmusic.zeekr.oem;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.support.v4.media.*;
import android.support.v4.media.session.*;
import android.support.v4.media.session.MediaSessionCompat.QueueItem;
import android.view.*;
import com.cvencent.fnmusic.zeekr.car.media.CarMediaLink;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import static android.support.v4.media.MediaMetadataCompat.*;
import static android.support.v4.media.session.PlaybackStateCompat.*;

/** Test AVD only. Default: blank login + simulated session. Opt-in local-library: isolated server with generated test tone. */
public final class DriveChecks extends Instrumentation {
  MediaSessionCompat session;
  String playerCase="";
  private OemBridge b;
  private Deck d;
  private volatile long selected = -1;
  private volatile boolean paused, resumed, next, previous;
  private volatile long seek = -1;
  private volatile boolean dropPause;
  private volatile int pauses,selections;
  volatile int playCalls;
  final StringBuilder result = new StringBuilder();
  Bitmap art;
  boolean fixture, dockTest, centerTest,protocolTest,modeTest;
  boolean focusTest,voiceListTest,repeatWidget,sourceTest,coldTest;
  // The original test started with an active track. Exercise the state before
  // the host has provided any metadata, queue, or playback actions instead.
  void sourceCheck()throws Exception{
    expect("initial published queue",()->center.queueCount==2 && b.playing() && center.title.equals("暮色公路"));
    String list=center.text(30);
    long publishedAt=SystemClock.elapsedRealtime();
    expect("expire fast grant",()->SystemClock.elapsedRealtime()-publishedAt>650);
    center.holdRenewal=new CountDownLatch(1);
    try{
      runOnMainSync(()->b.select(b.queue.get(1)));
      if(!center.renewing.await(3,TimeUnit.SECONDS))throw new AssertionError("renewal not reached");
      runOnMainSync(b::pausePlayback);
    }finally{center.holdRenewal.countDown();}
    expect("cancel during source renewal",()->!b.playing() && selections==0 && b.activeId()==1);
    center.widget(47,0,6,list+":1");
    expect("widget result after cancelled renewal",()->center.widgetCode!=0);
    if(center.widgetCode!=200)throw new AssertionError("cancelled renewal invalidated live queue, reply="+center.widgetCode);
    expect("next selection plays exactly once",()->selections==1 && b.activeId()==2 && b.playing());
    com.cvencent.fnmusic.zeekr.car.media.MockCenter cold=new com.cvencent.fnmusic.zeekr.car.media.MockCenter();
    cold.holdRegistration=true;
    runOnMainSync(()->{
      selected=-1;session.setMetadata(null);session.setQueue(Collections.emptyList());
      session.setPlaybackState(new PlaybackStateCompat.Builder().setState(STATE_NONE,0,0).build());
      cold.install();resumed=false;b.bind(this,session);
    });
    expect("empty session",()->cold.waitingGrant!=null && b.title.isEmpty() && !b.playing() && b.queue.isEmpty());
    boolean early=cold.select(6);
    cold.releaseRegistration();
    expect("registration with no play action",()->cold.registered);
    if(!early)cold.select(6);
    long until=SystemClock.elapsedRealtime()+1800;
    expect("selection observation",()->cold.published>0 || SystemClock.elapsedRealtime()>=until);
    boolean idle=cold.published>0 && cold.requests==1 && !b.playing() && !resumed;
    result.append("early="+early+" idle="+idle+" claims="+cold.requests+" cards="+cold.published+" enabled="+d.cockpit.play.isEnabled()+"\n");
    if(idle && (cold.number(11)!=0 || cold.number(9)!=6 || !cold.text(27).equals("com.trim.music")))throw new AssertionError("idle source fields");
    List<Boolean> starts=new CopyOnWriteArrayList<>();
    long idleAt=SystemClock.elapsedRealtime();
    expect("new grant after idle card",()->SystemClock.elapsedRealtime()-idleAt>700);
    cold.failInfo=true;
    runOnMainSync(()->b.beforePlay(()->starts.add(true),error->starts.add(false)));
    expect("metadata exception observed",()->starts.size()==1);
    long afterInfo=SystemClock.elapsedRealtime();
    expect("card failure reached",()->SystemClock.elapsedRealtime()-afterInfo>700 && b.status.contains("同步异常"));
    cold.failInfo=false;cold.failProgress=true;
    runOnMainSync(()->b.beforePlay(()->starts.add(true),error->starts.add(false)));
    expect("progress exception observed",()->starts.size()==2);
    long afterClock=SystemClock.elapsedRealtime();
    expect("clock failure reached",()->SystemClock.elapsedRealtime()-afterClock>700 && EventLog.recent().contains("进度上报失败"));
    // Stall the next request's card, not a pending refresh from the previous grant.
    cold.failProgress=false;cold.stallFromRequest=cold.requests+1;cold.slowInfo=new CountDownLatch(1);
    try{
      runOnMainSync(()->b.beforePlay(()->starts.add(true),error->starts.add(false)));
      if(!cold.cardEntered.await(4,TimeUnit.SECONDS))throw new AssertionError("card stall not reached");
      expect("stalled card observed",()->starts.size()==3 && cold.slowInfo.getCount()==1);
    }finally{cold.slowInfo.countDown();}
    result.append("play after source grant with metadata error, progress error, slow card="+starts+"\n");
    if(!early || !idle || !starts.equals(Arrays.asList(true,true,true)))throw new AssertionError("source startup or publication blocked playback");
    com.cvencent.fnmusic.zeekr.car.media.MockCenter queued=new com.cvencent.fnmusic.zeekr.car.media.MockCenter();
    queued.delayOwner=true;queued.holdRegistration=true;
    runOnMainSync(()->{metadata(false);state(false);queued.install();resumed=false;b.bind(this,session);});
    expect("waiting for token before widget play",()->queued.waitingGrant!=null && !b.playing());
    if(!queued.widget(43,0,0,""))throw new AssertionError("V2 receipt missing");
    expect("unavailable skip returns explicit error",()->queued.widgetCode==400 && !next);
    if(!queued.widget(41,0,0,""))throw new AssertionError("play receipt missing");
    queued.releaseRegistration();
    expect("play accepted during registration",()->queued.widgetCode==200 && resumed && b.playing());
    expect("one retry when first request only queued",()->queued.requests==2 && queued.title.equals(b.title) && queued.owner.equals("com.trim.music"));
    queued.other();long lostAt=SystemClock.elapsedRealtime();
    expect("no reclaim after source loss",()->!b.playing() && queued.requests==2 && SystemClock.elapsedRealtime()>lostAt+1600);
    runOnMainSync(b::switchSource);
    expect("manual source without automatic playback",()->queued.owner.equals("com.trim.music") && queued.requests==3 && !b.playing());
    if(!d.cockpit.play.isEnabled())throw new AssertionError("inactive play button");
    result.append("source-start passed\n");
  }
  void cardRefresh()throws Exception{
    expect("initial timed lyrics",()->center.info!=null && center.queueCount==2 && center.lyric.contains("[00:40.000]第二段"));
    // Complete the initial selection before counting cards caused by lyric changes.
    expect("initial owner confirmed",()->b.playbackReport().contains("当前音源为飞牛") && center.selectedCards>0);
    IBinder identity=center.info;
    if(center.queryInfo()!=identity || center.number(31)!=0 || center.number(32)!=0)throw new AssertionError("playback handle or defaults");
    String icon=center.text(26);
    if(icon==null || icon.isEmpty())throw new AssertionError("missing application icon");
    expect("current cover URI reaches playback info",()->b.vehicleInfo().hasCover() && !d.widePreferred);
    float ratio=CarViewport.fit(2560,1248,1.25f);
    if(1080/CarViewport.fit(713,1080,1.25f)<719)throw new AssertionError("playlist column too short");
    if(ratio<1.9f || 1248/ratio<639 || CarViewport.fit(400,1200,1f)!=1f || CarViewport.fit(1200,500,1f)!=1f)throw new AssertionError("viewport scale");
    android.net.Uri uri=center.cover();
    if(uri==null || !"com.trim.music.oem.artwork".equals(uri.getAuthority()) || !"image/jpeg".equals(b.ctx.getContentResolver().getType(uri)))throw new AssertionError("missing JPEG");
    try(java.io.InputStream stream=b.ctx.getContentResolver().openInputStream(uri)){
      Bitmap image=BitmapFactory.decodeStream(stream);
      if(image==null || image.getWidth()!=art.getWidth() || image.getHeight()!=art.getHeight())throw new AssertionError("bad shared art");
      image.recycle();
    }
    byte[] bytes=android.util.Base64.decode(icon,android.util.Base64.NO_WRAP);
    Bitmap logo=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
    if(logo==null || logo.getWidth()!=96 || logo.getHeight()!=96 || !"飞牛音乐".equals(center.text(25)) || !b.ctx.getPackageName().equals(center.text(27)) || center.number(44)!=b.ctx.getApplicationInfo().icon)throw new AssertionError("wrong expanded card identity");
    logo.recycle();
    result.append("expanded card: package, name, 96px PNG, resource, JPEG decoded OK\n");
    // A direct handle read can already see a JPEG while its card is still
    // queued on the media worker. Observe the accepted cover before counting.
    result.append("before cover acknowledgement cards="+center.published+" delivered="+uri.equals(center.acceptedCover)+"\n");
    expect("initial artwork delivered with full timeline",()->uri.equals(center.acceptedCover)
        && center.lyric.contains("[00:40.000]第二段") && center.queueCount==2);
    int base=center.published;
    result.append("initial cards ").append(center.cardTrace).append('\n');
    center.readLyricsOnClock=true;
    for(int i=1;i<=8;i++){
      String marker="仪表字幕 "+i;
      runOnMainSync(()->{b.setLyrics("[00:00.00]开头\n[00:40.00]"+marker);b.publish();});
      expect("clock reads "+i,()->center.clockLyric.endsWith(marker+"\n"));
    }
    long settled=SystemClock.elapsedRealtime()+550;
    expect("progress read settles",()->SystemClock.elapsedRealtime()>=settled);
    boolean sameHandle=center.queryInfo()==identity, sameIcon=icon.equals(center.text(26));
    result.append("card baseline="+base+" published="+center.published+" handle changes="+center.infoChanges
        +" same handle="+sameHandle+" same icon="+sameIcon+" same cover="+uri.equals(center.acceptedCover)+"\n");
    if(center.published!=base || center.infoChanges!=0 || !sameHandle || !sameIcon || !uri.equals(center.acceptedCover))
      throw new AssertionError("clock-driven lyrics reissued cards or changed icon, handle or cover: "+center.cardTrace);
    result.append("8 clock-driven lines, extra cards=0, stable handle and icon\n");
    center.readLyricsOnClock=false;
    runOnMainSync(()->{b.setLyrics("[00:00.00]缓存车机");b.publish();});
    long limit=SystemClock.elapsedRealtime()+1100;
    while(SystemClock.elapsedRealtime()<limit && center.published==base){
      runOnMainSync(b::publish);SystemClock.sleep(65);
    }
    if(!center.lyric.contains("缓存车机") || center.published!=base+1)throw new AssertionError("fallback starved by playback updates");
    for(int i=0;i<4;i++)runOnMainSync(b::publish);
    long quiet=SystemClock.elapsedRealtime()+450;
    expect("cached card settles",()->SystemClock.elapsedRealtime()>=quiet);
    if(center.published!=base+1 || center.info!=identity)throw new AssertionError("duplicate lyric fallback");
    runOnMainSync(b::pausePlayback);
    expect("ready to resume",()->!b.playing() && paused && center.published>base+1);
    SystemClock.sleep(700);
    int previousClaims=center.requests;
    center.operations.clear();
    runOnMainSync(b::playPressed);
    expect("touch resume verifies ownership without a second grant",()->resumed && b.playing() && center.requests==previousClaims+1 && center.operations.contains(44) && Collections.frequency(center.operations,31)>=2);
    List<Integer> ops=new ArrayList<>(center.operations);
    int six=ops.lastIndexOf(6),nine=ops.lastIndexOf(9),seven=ops.lastIndexOf(7);
    if(six<0 || nine<=six || seven<=nine || ops.lastIndexOf(31)<=seven)throw new AssertionError("post-play sequence "+ops);
    int after=center.requests;
    center.other();
    expect("another source pauses FN",()->!b.playing() && !center.owner.equals("com.trim.music"));
    runOnMainSync(()->{b.recover(false);b.publish();});
    long safe=SystemClock.elapsedRealtime()+1200;
    expect("wait past owner retry",()->SystemClock.elapsedRealtime()>=safe);
    if(center.requests!=after || b.playing())throw new AssertionError("reclaimed after source loss");
    center.operations.clear();center.grantAgain();
    expect("owner callback restores type, card and queue",()->center.operations.contains(31));
    if(center.operations.indexOf(9)<0 || center.operations.indexOf(7)<=center.operations.indexOf(9) || center.requests!=after || center.queryInfo()!=identity || center.infoChanges!=0)
      throw new AssertionError("source callback sequence "+center.operations);
    result.append("snapshot fallback=1, explicit claim order="+ops+", restore="+center.operations+"\n");
    // A fresh grant succeeds before the command, then the type is rejected at actual start.
    SystemClock.sleep(700);
    runOnMainSync(()->b.beforeTouchPlay(()->{center.refuseType=true;b.controls.play();}));
    expect("post-start type refusal pauses playback",()->center.requests==after+1 && !b.playing() && b.status.contains("类型未确认"));
    center.refuseType=false;
    checkStartOrder();
  }
  void checkStartOrder()throws Exception{
    com.cvencent.fnmusic.zeekr.car.media.MockCenter fresh=new com.cvencent.fnmusic.zeekr.car.media.MockCenter();
    Intent launch=b.ctx.getPackageManager().getLaunchIntentForPackage(b.ctx.getPackageName());
    PendingIntent open=PendingIntent.getActivity(b.ctx,1,launch,PendingIntent.FLAG_IMMUTABLE);
    com.cvencent.fnmusic.zeekr.car.media.LinkProtocolChecks.run(this,b.ctx,b.controls,open);
    try(CarMediaLink client=new CarMediaLink(b.ctx,b.controls,open,ignored->{})){
      client.update(new CarMediaLink.Info("a","暮色公路","旅人","",198000,0,false,null,""));
      // The local owner query runs on the link worker. Both updates queue before
      // it can consume the play event. No sleeps or scheduler timing assumptions.
      fresh.onFirstOwnerRead=()->{
        client.update(new CarMediaLink.Info("a","暮色公路","旅人","",198000,0,true,null,""));
        client.update(new CarMediaLink.Info("b","海岸线","旅人","",198000,0,true,null,""));
      };
      fresh.attach(client);
      expect("playing before new track ID claims source",()->fresh.published>0 && fresh.title.equals("海岸线") && fresh.operations.contains(11));
      if(fresh.requests!=1 || fresh.operations.indexOf(6)<0 || fresh.operations.indexOf(9)<=fresh.operations.indexOf(6)
          || fresh.operations.indexOf(7)<=fresh.operations.indexOf(9))throw new AssertionError("out-of-order source claim "+fresh.operations);
    }
  }
  void widgetSeries()throws Exception{
    expect("mock session ready for repeated selection",()->center.registered && center.queueCount==2 && b.activeId()==1 && b.playing() && center.title.equals("暮色公路"));
    String list=center.text(30);
    for(int i=0;i<40;i++){
      int index=(i+1)%2;
      String target=index==1?"海岸线":"暮色公路";
      // Keep the 20 V2 selections and add 10 V2 -> legacy round trips on the same queue.
      boolean legacy=i>=20 && index==0;
      int expectedCalls=i+1;
      if(!(legacy?center.legacy(21,6,list+":"+index):center.widget(47,0,6,list+":"+index)))throw new AssertionError("not accepted at "+i);
      expect((legacy?"legacy":"widget")+" selection "+expectedCalls,()->(legacy || center.widgetCode==200) && selections==expectedCalls && selected==index+1 && b.activeId()==selected && b.playing() && target.equals(b.title) && target.equals(center.title));
      if(center.number(8)!=index || !center.text(24).equals(list+":"+index))throw new AssertionError("stale metadata at "+i);
    }
    List<QueueItem> rows=new ArrayList<>();
    for(int count:new int[]{1,100,101}){
      while(rows.size()<count){int n=rows.size()+1;rows.add(new QueueItem(new MediaDescriptionCompat.Builder().setTitle("测试曲目"+n).setMediaId("fixture-"+n).build(),n));}
      ArrayList<QueueItem> snapshot=new ArrayList<>(rows);
      runOnMainSync(()->session.setQueue(snapshot));
      expect("published queue size for "+count,()->b.queue.size()==count && center.queueCount==Math.min(count,100));
    }
    center.widget(47,0,6,list+":1");
    expect("old list rejected after replacement",()->center.widgetCode==400 && selected==1);
    center.widget(47,0,6,center.text(30)+":100");
    expect("unpublished item rejected",()->center.widgetCode==400 && selected==1);
    // Deliberately use distinct art here. The network fixture supplies the same cover for every song.
    int warm=Color.rgb(233,83,36),cool=Color.rgb(21,96,211);
    runOnMainSync(()->testCover("warm",warm));
    expect("first jacket and backdrop match",()->matchesCover("warm",warm) && b.vehicleInfo().hasCover());
    android.net.Uri warmUri=center.cover();
    readFromDisplay(warmUri,warm);
    runOnMainSync(()->{testCover("skip",Color.GREEN);testCover("cool",cool);});
    expect("rapid switch uses latest artwork",()->matchesCover("cool",cool) && b.vehicleInfo().hasCover());
    android.net.Uri coolUri=center.cover();
    if(warmUri.equals(coolUri))throw new AssertionError("reused cover address");
    readFromDisplay(coolUri,cool);
    try(java.io.InputStream retired=b.ctx.getContentResolver().openInputStream(warmUri)){
      throw new AssertionError("retired cover still readable");
    }catch(java.io.FileNotFoundException expected){result.append("old cover retired OK\n");}
    long changedAt=SystemClock.elapsedRealtime();
    expect("previous artwork cannot return",()->SystemClock.elapsedRealtime()-changedAt>=1200 && matchesCover("cool",cool));
    runOnMainSync(()->metadata(true));
    expect("missing artwork clears old background",()->b.title.equals("海岸线") && d.currentArt==null && d.glass.album==null && !d.cover.spinning);
    if(center.cover()!=null)throw new AssertionError("empty track has stale external cover");
    java.io.File local=java.io.File.createTempFile("art-fixture-",".png",b.ctx.getCacheDir());
    try{
      Bitmap cached=Bitmap.createBitmap(128,96,Bitmap.Config.ARGB_8888);cached.eraseColor(warm);
      try(java.io.FileOutputStream file=new java.io.FileOutputStream(local)){cached.compress(Bitmap.CompressFormat.PNG,100,file);}
      cached.recycle();
      runOnMainSync(()->session.setMetadata(new MediaMetadataCompat.Builder().putString(METADATA_KEY_MEDIA_ID,"local")
          .putString(METADATA_KEY_TITLE,"local").putString(METADATA_KEY_ALBUM_ART_URI,local.getAbsolutePath()+".evicted")
          .putString(METADATA_KEY_ART_URI,android.net.Uri.fromFile(local).toString()).build()));
      expect("URI-only session artwork",()->matchesCover("local",warm) && b.vehicleInfo().hasCover());
      android.net.Uri cachedUri=center.cover();
      readFromDisplay(cachedUri,warm);
      runOnMainSync(b::toggleCarMode);
      expect("standard mode drops cover",()->b.standardMode() && !b.vehicleInfo().hasCover());
      try(java.io.InputStream expired=b.ctx.getContentResolver().openInputStream(cachedUri)){
        throw new AssertionError("cover still available in standard mode");
      }catch(java.io.FileNotFoundException expected){result.append("standard mode retired old URI OK\n");}
      runOnMainSync(()->testCover("standard",cool));
      expect("standard mode retains local art",()->matchesCover("standard",cool) && !b.vehicleInfo().hasCover());
      runOnMainSync(b::toggleCarMode);
      expect("restore sharing without changing song",()->!b.standardMode() && b.vehicleInfo().hasCover() && matchesCover("standard",cool));
    }finally{local.delete();}
    result.append("widget-series passed\n");
  }
  // On a disposable AVD, use a separate Android UID to exercise file transport.
  // The test shell receives only a temporary read grant for a synthetic image.
  void readFromDisplay(android.net.Uri uri,int color)throws Exception{
    if(!Build.HARDWARE.matches("ranchu|goldfish") || uri==null || !uri.toString().matches("content://com[.]trim[.]music[.]oem[.]artwork/artwork/art-[a-f0-9-]{36}[.]jpg"))throw new AssertionError("fixture cover URI");
    b.ctx.grantUriPermission("com.android.shell",uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
    try(java.io.InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(getUiAutomation().executeShellCommand("content read --uri "+uri))){
      Bitmap photo=BitmapFactory.decodeStream(in);
      if(photo==null || photo.getWidth()!=128 || photo.getHeight()!=96)throw new AssertionError("external JPEG decode");
      int pixel=photo.getPixel(64,48);photo.recycle();
      if(Math.abs(Color.red(pixel)-Color.red(color))+Math.abs(Color.green(pixel)-Color.green(color))+Math.abs(Color.blue(pixel)-Color.blue(color))>12)throw new AssertionError("wrong external image");
      if(!CoverProvider.status(uri).contains("外部打开 1"))throw new AssertionError("missing external open");
      result.append("separate UID decoded matching JPEG OK\n");
    }finally{b.ctx.revokeUriPermission("com.android.shell",uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
  }
  void testCover(String name,int color){
    Bitmap image=Bitmap.createBitmap(128,96,Bitmap.Config.ARGB_8888);
    image.eraseColor(color);
    session.setMetadata(new MediaMetadataCompat.Builder().putString(METADATA_KEY_MEDIA_ID,name)
        .putString(METADATA_KEY_TITLE,name).putBitmap(METADATA_KEY_ALBUM_ART,image).build());
  }
  boolean matchesCover(String name,int color){
    Bitmap haze=d.glass.album;
    return name.equals(b.title) && d.currentArt!=null && d.currentArt==b.art && d.currentArt.getPixel(0,0)==color
        && d.cover.jacket.getDrawable() instanceof android.graphics.drawable.BitmapDrawable
        && ((android.graphics.drawable.BitmapDrawable)d.cover.jacket.getDrawable()).getBitmap()==d.currentArt
        && haze!=null && haze.getPixel(haze.getWidth()/2,haze.getHeight()/2)==color;
  }
  boolean driveResult(Cockpit c,String tab,String title){
    View selected=lookup(c,tab);
    String category=SearchState.category(tab);
    if(!c.isShown() || c.mode!=Cockpit.SEARCH || c.goal!=0 || c.leaving!=0 || selected==null || !selected.isSelected()
        || !category.equals(c.searchState.target()) || !category.equals(c.searchState.category)
        || c.searchState.status!=SearchState.Status.RESULTS || lookup(c,title)==null)return false;
    try{
      MusicSurface.Page p=c.surface.snapshot();
      if(!p.search() || !c.surface.hasQuery(p,"Drive"))return false;
      // Verify the binding used by the actual click, not a freshly discovered row.
      View label=lookup(c,title);
      MusicSurface.Entry bound=("单曲".equals(category)?c.displayed:c.categoryArt).get(label);
      return bound!=null && title.equals(bound.title()) && c.searchItemReady(bound,c.searchState.request());
    }catch(ReflectiveOperationException ignored){}
    return false;
  }
  boolean firstAlbumColors(Bitmap cover){
    // Interior samples avoid rounded corners and the boundary between the two halves.
    int w=cover.getWidth(),h=cover.getHeight();
    if(w<4 || h<2)return false;
    // The official artist header shades the lower half of its image.
    int left=cover.getPixel(w/4,h/5),right=cover.getPixel(3*w/4,h/5);
    return Math.abs(Color.red(left)-0x17)+Math.abs(Color.green(left)-0x54)+Math.abs(Color.blue(left)-0xbc)<60
        && Math.abs(Color.red(right)-0xff)+Math.abs(Color.green(right)-0x9e)+Math.abs(Color.blue(right)-0x35)<60;
  }
  boolean detailReady(Cockpit c,String name,String track){
    if(!c.isShown() || c.manual || c.mode!=Cockpit.DETAIL || c.goal!=0 || c.leaving!=0
        || lookup(c,"‹  返回")==null || c.detailSlot==null || c.detailArt==null || c.detailArt.isRecycled())return false;
    ViewGroup panel=(ViewGroup)c.detailSlot.getParent();
    if(panel==null || lookup(panel,name)==null || lookup(panel,"播放全部")==null)return false;
    boolean art=false,row=false;
    for(int i=0;i<c.detailSlot.getChildCount();i++)if(shownBitmap(c.detailSlot.getChildAt(i))==c.detailArt)art=true;
    for(android.widget.TextView title:c.displayed.keySet()){
      if(track.contentEquals(title.getText()) && title.isShown() && title.getGlobalVisibleRect(new Rect()))row=true;
      if("沿海日记".equals(name) && title.getText().toString().matches("-|[0-9]{1,3}"))return false;
    }
    if(!art || !row || (("沿海日记".equals(name) || "旅人".equals(name)) && !firstAlbumColors(c.detailArt)))return false;
    try{
      MusicSurface.Page p=c.surface.snapshot();
      if(p.search() || p.tabs() || p.back()==null)return false;
      boolean heading=false,related=false;
      for(MusicSurface.Entry e:p.items){
        if(name.equals(e.title()))heading=true;
        if(!e.tap())continue;
        if(track.equals(e.title()))related=true;
        if("沿海日记".equals(name) && e.title().matches("-|[0-9]{1,3}")){
          String[] parts=e.label.split("\n",3);
          if(parts.length>1 && track.equals(parts[1].trim()))related=true;
        }
      }
      return heading && related;
    }catch(ReflectiveOperationException ignored){return false;}
  }
  boolean firstArtistTrack(){
    // The host sometimes leaves ALBUM empty for artist play-all. The A58 cue
    // belongs only to the first track in the isolated library.
    return b.playing() && b.title.equals("暮色公路") && b.artist.equals("旅人")
        && (b.album.isEmpty() || b.album.equals("沿海日记")) && b.vehicleLyrics().contains("测试字幕 A58");
  }
  boolean albumHighlight(Cockpit c){
    if(!detailReady(c,"沿海日记","暮色公路"))return false;
    int active=0;
    for(android.widget.TextView title:c.displayed.keySet()){
      if(title.getCurrentTextColor()!=Cockpit.ACCENT)continue;
      if(!"暮色公路".contentEquals(title.getText()))return false;
      active++;
    }
    return active==1;
  }
  void albumHighlightDiagnostic(Cockpit c,int before){
    result.append("detailReady="+detailReady(c,"沿海日记","暮色公路")+" firstArtistTrack="+firstArtistTrack()
        +" detail="+c.detail+" requested="+c.requested+" claims="+(center.requests-before)+" mode="+c.mode+"\n");
    if(c.mode!=Cockpit.DETAIL)return;
    for(android.widget.TextView title:c.displayed.keySet()){
      result.append("displayed="+title.getText()+" highlight="+(title.getCurrentTextColor()==Cockpit.ACCENT)
          +" visible="+title.getGlobalVisibleRect(new Rect())+"\n");
    }
    try{
      MusicSurface.Page p=c.surface.snapshot();
      if(p.tabs() || p.editors!=0 || p.has("对话框"))return;
      for(MusicSurface.Entry e:p.items){
        StringBuilder label=new StringBuilder();
        for(String part:e.label.split("\n")){
          String text=part.trim();
          if(text.matches("沿海日记|旅人|暮色公路|北岸来信|晚霞|启程|播放|暂停|播放全部|随机|更多|批量选择|返回|-|[0-9]{1,3}|(共\\s*)?\\d+\\s*首.*"))
            label.append(' ').append(text);
        }
        if(label.length()>0 || e==p.back())result.append("official"+label+" "+e.rect.toShortString()+" tap="+e.tap()+" selected="+e.selected+"\n");
      }
    }catch(ReflectiveOperationException ignored){result.append("album snapshot unavailable\n");}
  }
  // Count only fully visible, tappable rows in display order, including native pages.
  List<String> visibleTracks(Cockpit c){
    List<String> names=new ArrayList<>();
    for(MusicSurface.Entry e:c.tracks(c.current)){
      ViewGroup slot=c.artSlots.get(lookup(c,e.title()));
      if(slot==null || !(slot.getParent() instanceof View))continue;
      View cell=(View)slot.getParent();Rect r=new Rect();
      if(!cell.isShown() || !cell.getGlobalVisibleRect(r) || r.isEmpty())continue;
      if(cell.isLayoutRequested() || !cell.isClickable() || !cell.isEnabled() || r.height()!=cell.getHeight())return Collections.emptyList();
      names.add(e.title());
    }
    return names;
  }
  boolean detailFits(View v,Rect area){
    Rect bounds=new Rect();
    return v.isShown() && !v.isLayoutRequested() && v.getAlpha()>=.99f && v.getMatrix().isIdentity()
        && v.getGlobalVisibleRect(bounds) && !bounds.isEmpty() && area.contains(bounds)
        && bounds.width()==v.getWidth() && bounds.height()==v.getHeight();
  }
  boolean completeTrack(Cockpit c,android.widget.TextView title,Rect viewport,boolean album,boolean fourth){
    ViewGroup slot=c.artSlots.get(title);
    if(slot==null || (slot.getTag() instanceof Bitmap && ((Bitmap)slot.getTag()).isRecycled())
        || (album && slot.getTag()!=c.detailArt) || !(slot.getParent() instanceof ViewGroup)
        || !(title.getParent() instanceof ViewGroup))return false;
    ViewGroup cell=(ViewGroup)slot.getParent(),meta=(ViewGroup)title.getParent();
    Rect bounds=new Rect();
    if(!cell.isClickable() || !cell.isEnabled() || !cell.hasOnClickListeners() || !detailFits(cell,viewport)
        || !cell.getGlobalVisibleRect(bounds) || !detailFits(slot,bounds) || meta.getParent()!=cell
        || !detailFits(title,bounds) || title.getText().length()==0 || !(meta.getChildAt(1) instanceof android.widget.TextView))return false;
    android.widget.TextView sub=(android.widget.TextView)meta.getChildAt(1);
    if(sub==title || sub.getText().toString().trim().isEmpty() || !detailFits(sub,bounds))return false;
    Rect sleeve=new Rect();
    if(!slot.getGlobalVisibleRect(sleeve))return false;
    // The host mini-player can obscure the fourth source crop. Keep its own placeholder.
    if(!(slot.getTag() instanceof Bitmap))return fourth && !album && slot.getChildCount()==1
        && slot.getChildAt(0) instanceof SleevePrint && detailFits(slot.getChildAt(0),sleeve);
    for(int i=0;i<slot.getChildCount();i++){
      View image=slot.getChildAt(i);
      if(shownBitmap(image)==slot.getTag() && detailFits(image,sleeve)
          && image.getWidth()==slot.getWidth() && image.getHeight()==slot.getHeight())return true;
    }
    return false;
  }
  boolean detailTracks(Cockpit c,String fourth,boolean album,boolean reveal){
    if(c.mode!=Cockpit.DETAIL || c.goal!=0 || c.leaving!=0)return false;
    android.widget.TextView target=null;
    for(android.widget.TextView title:c.displayed.keySet())if(fourth.contentEquals(title.getText()))target=title;
    ViewGroup slot=c.artSlots.get(target);
    if(target==null || slot==null || !(slot.getParent() instanceof View))return false;
    View child=(View)slot.getParent();
    while(child.getParent() instanceof View && !(child.getParent() instanceof android.widget.ScrollView))child=(View)child.getParent();
    if(!(child.getParent() instanceof android.widget.ScrollView))return false;
    android.widget.ScrollView sc=(android.widget.ScrollView)child.getParent();
    Rect viewport=new Rect();
    if(sc.isLayoutRequested() || !sc.getGlobalVisibleRect(viewport) || viewport.isEmpty())return false;
    // Sibling overlays do not reduce getGlobalVisibleRect. Exclude the pager explicitly.
    ViewGroup panel=(ViewGroup)sc.getParent();
    View pager=panel.getChildAt(panel.indexOfChild(sc)+1);
    Rect strip=new Rect();
    if(pager!=null && pager.isShown() && pager.getGlobalVisibleRect(strip))viewport.bottom=Math.min(viewport.bottom,strip.top);
    int y=0;
    if(reveal){
      Rect track=new Rect();View cell=(View)slot.getParent();
      cell.getDrawingRect(track);
      ((ViewGroup)child).offsetDescendantRectToMyCoords(cell,track);
      y=Math.max(0,track.bottom-viewport.height());
    }
    // Let the next UI probe verify the actual, clamped position after scrolling.
    if(sc.getScrollY()!=y){sc.scrollTo(0,y);return false;}
    if(reveal){
      if(!completeTrack(c,target,viewport,album,true))return false;
      result.append("fourth "+fourth+" scrollY="+sc.getScrollY()+" realArt="+(slot.getTag() instanceof Bitmap)+"\n");
      return true;
    }
    int visible=0;
    for(android.widget.TextView title:c.displayed.keySet()){
      ViewGroup art=c.artSlots.get(title);
      if(art==null || !(art.getParent() instanceof View))return false;
      View cell=(View)art.getParent();Rect bounds=new Rect();
      if(!cell.isShown() || !cell.getGlobalVisibleRect(bounds) || bounds.isEmpty())continue;
      if(!completeTrack(c,title,viewport,album,title==target))return false;
      visible++;
    }
    return visible>=3 && (!album || completeTrack(c,target,viewport,true,true));
  }
  void searchDetail(Cockpit c,int before)throws Exception{
    click("搜索");expect("detail search ready",()->c.mode==Cockpit.SEARCH && c.goal==0 && c.query.hasFocus());
    runOnMainSync(()->{c.query.setText("Drive");c.submit();});
    expect("Drive results before rapid tabs",()->driveResult(c,"单曲 16","海岸线") && lookup(c,"歌手 4")!=null
        && lookup(c,"歌单 4")!=null && lookup(c,"专辑 4")!=null);
    // Dispatch all three clicks before the next render. Waiting for each result would hide dropped taps.
    List<String> burst=new ArrayList<>();
    runOnMainSync(()->{
      for(String tab:new String[]{"歌手 4","歌单 4","专辑 4"}){
        View v=lookup(c,tab);
        if(v==null || !v.isShown() || !v.isEnabled() || !v.performClick() || !SearchState.category(tab).equals(c.searchState.target()))break;
        burst.add(tab);
      }
    });
    if(burst.size()!=3)throw new AssertionError("rapid category clicks accepted="+burst);
    for(String[] item:new String[][]{{"专辑 4","沿海日记","暮色公路","album"},{"歌手 4","旅人","暮色公路","artist"},{"歌单 4","沿海自驾","海岸线","playlist"}}){
      String tab=item[0],name=item[1],content=item[2];
      if(!item[3].equals("album"))click(tab);
      expect("official search selected "+tab,()->driveResult(c,tab,name));
      if(item[3].equals("album")){
        // Reproduce a native row captured in transit without changing the host tree.
        runOnMainSync(()->{
          android.widget.TextView label=(android.widget.TextView)lookup(c,name);
          MusicSurface.Entry old=c.categoryArt.get(label);
          Rect shifted=new Rect(old.rect);shifted.offset(0,9);
          MusicSurface.Entry stale=new MusicSurface.Entry(old.id,old.actions,old.label,shifted,false);
          if(c.searchItemReady(stale,c.searchState.request()))throw new AssertionError("stale row accepted");
          c.categoryArt.put(label,stale);c.schedule(0);
        });
        expect("settled bounds restore album click",()->driveResult(c,tab,name));
      }
      click(name);
      try{
        expect("cockpit detail with artwork "+name+" contains "+content,()->detailReady(c,name,content));
        expect("three visible sleeves "+name,()->{
          String[] firstThree=item[3].equals("playlist")?new String[]{"暮色公路","海岸线","沿海日记"}:new String[]{"暮色公路","北岸来信","晚霞"};
          for(String label:firstThree){
            View candidate=lookup(c,label);
            if(!(candidate instanceof android.widget.TextView) || !candidate.getGlobalVisibleRect(new Rect()))return false;
            android.widget.TextView title=(android.widget.TextView)candidate;
            ViewGroup slot=c.artSlots.get(title);
            if(slot==null || !(slot.getTag() instanceof Bitmap))return false;
            if(item[3].equals("album") && slot.getTag()!=c.detailArt)return false;
            if(title.getCurrentTextColor()==Cockpit.ACCENT && b.title.isEmpty())return false;
          }
          return true;
        });
        boolean album=item[3].equals("album");
        String fourth=item[3].equals("playlist")?"潮汐":"启程";
        expect("complete first screen above pager "+name,()->detailTracks(c,fourth,album,false));
        if(!album){
          expect("reveal clickable fourth track "+name+" / "+fourth,()->detailTracks(c,fourth,false,true));
          expect("restore complete first screen "+name,()->detailTracks(c,fourth,false,false));
        }
        if(b.playing() || center.requests!=before)throw new AssertionError("opening requested playback: "+name);
      }finally{
        runOnMainSync(()->result.append("detail "+name+" mode="+c.mode+" shown="+c.isShown()+" rows="+c.displayed.size()+" art="+(c.detailArt!=null)+"\n"));
        shot("search-detail-"+item[3]);
      }
      click("‹  返回");
      expect("return to Drive "+tab,()->driveResult(c,tab,name));
      if(b.playing() || center.requests!=before)throw new AssertionError("browsing requested playback: "+name);
    }
    click("歌手 4");expect("artist search restored",()->driveResult(c,"歌手 4","旅人"));
    click("旅人");expect("artist ready for play all",()->detailReady(c,"旅人","暮色公路"));
    if(b.playing() || center.requests!=before)throw new AssertionError("artist claimed source before play all");
    try{
      click("播放全部");
      try{
        expect("artist starts first song with one source request",()->firstArtistTrack() && b.position()>500 && center.requests==before+1);
      }finally{
        runOnMainSync(()->result.append("artist playback "+b.title+" / "+b.artist+" / "+b.album+" playing="+b.playing()+" pos="+b.position()+" claims="+(center.requests-before)+"\n"));
      }
      long start=b.position();
      expect("artist playback advances",()->b.playing() && b.position()>start+1500 && center.requests==before+1);
      expect("artist detail remains accessible",()->detailReady(c,"旅人","暮色公路"));
      click("‹  返回");expect("artist back while playing",()->driveResult(c,"歌手 4","旅人"));
      click("专辑 4");expect("album search while playing",()->driveResult(c,"专辑 4","沿海日记"));
      click("沿海日记");
      try{
        expect("only active album song highlighted",()->albumHighlight(c) && firstArtistTrack() && center.requests==before+1);
      }catch(AssertionError failure){
        runOnMainSync(()->albumHighlightDiagnostic(c,before));
        throw failure;
      }finally{shot("search-detail-album-playing");}
    }finally{runOnMainSync(b::pausePlayback);}
  }
  boolean artistAlbumsPage(Cockpit c,boolean back){
    if(!c.manual || c.isShown() || !d.returnCar.isShown())return false;
    try{
      MusicSurface.Page p=c.surface.snapshot();
      // Page.albums() identifies the playlist library, not this artist tab.
      if(p.tabs() || p.editors!=0 || p.has("对话框") || p.back()==null || !p.has("旅人")
          || !p.has("歌曲") || !p.has("专辑"))return false;
      boolean album=false;
      for(MusicSurface.Entry e:p.items){
        if(!e.tap())continue;
        if("暮色公路".equals(e.title()))return false;
        if("沿海日记".equals(e.title()))album=true;
      }
      return album && (!back || c.surface.doAction(p.back(),android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK));
    }catch(ReflectiveOperationException ignored){return false;}
  }
  void artistAlbumsCheck(Cockpit c,int before)throws Exception{
    if(b.playing() || center.requests!=before)throw new AssertionError("artist navigation started playback or claimed source");
    click("专辑");
    expect("official artist albums: 旅人 / 沿海日记",()->artistAlbumsPage(c,false));
    shot("artist-albums");
    if(b.playing() || center.requests!=before)throw new AssertionError("artist albums started playback or claimed source");
    // System back in manual mode resumes the cockpit. Use the host's own back button first.
    expect("official artist back",()->artistAlbumsPage(c,true));
    expect("return to cockpit from official Drive artist results",()->{
      if(!c.manual || !d.returnCar.isShown() || !d.returnCar.isEnabled())return false;
      try{
        MusicSurface.Page p=c.surface.snapshot();
        // The manual full-width viewport can lay out artists in multiple columns.
        // Verify the row and category after the cockpit has restored its own viewport.
        if(p.search() && c.surface.hasQuery(p,"Drive"))return d.returnCar.performClick();
      }catch(ReflectiveOperationException ignored){}
      return false;
    });
    expect("Drive artist category retained",()->!c.manual && !c.returning && driveResult(c,"歌手 4","旅人"));
    if(b.playing() || center.requests!=before)throw new AssertionError("artist return started playback or claimed source");
  }
  String extraFixture="";
  void extendedCheck()throws Exception{
    expect("extended fixture ready",()->{
      b=OemBridge.live;
      return b!=null && (d=b.screen)!=null && b.controls!=null && d.cockpit!=null && d.cockpit.isShown()
          && d.host.hasWindowFocus() && center.registered && lookup(d.cockpit,"海岸线")!=null;
    });
    Cockpit c=d.cockpit;
    int before=center.requests;
    if(extraFixture.equals("host-timeline")){
      center.readLyricsOnClock=true;
      click("海岸线");
      expect("official player started",()->b.playing() && b.title.equals("海岸线"));
      expect("official live captions",()->b.liveLine.startsWith("测试字幕 B") && !b.queueBusy());
      try{
        expect("official playback, full timeline before final line",()->b.playing() && b.position()<54000 && b.lines.size()==30
            && center.lyric.contains("[00:58.000]测试字幕 B新版58") && center.clockLyric.equals(center.lyric));
      }finally{result.append("rows="+b.lines.size()+" published="+center.published+" snapshot="+center.lyric.length()+" pull="+center.clockLyric.length()+"\n");}
      runOnMainSync(()->c.open(1));
      expect("future lines present on lyrics page and media card",()->officialLyrics() && d.lastLine<28 && b.vehicleLyrics().equals(center.lyric));
      shot("host-timeline");
      expect("cover published",()->center.acceptedCover!=null);
      int cards=center.published;String line=b.liveLine;int at=d.lastLine;
      android.net.Uri image=center.cover();
      int queueSends=java.util.Collections.frequency(center.operations,31);
      java.util.concurrent.atomic.AtomicInteger resets=new java.util.concurrent.atomic.AtomicInteger();
      android.database.DataSetObserver observer=new android.database.DataSetObserver(){public void onChanged(){resets.incrementAndGet();}};
      runOnMainSync(()->d.lyrics.registerDataSetObserver(observer));
      try{expect("four real changes without new song cards",()->d.lastLine>=at+4 && !line.equals(b.liveLine) && center.clockLyric.equals(center.lyric));}
      finally{runOnMainSync(()->d.lyrics.unregisterDataSetObserver(observer));}
      int queues=java.util.Collections.frequency(center.operations,31)-queueSends;
      boolean stable=image!=null && image.equals(center.cover()) && image.equals(center.acceptedCover);
      result.append("30 lines, extra cards="+(center.published-cards)+", list resets="+resets.get()+", extra queues="+queues+", stable cover="+stable+"\n");
      if(queues!=0 || !stable)throw new AssertionError("caption republished queue or changed cover");
      if(resets.get()!=0)throw new AssertionError("lyric list recreated during playback");
      if(center.published!=cards)throw new AssertionError("whole card flashed");
      expect("only current line highlighted with adjacent lines visible",()->{
        int active=d.lastLine-d.lyricList.getFirstVisiblePosition();
        if(active<1 || active+1>=d.lyricList.getChildCount())return false;
        for(int i=0;i<d.lyricList.getChildCount();i++){
          View row=d.lyricList.getChildAt(i);
          if(!(row instanceof android.widget.TextView))return false;
          android.widget.TextView text=(android.widget.TextView)row;
          if(text.getCurrentTextColor()!=(i==active?Deck.INK:Deck.SOFT) || !b.lines.get(i+d.lyricList.getFirstVisiblePosition()).text.contentEquals(text.getText()))return false;
        }
        return true;
      });
      runOnMainSync(()->{b.controls.seekTo(32000);});
      expect("seek keeps future lines",()->d.lastLine>=16 && d.lastLine<25 && b.vehicleLyrics().contains("测试字幕 B新版58"));
      runOnMainSync(()->d.toggle());click("暮色公路");
      expect("new track replaces timeline",()->b.playing() && center.lyric.contains("测试字幕 A58") && !center.lyric.contains("测试字幕 B"));return;
    }
    if(extraFixture.equals("search-entry")){
      // The bottom navigation and title can be ready a frame before the icon.
      // Feed just that incomplete snapshot, then let the real Flutter tree take over.
      runOnMainSync(()->{
        MusicSurface.Page first=new MusicSurface.Page();
        for(String name:new String[]{"飞牛音乐","首页","媒体库","设置"})
          first.items.add(new MusicSurface.Entry(-1,0,name,new Rect(),false));
        MusicSurface.Page actual=c.current;
        try{
          c.current=first;
          if(c.mode!=Cockpit.HOME || !c.nav[2].performClick())throw new AssertionError("home search click");
          for(int i=0;i<10;i++)c.route(first,c.identify(first));
        }finally{c.current=actual;}
        if(c.goal!=Cockpit.SEARCH || c.steps!=0 || c.leaving!=0 || c.preview!=Cockpit.SEARCH)
          throw new AssertionError("missing icon lost search or sent a tap");
        // Simulate a delayed frame after dispatch, without sleeping or injecting
        // another click. Restore the initial state before the real navigation.
        long deadline=c.routeDeadline;
        try{
          c.leaving=Cockpit.HOME;c.routeDeadline=SystemClock.uptimeMillis()-1;
          c.sync();
          if(c.goal!=Cockpit.SEARCH || c.leaving!=Cockpit.HOME || c.preview!=Cockpit.SEARCH || c.steps!=0)
            throw new AssertionError("manual search lost before goal deadline");
        }catch(ReflectiveOperationException bad){throw new AssertionError(bad);}
        finally{c.leaving=0;c.routeDeadline=deadline;}
      });
      expect("one tap survives incomplete toolbar",()->c.mode==Cockpit.SEARCH && c.current.search() && c.goal==0
          && c.leaving==0 && c.steps==1 && c.query.hasFocus() && c.isShown());
      if(b.playing() || center.requests!=before)throw new AssertionError("search claimed playback");
      click("曲库");expect("return to library after early search",()->c.mode==Cockpit.LIB && c.goal==0 && c.leaving==0);
      expect("library toolbar stable",()->{
        try{
          MusicSurface.Page p=c.surface.snapshot();
          MusicSurface.Entry old=c.current.glass(),fresh=p.glass();
          if(old==null)old=c.current.action("搜索");
          if(fresh==null)fresh=p.action("搜索");
          return p.library() && old!=null && fresh!=null && old.id==fresh.id && old.rect.equals(fresh.rect) && old.label.equals(fresh.label);
        }catch(ReflectiveOperationException unavailable){return false;}
      });
      runOnMainSync(()->{
        if(!c.nav[2].performClick() || c.steps!=1 || c.leaving!=Cockpit.LIB || c.goal!=Cockpit.SEARCH)
          throw new AssertionError("ready search deferred until after drawing");
      });
      expect("library search ready",()->c.mode==Cockpit.SEARCH && c.current.search() && c.goal==0 && c.query.hasFocus());
      return;
    }
    if(extraFixture.equals("search-detail")){searchDetail(c,before);return;}
    if(extraFixture.equals("artist-play") || extraFixture.equals("artist-albums")){
      click("搜索");expect("search ready",()->c.mode==Cockpit.SEARCH && c.goal==0 && c.query.hasFocus());
      runOnMainSync(()->{c.query.setText("Drive");c.submit();});
      expect("search songs",()->driveResult(c,"单曲 16","海岸线"));
      click("歌手 4");expect("artist results",()->driveResult(c,"歌手 4","旅人"));click("旅人");
      expect("artist page",()->c.mode==Cockpit.DETAIL && lookup(c,"播放全部")!=null && lookup(c,"暮色公路")!=null);
      if(extraFixture.equals("artist-albums")){artistAlbumsCheck(c,before);return;}
      click("播放全部");
      try{
        expect("artist playback",()->firstArtistTrack() && b.position()>1500 && center.requests==before+1);
        shot("artist-play");
      }finally{
        runOnMainSync(()->result.append("artist playback "+b.title+" / "+b.artist+" / "+b.album+" playing="+b.playing()+" pos="+b.position()+" claims="+(center.requests-before)+"\n"));
        runOnMainSync(b::pausePlayback);
      }
      return;
    }
    if(extraFixture.equals("search-state")){
      click("搜索");expect("search ready, no voice button",()->c.mode==Cockpit.SEARCH && c.goal==0 && c.query.hasFocus() && lookup(c,"语音点歌")==null);
      Bitmap ref;try(java.io.InputStream stream=b.ctx.getAssets().open("zeekr-road.png")){BitmapFactory.Options opt=new BitmapFactory.Options();opt.inSampleSize=4;ref=BitmapFactory.decodeStream(stream,null,opt);}
      String[] visibleTitles={"暮色公路","海岸线","沿海日记","潮汐","北岸来信","山海之间"};
      // Observe the actual hierarchy at draw time. Keep validation separate from timing.
      long[] marks=new long[4];
      android.view.ViewTreeObserver.OnPreDrawListener observe=()->{
        if(marks[3]!=0 || c.searchState.status!=SearchState.Status.RESULTS)return true;
        long now=SystemClock.elapsedRealtime();
        ViewGroup slot=c.artSlots.get(lookup(c,"海岸线"));
        if(slot==null || !slot.getGlobalVisibleRect(new Rect()))return true;
        if(marks[0]==0)marks[0]=now;
        if(marks[1]==0 && fixtureArt(shownBitmap(slot.getChildAt(1)),ref))marks[1]=now;
        if(marks[2]==0 && marks[1]!=0 && fixtureArt(rowArtwork(c),ref))marks[2]=now;
        if(marks[2]!=0){
          for(String title:visibleTitles){
            ViewGroup s=c.artSlots.get(lookup(c,title));
            if(s==null || !(s.getTag() instanceof Bitmap) || shownBitmap(s.getChildAt(1))!=s.getTag())return true;
          }
          marks[3]=now;
        }
        return true;
      };
      runOnMainSync(()->{c.getViewTreeObserver().addOnPreDrawListener(observe);c.query.setText("Drive");c.submit();});
      try{
        expect("loading",()->lookup(c,"正在搜索…")!=null);
        boolean[] flash={false};
        expect("four totals from official search",()->{
          if(lookup(c,"暂无匹配结果，试试其他关键词")!=null)flash[0]=true;
          return lookup(c,"单曲 16")!=null && lookup(c,"专辑 4")!=null && lookup(c,"歌手 4")!=null && lookup(c,"歌单 4")!=null && lookup(c,"海岸线")!=null;
        });
        if(flash[0])throw new AssertionError("early empty state");
        // Confirming a matching preview changes a tag without necessarily invalidating the view.
        expect("matching search sleeve before playback",()->{observe.onPreDraw();return fixtureArt(rowArtwork(c),ref);});
        long[] hiddenSince={0};
        expect("search keyboard stays dismissed",()->{
          if(c.query.hasFocus() || (Build.VERSION.SDK_INT>=30 && (c.getRootWindowInsets()==null || c.getRootWindowInsets().isVisible(WindowInsets.Type.ime())))){
            hiddenSince[0]=0;return false;
          }
          long now=SystemClock.elapsedRealtime();
          if(hiddenSince[0]==0)hiddenSince[0]=now;
          return now-hiddenSince[0]>=1000;
        });
        expect("six confirmed search covers without duplicate layers",()->{
          observe.onPreDraw();
          for(String title:visibleTitles){
            ViewGroup slot=c.artSlots.get(lookup(c,title));
            if(slot==null || slot.getChildCount()!=2 || !(slot.getTag() instanceof Bitmap)
                || shownBitmap(slot.getChildAt(1))!=slot.getTag() || !fixtureArt((Bitmap)slot.getTag(),ref))return false;
          }
          return true;
        });
      }finally{
        runOnMainSync(()->c.getViewTreeObserver().removeOnPreDrawListener(observe));
        if(marks[0]!=0 && marks[3]!=0)result.append("covers previewMs="+(marks[1]-marks[0])+" stableMs="+(marks[2]-marks[0])+" sixMs="+(marks[3]-marks[0])+"\n");
        shot("search-results");
      }
      Bitmap first=rowArtwork(c);
      java.util.ArrayList<Long> times=new java.util.ArrayList<>();
      int[] missing={0};
      android.view.Window.OnFrameMetricsAvailableListener frames=(window,metrics,dropped)->{
        missing[0]+=dropped;
        long ns=metrics.getMetric(android.view.FrameMetrics.TOTAL_DURATION);
        if(ns>0)times.add(ns);
      };
      runOnMainSync(()->d.host.getWindow().addOnFrameMetricsAvailableListener(frames,b.main));
      try{
        for(int pass=0;pass<3;pass++){
          long lap=SystemClock.elapsedRealtime();
          for(String[] pair:new String[][]{{"专辑 4","沿海日记"},{"歌手 4","旅人"},{"歌单 4","沿海自驾"},{"单曲 16","海岸线"}}){
            click(pair[0]);expect("selected "+pair[0],()->lookup(c,pair[0])!=null && lookup(c,pair[0]).isSelected() && lookup(c,pair[1])!=null && c.searchState.status==SearchState.Status.RESULTS);
          }
          result.append("four switches ms=").append(SystemClock.elapsedRealtime()-lap).append('\n');
          expect("cache survives tab switch",()->rowArtwork(c)==first && fixtureArt(first,ref));
        }
      }finally{
        runOnMainSync(()->{
          d.host.getWindow().removeOnFrameMetricsAvailableListener(frames);
          java.util.Collections.sort(times);int size=times.size();
          if(size>0)result.append("category frames="+size+" median="+times.get(size/2)/1000000+"ms p95="+times.get((size-1)*95/100)/1000000+"ms missedCallbacks="+missing[0]+"\n");
        });
      }
      for(String term:new String[]{"NoMatch229","Fail229"}){
        runOnMainSync(()->{c.query.setText(term);c.submit();});
        expect("new query loading",()->lookup(c,"正在搜索…")!=null && lookup(c,"海岸线")==null);
        expect("terminal "+term,()->lookup(c,term.startsWith("No")?"暂无匹配结果，试试其他关键词":"搜索失败，请重试")!=null);
      }
      click("清空");expect("reset search",()->lookup(c,"输入关键词，搜索你的飞牛曲库")!=null);return;
    }
    if(extraFixture.equals("voice-background") || extraFixture.equals("session-probe")){
      click("歌单");click("沿海自驾");click("播放全部");
      expect("background test playlist ready",()->b.playing() && "暮色公路".equals(b.title) && b.position()>500 && center.queueCount==16 && !b.queueBusy());
      if(!getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME))
        throw new AssertionError("HOME rejected by system");
      // Distinguish focus transfer, Activity.onStop and continued playback without extending the timeout.
      String[] previous={""};long homeAt=SystemClock.elapsedRealtime();
      expect("launcher holds focus",()->{
        String observation="foreground="+b.foreground+" focus="+d.host.hasWindowFocus()+" playing="+b.playing();
        if(!previous[0].equals(observation)){
          result.append("HOME +").append(SystemClock.elapsedRealtime()-homeAt).append(" ms ").append(observation).append('\n');
          previous[0]=observation;
        }
        return !b.foreground && !d.host.hasWindowFocus() && b.playing();
      });
      result.append("background actions="+b.state.getActions()+" search="+b.can(ACTION_PLAY_FROM_SEARCH)+" queue="+b.can(ACTION_SKIP_TO_QUEUE_ITEM)+" mediaId="+b.can(ACTION_PLAY_FROM_MEDIA_ID)+"\n");
      if(extraFixture.equals("session-probe")){
        if(!android.os.Build.HARDWARE.matches("ranchu|goldfish") || b.queue.size()!=16 || !"灯塔".contentEquals(b.queue.get(9).getDescription().getTitle()) || !"旅人".equals(b.artist))throw new AssertionError("fixture only");
        result.append("initial queue="+b.sessionQueue.size()+" active="+b.state.getActiveQueueItemId()+"\n");
        for(int method=0;method<3;method++){
          final int index=method;
          String target=new String[]{"灯塔","晚霞","山海之间"}[method];
          String by=method==1?"旅人":"北岸乐队";
          runOnMainSync(()->{
            Bundle args=new Bundle();args.putString("android.intent.extra.title",target);args.putString("android.intent.extra.artist",by);
            if(index==0)b.controls.skipToQueueItem(9);
            else if(index==1)b.controls.playFromSearch(target,args);
            else b.controls.playFromMediaId("00000000-0000-0000-0000-0000000003ed",args);
          });
          long until=SystemClock.elapsedRealtime()+16000;
          expect("observe session method "+index,()->SystemClock.elapsedRealtime()>=until || (b.playing() && b.title.equals(target) && b.position()>600));
          runOnMainSync(()->result.append("method="+index+" expected="+target+" actual="+b.title+" artist="+b.artist+" current="+b.state.getActiveQueueItemId()+" playing="+b.playing()+" position="+b.position()+" foreground="+b.foreground+"\n"));
        }
        runOnMainSync(b::pausePlayback);return;
      }
      center.speak(0x2000002,new org.json.JSONObject());
      expect("background voice pause",()->center.answer.equals("已暂停") && b.state.getState()==STATE_PAUSED && !b.foreground);
      center.speak(0x2000001,new org.json.JSONObject());
      expect("background voice resume",()->center.answer.equals("正在播放") && b.playing() && !b.foreground);
      center.speak(0x2000004,new org.json.JSONObject());
      expect("background next from playlist",()->center.answer.equals("已切歌") && "海岸线".equals(b.title) && b.playing() && !b.foreground && center.title.equals(b.title));
      center.speak(0x10000002,new org.json.JSONObject());
      expect("background artist reply",()->center.answer.equals("歌手是北岸乐队") && !b.foreground);
      center.speak(0x2000008,new org.json.JSONObject());
      expect("background previous from playlist",()->center.answer.equals("已切歌") && "暮色公路".equals(b.title) && b.playing() && !b.foreground && center.title.equals(b.title));
      int claimed=center.requests;
      center.speak(0x4000008,new org.json.JSONObject().put("titleName","灯塔").put("artistName","北岸乐队"));
      expect("background specific track reply",()->!center.answer.isEmpty());
      result.append("background song reply="+center.answer+" actual="+b.title+" requests="+(center.requests-claimed)+"\n");
      if(!center.answer.equals("正在播放灯塔"))throw new AssertionError("target not confirmed: "+center.answer);
      expect("background target confirmed",()->b.playing() && b.title.equals("灯塔") && b.artist.equals("北岸乐队") && center.title.equals(b.title) && b.position()>500 && b.foreground && b.screen!=null && b.screen.host.hasWindowFocus());
      long at=b.position();
      expect("target advances without second claim",()->b.playing() && b.title.equals("灯塔") && b.position()>at+1500 && center.requests==claimed+1);
      runOnMainSync(b::pausePlayback);
    }else if(extraFixture.equals("voice-guards")){
      center.speak(0x4000020,new org.json.JSONObject().put("albumName","天际线").put("artistName","旅人").put("listFeedBack",false));
      expect("wrong album artist refused",()->center.answer.contains("不匹配") && center.requests==before && !b.playing());
      // This is a track title in the fixture, not a verified album. Never auto-play the single hit.
      center.speak(0x4000010,new org.json.JSONObject().put("albumName","灯塔").put("listFeedBack",false));
      expect("single uncertain hit requires choice",()->center.answer.equals("-10000") && center.requests==before && !b.playing());
      org.json.JSONObject data=new org.json.JSONObject(center.response.getString("searchResult")).getJSONObject("data");
      org.json.JSONArray rows=data.getJSONArray("mediaItems");
      if(rows.length()!=1 || !rows.getJSONObject(0).getString("songName").equals("灯塔") || !rows.getJSONObject(0).getString("albumName").isEmpty())throw new AssertionError("unverified album");
      runOnMainSync(()->c.query.setText("新搜索"));
      center.speak(0x4400000,new org.json.JSONObject().put("searchId",data.getString("searchId")).put("chosenContentId",rows.getJSONObject(0).getString("id")));
      expect("edited query invalidates result",()->center.answer.contains("失效") && center.requests==before && !b.playing());
    }else if(extraFixture.equals("voice-expiry")){
      center.speak(0x4000010,new org.json.JSONObject().put("albumName","天际线").put("listFeedBack",true));
      expect("candidate before expiry",()->center.answer.equals("-10000") && b.voiceBusy() && !b.playing());
      checkAlbum("天际线","北岸乐队",before);
      org.json.JSONObject data=new org.json.JSONObject(center.response.getString("searchResult")).getJSONObject("data");
      String id=data.getJSONArray("mediaItems").getJSONObject(0).getString("id");
      long began=SystemClock.elapsedRealtime();
      // Use the real expiry clock. Check that the same result page stays active on both sides of the deadline.
      expect("candidate still valid at 35 seconds",()->SystemClock.elapsedRealtime()-began>=35000 && b.voiceBusy() && c.query.getText().toString().equals("天际线"));
      expect("candidate expired after 60 seconds",()->SystemClock.elapsedRealtime()-began>=60500 && !b.voiceBusy() && c.mode==Cockpit.SEARCH && d.host.hasWindowFocus() && lookup(c,"海岸线")!=null);
      center.speak(0x4400000,new org.json.JSONObject().put("searchId",data.getString("searchId")).put("chosenContentId",id).put("userSelect",1));
      expect("expired choice cannot take source",()->center.answer.contains("失效") && !b.playing() && center.requests==before);
    }else if(extraFixture.equals("voice-chart")){
      center.speak(0x4000040,new org.json.JSONObject().put("searchQuery","沿海自驾").put("typeName","错误歌单").put("listFeedBack",true));
      // Also run with --playlist-delay 4. The creation button arrives before the playlist rows.
      expect("collection uses search query first",()->center.answer.equals("已打开歌单沿海自驾") && c.mode==Cockpit.DETAIL && center.requests==before && !b.playing());
      result.append("playlist browse confirmed without playback, source requests=").append(center.requests-before).append('\n');
      center.speak(0x4000080,new org.json.JSONObject().put("subTypeName","落日时分").put("typeName","不存在").put("listFeedBack",false));
      expect("local chart plays first track",()->center.answer.equals("正在播放暮色公路") && b.playing() && b.title.equals("暮色公路") && b.position()>500 && c.detail.equals("落日时分榜") && center.requests>before);
      expect("local chart queue published",()->!b.queueBusy() && center.queueCount==16 && b.queue.size()==16 && b.activeId()==b.queue.get(0).getQueueId());
      runOnMainSync(b::pausePlayback);
    }else if(extraFixture.equals("intent-controls")){
      // Start the same wait as the system entry while a tab transition is in progress.
      int[] xy=new int[2];int[] serial=new int[1];
      runOnMainSync(()->{
        c.go(Cockpit.SETS);
        c.nav[1].getLocationOnScreen(xy);
        xy[0]+=c.nav[1].getWidth()/2;xy[1]+=c.nav[1].getHeight()/2;
        serial[0]=++b.searchSerial;
        b.waitSearch("海岸线",new Bundle(),SystemClock.uptimeMillis()+4000,serial[0]);
      });
      long down=SystemClock.uptimeMillis();
      for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
        MotionEvent event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,xy[0],xy[1],0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try{sendPointerSync(event);}finally{event.recycle();}
      }
      expect("touch cancels delayed system play",()->SystemClock.uptimeMillis()>down+4200 && c.mode==Cockpit.LIB
          && c.goal==0 && b.searchSerial>serial[0] && !b.searching() && !b.playing() && center.requests==before);
      runOnMainSync(()->{
        c.go(Cockpit.HOME);
        b.waitSearch("海岸线",new Bundle(),SystemClock.uptimeMillis()+4000,++b.searchSerial);
        b.pausePlayback();
      });
      long pausedAt=SystemClock.uptimeMillis();
      expect("pause cancels delayed system play",()->SystemClock.uptimeMillis()>pausedAt+4200 && c.mode==Cockpit.HOME
          && c.goal==0 && !b.searching() && !b.playing() && center.requests==before);
      runOnMainSync(()->{
        c.go(Cockpit.LIB);
        long until=SystemClock.uptimeMillis()+12000;
        b.waitSearch("海岸线",new Bundle(),until,++b.searchSerial);
        b.waitSearch("暮色公路",new Bundle(),until,++b.searchSerial);
      });
      expect("latest system request wins",()->b.playing() && b.title.equals("暮色公路") && b.position()>1000 && center.requests==before+1);
      runOnMainSync(b::pausePlayback);
    }else if(extraFixture.equals("voice-album") || extraFixture.equals("voice-album-last")){
      center.speak(0x4000010,new org.json.JSONObject().put("albumName","天际线").put("listFeedBack",true));
      albumResponse("album response",c);
      checkAlbum("天际线","北岸乐队",before);
      center.speak(0x4000020,new org.json.JSONObject().put("artistName","旅人").put("albumName","沿海日记").put("listFeedBack",true));
      albumResponse("artist album response",c);
      checkAlbum("沿海日记","旅人",before);
      org.json.JSONObject data=new org.json.JSONObject(center.response.getString("searchResult")).getJSONObject("data");
      boolean last=extraFixture.equals("voice-album-last");
      String selectedTitle=last?"启程":"暮色公路";
      org.json.JSONObject picked=data.getJSONArray("mediaItems").getJSONObject(last?3:0);
      center.speak(0x4400000,new org.json.JSONObject().put("searchId",data.getString("searchId")).put("contentId",picked.getString("id")).put("userSelect",1));
      expect("explicit album result plays "+selectedTitle,()->b.playing() && b.title.equals(selectedTitle) && b.artist.equals("旅人") && center.answer.equals("正在播放"+selectedTitle) && b.state.getPosition()>500);
      runOnMainSync(b::pausePlayback);
    }else{
      int op=extraFixture.equals("voice-history")?0x4100000:extraFixture.equals("voice-favorites")?0x4000100:0x4000200;
      center.speak(op,new org.json.JSONObject());
      expect("collection response",()->!center.answer.isEmpty());
      result.append(extraFixture+" reply="+center.answer+" mode="+c.mode+" track="+b.title+"\n");
      if(op==0x4000200){
        if(b.playing() || center.requests!=before || !center.answer.contains("已下载"))throw new AssertionError("empty downloads not handled");
      }else{
        expect("collection first track confirmed",()->b.playing() && b.position()>500 && b.title.equals("暮色公路") && center.answer.equals("正在播放暮色公路"));
        runOnMainSync(b::pausePlayback);
      }
    }
    result.append(extraFixture+" passed\n");
  }
  void albumResponse(String name,Cockpit c)throws Exception{
    long start=SystemClock.elapsedRealtime();
    String[] last={""};
    expect(name,()->{
      if(c.mode==Cockpit.SEARCH)try{
        MusicSurface.Page p=c.surface.snapshot();
        StringBuilder frame=new StringBuilder().append(p.width).append('x').append(p.height).append(" list=").append(p.listOffset).append('/').append(p.listEnd);
        WindowInsets insets=c.getRootWindowInsets();
        if(Build.VERSION.SDK_INT>=30 && insets!=null)frame.append(" ime=").append(insets.getInsets(WindowInsets.Type.ime()).bottom);
        if(p.songList!=null)frame.append(" viewport=").append(p.songList.rect.toShortString());
        for(MusicSurface.Entry e:c.tracks(p))frame.append(' ').append(e.id).append('/').append(e.title()).append('@').append(e.rect.top).append('-').append(e.rect.bottom);
        if(!last[0].contentEquals(frame)){
          last[0]=frame.toString();result.append("album +").append(SystemClock.elapsedRealtime()-start).append(' ').append(frame).append('\n');
        }
      }catch(ReflectiveOperationException | RuntimeException ignored){}
      return !center.answer.isEmpty();
    });
  }
  void checkAlbum(String album,String artist,int before)throws Exception{
    if(!center.answer.equals("-10000") || center.requests!=before || b.playing()){
      runOnMainSync(()->{for(MusicSurface.Entry e:d.cockpit.tracks(d.cockpit.current))result.append(e.label.replace('\n','|')+"\n");});
      throw new AssertionError("album candidates: "+center.answer);
    }
    org.json.JSONArray songs=new org.json.JSONObject(center.response.getString("searchResult")).getJSONObject("data").getJSONArray("mediaItems");
    if(!album.equals(d.cockpit.submitted))throw new AssertionError("wrong album keyword");
    List<String> expected=album.equals("天际线")?Arrays.asList("海岸线","山海之间","灯塔","雾中的桥"):Arrays.asList("暮色公路","北岸来信","晚霞","启程");
    org.json.JSONArray ids=center.response.getJSONArray("contentIdList");
    result.append("album ").append(album).append(" ids=").append(ids.length()).append(" rows=");
    for(int i=0;i<songs.length();i++)result.append(songs.getJSONObject(i).getString("songName")).append(' ');
    result.append('\n');
    if(songs.length()!=expected.size() || ids.length()!=songs.length())throw new AssertionError("album size "+songs.length());
    for(int i=0;i<songs.length();i++)if(!ids.getString(i).equals(songs.getJSONObject(i).getString("id")))throw new AssertionError("album id order");
    for(int i=0;i<songs.length();i++){
      org.json.JSONObject row=songs.getJSONObject(i);
      if(!expected.get(i).equals(row.getString("songName")) || !artist.equals(row.getString("singerName")) || !row.getString("albumName").isEmpty())throw new AssertionError("wrong album candidate or invented album");
    }
    result.append("album verified "+album+" "+songs.length()+"\n");
  }
  void namedListCheck()throws Exception{
    expect("voice lists ready",()->{b=OemBridge.live;return b!=null && (d=b.screen)!=null && d.cockpit!=null && d.cockpit.isShown() && center.registered && lookup(d.cockpit,"海岸线")!=null;});
    click("海岸线");
    expect("initial voice track",()->b.playing() && b.title.equals("海岸线") && b.position()>800 && !b.queueBusy());
    center.other();expect("voice lists paused",()->b.state!=null && b.state.getState()==STATE_PAUSED);
    int before=center.requests;
    center.speak(0x4000080,new org.json.JSONObject().put("subTypeName","暮色公路").put("listFeedBack",false));
    expect("missing chart cannot play same named track",()->center.answer.contains("未找到指定歌单") && !b.playing() && center.requests==before);
    center.speak(0x4000001,new org.json.JSONObject().put("playlistName","暮色公路").put("listFeedBack",false));
    expect("song with requested playlist name cannot play",()->center.answer.contains("未找到指定歌单") && !b.playing() && center.requests==before);
    center.speak(0x4200000,new org.json.JSONObject().put("subFeature","playlist").put("searchQuery","沿海自驾").put("listFeedBack",true));
    expect("named playlist browse stays paused",()->center.answer.equals("已打开歌单沿海自驾") && d.cockpit.mode==Cockpit.DETAIL && !b.playing() && center.requests==before);
    center.deny=true;
    center.speak(0x4000001,new org.json.JSONObject().put("playlistName","沿海自驾").put("listFeedBack",false));
    expect("named playlist refused",()->center.answer.contains("未确认切换") && center.requests>before && !b.playing() && b.title.equals("海岸线"));
    center.deny=false;
    center.speak(0x4000001,new org.json.JSONObject().put("playlistName","沿海自驾").put("searchQuery","海岸线").put("listFeedBack",false));
    expect("named playlist track and reply",()->center.answer.equals("正在播放暮色公路") && b.playing() && b.title.equals("暮色公路") && b.position()>500);
    expect("named playlist playback confirmed",()->!b.queueBusy() && b.playing() && b.title.equals("暮色公路") && center.queueCount==16 && b.queue.size()==16 && b.activeId()==b.queue.get(0).getQueueId());
    result.append("queue confirmed native="+b.queue.size()+" published="+center.queueCount+" active="+b.activeId()+"\n");
  }
  void focusCheck()throws Exception{
    expect("navigation fixture ready",()->{b=OemBridge.live;return b!=null && (d=b.screen)!=null && d.cockpit!=null && d.cockpit.isShown() && lookup(d.cockpit,"暮色公路")!=null;});
    click("暮色公路");
    expect("playing before navigation",()->b.playing() && b.title.equals("暮色公路") && b.position()>800 && !b.queueBusy());
    android.media.AudioManager manager=(android.media.AudioManager)b.ctx.getSystemService(Context.AUDIO_SERVICE);
    for(boolean manual:new boolean[]{false,true}){
      android.media.AudioFocusRequest prompt=new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setOnAudioFocusChangeListener(change->result.append("prompt focus="+change+"\n"),b.main).build();
      if(manager.requestAudioFocus(prompt)!=android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED)throw new AssertionError("prompt focus refused");
      try{
        long start=SystemClock.elapsedRealtime();
        expect("navigation window",()->SystemClock.elapsedRealtime()-start>1300);
        result.append("playing during prompt="+b.playing()+"\n");
        if(manual){runOnMainSync(()->b.controls.pause());expect("manual pause during guidance",()->!b.playing());}
      }finally{manager.abandonAudioFocusRequest(prompt);}
      long end=SystemClock.elapsedRealtime();
      expect("after guidance manual="+manual,()->SystemClock.elapsedRealtime()-end>2000 && b.playing()!=manual && b.title.equals("暮色公路"));
    }
  }
  void modeCheck()throws Exception{
    expect("ready for playlist mode",()->{b=OemBridge.live;return b!=null && (d=b.screen)!=null && d.cockpit!=null && d.cockpit.isShown() && lookup(d.cockpit,"暮色公路")!=null;});
    click("歌单");click("沿海自驾");click("播放全部");
    expect("playlist active",()->b.playing() && b.position()>500);
    expect("host queue published",()->!b.queueBusy() && b.queue.size()==16 && center.queueCount==16 && b.modeIndex()>=0);
    result.append("session="+b.sessionQueue.size()+" native="+b.queue.size()+" initial="+b.modeIndex()+"\n");
    if(b.modeIndex()!=0){center.widget(46,0,0,"");expect("initial list loop",()->center.widgetCode==200 && b.modeIndex()==0 && !b.queueBusy() && b.queue.size()==16);}
    String list=center.text(30);
    String[] names={"暮色公路","海岸线","沿海日记","潮汐","北岸来信","山海之间","余晖","风的去向","晚霞","灯塔","渡口","夜行列车","启程","雾中的桥","清晨","海风"};
    for(int i=0;i<names.length;i++)if(!names[i].contentEquals(b.queue.get(i).getDescription().getTitle()))throw new AssertionError("queue order "+i);
    runOnMainSync(()->d.cockpit.open(2));
    expect("car queue visible",()->d.full && d.list.getCount()==16 && !d.cockpit.manual);
    String initialTrack=b.id;
    runOnMainSync(()->{
      b.select(b.queue.get(15));
      b.search("暂停播放",null);
    });
    expect("pause cancels pending native selection",()->!b.queueBusy() && !b.playing() && initialTrack.equals(b.id));
    center.widget(47,0,6,list+":15");
    expect("widget plays last native track",()->center.widgetCode==200 && b.title.equals("海风") && b.playing() && !b.queueBusy());
    if(center.number(8)!=15 || !center.text(24).equals(list+":15"))throw new AssertionError("queue identity changed");
    runOnMainSync(()->d.list.performItemClick(null,1,1));
    expect("car returns to second track",()->!b.queueBusy() && b.title.equals("海岸线") && b.playing() && center.title.equals(b.title));
    center.widget(46,0,1,"");expect("native widget repeat one",()->center.widgetCode==200 && b.modeIndex()==1 && "单曲循环".contentEquals(d.mode.getContentDescription()) && !b.queueBusy());
    if(center.number(18)!=1)throw new AssertionError("widget mode reporting");
    center.speak(0x2000400,new org.json.JSONObject().put("modeType",2));
    expect("native EVA shuffle",()->center.answer.equals("已随机播放") && b.modeIndex()==2 && b.queue.size()==16 && !b.queueBusy());
    center.widget(47,0,6,list+":15");expect("old queue rejected after shuffle",()->center.widgetCode==400 && b.title.equals("海岸线"));
    expect("four controls without voice, play centered",()->d.controls.getChildCount()==4 && lookup(d.controls,"语音")==null
        && d.mode.isShown() && d.mode.getWidth()>0 && Math.abs(d.play.getLeft()+d.play.getRight()-d.controls.getWidth())<=3
        && "随机播放".contentEquals(d.mode.getContentDescription()));
    // Drop only the cache. The live sheet still starts in shuffle.
    runOnMainSync(()->{b.nativeQueue.mode=-1;d.render();});
    expect("unknown mode remains actionable",()->d.mode.isEnabled() && "切换播放模式".contentEquals(d.mode.getContentDescription()));
    String[] labels={"列表循环","单曲循环","随机播放","顺序播放"};
    for(int next:new int[]{3,0,1,2}){
      int[] xy=new int[2];
      runOnMainSync(()->{d.mode.getLocationOnScreen(xy);xy[0]+=d.mode.getWidth()/2;xy[1]+=d.mode.getHeight()/2;});
      long down=SystemClock.uptimeMillis();
      for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
        MotionEvent ev=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,xy[0],xy[1],0);
        ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try{sendPointerSync(ev);}finally{ev.recycle();}
      }
      expect("one tap confirmed "+labels[next],()->d.menu==null && !b.queueBusy() && b.modeIndex()==next
          && labels[next].contentEquals(d.mode.getContentDescription()) && b.queue.size()==16);
      if(center.number(18)!=(next==3?0:next))throw new AssertionError("vehicle mode "+next);
      shot("mode-"+next);
    }
    center.widget(46,0,0,"");expect("native list loop restored",()->center.widgetCode==200 && b.modeIndex()==0 && !b.queueBusy());
    runOnMainSync(()->d.toggle());
    expect("playlist still active after controls",()->d.cockpit.isShown() && d.cockpit.mode==Cockpit.DETAIL && !d.cockpit.manual && lookup(d.cockpit,"播放全部")!=null);
    click("曲库");expect("navigation still works",()->d.cockpit.mode==Cockpit.LIB && d.cockpit.goal==0);
    runOnMainSync(()->b.controls.pause());
  }
  void protocolCheck()throws Exception{
    expect("protocol session and queue",()->center.registered && center.queueCount==2 && center.title.equals("暮色公路") && b.playing());
    expect("vehicle receives lyrics during playback",()->b.playing() && center.lyric.contains("第一段"));
    String list=center.text(30);
    if(center.number(8)!=0 || !center.text(24).equals(list+":0") || center.number(47)!=7 || center.number(48)!=1)throw new AssertionError("session mapping");
    center.widget(47,0,6,"stale");expect("unknown queue item rejected",()->center.widgetCode==400 && selected==-1);
    center.widget(47,0,5,list+":1");expect("wrong source rejected",()->center.widgetCode==400 && selected==-1);
    center.widget(47,0,6,list+":1");expect("widget selects queue item",()->center.widgetCode==200 && selected==2 && center.title.equals("海岸线"));
    if(center.number(8)!=1 || !center.text(24).equals(list+":1") || !center.lyric.isEmpty())throw new AssertionError("queue change");
    center.widget(46,0,1,"");expect("widget repeat one",()->center.widgetCode==200 && b.repeat==1);
    if(center.number(18)!=1)throw new AssertionError("mode field");
    center.speak(0x2000010,new org.json.JSONObject());expect("heart added",()->center.answer.equals("已收藏") && b.liked);
    if(center.number(21)!=1)throw new AssertionError("heart field");
    center.speak(0x2000020,new org.json.JSONObject());expect("heart removed",()->center.answer.equals("已取消收藏") && !b.liked);
    if(!center.legacy(17,6,"") || center.legacy(17,5,"") || !center.legacy(21,6,list+":0"))throw new AssertionError("legacy callbacks");
    expect("legacy queue selection",()->selected==1 && center.title.equals("暮色公路"));
    center.legacy(15,6,"yes");expect("legacy favorite",()->b.liked);
    center.legacy(32,6,"no");expect("legacy unfavorite",()->!b.liked);
    center.speak(0x2000004,new org.json.JSONObject());expect("next reaches player",()->next);
    center.speak(0x2000008,new org.json.JSONObject());expect("previous reaches player",()->previous);
    java.util.concurrent.FutureTask<Void> lateError=new java.util.concurrent.FutureTask<>(()->HealthChecks.run(b),null);
    runOnMainSync(lateError);lateError.get();
    result.append("delayed error, pause, buffering guards OK\n");
    runOnMainSync(()->{b.network.online=true;b.network.changed(false);session.setPlaybackState(new PlaybackStateCompat.Builder().setActions(ACTION_PLAY).setState(STATE_ERROR,42000,0).build());});
    expect("network interruption armed",()->b.network.interrupted);
    runOnMainSync(()->b.network.changed(true));expect("owned track resumes",()->resumed && b.playing());
    runOnMainSync(()->{b.network.changed(false);state(false);});
    expect("manual pause cancels resume",()->!b.playing() && b.network.track.isEmpty());
    center.other();expect("session still paused",()->!b.playing());
    int count=center.requests;runOnMainSync(()->state(true));
    expect("late playback does not steal source",()->paused && !b.playing() && center.requests==count);
    center.deny=true;
    runOnMainSync(()->{resumed=false;next=false;previous=false;selected=-1;seek=-1;});
    center.widget(43,0,0,"");
    expect("refused widget next",()->center.widgetCode==400 && !next && !b.playing());
    if(center.legacy(4,6,""))throw new AssertionError("stale legacy previous accepted");
    if(center.requests!=count || previous || next)throw new AssertionError("stale command reclaimed source");
    result.append("lost source blocks legacy and widget skips without reclaim OK\n");
    int afterLegacy=center.requests;
    runOnMainSync(()->b.select(b.queue.get(1)));
    expect("queue tap requests source",()->center.requests>afterLegacy && b.status.contains("未授予"));
    int afterQueue=center.requests;
    runOnMainSync(()->b.search("继续播放",null));
    expect("local voice requests source",()->center.requests>afterQueue && b.status.contains("未授予"));
    center.speak(0x4001000,new org.json.JSONObject());
    expect("denied controls never reach session",()->center.answer.contains("未确认切换") && !resumed && !next && !previous && selected==-1 && seek==-1 && !b.playing());
    center.deny=false;
    if(!center.legacy(1,6,""))throw new AssertionError("legacy play not received");
    expect("legacy play after source grant",()->resumed && b.playing() && center.owner.equals("com.trim.music"));
    runOnMainSync(()->session.setPlaybackState(new PlaybackStateCompat.Builder().setActions(ACTION_PAUSE|ACTION_PLAY).setState(STATE_BUFFERING,42000,0).build()));
    expect("buffering offers pause",()->b.state.getState()==STATE_BUFFERING && b.pauseAvailable());
    int firstPause=pauses;
    runOnMainSync(()->{dropPause=true;d.play.performClick();});
    expect("unacknowledged pause retried",()->pauses==firstPause+2 && b.state.getState()==STATE_PAUSED);
    runOnMainSync(()->state(true));expect("resume after pause acknowledgement",b::playing);
    int priorPauses=pauses;
    runOnMainSync(()->{dropPause=true;b.pausePlayback();b.search("继续播放",null);});
    long resumedAt=SystemClock.elapsedRealtime();
    expect("new play cancels pause retry",()->SystemClock.elapsedRealtime()-resumedAt>1500 && b.playing() && pauses==priorPauses+1);
    center.legacy(2,6,"");expect("legacy pause after grant",()->!b.playing());
    registrationCheck();
  }
  void registrationCheck()throws Exception{
    for(String scenario:new String[]{"granted","denied","pause","timeout"}){
      com.cvencent.fnmusic.zeekr.car.media.MockCenter delayed=new com.cvencent.fnmusic.zeekr.car.media.MockCenter();
      delayed.holdRegistration=true;delayed.deny=scenario.equals("denied");
      List<String> outcomes=new CopyOnWriteArrayList<>();
      runOnMainSync(()->{delayed.install();resumed=false;b.bind(this,session);});
      expect("registration held "+scenario,()->delayed.waitingGrant!=null && !b.playing());
      runOnMainSync(()->{
        b.beforePlay(()->{outcomes.add("play");b.controls.play();},outcomes::add);
        if(scenario.equals("pause"))b.search("暂停播放",null);
      });
      if(outcomes.contains("play"))throw new AssertionError("playback bypassed pending registration");
      if(scenario.equals("timeout"))expect("registration times out safely",()->outcomes.size()==1 && !resumed);
      delayed.releaseRegistration();
      expect("registration completed "+scenario,()->delayed.registered && outcomes.size()==1);
      if(scenario.equals("granted")){
        expect("deferred playback after grant",()->resumed && b.playing() && delayed.requests==1 && outcomes.get(0).equals("play"));
        runOnMainSync(()->b.controls.pause());expect("stop deferred playback",()->!b.playing());
      }else if(resumed || b.playing() || outcomes.contains("play") || delayed.requests!=(delayed.deny?1:0)){
        throw new AssertionError("late source claim or playback "+scenario+" "+outcomes+" requests="+delayed.requests);
      }
    }
    com.cvencent.fnmusic.zeekr.car.media.MockCenter retry=new com.cvencent.fnmusic.zeekr.car.media.MockCenter();
    retry.missedCallbacks=2;
    runOnMainSync(()->{retry.install();resumed=false;b.bind(this,session);});
    expect("waiting for first registration",()->retry.registrations==1);
    List<Boolean> attempts=new CopyOnWriteArrayList<>();
    runOnMainSync(()->b.beforePlay(()->{attempts.add(true);b.controls.play();},e->attempts.add(false)));
    expect("initial playback expires",()->attempts.equals(Collections.singletonList(false)));
    expect("third registration succeeds without taking source",()->retry.registered && retry.registrations==3 && retry.requests==0 && !b.playing());
    if(!retry.staleGrantIgnored() || resumed)throw new AssertionError("expired registration reused");
    retry.refuseType=true;
    runOnMainSync(()->b.beforePlay(()->{attempts.add(true);b.controls.play();},e->attempts.add(false)));
    expect("source type refusal prevents playback",()->attempts.equals(Arrays.asList(false,false)) && !b.playing() && retry.published==0);
    retry.refuseType=false;
    runOnMainSync(()->b.search("继续播放",null));
    expect("fresh play after registration retry",()->retry.requests==2 && retry.published>0 && b.playing());
    runOnMainSync(b::pausePlayback);expect("pause after registration retry",()->!b.playing());
    result.append("delayed registration scenarios OK\n");
  }
  final com.cvencent.fnmusic.zeekr.car.media.MockCenter center=new com.cvencent.fnmusic.zeekr.car.media.MockCenter();
  boolean widgetStart;
  void coldCheck()throws Exception{
    expect("real FN home in foreground",()->{b=OemBridge.live;return b!=null && (d=b.screen)!=null && d.cockpit!=null && center.registered && d.cockpit.readyForVoice() && d.cockpit.mode==Cockpit.HOME && lookup(d.cockpit,"暮色公路")!=null && SystemClock.uptimeMillis()>d.cockpit.homeDrawnAt+450;});
    Cockpit c=d.cockpit;
    result.append("initial title="+b.title+" queue="+b.queue.size()+" enabled="+c.play.isEnabled()+"\n");
    String first=c.tracks(c.current).get(0).title();
    if(!c.play.isEnabled() || b.playing() || center.requests!=0 || !b.title.isEmpty())throw new AssertionError("requires idle account with no track");
    if(!center.select(6))throw new AssertionError("no selection reply");
    expect("empty player accepts source",()->center.published>0 && center.title.equals("飞牛音乐") && !b.playing());
    if(widgetStart)center.widget(41,0,0,"");else runOnMainSync(()->c.play.performClick());
    expect("real player starts from empty session",()->b.playing() && b.position()>500 && center.title.equals(b.title) && first.equals(b.title) && (!widgetStart || center.widgetCode==200));
    result.append("real first song="+b.title+"\n");
    long pos=b.position();expect("real playback advances",()->b.position()>pos+1500);
    runOnMainSync(b::pausePlayback);expect("pause after cold start",()->!b.pauseAvailable());
    center.other();center.deny=true;
    expect("other source observed",()->b.playbackReport().contains("切换到其他"));
    runOnMainSync(()->c.play.performClick());
    expect("denial visible to driver",()->!b.playing() && b.playHint().contains("切到飞牛音源"));
    int requests=center.requests;
    runOnMainSync(b::toggleCarMode);
    expect("standard mode detaches",()->b.standardMode() && center.operations.contains(5) && d.host.hasWindowFocus());
    runOnMainSync(()->c.play.performClick());
    expect("real player works independently",()->b.playing() && center.requests==requests && b.position()>pos+2000);
    runOnMainSync(b::pausePlayback);expect("local pause",()->!b.playing());
    center.deny=false;center.registered=false;
    runOnMainSync(b::switchSource);
    expect("restore link without restart",()->!b.standardMode() && center.registered && center.requests>requests && center.owner.equals("com.trim.music") && !b.playing());
    result.append((widgetStart?"cold-widget":"cold-play")+" passed\n");
  }
  void centerCheck() throws Exception {
    expect("mock center, recovery, voice and real library",()->{b=OemBridge.live;return b!=null && (d=b.screen)!=null && d.cockpit!=null && d.cockpit.isShown() && center.registered && center.recovered && lookup(d.cockpit,"暮色公路")!=null;});
    if(center.requests!=0)throw new AssertionError("cold idle registration stole focus");
    center.deny=true;click("暮色公路");
    expect("local tap waits for source grant",()->center.requests==1 && b.status.contains("未授予") && !b.playing() && !center.owner.equals("com.trim.music"));
    center.deny=false;click("暮色公路");
    expect("local tap claims source, real HLS, vehicle LRC",()->b.playing() && center.title.equals("暮色公路") && center.lyric.contains("测试字幕 A") && center.lyric.startsWith("["));
    if(!center.operations.toString().contains("6, 9, 7"))throw new AssertionError(center.operations.toString());
    result.append("vehicle transaction count="+center.operations.size()+"\n");
    int count=center.published;
    if(center.select(5) || !center.select(6))throw new AssertionError("source selection response");
    expect("reselection publishes even when playing",()->center.published>count && b.playing());
    if(center.number(11)!=1 || center.number(47)!=7 || center.number(48)!=1 || center.number(44)==0 || center.text(30).isEmpty())throw new AssertionError("playback info");
    byte[] png=android.util.Base64.decode(center.text(26),android.util.Base64.DEFAULT);
    Bitmap icon=BitmapFactory.decodeByteArray(png,0,png.length);
    if(icon==null || icon.getWidth()!=96 || icon.getHeight()!=96)throw new AssertionError("source icon");icon.recycle();
    result.append("queue index="+center.number(8)+" active="+b.state.getActiveQueueItemId()+" count="+center.queueCount+"\n");
    if(center.number(8)>=0 && !center.text(24).equals(center.text(30)+":"+center.number(8)))throw new AssertionError("queue ID mismatch");
    center.widget(42,1,0,"");expect("secondary screen rejected",()->center.widgetCode==400 && b.playing());
    center.widget(42,0,0,"");expect("main widget pause",()->center.widgetCode==200 && center.widgetMethod.equals("playCtrlPauseV2") && !b.playing());
    center.widget(41,0,0,"");expect("main widget play",()->center.widgetCode==200 && center.widgetMethod.equals("playCtrlPlayV2") && b.playing());
    NotificationManager notifications=(NotificationManager)b.ctx.getSystemService(Context.NOTIFICATION_SERVICE);
    expect("playback notification present",()->{
      for(android.service.notification.StatusBarNotification n:notifications.getActiveNotifications())
        if("com.trim.fn_music.playback".equals(n.getNotification().getChannelId()))return true;
      return false;
    });
    boolean inspected=false;
    for(android.service.notification.StatusBarNotification notification:notifications.getActiveNotifications()){
      Notification n=notification.getNotification();if(!"com.trim.fn_music.playback".equals(n.getChannelId()))continue;
      if(n.fullScreenIntent!=null || n.sound!=null || n.vibrate!=null || n.priority>Notification.PRIORITY_LOW)throw new AssertionError("intrusive playback notification");
      if(n.actions!=null)for(Notification.Action a:n.actions)if(a.title.toString().matches("(?i)previous|next|pause|play|pass|stop"))throw new AssertionError("English playback notification");
      inspected=true;result.append("quiet playback notification OK\n");
    }
    if(!inspected)throw new AssertionError("playback notification missing during inspection");
    center.speak(0x4020000,new org.json.JSONObject().put("mediaCtrl","45"));
    expect("seek to second 45",()->center.answer.contains("已调整") && b.position()>=43500 && b.position()<53000);
    center.speak(0x4002000,new org.json.JSONObject().put("mediaCtrl","20"));
    expect("fast forward twenty seconds",()->center.answer.contains("已调整") && b.position()>=63500 && b.position()<77000);
    center.speak(0x4004000,new org.json.JSONObject().put("mediaCtrl","30"));
    expect("rewind thirty seconds",()->center.answer.contains("已调整") && b.position()>=33000 && b.position()<50000);
    // The HLS fixture has 10 s segments. A provisional seek position can snap back
    // to the start of a segment. Require playback to advance past the target first.
    long rewindReported=SystemClock.elapsedRealtime();
    expect("playback advances after rewind",()->b.playing() && SystemClock.elapsedRealtime()-rewindReported>2000 && b.position()>=36500 && b.position()<49000);
    result.append("before source loss ms="+b.position()+"\n");
    center.other();
    // A seek may still emit BUFFERING and a final position update. Sample only a settled pause.
    long[] pause={-1,0};
    expect("pause before refused replay",()->{
      if(b.state==null || b.state.getState()!=STATE_PAUSED){pause[0]=-1;return false;}
      long now=SystemClock.elapsedRealtime(),position=b.position();
      if(position!=pause[0]){pause[0]=position;pause[1]=now;return false;}
      // The official player reports its actual HLS segment offset on pause, while
      // the earlier playing position was extrapolated. Test refusal against the
      // measured pause, independently of the seek target checked above.
      return now-pause[1]>=1000 && position>=30000 && position<50000;
    });
    center.deny=true;long stoppedAt=pause[0];int deniedBefore=center.requests;
    result.append("refused replay baseline ms="+stoppedAt+" requests="+deniedBefore+"\n");
    center.speak(0x4001000,new org.json.JSONObject());
    expect("denied replay leaves song paused at same position",()->center.requests>deniedBefore && center.answer.contains("未确认切换") && b.state!=null && b.state.getState()==STATE_PAUSED && Math.abs(b.position()-stoppedAt)<1000 && center.owner.equals("another.app"));
    long refusedAt=SystemClock.elapsedRealtime();
    expect("refused replay remains paused",()->SystemClock.elapsedRealtime()-refusedAt>=1200 && b.state!=null && b.state.getState()==STATE_PAUSED && Math.abs(b.position()-stoppedAt)<1000 && center.owner.equals("another.app"));
    result.append("after refusal ms="+b.position()+"\n");
    center.deny=false;
    center.speak(0x4001000,new org.json.JSONObject());expect("replay from start",()->center.answer.contains("已调整") && b.position()<8500 && b.playing() && center.owner.equals("com.trim.music"));
    center.speak(0x10000001,new org.json.JSONObject());expect("ask song",()->center.answer.contains("暮色公路"));
    center.speak(0x10000002,new org.json.JSONObject());expect("ask singer",()->center.answer.contains("旅人"));
    center.speak(0x2000002,new org.json.JSONObject());expect("pause acknowledged",()->!b.playing() && center.answer.contains("暂停"));
    center.speak(0x4000001,new org.json.JSONObject());expect("plain play acknowledged",()->b.playing() && center.answer.contains("正在播放"));
    for(int i=0;i<3;i++){
      center.speak(0x2000002,new org.json.JSONObject());
      expect("repeat pause "+i,()->b.state.getState()==STATE_PAUSED && center.answer.contains("暂停"));
      long at=b.state.getPosition();
      center.speak(0x4000001,new org.json.JSONObject());
      expect("repeat play "+i,()->b.playing() && !b.loading() && center.answer.contains("正在播放") && b.state.getPosition()>at+500);
    }
    center.other();expect("other source pauses FN",()->!b.playing());
    center.deny=true;int before=center.requests;
    center.select(6);expect("source refusal handled",()->center.requests>before && !b.playing() && b.status.contains("未授予"));
    center.deny=false;center.select(6);expect("source retry resumes",()->b.playing() && center.owner.equals("com.trim.music"));
    result.append("session actions="+b.state.getActions()+" queue="+b.queue.size()+" mode="+b.repeat+" shuffle="+b.shuffle+" rating="+b.ratingStyle()+"\n");
    center.speak(0x4000004,new org.json.JSONObject().put("artistName","旅人").put("listFeedBack",true));
    expect("EVA candidate list without autoplay",()->center.answer.equals("-10000") && b.title.equals("暮色公路"));
    org.json.JSONObject data=new org.json.JSONObject(center.response.getString("searchResult")).getJSONObject("data");
    org.json.JSONArray songs=data.getJSONArray("mediaItems");
    if(songs.length()<2 || songs.length()!=center.response.getJSONArray("contentIdList").length())throw new AssertionError(data.toString());
    String chosen=songs.getJSONObject(1).getString("id"),expected=songs.getJSONObject(1).getString("songName");
    if(!chosen.equals(center.response.getJSONArray("contentIdList").getString(1)) || !songs.getJSONObject(1).getString("singerName").equals("旅人"))throw new AssertionError(data.toString());
    center.speak(0x4400000,new org.json.JSONObject().put("chosenContentId",chosen).put("searchId","expired").put("userSelect",1));
    expect("mismatched search rejected",()->center.answer.contains("失效") && b.title.equals("暮色公路"));
    center.speak(0x4400000,new org.json.JSONObject().put("contentIdList",new org.json.JSONArray().put(chosen)).put("searchId",data.getString("searchId")).put("userSelect",1));
    expect("EVA second result verified",()->b.playing() && expected.equals(b.title) && center.answer.equals("正在播放"+expected) && chosen.equals(center.response.optString("chosenContentId")));
    center.speak(0x4400000,new org.json.JSONObject().put("chosenContentId",chosen).put("userSelect",1));
    expect("replayed result rejected",()->center.answer.contains("失效") && expected.equals(b.title));
    center.speak(0x4000008,new org.json.JSONObject().put("titleName","海岸线").put("artistName","北岸乐队"));
    expect("EVA artist and title through host",()->b.playing() && b.title.equals("海岸线") && center.answer.contains("海岸线") && center.lyric.contains("测试字幕 B") && !center.lyric.contains("测试字幕 A"));
    getUiAutomation().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
    expect("vehicle lyrics on launcher",()->!b.foreground && b.playing() && center.lyric.contains("测试字幕 B"));
    String line=b.liveLine;
    expect("new line while background",()->!b.foreground && !line.equals(b.liveLine) && !b.liveLine.isEmpty() && center.lyric.contains(b.liveLine));
    center.speak(0x2000002,new org.json.JSONObject());expect("background pause",()->!b.foreground && !b.playing());
    center.speak(0x2000001,new org.json.JSONObject());expect("background resume",()->!b.foreground && b.playing() && center.lyric.contains("测试字幕 B"));
    int priorMode=b.modeIndex();
    center.speak(0x2000400,new org.json.JSONObject().put("modeType",1));
    expect("background mode refuses unverified change",()->center.answer.contains("前台") && b.modeIndex()==priorMode && !b.foreground);
    center.speak(0x2000010,new org.json.JSONObject());expect("official favorite applied",()->center.answer.equals("已收藏") && Boolean.TRUE.equals(b.favorite()));
    center.speak(0x2000020,new org.json.JSONObject());expect("official heart removed",()->center.answer.equals("已取消收藏") && Boolean.FALSE.equals(b.favorite()));
    runOnMainSync(()->b.controls.pause());
  }
  public void onCreate(Bundle args) {
    super.onCreate(args);
    settingsTest=args!=null && "settings-entry".equals(args.getString("fixture"));
    fixture=args!=null && "local-library".equals(args.getString("fixture"));
    dockTest=args!=null && "dock".equals(args.getString("fixture"));
    centerTest=args!=null && "center".equals(args.getString("fixture"));
    protocolTest=args!=null && "protocol".equals(args.getString("fixture"));
    modeTest=args!=null && "mode".equals(args.getString("fixture"));
    focusTest=args!=null && "focus".equals(args.getString("fixture"));
    voiceListTest=args!=null && "voice-list".equals(args.getString("fixture"));
    String key=args==null?"":args.getString("fixture","");
    if(key.matches("host-timeline|search-entry|search-state|search-detail|artist-play|artist-albums|intent-controls|voice-album|voice-album-last|voice-history|voice-favorites|voice-downloads|voice-guards|voice-expiry|voice-chart|voice-background|session-probe"))extraFixture=key;
    originalTest=key.matches("original-wide|wide-controls|wide-compare|wide-source|wide-actions|wide-voice|wide-queue|wide-continuous|wide-settings|stream");
    if(originalTest || key.equals("split-safe"))playerCase=key;
    if(key.matches("player-tabs|system-lyrics|card-refresh|loading|voice-resume|wake-retry|source-(all|recovery|manual|delayed|stuck|late|silent|slow|restore|race|cancel|denied|twice|return|replay|type|card|blocked|lost|expired|stall)")){protocolTest=true;playerCase=key;}
    if(key.equals("source-start")){protocolTest=true;sourceTest=true;}
    if(key.equals("cold-play") || key.equals("cold-widget")){centerTest=true;coldTest=true;widgetStart=key.equals("cold-widget");}
    if(key.equals("widget-series")){protocolTest=true;repeatWidget=true;}
    center.recordCover=key.equals("card-refresh") || key.equals("host-timeline");
    if(centerTest || protocolTest || modeTest || voiceListTest || !extraFixture.isEmpty() || key.matches("wide-source|wide-actions|wide-voice|wide-queue|wide-continuous"))center.install();start();
  }
  boolean clears(View control, View dock) {
    Rect bounds=new Rect(), strip=new Rect();
    int[] origin=new int[2], climate=new int[2];control.getLocationOnScreen(origin);dock.getLocationOnScreen(climate);
    return control.getGlobalVisibleRect(bounds) && dock.getGlobalVisibleRect(strip)
        && bounds.height()==control.getHeight() && bounds.width()==control.getWidth()
        && origin[1]>=0 && origin[1]+control.getHeight()<=climate[1];
  }
  void checkDock() throws Exception {
    if(Deck.DEFAULT_DOCK!=10 || Deck.safeBottom(1080,Deck.DEFAULT_DOCK,0,0)!=108 ||
       d.dockPercent!=d.dockPrefs().getInt("bottomPercent",10))throw new AssertionError("dock default or stored selection");
    if(Deck.safeBottom(1080,12,0,0)!=130 || Deck.safeBottom(1080,12,168,0)!=168 ||
       Deck.safeBottom(1080,12,168,168)!=0 || Deck.safeBottom(1080,12,60,60)!=70 ||
       Deck.safeBottom(1440,14,0,0)!=202) throw new AssertionError("dock arithmetic");
    Cockpit c=d.cockpit;
    android.widget.TextView[] strip=new android.widget.TextView[1];
    runOnMainSync(()->strip[0]=new android.widget.TextView(d.host));
    android.widget.TextView dock=strip[0];
    MusicSurface.Page home=new MusicSurface.Page();
    String key=Cockpit.coverKey("暮色公路","旅人");
    Bitmap cached=Bitmap.createScaledBitmap(art,100,100,true);
    runOnMainSync(()->{
      d.root.removeCallbacks(c.watch);c.active=true;c.manual=false;c.mode=Cockpit.HOME;
      for(String label:new String[]{"最近播放","漫游","暮色公路\n旅人","海岸线\n北岸乐队","夜行列车\n旅人"})
        home.items.add(new MusicSurface.Entry(-1,1,label,new Rect(0,0,0,d.flutterPx(64)),false));
      // The real home may already have cached this row. Exercise both paths deterministically.
      result.append("home row initially cached=").append(c.listCovers.get(key)!=null).append('\n');
      c.listCovers.put(key,cached);
      c.drawPage(home);c.show();c.playState();
      dock.setText("模拟车机底栏   ·   屏高 10%");dock.setTextColor(Color.WHITE);dock.setTextSize(18);
      dock.setBackgroundColor(0xff332f39);dock.setGravity(Gravity.CENTER);dock.setClickable(true);
      d.root.addView(dock,new android.widget.FrameLayout.LayoutParams(-1,Math.round(.10f*d.root.getHeight()),Gravity.BOTTOM));
    });
    expect("home and six playback targets clear climate bar",()->{
      if(!clears(c.bar,dock)||!clears(c.meter,dock)||!clears(c.original,dock))return false;
      for(int i=0;i<c.bar.getChildCount();i++)if(!clears(c.bar.getChildAt(i),dock))return false;
      return c.meter.getBottom()<=c.bar.getTop() && c.play.isEnabled();
    });
    result.append("root "+d.root.getWidth()+"x"+d.root.getHeight()+" bar bottom="+c.bar.getBottom()+" overlay top="+dock.getTop()+"\n");
    expect("blurred poster and glass controls",()->d.glass.road!=null && c.ambient.getDrawable()!=null && c.bar.getBackground() instanceof Glass.Pane && d.footer.getBackground() instanceof Glass.Pane && c.panorama!=null && c.panorama.getDrawable()!=null);
    expect("cached row keeps its artwork and indicator",()->{
      for(android.widget.TextView label:c.artSlots.keySet()){
        if(!"暮色公路".contentEquals(label.getText()))continue;
        ViewGroup slot=c.artSlots.get(label);
        return slot.getTag()==cached && slot.getChildCount()==2 && shownBitmap(slot.getChildAt(1))==cached
            && !c.liveCover.isShown() && c.playingMark.isShown() && c.playingMark.getParent()==slot.getParent();
      }
      return false;
    });
    runOnMainSync(()->{c.listCovers.remove(key);c.drawPage(home);c.playState();});
    expect("active artwork and playback indicator",()->b.art!=null && c.liveCover.getTag()==b.art
        && shownBitmap(c.liveCover)==b.art && c.playingMark.isShown());
    shot("dock-home");
    int[] xy=new int[2];runOnMainSync(()->c.play.getLocationOnScreen(xy));
    int x=xy[0]+c.play.getWidth()/2,y=xy[1]+c.play.getHeight()/2;
    long now=SystemClock.uptimeMillis();
    for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
      MotionEvent ev=MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,x,y,0);ev.setSource(InputDevice.SOURCE_TOUCHSCREEN);
      sendPointerSync(ev);ev.recycle();
    }
    expect("touch pauses above dock",()->paused&&!b.playing()&&!c.playingMark.isShown());
    runOnMainSync(()->{c.play.performClick();c.bar.getChildAt(0).performClick();});
    expect("full player clears dock",()->resumed && d.full && clears(d.controls,dock)&&clears(d.seek,dock));
    shot("dock-full");
    runOnMainSync(()->d.tabs[1].performClick());
    expect("lyrics clear dock",()->d.page==1 && clears(d.list,dock)&&clears(d.play,dock));
    float initial=d.current.getTextSize();
    runOnMainSync(()->{d.lyricPercent=125;d.pairedLyrics=false;d.motionEnabled=false;d.render();});
    expect("larger lyrics and single column",()->d.current.getTextSize()>initial*1.2f && !d.cover.spinning && d.list.getLeft()==0 && clears(d.list,dock));
    runOnMainSync(()->{
      d.glass.enter(d.current,10,250);
      if(d.glass.motion() || d.current.getAlpha()!=1f || d.current.getTranslationY()!=0)throw new AssertionError("motion off");
      d.readDisplay();d.render();
    });
    runOnMainSync(()->d.tabs[2].performClick());
    expect("queue clears dock",()->d.page==2 && clears(d.list,dock)&&clears(d.play,dock));
    runOnMainSync(()->{d.expand.performClick();d.dockPercent=16;d.fit();});
    expect("adjustable reserve",()->clears(c.bar,dock)&&c.bar.getBottom()<=Math.round(d.root.getHeight()*.84f));
    runOnMainSync(()->{d.dockPercent=Deck.DEFAULT_DOCK;d.fit();c.original.performClick();});
    expect("more keeps the car view",()->c.isShown() && !c.manual && d.menu!=null && d.menu.isShowing() && lookup(d.menu.getWindow().getDecorView(),"车机连接状态")!=null);
    if(lookup(d.menu.panel,"显示与歌词")==null || lookup(d.menu.panel,"底栏高度")==null || lookup(d.menu.panel,"悬浮歌词")!=null)
      throw new AssertionError("unexpected more menu");
    if(lookup(c.searchBar,"搜索")==null || lookup(c.searchBar,"语音点歌")!=null)throw new AssertionError("search controls");
    shot("dock-more");
    runOnMainSync(()->((View)lookup(d.menu.getWindow().getDecorView(),"飞牛原版页面").getParent()).performClick());
    expect("original full width and return",()->c.manual && d.returnCar.isShown() && d.flutter.getWidth()==d.root.getWidth()-d.insetRight && d.flutter.getTop()>=d.nativeHeader.getBottom() && clears(d.flutter,dock));
    runOnMainSync(()->{d.returnCar.performClick();d.root.removeCallbacks(c.watch);});
    expect("return to car",()->!c.manual && c.isShown() && !d.returnCar.isShown() && clears(c.bar,dock));
    runOnMainSync(()->{c.nativePage();d.host.onBackPressed();d.root.removeCallbacks(c.watch);});
    if(!b.vehicleLyrics().contains("第二段"))throw new AssertionError("full LRC to vehicle");
    expect("system back to car",()->!c.manual && c.isShown());
    runOnMainSync(()->c.original.performLongClick());
    expect("long press opens dock options",()->!d.host.hasWindowFocus());
    expect("dock menu above climate bar",()->d.menu!=null && d.menu.panel.getBackground() instanceof Glass.Pane && clears(d.menu.panel,dock) && lookup(d.menu.panel,"10%（默认）")!=null && lookup(d.menu.panel,"12%")!=null);
    shot("dock-settings");
    runOnMainSync(()->{d.menu.dismiss();d.displayOptions();});
    expect("display options above climate bar",()->d.menu!=null && clears(d.menu.panel,dock) && lookup(d.menu.panel,"歌词字号")!=null);
    shot("display-options");
    runOnMainSync(()->((View)lookup(d.menu.panel,"歌词字号").getParent()).performClick());
    expect("lyric sizes visible",()->d.menu!=null && lookup(d.menu.panel,"140%")!=null && clears(d.menu.panel,dock));
    runOnMainSync(()->{d.menu.dismiss();c.original.performClick();});
    runOnMainSync(()->((View)lookup(d.menu.panel,"车机连接状态").getParent()).performClick());
    expect("read-only connection report above climate bar",()->{
      DriveMenu menu=d.menu;
      if(menu==null || !clears(menu.panel,dock) || lookup(menu.panel,"车机连接状态")==null || menu.rows.getChildCount()==0)return false;
      for(int i=0;i<menu.rows.getChildCount();i++){
        View row=menu.rows.getChildAt(i);
        if(!(row instanceof android.widget.TextView) || row.isClickable() || row.isLongClickable())return false;
      }
      return lookup(menu.panel,"关闭")!=null;
    });
    shot("connection-report");
    runOnMainSync(()->lookup(d.menu.panel,"关闭").performClick());
    expect("close connection report",()->d.menu==null);
  }
  View lookup(View v,String label){
    if(v.getVisibility()!=View.VISIBLE)return null;
    if(v instanceof android.widget.TextView && label.contentEquals(((android.widget.TextView)v).getText()))return v;
    if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View item=lookup(g.getChildAt(i),label);if(item!=null)return item;}}
    return null;
  }
  void click(String label) throws Exception {
    // Resolve and dispatch in the same UI turn so a redraw cannot detach the target in between.
    expect("click "+label,()->{
      View v=lookup(d.cockpit,label);
      while(v!=null && !v.isClickable() && v.getParent() instanceof View)v=(View)v.getParent();
      return v!=null && v.isClickable() && v.isEnabled() && v.isShown() && v.performClick();
    });
  }
  boolean settingsTest,originalTest;
  void settingsEntry() throws Exception {
    expect("settings isolated home",()->{
      b=OemBridge.live;
      if(b==null || (d=b.screen)==null || d.cockpit==null || !d.host.hasWindowFocus())return false;
      try{return d.cockpit.surface.snapshot().home() && (d.originalWide()?d.original.isShown():d.cockpit.isShown() && d.cockpit.mode==Cockpit.HOME);}
      catch(ReflectiveOperationException ignored){return false;}
    });
    Cockpit c=d.cockpit;
    String version=b.ctx.getPackageManager().getPackageInfo(b.ctx.getPackageName(),0).versionName;
    String[] parts=version.split("-drive\\.",2);
    if(parts.length!=2 || parts[0].isEmpty() || parts[1].isEmpty())throw new AssertionError("missing drive/base versions "+version);
    boolean wide=d.originalWide();
    if(wide)runOnMainSync(()->lookup(d.original,"更多").performClick());else click("更多");
    expect("more includes FN settings",()->!c.manual && d.menu!=null && d.menu.isShowing() && lookup(d.menu.panel,"飞牛设置")!=null);
    runOnMainSync(()->((View)lookup(d.menu.panel,"飞牛设置").getParent()).performClick());
    expect("installed versions "+version,()->d.menu!=null && d.menu.isShowing() && lookup(d.menu.panel,"进入飞牛设置")!=null
        && lookup(d.menu.panel,"车机版   "+parts[1]+"\n飞牛音乐原版   "+parts[0])!=null);
    shot("settings-version");
    runOnMainSync(()->((View)lookup(d.menu.panel,"进入飞牛设置").getParent()).performClick());
    expect("native settings foreground",()->d.menu==null && d.host.hasWindowFocus() && (wide?d.originalWide():c.manual && d.returnCar.isShown()));
    class NativePage {
      MusicSurface.Page page(){
        try{return c.surface.snapshot();}catch(ReflectiveOperationException ignored){return new MusicSurface.Page();}
      }
      MusicSurface.Entry row(MusicSurface.Page p,String title){
        for(MusicSurface.Entry e:p.items)if(e.title().equals(title))return e;
        return null;
      }
      boolean settings(){
        MusicSurface.Page p=page();
        return p.tabs() && row(p,"自动缓存歌曲")!=null && row(p,"音质偏好")!=null;
      }
      void tap(String label)throws Exception{
        SystemClock.sleep(350);
        boolean[] sent={false};
        runOnMainSync(()->{
          MusicSurface.Page p=page();
          MusicSurface.Entry e="首页".equals(label)?NativeSettings.bottomTab(p,label):"返回".equals(label)?p.back():row(p,label);
          if(e==null || !d.host.hasWindowFocus() || d.menu!=null || p.editors!=0)return;
          if("自动缓存歌曲".equals(label) && (!p.tabs() || row(p,"音质偏好")==null))return;
          sent[0]=NativeSettings.tapCenter(MusicSurface.find(d.flutter),e);
        });
        if(!sent[0])throw new AssertionError("missing native target "+label);
      }
    }
    NativePage fn=new NativePage();
    expect("native settings list",fn::settings);
    fn.tap("自动缓存歌曲");
    expect("both cache limits",()->{
      MusicSurface.Page p=fn.page();
      return fn.row(p,"缓存容量上限")!=null && fn.row(p,"缓存歌曲数上限")!=null;
    });
    shot("settings-cache-limits");
    fn.tap("返回");
    expect("back to settings",fn::settings);
    fn.tap("首页");
    expect("native home restored",()->fn.page().home());
    if(!wide){
      runOnMainSync(()->d.returnCar.performClick());
      expect("settings return to car home",()->!c.manual && !c.returning && !d.returnCar.isShown() && c.isShown() && c.mode==Cockpit.HOME && lookup(c,"暮色公路")!=null);
    }
    result.append("wide="+wide+" cache options=缓存容量上限,缓存歌曲数上限\n");
    result.append("settings-entry passed\n");
  }
  Bitmap shownBitmap(View v){
    if(!(v instanceof android.widget.ImageView) || !v.isShown() || v.getAlpha()<.9f || !v.getGlobalVisibleRect(new Rect()))return null;
    android.graphics.drawable.Drawable image=((android.widget.ImageView)v).getDrawable();
    return image instanceof android.graphics.drawable.BitmapDrawable?((android.graphics.drawable.BitmapDrawable)image).getBitmap():null;
  }
  Bitmap rowArtwork(Cockpit c){
    ViewGroup slot=c.artSlots.get(lookup(c,"海岸线"));
    if(slot==null || !(slot.getTag() instanceof Bitmap) || slot.getChildCount()<2)return null;
    Bitmap bmp=shownBitmap(slot.getChildAt(1));
    return bmp==slot.getTag() && bmp==c.matchedCover("海岸线","北岸乐队")?bmp:null;
  }
  // library_fixture.py serves the bundled road image. Compare interior samples against
  // its center crop or full frame, allowing for Flutter scaling and rounded corners.
  boolean fixtureArt(Bitmap bmp,Bitmap ref){
    if(bmp==null || bmp.isRecycled() || Math.min(bmp.getWidth(),bmp.getHeight())<32)return false;
    Bitmap pixels=bmp.getConfig()==Bitmap.Config.HARDWARE?bmp.copy(Bitmap.Config.ARGB_8888,false):bmp;
    try{
      int w=ref.getWidth(),h=ref.getHeight(),edge=Math.min(w,h);
      for(int rw:new int[]{edge,w}){
        int error=0,low=255,high=0;
        for(int i=1;i<=9;i++)for(int j=1;j<=9;j++){
          int p=pixels.getPixel(i*pixels.getWidth()/10,j*pixels.getHeight()/10);
          int q=ref.getPixel((w-rw)/2+i*rw/10,j*h/10);
          int light=(Color.red(p)+2*Color.green(p)+Color.blue(p))/4;
          low=Math.min(low,light);high=Math.max(high,light);
          error+=Math.abs(Color.red(p)-Color.red(q))+Math.abs(Color.green(p)-Color.green(q))+Math.abs(Color.blue(p)-Color.blue(q));
        }
        if(high-low>=32 && error<81*3*35)return true;
      }
      return false;
    }finally{if(pixels!=bmp)pixels.recycle();}
  }
  void singleTrackStart(Cockpit c) throws Exception {
    int[] baseline=new int[2];
    runOnMainSync(()->{baseline[0]=b.touchDispatches;baseline[1]=b.hiddenClicks;});
    org.json.JSONObject prior=StreamChecks.fixtureStatus().getJSONObject("counts");
    click("海岸线");
    long[] progress={-1,0,0,0};
    long[] raw={-1,0,0};
    String[] track={null};
    expect("one song start observation",()->{
      long now=SystemClock.elapsedRealtime();
      if(progress[0]<0){
        if(!b.playing() || !b.title.equals("海岸线") || !b.artist.equals("北岸乐队"))return false;
        progress[0]=now;progress[1]=b.position();
      }
      if(track[0]==null)track[0]=b.id;
      if(!b.title.equals("海岸线") || !Objects.equals(track[0],b.id) || b.state==null){raw[2]=Long.MAX_VALUE;return true;}
      PlaybackStateCompat s=b.state;
      long pos=b.position(),at=s.getPosition(),stamp=s.getLastPositionUpdateTime();
      if(raw[0]<0)raw[0]=at;
      raw[2]=Math.max(raw[2],raw[1]-at);raw[1]=Math.max(raw[1],at);
      result.append("clock t=").append(now).append(" state=").append(s.getState()).append(" raw=").append(at)
          .append(" display=").append(pos).append(" stamp=").append(stamp).append(" age=").append(now-stamp)
          .append(" speed=").append(s.getPlaybackSpeed()).append(" buffer=").append(s.getBufferedPosition())
          .append(" queueId=").append(s.getActiveQueueItemId()).append(" session=").append(System.identityHashCode(b.controls))
          .append(" serial=").append(b.playGeneration()).append(" loading=").append(b.loading()).append('\n');
      progress[3]=Math.max(progress[3],progress[2]-pos);
      progress[2]=Math.max(progress[2],pos);
      return now-progress[0]>=4500;
    });
    int sent=b.touchDispatches-baseline[0],hidden=b.hiddenClicks-baseline[1];
    result.append("touchDispatches="+sent+" hiddenClicks="+hidden+" firstMs="+progress[1]+" peakMs="+progress[2]+" maxBackstepMs="+progress[3]+"\n");
    org.json.JSONObject after=StreamChecks.fixtureStatus().getJSONObject("counts");
    int starts=after.optInt("transcode")-prior.optInt("transcode"),first=after.optInt("fn22seg00.ts")-prior.optInt("fn22seg00.ts");
    result.append("rawAdvance="+(raw[1]-raw[0])+" rawBackstep="+raw[2]+" transcode="+starts+" firstSegment="+first+"\n");
    if(sent!=1 || progress[3]>350 || progress[2]-progress[1]<3000 || !b.playing() || !b.title.equals("海岸线")
        || raw[2]>350 || raw[1]-raw[0]<3000 || starts>1 || first>1)throw new AssertionError("single tap replay or stall");
    expect("mini player pause available",()->c.play.isEnabled() && c.play.isShown());
  }
  void metadataTypes() throws Exception {
    java.lang.reflect.Field field=OemBridge.class.getDeclaredField("controller");field.setAccessible(true);
    MediaControllerCompat controller=(MediaControllerCompat)field.get(b);
    MediaMetadataCompat metadata=controller.getMetadata();
    Bundle fields=metadata.getBundle();
    Map<String,String> types=new TreeMap<>();
    for(String key:fields.keySet())if(key!=null && key.matches("[A-Za-z0-9_.-]{1,160}")){
      Object value=fields.get(key);types.put(key,value==null?"null":value.getClass().getName());
    }
    result.append("official metadata types="+types+"\n");
  }
  boolean officialLyrics(){
    if(d.page!=1 || !b.liveLine.startsWith("测试字幕 B"))return false;
    if(b.lines.isEmpty())return d.showingLive && d.captions.isShown() && b.liveLine.contentEquals(d.current.getText()) && !d.intro.isShown();
    if(d.showingLive || !d.lyricList.isShown() || d.lyricList.getCount()!=30 || b.lines.size()!=30 || d.lastLine<0 || d.lastLine>=30)return false;
    for(int i=0;i<30;i++)if(b.lines.get(i).timeMs!=i*2000L || !b.lines.get(i).text.equals(String.format(Locale.ROOT,"测试字幕 B新版%02d",i*2)))return false;
    return Math.abs(b.position()-d.lastLine*2000L)<2500 && lookup(d.lyricList,b.lines.get(d.lastLine).text)!=null;
  }
  void library() throws Exception {
    expect("isolated library fixture",()->{b=OemBridge.live;return b!=null && (d=b.screen)!=null && d.cockpit!=null && d.cockpit.isShown() && d.cockpit.mode==Cockpit.HOME && lookup(d.cockpit,"暮色公路")!=null && lookup(d.cockpit,"沿海日记")!=null;});
    Cockpit c=d.cockpit;
    shot("home22");click("曲库");expect("library controls visible",()->c.nav[1].isSelected() && lookup(c,"全部歌曲")!=null);expect("library",()->c.mode==Cockpit.LIB && c.goal==0 && lookup(c,"全部歌曲")!=null);shot("library22");
    click("全部歌曲");expect("all songs",()->c.mode==Cockpit.TRACKS && lookup(c,"海岸线")!=null);
    Bitmap ref;
    try(java.io.InputStream in=b.ctx.getAssets().open("zeekr-road.png")){
      BitmapFactory.Options options=new BitmapFactory.Options();options.inSampleSize=4;
      ref=BitmapFactory.decodeStream(in,null,options);
    }
    Bitmap[] loaded=new Bitmap[1];
    try{expect("all songs artwork",()->fixtureArt(loaded[0]=rowArtwork(c),ref));}
    finally{runOnMainSync(()->{
      View label=lookup(c,"海岸线");ViewGroup slot=c.artSlots.get(label);
      MusicSurface.Entry old=c.displayed.get(label);
      result.append("sleeves=").append(c.listCovers.size()).append(" children=").append(slot==null?-1:slot.getChildCount())
          .append(" flutter=").append(c.current.width).append('x').append(c.current.height).append(" batch=").append(c.covers!=null);
      if(old!=null)for(MusicSurface.Entry e:c.current.items)if(e.id==old.id){
        int edge=d.flutterPx(46),x=e.rect.left+d.flutterPx(17),y=e.rect.centerY()-edge/2;
        result.append(" initial=").append(old.rect).append(" settled=").append(e.rect)
            .append(" valid=").append(c.validCrop(c.current,e,new Rect(x,y,x+edge,y+edge)));
      }
      result.append('\n');
    });}
    shot("tracks22");
    click("歌单");expect("playlists",()->c.mode==Cockpit.SETS && c.goal==0 && lookup(c,"沿海自驾")!=null);shot("sets22");
    click("沿海自驾");expect("playlist detail",()->c.mode==Cockpit.DETAIL && lookup(c,"播放全部")!=null && lookup(c,"海岸线")!=null);shot("detail22");
    expect("fixture artwork visible before tap",()->rowArtwork(c)==loaded[0] && fixtureArt(loaded[0],ref));
    singleTrackStart(c);
    expect("same loaded row and matching mini cover",()->rowArtwork(c)==loaded[0] && shownBitmap(c.thumb)==c.thumbArt && fixtureArt(c.thumbArt,ref));
    shot("detail-playing");
    // Keep a paused mini player on screen so its play button competes with the playlist header.
    runOnMainSync(()->c.play.performClick());
    expect("paused mini player before paging",()->!b.queueBusy() && b.state!=null && b.state.getState()==STATE_PAUSED && c.current.has("播放"));
    // The Flutter viewport can expose only two songs below the playlist header at high density.
    LinkedHashSet<String> visited=new LinkedHashSet<>();
    for(int turn=0;turn<16;turn++){
      List<String> before=new ArrayList<>();
      expect("visible playlist rows",()->{
        List<String> visible=visibleTracks(c);
        if(visible.isEmpty())return false;
        before.addAll(visible);visited.addAll(visible);
        result.append("playlist rows seen="+visited+"\n");return true;
      });
      if(visited.contains("海风"))break;
      click("下一页  ›");
      expect("page forward",()->{
        if(c.mode!=Cockpit.DETAIL || c.fingerprint.isEmpty())return false;
        List<String> next=visibleTracks(c);return !next.isEmpty() && !before.equals(next);
      });
      shot("detail-page-"+turn);
    }
    if(!new ArrayList<>(visited).equals(Arrays.asList("暮色公路","海岸线","沿海日记","潮汐","北岸来信","山海之间","余晖","风的去向","晚霞","灯塔","渡口","夜行列车","启程","雾中的桥","清晨","海风")))throw new AssertionError("incomplete playlist "+visited);
    runOnMainSync(()->{
      MusicSurface.Page page=c.current;
      result.append("last page: play="+(page.action("播放")!=null)+" collection="+(page.collectionAction("播放")!=null)+" prior track="+b.title+"\n");
    });
    runOnMainSync(()->{c.playCollection("播放");b.search("暂停播放",null);});
    long cancelled=SystemClock.elapsedRealtime();
    expect("pause cancels pending playlist",()->SystemClock.elapsedRealtime()-cancelled>850 && c.pendingPlay.isEmpty() && b.state.getState()==STATE_PAUSED && b.title.equals("海岸线"));
    click("播放全部");expect("official playlist playback",()->b.playing() && b.title.equals("暮色公路") && b.position()>800);
    result.append("playlist restored phase="+c.restorePhase+" steps="+c.restoreSteps+" first="+b.title+"\n");
    expect("artist and live caption separated",()->b.artist.equals("旅人") && b.liveLine.startsWith("测试字幕 A") && b.liveLine.contentEquals(c.by.getText()));
    click("搜索");expect("search box ready",()->c.nav[2].isSelected() && c.query.isShown() && c.query.hasFocus());expect("search keyboard",()->c.mode==Cockpit.SEARCH && c.goal==0 && c.query.isShown() && c.query.hasFocus());
    runOnMainSync(()->{c.query.setText("Drive");c.submit();});
    expect("host search results",()->c.isShown() && c.mode==Cockpit.SEARCH && lookup(c,"海岸线")!=null);
    if(android.os.Build.VERSION.SDK_INT>=30){
      expect("results clear keyboard",()->c.getRootWindowInsets()!=null && !c.getRootWindowInsets().isVisible(WindowInsets.Type.ime()));
      shot("search22");
      runOnMainSync(()->{c.query.requestFocus();c.keyboard(true);});
      expect("search keyboard can reopen",()->c.getRootWindowInsets().isVisible(WindowInsets.Type.ime()));
      runOnMainSync(()->c.keyboard(false));
    }else shot("search22");
    click("海岸线");expect("search to host playback",()->b.playing() && b.title.equals("海岸线") && b.position()>1400 && c.song.getText().toString().equals(b.title));
    runOnMainSync(()->c.bar.getChildAt(0).performClick());expect("player",()->d.full && d.getWidth()==d.root.getWidth());
    expect("fixture jacket, backdrop and record",()->shownBitmap(d.cover.jacket)==b.art && d.currentArt==b.art && fixtureArt(b.art,ref)
        && d.glass.stage!=null && d.backdrop.getDrawable()!=null && d.cover.spinning && d.cover.record.getRotation()>0);
    ref.recycle();
    expect("artist stays above live caption",()->d.credits.isShown() && d.credits.getText().toString().contains("北岸乐队") && d.credits.getBottom()<=d.artist.getTop() && d.glass.album!=null);
    shot("full22");
    expect("track B subtitle and artist",()->b.liveLine.startsWith("测试字幕 B") && b.artist.equals("北岸乐队") && !b.previousLine.contains("字幕 A") && b.liveLine.contentEquals(d.artist.getText()));
    runOnMainSync(()->d.tabs[1].performClick());
    metadataTypes();
    result.append("official timeline rows on open="+b.lines.size()+"\n");
    expect("official lyric tab",this::officialLyrics);
    String before=b.liveLine;
    int initialRow=d.lastLine;
    expect("next official caption",()->!b.liveLine.equals(before) && b.previousLine.startsWith("测试字幕 B") && officialLyrics()
        && (b.lines.isEmpty() || d.lastLine>initialRow));
    result.append("official timeline rows after update="+b.lines.size()+" display="+(d.showingLive?"live":"timeline")+"\n");
    shot("live221");
    runOnMainSync(()->{d.tabs[2].performClick();d.tabs[0].performClick();d.tabs[1].performClick();});
    expect("player tabs",this::officialLyrics);
    runOnMainSync(()->d.expand.performClick());expect("return to search",()->!d.full && c.isShown() && lookup(c,"海岸线")!=null && c.query.getText().toString().equals("Drive"));
    runOnMainSync(()->c.play.performClick());expect("pause real session",()->!b.playing());
    runOnMainSync(()->{c.nav[0].performClick();c.nav[3].performClick();c.nav[1].performClick();});
    expect("rapid tabs last wins",()->c.isShown() && c.mode==Cockpit.LIB && c.goal==0 && c.nav[1].isSelected());
    runOnMainSync(()->{c.nav[3].performClick();c.postDelayed(()->c.nav[0].performClick(),90);});
    expect("redirect in flight",()->c.isShown() && c.mode==Cockpit.HOME && c.goal==0 && c.nav[0].isSelected());
    click("最近播放     ›");
    expect("recent tracks",()->c.isShown() && c.mode==Cockpit.TRACKS && lookup(c,"暮色公路")!=null);
    shot("recent221");
    expect("one row per recent song",()->{int count=0;for(MusicSurface.Entry e:c.displayed.values())if(e.title().equals("暮色公路"))count++;return count==1;});
    runOnMainSync(()->{b.setLyrics("[00:00]时间轴测试一\n[00:02]时间轴测试二");b.publish();c.open(1);});
    expect("record stops when paused",()->!d.cover.spinning);
    expect("injected LRC takes precedence",()->d.lyricList.isShown() && !d.captions.isShown() && d.lyricList.getCount()==2
        && lookup(d.lyricList,"时间轴测试一")!=null && lookup(d.lyricList,"时间轴测试二")!=null);
    runOnMainSync(()->{b.setLyrics("");b.publish();});
    expect("live resumes after removing injected LRC",()->d.showingLive && d.captions.isShown() && !d.lyricList.isShown()
        && b.liveLine.startsWith("测试字幕 B") && b.liveLine.contentEquals(d.current.getText()));
    runOnMainSync(()->d.expand.performClick());click("暮色公路");
    expect("recent row plays correct track",()->b.playing() && b.title.equals("暮色公路") && b.liveLine.startsWith("测试字幕 A"));
    runOnMainSync(()->{c.nav[2].performClick();c.query.setText("Drive");c.submit();});
    expect("early search submission",()->c.mode==Cockpit.SEARCH && c.goal==0 && lookup(c,"海岸线")!=null);
    runOnMainSync(()->b.controls.pause());
  }
  void expect(String label, BooleanSupplier condition) throws Exception {
    long started=SystemClock.elapsedRealtime();
    CountDownLatch pass = new CountDownLatch(1);
    Handler h = new Handler(Looper.getMainLooper());
    Runnable probe = new Runnable() {
      public void run() { if (condition.getAsBoolean()) pass.countDown(); else h.postDelayed(this,100); }
    };
    h.post(probe);
    boolean ok = pass.await(40, TimeUnit.SECONDS); h.removeCallbacks(probe);
    if (!ok) {
      if(d!=null && (extraFixture.startsWith("search-") || extraFixture.startsWith("artist-"))){
        runOnMainSync(()->{
          Cockpit c=d.cockpit;long now=SystemClock.uptimeMillis();
          result.append("navigation goal="+c.goal+" leaving="+c.leaving+" preview="+c.preview+" steps="+c.steps
              +" active="+c.active+" manual="+c.manual+" disabled="+c.disabled+" returning="+c.returning
              +" small="+c.small+" full="+d.full+" wide="+d.originalWide()+" queryFocus="+c.query.hasFocus()
              +" routeRemaining="+(c.routeDeadline-now)+" goalRemaining="+(c.goalDeadline-now)+" status="+c.searchState.status+"\n");
          try{
            MusicSurface.Page p=c.surface.snapshot();MusicSurface.Entry icon=p.glass();
            result.append("host page="+c.identify(p)+" editors="+p.editors+" tabs="+p.tabs()+" search="+p.search()
                +" labeled="+(p.action("搜索")!=null)+" icon="+(icon==null?"none":icon.id+"/"+icon.rect.toShortString())+"\n");
          }catch(ReflectiveOperationException | RuntimeException unavailable){result.append("host unavailable\n");}
        });
        if(d.cockpit.isShown() && d.cockpit.current.editors<2)try{shot("failure-"+extraFixture);}catch(Exception | AssertionError ignored){}
      }
      if(settingsTest || originalTest){
        shot("failure-"+(settingsTest?"settings":playerCase));
        runOnMainSync(()->{try{
          OemBridge player=OemBridge.live;Deck view=player.screen;
          MusicSurface.Page p=view.cockpit.surface.snapshot();
          result.append("state="+(player.state==null?-1:player.state.getState())+" loading="+player.loading()+" queue="+player.queue.size()+" queueSent="+center.queueCount+" published="+center.published+" claims="+center.requests+" owner="+center.owner+" focus="+view.host.hasWindowFocus()+" events="+EventLog.recent()+"\n");
          for(MusicSurface.Entry e:p.items)if(e.label.matches("设置|首页|媒体库|音质偏好|返回|播放|暂停|关闭|清空") || e.title().startsWith("自动缓存"))result.append(e.label+" "+e.rect+" tap="+e.tap()+"\n");
        }catch(Exception ignored){}});
      }
      if(protocolTest && b!=null)result.append("queue target="+selected+" active="+b.activeId()+" title="+b.title+" published="+center.title+" callback="+center.widgetCode+" requests="+center.requests+" owner="+center.owner+" status="+b.status+" events="+EventLog.recent()+"\n");
      if(!extraFixture.isEmpty() && d!=null)result.append("fixture="+extraFixture+" mode="+d.cockpit.mode+" focus="+d.host.hasWindowFocus()+" reply="+center.answer+" requests="+center.requests+" events="+EventLog.recent()+"\n");
      if(modeTest && d!=null)runOnMainSync(()->{try{MusicSurface.Page p=d.cockpit.surface.snapshot();for(MusicSurface.Entry e:p.items)if(e.tap() && (e.rect.centerY()>p.height*.70 || e.label.contains(" · ")))result.append(e.rect.toShortString()+" "+e.label.replace('\n','|')+"\n");}catch(Exception ignored){}});
      if(modeTest && b!=null)result.append("mode="+b.modeIndex()+" busy="+b.queueBusy()+" title="+b.title+" widget="+center.widgetCode+" reply="+center.answer+" queue="+b.queue.size()+" events="+EventLog.recent()+"\n");
      if(voiceListTest && d!=null)runOnMainSync(()->{Cockpit c=d.cockpit;result.append("playlist mode="+c.mode+" detail="+c.detail+" answer="+center.answer+" title="+b.title+" published="+center.queueCount+" native="+b.queue.size()+" active="+b.activeId()+" busy="+b.queueBusy()+" requests="+center.requests+" status="+b.status+" events="+EventLog.recent()+"\n");for(MusicSurface.Entry e:c.current.items)if(!e.label.isEmpty())result.append(e.label.replace('\n','|')+" ");result.append("\n");});
      if(centerTest && d!=null){Cockpit c=d.cockpit;result.append("widget="+center.widgetCode+" "+center.widgetMethod+" "+center.widgetMessage+" published="+center.title+" position="+b.position()+" state="+(b.state==null?-1:b.state.getState())+" source="+center.owner+" requests="+center.requests+" status="+b.status+" submitted="+c.submitted+" events="+EventLog.recent()+"\n");result.append("mode="+c.mode+" manual="+c.manual+" query="+c.query.getText()+" reply="+center.answer+" title="+b.title+" lyric="+b.liveLine+" rows="+c.tracks(c.current).size()+" queue="+b.queue.size()+"\n");for(MusicSurface.Entry row:c.tracks(c.current))result.append(row.label+"\n");shot("failure-center");}
      if(fixture && d!=null){Cockpit c=d.cockpit;result.append("title="+b.title+" playing="+b.playing()+" pending="+c.pendingPlay+" events="+EventLog.recent()+"\n");runOnMainSync(()->{for(MusicSurface.Entry e:c.current.items)if(e.label.matches("播放|暂停|随机"))result.append(e.label+" "+e.rect.toShortString()+" tap="+e.tap()+"\n");});result.append("mode="+c.mode+" goal="+c.goal+" steps="+c.steps+" original="+c.manual+" focused="+c.query.hasFocus()+" shown="+c.isShown()+" hostSearch="+c.current.search()+"\n");shot("failure22");}
      throw new AssertionError(label);
    }
    result.append(label).append(" OK ").append(SystemClock.elapsedRealtime()-started).append(" ms\n");
  }
  int emptyLogin(android.view.accessibility.AccessibilityNodeInfo node) {
    if (node == null) return 0;
    if ("android.widget.EditText".contentEquals(String.valueOf(node.getClassName()))) return android.text.TextUtils.isEmpty(node.getText()) || node.isShowingHintText() ? 1 : -10;
    int n=0;
    for(int i=0;i<node.getChildCount();i++) n+=emptyLogin(node.getChild(i));
    return n;
  }
  void shot(String name) throws Exception {
    long deadline = SystemClock.elapsedRealtime() + 45000;
    Bitmap image;
    do {
      // Playback advances every 300 ms. Wait for a composed frame, not accessibility silence.
      CountDownLatch frame = new CountDownLatch(1);
      runOnMainSync(() -> {Deck screen=OemBridge.live.screen;if(screen!=null)screen.root.postOnAnimationDelayed(frame::countDown, fixture ? 550 : 420);else frame.countDown();});
      if(OemBridge.live.screen==null)throw new AssertionError("host window closed");
      if (!frame.await(8, TimeUnit.SECONDS)) throw new AssertionError("frame timeout");
      image = getUiAutomation().takeScreenshot();
      boolean ready = Color.red(image.getPixel(image.getWidth()*3/4,image.getHeight()/2)) > 5;
      if (name.equals("login") || name.equals("player")) {
        int x = OemBridge.live.screen.flutter.getWidth()/2;
        boolean logo = false;
        for (int y=70; y<image.getHeight()/3; y+=3) {
          int color = image.getPixel(x,y);
          if (Color.red(color)>165 && Color.green(color)<105) { logo = true; break; }
        }
        ready &= logo;
      }
      if (ready) break;
      image.recycle();
      if (SystemClock.elapsedRealtime() > deadline) throw new AssertionError("no rendered frame");
    } while (true);
    try (java.io.FileOutputStream out = new java.io.FileOutputStream(new java.io.File(getTargetContext().getExternalFilesDir(null),name+".png"))) {
      image.compress(Bitmap.CompressFormat.PNG,100,out);
    }
    image.recycle();
  }
  void state(boolean play) {
    session.setPlaybackState(new PlaybackStateCompat.Builder().setActions(ACTION_SEEK_TO|ACTION_SKIP_TO_QUEUE_ITEM|ACTION_PLAY|ACTION_PAUSE|ACTION_SKIP_TO_NEXT|ACTION_SKIP_TO_PREVIOUS|ACTION_SET_REPEAT_MODE|ACTION_SET_RATING)
      .setActiveQueueItemId(selected==2?2:1).setState(play?STATE_PLAYING:STATE_PAUSED,42000,play?1:0).build());
  }
  void metadata(boolean second) {
    MediaMetadataCompat.Builder m = new MediaMetadataCompat.Builder().putString(METADATA_KEY_MEDIA_ID,second?"b":"a")
        .putString(METADATA_KEY_TITLE,second?"海岸线":"暮色公路").putString(METADATA_KEY_ARTIST,"旅人").putString(METADATA_KEY_ALBUM,"沿海日记").putLong(METADATA_KEY_DURATION,198000);
    if (!second) m.putBitmap(METADATA_KEY_ALBUM_ART,art).putString("lyrics","[00:00.00]第一段 · 出发\n[00:40.00]第二段 · 山海之间\n[01:20.00]第三段 · 沿岸\n[02:00.00]第四段 · 夜色");
    session.setMetadata(m.build());
  }
  public void onStart() {
    Boolean originalSetting=null;
    Bundle out = new Bundle(); int code = Activity.RESULT_CANCELED;
    try {
      Context ctx = getTargetContext();
      if(!android.os.Build.HARDWARE.matches("ranchu|goldfish"))throw new AssertionError("disposable AVD required");
      android.content.SharedPreferences layout=ctx.getSharedPreferences("drive_layout",Context.MODE_PRIVATE);
      originalSetting=layout.contains("officialLandscape")?layout.getBoolean("officialLandscape",true):null;
      // The batch tests the Binder transport without competing with a second
      // synthetic player and Flutter renderer. Individual cases still run in the UI.
      if("source-all".equals(playerCase) || "source-recovery".equals(playerCase)){
        runOnMainSync(()->session=new MediaSessionCompat(ctx,"source-batch"));
        Intent launch=ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
        PendingIntent open=PendingIntent.getActivity(ctx,1,launch,PendingIntent.FLAG_IMMUTABLE);
        if("source-recovery".equals(playerCase)){
          com.cvencent.fnmusic.zeekr.car.media.LinkProtocolChecks.recovery(this,ctx,session.getController().getTransportControls(),open,result);
          result.append("source-recovery passed\n");code=Activity.RESULT_OK;return;
        }
        String cases="delayed card type blocked lost replay stall manual slow-manual late race silent restore stuck cancel denied twice return slow expired";
        for(String name:cases.split(" ")){
          com.cvencent.fnmusic.zeekr.car.media.LinkProtocolChecks.ownership(this,ctx,session.getController().getTransportControls(),open,"source-"+name,result);
        }
        result.append("source-all passed\n");code=Activity.RESULT_OK;return;
      }
      if("split-safe".equals(playerCase)){
        layout.edit().putBoolean("officialLandscape",false).commit();
        ctx.startActivity(new Intent().setClassName(ctx,"com.trim.music.SplashActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        expect("narrow Flutter player above climate strip",()->{
          b=OemBridge.live;d=b==null?null:b.screen;
          if(d==null || d.cockpit==null || !d.cockpit.small || d.isShown() || d.cockpit.isShown() || !d.flutter.isShown())return false;
          return d.insetBottom>0 && d.flutter.getHeight()>0 && d.flutter.getBottom()<=d.root.getHeight()-d.insetBottom
              && d.flutter.getRight()<=d.root.getWidth()-d.insetRight;
        });
        code=Activity.RESULT_OK;return;
      }
      if("card-refresh".equals(playerCase))layout.edit().remove("officialLandscape").commit();
      else layout.edit().putBoolean("officialLandscape",originalTest).commit();
      ctx.startActivity(new Intent().setClassName(ctx,"com.trim.music.SplashActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      if(originalTest){
        getUiAutomation();
        if(playerCase.equals("wide-settings"))settingsEntry();
        else if(playerCase.equals("stream"))StreamChecks.run(this);
        else if(playerCase.equals("wide-controls"))WideControlsChecks.run(this);
        else if(playerCase.equals("wide-compare"))WideControlsChecks.compare(this);
        else if(playerCase.equals("wide-source"))WideControlsChecks.source(this);
        else if(playerCase.equals("wide-actions"))WideControlsChecks.actions(this);
        else if(playerCase.equals("wide-voice"))WideMediaChecks.voice(this);
        else if(playerCase.equals("wide-queue"))WideMediaChecks.queue(this);
        else if(playerCase.equals("wide-continuous"))WideMediaChecks.continuous(this);
        else OriginalUiChecks.run(this);
        code=Activity.RESULT_OK;return;
      }
      if(!extraFixture.isEmpty()){getUiAutomation();extendedCheck();code=Activity.RESULT_OK;return;}
      if(voiceListTest){getUiAutomation();namedListCheck();code=Activity.RESULT_OK;return;}
      if(focusTest){getUiAutomation();focusCheck();code=Activity.RESULT_OK;return;}
      if(modeTest){getUiAutomation();modeCheck();code=Activity.RESULT_OK;return;}
      if(centerTest){getUiAutomation();if(coldTest)coldCheck();else centerCheck();code=Activity.RESULT_OK;return;}
      if(settingsTest){getUiAutomation();settingsEntry();code=Activity.RESULT_OK;return;}
      if(fixture){getUiAutomation();library();code=Activity.RESULT_OK;return;}
      // Stop if this is not the blank login screen of the test device.
      android.app.UiAutomation ui = getUiAutomation();
      long until = SystemClock.elapsedRealtime()+45000;
      while (!dockTest && !protocolTest && emptyLogin(ui.getRootInActiveWindow()) < 3) {
        if (SystemClock.elapsedRealtime()>until) throw new AssertionError("blank login screen required");
        ui.waitForIdle(500, 5000);
      }
      if (!dockTest && !protocolTest) {result.append("blank login inputs OK\n"); shot("login");}
      expect("official host, controller and split", () -> { b=OemBridge.live; return b!=null && (d=b.screen)!=null && b.controls!=null && d.isShown() && d.getWidth()>0 && d.flutter.getWidth()+d.getWidth()==d.root.getWidth(); });
      try (java.io.InputStream in=ctx.getAssets().open("zeekr-road.png")) {
        BitmapFactory.Options opts=new BitmapFactory.Options(); opts.inSampleSize=4; Bitmap road=BitmapFactory.decodeStream(in,null,opts);
        art=Bitmap.createBitmap(road,road.getWidth()-road.getHeight(),0,road.getHeight(),road.getHeight());
      }
      runOnMainSync(() -> {
        session=new MediaSessionCompat(ctx,"test-session");
        session.setCallback(new MediaSessionCompat.Callback(){
          public void onPause(){ ++pauses;if(dropPause){dropPause=false;return;} paused=true; state(false); }
          public void onPlay(){ ++playCalls;resumed=true; state(true); }
          public void onSkipToQueueItem(long id){++selections;selected=id;if(protocolTest){metadata(id==2);state(true);}}
          public void onSetRepeatMode(int mode){session.setRepeatMode(mode);}
          public void onSetRating(RatingCompat r){session.setMetadata(new MediaMetadataCompat.Builder(session.getController().getMetadata()).putRating(METADATA_KEY_USER_RATING,r).build());}
          public void onSkipToNext(){next=true;}
          public void onSkipToPrevious(){previous=true;}
          public void onSeekTo(long value){seek=value;}
        });
        session.setQueue(Arrays.asList(new QueueItem(new MediaDescriptionCompat.Builder().setTitle("暮色公路").setSubtitle("旅人").setMediaId("a").build(),1),new QueueItem(new MediaDescriptionCompat.Builder().setTitle("海岸线").setSubtitle("旅人").setMediaId("b").build(),2)));
        if(protocolTest)session.setRatingType(RatingCompat.RATING_HEART);
        b.bind(this,session); metadata(false); state(true);
      });
      expect("metadata, art and progress", () -> b.art!=null && d.title.getText().toString().equals("暮色公路") && b.position()>42250 && d.seek.getProgress()>0 && d.cover.getHeight()>0);
      if(!playerCase.isEmpty()){
        if(playerCase.equals("loading"))LoadingChecks.run(this);
        else if(playerCase.equals("voice-resume"))LoadingChecks.resume(this);
        else if(playerCase.equals("wake-retry"))WakeChecks.run(this);
        else if(playerCase.equals("system-lyrics"))CaptionChecks.run(this);
        else if(playerCase.equals("player-tabs"))PlayerChecks.run(this);
        else if(playerCase.startsWith("source-")){
          Intent launch=b.ctx.getPackageManager().getLaunchIntentForPackage(b.ctx.getPackageName());
          PendingIntent open=PendingIntent.getActivity(b.ctx,1,launch,PendingIntent.FLAG_IMMUTABLE);
          com.cvencent.fnmusic.zeekr.car.media.LinkProtocolChecks.ownership(this,b.ctx,b.controls,open,playerCase,result);
        }else cardRefresh();
        result.append(playerCase+" passed\n");code=Activity.RESULT_OK;return;
      }
      if (protocolTest) {if(sourceTest)sourceCheck();else if(repeatWidget)widgetSeries();else protocolCheck();code=Activity.RESULT_OK;return;}
      if (dockTest) {checkDock();code=Activity.RESULT_OK;return;}
      shot("player");
      runOnMainSync(() -> d.play.performClick()); expect("pause", () -> paused && !b.playing());
      runOnMainSync(() -> d.play.performClick()); expect("resume", () -> resumed && b.playing());
      runOnMainSync(() -> { d.expand.performClick(); d.tabs[1].performClick(); });
      expect("focus, lyrics and time index", () -> d.full && d.getWidth()==d.root.getWidth() && d.list.getCount()==4 && d.lastLine==1);
      shot("lyrics");
      runOnMainSync(() -> { d.list.performItemClick(null,2,2); d.controls.getChildAt(1).performClick(); d.controls.getChildAt(3).performClick(); });
      expect("lyric seek, previous, next", () -> seek==80000 && next && previous);
      runOnMainSync(() -> d.tabs[0].performClick());
      expect("full player", () -> d.full && d.player.getWidth()==d.body.getWidth());
      shot("focus");
      runOnMainSync(() -> { d.expand.performClick(); d.tabs[2].performClick(); });
      expect("split and queue", () -> !d.full && d.getWidth()<d.root.getWidth() && d.list.getCount()==2);
      runOnMainSync(() -> b.search("播放旅人的海岸线",new Bundle()));
      expect("voice to selected queue ID", () -> selected==2);
      runOnMainSync(() -> metadata(true));
      expect("track change clears obsolete lyrics and cover", () -> b.title.equals("海岸线") && b.lines.isEmpty() && b.art==null);
      runOnMainSync(() -> OemBridge.release(this));
      expect("session released", () -> b.controls==null && b.queue.isEmpty() && b.title.isEmpty());
      code=Activity.RESULT_OK;
    } catch(Throwable e){result.append(android.util.Log.getStackTraceString(e));}
    finally {
      if(session!=null)runOnMainSync(()->session.release());
      if(android.os.Build.HARDWARE.matches("ranchu|goldfish")){
        android.content.SharedPreferences.Editor edit=getTargetContext().getSharedPreferences("drive_layout",Context.MODE_PRIVATE).edit();
        if(originalSetting==null)edit.remove("officialLandscape");else edit.putBoolean("officialLandscape",originalSetting);
        edit.commit();
      }
      out.putString("stream",result.toString());finish(code,out);
    }
  }
}
