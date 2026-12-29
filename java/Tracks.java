// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import java.util.*;

/** Non-destructive project. Source offsets and project positions are seconds, before master speed. */
final class Tracks {
    static final int MAX_LANES=16,MAX_CLIPS=64;
    static final double LIMIT=86400,MIN=.02;
    boolean video;
    int width=1280,height=720,fps=30,selectedLane,selectedClip=-1,previewSeconds=5;
    double cursor,zoom=48;
    String title="";
    final ArrayList<Lane> lanes=new ArrayList<>();
    private Tracks(){}
    Tracks(boolean video){this.video=video;}

    static final class Lane {
        String name;
        boolean video,mute,solo,hidden,locked;
        double gain=1,pan;
        final ArrayList<Clip> clips=new ArrayList<>();
        private Lane(){}
        Lane(boolean video,String name){this.video=video;this.name=name;}
        double end(){double end=0;for(Clip c:clips)end=Math.max(end,c.end());return end;}
        Lane copy(){
            Lane l=new Lane(video,name);
            l.mute=mute;l.solo=solo;l.hidden=hidden;l.locked=locked;l.gain=gain;l.pan=pan;
            for(Clip c:clips)l.clips.add(c.copy());
            return l;
        }
    }
    static final class Clip implements Cloneable {
        int source,audioTrack;
        double start,in,out,speed=1,gain=1,pan,fadeIn,fadeOut,scale=1,x=.5,y=.5,opacity=1;
        boolean mute;
        private Clip(){}
        Clip(int source,double duration){this.source=source;out=duration;}
        double length(){return (out-in)/speed;}
        double end(){return start+length();}
        Clip copy(){try{return (Clip)super.clone();}catch(CloneNotSupportedException e){throw new AssertionError(e);}}
        void clampFades(){fadeIn=Math.min(fadeIn,length());fadeOut=Math.min(fadeOut,length());}
    }

    Tracks copy(){
        Tracks p=new Tracks(video);p.title=title;p.width=width;p.height=height;p.fps=fps;p.previewSeconds=previewSeconds;
        p.selectedLane=selectedLane;p.selectedClip=selectedClip;p.cursor=cursor;p.zoom=zoom;
        for(Lane l:lanes)p.lanes.add(l.copy());return p;
    }
    Lane lane(){return selectedLane>=0&&selectedLane<lanes.size()?lanes.get(selectedLane):null;}
    Clip clip(){Lane l=lane();return l==null||selectedClip<0||selectedClip>=l.clips.size()?null:l.clips.get(selectedClip);}
    int count(){int n=0;for(Lane l:lanes)n+=l.clips.size();return n;}
    double duration(){double v=0;for(Lane l:lanes)v=Math.max(v,l.end());return v;}
    boolean audible(Lane l){
        if(l.mute)return false;
        if(!l.solo)for(Lane other:lanes)if(other.solo)return false;
        return true;
    }
    boolean hasAudio(List<Commands.Input> sources){
        for(Lane l:lanes)if(audible(l))for(Clip c:l.clips)
            if(!c.mute&&sources.get(c.source).hasAudio)return true;
        return false;
    }
    Commands.Input canvas(List<Commands.Input> sources){
        Commands.Input v=new Commands.Input();v.width=video?width:0;v.height=video?height:0;
        v.fps=fps;v.duration=duration();v.hasAudio=hasAudio(sources);v.vcodec="";v.acodec="";
        return v;
    }
    private static void bound(double n,double lo,double hi,String what){
        if(!Double.isFinite(n)||n<lo-1e-8||n>hi+1e-8)throw new IllegalArgumentException("Check "+what+".");
    }
    void validate(List<Commands.Input> sources){
        bound(lanes.size(),1,MAX_LANES,"the number of tracks");
        bound(count(),1,MAX_CLIPS,"the number of clips");
        if(video){
            bound(width,2,4096,"canvas width");bound(height,2,4096,"canvas height");bound(fps,1,120,"frame rate");
            if((width&1)!=0||(height&1)!=0)throw new IllegalArgumentException("Use even canvas dimensions.");
        }
        boolean picture=false;
        for(Lane l:lanes){
            bound(l.gain,0,4,"track gain");bound(l.pan,-1,1,"track balance");
            for(Clip c:l.clips){
                bound(c.source,0,sources.size()-1,"the clip source");
                Commands.Input s=sources.get(c.source);
                if(s==null)throw new IllegalArgumentException("A source is missing. Choose it again in Sources.");
                if(l.video&&(!video||s.width<=0||s.height<=0))throw new IllegalArgumentException("Choose a video for "+l.name+".");
                if(!l.video&&!s.hasAudio)throw new IllegalArgumentException("Choose a file with sound for "+l.name+".");
                if(l.video&&!l.hidden)picture=true;
                bound(c.in,0,s.duration,"the source start");bound(c.out,c.in,s.duration+.001,"the source end");
                bound(c.speed,.125,8,"clip speed");bound(c.length(),MIN,LIMIT,"clip length");
                bound(c.start,0,LIMIT,"the clip position");bound(c.end(),MIN,LIMIT,"the project length (24 hours maximum)");
                bound(c.gain,0,4,"clip gain");bound(c.pan,-1,1,"clip balance");
                bound(c.fadeIn,0,c.length(),"fade in");bound(c.fadeOut,0,c.length(),"fade out");
                bound(c.x,0,1,"horizontal position");bound(c.y,0,1,"vertical position");
                bound(c.opacity,0,1,"opacity");bound(c.scale,.05,1,"clip size");bound(c.audioTrack,0,1024,"the source audio track");
            }
        }
        if(video&&!picture)throw new IllegalArgumentException("Show at least one video clip to export.");
        if(!video&&!hasAudio(sources))throw new IllegalArgumentException("Unmute at least one audio clip to export.");
    }
    void split(){
        Clip left=clip();
        if(left==null||lane().locked||cursor-left.start<MIN||left.end()-cursor<MIN)
            throw new IllegalArgumentException("Tap inside the selected clip to split it.");
        if(count()>=MAX_CLIPS)throw new IllegalArgumentException("This project already has 64 clips.");
        Clip right=left.copy();
        right.in=left.in+(cursor-left.start)*left.speed;left.out=right.in;right.start=cursor;
        left.fadeOut=right.fadeIn=0;left.clampFades();right.clampFades();
        lane().clips.add(++selectedClip,right);
    }
    /** Compress the list of URIs for a render. Unused sources can be missing without blocking export. */
    Tracks pack(List<String> inputs,List<String> used){
        Tracks p=copy();
        for(Lane l:p.lanes)for(Clip c:l.clips){
            String path=inputs.get(c.source);
            int i=used.indexOf(path);if(i<0){i=used.size();used.add(path);}
            c.source=i;
        }
        return p;
    }
}
