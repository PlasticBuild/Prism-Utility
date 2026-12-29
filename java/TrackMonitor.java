// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.widget.ImageView;
import java.util.ArrayList;
import java.util.List;

/** Fast scrub monitor for layer geometry. The render preview uses the complete filter graph. */
final class TrackMonitor extends ImageView {
    private record Layer(String uri,long at,double scale,double x,double y,double alpha){}
    private record Scene(int w,int h,List<Layer> layers){}
    record Still(Scene scene,Bitmap image){}
    private final Main a;
    private final Runnable capture=this::capture;
    private final Paint pending=new Paint(Paint.ANTI_ALIAS_FLAG);
    private Scene next;
    private volatile boolean closed;
    private boolean running,unavailable;
    TrackMonitor(Main host){
        super(host);a=host;setScaleType(ScaleType.FIT_CENTER);setBackground(a.round(Color.BLACK,15));
        setClipToOutline(true);setContentDescription("Layer preview at playhead");
        pending.setColor(0xffd0d0d8);pending.setTextSize(a.dp(14));pending.setTextAlign(Paint.Align.CENTER);
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        if(getDrawable()==null)c.drawText(unavailable?"Use Preview to see all layers":"Loading frame…",getWidth()*.5f,getHeight()*.5f,pending);
    }
    void close(){closed=true;removeCallbacks(capture);setImageDrawable(null);}
    void show(Tracks p){
        if(closed)return;
        // Only visible layers affect the frame. Keep it through a fold, a panel switch or a mix edit.
        float fit=Math.min(960f/Math.max(p.width,p.height),1);
        int w=Math.max(1,Math.round(p.width*fit)),h=Math.max(1,Math.round(p.height*fit));
        double t=p.cursor==p.duration()?Math.max(0,p.cursor-.001):p.cursor;
        ArrayList<Layer> layers=new ArrayList<>();
        for(var lane:p.lanes)if(lane.video&&!lane.hidden)for(var c:lane.clips){
            if(t<c.start||t>=c.end()||c.opacity==0)continue;
            double alpha=c.opacity;
            if(c.fadeIn>0)alpha*=Math.min(1,(t-c.start)/c.fadeIn);
            if(c.fadeOut>0)alpha*=Math.min(1,(c.end()-t)/c.fadeOut);
            long at=(long)(1e6*(c.in+(t-c.start)*c.speed));
            layers.add(new Layer(a.sources.get(c.source),at,c.scale,c.x,c.y,alpha));
        }
        next=new Scene(w,h,layers);
        if(!running){
            removeCallbacks(capture);
            if(!restoreFrame())postDelayed(capture,36);
        }
    }
    private boolean restoreFrame(){
        Still last=a.studio.still;
        if(last==null||!last.scene.equals(next))return false;
        setContentDescription("Layer preview at playhead");
        setImageBitmap(last.image);
        return true;
    }
    private void capture(){
        if(closed||restoreFrame())return;
        unavailable=false;running=true;
        Scene scene=next;
        int w=scene.w,h=scene.h;
        a.workers.execute(()->{
            Bitmap b=null;boolean failed=false;
            try{
                b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);b.eraseColor(Color.BLACK);
                Canvas surface=new Canvas(b);Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
                for(var layer:scene.layers){
                    if(closed)break;
                    try(MediaMetadataRetriever media=new MediaMetadataRetriever()){
                        media.setDataSource(a,Uri.parse(layer.uri));
                        Bitmap frame=media.getScaledFrameAtTime(layer.at,MediaMetadataRetriever.OPTION_CLOSEST,w,h);
                        if(frame==null){failed=true;continue;}
                        float factor=(float)(layer.scale*Math.min((double)w/frame.getWidth(),(double)h/frame.getHeight()));
                        float fw=frame.getWidth()*factor,fh=frame.getHeight()*factor;
                        float x=(float)((w-fw)*layer.x),y=(float)((h-fh)*layer.y);
                        paint.setAlpha((int)Math.round(255*layer.alpha));
                        surface.drawBitmap(frame,null,new RectF(x,y,x+fw,y+fh),paint);frame.recycle();
                    }catch(Exception ignored){failed=true;}
                }
            }catch(OutOfMemoryError|RuntimeException ignored){failed=true;}
            Bitmap result=failed?null:b;
            a.ui.post(()->{
                running=false;
                if(!closed){
                    if(result!=null){
                        setContentDescription("Layer preview at playhead");
                        a.studio.still=new Still(scene,result);
                        setImageBitmap(result);
                    }else{
                        unavailable=true;setImageDrawable(null);invalidate();
                        setContentDescription("Use Preview to see all layers");
                    }
                    if(!scene.equals(next))post(capture);
                }else if(result!=null)result.recycle();
            });
        });
    }
}
