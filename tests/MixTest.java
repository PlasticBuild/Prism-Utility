// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import java.io.*;
import java.util.*;
import java.nio.file.*;
import static com.plasticbuild.prism.Tracks.*;

/** Run from a temporary directory. Reopen exports and inspect individual frames and stereo channels. */
public final class MixTest {
    private static final ArrayList<Commands.Input> sources=new ArrayList<>();
    private static int checks;
    private static final int W=160,H=96,FPS=20,RATE=48000;
    private static byte[] run(String... args)throws Exception{
        List<String> command=new ArrayList<>(List.of("ffmpeg","-loglevel","error","-y"));
        Collections.addAll(command,args);
        Process process=new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        byte[] data=process.getInputStream().readAllBytes();
        if(process.waitFor()!=0)throw new AssertionError(String.join(" ",command));
        return data;
    }
    private static int source(String file,boolean video,boolean audio){
        Commands.Input in=new Commands.Input();
        in.path=file;in.duration=3;in.hasAudio=audio;
        if(video){in.width=W;in.height=H;in.fps=FPS;in.vcodec="h264";}
        sources.add(in);return sources.size()-1;
    }
    private static Lane lane(Tracks p,boolean video){
        Lane lane=new Lane(video,"Layer "+p.lanes.size());p.lanes.add(lane);return lane;
    }
    private static Clip add(Lane lane,int source,double start,double in,double out){
        Clip c=new Clip(source,out);c.start=start;c.in=in;lane.clips.add(c);return c;
    }
    private static String render(Tracks p,String... opts)throws Exception{
        Map<String,String> options=new HashMap<>();
        options.put("format",p.video?"mp4":"wav");
        options.put("preset","ultrafast");
        options.put("threads","2");
        for(String option:opts){String[] kv=option.split("=",2);options.put(kv[0],kv[1]);}
        String path="track test."+(p.video?"mp4":options.containsKey("preview")?"m4a":"wav");
        run(Commands.build(p.video?"vedit":"aedit",sources,options,path,p));
        checks++;return path;
    }
    private static byte[] video(String path)throws Exception{
        return run("-i",path,"-map","0:V:0","-f","rawvideo","-pix_fmt","rgb24","-");
    }
    private static byte[] audio(String path)throws Exception{
        return run("-i",path,"-map","0:a:0","-ar",""+RATE,"-ac","2","-f","s16le","-");
    }
    private static void check(boolean ok,String text){if(!ok)throw new AssertionError(text);}
    private static void color(byte[] data,double seconds,int x,int y,int r,int g,int b){
        int i=3*((int)Math.round(seconds*FPS)*W*H+y*W+x);
        int red=data[i]&255,green=data[i+1]&255,blue=data[i+2]&255;
        check(Math.max(Math.abs(red-r),Math.max(Math.abs(green-g),Math.abs(blue-b)))<18,
                "Unexpected pixel at "+seconds+"s "+x+","+y+" RGB "+red+","+green+","+blue);
    }
    // Amplitude of a specific tone over 50 ms. All test frequencies have a whole number of cycles.
    private static double tone(byte[] data,double time,int channel,int hz){
        double x=0,y=0;
        int count=RATE/20;
        for(int j=0;j<count;j++){
            int i=((int)Math.round(time*RATE)+j)*4+channel*2;
            int sample=(data[i+1]<<8)|(data[i]&255);
            double theta=2*Math.PI*hz*j/RATE;
            x+=sample*Math.cos(theta);y+=sample*Math.sin(theta);
        }
        return 2*Math.hypot(x,y)/count;
    }
    private static void silence(byte[] data,double time,int hz){
        for(int ch=0;ch<2;ch++)check(tone(data,time,ch,hz)<40,"Unexpected "+hz+" Hz at "+time);
    }
    private static void fail(Tracks p,String key)throws Exception{
        try{render(p,key);}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("Accepted invalid project or option "+key);
    }
    public static void main(String[] args)throws Exception{
        String v=":size="+W+"x"+H+":rate="+FPS+":duration=3";
        String a=":sample_rate="+RATE+":duration=3";
        run("-f","lavfi","-i","color=red"+v+",drawbox=color=lime:t=fill:enable='gte(t,1)'",
                "-f","lavfi","-i","sine=frequency=440"+a,"-c:v","libx264","-c:a","aac","red lime.mp4");
        run("-f","lavfi","-i","color=blue"+v,"-c:v","libx264","blue.mp4");
        run("-f","lavfi","-i","sine=frequency=880"+a,"tone.wav");
        run("-f","lavfi","-i","color=white:size=60x14","-frames:v","1","label.png");
        int base=source("red lime.mp4",true,true),pip=source("blue.mp4",true,false),voice=source("tone.wav",false,true);
        Tracks p=new Tracks(true);p.width=W;p.height=H;p.fps=FPS;
        Lane first=lane(p,true),second=lane(p,true),dubbing=lane(p,false);
        Clip red=add(first,base,0,0,.8),green=add(first,base,1,1,3);
        Clip inset=add(second,pip,.3,0,1.2);
        inset.scale=.5;inset.x=1;inset.y=0;
        add(dubbing,voice,.5,.25,1.25);
        String path=render(p);
        byte[] rgb=video(path),pcm=audio(path);
        check(rgb.length==3*W*H*FPS*3,"Expected three seconds of video");
        color(rgb,.15,120,24,255,0,0);
        color(rgb,.55,120,24,0,0,255);
        color(rgb,.55,40,72,255,0,0);
        color(rgb,.9,40,72,0,0,0);
        color(rgb,1.25,120,24,0,0,255);
        color(rgb,1.55,120,24,0,255,0);
        silence(pcm,.15,880);
        check(tone(pcm,.55,0,440)>1700 && tone(pcm,.55,0,880)>1700,"Missing mixed audio");
        silence(pcm,.86,440);
        silence(pcm,2.2,880);

        inset.opacity=.5;
        color(video(render(p)),.55,120,24,127,0,127);
        inset.opacity=1;inset.fadeIn=.5;inset.fadeOut=.5;
        rgb=video(render(p));
        color(rgb,.55,120,24,127,0,127);
        color(rgb,1.25,120,24,0,127,127);
        inset.fadeOut=0;inset.fadeIn=0;
        second.hidden=true;first.mute=true;
        path=render(p);
        color(video(path),.55,120,24,255,0,0);
        silence(audio(path),.55,440);
        second.hidden=false;first.mute=false;
        Collections.swap(p.lanes,0,1);
        color(video(render(p)),.55,120,24,255,0,0);
        Collections.swap(p.lanes,0,1);

        // A preview should start at its playhead, not restart clips or master automation.
        path=render(p,"preview=true","previewFrom=1.2","previewSeconds=.6","vFadeIn=1","overlayPng=label.png",
                "captionStart=1.3","captionEnd=1.6","captionPosition=middle");
        rgb=video(path);
        check(Math.abs(rgb.length/(3*W*H)-12)<=1,"Preview duration");
        color(rgb,.05,120,24,0,0,255);
        color(rgb,.2,80,48,255,255,255);
        color(rgb,.5,120,24,0,255,0);
        path=render(p,"preview=true","previewFrom=.84","previewSeconds=.12");
        color(video(path),.05,120,24,0,0,255);
        silence(audio(path),.02,440);
        p.lanes.remove(second);p.lanes.remove(dubbing);
        green.speed=2;red.mute=true;
        path=render(p,"speed=2","look=mono");
        rgb=video(path);
        check(Math.abs(rgb.length/(3*W*H)-FPS)<=1,"Combined speed");
        color(rgb,.2,20,24,76,76,76);color(rgb,.75,20,24,150,150,150);
        silence(audio(path),.18,440);
        fail(p,"vcodec=copy");fail(p,"look=unknown");
        green.start=Double.NaN;fail(p,"speed=1");green.start=1;

        Tracks sound=new Tracks(false);
        Lane left=lane(sound,false),right=lane(sound,false),hidden=lane(sound,false);
        left.pan=-1;right.pan=1;
        Clip main=add(left,base,.3,.3,1.8);main.gain=.5;
        Clip backing=add(right,voice,.7,0,2);backing.speed=2;
        right.gain=.75;hidden.mute=true;
        add(hidden,base,2,0,.4);
        pcm=audio(render(sound,"limiter=false"));
        check(Math.abs(pcm.length/4-2.4*RATE)<50,"Missing audio tail");
        silence(pcm,.10,440);silence(pcm,.4,880);silence(pcm,2.15,440);
        double a0=tone(pcm,.9,0,440),a1=tone(pcm,.9,1,880);
        check(a0>1100&&a0<1700&&a1>1800&&a1<2500,"Wrong levels "+a0+" "+a1);
        check(tone(pcm,.9,1,440)<50&&tone(pcm,.9,0,880)<50,"Wrong pan");
        left.solo=true;main.fadeIn=.5;main.fadeOut=.5;
        pcm=audio(render(sound));
        silence(pcm,1,880);
        check(tone(pcm,.4,0,440)<a0*.35&&tone(pcm,1.67,0,440)<a0*.35,"Missing fades");
        right.solo=true;left.mute=true;
        pcm=audio(render(sound,"preview=true","previewFrom=.9","previewSeconds=.5","normalize=true"));
        silence(pcm,.1,440);
        check(tone(pcm,.1,1,880)>1500,"Missing solo at playhead");
        // A non-empty project can have entirely silent preview windows.
        pcm=audio(render(sound,"preview=true","previewFrom=1.98","previewSeconds=.3"));
        silence(pcm,.1,440);silence(pcm,.1,880);
        fail(sound,"acodec=copy");
        right.mute=true;fail(sound,"speed=1");
        System.out.println("PASS: "+checks+" multitrack renders, overlap, clipping boundaries, opacity, layers, stereo mix, fades, solo and previews.");
    }
}
