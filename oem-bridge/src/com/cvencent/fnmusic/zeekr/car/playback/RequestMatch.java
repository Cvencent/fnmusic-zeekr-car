package com.cvencent.fnmusic.zeekr.car.playback;

import android.os.Bundle;
import android.support.v4.media.MediaDescriptionCompat;
import android.support.v4.media.session.MediaSessionCompat.QueueItem;
import com.cvencent.fnmusic.zeekr.car.fnos.Track;
import java.util.*;

/** Use the same title/artist rules for queue selection and the playback acknowledgement. */
public final class RequestMatch {
  final VoiceQuery request;
  public final long ticket;
  public final boolean listOnly;
  public final String playlist;
  public RequestMatch(String words, Bundle extras) {
    playlist = extras==null ? "" : extras.getString("fn.playlist", "");
    listOnly = extras!=null && extras.getBoolean("fn.list");
    request = new VoiceQuery(words, extras);
    ticket = request.ticket;
  }
  public String keyword() {return albumSearch()?request.album:request.keyword();}
  public boolean albumSearch(){return !request.album.isEmpty() && request.title.isEmpty();}
  // Some Flutter search rows omit the album. Only offer these for explicit selection,
  // after the host editor has been checked against the requested album title.
  public boolean candidateOnly(String artist,String album){
    if(!albumSearch() || !album.isEmpty() || ticket==0)return false;
    if(request.artist.isEmpty())return true;
    String by=VoiceQuery.norm(request.artist);
    for(String name:artist.split("(?:\\s+[/&]\\s+|、|,|，|;|；|(?i:\\s+(?:feat\\.?|ft\\.?)\\s+))"))
      if(!by.isEmpty() && VoiceQuery.norm(name).equals(by))return true;
    return false;
  }
  public boolean accepts(String title, String artist, String album) {
    Track song = new Track();
    song.title = title;
    song.artist = artist;
    song.album = album;
    return !request.matches(Collections.singletonList(song)).isEmpty();
  }
  public QueueItem best(List<QueueItem> queue) {
    ArrayList<Track> tracks = new ArrayList<>();
    for (QueueItem item : queue) {
      MediaDescriptionCompat d = item.getDescription();
      Track t = new Track();
      t.title = Objects.toString(d.getTitle(), "");
      t.artist = Objects.toString(d.getSubtitle(), "");
      t.album = Objects.toString(d.getDescription(), "");
      tracks.add(t);
    }
    List<Track> hits = request.matches(tracks);
    return hits.isEmpty() ? null : queue.get(tracks.indexOf(hits.get(0)));
  }
}
