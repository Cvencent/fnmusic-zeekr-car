package com.cvencent.fnmusic.zeekr.car.media;

import android.os.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import java.util.concurrent.CountDownLatch;
import org.json.JSONObject;

/** Test process only. Deliberately starts with another player's source selected. */
public final class MockCenter {
  static final String MEDIA="com.zeekr.sdk.mediacenter.", SUPPORT="com.zeekr.sdk.base.internal.IZeekrSupportService";
  public volatile IBinder control,voice,info;
  public volatile boolean registered, recovered, deny;
  public volatile String owner="another.app", answer="", lyric="", title="";
  public volatile JSONObject response;
  public volatile int published,queueCount,requests,infoChanges;
  public volatile boolean readLyricsOnClock,echoSelection,unknownOwner;
  // A center can cache the expanded card before it routes the selected source.
  public volatile boolean acceptForeignCard,keepOther;
  public volatile int ownerReads,selectedCards,refusals;
  public volatile int refuseOnce,refuseAlways;
  public volatile String observedOwner="";
  public volatile String clockLyric="";
  public volatile boolean recordCover;
  public volatile android.net.Uri acceptedCover;
  public final List<String> cardTrace=new java.util.concurrent.CopyOnWriteArrayList<>();
  public IBinder queryInfo()throws RemoteException{return endpoint(control,10);}
  public void grantAgain()throws RemoteException{
    owner="com.trim.music";
    call(control,25,x->x.writeString(owner)).recycle();
  }
  public final List<Integer> operations=new java.util.concurrent.CopyOnWriteArrayList<>();
  final IBinder token=new Binder();
  public volatile boolean holdRegistration,refuseType,failProgress,failInfo,delayOwner;
  public volatile int stallFromRequest;
  public volatile CountDownLatch slowInfo,holdRenewal;
  public final CountDownLatch renewing=new CountDownLatch(1);
  public final CountDownLatch cardEntered=new CountDownLatch(1);
  public volatile String registeredPackage="";
  public volatile int registrations,missedCallbacks;
  private volatile IBinder expiredGrant;
  public boolean staleGrantIgnored()throws RemoteException{
    IBinder old=expiredGrant;require(old!=null);
    Parcel in=Parcel.obtain(),out=Parcel.obtain();
    try{in.writeInterfaceToken(old.getInterfaceDescriptor());in.writeStrongBinder(token);return !old.transact(1,in,out,0);}
    finally{in.recycle();out.recycle();}
  }
  public volatile IBinder waitingGrant;
  public void releaseRegistration() throws RemoteException {
    IBinder grant=waitingGrant;
    require(grant!=null);
    waitingGrant=null;
    call(grant,1,p->p.writeStrongBinder(token)).recycle();
  }
  public void attach(CarMediaLink link){link.attach(android.os.Process.myUid(),router);}
  public void install(){CarMediaLink.connector=this::attach;}
  public volatile Runnable onFirstOwnerRead;
  static void require(boolean ok){if(!ok)throw new AssertionError("mock protocol");}
  static Parcel call(IBinder dest,int op,Consumer<Parcel> write)throws RemoteException{
    Parcel in=Parcel.obtain(),out=Parcel.obtain();
    try{in.writeInterfaceToken(dest.getInterfaceDescriptor());write.accept(in);require(dest.transact(op,in,out,0));out.readException();return out;}
    finally{in.recycle();}
  }
  static IBinder endpoint(IBinder cb,int op)throws RemoteException{Parcel p=call(cb,op,x->{});try{return p.readStrongBinder();}finally{p.recycle();}}
  static String field(IBinder cb,int op)throws RemoteException{Parcel p=call(cb,op,x->{});try{return p.readString();}finally{p.recycle();}}
  public android.net.Uri cover()throws RemoteException{
    Parcel reply=call(info,16,x->{});
    try{return reply.readInt()==0?null:android.net.Uri.CREATOR.createFromParcel(reply);}
    finally{reply.recycle();}
  }
  public int number(int op)throws RemoteException{Parcel p=call(info,op,x->{});try{return p.readInt();}finally{p.recycle();}}
  public String text(int op)throws RemoteException{return field(info,op);}
  public volatile int widgetCode;
  public volatile String widgetMethod="",widgetMessage="";
  final Binder widgetReply=new Binder(){
    {attachInterface(null,"com.zeekr.sdk.base.internal.IZeekrPlatformCallback");}
    protected boolean onTransact(int op,Parcel in,Parcel out,int flags){
      in.enforceInterface(getInterfaceDescriptor());require(op==1 && in.readInt()==1 && (flags&IBinder.FLAG_ONEWAY)!=0);
      String name=in.readString();byte[] bytes=in.createByteArray();
      require(bytes.length>=5 && bytes[0]==8 && bytes[3]==18 && in.createByteArray()==null);
      int offset=4;
      while(offset<bytes.length && (bytes[offset++]&128)!=0){}
      widgetMessage=new String(bytes,offset,bytes.length-offset,java.nio.charset.StandardCharsets.UTF_8);
      widgetMethod=name;widgetCode=(bytes[1]&127)|((bytes[2]&127)<<7);return true;
    }
  };
  public boolean widget(int op,int screen,int value,String id)throws RemoteException{
    widgetCode=0;widgetMethod="";widgetMessage="";
    Parcel p=call(control,op,in->{in.writeInt(0);in.writeInt(screen);if(op>=45)in.writeInt(value);
      if(op==45)in.writeInt(1);if(op==47)in.writeString(id);in.writeStrongBinder(widgetReply);});
    try{return p.readInt()==1;}finally{p.recycle();}
  }
  public boolean select(int type)throws RemoteException{Parcel p=call(control,8,x->x.writeInt(type));try{return p.readInt()!=0;}finally{p.recycle();}}
  public boolean legacy(int op,int type,String item)throws RemoteException{
    Parcel p=call(control,op,x->{x.writeInt(type);if(op==21)x.writeString(item);else if(op!=17)x.writeInt("yes".equals(item)?1:0);});
    try{return p.readInt()==1;}finally{p.recycle();}
  }
  public void other()throws RemoteException{owner="another.app";call(control,25,x->x.writeString(owner)).recycle();}
  public void speak(int semantic,JSONObject args)throws Exception{
    answer="";String data=args.put("semantic",semantic).toString();
    call(voice,1,x->{x.writeInt(2);x.writeString("test");x.writeString(data);x.writeStrongBinder(null);}).recycle();
  }
  final Binder recovery=new Binder(){
    {attachInterface(null,MEDIA+"staterecover.IStateRecoverApiSvc");}
    protected boolean onTransact(int code,Parcel in,Parcel out,int flags){
      in.enforceInterface(getInterfaceDescriptor());require(code==1 && in.readStrongBinder()==token && in.readInt()==1);
      recovered=in.readString().contains(CarMediaLink.RECOVER);out.writeNoException();out.writeInt(recovered?1:0);return true;
    }
  };
  final Binder media=new Binder(){
    {attachInterface(null,MEDIA+"IMediaCenterSvc");}
    protected boolean onTransact(int op,Parcel in,Parcel out,int flags)throws RemoteException{
      in.enforceInterface(getInterfaceDescriptor());out.writeNoException();operations.add(op);
      if(op==33){out.writeStrongBinder(recovery);return true;}
      require(in.readStrongBinder()==token);
      if(op==refuseOnce || op==refuseAlways){
        refuseOnce=0;refusals++;
        if(op==9)return false;
        require(op==7);out.writeInt(0);return true;
      }
      switch(op){
        case 5:out.writeInt(1);break;
        case 6:
          requests++;
          if(echoSelection)require(select(6));
          if(holdRenewal!=null)try{
            renewing.countDown();
            holdRenewal.await(5,java.util.concurrent.TimeUnit.SECONDS);
          }catch(InterruptedException ex){Thread.currentThread().interrupt();}
          if(!deny && !keepOther && (!delayOwner || requests>1))owner="com.trim.music";
          out.writeInt(deny?0:1);break;
        case 8:require(in.createIntArray()[0]==6);break;
        case 9:require(in.readInt()==6 && (acceptForeignCard || delayOwner || owner.equals("com.trim.music")));if(refuseType)return false;break;
        case 7:
          if(!acceptForeignCard && delayOwner && !owner.equals("com.trim.music")){out.writeInt(0);break;}
          require(acceptForeignCard || owner.equals("com.trim.music"));
          if(failInfo)throw new RemoteException("card read failed");
          if(slowInfo!=null && requests>=stallFromRequest)try{
            cardEntered.countDown();
            slowInfo.await(6,java.util.concurrent.TimeUnit.SECONDS);
          }catch(InterruptedException ex){Thread.currentThread().interrupt();}
          finally{slowInfo.countDown();}
          IBinder next=in.readStrongBinder();if(info!=null && info!=next)infoChanges++;
          info=next;title=field(info,2);lyric=field(info,12);
          if(owner.equals("com.trim.music"))selectedCards++;
          published++;
          if(recordCover){
            android.net.Uri image=cover();
            cardTrace.add("#"+published+" request="+requests+" ownerReads="+ownerReads+" queue="+queueCount
                +" artwork="+(image!=null)+" lyricChars="+(lyric==null?0:lyric.length()));
            acceptedCover=image;
          }
          out.writeInt(1);break;
        case 11:
          if(failProgress)throw new RemoteException("progress failed");require(in.readLong()>=0);
          if(readLyricsOnClock && info!=null)clockLyric=field(info,12);
          break;
        case 31:require(in.readInt()==6 && in.readInt()==0);queueCount=in.readInt();break;
        case 44:
          String observed=unknownOwner?"":owner;
          observedOwner=observed;ownerReads++;
          Runnable callback=onFirstOwnerRead;onFirstOwnerRead=null;
          if(callback!=null)callback.run();
          out.writeString(observed);break;
        default:return false;
      }return true;
    }
  };
  final Binder router=new Binder(){
    {attachInterface(null,SUPPORT);}
    protected boolean onTransact(int op,Parcel in,Parcel out,int flags)throws RemoteException{
      in.enforceInterface(SUPPORT);require(op==3 && in.readInt()==1 && "mediacenter".equals(in.readString()) && "ZeekrMediaCenterAPI".equals(in.readString()));
      String method=in.readString();String arg=new String(in.createByteArray(),StandardCharsets.UTF_8);in.createByteArray();IBinder cb=in.readStrongBinder();
      try{
        switch(method){
          case "mediaCenterRegisterMusicNew":
            registeredPackage=arg.substring(2);require(registeredPackage.equals("com.trim.music"));++registrations;
            if(registrations<=missedCallbacks){expiredGrant=endpoint(cb,1);break;}
            control=endpoint(cb,2);waitingGrant=endpoint(cb,1);
            if(!holdRegistration)releaseRegistration();break;
          case "mediaCenterUpdateMediaContentNew":require(endpoint(cb,1)==token);call(cb,2,p->p.writeStrongBinder(media)).recycle();break;
          case "registerEx":voice=cb;break;
          case "declareVrSemanticsCapability":registered=new JSONObject(arg).getJSONArray("semanticsTypes").length()>=30;break;
          case "sendVrTtsActionResult":response=new JSONObject(arg);answer=response.getString("msg");break;
          default:return false;
        }
      }catch(org.json.JSONException bad){throw new AssertionError(bad);}
      out.writeNoException();out.writeInt(1);out.writeInt(200);return true;
    }
  };
}
