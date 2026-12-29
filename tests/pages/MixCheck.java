// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Environment;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import android.media.MediaExtractor;
import android.media.MediaCodec;
import android.media.MediaFormat;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import org.json.JSONObject;

/** Drive the real editor, save through the foreground service and inspect the rendered samples. */
@SuppressWarnings("deprecation")
public final class MixCheck {
    private static final String APP="com.plasticbuild.prism.";
    private final Activity main;
    private final Instrumentation inst;
    private final Class<?> service;
    private final Object studio;

    private MixCheck(Instrumentation inst,Activity main)throws Exception{
        this.inst=inst;this.main=main;
        service=Class.forName(APP+"ExportService");
        studio=get(main,"studio");
    }

    static String run(Instrumentation inst,Activity main)throws Exception{
        MixCheck test=new MixCheck(inst,main);
        test.video();test.audio();
        return "PASS: Video Editor composited two video layers and a soundtrack. Checked the timed inset and a preview from the playhead.\n"
            +"PASS: Audio Editor mixed three tracks. Decoded stereo samples and verified distinct tones, pan and timing.\n";
    }
    private static Field field(Class<?> type,String name)throws Exception{
        Field f=type.getDeclaredField(name);f.setAccessible(true);return f;
    }
    private static Object get(Object o,String name)throws Exception{return field(o.getClass(),name).get(o);}
    private static void set(Object o,String name,Object value)throws Exception{field(o.getClass(),name).set(o,value);}
    private static Method method(Object o,String name,Class<?>... params)throws Exception{
        Method m=o.getClass().getDeclaredMethod(name,params);m.setAccessible(true);return m;
    }
    private static void check(boolean ok,String error){if(!ok)throw new AssertionError(error);}
    private void await(String label,Callable<Boolean> ready)throws Exception{
        long deadline=SystemClock.elapsedRealtime()+20000;
        do{
            var task=new FutureTask<>(ready);inst.runOnMainSync(task);
            if(task.get())return;
            SystemClock.sleep(100);
        }while(SystemClock.elapsedRealtime()<deadline);
        throw new AssertionError("Missing "+label);
    }
    private static View find(View v,String name){
        if(v==null||v.getVisibility()!=View.VISIBLE)return null;
        if(v.isClickable()&&v.isEnabled()&&(name.equals(v.getContentDescription())||
            v instanceof TextView t&&name.contentEquals(t.getText())))return v;
        if(v instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View found=find(group.getChildAt(i),name);
            if(found!=null)return found;
        }
        return null;
    }
    private void tap(String name)throws Exception{
        await(name,()->{
            View button=find(main.getWindow().getDecorView(),name);
            if(button==null||!button.performClick())return false;
            // Inspect the preview file directly, without opening the player over the next test.
            if(name.equals("Preview"))set(main,"sawPreview",true);
            return true;
        });
    }
    private static String local(String name)throws Exception{
        File dir=Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        File f=new File(dir,name).getCanonicalFile();
        check(f.length()>0,"No sample "+name);
        Method m=Class.forName(APP+"SharedFiles").getDeclaredMethod("uri",File.class);
        m.setAccessible(true);
        return m.invoke(null,f).toString();
    }
    private record Part(Object lane,Object clip){}
    private Part part(int source)throws Exception{
        Object p=get(studio,"project");
        if(p!=null)for(Object lane:(List<?>)get(p,"lanes"))
            for(Object clip:(List<?>)get(lane,"clips"))
                if((int)get(clip,"source")==source)return new Part(lane,clip);
        return null;
    }
    private void load(boolean video,String... extras)throws Exception{
        FilesTest.tapFile(video?"prism-sample.mp4":"prism-sample.wav");
        FilesTest.pick(video?"Video Editor":"Audio Editor");
        await("source scan",()->(int)get(main,"page")==3&&!((Map<?,?>)get(main,"media")).isEmpty());
        tap("Open multitrack");
        await("first clip",()->part(0)!=null);
        List<String> input=new ArrayList<>();
        for(String name:extras)input.add(local(name));
        await("import other lanes",()->{
            set(get(studio,"project"),"cursor",0d);
            method(studio,"receive",List.class).invoke(studio,input);
            return true;
        });
        await("imported clips",()->{
            Set<Object> lanes=new HashSet<>();
            for(int i=0;i<=extras.length;i++){
                Part piece=part(i);
                if(piece==null)return false;
                lanes.add(piece.lane());
            }
            check(lanes.size()==extras.length+1,"Missing independent lanes");
            return true;
        });
    }
    private void back(int target)throws Exception{
        inst.runOnMainSync(main::onBackPressed);
        await("return to page "+target,()->(int)get(main,"page")==target);
    }
    private Uri render(boolean preview)throws Exception{
        var history=main.getSharedPreferences("prism_exports",0);
        Set<String> before=new HashSet<>(history.getAll().keySet());
        tap(preview?"Preview":"Export");
        await("export progress",()->(int)get(main,"page")==4);
        Field running=field(service,"running");
        long limit=SystemClock.elapsedRealtime()+60000;
        while(running.getBoolean(null)&&SystemClock.elapsedRealtime()<limit)SystemClock.sleep(100);
        String error=(String)field(service,"error").get(null);
        check(!running.getBoolean(null)&&error.isEmpty(),"Render failure "+error);
        Set<String> after=new HashSet<>(history.getAll().keySet());after.removeAll(before);
        if(preview){
            check(after.isEmpty(),"Preview published an export");
            File sample=new File((String)field(service,"previewPath").get(null));
            check(sample.length()>0,"Preview is empty");
            return Uri.fromFile(sample);
        }
        check(after.size()==1,"Expected one export per project, got "+after.size());
        String row=history.getString(after.iterator().next(),null);
        return Uri.parse(new JSONObject(row).getString("uri"));
    }

    private void video()throws Exception{
        load(true,"prism-red.mp4","prism-tone.wav");
        await("arrange video tracks",()->{
            Object project=get(studio,"project");
            set(project,"width",192);set(project,"height",108);set(project,"fps",8);
            set(project,"cursor",.375d);
            Object inset=part(1).clip();
            set(inset,"start",.25d);set(inset,"out",.5d);
            set(inset,"scale",.5d);set(inset,"x",1d);set(inset,"y",0d);set(inset,"opacity",1d);
            set(part(2).clip(),"gain",.6d);
            method(main,"refresh").invoke(main);return true;
        });
        Uri preview=render(true);
        try(MediaMetadataRetriever md=new MediaMetadataRetriever()){
            md.setDataSource(preview.getPath());
            long ms=Long.parseLong(md.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            check(ms>=500&&ms<890,"Preview did not begin at playhead, "+ms+"ms");
            region(md,125000,true);
        }
        tap("Done");
        tap("Resume  ·  Video Editor");
        await("resume original multitrack preview",()->part(0)!=null&&part(1)!=null&&part(2)!=null);
        Uri out=render(false);
        try(MediaMetadataRetriever md=new MediaMetadataRetriever()){
            md.setDataSource(main,out);
            check("yes".equals(md.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)),"Missing soundtrack");
            region(md,0,false);region(md,500000,true);region(md,875000,false);
        }
        byte[] sound=decode(out);
        check(tone(sound,.4,0,440)>300&&tone(sound,.4,0,880)>300,"Expected original audio and added soundtrack");
        back(3);back(1);
    }
    private static void region(MediaMetadataRetriever md,long time,boolean inset){
        Bitmap frame=md.getFrameAtTime(time,MediaMetadataRetriever.OPTION_CLOSEST);
        check(frame!=null,"No frame at "+time);
        try{
            check(frame.getWidth()==192&&frame.getHeight()==108,"Wrong canvas");
            int red=0,other=0;
            for(int x=104;x<184;x+=4)for(int y=6;y<46;y+=4){
                if(red(frame.getPixel(x,y)))red++;
                if(!red(frame.getPixel(x-96,y+54)))other++;
            }
            check((inset?red>180:red<100)&&other>50,"Unexpected red inset "+red+", background "+other+" at "+time);
        }finally{frame.recycle();}
    }
    private static boolean red(int p){return Color.red(p)>185&&Color.green(p)<70&&Color.blue(p)<70;}

    @SuppressWarnings("unchecked")
    private void audio()throws Exception{
        load(false,"prism-tone.wav","prism-high.wav");
        await("arrange audio lanes",()->{
            set(part(0).lane(),"pan",-1d);
            set(part(1).lane(),"pan",1d);
            set(part(1).clip(),"start",.25d);set(part(1).clip(),"out",.75d);
            set(part(2).clip(),"start",.5d);set(part(2).clip(),"out",.25d);
            ((Map<String,String>)get(main,"opts")).put("format","wav");
            method(main,"refresh").invoke(main);return true;
        });
        LayoutShot.save(inst,main,"audio");
        byte[] data=decode(render(false));
        check(Math.abs(data.length/4-48000)<100,"Wrong mix duration "+data.length);
        check(tone(data,.1,0,440)>500&&tone(data,.1,1,880)<70,"Second lane started early");
        check(tone(data,.35,1,880)>500&&tone(data,.35,0,1320)<70,"Second or third lane shifted");
        check(tone(data,.60,0,440)>500&&tone(data,.60,1,880)>500&&tone(data,.60,0,1320)>500,
                "Missing one of the simultaneous tones");
        check(tone(data,.60,0,880)<70&&tone(data,.60,1,440)<70,"Wrong stereo balance");
        check(tone(data,.85,1,1320)<70&&tone(data,.85,1,880)>500,"Unexpected tail");
        back(3);back(1);
    }
    // Reopen via the provider grant, exactly as a player would. Use Android's native decoder
    // independently of the FFmpeg encoder, including a direct PCM read for the WAV export.
    private byte[] decode(Uri uri)throws Exception{
        MediaExtractor input=new MediaExtractor();
        MediaCodec decoder=null;
        try{
            input.setDataSource(main,uri,null);
            int track=0;
            while(track<input.getTrackCount()&&!input.getTrackFormat(track).getString(MediaFormat.KEY_MIME).startsWith("audio/"))track++;
            check(track<input.getTrackCount(),"No audio stream");
            input.selectTrack(track);
            MediaFormat format=input.getTrackFormat(track);
            check(format.getInteger(MediaFormat.KEY_SAMPLE_RATE)==48000&&format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)==2,
                    "Expected stereo at 48 kHz: "+format);
            String mime=format.getString(MediaFormat.KEY_MIME);
            var samples=new ByteArrayOutputStream();
            if("audio/raw".equals(mime)){
                var buf=java.nio.ByteBuffer.allocate(256*1024);
                for(;;){
                    buf.clear();
                    int n=input.readSampleData(buf,0);
                    if(n<0)break;
                    samples.write(buf.array(),0,n);
                    if(!input.advance())break;
                }
                return samples.toByteArray();
            }
            decoder=MediaCodec.createDecoderByType(mime);
            decoder.configure(format,null,null,0);decoder.start();
            var info=new MediaCodec.BufferInfo();
            boolean sentEnd=false;
            long deadline=SystemClock.elapsedRealtime()+12000;
            while(SystemClock.elapsedRealtime()<deadline){
                int slot=sentEnd?-1:decoder.dequeueInputBuffer(10000);
                if(slot>=0){
                    var buf=decoder.getInputBuffer(slot);buf.clear();
                    int n=input.readSampleData(buf,0);
                    if(n<0){
                        decoder.queueInputBuffer(slot,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        sentEnd=true;
                    }else{
                        decoder.queueInputBuffer(slot,0,n,input.getSampleTime(),0);
                        input.advance();
                    }
                }
                int index=decoder.dequeueOutputBuffer(info,10000);
                if(index>=0){
                    if(info.size>0){
                        var bytes=new byte[info.size];
                        var buf=decoder.getOutputBuffer(index);
                        buf.position(info.offset);buf.get(bytes);samples.write(bytes);
                    }
                    decoder.releaseOutputBuffer(index,false);
                    if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)return samples.toByteArray();
                }
            }
            throw new AssertionError("Audio decoder never reached the end");
        }finally{if(decoder!=null)decoder.release();input.release();}
    }
    // 50 ms gives a whole number of cycles for each fixture frequency.
    private static double tone(byte[] data,double time,int channel,int hz){
        double x=0,y=0;
        for(int j=0;j<2400;j++){
            int i=((int)Math.round(time*48000)+j)*4+channel*2;
            int sample=(data[i+1]<<8)|(data[i]&255);
            double angle=2*Math.PI*hz*j/48000;
            x+=sample*Math.cos(angle);y+=sample*Math.sin(angle);
        }
        return Math.hypot(x,y)/1200;
    }
}
