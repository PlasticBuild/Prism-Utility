// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.widget.ImageView;
import java.util.*;

/** Fast scrub monitor for layer geometry. The render preview uses the complete filter graph. */
final class TrackMonitor extends ImageView {
    private final Main a;
    private final Runnable capture=this::capture;
    private Tracks next;
    private int revision;
    private volatile boolean closed;
    private boolean running;
    TrackMonitor(Main host){
        super(host);a=host;setScaleType(ScaleType.FIT_CENTER);setBackground(a.round(Color.BLACK,15));
        setClipToOutline(true);setContentDescription("Layer preview at playhead");
    }
    void close(){closed=true;removeCallbacks(capture);setImageDrawable(null);}
    void show(Tracks p){
        if(closed)return;
        next=p;revision++;
        if(!running){removeCallbacks(capture);postDelayed(capture,36);}
    }
    private void capture(){
        if(closed)return;
        running=true;
        int version=revision;Tracks p=next.copy();
        ArrayList<String> paths=new ArrayList<>(a.sources);
        float fit=Math.min(960f/Math.max(p.width,p.height),1);
        int w=Math.max(1,Math.round(p.width*fit)),h=Math.max(1,Math.round(p.height*fit));
        a.workers.execute(()->{
            Bitmap b=null;boolean failed=false;
            try{
                b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);b.eraseColor(Color.BLACK);
                Canvas surface=new Canvas(b);Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
                double t=p.cursor==p.duration()?Math.max(0,p.cursor-.001):p.cursor;
                for(var lane:p.lanes)if(lane.video&&!lane.hidden)for(var c:lane.clips){
                    if(closed||t<c.start||t>=c.end()||c.opacity==0)continue;
                    try(MediaMetadataRetriever media=new MediaMetadataRetriever()){
                        media.setDataSource(a,Uri.parse(paths.get(c.source)));
                        long at=(long)(1e6*(c.in+(t-c.start)*c.speed));
                        Bitmap frame=media.getScaledFrameAtTime(at,MediaMetadataRetriever.OPTION_CLOSEST,w,h);
                        if(frame==null){failed=true;continue;}
                        float factor=(float)(c.scale*Math.min((double)w/frame.getWidth(),(double)h/frame.getHeight()));
                        float fw=frame.getWidth()*factor,fh=frame.getHeight()*factor;
                        float x=(float)((w-fw)*c.x),y=(float)((h-fh)*c.y);
                        double alpha=c.opacity;
                        if(c.fadeIn>0)alpha*=Math.min(1,(t-c.start)/c.fadeIn);
                        if(c.fadeOut>0)alpha*=Math.min(1,(c.end()-t)/c.fadeOut);
                        paint.setAlpha((int)Math.round(255*alpha));
                        surface.drawBitmap(frame,null,new RectF(x,y,x+fw,y+fh),paint);frame.recycle();
                    }catch(Exception ignored){failed=true;}
                }
                if(failed){
                    paint.setColor(Color.WHITE);paint.setTextSize(Math.max(8,Math.min(w/27f,h/9f)));
                    paint.setShadowLayer(3,1,1,Color.BLACK);surface.drawText("Use Preview to see all layers",w*.034f,h*.92f,paint);
                }
            }catch(OutOfMemoryError|RuntimeException ignored){}
            Bitmap result=b;
            a.ui.post(()->{
                running=false;
                if(!closed&&result!=null)setImageBitmap(result);else if(result!=null)result.recycle();
                if(!closed&&version!=revision)post(capture);
            });
        });
    }
}
