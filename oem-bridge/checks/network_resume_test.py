"""Run with python checks/network_resume_test.py and a JDK on PATH. No device or network."""
from pathlib import Path
import subprocess
import tempfile

PACKAGE = 'com.cvencent.fnmusic.zeekr.oem'
SOURCE = Path(__file__).resolve().parents[1] / 'src' / PACKAGE.replace('.', '/') / 'NetworkResume.java'
STUBS = {
    'android.content.Context': '''public class Context {
      public static final String CONNECTIVITY_SERVICE="network";
      public Object getSystemService(String name){return new android.net.ConnectivityManager();}
    }''',
    'android.os.SystemClock': '''public class SystemClock {
      public static long now;
      public static long elapsedRealtime(){return now;}
    }''',
    'android.net.Network': 'public class Network {}',
    'android.net.NetworkCapabilities': '''public class NetworkCapabilities {
      public static final int NET_CAPABILITY_INTERNET=1,NET_CAPABILITY_VALIDATED=2;
      public boolean hasCapability(int k){return false;}
    }''',
    'android.net.ConnectivityManager': '''public class ConnectivityManager {
      public static class NetworkCallback {}
      public void registerDefaultNetworkCallback(NetworkCallback c){}
      public void unregisterNetworkCallback(NetworkCallback c){}
      public Network getActiveNetwork(){return null;}
      public NetworkCapabilities getNetworkCapabilities(Network n){return null;}
    }''',
    'android.support.v4.media.session.PlaybackStateCompat': '''public class PlaybackStateCompat {
      public static final int STATE_NONE=0, STATE_PAUSED=2, STATE_PLAYING=3, STATE_BUFFERING=6,
          STATE_ERROR=7, STATE_CONNECTING=8, ACTION_PLAY=4;
      final int code; public long buffer;
      public PlaybackStateCompat(int code){this.code=code;}
      public int getState(){return code;}
      public long getPosition(){return 42000;}
      public long getBufferedPosition(){return buffer;}
    }''',
    PACKAGE + '.ResumeChecks': '''
import java.util.*;
import android.support.v4.media.session.PlaybackStateCompat;
import static android.support.v4.media.session.PlaybackStateCompat.*;
import static android.os.SystemClock.now;
class EventLog {static void log(String a,String b){}}
class OemBridge {
  android.content.Context ctx=new android.content.Context();
  OemBridge main=this,prefs=this;
  Object controls=new Object();
  int serial,plays,checks;
  boolean enabled=true,owner=true,playable=true;
  String id="song";
  PlaybackStateCompat state=new PlaybackStateCompat(STATE_PAUSED);
  NetworkResume n=new NetworkResume(this);
  Map<Runnable,Long> jobs=new LinkedHashMap<>();
  Runnable reply;
  void post(Runnable r){postDelayed(r,0);}
  void postDelayed(Runnable r,long delay){jobs.put(r,now+delay);}
  void removeCallbacks(Runnable r){jobs.remove(r);}
  void advance(long ms){
    long end=now+ms;
    while(!jobs.isEmpty() && Collections.min(jobs.values())<=end){
      Runnable r=Collections.min(jobs.entrySet(),Map.Entry.comparingByValue()).getKey();
      now=Math.max(now,jobs.remove(r));r.run();
    }
    now=end;
  }
  boolean getBoolean(String key,boolean fallback){return enabled;}
  int playGeneration(){return serial;}
  boolean playing(){return state.getState()==STATE_PLAYING;}
  boolean can(long action){return playable;}
  void resumeOwner(NetworkResume source,int token){
    checks++;reply=()->{if(source.pending(token) && source.consume(token))plays++;};
    if(owner)reply.run();
  }
  void report(int s){state=new PlaybackStateCompat(s);n.state(state);}
  void fail(){n.requested();report(STATE_ERROR);}
}
public class ResumeChecks {
  static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
  public static void main(String[] args){
    OemBridge b=new OemBridge();b.report(STATE_ERROR);b.n.changed(true);b.advance(30000);
    check(b.checks==0,"wake without play");
    b.n.changed(false);b.fail();b.advance(30000);check(b.plays==0,"offline");
    b.n.changed(true);b.advance(1499);check(b.plays==0,"settling");
    b.advance(1);check(b.plays==1,"offline cold start");
    b.report(STATE_ERROR);b.advance(3500);check(b.plays==2,"NAS second retry");
    b.report(STATE_PLAYING);b.advance(700000);check(b.plays==2,"stop on success");
    b.n.changed(false);b.report(STATE_ERROR);b.advance(610000);b.n.changed(true);b.advance(2000);
    check(b.plays==2,"expired offline intent");
    b.n.requested();b.advance(1500);check(b.plays==3,"fresh play after suspend");
    b.report(STATE_PLAYING);b.n.changed(false);b.report(STATE_ERROR);b.n.changed(true);b.advance(1500);
    check(b.plays==4,"legacy interruption");
    b.report(STATE_PLAYING);b.report(STATE_ERROR);b.advance(1500);check(b.plays==5,"online failure");
    b.report(STATE_PAUSED);b.advance(300000);check(b.plays==5,"pause");
    b.report(STATE_CONNECTING);b.n.joinBuffer();b.advance(24000);
    b.state.buffer=123;b.n.state(b.state);b.advance(24000);check(b.plays==5,"progress");
    b.n.state(b.state);b.advance(1000);check(b.plays==6,"stalled buffer");
    b.advance(20000);check(b.plays==6,"no quick duplicate");
    b.report(STATE_PAUSED);b.fail();b.advance(500000);check(b.plays==12,"bounded backoff");
    for(int action=0;action<8;action++){
      b=new OemBridge();b.owner=false;b.n.changed(true);b.fail();b.advance(1500);Runnable stale=b.reply;
      switch(action){
        case 0:b.n.cancel();break;
        case 1:b.serial++;break;
        case 2:b.id="other";break;
        case 3:b.n.close();break;
        case 4:b.enabled=false;break;
        case 5:b.report(STATE_PAUSED);break;
        case 6:b.playable=false;break;
        case 7:b.n.changed(false);break;
      }
      stale.run();b.owner=true;b.advance(700000);check(b.plays==0,"stale callback "+action);
    }
    b=new OemBridge();b.owner=false;b.n.changed(true);b.fail();b.advance(1500);Runnable old=b.reply;
    b.owner=true;b.advance(3500);old.run();b.reply.run();check(b.plays==1,"late owner reply");
    b=new OemBridge();b.owner=false;b.n.changed(true);b.fail();b.advance(4600);b.reply.run();
    check(b.plays==0,"expired owner reply");
    b.owner=true;b.report(STATE_PLAYING);b.n.paused();b.n.changed(false);b.report(STATE_ERROR);
    b.n.changed(true);b.advance(30000);check(b.plays==0,"pause before session acknowledgement");
    b=new OemBridge();b.owner=false;b.n.changed(true);b.fail();b.advance(100000);
    check(b.plays==0 && b.checks==6,"bounded probes while media center starts");
    b.owner=true;b.advance(45000);check(b.plays==1,"late media center consumed retry budget");
    b.advance(500000);check(b.plays==6,"six actual plays after late ownership");
    b=new OemBridge();b.n.requested();b.report(STATE_PAUSED);b.report(STATE_ERROR);
    b.n.changed(true);b.advance(1500);check(b.plays==1,"repeated initial pause masked error");
    b=new OemBridge();b.n.requested();b.report(STATE_PAUSED);b.n.paused();b.report(STATE_ERROR);
    b.n.changed(true);b.advance(50000);check(b.plays==0,"explicit pause beats duplicate");
    b=new OemBridge();b.n.requested();b.report(STATE_PAUSED);b.advance(4000);b.report(STATE_ERROR);
    b.n.changed(true);b.advance(50000);check(b.plays==0,"stale paused session");
    System.out.println("NetworkResume JVM checks passed");
  }
}''',
}

if __name__ == '__main__':
    with tempfile.TemporaryDirectory() as tmp:
        files = [SOURCE]
        for qualified, body in STUBS.items():
            package, name = qualified.rsplit('.', 1)
            path = Path(tmp, name + '.java')
            path.write_text(f'package {package};\n{body}', encoding='utf-8')
            files.append(path)
        subprocess.run(['javac', '-encoding', 'UTF-8', '-d', tmp, *files], check=True)
        subprocess.run(['java', '-cp', tmp, PACKAGE + '.ResumeChecks'], check=True)
