// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.*;
import com.arthenica.ffmpegkit.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * A time viewport with pinned track headers. Keep the scroll origin in seconds and
 * project only the visible interval, even for a day-long timeline at maximum zoom.
 */
final class TrackCanvas extends View {
    private static final double LIMIT=Tracks.LIMIT, MIN=Tracks.MIN;
    private static final double[] TICKS={.1,.2,.5,1,2,5,10,15,30,60,120,300,600,1200,1800,3600,7200,14400,21600};
    private static final int[] COLORS={0xff7062ca,0xff047968,0xffba4b71,0xff3169ac,0xff9b5d14,0xff7a46a6,
            0xff257240,0xffab4934,0xff266d86,0xff9a486f,0xff68599a,0xff947011};
    private final Main a;
    private final Tracks p;
    private final Runnable changed,beforeEdit;
    private Runnable scrub;
    private final float density;
    private final int ruler,row,slop;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final TextPaint font=new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path marker=new Path();
    private final ArrayList<Integer> order=new ArrayList<>();
    private final ScaleGestureDetector pinch;
    private float axis;
    private double offset;
    private int height;

    TrackCanvas(Main a,Tracks project,Runnable changed,Runnable beforeEdit){
        super(a);this.a=a;this.p=project;this.changed=changed;this.beforeEdit=beforeEdit;
        density=getResources().getDisplayMetrics().density;
        ruler=a.dp(36);row=a.dp(72);slop=ViewConfiguration.get(a).getScaledTouchSlop();
        setFocusable(true);setClickable(true);setBackground(a.round(a.panel,16));setClipToOutline(true);
        pinch=new ScaleGestureDetector(a,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            @Override public boolean onScale(ScaleGestureDetector d){
                float x=Math.max(axis,d.getFocusX());
                double anchor=seconds(x);
                p.zoom=clamp(p.zoom*d.getScaleFactor(),.005,600);
                panTo(anchor-(x-axis)/pps());
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        sync();
    }

    void onScrub(Runnable callback){scrub=callback;}
    void sync(){
        // The last video lane is composited over earlier layers and appears at the top.
        order.clear();
        for(int i=p.lanes.size()-1;i>=0;i--)if(p.lanes.get(i).video)order.add(i);
        for(int i=0;i<p.lanes.size();i++)if(!p.lanes.get(i).video)order.add(i);
        int h=ruler+row*Math.max(1,order.size())+a.dp(10);
        if(height!=h){height=h;requestLayout();}
        describe();
        if(getWidth()>0)center();
        invalidate();
    }
    private void describe(){
        String name=p.selectedLane>=0&&p.selectedLane<p.lanes.size()?p.lanes.get(p.selectedLane).name:"";
        setContentDescription("Multitrack timeline, "+name+", "+clock(p.cursor,true));
    }
    @Override protected void onMeasure(int w,int h){
        setMeasuredDimension(resolveSize(a.dp(340),w),resolveSize(height,h));
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        axis=Math.min(w*.32f,a.dp(w>=a.dp(650)?110:83));
        center();
    }
    private static double clamp(double n,double lo,double hi){return Math.max(lo,Math.min(hi,n));}
    private double pps(){return density*clamp(p.zoom,.005,600);}
    private double span(){return Math.max(1,getWidth()-axis)/pps();}
    private double maxShift(){
        return Math.max(0,Math.min(LIMIT-span(),Math.max(p.duration(),p.cursor)-span()*.65));
    }
    private double seconds(float x){return clamp(offset+(x-axis)/pps(),0,LIMIT);}
    private float px(double t){return (float)(axis+(t-offset)*pps());}
    private void panTo(double t){offset=clamp(t,0,maxShift());invalidate();}
    private void center(){panTo(p.cursor-span()*.5);}
    private static String clock(double t,boolean fraction){
        long hundredths=Math.round(t*100),s=hundredths/100;
        String time=s>=3600?String.format(Locale.US,"%d:%02d:%02d",s/3600,s/60%60,s%60)
                :String.format(Locale.US,"%d:%02d",s/60,s%60);
        return fraction?time+String.format(Locale.US,".%02d",hundredths%100):time;
    }
    private void text(Canvas c,String s,float x,float y,float w,int color,int size,boolean strong){
        if(w<8*density||s==null||s.isEmpty())return;
        font.setColor(color);font.setTextSize(size*density);
        font.setTypeface(strong?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
        c.drawText(TextUtils.ellipsize(s,font,w,TextUtils.TruncateAt.END).toString(),x,y,font);
    }
    private void rect(Canvas c,float l,float t,float r,float b,float radius,int color){
        paint.setColor(color);float rad=radius*density;
        c.drawRoundRect(l,t,r,b,rad,rad,paint);
    }
    @Override protected void onDraw(Canvas c){
        int w=getWidth(),h=getHeight();
        int grid=Appearance.mix(a.panel,a.ink,.12f);
        double period=TICKS[TICKS.length-1];
        for(double t:TICKS)if(t*pps()>=density*71){period=t;break;}
        c.save();c.clipRect(axis,0,w,h);
        for(long i=(long)Math.floor(offset/period);i*period<=Math.min(LIMIT,offset+span());i++){
            double t=i*period;float x=px(t);
            rect(c,x,ruler-density*7,x+density,h-density*9,0,grid);
            String label=clock(t,period<1);
            font.setTextSize(11*density);font.setTypeface(Typeface.DEFAULT);
            if(x>=axis&&x+font.measureText(label)+5*density<=w)
                text(c,label,x+3*density,ruler-13*density,67*density,a.muted,11,false);
            for(int j=1;j<5;j++){
                float minor=px(t+period*j/5);
                rect(c,minor,ruler-4*density,minor+density,ruler,0,grid);
            }
        }
        for(int n=0;n<order.size();n++){
            int i=order.get(n);Tracks.Lane lane=p.lanes.get(i);
            int top=ruler+n*row;
            if(i==p.selectedLane)rect(c,axis,top,w,top+row,0,Appearance.mix(a.panel,a.accent,.07f));
            rect(c,axis,top,w,top+density,0,grid);
            Tracks.Clip selected=null;
            for(int j=0;j<lane.clips.size();j++){
                Tracks.Clip clip=lane.clips.get(j);
                if(dragging()&&clip==moving)continue;
                if(i==p.selectedLane&&j==p.selectedClip)selected=clip;
                else drawClip(c,i,clip,clip.start,clip.in,clip.out,top,false);
            }
            if(selected!=null)drawClip(c,i,selected,selected.start,selected.in,selected.out,top,true);
            if(dragging()&&i==targetLane)drawClip(c,i,moving,start,from,to,top,true);
        }
        float x=px(p.cursor),y=11*density;
        rect(c,x-density,0,x+density,h-8*density,0,a.accent);
        paint.setColor(a.accent);marker.rewind();
        marker.moveTo(x-6*density,0);marker.lineTo(x+6*density,0);marker.lineTo(x,y);marker.close();c.drawPath(marker,paint);
        c.restore();
        text(c,clock(p.cursor,true),8*density,ruler-13*density,axis-10*density,a.accent,11,true);
        for(int n=0;n<order.size();n++){
            int i=order.get(n);Tracks.Lane lane=p.lanes.get(i);float top=ruler+n*row;
            int color=COLORS[i%COLORS.length];
            if(i==p.selectedLane)rect(c,0,top,axis-3*density,top+row,6,Appearance.mix(a.panel,color,a.light?.15f:.3f));
            rect(c,4*density,top+11*density,8*density,top+row-11*density,2,color);
            text(c,lane.name,13*density,top+29*density,axis-17*density,a.ink,12,true);
            String info=lane.locked?"Locked":lane.hidden&&lane.video?"Hidden":lane.mute?"Muted":lane.solo?"Solo":
                    (lane.video?"Video":"Audio")+" · "+lane.clips.size();
            text(c,info,13*density,top+48*density,axis-16*density,a.muted,10,false);
        }
        if(order.isEmpty())text(c,"Add a track to begin",axis+8*density,ruler+38*density,w-axis-12*density,a.muted,13,false);
        double max=maxShift();
        if(max>0){
            float width=(float)Math.max(18*density,(w-axis)*span()/(span()+max));
            float l=axis+(w-axis-width)*(float)Math.min(1,offset/max);
            rect(c,l,h-7*density,l+width,h-4*density,2,a.muted);
        }
    }
    private String uri(Tracks.Clip clip){return clip.source>=0&&clip.source<a.sources.size()?a.sources.get(clip.source):null;}
    private void drawClip(Canvas c,int i,Tracks.Clip clip,double at,double in,double out,float rowTop,boolean active){
        float left=px(at),right=Math.max(left+3*density,px(at+(out-in)/clip.speed));
        if(right<axis||left>getWidth())return;
        String uri=uri(clip);Media media=a.media.get(uri);
        float t=rowTop+5*density,b=rowTop+row-5*density;
        Tracks.Lane lane=p.lanes.get(i);
        int color=COLORS[i%COLORS.length];
        boolean quiet=lane.video?lane.hidden||clip.opacity==0:clip.mute||!p.audible(lane);
        if(quiet)color=Appearance.mix(color,0xff454551,.76f);
        float l=Math.max(axis,left),r=Math.min(getWidth(),right),grip=active&&!lane.locked?Math.min(12*density,(right-left)*.24f):0;
        float lo=Math.max(axis,left+grip),hi=Math.min(getWidth(),right-grip);
        // Avoid emitting extreme coordinates outside the hardware canvas at large zoom factors.
        float a0=Math.max(left,axis-12*density),a1=Math.min(right,getWidth()+12*density);
        rect(c,a0,t,a1,b,7,color);
        if(media!=null&&hi-lo>8*density){
            Asset asset=asset(uri,media,lane.video,clip.audioTrack);
            float band=t+24*density;
            c.save();c.clipRect(lo,band,hi,b-4*density);
            if(lane.video){
                Bitmap poster=a.thumbs.get(uri);
                float advance=54*density,first=left+(float)Math.floor((lo-left)/advance)*advance;
                paint.setAlpha(quiet?70:225);
                for(float x=first;x<hi;x+=advance){
                    double time=Math.min(out,in+(x+advance*.5-left)/pps()*clip.speed);
                    Bitmap frame=poster;
                    if(asset!=null&&asset.frames!=null){
                        int index=(int)clamp(time/asset.duration*asset.frames.length,0,asset.frames.length-1);
                        if(asset.frames[index]!=null)frame=asset.frames[index];
                    }
                    if(frame!=null&&!frame.isRecycled()){
                        float w=frame.getWidth(),h=frame.getHeight(),destH=b-band-4*density;
                        float scale=Math.max(advance/w,destH/h);
                        int dx=(int)((w-advance/scale)*.5),dy=(int)((h-destH/scale)*.5);
                        c.drawBitmap(frame,new Rect(dx,dy,(int)w-dx,(int)h-dy),new RectF(x,band,x+advance,b-4*density),paint);
                    }
                }
                paint.setAlpha(255);
            }else if(asset!=null&&asset.wave!=null){
                float center=(b+band-4*density)/2;
                paint.setColor(quiet?0x68ffffff:0xdfffffff);paint.setStrokeWidth(density*1.5f);
                double bins=asset.wave.length/asset.duration;
                for(float x=lo;x<hi;x+=2*density){
                    int n=(int)clamp((in+(x-left)*clip.speed/pps())*bins,0,asset.wave.length-1);
                    int end=(int)clamp(n+2*density*clip.speed/pps()*bins,n,asset.wave.length-1);
                    float peak=asset.wave[n];
                    for(int k=n+1;k<=end;k++)peak=Math.max(peak,asset.wave[k]);
                    float h=density*Math.max(.5f,15*peak);
                    c.drawLine(x,center-h,x,center+h,paint);
                }
            }
            c.restore();
        }
        text(c,media!=null?media.name:"Clip "+(clip.source+1),lo+5*density,t+16*density,hi-lo-10*density,Color.WHITE,11,true);
        if(active){
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2*density);
            rect(c,a0+density,t+density,a1-density,b-density,6,a.accent);
            paint.setStyle(Paint.Style.FILL);
            if(grip>2*density)for(float x:new float[]{left,right-grip})if(x+grip>=l&&x<=r){
                rect(c,x,t,x+grip,b,4,a.accent);
                float mid=x+grip/2;
                rect(c,mid-density,t+21*density,mid+density,b-21*density,1,Appearance.onAccent(a.accent));
            }
        }
    }

    private enum Action {IDLE, SEEK, PAN, MOVE, LEFT, RIGHT, PINCH}
    private Action action=Action.IDLE;
    private Tracks.Clip moving;
    private int downLane,downClip,targetLane;
    private float downX,downY,lastX,lastY;
    private double originalCursor,origin,start,from,to;
    private boolean moved;
    private long notified;
    private boolean dragging(){return moved&&(action==Action.MOVE||action==Action.LEFT||action==Action.RIGHT);}
    private int laneAt(float y){
        int n=(int)((y-ruler)/row);
        return y<ruler||n>=order.size()?-1:order.get(n);
    }
    private boolean contains(Tracks.Clip clip,float x){
        float left=px(clip.start);return x>=left&&x<=Math.max(px(clip.end()),left+3*density);
    }
    private int clipAt(int i,float x){
        if(i<0||x<axis)return -1;
        Tracks.Lane lane=p.lanes.get(i);
        if(i==p.selectedLane&&p.clip()!=null&&contains(p.clip(),x))return p.selectedClip;
        for(int j=lane.clips.size()-1;j>=0;j--)if(contains(lane.clips.get(j),x))return j;
        return -1;
    }
    private void begin(float x,float y){
        downX=x;downY=y;originalCursor=p.cursor;origin=offset;moved=false;
        downLane=targetLane=laneAt(y);downClip=clipAt(downLane,x);
        moving=null;action=Action.PAN;
        if(y<ruler&&x>=axis)action=Action.SEEK;
        else if(downClip>=0&&p.selectedLane==downLane&&p.selectedClip==downClip&&!p.lane().locked){
            moving=p.clip();start=moving.start;from=moving.in;to=moving.out;
            double edge=Math.min(moving.length()*pps()*.24,19*density);
            action=x-px(moving.start)<edge?Action.LEFT:px(moving.end())-x<edge?Action.RIGHT:Action.MOVE;
        }
        if(action!=Action.PAN)getParent().requestDisallowInterceptTouchEvent(true);
    }
    private void tap(float x){
        if(downLane>=0){
            // Repeated taps cycle clips that cover the same point.
            if(downClip>=0&&downClip==p.selectedClip&&downLane==p.selectedLane){
                List<Tracks.Clip> clips=p.lane().clips;
                for(int n=1;n<clips.size();n++){
                    int k=(downClip+clips.size()-n)%clips.size();
                    if(contains(clips.get(k),x)){downClip=k;break;}
                }
            }
            p.selectedLane=downLane;p.selectedClip=downClip;
        }
        if(x>=axis)p.cursor=seconds(x);
        else if(downLane<0)center();
        performClick();
    }
    private double snap(double t){
        double limit=Math.min(7*density/pps(),.18),best=t;
        if(Math.abs(t-originalCursor)<limit){best=originalCursor;limit=Math.abs(t-originalCursor);}
        for(Tracks.Lane lane:p.lanes)for(Tracks.Clip clip:lane.clips){
            if(clip==moving)continue;
            double d=Math.abs(clip.start-t);
            if(d<limit){best=clip.start;limit=d;}
            d=Math.abs(clip.end()-t);
            if(d<limit){best=clip.end();limit=d;}
        }
        return best;
    }
    private void motion(float x,float y){
        if(action==Action.PAN){panTo(origin-(x-downX)/pps());return;}
        if(action==Action.SEEK)p.cursor=seconds(x);
        else if(dragging()){
            double delta=(x-downX)/pps()+offset-origin;
            if(action==Action.MOVE){
                int dest=laneAt(y);
                targetLane=dest>=0&&p.lanes.get(dest).video==p.lane().video&&!p.lanes.get(dest).locked?dest:downLane;
                double pos=moving.start+delta,head=snap(pos),tail=snap(pos+moving.length())-moving.length();
                if(head==pos&&Math.abs(tail-pos)>1e-9)head=tail;
                start=clamp(head,0,LIMIT-moving.length());
                p.cursor=start;
            }else if(action==Action.LEFT){
                start=clamp(snap(moving.start+delta),Math.max(0,moving.start-moving.in/moving.speed),moving.end()-MIN);
                from=Math.max(0,moving.in+(start-moving.start)*moving.speed);
                p.cursor=start;
            }else{
                Media media=a.media.get(uri(moving));
                double duration=media==null?moving.out:Math.max(moving.out,media.input.duration);
                double end=clamp(snap(moving.end()+delta),start+MIN,Math.min(LIMIT,start+(duration-from)/moving.speed));
                to=Math.min(duration,from+(end-start)*moving.speed);p.cursor=end;
            }
        }
        long now=SystemClock.uptimeMillis();
        if(scrub!=null&&now-notified>=100){notified=now;scrub.run();}
        invalidate();
    }
    // While dragging near either edge, continue revealing more of the timeline.
    private final Runnable scrollEdge=new Runnable(){
        public void run(){
            if(!dragging()&&action!=Action.SEEK)return;
            int dir=lastX<axis+9*density?-1:lastX>getWidth()-9*density?1:0;
            if(dir==0)return;
            double old=offset;
            offset=clamp(old+dir*3*density/pps(),0,Math.max(0,LIMIT-span()));
            if(offset==old)return;
            motion(lastX,lastY);postOnAnimation(this);
        }
    };
    private void commit(){
        if(moving==null||p.clip()!=moving||p.lane().locked||p.lanes.get(targetLane).locked)return;
        if(targetLane==downLane&&start==moving.start&&from==moving.in&&to==moving.out)return;
        double cursor=p.cursor;
        p.cursor=originalCursor;beforeEdit.run();p.cursor=cursor;
        moving.start=start;moving.in=from;moving.out=to;moving.clampFades();
        if(targetLane!=downLane){
            p.lane().clips.remove(moving);p.selectedLane=targetLane;
            p.selectedClip=p.lane().clips.size();p.lane().clips.add(moving);
        }
    }
    @Override public boolean performClick(){super.performClick();return true;}
    @Override public boolean onTouchEvent(MotionEvent event){
        int eventType=event.getActionMasked();float x=event.getX(),y=event.getY();
        pinch.onTouchEvent(event);
        if(eventType==MotionEvent.ACTION_DOWN){
            begin(x,y);return true;
        }
        if(eventType==MotionEvent.ACTION_POINTER_DOWN){
            removeCallbacks(scrollEdge);
            getParent().requestDisallowInterceptTouchEvent(true);
            if(dragging())p.cursor=originalCursor;
            action=Action.PINCH;moving=null;invalidate();return true;
        }
        if(eventType==MotionEvent.ACTION_MOVE&&action!=Action.PINCH&&action!=Action.IDLE){
            if(!moved&&Math.hypot(x-downX,y-downY)>slop){
                if(action==Action.PAN&&Math.abs(y-downY)>Math.abs(x-downX)){action=Action.IDLE;return true;}
                moved=true;getParent().requestDisallowInterceptTouchEvent(true);
            }
            if(moved){
                lastX=x;lastY=y;motion(x,y);removeCallbacks(scrollEdge);
                if(action!=Action.PAN)postOnAnimation(scrollEdge);
            }
        }
        if(eventType==MotionEvent.ACTION_UP||eventType==MotionEvent.ACTION_CANCEL){
            removeCallbacks(scrollEdge);getParent().requestDisallowInterceptTouchEvent(false);
            boolean notify=action!=Action.IDLE&&(!moved||action!=Action.PAN);
            if(eventType==MotionEvent.ACTION_CANCEL){
                p.cursor=originalCursor;notify=dragging()||action==Action.SEEK;
            }else if(action!=Action.PINCH&&action!=Action.IDLE){
                if(!moved)tap(x);
                else{
                    motion(x,y);
                    if(dragging())commit();
                }
            }
            action=Action.IDLE;moving=null;moved=false;invalidate();
            if(notify){describe();changed.run();}
        }
        return true;
    }
    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info){
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.SeekBar");
        float end=(float)Math.max(1,Math.max(p.cursor,p.duration()));
        info.setRangeInfo(new AccessibilityNodeInfo.RangeInfo(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT,0,end,(float)p.cursor));
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
        if(p.cursor<end)info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        if(p.cursor>0)info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
    }
    @Override public boolean performAccessibilityAction(int action,Bundle args){
        double t;
        if(action==AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId()&&args!=null)
            t=args.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,Float.NaN);
        else if(action==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)t=p.cursor+.1;
        else if(action==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)t=p.cursor-.1;
        else return super.performAccessibilityAction(action,args);
        if(!Double.isFinite(t))return false;
        p.cursor=clamp(t,0,Math.max(1,Math.max(p.cursor,p.duration())));
        sync();changed.run();return true;
    }
    @Override public boolean onKeyDown(int keyCode,KeyEvent key){
        if(keyCode==KeyEvent.KEYCODE_DPAD_LEFT||keyCode==KeyEvent.KEYCODE_DPAD_RIGHT){
            p.cursor=clamp(p.cursor+(keyCode==KeyEvent.KEYCODE_DPAD_LEFT?-1:1)*(key.isShiftPressed()?1:.1),0,LIMIT);
        }else if((keyCode==KeyEvent.KEYCODE_DPAD_UP||keyCode==KeyEvent.KEYCODE_DPAD_DOWN)&&!order.isEmpty()){
            int i=order.indexOf(p.selectedLane)+(keyCode==KeyEvent.KEYCODE_DPAD_UP?-1:1);
            p.selectedLane=order.get((int)clamp(i,0,order.size()-1));p.selectedClip=-1;
        }else return super.onKeyDown(keyCode,key);
        sync();changed.run();return true;
    }

    private record Key(String uri,long bytes,double duration,int stream){}
    private record Asset(double duration,Bitmap[] frames,float[] wave){
        int bytes(){
            int n=64+(wave==null?0:wave.length*4);
            if(frames!=null)for(Bitmap b:frames)if(b!=null)n+=b.getAllocationByteCount();
            return n;
        }
    }
    private static final LruCache<Key,Asset> cache=new LruCache<>(12*1024*1024){
        @Override protected int sizeOf(Key key,Asset value){return value.bytes();}
    };
    private static final ExecutorService decoder=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"Prism timeline images");t.setPriority(Thread.MIN_PRIORITY);return t;
    });
    private final HashSet<Key> requested=new HashSet<>();
    private final ArrayList<Future<?>> jobs=new ArrayList<>();
    private volatile FFmpegSession current;
    private volatile boolean closed;
    private Asset asset(String uri,Media media,boolean video,int track){
        if(uri==null||!(media.input.duration>0)||!Double.isFinite(media.input.duration))return null;
        Key key=new Key(uri,media.size,media.input.duration,video?-1:track);
        Asset cached=cache.get(key);
        if(cached==null&&!closed&&requested.add(key)){
            jobs.add(decoder.submit(()->{
                if(closed||cache.get(key)!=null){if(!closed)postInvalidate();return;}
                try{
                    Asset value=video?frames(key):wave(key);
                    if(!closed&&value!=null){cache.put(key,value);postInvalidate();}
                }catch(Exception|OutOfMemoryError|LinkageError ignored){
                    // The editor can still display the filename and timing for unsupported decoders.
                }
            }));
        }
        return cached;
    }
    private Asset frames(Key key)throws Exception{
        Bitmap[] frames=new Bitmap[10];
        try(MediaMetadataRetriever m=new MediaMetadataRetriever()){
            m.setDataSource(a,Uri.parse(key.uri));
            for(int i=0;i<frames.length&&!closed;i++){
                long time=(long)(key.duration*(i+.5)/frames.length*1e6);
                int option=key.duration<60?MediaMetadataRetriever.OPTION_CLOSEST:MediaMetadataRetriever.OPTION_CLOSEST_SYNC;
                frames[i]=m.getScaledFrameAtTime(time,option,144,88);
            }
        }
        return new Asset(key.duration,frames,null);
    }
    private Asset wave(Key key)throws Exception{
        File raw=File.createTempFile("prism-track-",".pcm",a.getCacheDir());
        try{
            Uri uri=Uri.parse(key.uri);
            String path="file".equals(uri.getScheme())?uri.getPath():FFmpegKitConfig.getSafParameterForRead(a,uri);
            // Rectify the waveform before downsampling to retain high-frequency amplitude.
            // This bounds temporary data at 800 bytes per second, regardless of the source rate.
            String[] args={"-v","error","-nostdin","-y","-protocol_whitelist","file,pipe,crypto,data,concat,subfile,saf",
                    "-i",path,"-map","0:a:"+key.stream,"-t",Double.toString(Math.min(key.duration,LIMIT)),
                    "-af","aformat=channel_layouts=mono,aeval=abs(val(0))","-ac","1","-ar","400","-f","s16le",raw.getPath()};
            FFmpegSession own=FFmpegSession.create(args);
            current=own;
            if(closed)return null;
            FFmpegKitConfig.ffmpegExecute(own);
            long samples=raw.length()/2;
            if(closed||!ReturnCode.isSuccess(own.getReturnCode())||samples==0)return null;
            float[] bins=new float[(int)Math.min(24000,samples)];
            float max=.001f;
            try(InputStream in=new BufferedInputStream(new FileInputStream(raw))){
                for(long i=0;i<samples&&!closed;i++){
                    int lo=in.read(),hi=in.read();
                    if(hi<0)break;
                    float amplitude=Math.abs((short)(lo|hi<<8))/32768f;
                    int n=(int)(i*bins.length/samples);
                    bins[n]=Math.max(bins[n],amplitude);max=Math.max(max,amplitude);
                }
            }
            for(int i=0;i<bins.length;i++)bins[i]=(float)Math.sqrt(bins[i]/max);
            return new Asset(Math.min(key.duration,LIMIT),null,bins);
        }finally{current=null;raw.delete();}
    }
    @Override protected void onAttachedToWindow(){super.onAttachedToWindow();closed=false;}
    @Override protected void onDetachedFromWindow(){
        closed=true;removeCallbacks(scrollEdge);
        FFmpegSession s=current;
        if(s!=null&&s.getReturnCode()==null)FFmpegKit.cancel(s.getSessionId());
        for(Future<?> task:jobs)task.cancel(true);
        jobs.clear();requested.clear();super.onDetachedFromWindow();
    }
}
