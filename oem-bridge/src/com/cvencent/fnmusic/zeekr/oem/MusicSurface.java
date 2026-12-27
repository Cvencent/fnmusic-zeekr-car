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
    Entry(int id,int actions,String label,Rect rect,boolean edit){
      this.id=id; this.actions=actions; this.label=label; this.rect=rect; this.edit=edit;
    }
    boolean tap(){return (actions & 1)!=0;}
    String title(){return label.split("\n",2)[0].trim();}
    String sub(){int i=label.indexOf('\n');return i<0?"":label.substring(i+1).trim().replace('\n',' ');}
  }
  static final class Page {
    final ArrayList<Entry> items=new ArrayList<>();
    Entry editor, scroll, horizontal;
    int editors, width, height;
    Entry named(String text){for(Entry e:items) if(text.equals(e.label))return e;return null;}
    boolean has(String text){return named(text)!=null;}
    boolean tabs(){return has("首页") && has("媒体库") && has("设置");}
    boolean library(){return tabs() && (has("音乐库")||has("全部歌曲"));}
    boolean home(){return tabs() && (has("飞牛音乐")||has("漫游")||has("最近添加歌曲")) && !library() && !has("退出登录");}
    boolean search(){return editors==1 && has("取消");}
    boolean albums(){return has("新建歌单") && !tabs();}
    Entry action(String text){
      Entry label=named(text); if(label==null||label.tap())return label;
      for(Entry e:items) if(e.tap() && e.label.isEmpty() && e.rect.contains(label.rect.centerX(),label.rect.centerY()) && e.rect.width()<=label.rect.width()*2+8 && e.rect.height()<=label.rect.height()*2+8)return e;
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
      if(!home()&&!library())return null;
      for(Entry e:items) if(e.tap() && (e.label.isEmpty()||e.label.equals("搜索")) && e.rect.centerX()>width*.86 && e.rect.top<height*.26 && e.rect.width()<width*.17 && e.rect.height()<=e.rect.width()*1.6)return e;
      return null;
    }
    String key(){
      StringBuilder s=new StringBuilder();
      for(Entry e:items)if(!e.label.isEmpty() || e.edit)s.append(e.id).append(':').append(e.label).append('|');
      return s.toString();
    }
  }
  private final View root;
  private View view;
  private AccessibilityNodeProvider provider;
  private final Map<String,Field> fields=new HashMap<>();
  private boolean enabled;
  MusicSurface(View root){this.root=root;}
  private Object read(Object from,String name)throws ReflectiveOperationException{
    Field f=fields.get(name);
    if(f==null){f=from.getClass().getDeclaredField(name);f.setAccessible(true);fields.put(name,f);}
    return f.get(from);
  }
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
      Object node=row.getValue();long flags=((Number)read(node,"flags")).longValue();
      if((flags & (1L<<13))!=0) continue;
      Rect r=(Rect)read(node,"globalRect");if(r==null||!r.intersects(0,0,p.width,p.height))continue;
      boolean edit=(flags & 16)!=0;
      String label=edit?"":Objects.toString(read(node,"label"),"").trim();
      int actions=(Integer)read(node,"actions");
      Entry e=new Entry((Integer)row.getKey(),actions,label,new Rect(r),edit);
      if(edit){p.editors++;p.editor=e;}
      if((actions&48)!=0 && (p.scroll==null||r.height()>p.scroll.rect.height()))p.scroll=e;
      if((actions&12)!=0 && r.height()>p.height*.20 && (p.horizontal==null||r.top<p.horizontal.rect.top))p.horizontal=e;
      if(edit||!label.isEmpty()||e.tap())p.items.add(e);
    }
    p.items.sort((a,b)->a.rect.top==b.rect.top?Integer.compare(a.rect.left,b.rect.left):Integer.compare(a.rect.top,b.rect.top));
    return p;
  }
  boolean search(String q){
    try{
      Page p=snapshot();if(!p.search() || p.editor==null)return false;
      android.os.Bundle args=new android.os.Bundle();
      args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,q);
      if(!provider.performAction(p.editor.id,AccessibilityNodeInfo.ACTION_SET_TEXT,args))return false;
      Object plugin=read(view,"textInputPlugin");
      android.view.inputmethod.InputConnection input=(android.view.inputmethod.InputConnection)plugin.getClass().getMethod("getLastInputConnection").invoke(plugin);
      if(input==null)input=view.onCreateInputConnection(new android.view.inputmethod.EditorInfo());
      return input!=null && input.performEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
    }catch(ReflectiveOperationException|RuntimeException ex){return false;}
  }
  boolean doAction(Entry entry,int action){
    if(entry==null||provider==null)return false;
    try{
      Page fresh=snapshot();
      if(fresh.editors>1)return false;
      if(action==AccessibilityNodeInfo.ACTION_CLICK){
        for(Entry e:fresh.items)if(e.id==entry.id && e.tap() && e.label.equals(entry.label) && !e.edit && (entry.label.length()>0 || e.rect.equals(entry.rect)))return provider.performAction(e.id,action,null);
      }else if((fresh.scroll!=null && fresh.scroll.id==entry.id)||(fresh.horizontal!=null && fresh.horizontal.id==entry.id))return provider.performAction(entry.id,action,null);
    }catch(ReflectiveOperationException|RuntimeException ignored){}
    return false;
  }
}
