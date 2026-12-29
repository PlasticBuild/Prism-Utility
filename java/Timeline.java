package com.plasticbuild.prism;

import android.app.AlertDialog;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.text.InputType;
import android.view.*;
import android.widget.*;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegKitConfig;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Trim and crop editors use display coordinates, including the source rotation. */
public final class Timeline {
    private static final ExecutorService images = Executors.newFixedThreadPool(2);
    private static final int MATCH=-1, WRAP=-2;
    private static String secs(double t) { return String.format(Locale.US,"%.3f",t); }
    private static String clock(double t) { return String.format(Locale.US,"%d:%02d.%03d",(int)t/60,(int)t%60,Math.round(t*1000)%1000); }
    private static double clamp(double x,double lo,double hi) { return Math.max(lo,Math.min(hi,x)); }
    private static LinearLayout row(Main a) {
        LinearLayout l=new LinearLayout(a);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    private static TextView btn(Main a,String s,Runnable action) {
        TextView t=a.text(s,14,a.accent,true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(a.dp(12),a.dp(10),a.dp(12),a.dp(10));
        t.setMinHeight(a.dp(44));
        t.setBackground(a.round(a.soft,14));
        t.setOnClickListener(v -> action.run());
        return t;
    }
    private static void grow(LinearLayout parent, View v) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,WRAP,1);
        lp.setMargins(((Main)parent.getContext()).dp(3),0,((Main)parent.getContext()).dp(3),0);
        parent.addView(v,lp);
    }
    private static LinearLayout column(Main a) {
        LinearLayout l=row(a);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(a.panel);
        l.setPadding(a.dp(16),a.dp(16),a.dp(16),a.dp(12));
        return l;
    }
    private static AlertDialog show(Main a, LinearLayout l) {
        ScrollView scroll=new ScrollView(a);
        scroll.addView(l,MATCH,WRAP);
        AlertDialog d=new AlertDialog.Builder(a).setView(scroll).create();
        d.show();
        if (d.getWindow()!=null) {
            int available=a.getWindowManager().getCurrentWindowMetrics().getBounds().width();
            d.getWindow().setLayout(Math.min(a.dp(740),available),WRAP);
            d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        return d;
    }
    public static void trim(Main a, Uri uri, double duration, Map<String,String> opts, Runnable refresh) {
        if (!(duration>0)) {a.toast("The selected file has no known duration"); return;}
        new Cutter(a,uri,duration,opts,refresh);
    }
    private static final class Cutter {
        final Main a;
        final Uri uri;
        final double duration;
        final VideoView player;
        final Strip strip;
        final EditText start,end;
        final TextView span,play;
        final LinearLayout chips;
        final ArrayList<double[]> cuts=new ArrayList<>();
        int selected;
        boolean ready,playing;
        volatile boolean closed;
        volatile FFmpegSession session;
        AlertDialog dialog;
        final Runnable tick=new Runnable() {
            @Override public void run() {
                if (!playing || closed) return;
                strip.pos=player.getCurrentPosition()/1000.0;
                strip.invalidate();
                if (strip.pos>=strip.end-0.01) pause();
                else player.postDelayed(this,40);
            }
        };
        Cutter(Main a, Uri uri,double duration,Map<String,String> opts,Runnable refresh) {
            this.a=a; this.uri=uri; this.duration=duration;
            boolean audio=a.tool.matches("acut|audio|aedit");
            try {cuts.addAll(Commands.ranges(opts.get("ranges"),duration,false));}
            catch (IllegalArgumentException ignored) {}
            if (cuts.isEmpty()) cuts.add(new double[]{0,duration});
            LinearLayout body=column(a);
            body.addView(a.text(audio?"Audio timeline":"Video timeline",21,a.ink,true));
            span=a.text("",13,a.muted,false);
            span.setPadding(0,a.dp(6),0,a.dp(9));
            body.addView(span);
            player=new VideoView(a);
            FrameLayout frame=new FrameLayout(a);
            frame.setBackgroundColor(Color.BLACK);
            frame.addView(player,new FrameLayout.LayoutParams(MATCH,MATCH,Gravity.CENTER));
            int height=a.getWindowManager().getCurrentWindowMetrics().getBounds().height();
            body.addView(frame,MATCH,audio?1:Math.min(a.dp(242),height/4));
            strip=new Strip(this);
            strip.setContentDescription("Trim handles and play position");
            body.addView(strip,MATCH,a.dp(86));
            LinearLayout fields=row(a);
            start=field("Start"); end=field("End");
            grow(fields,start); grow(fields,end);
            play=btn(a,"Play",this::toggle);
            fields.addView(play);
            body.addView(fields);
            body.addView(a.text("Start and end in seconds. Drag either handle or tap to seek.",12,a.muted,false));
            HorizontalScrollView sc=new HorizontalScrollView(a);
            chips=row(a);
            sc.addView(chips);
            body.addView(sc,MATCH,WRAP);
            LinearLayout actions=row(a);
            grow(actions,btn(a,"+ Section",() -> {
                if (!read()) return;
                double from=strip.end<duration-0.01?strip.end:0;
                cuts.add(new double[]{from,duration});
                select(cuts.size()-1);
            }));
            grow(actions,btn(a,"Delete",() -> {
                cuts.remove(selected);
                if (cuts.isEmpty()) cuts.add(new double[]{0,duration});
                select(Math.min(selected,cuts.size()-1));
            }));
            body.addView(actions);
            if(a.tool.matches("vedit|aedit")){
                LinearLayout edits=row(a);
                grow(edits,btn(a,"Split here",()->{
                    if(!read())return;
                    double t=strip.pos;
                    if(t-strip.start<.01 || strip.end-t<.01){
                        a.toast("Tap inside the section to place the playhead before splitting.");
                        return;
                    }
                    cuts.set(selected,new double[]{strip.start,t});
                    cuts.add(selected+1,new double[]{t,strip.end});
                    select(selected+1);
                }));
                grow(edits,btn(a,"Duplicate",()->{
                    if(!read())return;
                    cuts.add(selected+1,cuts.get(selected).clone());
                    select(selected+1);
                }));
                a.gap(body,5);body.addView(edits);
                LinearLayout order=row(a);
                grow(order,btn(a,"Move earlier",()->move(-1)));
                grow(order,btn(a,"Move later",()->move(1)));
                a.gap(body,5);body.addView(order);
                body.addView(a.text("Sections play in order. Removing sections uses their original times.",12,a.muted,false));
            }
            CheckBox remove=new CheckBox(a);
            remove.setTextColor(a.ink);
            remove.setText("Remove selected sections instead");
            remove.setChecked("true".equals(opts.get("remove")));
            body.addView(remove);
            LinearLayout controls=row(a);
            grow(controls,btn(a,"Cancel",() -> dialog.dismiss()));
            grow(controls,btn(a,"Apply",() -> {
                if (!read()) return;
                StringJoiner parts=new StringJoiner(",");
                for (double[] r:cuts) parts.add(secs(r[0])+"-"+secs(r[1]));
                try { Commands.ranges(parts.toString(),duration,remove.isChecked()); }
                catch (IllegalArgumentException e) {a.toast(e.getMessage());return;}
                opts.put("ranges",parts.toString());
                if(remove.isChecked()) opts.put("remove","true"); else opts.remove("remove");
                dialog.dismiss();
                refresh.run();
            }));
            body.addView(controls);
            dialog=show(a,body);
            dialog.setOnDismissListener(d -> {
                closed=true;
                player.removeCallbacks(tick);
                player.stopPlayback();
                FFmpegSession old=session;
                if (old!=null && old.getReturnCode()==null) FFmpegKit.cancel(old.getSessionId());
            });
            select(0);
            player.setOnPreparedListener(mp -> { if(!closed) { ready=true; seek(strip.start); } });
            player.setOnCompletionListener(mp -> pause());
            player.setOnErrorListener((mp,w,e) -> { ready=false; play.setText("N/A"); return true; });
            player.setVideoURI(uri);
            images.execute(audio ? this::waveform : this::thumbs);
        }
        EditText field(String label) {
            EditText e=new EditText(a);
            e.setSingleLine(); e.setHint(label);
            e.setContentDescription(label+" in seconds");
            e.setTextSize(15); e.setTextColor(a.ink); e.setHintTextColor(a.muted);
            e.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
            e.setSelectAllOnFocus(true);
            e.setOnEditorActionListener((v,id,event) -> { if(read()) seek(strip.start);return false; });
            return e;
        }
        void move(int by){
            if(!read())return;
            int to=selected+by;
            if(to<0 || to>=cuts.size()){a.toast("No section in that direction.");return;}
            Collections.swap(cuts,selected,to);
            select(to);
        }
        void select(int i) {
            pause(); selected=i;
            strip.start=cuts.get(i)[0]; strip.end=cuts.get(i)[1]; update(); seek(strip.start);
            chips.removeAllViews();
            for (int j=0;j<cuts.size();j++) {
                final int k=j;
                TextView t=btn(a,"Section "+(j+1),() -> { if(read()) select(k); });
                if (i!=j) {t.setBackground(null); t.setTextColor(a.muted);}
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(WRAP,WRAP);
                lp.setMargins(0,a.dp(8),a.dp(5),a.dp(8));
                chips.addView(t,lp);
                if(i==j)t.post(()->{
                    if(!closed && t.getParent()==chips && chips.getParent() instanceof HorizontalScrollView sc)
                        sc.smoothScrollTo(Math.max(0,t.getLeft()-(sc.getWidth()-t.getWidth())/2),0);
                });
            }
        }
        void update() {
            cuts.set(selected,new double[]{strip.start,strip.end});
            start.setText(secs(strip.start));
            end.setText(secs(strip.end));
            span.setText(clock(strip.end-strip.start)+" selected   ·   "+clock(duration)+" total");
            strip.invalidate();
        }
        boolean read() {
            try {
                double from=Double.parseDouble(start.getText().toString().replace(',','.'));
                double to=Double.parseDouble(end.getText().toString().replace(',','.'));
                if (from>=0 && from<to && to<=duration+0.001 && from<duration) {
                    strip.start=from;strip.end=Math.min(to,duration);update();return true;
                }
            } catch(NumberFormatException ignored) {}
            a.toast("Use a start before the end, up to "+secs(duration)+" seconds");
            return false;
        }
        void pause() {
            player.removeCallbacks(tick);
            if(ready && player.isPlaying()) player.pause();
            playing=false; play.setText("Play");
        }
        void seek(double sec) {
            strip.pos=sec;
            if(ready) player.seekTo((int)(sec*1000));
            strip.invalidate();
        }
        void toggle() {
            if(playing) {pause();return;}
            if(!ready) {a.toast("Playback unavailable. You can still set cut times.");return;}
            if(!read()) return;
            if(strip.pos<strip.start || strip.pos>=strip.end-0.05) seek(strip.start);
            playing=true; play.setText("Pause"); player.start();
            player.postDelayed(tick,100);
        }
        void thumbs() {
            try(MediaMetadataRetriever retriever=new MediaMetadataRetriever()) {
                retriever.setDataSource(a,uri);
                for(int i=0;i<strip.frames.length && !closed;i++) {
                    int ix=i;
                    Bitmap b=retriever.getScaledFrameAtTime((long)(duration*1e6*(i+0.5)/strip.frames.length),MediaMetadataRetriever.OPTION_CLOSEST_SYNC,224,160);
                    strip.post(() -> { if (!closed) {strip.frames[ix]=b;strip.invalidate();} });
                }
            } catch(Exception ignored) {}
        }
        void waveform() {
            File temp=null;
            try {
                if (closed) return;
                temp=File.createTempFile("prism_wave_",".raw",a.getCacheDir());
                File raw=temp;
                String path="file".equals(uri.getScheme())?uri.getPath():FFmpegKitConfig.getSafParameterForRead(a,uri);
                String[] args={"-v","error","-nostdin","-y","-protocol_whitelist","file,pipe,crypto,data,concat,subfile,saf","-i",path,"-map","0:a:0","-ac","1","-ar","2000","-f","s16le",raw.getPath()};
                session=FFmpegKit.executeWithArgumentsAsync(args, done -> {
                    try {
                        if (closed || !ReturnCode.isSuccess(done.getReturnCode())) return;
                        float[] bins=new float[1000];
                        long samples=raw.length()/2;
                        try (InputStream in=new BufferedInputStream(new FileInputStream(raw))) {
                            for(long i=0;i<samples && !closed;i++) {
                                int lo=in.read(),hi=in.read();
                                if(hi<0) break;
                                int n=(int)(i*bins.length/samples);
                                bins[n]=Math.max(bins[n],Math.abs((short)(lo|hi<<8))/32768f);
                            }
                        }
                        strip.post(() -> { if (!closed) {strip.wave=bins;strip.invalidate();} });
                    } catch(IOException ignored) {} finally {raw.delete();}
                });
                if(closed) FFmpegKit.cancel(session.getSessionId());
            } catch(Exception | LinkageError ignored) { if(temp!=null) temp.delete(); }
        }
    }

    private static final class Strip extends View {
        final Cutter c;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        final Bitmap[] frames=new Bitmap[10];
        float[] wave;
        double start,end,pos;
        int drag;
        Strip(Cutter c) {super(c.a); this.c=c;}
        float x(double t){return c.a.dp(9)+(float)(t/c.duration)*(getWidth()-c.a.dp(18));}
        @Override protected void onDraw(Canvas canvas) {
            Main a=c.a; int h=getHeight(),w=getWidth(),top=a.dp(10),bottom=h-top;
            float left=x(start),right=x(end),unit=(x(c.duration)-x(0))/frames.length;
            p.setColor(a.soft);
            canvas.drawRect(x(0),top,x(c.duration),bottom,p);
            for(int i=0;i<frames.length;i++) {
                Bitmap b=frames[i];
                if (b==null) continue;
                float center=b.getWidth()/2f, cy=b.getHeight()/2f;
                float scale=Math.max(unit/b.getWidth(),(bottom-top)/(float)b.getHeight());
                int dx=Math.max(1,(int)(unit/scale/2)),dy=Math.max(1,(int)((bottom-top)/scale/2));
                canvas.drawBitmap(b,new Rect((int)center-dx,(int)cy-dy,(int)center+dx,(int)cy+dy),
                    new RectF(x(0)+unit*i,top,x(0)+unit*(i+1),bottom),p);
            }
            if (wave!=null) {
                p.setColor(a.ink);
                for(int i=0;i<wave.length;i++) {
                    float peak=(float)Math.sqrt(wave[i])*(h/2f-top);
                    float xx=x(i*c.duration/wave.length);
                    canvas.drawLine(xx,h/2f-peak,xx,h/2f+peak,p);
                }
            }
            p.setColor(0xa8000000);
            canvas.drawRect(x(0),top,left,bottom,p);canvas.drawRect(right,top,x(c.duration),bottom,p);
            p.setColor(a.accent);
            int r=a.dp(7);
            for(float xx:new float[]{left,right}) canvas.drawRoundRect(xx-r,top,xx+r,bottom,r/2f,r/2f,p);
            canvas.drawRect(left,top,right,top+a.dp(3),p);canvas.drawRect(left,bottom-a.dp(3),right,bottom,p);
            p.setColor(0xff222222);
            for(float xx:new float[]{left,right}) canvas.drawRect(xx-a.dp(1),h/2f-r,xx+a.dp(1),h/2f+r,p);
            p.setColor(Color.WHITE);canvas.drawRect(x(pos)-a.dp(1),0,x(pos)+a.dp(1),h,p);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            int action=e.getActionMasked();
            float x=e.getX();
            if (action==MotionEvent.ACTION_DOWN) {
                getParent().requestDisallowInterceptTouchEvent(true);
                c.pause();
                float dl=Math.abs(x-x(start)),dr=Math.abs(x-x(end));
                drag=Math.min(dl,dr)>c.a.dp(23)?0:dl<=dr?1:2;
            }
            if(action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_UP) {
                getParent().requestDisallowInterceptTouchEvent(false);
                if (action==MotionEvent.ACTION_UP) performClick();
                return true;
            }
            double t=clamp((x-x(0))/(x(c.duration)-x(0)),0,1)*c.duration;
            if (drag==1) t=start=clamp(t,0,end-0.001);
            if (drag==2) t=end=clamp(t,start+0.001,c.duration);
            if (drag!=0) c.update();
            c.seek(t);
            return true;
        }
        @Override public boolean performClick() {super.performClick();return true;}
    }

    public static void crop(Main a,Uri uri,int width,int height,Map<String,String> opts,Runnable refresh) {
        if (width<2 || height<2) {a.toast("Video dimensions unavailable");return;}
        LinearLayout body=column(a);
        body.addView(a.text("Crop video",21,a.ink,true));
        TextView dimensions=a.text("",14,a.muted,false);
        dimensions.setPadding(0,a.dp(8),0,a.dp(4)); body.addView(dimensions);
        CropBox crop=new CropBox(a,width,height,dimensions,opts.get("crop"));
        int available=a.getWindowManager().getCurrentWindowMetrics().getBounds().height();
        body.addView(crop,MATCH,Math.max(a.dp(192),Math.min(available/2,a.dp(420))));
        TextView tip=a.text("Drag corners to resize. Drag inside the frame to reposition.",13,a.muted,false);
        tip.setPadding(0,a.dp(4),0,a.dp(12)); body.addView(tip);
        String[] labels={"Freeform","Source","Square","Landscape","Portrait","16:9","9:16","4:3","4:5","5:4","3:2","21:9","1.43:1","1.66:1","1.78:1","1.85:1","2:1","2.35:1","2.39:1","2.7:1","2.76:1"};
        double[] ratios={0,width/(double)height,1,3./2,2./3,16./9,9./16,4./3,4./5,5./4,3./2,21./9,1.43,1.66,1.78,1.85,2,2.35,2.39,2.7,2.76};
        TextView ratio=btn(a,"Aspect ratio   ·   Freeform  ▾",()->{});
        ratio.setOnClickListener(v -> new AlertDialog.Builder(a).setTitle("Aspect ratio").setItems(labels,(d,i) -> {
            crop.ratio(ratios[i]);ratio.setText("Aspect ratio   ·   "+labels[i]+"  ▾");
        }).show());
        body.addView(ratio,MATCH,WRAP);
        LinearLayout controls=row(a);controls.setPadding(0,a.dp(10),0,0);
        body.addView(controls);
        AlertDialog dialog=show(a,body);
        grow(controls,btn(a,"Cancel",dialog::dismiss));
        grow(controls,btn(a,"Reset",() -> {opts.remove("crop");dialog.dismiss();refresh.run();}));
        grow(controls,btn(a,"Apply",() -> {opts.put("crop",crop.result());dialog.dismiss();refresh.run();}));
        images.execute(() -> {
            try(MediaMetadataRetriever retriever=new MediaMetadataRetriever()) {
                retriever.setDataSource(a,uri);
                Bitmap b=retriever.getScaledFrameAtTime(500000,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,1280,1280);
                if (b==null) throw new IOException("Frame unavailable");
                a.runOnUiThread(() -> {if(dialog.isShowing()) { crop.frame=b; crop.invalidate(); }});
            } catch(Exception ignored) {
                a.runOnUiThread(() -> {if(dialog.isShowing()) tip.setText("Preview unavailable. The grid still follows your video dimensions.");});
            }
        });
    }
    private static final class CropBox extends View {
        final Main a;
        final int w,h;
        final TextView dimensions;
        final RectF box=new RectF();
        final RectF canvasBox=new RectF();
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        Bitmap frame;
        float scale=1,dx,dy,bx,by;
        double lock;
        int drag;
        CropBox(Main a,int w,int h,TextView dimensions,String previous) {
            super(a);
            this.a=a;this.w=w;this.h=h;this.dimensions=dimensions;
            box.set(0,0,w,h);
            if(previous!=null) try {
                String[] q=previous.split(":");
                int x=Integer.parseInt(q[2]),y=Integer.parseInt(q[3]);
                int cw=Integer.parseInt(q[0]),ch=Integer.parseInt(q[1]);
                if (x>=0 && y>=0 && cw>=2 && ch>=2 && x+cw<=w && y+ch<=h)
                    box.set(x,y,x+cw,y+ch);
            } catch(RuntimeException ignored) {}
            update();
            setContentDescription("Video crop frame");
        }
        void ratio(double ratio) {
            lock=ratio;
            if (ratio>0) {
                float cw=(float)Math.min(w,h*ratio),ch=(float)(cw/ratio);
                box.set((w-cw)/2,(h-ch)/2,(w+cw)/2,(h+ch)/2);
            }
            update();
        }
        static int even(float v) {return Math.max(0,Math.round(v)/2*2);}
        String result() {
            int x=Math.min(even(box.left),(w-2)/2*2), y=Math.min(even(box.top),(h-2)/2*2);
            int cw=Math.max(2,Math.min(even(box.width()),(w-x)/2*2));
            int ch=Math.max(2,Math.min(even(box.height()),(h-y)/2*2));
            return cw+":"+ch+":"+x+":"+y;
        }
        void update() {
            String[] q=result().split(":");
            dimensions.setText(q[0]+" × "+q[1]+" px    ·    X "+q[2]+"    Y "+q[3]);invalidate();
        }
        @Override protected void onDraw(Canvas c) {
            int pad=a.dp(13);
            scale=Math.min((getWidth()-2f*pad)/w,(getHeight()-2f*pad)/h);
            if (scale<=0) return;
            float x=(getWidth()-w*scale)/2,y=(getHeight()-h*scale)/2;
            canvasBox.set(x,y,x+w*scale,y+h*scale);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(a.soft);
            c.drawRect(canvasBox,paint);
            if(frame!=null) c.drawBitmap(frame,null,canvasBox,paint);
            RectF area=new RectF(x+box.left*scale,y+box.top*scale,x+box.right*scale,y+box.bottom*scale);
            c.save(); c.clipOutRect(area);
            paint.setColor(0xa8000000); c.drawRect(canvasBox,paint); c.restore();
            paint.setColor(0x88ffffff);paint.setStrokeWidth(a.dp(1));
            for (int i=1;i<=2;i++) {
                float xx=area.left+i*area.width()/3, yy=area.top+i*area.height()/3;
                c.drawLine(xx,area.top,xx,area.bottom,paint);
                c.drawLine(area.left,yy,area.right,yy,paint);
            }
            paint.setStyle(Paint.Style.STROKE); paint.setColor(a.accent);paint.setStrokeWidth(a.dp(2));
            c.drawRect(area,paint);paint.setStyle(Paint.Style.FILL);
            for (float xx:new float[]{area.left,area.right}) for (float yy:new float[]{area.top,area.bottom})
                c.drawCircle(xx,yy,a.dp(8),paint);
        }
        @Override public boolean onTouchEvent(MotionEvent event) {
            if (scale<=0) return false;
            float x=(event.getX()-canvasBox.left)/scale,y=(event.getY()-canvasBox.top)/scale;
            switch(event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    boolean l=x<=box.centerX(),t=y<=box.centerY();
                    if (Math.hypot(x-(l?box.left:box.right),y-(t?box.top:box.bottom))<a.dp(27)/scale) {
                        drag=(l?1:2)+(t?0:2); bx=l?box.right:box.left;by=t?box.bottom:box.top;
                    } else if (box.contains(x,y)) {
                        drag=0;dx=x-box.left;dy=y-box.top;
                    } else return false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (drag==0) box.offsetTo((float)clamp(x-dx,0,w-box.width()),(float)clamp(y-dy,0,h-box.height()));
                    else {
                        int sx=(drag%2==1)?-1:1,sy=drag<=2?-1:1;
                        float maxW=sx<0?bx:w-bx,maxH=sy<0?by:h-by;
                        float min=Math.min(Math.max(2,a.dp(28)/scale),Math.min(maxW,maxH));
                        float cw=(float)clamp((x-bx)*sx,min,maxW),ch=(float)clamp((y-by)*sy,min,maxH);
                        if(lock>0) {
                            cw=(float)Math.min(Math.min(maxW,maxH*lock),Math.max(cw,ch*lock));
                            ch=(float)(cw/lock);
                        }
                        box.set(bx,by,bx+sx*cw,by+sy*ch);box.sort();
                    }
                    update();
                    return true;
                case MotionEvent.ACTION_UP: performClick(); // fall through
                case MotionEvent.ACTION_CANCEL: getParent().requestDisallowInterceptTouchEvent(false);return true;
                default:return true;
            }
        }
        @Override public boolean performClick() {super.performClick();return true;}
    }
}
