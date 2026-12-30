package com.cvencent.fnmusic.zeekr.oem;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.*;
import android.widget.*;
import java.util.function.IntConsumer;

/** A fixed close button and a scrollable body share the player's usable window. */
final class DriveMenu extends Dialog {
  final Deck d;
  final LinearLayout panel, rows;
  final ScrollView scroll;
  private final View.OnLayoutChangeListener resize=(v,l,t,r,b,ol,ot,or,ob)->fit();

  DriveMenu(Deck deck,String title){
    super(deck.host,android.R.style.Theme_Material_Dialog_NoActionBar);
    d=deck;
    panel=d.col();panel.setGravity(Gravity.TOP);panel.setBackground(d.glass.panel(28));
    panel.setPadding(d.dp(24),d.dp(12),d.dp(24),d.dp(20));
    LinearLayout head=d.row();panel.addView(head,d.wide(64));
    TextView heading=d.label(title,25,Deck.INK);heading.setTypeface(Typeface.DEFAULT_BOLD);
    head.addView(heading,d.weight());
    TextView close=d.button("关闭",v->dismiss());d.size(close,19);close.setTextColor(Cockpit.ACCENT);
    head.addView(close,d.fixed(84,52));
    scroll=new ScrollView(d.host);scroll.setVerticalScrollBarEnabled(true);
    rows=d.col();rows.setGravity(Gravity.TOP);scroll.addView(rows);
    panel.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(panel);
    Window w=getWindow();w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
    w.setDimAmount(.58f);w.setGravity(Gravity.CENTER);w.setWindowAnimations(0);
    setCanceledOnTouchOutside(true);
  }
  TextView note(String message){
    TextView note=d.label(message,17,Deck.SOFT);note.setSingleLine(false);note.setEllipsize(null);
    note.setLineSpacing(d.dp(4),1);note.setPadding(d.dp(6),d.dp(6),d.dp(6),d.dp(12));
    rows.addView(note,new LinearLayout.LayoutParams(-1,-2));
    return note;
  }
  void item(String title,String value,boolean active,Runnable action){
    LinearLayout row=d.row();row.setBackground(active?d.glass.surface(16,true):d.ripple(0,16));
    row.setPadding(d.dp(14),0,d.dp(14),0);row.setFocusable(true);row.setSelected(active);
    d.glass.press(row);row.setOnClickListener(v->{dismiss();action.run();});
    TextView name=d.label(title,20,active?Cockpit.ACCENT:Deck.INK);
    name.setSingleLine(false);name.setEllipsize(null);row.addView(name,new LinearLayout.LayoutParams(0,-2,1));
    TextView state=d.label(value,18,Cockpit.ACCENT);state.setGravity(Gravity.CENTER_VERTICAL|Gravity.END);
    state.setSingleLine(false);state.setEllipsize(null);state.setVisibility(value.isEmpty()?View.GONE:View.VISIBLE);
    row.addView(state,new LinearLayout.LayoutParams(-2,-2));
    if(rows.getChildCount()>0 && rows.getChildAt(rows.getChildCount()-1) instanceof LinearLayout){
      View line=new View(d.host);line.setBackgroundColor(0x20fff8f4);
      LinearLayout.LayoutParams lp=d.wide(1);lp.leftMargin=lp.rightMargin=d.dp(14);rows.addView(line,lp);
    }
    rows.addView(row,new LinearLayout.LayoutParams(-1,-2));
  }
  void choose(String[] names,int selected,IntConsumer pick){
    for(int i=0;i<names.length;i++){
      int index=i;item(names[i],i==selected?"当前":"",i==selected,()->pick.accept(index));
    }
    show();
  }
  private void fit(){
    int width=Math.min(d.dp(546),d.root.getWidth()-d.insetRight-d.dp(32));
    int limit=d.root.getHeight()-d.insetTop-d.insetBottom-d.dp(24);
    if(width<=d.dp(80) || limit<=0)return;
    panel.setPadding(d.dp(24),d.dp(12),d.dp(24),d.dp(20));
    LinearLayout head=(LinearLayout)panel.getChildAt(0);head.setLayoutParams(d.wide(64));
    d.size((TextView)head.getChildAt(0),25);d.size((TextView)head.getChildAt(1),19);
    head.getChildAt(1).setLayoutParams(d.fixed(84,52));
    int inner=width-panel.getPaddingLeft()-panel.getPaddingRight();
    for(int i=0;i<rows.getChildCount();i++){
      View child=rows.getChildAt(i);
      if(child instanceof TextView)d.size((TextView)child,17);
      if(!(child instanceof LinearLayout))continue;
      LinearLayout row=(LinearLayout)child;
      row.setMinimumHeight(d.dp(62));row.setPadding(d.dp(14),d.dp(9),d.dp(14),d.dp(9));
      TextView name=(TextView)row.getChildAt(0),state=(TextView)row.getChildAt(1);
      d.size(name,20);d.size(state,18);state.setPadding(d.dp(10),0,0,0);
      state.setMaxWidth((inner-d.dp(28))/2);
    }
    rows.measure(View.MeasureSpec.makeMeasureSpec(inner,View.MeasureSpec.EXACTLY),View.MeasureSpec.UNSPECIFIED);
    Window window=getWindow();WindowManager.LayoutParams p=window.getAttributes();
    p.width=width;p.height=Math.min(limit,rows.getMeasuredHeight()+d.dp(64)+panel.getPaddingTop()+panel.getPaddingBottom());
    p.y=(d.insetTop-d.insetBottom)/2;p.x=-d.insetRight/2;window.setAttributes(p);
  }
  @Override public void show(){
    if(d.host.isFinishing() || d.host.isDestroyed() || !d.root.isAttachedToWindow())return;
    if(d.menu!=null && d.menu!=this)d.menu.dismiss();
    d.menu=this;fit();super.show();d.root.addOnLayoutChangeListener(resize);
    panel.post(()->{if(isShowing())d.glass.enter(panel,12,215);});
  }
  @Override protected void onStop(){
    d.root.removeOnLayoutChangeListener(resize);if(d.menu==this)d.menu=null;super.onStop();
  }
}
