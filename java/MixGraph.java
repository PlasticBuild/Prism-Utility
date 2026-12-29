// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Compose independently timed clips directly into the video and audio buses used by Commands.
 * Edits reference source indices, never filter strings or paths. All times here are project seconds.
 */
final class MixGraph {
    private MixGraph() {}
    record Read(Commands.Input input,double seek,double seconds,boolean picture,boolean sound) {}
    private static String n(double value){return String.format(Locale.ROOT,"%.6f",value);}

    static List<Read> plan(Tracks project,List<Commands.Input> sources,List<String> graph,
                           boolean audio,double first,double last){
        List<Read> reads=new ArrayList<>();
        String length=n(last-first);
        String canvas="[background]";
        if(project.video)graph.add("color=c=black:s="+project.width+"x"+project.height
                +":r="+project.fps+":d="+length+",format=yuv420p,setsar=1"+canvas);
        // An explicit silent clock keeps gaps and the tail when a visible layer has no audio.
        List<String> sounds=new ArrayList<>();
        if(audio){
            graph.add(silence(length)+"[clock]");
            sounds.add("[clock]");
        }
        for(Tracks.Lane lane:project.lanes){
            boolean visible=project.video && lane.video && !lane.hidden;
            boolean audible=audio && project.audible(lane) && lane.gain>0;
            for(Tracks.Clip clip:lane.clips){
                double begin=Math.max(first,clip.start);
                double span=Math.min(last,clip.end())-begin;
                if(span<.000001)continue;
                Commands.Input source=sources.get(clip.source);
                boolean picture=visible && clip.opacity>0;
                boolean sound=audible && source.hasAudio && !clip.mute && clip.gain>0;
                if(!picture && !sound)continue;
                // Preview from any playhead position, without decoding earlier clips.
                double elapsed=begin-clip.start;
                double at=begin-first;
                int i=reads.size();
                reads.add(new Read(source,clip.in+elapsed*clip.speed,span*clip.speed,picture,sound));
                if(picture){
                    String foreground="[picture"+i+"]",composite="[canvas"+i+"]";
                    graph.add("["+i+":V:0]"+picture(project,clip,source,elapsed,at)+foreground);
                    // Exclude the end frame even when FFmpeg repeats the last frame of a layer.
                    graph.add(canvas+foreground+"overlay=x=(W-w)*"+n(clip.x)+":y=(H-h)*"+n(clip.y)
                            +":enable='gte(t,"+n(at)+")*lt(t,"+n(at+span)+")'"+composite);
                    canvas=composite;
                }
                if(sound){
                    String signal="[signal"+i+"]";
                    graph.add("["+i+":a:"+clip.audioTrack+"]"+sound(lane,clip,elapsed,span)+signal);
                    if(at>0){
                        // Concatenating a generator avoids a delay buffer proportional to the
                        // offset of the clip (hundreds of MB per track for long recordings).
                        String pad="[lead"+i+"]",timed="[timed"+i+"]";
                        graph.add(silence(n(at))+pad);
                        graph.add(pad+signal+"concat=n=2:v=0:a=1"+timed);
                        signal=timed;
                    }
                    sounds.add(signal);
                }
            }
        }
        if(project.video)graph.add(canvas+"null[video]");
        if(audio)graph.add(String.join("",sounds)+(sounds.size()==1?"anull":
                "amix=inputs="+sounds.size()+":normalize=0:duration=first:dropout_transition=0")+"[audio]");
        return reads;
    }

    private static String silence(String duration){
        return "anullsrc=sample_rate=48000:channel_layout=stereo:duration="+duration+",aformat=sample_fmts=fltp";
    }
    private static void fades(List<String> filters,Tracks.Clip clip,boolean video,double elapsed){
        if(clip.fadeIn==0 && clip.fadeOut==0)return;
        String type=video?"fade":"afade";
        String alpha=video?":alpha=1":"";
        String pts=video?"setpts":"asetpts";
        // A preview that begins inside an existing fade must start at that fade's level.
        if(elapsed>0)filters.add(pts+"=PTS-STARTPTS+"+n(elapsed)+"/TB");
        if(clip.fadeIn>0)filters.add(type+"=t=in:st=0:d="+n(clip.fadeIn)+alpha);
        if(clip.fadeOut>0)filters.add(type+"=t=out:st="+n(Math.max(0,clip.length()-clip.fadeOut))
                +":d="+n(clip.fadeOut)+alpha);
        if(elapsed>0)filters.add(pts+"=PTS-STARTPTS");
    }

    private static String picture(Tracks project,Tracks.Clip clip,Commands.Input src,double elapsed,double at){
        List<String> f=new ArrayList<>();
        int w=Math.max(2,2*(int)Math.round(project.width*clip.scale/2));
        int h=Math.max(2,2*(int)Math.round(project.height*clip.scale/2));
        f.add("settb=AVTB");
        f.add("setpts=(PTS-STARTPTS)/"+n(clip.speed));
        f.add("fps="+project.fps+":round=up");
        if(src.hdr)f.add(Commands.toSDR(src));
        f.add("scale="+w+":"+h+":force_original_aspect_ratio=decrease:force_divisible_by=2");
        f.add("setsar=1");
        f.add("format=yuva420p");
        if(clip.opacity<1)f.add("lut=a=val*"+n(clip.opacity));
        fades(f,clip,true,elapsed);
        if(at>0)f.add("setpts=PTS-STARTPTS+"+n(at)+"/TB");
        return String.join(",",f);
    }

    private static String sound(Tracks.Lane lane,Tracks.Clip clip,double elapsed,double span){
        List<String> f=new ArrayList<>();
        f.add("aresample=48000");
        f.add("aformat=sample_fmts=fltp:channel_layouts=stereo");
        f.add("asetpts=PTS-STARTPTS");
        if(clip.speed!=1)Commands.tempo(f,clip.speed);
        f.add("atrim=duration="+n(span));
        double gain=lane.gain*clip.gain;
        double pan=Math.max(-1,Math.min(1,lane.pan+clip.pan));
        if(pan!=0){
            double left=gain*(1-Math.max(0,pan)),right=gain*(1+Math.min(0,pan));
            f.add("pan=stereo|c0="+n(left)+"*c0|c1="+n(right)+"*c1");
        }else if(gain!=1)f.add("volume="+n(gain));
        fades(f,clip,false,elapsed);
        return String.join(",",f);
    }
}
