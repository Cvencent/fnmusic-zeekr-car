package com.cvencent.fnmusic.zeekr.car.media;

import android.app.Instrumentation;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.*;
import android.support.v4.media.session.MediaControllerCompat;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** Run on the instrumentation thread, with the test application's own launch intent. */
public final class LinkProtocolChecks {
  private static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
  private static void await(BooleanSupplier ok,String name){
    long until=SystemClock.elapsedRealtime()+3500;
    while(!ok.getAsBoolean()){
      check(SystemClock.elapsedRealtime()<until,name);
      SystemClock.sleep(20);
    }
  }
  private static CarMediaLink.Info song(String timeline){
    return new CarMediaLink.Info("test-id","test-title","","",90000,0,true,null,timeline).liveLyrics(true);
  }
  public static void run(Instrumentation test,Context ctx,MediaControllerCompat.TransportControls controls,
      PendingIntent open)throws Exception{
    ApplicationInfo app=new ApplicationInfo();app.enabled=true;app.uid=11223;app.packageName="com.android.systemui";
    check(!CarMediaLink.displayApp(app.uid,app,null),"non-system display");
    app.flags=ApplicationInfo.FLAG_SYSTEM;
    check(CarMediaLink.displayApp(app.uid,app,null) && !CarMediaLink.displayApp(app.uid+1,app,null),"system display UID");
    app.packageName="test.home";
    check(!CarMediaLink.displayApp(app.uid,app,null) && CarMediaLink.displayApp(app.uid,app,"test.home"),"default home only");
    for(int field=0;field<=55;field++){
      boolean allowed=java.util.Arrays.asList(2,3,4,7,9,11,12,25,27,42).contains(field);
      check(CarMediaLink.displayField(field)==allowed,"display field "+field);
    }
    MockCenter center=new MockCenter();center.delayOwner=true;center.echoSelection=true;
    AtomicInteger starts=new AtomicInteger();
    IBinder handle;
    try(CarMediaLink client=new CarMediaLink(ctx,controls,open,ignored->{})){
      center.attach(client);
      await(()->center.registered,"registration");
      test.runOnMainSync(()->client.beforePlay(ok->{
        check(ok,"accepted request");starts.incrementAndGet();client.playingSoon();
        client.update(song("[00:00.00]first"));
      }));
      await(()->center.published>0 && center.requests==2,"delayed source grant");
      handle=center.info;
      for(int op:new int[]{1,33,39,40}){
        Parcel reply=MockCenter.call(handle,op,p->{if(op>=39)p.writeInt(2);});
        try{check(reply.readInt()==1 && open.equals(PendingIntent.CREATOR.createFromParcel(reply)),"launch field "+op);}
        finally{reply.recycle();}
      }
      int cards=center.published;
      client.update(song("[00:00.00]first\n[00:01.00]second"));
      await(()->center.lyric.endsWith("second"),"first live snapshot");
      client.update(song("[00:00.00]first\n[00:01.00]second\n[00:02.00]third"));
      SystemClock.sleep(1100);
      check(center.published==cards+2 && center.text(12).endsWith("third"),"bounded snapshots and fresh handle");
      check(starts.get()==1 && center.requests==2 && center.info==handle,"callback echo or repeated claim");
      check(!client.cardReport().contains("test-title") && !client.cardReport().contains("third"),"private report");
      center.readLyricsOnClock=true;
      client.update(song("[00:00.00]first\n[00:01.00]second\n[00:02.00]third\n[00:03.00]mixed"));
      await(()->center.clockLyric.endsWith("mixed") && center.lyric.endsWith("mixed"),"clock and cached live readers");
      check(center.published==cards+3 && center.info==handle,"duplicate mixed-reader card");
      client.update(song("[00:00.00]first\n[00:01.00]second\n[00:02.00]third\n[00:03.00]future").liveLyrics(false));
      await(()->center.published==cards+4 && center.lyric.endsWith("future"),"notify snapshot reader on full timeline");
      center.other();
      client.update(song("[00:03.00]late"));
      SystemClock.sleep(400);
      check(center.requests==2 && center.published==cards+4,"takeover respected");
    }
    MockCenter unknown=new MockCenter();unknown.unknownOwner=true;unknown.echoSelection=true;
    try(CarMediaLink client=new CarMediaLink(ctx,controls,open,ignored->{})){
      unknown.attach(client);
      await(()->unknown.registered,"owner query unavailable registration");
      test.runOnMainSync(()->client.beforePlay(ok->{
        check(ok,"initial grant without query");client.playingSoon();client.update(song("[00:00.00]start"));
      }));
      await(()->unknown.requests==2 && unknown.published>0,"one renewal at actual start without owner query");
      SystemClock.sleep(1150);
      check(unknown.requests==2,"unknown owner claim loop");
      unknown.other();client.update(song("[00:01.00]late"));
      SystemClock.sleep(400);check(unknown.requests==2,"unknown owner takeover");
    }
    Parcel in=Parcel.obtain(),out=Parcel.obtain();
    try{in.writeInterfaceToken(handle.getInterfaceDescriptor());check(!handle.transact(12,in,out,0),"expired handle");}
    finally{in.recycle();out.recycle();}
  }
}
