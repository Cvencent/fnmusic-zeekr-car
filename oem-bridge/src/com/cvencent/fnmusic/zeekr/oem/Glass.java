package com.cvencent.fnmusic.zeekr.oem;

import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Build;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import java.util.WeakHashMap;

/** Only the backdrop is sampled. Never capture the Flutter or login surface. */
final class Glass {
  final Deck deck;
  final WeakHashMap<Pane,Boolean> panes=new WeakHashMap<>();
  final DecelerateInterpolator ease=new DecelerateInterpolator(2f);
  Bitmap road, album, stage, fallback, artwork;
  Glass(Deck d){deck=d;}
  boolean motion(){
    return deck.motionEnabled && !deck.conserve && deck.getWindowVisibility()==View.VISIBLE
        && (Build.VERSION.SDK_INT<26 ? android.provider.Settings.Global.getFloat(deck.host.getContentResolver(),"animator_duration_scale",1f)>0 : ValueAnimator.areAnimatorsEnabled());
  }
  void enter(View v,int rise,int duration){
    v.animate().cancel();v.setAlpha(1);v.setTranslationY(0);
    if(!motion() || !v.isShown())return;
    v.setAlpha(.45f);v.setTranslationY(deck.dp(rise));
    v.animate().alpha(1).translationY(0).setInterpolator(ease).setDuration(duration).start();
  }
  void press(View v){
    v.setOnTouchListener((button,event)->{
      int action=event.getActionMasked();
      if(action!=MotionEvent.ACTION_DOWN && action!=MotionEvent.ACTION_UP && action!=MotionEvent.ACTION_CANCEL)return false;
      boolean down=action==MotionEvent.ACTION_DOWN;
      button.animate().cancel();
      if(!motion()){button.setScaleX(1);button.setScaleY(1);return false;}
      float scale=down?Math.max(.94f,1-deck.dp(5)/(float)Math.max(1,button.getWidth())):1;
      button.animate().scaleX(scale).scaleY(scale).setInterpolator(ease).setDuration(down?85:175).start();
      return false;
    });
  }
  void refresh(){
    for(Pane pane:panes.keySet())if(pane!=null)pane.invalidateSelf();
    refreshAmbient();
    refreshBackdrop();
  }
  private Bitmap ambientSource;
  private int ambientWidth,ambientHeight;
  // The backdrop is already blurred to 80 px. Blend the stationary tint once
  // at the window aspect ratio instead of shading the entire window every frame.
  void refreshAmbient(){
    if(deck.cockpit==null)return;
    Bitmap light=album!=null?album:road;
    int w=deck.root.getWidth(),h=deck.root.getHeight();
    if(w<=0 || h<=0 || (light==ambientSource && w==ambientWidth && h==ambientHeight))return;
    ambientSource=light;ambientWidth=w;ambientHeight=h;
    if(light==null){swap(deck.cockpit.ambient,null);return;}
    float ratio=320f/Math.max(w,h);
    int width=Math.max(1,Math.round(w*ratio)),height=Math.max(1,Math.round(h*ratio));
    Bitmap merged=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
    Canvas canvas=new Canvas(merged);canvas.drawColor(Deck.NIGHT);
    float scale=Math.max(width/(float)light.getWidth(),height/(float)light.getHeight());
    float dx=(width-light.getWidth()*scale)/2,dy=(height-light.getHeight()*scale)/2;
    Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
    canvas.drawBitmap(light,null,new RectF(dx,dy,width-dx,height-dy),paint);
    paint.setShader(new LinearGradient(0,0,0,height,new int[]{0xad121017,0xb3110e15,0xe6110e15,0xf4111017},null,Shader.TileMode.CLAMP));
    canvas.drawRect(0,0,width,height,paint);
    merged.setHasAlpha(false);
    swap(deck.cockpit.ambient,merged);
  }
  void refreshBackdrop(){
    Bitmap next=deck.full?artwork:stage;
    if(next==null && !deck.b.title.isEmpty())next=fallback;
    // Never blend the previous track into a newly selected cover or its placeholder.
    if(deck.backdrop.getTag()==next)return;
    deck.backdrop.setTag(next);
    deck.backdrop.setImageBitmap(next);
  }
  private void swap(ImageView target,Bitmap bitmap){
    if(target.getTag()==bitmap)return;
    Drawable prev=target.getDrawable();target.setTag(bitmap);
    if(bitmap==null){target.setImageDrawable(null);return;}
    Drawable next=new BitmapDrawable(target.getResources(),bitmap);
    if(prev instanceof TransitionDrawable)prev=((TransitionDrawable)prev).getDrawable(1);
    if(prev==null || !target.isShown() || !motion()){
      target.setImageDrawable(next);
      if(prev==null && target.isShown())enter(target,0,340);
    }else{
      TransitionDrawable blend=new TransitionDrawable(new Drawable[]{prev,next});
      target.setImageDrawable(blend);blend.startTransition(420);
    }
  }
  Drawable panel(int radius){return new Pane(radius,null,null);}
  Drawable shortcut(View image,View button){return new Pane(18,image,button);}
  Drawable surface(int radius,boolean active){
    GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,active?
        new int[]{0x52ff9b93,0x25ff8690}:new int[]{0x20fff8f2,0x0bfffafa});
    g.setCornerRadius(deck.dp(radius));g.setStroke(Math.max(1,deck.dp(.8f)),active?0x58ffb8ac:0x27fff8f3);
    return new RippleDrawable(ColorStateList.valueOf(0x36ffffff),g,deck.round(Deck.INK,radius));
  }
  /** For the home shortcuts, sample the exact center-cropped region below the button. */
  final class Pane extends Drawable {
    final View source,button;
    final float radius;
    final Paint p=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.ANTI_ALIAS_FLAG);
    int opacity=255;
    final RectF box=new RectF();final Matrix transform=new Matrix();
    final int[] a=new int[2],b=new int[2];
    LinearGradient wash,edge;Bitmap sampled;BitmapShader shader;
    Pane(int r,View source,View button){this.source=source;this.button=button;radius=deck.dp(r);panes.put(this,true);}
    protected void onBoundsChange(Rect r){
      if(r.isEmpty())return;
      box.set(r);box.inset(1,1);
      wash=new LinearGradient(0,0,r.width()*.45f,r.height(),source!=null?0x7435293a:0xb5342c37,source!=null?0xad1c1923:0xc51b1821,Shader.TileMode.CLAMP);
      edge=new LinearGradient(0,0,0,r.height(),0x65fff5e9,0x1affffff,Shader.TileMode.CLAMP);
    }
    public void draw(Canvas c){
      if(box.isEmpty())return;
      Bitmap light=source!=null?road:album!=null?album:road;
      p.setStyle(Paint.Style.FILL);p.setShader(null);p.setColor(Deck.NIGHT);p.setAlpha(opacity);c.drawRoundRect(box,radius,radius,p);
      if(light!=null && !light.isRecycled()){
        if(sampled!=light){shader=new BitmapShader(light,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);sampled=light;}
        if(source!=null){
          source.getLocationInWindow(a);button.getLocationInWindow(b);
          float s=Math.max(source.getWidth()/(float)light.getWidth(),source.getHeight()/(float)light.getHeight());
          transform.setScale(s,s);transform.postTranslate(a[0]-b[0]+(source.getWidth()-s*light.getWidth())/2,a[1]-b[1]+(source.getHeight()-s*light.getHeight())/2);
        }else{
          float s=Math.max(box.width()/light.getWidth(),box.height()/light.getHeight());
          transform.setScale(s,s);transform.postTranslate((box.width()-s*light.getWidth())*.5f,(box.height()-s*light.getHeight())*.44f);
        }
        shader.setLocalMatrix(transform);p.setShader(shader);c.drawRoundRect(box,radius,radius,p);
      }
      p.setShader(wash);c.drawRoundRect(box,radius,radius,p);
      p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(1,deck.dp(.85f)));p.setShader(edge);c.drawRoundRect(box,radius,radius,p);
    }
    public void setAlpha(int value){opacity=value;invalidateSelf();}
    public void setColorFilter(ColorFilter filter){p.setColorFilter(filter);invalidateSelf();}
    public int getOpacity(){return PixelFormat.TRANSLUCENT;}
  }
}
