package com.plasticbuild.prism;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.*;
import android.webkit.MimeTypeMap;
import com.arthenica.ffmpegkit.*;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.DoubleConsumer;

public final class ExportService extends Service {
    static volatile boolean running, cancel;
    static volatile int pct;
    static volatile String status="",route="",error="",previewPath="";
    static volatile long started,finished;
    static volatile int successes;
    static volatile long session=-1;
    static volatile Thread worker;
    final Handler main=new Handler(Looper.getMainLooper());
    int latestStart;
    volatile boolean destroyed;
    static final String CHANNEL="PrismExports";
    NotificationManager manager;
    PowerManager.WakeLock wake;
    long notified;
    static boolean audio(String t){ return t.matches("audio|acut|ajoin|extract|aedit"); }
    static boolean joins(String t){return t.equals("join")||t.equals("ajoin");}
    static String mime(String f,boolean audio){
        String m=MimeTypeMap.getSingleton().getMimeTypeFromExtension(f);
        if (m!=null&&m.startsWith(audio?"audio/":"video/")) return m;
        if(f.equals("m4a"))return "audio/mp4";
        if(f.equals("mkv"))return "video/x-matroska";
        if(f.equals("gif"))return "image/gif";
        return (audio?"audio/":"video/")+f;
    }
    static void stopJob(){
        cancel=true;
        Thread job=worker;
        if(job!=null) job.interrupt(); // Also interrupts staging from a non-seekable provider.
        long current=session;
        if(current>0) FFmpegKit.cancel(current);
    }
    public IBinder onBind(Intent i){return null;}
    @Override public void onTimeout(int startId,int fgsType){
        stopJob();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    @Override public void onDestroy(){
        destroyed=true;
        if(running && worker!=null) stopJob();
        releaseWake();
        super.onDestroy();
    }
    void releaseWake(){
        try{if(wake!=null && wake.isHeld())wake.release();}
        catch(RuntimeException ignored){}
        wake=null;
    }
    void postNotification(int id,boolean active) {
        try { if(!destroyed && manager!=null) manager.notify(id,note(active)); }
        catch(RuntimeException e){android.util.Log.w("Prism","Notification unavailable",e);}
    }
    Notification note(boolean active){
        Intent back=new Intent(this,Main.class).setAction("progress").setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        Notification.Builder b=new Notification.Builder(this,CHANNEL)
            .setSmallIcon(R.drawable.stat).setContentTitle(status).setContentText(error.isEmpty()?route:error)
            .setContentIntent(PendingIntent.getActivity(this,0,back,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT))
            .setOnlyAlertOnce(true).setOngoing(active).setAutoCancel(!active);
        if(active)b.setProgress(100,pct,pct==0).addAction(new Notification.Action.Builder(null,"Cancel",PendingIntent.getService(this,2,new Intent(this,ExportService.class).setAction("cancel"),PendingIntent.FLAG_IMMUTABLE)).build());
        return b.build();
    }
    void update(double fraction){
        if(!running||cancel||destroyed)return;
        pct=(int)Math.max(pct,Math.min(99,100*fraction));
        if(SystemClock.elapsedRealtime()-notified>900){notified=SystemClock.elapsedRealtime();postNotification(11,true);}
    }
    public int onStartCommand(Intent intent,int flags,int id){
        latestStart=id;
        if(intent==null||"cancel".equals(intent.getAction())){if(running)stopJob();else stopSelf();return START_NOT_STICKY;}
        if(running)return START_NOT_STICKY;
        cancel=false;status="Preparing media";route="Reading source tracks";error="";previewPath="";pct=0;successes=0;
        started=SystemClock.elapsedRealtime();finished=0;running=true;
        try {
        manager=getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,"Conversions",NotificationManager.IMPORTANCE_LOW));
        startForeground(11,note(true), Build.VERSION.SDK_INT>=35?ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING:ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"Prism:Export");
        wake.acquire(6L*3600000);
        worker=new Thread(()->{
            try {runJobs(intent);}
            catch(Throwable e){if(!cancel)error=message(e);}
            finally {main.post(this::finishJob);}
        },"Prism export");
        worker.start();
        } catch(RuntimeException e) {
            error=message(e);
            finishJob();
        }
        return START_NOT_STICKY;
    }
    // Service starts, cancellation actions and cleanup are serialized on the
    // main looper. A second start cannot be stopped by an older export.
    private void finishJob(){
        if(cancel){status="Stopped";error="";previewPath="";}
        else if(!error.isEmpty())status=successes>0?successes+" saved • Some exports failed":"Export failed";
        else {pct=100; status=previewPath.isEmpty()?successes+(successes==1?" file saved":" files saved"):"Preview ready";}
        finished=SystemClock.elapsedRealtime();
        releaseWake();
        worker=null;
        running=false;
        if(!destroyed){
            stopForeground(STOP_FOREGROUND_REMOVE);
            if(previewPath.isEmpty()&&!cancel)postNotification(12,false);
            stopSelfResult(latestStart);
        }
    }
    static String message(Throwable e){String m=e.getMessage();return m==null?e.toString():m;}
    static void check() throws InterruptedException {if(cancel||Thread.currentThread().isInterrupted())throw new InterruptedException();}
    static int n(Map<String,String> p,String key,int def){try{return Integer.parseInt(p.get(key));}catch(Exception e){return def;}}
    static double d(Map<String,String> p,String key,double def){try{return Double.parseDouble(p.get(key));}catch(Exception e){return def;}}
    static boolean yes(Map<String,String> p,String k){return "true".equals(p.get(k));}
    static boolean any(Map<String,String> p,String keys){
        for(String k:keys.split(" "))if(p.containsKey(k)&&!p.get(k).matches("false|auto|"))return true;return false;
    }
    static String clean(String s){s=s.replaceAll("[^\\p{L}\\p{N} ._()-]","_").trim();return s.substring(0,Math.min(65,s.length()));}
    void runJobs(Intent intent)throws Exception{
        String tool=intent.getStringExtra("tool");
        ArrayList<String> uris=intent.getStringArrayListExtra("uris");
        JSONObject opts=new JSONObject(intent.getStringExtra("options"));
        Map<String,String> base=new HashMap<>();
        for(Iterator<String> it=opts.keys();it.hasNext();){String k=it.next();base.put(k,opts.getString(k));}
        String timeline=intent.getStringExtra("timeline");
        Tracks project=timeline==null?null:TrackStudio.decode(timeline);
        if(project!=null){
            if(!tool.matches("vedit|aedit")||project.video!=tool.equals("vedit"))throw new IOException("Incorrect editor for project");
            TrackStudio.clean(base);
        }
        boolean preview=yes(base,"preview"),join=joins(tool)||project!=null,aud=audio(tool);
        if(uris==null||uris.isEmpty())throw new IOException("Select a source file.");
        base.values().removeIf(value -> value==null || value.trim().isEmpty());
        String format=base.getOrDefault("format",aud?"mp3":"mp4").trim().toLowerCase(Locale.ROOT);
        if(!format.matches("[a-z0-9]{1,10}"))throw new IOException("Invalid output format.");
        base.put("format",format);
        File dir=new File(getCacheDir(),"exports");
        dir.mkdirs(); clear(dir);
        FFmpegKitConfig.setSessionHistorySize(5);
        long[] sizes=new long[uris.size()];
        for(int i=0;i<sizes.length;i++){check();sizes[i]=Media.size(this,Uri.parse(uris.get(i)));}
        int[] order=Planner.order(sizes,!join&&!preview&&yes(base,"smallest"));
        int count=join||preview?1:uris.size();
        try{
            for(int i=0;i<count;i++){
                check();ArrayList<Media> files=new ArrayList<>();
                try{
                    status="Reading file "+(i+1)+" of "+count;update((double)i/count);
                    List<Commands.Input> inputs=new ArrayList<>();
                    Map<String,String> p=new HashMap<>(base);
                    if(tool.equals("intro")&&p.containsKey("intro"))inputs.add(load(files,p.get("intro"),dir).input);
                    Media main=load(files,uris.get(order[i]),dir);
                    inputs.add(main.input);
                    if(join)for(int j=1;j<uris.size();j++)inputs.add(load(files,uris.get(j),dir).input);
                    if(tool.equals("intro")&&p.containsKey("outro"))inputs.add(load(files,p.get("outro"),dir).input);
                    for(String k:new String[]{"externalAudio","externalSub"})if(p.containsKey(k)){
                        Commands.Input extra=load(files,p.get(k),dir).input;
                        p.put(k,extra.path);
                        if(k.equals("externalAudio"))p.put("musicDuration",Double.toString(extra.duration));
                    }
                    if(project!=null)project.validate(inputs);
                    if(tool.equals("vedit"))MediaEditor.prepare(p,dir,project==null?main.input:project.canvas(inputs));
                    String ext=preview?(aud?"m4a":"mp4"):p.get("format");
                    if(ext.equals("alac"))ext="m4a";
                    String name=clean(p.getOrDefault("name",main.name.replaceFirst("\\.[^.]+$","")+" • "+Main.label(tool)));
                    if(name.isEmpty())name="Prism";
                    if(p.containsKey("name")&&count>1)name+="_"+(i+1);
                    double duration=main.input.duration;
                    double segment=d(p,"segment",0);
                    int parts=n(p,"parts",1);
                    if(p.containsKey("segment")&&(!Double.isFinite(segment)||segment<0))throw new IOException("Choose a positive segment duration.");
                    if(segment>0)parts=(int)Math.ceil(duration/segment);
                    if(parts>1 && (p.containsKey("ranges") || !(tool.equals("cut") || tool.equals("acut"))))
                        throw new IOException("Split into parts and manual trim ranges cannot be combined.");
                    if(parts<1||parts>999||parts>1&&duration/parts<0.05)throw new IOException("Choose between 1 and 999 parts, each at least 0.05 seconds.");
                    if(segment==0)segment=duration/parts;
                    for(int j=0;j<(preview?1:parts);j++){
                        check();Map<String,String> options=new HashMap<>(p);
                        if(parts>1){options.remove("remove");options.put("ranges",j*segment+"-"+Math.min(duration,(j+1)*segment));}
                        status=preview?"Rendering preview":(i+1)+" of "+count+"  ·  "+main.name;
                        if(parts>1)status="Part "+(j+1)+" of "+parts+"  ·  "+main.name;
                        String filename=name+(parts>1?String.format(Locale.US,"_%03d",j+1):"")+"."+ext;
                        File dest=new File(dir,"render."+ext);
                        double start=(i+(double)j/parts)/count,scale=1.0/parts/count;
                        long then=SystemClock.elapsedRealtime();
                        render(tool,inputs,main,options,dest,x->update(start+scale*.96*x),project);
                        check();
                        if(dest.length()<1)throw new IOException("The encoder returned an empty file.");
                        if(preview){File f=new File(getCacheDir(),"preview."+ext);if(!dest.renameTo(f))throw new IOException("Preview unavailable");previewPath=f.getAbsolutePath();}
                        else {
                            String details=route+"  ·  "+String.format(Locale.US,"%.1f s to export",(SystemClock.elapsedRealtime()-then)/1000.0);
                            if(d(options,"target",0)>0)details+=String.format(Locale.US,"\nTarget %.2f MiB  ·  Output %.2f MiB",d(options,"target",0),dest.length()/1048576d);
                            status="Saving "+filename;
                            LibraryView.save(this,dest,filename,mime(ext,aud),p.getOrDefault("tree",""),details,()->cancel);
                            dest.delete(); successes++;
                        }
                        update(start+scale);
                    }
                } catch(Exception e){check();error=(count==1?"":"File "+(i+1)+"  ·  ")+message(e);}
                finally{for(Media f:files)f.close();clear(dir);}
            }
        }finally{clear(dir);}
    }
    static void clear(File dir){File[] fs=dir.listFiles();if(fs!=null)for(File f:fs)f.delete();}
    Media load(List<Media> files,String uri,File dir)throws Exception{check();Media m=Media.open(this,Uri.parse(uri),dir);files.add(m);check();return m;}
    void render(String tool,List<Commands.Input> ins,Media m,Map<String,String> p,File dest,DoubleConsumer report)throws Exception{
        render(tool,ins,m,p,dest,report,null);
    }
    void render(String tool,List<Commands.Input> ins,Media m,Map<String,String> p,File dest,DoubleConsumer report,Tracks project)throws Exception{
        Commands.Input in=project==null?ins.get(0):project.canvas(ins);
        boolean aud=audio(tool),preview=yes(p,"preview"),mute=yes(p,"mute")||"none".equals(p.get("acodec"));
        String f=p.get("format"),requested=p.getOrDefault("vcodec","auto"),ac=p.getOrDefault("acodec","auto");
        double length=0;for(Commands.Input input:ins)length+=input.duration;
        if(project!=null)length=in.duration-(preview?d(p,"previewFrom",0):0);
        if(p.containsKey("ranges")){length=0;for(double[] r:Commands.ranges(p.get("ranges"),in.duration,yes(p,"remove"))) length+=r[1]-r[0];}
        if(tool.equals("speed")||tool.equals("vedit")||aud)length/=d(p,"speed",tool.equals("speed")?.5:1);
        if(preview){length=length>0?Math.min(length,project==null?5:d(p,"previewSeconds",5)):5;p.remove("tenbit");p.remove("hdr");p.remove("vbitrate");p.remove("samplefmt");}
        int w=n(p,"width",0),h=n(p,"height",0);
        if(h>0&&w==0)w=(int)Math.round((double)in.width*h/Math.max(1,in.height)/2)*2;
        if(w>0&&h==0)h=(int)Math.round((double)in.height*w/Math.max(1,in.width)/2)*2;
        if(w==0&&h==0){w=in.width;h=in.height;}
        int fps=Math.max(1,(int)Math.round(d(p,"fps",in.fps>0?in.fps:30)));
        boolean plain=!preview&&tool.matches("convert|compress")&&
            !any(p,"crop rotate flip fps externalAudio externalSub strack atrack ranges volume channels samplerate samplefmt abitrate vbr stripMetadata title album genre artist composer comment track year crf preset")
            &&(mute||ac.matches("auto|copy"));
        double targetMiB=preview||aud?0:d(p,"target",0);
        if(!preview&&!aud&&p.containsKey("target")&&(!Double.isFinite(targetMiB)||targetMiB<=0||targetMiB>2097151))
            throw new IOException("Enter a positive output size in MiB.");
        long target=targetMiB>0?Math.max(1,Math.round(targetMiB*1024)):0;
        boolean copy=plain&&target==0&&tool.equals("convert")&&!any(p,"width height tenbit hdr quality vbitrate")&&
            (requested.equals("auto")||requested.equals("copy")||requested.equals(in.vcodec))&&
            (f.equals("mkv")||f.matches("mp4|mov|m4v")&&in.vcodec.matches("h264|hevc|av1|mpeg4")&&
            !(f.equals("mov")&&"av1".equals(in.vcodec))&&(mute||!in.hasAudio||"aac".equals(in.acodec))||
            f.equals("webm")&&in.vcodec.matches("vp8|vp9|av1")&&(mute||!in.hasAudio||in.acodec.matches("opus|vorbis")));
        boolean depth=any(p,"hdr tenbit")||in.hdr&&!preview;
        String vc=requested.equals("libkvazaar")?"h265":requested;
        if(vc.equals("auto"))vc=f.equals("webm")?"vp9":depth&&f.matches("mp4|mov|mkv|m4v|ts|m2ts|mts")?"hevc":"h264";
        // Preserve HDR on capable encoders, but let fast cuts and remuxes retain
        // untouched packets without passing incompatible filter flags to FFmpeg.
        boolean fastCut=yes(p,"fast")&&tool.equals("cut")&&!any(p,"crop flip rotate width height fps");
        if(!preview&&!aud&&!fastCut&&in.hdr&&vc.matches("hevc|h265|vp9|av1|svtav1|prores"))p.put("hdr","true");
        if(!preview&&!aud&&any(p,"hdr tenbit")&&requested.equals("auto"))p.put("vcodec",vc);
        boolean hw=plain&&in.rotation%90==0&&!depth&&f.equals("mp4")&&(mute||!in.hasAudio||"aac".equals(in.acodec))&&
            (yes(p,"stretch")||Math.abs(w*(double)in.height-h*(double)in.width)<=Math.max(in.width,in.height))&&Hardware.available(vc,w,h,fps);
        int quality=n(p,"quality",tool.equals("compress")?1:2);
        int mode=n(p,"mode",0);
        boolean sameAudio=plain&&f.equals("mp4")&&in.hasAudio&&"aac".equals(in.acodec)&&!mute;
        int audioRate=mute||!in.hasAudio&&!p.containsKey("externalAudio")?0:n(p,"abitrate",sameAudio||ac.equals("copy")?Math.max(64,m.audioKbps):192);
        if(target>0&&sameAudio&&ac.equals("auto")){
            // At small file budgets compress the audio too. Hardware can only copy AAC.
            double total=target*8.192/Math.max(.001,length);
            if(audioRate>total*.4){
                hw=false; sameAudio=false;
                audioRate=(int)Math.max(32,Math.min(128,total*.25));
                p.put("abitrate",""+audioRate);
            }
        }
        int[] plan=Planner.plan(w,h,fps,(long)(length*1000),target,m.videoKbps,audioRate,quality<=1?0:quality==2?1:2,mode,copy,hw,vc.matches("hevc|h265")?1:vc.equals("av1")?2:vc.equals("h264")?0:3);
        if(plan[5]!=0)throw new IOException("The size target is too small for this duration and audio bitrate.");
        p.put("threads",""+plan[2]);p.putIfAbsent("crf",""+(plan[3]+(quality==4?-3:quality==0?4:0)));
        if(target>0)p.put("vbitrate",""+plan[1]);
        if(plan[0]==2){
            route="Hardware  ·  "+vc.toUpperCase(Locale.US)+"  ·  MediaCodec";
            int rate=n(p,"vbitrate",Math.max(64,(int)(plan[1]*(quality==0?.65:quality==4?1.2:1))));
            try{
                Hardware.run(in.path,dest.getPath(),vc,w,h,fps,rate,mute,()->cancel,report);
                check();
                if(dest.length()>0&&(target==0||dest.length()<=target*1024))return;
            }catch(Exception e){check();android.util.Log.w("Prism","Switching to software",e);}
            dest.delete();
            // The hardware route budgets fewer threads than a CPU encoder.
            if("av1".equals(vc)&&mode!=1)p.put("threads",w*(long)h>=2560L*1440||fps>=60?"6":"4");
        }
        if(sameAudio&&target>0)p.put("acodec","copy");
        route=plan[0]==1?"Stream copy":plan[0]==2?"Software fallback":"FFmpeg  ·  "+plan[2]+" threads";
        if(!preview&&!aud&&"av1".equals(vc))
            route=plan[0]==1?"AV1  ·  Stream copy":av1Route(p,plan[0]==2);
        int blocks=tool.equals("reverse")&&!preview?Commands.reverseBlocks(in):1;
        if(blocks==1){
            if(plan[0]==1){
                Map<String,String> packets=new HashMap<>(p);
                packets.remove("hdr");packets.remove("tenbit");
                packets.put("vcodec","copy");if(!mute)packets.put("acodec","copy");
                try{
                    ff(Commands.build(tool,ins,packets,dest.getPath()),length,report);
                    if(dest.length()>0)return;
                    throw new IOException("The selected container cannot copy these streams.");
                }catch(IOException e){
                    check();
                    if(requested.equals("copy")&&(mute||ac.equals("copy")))throw e;
                    dest.delete();
                    route="Software fallback";
                    p.put("threads",mode==1?"2":"4");
                    if("av1".equals(vc))route=av1Route(p,true);
                }
            }
            ff(Commands.build(tool,ins,p,dest.getPath(),project),length,report);
            // Average-bitrate encoding is approximate. Retry an overshoot once
            // and keep the smaller successful export, including its audio.
            if(target>0&&dest.length()>target*1024&&plan[1]>64&&length>0){
                check();
                File retry=new File(dest.getParentFile(),"retry."+f);
                long over=dest.length()-target*1024;
                int lower=Math.max(64,(int)((plan[1]-over*.008/length)*.94));
                String firstRoute=route;
                route="Adjusting output size";
                p.put("vbitrate",""+lower);
                try{
                    ff(Commands.build(tool,ins,p,retry.getPath(),project),length,report);
                    if(retry.length()>0&&retry.length()<dest.length())retry.renameTo(dest);
                }catch(IOException ignored){check();}
                finally{retry.delete();route=firstRoute;}
            }
            if(target>0&&dest.length()>target*1024)route+="  ·  Above size target";
        }else{
            File list=new File(dest.getParentFile(),"parts.txt");
            try(PrintWriter out=new PrintWriter(list)){
                for(int b=0;b<blocks;b++){
                    check();final int idx=b;p.put("reverseBlock",""+b);
                    File part=new File(dest.getParentFile(),b+"."+p.get("format"));
                    ff(Commands.build(tool,ins,p,part.getPath()),length/blocks,x->report.accept(.96*(idx+x)/blocks));
                    out.println("file '"+part.getName()+"'");
                }
            }
            ff(new String[]{"-y","-f","concat","-safe","1","-protocol_whitelist","file,pipe,crypto,data,concat,subfile,saf","-i",list.getPath(),"-c","copy",dest.getPath()},length,x->report.accept(.96+.04*x));
        }
    }
    private static String av1Route(Map<String,String> p,boolean fallback){
        return "AV1  ·  "+(any(p,"hdr tenbit")?"10-bit":"8-bit")+"  ·  libaom  ·  "+
            p.get("threads")+" threads"+(fallback?"  ·  Software fallback":"");
    }
    static void ff(String[] args,double duration,DoubleConsumer progress)throws Exception{
        check();CountDownLatch done=new CountDownLatch(1);
        FFmpegSession s=FFmpegKit.executeWithArgumentsAsync(args,x->done.countDown(),null,stat->{
            if(session==stat.getSessionId()&&duration>0&&!cancel)progress.accept(Math.min(1,stat.getTime()/1000.0/duration));
        });
        session=s.getSessionId();
        // Keep the input descriptors and output file alive until the encoder
        // actually exits. The first cancellation can race native startup.
        try {
            while(done.getCount()!=0){
                if(cancel) FFmpegKit.cancel(s.getSessionId());
                try{done.await(200,TimeUnit.MILLISECONDS);}
                catch(InterruptedException e){cancel=true;}
            }
        } finally {session=-1;}
        check();
        if(!ReturnCode.isSuccess(s.getReturnCode())){
            String logs=s.getAllLogsAsString();
            if(logs==null||logs.trim().isEmpty())logs="The encoder could not open this combination. Try another format or codec.";
            throw new IOException(logs.substring(Math.max(0,logs.length()-700)).trim());
        }
    }
}
