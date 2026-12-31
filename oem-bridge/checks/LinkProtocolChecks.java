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
    await(ok,name,3500);
  }
  private static void await(BooleanSupplier ok,String name,int timeout){
    long until=SystemClock.elapsedRealtime()+timeout;
    while(!ok.getAsBoolean()){
      check(SystemClock.elapsedRealtime()<until,name);
      SystemClock.sleep(20);
    }
  }
  private static CarMediaLink.Info song(String timeline){
    return new CarMediaLink.Info("test-id","test-title","","",90000,0,true,null,timeline).liveLyrics(true);
  }
  public static void ownership(Instrumentation test,Context ctx,MediaControllerCompat.TransportControls controls,
      PendingIntent open,String key,StringBuilder report)throws Exception{
    MockCenter m=new MockCenter();m.acceptForeignCard=true;
    AtomicInteger losses=new AtomicInteger(),starts=new AtomicInteger(),resumes=new AtomicInteger();
    boolean slow=key.equals("source-slow"),silent=key.equals("source-silent"),restore=key.equals("source-restore");
    boolean play=key.equals("source-late") || key.equals("source-stuck");
    boolean back=key.equals("source-return"),twice=key.equals("source-twice");
    m.keepOther=!silent && !slow && !back;m.delayOwner=slow;m.deny=key.equals("source-denied");
    if(restore)m.owner="com.trim.music";
    boolean slowManual=key.equals("source-slow-manual");
    boolean delayed=key.equals("source-delayed"),manual=key.equals("source-manual") || delayed || slowManual,late=key.equals("source-late");
    boolean replay=key.equals("source-replay"),blocked=key.equals("source-blocked"),lost=key.equals("source-lost");
    boolean failure=blocked || lost || key.equals("source-card") || key.equals("source-type");
    boolean expired=key.equals("source-expired"),stall=key.equals("source-stall");
    if(stall){
      m.keepOther=false;
      m.onFirstOwnerRead=()->m.slowInfo=new java.util.concurrent.CountDownLatch(1);
    }
    AtomicInteger refused=new AtomicInteger();
    try(CarMediaLink client=new CarMediaLink(ctx,controls,open,ignored->{})){
      client.sourceLost=losses::incrementAndGet;
      if(restore)client.update(new CarMediaLink.Info("a","idle","","",90000,0,false,null,""));
      if(key.equals("source-race") || twice || m.deny)m.onFirstOwnerRead=()->{
        try{m.grantAgain();if(twice)m.grantAgain();}catch(RemoteException ex){throw new AssertionError(ex);}
      };
      m.attach(client);await(()->m.registered,"register");
      try{
        if(!restore){
          test.runOnMainSync(()->client.beforePlay(ok->{
            if(!ok){refused.incrementAndGet();return;}
            if(play){client.playingSoon();client.update(song(""));}
            starts.incrementAndGet();
            if(replay){
              client.cancelStart();m.deny=true;
              client.beforePlay(accepted->{if(accepted)starts.incrementAndGet();else refused.incrementAndGet();});
            }
          }));
          await(()->starts.get()>=1 && m.published>0,"accepted card before owner");
        }
        if(stall){
          check(m.cardEntered.await(4,java.util.concurrent.TimeUnit.SECONDS),"prior grant card never entered");
          try{
            test.runOnMainSync(()->client.beforePlay(ok->{if(ok)starts.incrementAndGet();}));
            check(starts.get()==2 && m.requests==1 && m.slowInfo.getCount()==1,"prior confirmed card blocked play");
          }finally{m.slowInfo.countDown();}
          await(()->m.published==2,"stalled card not delivered");
        }else if(replay){
          await(()->refused.get()==1 || starts.get()>1,"second request unresolved");
          check(m.requests==2 && refused.get()==1 && starts.get()==1,"reused a cancelled claim");
        }else if(failure){
          if(blocked)m.refuseAlways=7;
          else m.refuseOnce=key.equals("source-type")?9:7;
          m.grantAgain();
          await(()->m.refusals==1,"no post-grant failure");
          if(lost){
            m.other();await(()->losses.get()==1,"takeover after failure");
          }else{
            if(blocked)await(()->m.refusals==2,"missing bounded retry");
            else await(()->m.selectedCards==1 && client.cardReport().contains("确认后 1"),"failed grant never refreshed");
            m.grantAgain();
          }
        }else if(expired){
          SystemClock.sleep(20200);
          check(m.requests==1 && losses.get()==0,"unexpected renewal while paused");
          client.update(song(""));
          await(()->losses.get()==1,"expired start not revoked");
          check(m.requests==1 && m.selectedCards==0,"expired request reclaimed");
        }else if(back){
          await(()->m.selectedCards>0 && client.ownership().contains("当前音源为飞牛") && client.cardReport().contains("确认后 1"),"original selection");
          int selected=m.selectedCards;
          m.onFirstOwnerRead=()->{
            try{m.other();m.grantAgain();}catch(RemoteException ex){throw new AssertionError(ex);}
          };
          client.ifOwner(resumes::incrementAndGet);
          await(()->m.selectedCards==selected+1 && m.requests==1,"callback switch back missing");
        }else if(silent){
          await(()->m.selectedCards>0 && client.ownership().contains("当前音源为飞牛") && client.cardReport().contains("确认后 1"),"initial owner");
          m.owner="another.app";
          java.util.concurrent.atomic.AtomicReference<String> sample=new java.util.concurrent.atomic.AtomicReference<>();
          client.inspectOwner(sample::set);
          await(()->"其他应用".equals(sample.get()),"diagnosis did not sample current source");
          check(losses.get()==0 && m.requests==1 && m.selectedCards==2,"diagnosis changed playback");
          client.ifOwner(resumes::incrementAndGet);
          await(()->losses.get()==1 && client.ownership().contains("其他音源"),"silent loss not reconciled");
          check(resumes.get()==0 && m.requests==1,"foreign resume");
        }else if(key.equals("source-stuck")){
          await(()->losses.get()==1,"persistent mismatch not revoked");
          check(m.requests==2 && m.selectedCards==0 && m.published>0 && client.ownership().contains("其他音源"),"false confirmation");
        }else if(key.equals("source-cancel")){
          test.runOnMainSync(client::cancelStart);SystemClock.sleep(2200);
          check(m.requests==1 && losses.get()==0 && m.selectedCards==0,"cancelled claim replayed");
        }else{
          if(manual || late){
            // Switch from the test thread, never as a side effect of reading 44.
            await(()->manual?client.ownership().contains("其他音源") && m.ownerReads>=(delayed?2:1):m.requests==2 && m.published>=2,"queued selection");
            if(slowManual){
              SystemClock.sleep(9000);
              check(m.ownerReads==4 && m.requests==1,"unexpected early renewal");
            }
            report.append("switch after reads="+m.ownerReads+" observed="+m.observedOwner+"\n");
            check(m.selectedCards==0 && m.owner.equals("another.app") && !client.ownership().contains("当前音源为飞牛"),"early ownership");
            m.owner="com.trim.music";
          }
          if(slow){
            SystemClock.sleep(12400);
            check(m.requests==1 && m.selectedCards==0 && losses.get()==0,"renewal before playback");
            client.update(song(""));
          }
          await(()->m.selectedCards>0 && client.ownership().contains("当前音源为飞牛"),"selection or post-selection card missing",slowManual?7000:3500);
          check(m.requests==(restore?0:play || slow?2:1) && losses.get()==0,"unexpected requests or pause");
        }
        int n=m.requests,cards=m.published;
        if(losses.get()>0)client.update(song("late"));
        SystemClock.sleep(1150);
        java.lang.reflect.Field field=CarMediaLink.class.getDeclaredField("worker");field.setAccessible(true);
        java.util.concurrent.CountDownLatch idle=new java.util.concurrent.CountDownLatch(1);
        ((Handler)field.get(client)).post(idle::countDown);
        check(idle.await(3,java.util.concurrent.TimeUnit.SECONDS),"link worker did not settle");
        test.runOnMainSync(()->{});
        if(failure)check(m.requests==1 && m.refusals==(blocked?2:1) && m.selectedCards==(blocked || lost?0:1),"unbounded or stale refresh");
        check(m.requests==n && m.published==cards && losses.get()==(silent || lost || expired || key.equals("source-stuck")?1:0)
            && starts.get()==(restore?0:stall?2:1) && resumes.get()==0,"unexpected request, resume, loss or card");
      }finally{
        report.append(key+" requests="+m.requests+" reads="+m.ownerReads+" received="+m.published+" after selection="+m.selectedCards
            +" losses="+losses+" starts="+starts+" rejected="+refused+" refusals="+m.refusals+" state="+client.ownership()+" ops="+m.operations+"\n");
      }
    }
  }
  // Deliver a loss and a new Play in one UI turn. Drain the link worker before
  // the UI handles the loss, so the newer rejection has already set lost=true.
  private static void delayedLoss(Instrumentation test,Context ctx,MediaControllerCompat.TransportControls controls,
      PendingIntent open,StringBuilder report)throws Exception{
    MockCenter m=new MockCenter();m.owner="com.trim.music";
    AtomicInteger cancelled=new AtomicInteger(),rejected=new AtomicInteger(),started=new AtomicInteger();
    try(CarMediaLink client=new CarMediaLink(ctx,controls,open,ignored->{})){
      client.sourceLost=()->{cancelled.incrementAndGet();client.cancelStart();};
      client.update(new CarMediaLink.Info("a","paused","","",90000,0,false,null,""));
      m.attach(client);await(()->m.selectedCards>0,"initial owner before delayed loss");
      java.lang.reflect.Field field=CarMediaLink.class.getDeclaredField("worker");field.setAccessible(true);
      Handler worker=(Handler)field.get(client);
      java.util.concurrent.CountDownLatch drained=new java.util.concurrent.CountDownLatch(1);
      java.util.concurrent.FutureTask<Void> turn=new java.util.concurrent.FutureTask<>(()->{
        m.deny=true;m.other();
        client.beforePlay(ok->{if(ok)started.incrementAndGet();else rejected.incrementAndGet();});
        worker.post(drained::countDown);
        check(drained.await(1500,java.util.concurrent.TimeUnit.MILLISECONDS),"source worker did not drain");
        return null;
      });
      test.runOnMainSync(turn);turn.get();test.runOnMainSync(()->{});
      report.append("delayed loss: cancelled="+cancelled+" rejected="+rejected+" started="+started+" requests="+m.requests+"\n");
      check(m.requests==1 && cancelled.get()==0 && rejected.get()==1 && started.get()==0,"old loss cancelled newer denial");
      m.other();await(()->cancelled.get()==1,"current loss ignored");
    }
  }
  /** A wake event may arrive without a new source callback or a player update. */
  public static void recovery(Instrumentation test,Context ctx,MediaControllerCompat.TransportControls controls,
      PendingIntent open,StringBuilder report)throws Exception{
    delayedLoss(test,ctx,controls,open,report);
    java.util.List<String> failures=new java.util.ArrayList<>();
    for(String scenario:new String[]{"type","card","wake","silent-return","selection","foreign","cancel"}){
      MockCenter m=new MockCenter();
      boolean selection=scenario.equals("selection"),cancel=scenario.equals("cancel");
      m.owner=selection || cancel?"another.app":"com.trim.music";
      if(scenario.equals("type"))m.refuseOnce=9;
      if(scenario.equals("card"))m.refuseOnce=7;
      AtomicInteger losses=new AtomicInteger(),resumes=new AtomicInteger();
      try(CarMediaLink client=new CarMediaLink(ctx,controls,open,ignored->{})){
        client.sourceLost=losses::incrementAndGet;
        if(selection || cancel){
          client.recover(true);
          if(cancel)test.runOnMainSync(client::cancelStart);
          client.recover(false);
        }else client.update(new CarMediaLink.Info("a","paused","","",90000,0,false,null,""));
        m.attach(client);await(()->m.registered,"registration");
        // Selection sends once before 44 and once after confirmation. The
        // mock counts both because it switches synchronously inside 6.
        int cards=cancel?0:selection?2:1;
        if(!cancel)await(()->m.selectedCards==(selection?2:1) && client.cardReport().contains("确认后 1"),"initial paused card");
        if(scenario.equals("wake")){
          m.refuseOnce=7;client.recover(false);cards++;
          await(()->m.selectedCards==2,"wake refresh failed");
        }
        if(scenario.equals("silent-return") || scenario.equals("foreign")){
          m.other();await(()->losses.get()==1,"takeover");int reads=m.ownerReads;
          if(scenario.equals("silent-return")){m.owner="com.trim.music";cards++;}
          client.ifOwner(resumes::incrementAndGet);client.recover(false);
          await(()->m.ownerReads==reads+1,"missing read-only wake query");
          if(cards==2)await(()->m.selectedCards==2,"silent return missing card");
        }
        SystemClock.sleep(1150);
        check(m.requests==(selection?1:0) && m.selectedCards==cards && resumes.get()==0,"unexpected claim, resume or card");
        check(m.refusals==(scenario.matches("type|card|wake")?1:0),"wrong rejection count");
        if(cards>0)check(m.operations.contains(31) && m.operations.contains(11),"missing queue or clock");
      }catch(AssertionError failure){failures.add(scenario+" "+failure.getMessage());}
      report.append("recovery "+scenario+" claims="+m.requests+" reads="+m.ownerReads+" cards="+m.selectedCards+" refusals="+m.refusals+" ops="+m.operations+"\n");
    }
    check(failures.isEmpty(),failures.toString());
  }
  public static void run(Instrumentation test,Context ctx,MediaControllerCompat.TransportControls controls,
      PendingIntent open)throws Exception{
    String lrc="[00:00.800]one\n[00:03.000]two";
    CarMediaLink.Info timed=song(lrc).liveLyrics(false).timing(com.cvencent.fnmusic.zeekr.car.fnos.LrcParser.parse(lrc),2f);
    check(timed.nextTick(0)==250 && timed.nextTick(500)==1000 && timed.nextTick(2699)==40 && timed.nextTick(2700)==1000,"lyric lead and rate");
    check(timed.liveLyrics(true).nextTick(0)==1000,"live lyrics have no future timestamps");
    ApplicationInfo app=new ApplicationInfo();app.enabled=true;app.uid=11223;app.packageName="com.android.systemui";
    check(!CarMediaLink.displayApp(app.uid,app,null),"non-system display");
    app.flags=ApplicationInfo.FLAG_SYSTEM;
    check(CarMediaLink.displayApp(app.uid,app,null) && !CarMediaLink.displayApp(app.uid+1,app,null),"system display UID");
    app.packageName="test.home";
    check(!CarMediaLink.displayApp(app.uid,app,null) && CarMediaLink.displayApp(app.uid,app,"test.home"),"default home only");
    ApplicationInfo ui=new ApplicationInfo(app);ui.packageName="com.android.systemui";
    ApplicationInfo[] pair={ui,app};
    check(CarMediaLink.displayGroup(app.uid,pair,"test.home"),"system UI and default home share UID");
    check(!CarMediaLink.displayGroup(app.uid,pair,"other.home"),"unknown shared package");
    ui.enabled=false;
    check(!CarMediaLink.displayGroup(app.uid,pair,"test.home"),"disabled shared package");
    for(int field=0;field<=55;field++){
      boolean allowed=java.util.Arrays.asList(2,3,4,5,6,7,9,11,12,14,16,24,25,26,27,35,37,38,42,44,54).contains(field);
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
      await(()->center.published>0 && center.requests==2 && client.ownership().contains("当前音源为飞牛"),"delayed source grant");
      await(()->client.cardReport().contains("确认后 1"),"one selected card after delayed grant");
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
      check(center.published==cards+1 && center.text(12).endsWith("third"),"coalesced snapshot and fresh handle");
      check(starts.get()==1 && center.requests==2 && center.info==handle,"callback echo or repeated claim");
      check(!client.cardReport().contains("test-title") && !client.cardReport().contains("third"),"private report");
      center.readLyricsOnClock=true;
      client.update(song("[00:00.00]first\n[00:01.00]second\n[00:02.00]third\n[00:03.00]mixed"));
      await(()->center.clockLyric.endsWith("mixed"),"clock reader sees new live line");
      for(int i=4;i<=7;i++){
        String marker="live-"+i;
        client.update(song("[00:00.00]first\n[00:0"+i+".00]"+marker));
        await(()->center.clockLyric.endsWith(marker),"pull updated lyric "+i);
        SystemClock.sleep(450);
        check(center.published==cards+1 && center.info==handle,"unexpected live card refresh");
      }
      String same="[00:00.00]first\n[00:01.00]second";
      client.update(song(same).liveLyrics(false));
      await(()->center.published==cards+2 && same.equals(center.lyric),"full timeline matches last live snapshot");
      String revised=same+"\n[00:02.00]third\n[00:03.00]future";
      client.update(song(revised).liveLyrics(false));
      check(revised.equals(center.text(12)),"pull revised timeline");
      await(()->center.published==cards+3 && revised.equals(center.lyric),"revision reaches snapshot despite pull");
      for(int i=1;i<=3;i++){
        client.update(new CarMediaLink.Info("test-id","test-title","","",90000,i*1000,true,null,revised));
        check(revised.equals(center.text(12)),"stable timeline during progress");
      }
      SystemClock.sleep(500);
      check(center.published==cards+3 && center.info==handle,"progress duplicated timeline");
      client.update(song("[00:03.00]pending"));
      await(()->center.clockLyric.endsWith("pending"),"live fallback queued before switch");
      String next="[00:00.00]next";
      client.update(new CarMediaLink.Info("next-id","next-title","","",90000,0,true,null,next).liveLyrics(true));
      await(()->center.published==cards+4 && next.equals(center.lyric),"new track snapshot");
      String pulled=next+"\n[00:01.00]pulled";
      client.update(new CarMediaLink.Info("next-id","next-title","","",90000,1000,true,null,pulled).liveLyrics(true));
      await(()->pulled.equals(center.clockLyric),"new track clock pull");
      SystemClock.sleep(500);
      check(center.published==cards+4 && next.equals(center.lyric),"old callback or pulled line refreshed new card");
      client.update(new CarMediaLink.Info("next-id","next-title","","",90000,1500,true,null,pulled));
      await(()->center.published==cards+5 && pulled.equals(center.lyric),"full timeline identical to pulled line");
      center.other();
      client.update(song("[00:03.00]late"));
      SystemClock.sleep(400);
      check(center.requests==2 && center.published==cards+5,"takeover respected");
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
