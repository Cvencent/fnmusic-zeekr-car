package com.cvencent.fnmusic.zeekr.oem;

import android.graphics.Rect;
import android.view.*;
import android.view.accessibility.*;
import java.lang.reflect.Field;
import java.util.*;

/** Reads only the labels and actions of this Activity's own Flutter widget tree.
 * No AccessibilityService, global settings, account values, coordinates for taps or network session. */
final class MusicSurface {
  static final class Entry {
    final int id, actions;
    final String label;
    final Rect rect;
    final boolean edit;
    boolean selected;
    Entry(int id,int actions,String label,Rect rect,boolean edit){
      this.id=id; this.actions=actions; this.label=label; this.rect=rect; this.edit=edit;
    }
    boolean tap(){return (actions & 1)!=0;}
    // Only the final label determines these strings. Never retain the Flutter node.
    private String cachedTitle, cachedSub;
    String title(){
      if(cachedTitle==null){
        int i=label.indexOf('\n');
        cachedTitle=(i<0?label:label.substring(0,i)).trim();
      }
      return cachedTitle;
    }
    String sub(){
      if(cachedSub==null){
        int i=label.indexOf('\n');
        cachedSub=i<0?"":label.substring(i+1).trim().replace('\n',' ');
      }
      return cachedSub;
    }
  }
  static final class Page {
    final ArrayList<Entry> items=new ArrayList<>();
    Entry editor, scroll, horizontal, songList;
    float listOffset, listEnd;
    int editors, width, height;
    int searchTop=-1; // Computed once per immutable semantics snapshot.
    Entry named(String text){for(Entry e:items) if(text.equals(e.label))return e;return null;}
    boolean has(String text){return named(text)!=null;}
    boolean tabs(){return has("首页") && has("媒体库") && has("设置");}
    private boolean hasLibraryHeading(){return has("音乐库")||has("全部歌曲");}
    private boolean hasHomeHeading(){return has("飞牛音乐")||has("漫游")||has("最近添加专辑")||has("最近添加歌曲");}
    boolean library(){return tabs() && hasLibraryHeading();}
    boolean home(){return tabs() && hasHomeHeading() && !hasLibraryHeading() && !has("退出登录");}
    boolean search(){return editors==1 && has("取消");}
    boolean albums(){return has("新建歌单") && !tabs();}
    Entry action(String text){
      Entry label=named(text); if(label==null||label.tap())return label;
      for(Entry e:items) if(e.tap() && e.label.isEmpty() && e.rect.contains(label.rect.centerX(),label.rect.centerY()) && e.rect.width()<=label.rect.width()*2+8 && e.rect.height()<=label.rect.height()*2+8)return e;
      return null;
    }
    // Only the collection header pairs its play action with shuffle. When it scrolls
    // away the remaining play button belongs to the paused mini player.
    Entry collectionAction(String name){
      Entry shuffle=action("随机");
      if(shuffle==null)return null;
      if("随机".equals(name))return shuffle;
      if(!"播放".equals(name))return null;
      for(Entry e:items){
        if(!"播放".equals(e.label) || !e.tap())continue;
        if(Math.abs(e.rect.centerY()-shuffle.rect.centerY()) <= Math.max(e.rect.height(),shuffle.rect.height())/2)
          return e;
      }
      return null;
    }
    Entry back(){
      if(tabs() || editors!=0)return null;
      for(Entry e:items){
        Rect r=e.rect;
        if(e.tap() && (e.label.isEmpty()||e.label.equals("返回")) && r.left>=0 && r.centerX()<width*.15f && r.centerY()<height*.30f && r.width()>0 && r.width()<width*.19f && r.height()<=r.width()*1.5f && r.height()>=r.width()*.7f)return e;
      }
      return null;
    }
    Entry glass(){
      if(editors!=0 || !tabs() || has("对话框"))return null;
      boolean inLibrary=hasLibraryHeading();
      if(!inLibrary && (!hasHomeHeading() || has("退出登录")))return null;
      Entry title=named(inLibrary?"音乐库":"飞牛音乐"),found=null;
      if(title==null || title.rect.top>height*.24f)return null;
      for(Entry e:items){
        Rect r=e.rect;
        if(!e.tap() || e.edit || !(e.label.isEmpty() || e.label.equals("搜索")) || r.centerX()<width*.86f || r.right>width || r.top<0
            || r.width()<=0 || r.width()>width*.17f || r.height()>r.width()*1.25f || r.height()<r.width()*.8f
            || Math.abs(r.centerY()-title.rect.centerY())>title.rect.height()/3)continue;
        if(found!=null)return null;
        found=e;
      }
      return found;
    }
    boolean sameViewport(Page other){
      if(other==null || width!=other.width || height!=other.height || items.size()!=other.items.size()
          || listOffset!=other.listOffset || listEnd!=other.listEnd || scroll==null || other.scroll==null
          || scroll.id!=other.scroll.id || scroll.actions!=other.scroll.actions || !scroll.rect.equals(other.scroll.rect))return false;
      for(int i=0;i<items.size();i++){
        Entry a=items.get(i),b=other.items.get(i);
        if(a.id!=b.id || a.actions!=b.actions || a.edit!=b.edit || a.selected!=b.selected || !a.rect.equals(b.rect) || !a.label.equals(b.label))return false;
      }
      return true;
    }
    String key(){
      StringBuilder s=new StringBuilder();
      for(Entry e:items)if(!e.label.isEmpty() || e.edit)s.append(e.id).append(e.selected?'*':':').append(e.label).append('|');
      return s.toString();
    }
  }
  private final View root;
  private View view;
  private AccessibilityNodeProvider provider;
  private final Map<String,Field> fields=new HashMap<>();
  private boolean enabled;
  MusicSurface(View root){this.root=root;}
  private static Field accessible(Class<?> type,String name)throws ReflectiveOperationException{
    Field f=type.getDeclaredField(name);f.setAccessible(true);return f;
  }
  private Object read(Object from,String name)throws ReflectiveOperationException{
    Field f=fields.get(name);
    if(f==null){f=accessible(from.getClass(),name);fields.put(name,f);}
    return f.get(from);
  }
  // Keep only field metadata. Read the live values on every pass, including
  // every click check, without map lookups or boxing primitive flags/actions.
  private static final class NodeFields {
    final Class<?> type;
    final Field flags,rect,label,actions;
    final boolean primitiveFlags,primitiveActions;
    NodeFields(Class<?> type)throws ReflectiveOperationException{
      this.type=type;
      flags=accessible(type,"flags");rect=accessible(type,"globalRect");
      label=accessible(type,"label");actions=accessible(type,"actions");
      primitiveFlags=flags.getType()==int.class || flags.getType()==long.class;
      primitiveActions=actions.getType()==int.class;
    }
  }
  private NodeFields nodeFields;
  static View find(View v){
    if(v.getClass().getName().equals("io.flutter.embedding.android.FlutterView"))return v;
    if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++){View child=find(g.getChildAt(i));if(child!=null)return child;}}
    return null;
  }
  Page snapshot() throws ReflectiveOperationException {
    Page p=new Page();
    if(view==null)view=find(root);
    if(view==null||!view.isAttachedToWindow())return p;
    Object bridge=read(view,"accessibilityBridge");if(bridge==null)return p;
    if(provider!=bridge){provider=(AccessibilityNodeProvider)bridge;enabled=false;}
    Map<?,?> tree=(Map<?,?>)read(bridge,"flutterSemanticsTree");
    if(tree.isEmpty()){
      if(!enabled){
        // Only the in-process Flutter engine. Android's accessibility state is never changed.
        ((AccessibilityManager.AccessibilityStateChangeListener)read(bridge,"accessibilityStateChangeListener")).onAccessibilityStateChanged(true);
        enabled=true;
      }
      return p;
    }
    enabled=false;p.width=view.getWidth();p.height=view.getHeight();
    for(Map.Entry<?,?> row:tree.entrySet()){
      Object node=row.getValue();
      NodeFields f=nodeFields;
      if(f==null || f.type!=node.getClass())nodeFields=f=new NodeFields(node.getClass());
      long flags=f.primitiveFlags?f.flags.getLong(node):((Number)f.flags.get(node)).longValue();
      if((flags & (1L<<13))!=0) continue;
      Rect r=(Rect)f.rect.get(node);if(r==null||!r.intersects(0,0,p.width,p.height))continue;
      boolean edit=(flags & 16)!=0;
      String label=edit?"":Objects.toString(f.label.get(node),"").trim();
      int actions=f.primitiveActions?f.actions.getInt(node):(Integer)f.actions.get(node);
      // Keep unlabeled scroll containers even when they are not tappable.
      if(!edit && label.isEmpty() && (actions & (1|12|48))==0)continue;
      Entry e=new Entry((Integer)row.getKey(),actions,label,new Rect(r),edit);
      e.selected=(flags & 4L)!=0; // Flutter SemanticsFlag.isSelected
      if(edit){p.editors++;p.editor=e;}
      if((actions&48)!=0){
        if(p.scroll==null||r.height()>p.scroll.rect.height())p.scroll=e;
        // The modal sheet and its song list both scroll. Only the inner list has finite offsets.
        if((Integer)read(node,"scrollChildren")>0 && (p.songList==null || r.height()>p.songList.rect.height())){
          float offset=(Float)read(node,"scrollPosition"), end=(Float)read(node,"scrollExtentMax");
          if(Float.isFinite(offset) && Float.isFinite(end)){p.songList=e;p.listOffset=offset;p.listEnd=end;}
        }
      }
      if((actions&12)!=0 && r.height()>p.height*.20 && (p.horizontal==null||r.top<p.horizontal.rect.top))p.horizontal=e;
      if(edit||!label.isEmpty()||e.tap())p.items.add(e);
    }
    p.items.sort((a,b)->a.rect.top==b.rect.top?Integer.compare(a.rect.left,b.rect.left):Integer.compare(a.rect.top,b.rect.top));
    return p;
  }
  boolean hasQuery(Page page,String term){
    if(!page.search() || page.editor==null || provider==null)return false;
    try{
      Object editor=((Map<?,?>)read(provider,"flutterSemanticsTree")).get(page.editor.id);
      return editor!=null && term.equals(read(editor,"value"));
    }catch(ReflectiveOperationException|RuntimeException unavailable){return false;}
  }
  private int generation;
  boolean search(String q,java.util.function.BooleanSupplier valid,java.util.function.Consumer<Boolean> ready){
    return search(q,valid,ready,null);
  }
  boolean search(String q,java.util.function.BooleanSupplier valid,java.util.function.Consumer<Boolean> ready,java.util.function.Consumer<Page> cleared){
    int request=++generation;
    try{
      Page p=snapshot();if(!p.search() || p.editor==null)return false;
      int editor=p.editor.id;
      provider.performAction(editor,AccessibilityNodeInfo.ACTION_CLICK,null);
      // Flutter updates its text client and semantics on later frames. A cached
      // connection may belong to the previous search, even with a new label.
      view.postDelayed(new Runnable(){
        int attempts;
        // Re-enter even an identical manual query. Otherwise the editor can acknowledge
        // a submission without triggering a new Flutter search or replacing old rows.
        boolean clear=cleared!=null && !hasQuery(p,"");
        public void run(){
          if(request!=generation || !valid.getAsBoolean() || !view.isAttachedToWindow())return;
          try{
            Page page=snapshot();
            if(!page.search() || page.editor.id!=editor){ready.accept(false);return;}
            Object node=((Map<?,?>)read(provider,"flutterSemanticsTree")).get(editor);
            if(clear && node!=null && Objects.toString(read(node,"value"),"").isEmpty()){
              clear=false;attempts=0;cleared.accept(page);
            }
            if(!clear && node!=null && q.equals(read(node,"value"))){
              android.view.inputmethod.InputConnection input=view.onCreateInputConnection(new android.view.inputmethod.EditorInfo());
              if(input!=null){
                android.view.inputmethod.ExtractedText text=input.getExtractedText(new android.view.inputmethod.ExtractedTextRequest(),0);
                if(text!=null && text.text!=null && q.contentEquals(text.text) && input.performEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)){ready.accept(true);return;}
              }
            }else if(attempts%5==0){
              android.os.Bundle args=new android.os.Bundle();
              args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,clear?"":q);
              provider.performAction(editor,AccessibilityNodeInfo.ACTION_SET_TEXT,args);
            }
            if(++attempts<24){view.postDelayed(this,90);return;}
          }catch(ReflectiveOperationException|RuntimeException ex){EventLog.log("搜索","飞牛搜索框未就绪");}
          ready.accept(false);
        }
      },80);
      return true;
    }catch(ReflectiveOperationException|RuntimeException ex){return false;}
  }
  boolean doAction(Entry entry,int action){
    if(entry==null||provider==null)return false;
    try{return doAction(snapshot(),entry,action);}
    catch(ReflectiveOperationException | RuntimeException unavailable){return false;}
  }
  // Only a snapshot taken in this same main-thread callback can be reused.
  boolean doAction(Page fresh,Entry entry,int action){
    if(entry==null || provider==null || fresh.editors>1)return false;
    try{
      if(action==AccessibilityNodeInfo.ACTION_CLICK){
        for(Entry e:fresh.items)if(e.id==entry.id && e.tap() && e.label.equals(entry.label) && !e.edit && (entry.label.length()>0 || e.rect.equals(entry.rect)))return provider.performAction(e.id,action,null);
      }else if((fresh.scroll!=null && fresh.scroll.id==entry.id)||(fresh.horizontal!=null && fresh.horizontal.id==entry.id)||(fresh.songList!=null && fresh.songList.id==entry.id))return provider.performAction(entry.id,action,null);
    }catch(RuntimeException ignored){}
    return false;
  }
}
