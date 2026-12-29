package com.cvencent.fnmusic.zeekr.car.media;

import android.os.Parcel;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.session.MediaSessionCompat.QueueItem;
import java.util.*;

/** Bounded snapshot. No NAS URIs or raw stream credentials leave the player. */
final class CarQueue {
  final List<QueueItem> items=new ArrayList<>();
  final String listId="fnq:"+UUID.randomUUID();
  final List<String> ids=new ArrayList<>();
  CarQueue(List<QueueItem> input){
    for(QueueItem item:input){
      if(item==null || item.getQueueId()<0)continue;
      ids.add(listId+":"+items.size());items.add(item);
      if(items.size()==100)break;
    }
  }
  int index(long active){
    if(active>=0)for(int i=0;i<items.size();i++)if(items.get(i).getQueueId()==active)return i;
    return -1;
  }
  boolean same(CarQueue other){
    if(items.size()!=other.items.size())return false;
    for(int i=0;i<items.size();i++){
      QueueItem a=items.get(i),b=other.items.get(i);
      MediaDescriptionCompat x=a.getDescription(),y=b.getDescription();
      if(a.getQueueId()!=b.getQueueId() || !Objects.equals(x.getMediaId(),y.getMediaId()) ||
          !text(x.getTitle()).equals(text(y.getTitle())) || !text(x.getSubtitle()).equals(text(y.getSubtitle())) ||
          !text(x.getDescription()).equals(text(y.getDescription())))return false;
    }
    return true;
  }
  static String text(CharSequence value){
    String v=Objects.toString(value,"");return v.substring(0,Math.min(v.length(),160));
  }
  void write(Parcel p){
    p.writeInt(items.size());
    for(int i=0;i<items.size();i++){
      MediaDescriptionCompat song=items.get(i).getDescription();String id=ids.get(i);
      String title=text(song.getTitle()), artist=text(song.getSubtitle()), album=text(song.getDescription());
      p.writeInt(1);
      for(String value:new String[]{id,title,artist,album,"","",title,artist,"",""})p.writeString(value);
      p.writeLong(0);p.writeInt(i);p.writeInt(0);
      for(String value:new String[]{"","",id,"",""})p.writeString(value);
      p.writeInt(6);p.writeParcelable(null,0);p.writeString("");p.writeParcelable(null,0);p.writeParcelable(null,0);
      p.writeString("");p.writeString("");p.writeInt(0);p.writeString(listId);p.writeInt(0);p.writeInt(0);p.writeInt(0);
    }
  }
}
