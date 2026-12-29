// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.app.AlertDialog;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import com.google.gson.Gson;
import java.util.*;
import java.util.function.*;
import static com.plasticbuild.prism.Main.F;
import static com.plasticbuild.prism.Main.W;
import static com.plasticbuild.prism.Tracks.*;

/** Keeps a project alive across layout changes. Views do not own edits or source grants. */
final class TrackStudio {
    private static final Gson JSON=new Gson();
    private final Main a;
    Tracks project;
    TrackMonitor.Still still;
    private final ArrayDeque<Tracks> undo=new ArrayDeque<>(),redo=new ArrayDeque<>();
    private final ArrayList<Integer> pending=new ArrayList<>();
    private int placement; // new layers, append, insert, audio layer, video layer
    private TrackCanvas timeline;
    private TrackMonitor monitor;
    private LinearLayout inspector;
    private TextView stamp,undoKey,redoKey;
    private int panel;
    private static final String[] ZONES={"Clip","Track","Project"};

    TrackStudio(Main host){a=host;}
    boolean active(){return project!=null&&a.editing();}
    static Tracks decode(String text){return JSON.fromJson(text,Tracks.class);}
    static void clean(Map<String,String> p){
        for(String k:"ranges remove parts segment smallest crop hdr strack externalSub atrack externalAudio replaceMusic musicLoop musicVolume musicSeek musicDelay addAudio".split(" "))p.remove(k);
        for(String k:new String[]{"acodec","vcodec"})if("copy".equals(p.get(k)))p.remove(k);
    }
    void detach(){
        if(monitor!=null)monitor.close();
        monitor=null;timeline=null;inspector=null;stamp=undoKey=redoKey=null;
    }
    void clear(){
        detach();still=null;undo.clear();redo.clear();pending.clear();placement=panel=0;project=null;
    }
    void save(Bundle state){
        if(active())state.putString("studio",JSON.toJson(project));
        state.putIntegerArrayList("pendingClips",new ArrayList<>(pending));state.putInt("placement",placement);
        state.putInt("studioPanel",panel);
    }
    void restore(Bundle state){
        if(state.containsKey("studio"))project=decode(state.getString("studio"));
        if(state.containsKey("pendingClips"))pending.addAll(state.getIntegerArrayList("pendingClips"));
        placement=state.getInt("placement");panel=state.getInt("studioPanel");
    }
    private SharedPreferences projects(){return a.getSharedPreferences("projects-"+a.tool,0);}
    boolean hasProjects(){return !projects().getAll().isEmpty();}
    private static final class Draft {
        Tracks project;
    TrackMonitor.Still still;
        ArrayList<String> files;
        HashMap<String,String> options;
    }
    private void saveNamed(){
        a.prompt("Save project","Project name",project.title,name->{
            if(name.isBlank()||name.length()>64){a.toast("Enter a project name of up to 64 characters.");return;}
            Runnable write=()->{
                project.title=name;Draft draft=new Draft();draft.project=project;
                draft.files=a.sources;draft.options=a.opts;
                projects().edit().putString(name,JSON.toJson(draft)).apply();
                a.toast("Project saved on this device.");a.refresh();
            };
            if(projects().contains(name))confirm("Replace the saved project “"+name+"”?",write);else write.run();
        });
    }
    private void confirm(String message,Runnable run){
        new AlertDialog.Builder(a).setMessage(message).setPositiveButton("Continue",(d,i)->run.run()).setNegativeButton("Cancel",null).show();
    }
    private void openNamed(){
        String[] names=projects().getAll().keySet().toArray(new String[0]);Arrays.sort(names,String.CASE_INSENSITIVE_ORDER);
        if(names.length==0){a.toast("You have no saved projects yet.");return;}
        a.choose("Saved projects",names,i->a.choose(names[i],new String[]{"Open project","Delete saved project"},action->{
            if(action==1){confirm("Delete this saved project? Source files will stay on your device.",()->{
                projects().edit().remove(names[i]).apply();a.refresh();
            });return;}
            Runnable load=()->{
                try{
                    Draft d=JSON.fromJson(projects().getString(names[i],""),Draft.class);
                    if(d==null||d.files==null||d.files.isEmpty()||d.options==null||d.project==null||d.project.video!=a.tool.equals("vedit"))
                        throw new IllegalArgumentException();
                    a.reset(a.tool);project=d.project;a.sources.addAll(d.files);a.opts.putAll(d.options);a.go(3);
                }catch(RuntimeException failure){a.toast("This project could not be opened.");}
            };
            if(!a.sources.isEmpty())confirm("Open this project and set aside unsaved edits?",load);else load.run();
        }));
    }
    void startControls(){
        if(!a.sources.isEmpty()){
            a.gap(a.body,8);
            a.body.addView(a.button("Open multitrack",true,this::begin),F,W);
            a.hint("Layer clips, mix audio and save an editable project. Original files stay unchanged.");
        }
        if(hasProjects()){a.gap(a.body,6);a.body.addView(a.button("Open saved project",false,this::openNamed),F,W);}
    }
    private Media media(int index){return a.media.get(a.sources.get(index));}
    private void sizeFrom(Commands.Input s){
        double fit=Math.min(1,4096.0/Math.max(s.width,s.height));
        project.width=Math.max(2,2*(int)Math.round(s.width*fit/2));
        project.height=Math.max(2,2*(int)Math.round(s.height*fit/2));
        project.fps=s.fps>0?Math.max(1,Math.min(60,(int)Math.round(s.fps))):30;
    }
    private Lane addLane(boolean video){
        if(project.lanes.size()>=MAX_LANES)throw new IllegalArgumentException("Use up to 16 tracks per project.");
        int n=1;for(Lane l:project.lanes)if(l.video==video)n++;
        Lane lane=new Lane(video,(video?"Video ":"Audio ")+n);
        project.selectedLane=project.lanes.size();project.selectedClip=-1;project.lanes.add(lane);
        return lane;
    }
    private void put(Lane lane,Clip clip){
        if(project.count()>=MAX_CLIPS)throw new IllegalArgumentException("Use up to 64 clips per project.");
        if(clip.end()>LIMIT||clip.length()<MIN)throw new IllegalArgumentException("Check the clip length and position.");
        lane.clips.add(clip);project.selectedLane=project.lanes.indexOf(lane);project.selectedClip=lane.clips.size()-1;
    }
    private void begin(){
        if(a.sources.size()>MAX_LANES){a.toast("Start with up to 16 files, then append clips to existing tracks.");return;}
        if(a.opts.containsKey("externalAudio")||a.opts.containsKey("crop")||a.opts.containsKey("externalSub")||a.opts.containsKey("strack")){
            confirm("Multitrack uses its own layers. Clear the single-clip crop and subtitle or music attachments? You can add music as a new track.",this::initialize);
        }else initialize();
    }
    /** Keep the base video visible on import. Additional layers start in alternating corners. */
    private void placeLayer(Clip clip,int layer){
        if(layer<=0)return;
        clip.scale=.4;
        clip.x=(layer-1)%2==0?.94:.06;
        clip.y=(layer-1)%4<2?.92:.08;
    }
    private void initialize(){
        try{
            Tracks p=new Tracks(a.tool.equals("vedit"));project=p;
            int pictures=0;
            for(int i=0;i<a.sources.size();i++){
                Media m=media(i);
                if(m==null)throw new IllegalArgumentException("Wait for the media to load, or remove unreadable files.");
                Commands.Input source=m.input;
                boolean video=p.video&&source.width>0;
                if(!video&&!source.hasAudio)throw new IllegalArgumentException("Choose a clip with an audio track.");
                if(!Double.isFinite(source.duration)||source.duration<MIN)throw new IllegalArgumentException("This file has no usable duration.");
                if(video&&pictures==0)sizeFrom(source);
                Lane lane=addLane(video);
                ArrayList<double[]> sections=new ArrayList<>(Commands.ranges(i==0?a.opts.get("ranges"):null,source.duration,ExportService.yes(a.opts,"remove")));
                if(sections.isEmpty())sections.add(new double[]{0,source.duration});
                for(double[] part:sections){
                    Clip c=new Clip(i,part[1]);c.start=lane.end();c.in=part[0];
                    if(video)placeLayer(c,pictures);
                    if(i==0)c.audioTrack=ExportService.n(a.opts,"atrack",0);
                    put(lane,c);
                }
                if(video)pictures++;
            }
            project.selectedLane=0;project.selectedClip=0;fit();
            clean(a.opts);a.opts.putIfAbsent("limiter","true");a.section="";a.go(3);
        }catch(IllegalArgumentException e){project=null;a.toast(e.getMessage());}
    }
    private void pick(int method){
        if(!pending.isEmpty()){a.toast("Wait for the current import.");return;}
        placement=method;a.pick("multitrack");
    }
    void receive(List<String> paths){
        if(!active())return;
        for(String path:paths){
            if(placement<0){
                int i=-placement-1;
                if(i<a.sources.size()){a.sources.set(i,path);still=null;a.failed.remove(path);}
                placement=0;break;
            }
            if(pending.size()+project.count()>=MAX_CLIPS){a.toast("Use up to 64 clips per project.");break;}
            int i=a.sources.indexOf(path);
            if(i<0){if(a.sources.size()>=MAX_CLIPS){a.toast("Source library full. Remove unused sources first.");break;}
                i=a.sources.size();a.sources.add(path);}
            a.failed.remove(path);pending.add(i);
        }
        a.refresh();
    }
    void resolve(){
        if(!active())return;
        boolean wait=false;
        for(String path:a.sources)a.inspect(path);
        for(int i:pending)if(media(i)==null&&!a.failed.contains(a.sources.get(i)))wait=true;
        if(pending.isEmpty()||wait)return;
        Tracks old=project.copy();
        try{
            double at=project.cursor;
            for(int i:pending){
                Media m=media(i);if(m==null)throw new IllegalArgumentException("Unable to read the selected file.");
                boolean current=placement==1||placement==2;
                Lane l=current?project.lane():addLane(placement==4||placement==0&&project.video&&m.input.width>0);
                if(l==null||l.locked)throw new IllegalArgumentException("Select an unlocked track.");
                if(l.video?m.input.width<=0:!m.input.hasAudio)throw new IllegalArgumentException(l.video?"Choose a video clip.":"Choose a file containing sound.");
                if(!Double.isFinite(m.input.duration)||m.input.duration<MIN)throw new IllegalArgumentException("Clip duration is unavailable.");
                Clip c=new Clip(i,m.input.duration);
                c.start=placement==1?l.end():at;
                if(l.video&&!current)placeLayer(c,(int)project.lanes.stream().filter(v->v.video&&!v.clips.isEmpty()).count());
                put(l,c);if(current)at=c.end();
            }
            remember(old);panel=0;project.cursor=project.clip().start;
        }catch(IllegalArgumentException e){project=old;a.toast(e.getMessage());}
        finally{placement=0;pending.clear();}
    }
    private void remember(Tracks previous){
        if(undo.size()==40)undo.removeFirst();undo.addLast(previous);redo.clear();
    }
    private void history(boolean backwards){
        ArrayDeque<Tracks> src=backwards?undo:redo;
        if(src.isEmpty())return;
        (backwards?redo:undo).addLast(project.copy());project=src.removeLast();a.refresh();
    }
    private void edit(Runnable task){
        Tracks old=project.copy();
        try{task.run();remember(old);}
        catch(IllegalArgumentException e){project=old;a.toast(e.getMessage());}
        a.refresh();
    }
    boolean canExport(){
        try{
            if(!pending.isEmpty())throw new IllegalArgumentException("Wait for all clips to load.");
            List<Commands.Input> inputs=new ArrayList<>();
            for(int i=0;i<a.sources.size();i++)inputs.add(media(i)==null?null:media(i).input);
            project.validate(inputs);return true;
        }catch(IllegalArgumentException e){a.toast(e.getMessage());return false;}
    }
    void export(Intent i,Map<String,String> options,boolean preview){
        ArrayList<String> used=new ArrayList<>();
        Tracks packed=project.pack(a.sources,used);clean(options);
        if(!project.title.isBlank())options.putIfAbsent("name",project.title);
        if(preview){
            double from=project.duration()-project.cursor<.03?0:project.cursor;
            options.put("previewFrom",""+from);options.put("previewSeconds",""+project.previewSeconds);
        }
        i.putStringArrayListExtra("uris",used).putExtra("timeline",JSON.toJson(packed))
            .putExtra("options",new org.json.JSONObject(options).toString());
    }

    private LinearLayout line(){
        LinearLayout r=a.box(true);a.body.addView(r,F,W);a.gap(a.body,6);return r;
    }
    private TextView key(LinearLayout row,String title,boolean strong,Runnable task){
        if(row.getChildCount()>0)a.gap(row,5);
        TextView t=a.button(title,strong,task);a.pad(t,3,8);t.setTextSize(13);t.setMinHeight(a.dp(43));
        row.addView(t,a.weight());return t;
    }
    private void available(View v,boolean on){v.setEnabled(on);v.setAlpha(on?1:.4f);}
    private void fit(){
        double w=Math.max(135,(a.twoPane?a.contentWidth()*.575:a.contentWidth())-135);
        project.zoom=Math.max(.005,Math.min(600,w/Math.max(project.duration(),.05)));
    }
    private String decimal(double n){
        String text=String.format(Locale.US,"%.3f",n);return text.replaceFirst("\\.?0+$","");
    }
    private String clock(double s){
        long ms=Math.round(s*1000);return String.format(Locale.US,"%02d:%02d.%03d",ms/60000,ms/1000%60,ms%1000);
    }
    private void time(){
        if(stamp==null)return;
        stamp.setText(clock(project.cursor)+"   /   "+clock(project.duration()));
        if(monitor!=null)monitor.show(project);
    }
    private void cue(double position){
        project.cursor=Math.max(0,Math.min(LIMIT,position));timeline.sync();time();
    }
    private void seek(){
        number("Playhead position",project.cursor,0,LIMIT,n->cue(n),false);
    }
    private void number(String title,double current,double lo,double hi,DoubleConsumer cb,boolean change){
        a.prompt(title,"From "+decimal(lo)+" to "+decimal(hi),decimal(current),s->{
            if(s.isBlank())return;
            try{
                double n=Double.parseDouble(s.replace(',','.'));
                if(n<lo-1e-8||n>hi+1e-8||!Double.isFinite(n))throw new NumberFormatException();
                if(change)edit(()->cb.accept(n));else cb.accept(n);
            }catch(NumberFormatException e){a.toast("Enter a value between "+decimal(lo)+" and "+decimal(hi)+".");}
        });
    }
    private void seconds(String label,double now,double lo,double hi,DoubleConsumer update){
        a.row(label,decimal(now)+" s",()->number(label+" (seconds)",now,lo,hi,update,true));
    }
    private void seekZoom(double factor){
        if(factor==0)fit();else project.zoom=Math.max(.005,Math.min(600,project.zoom*factor));
        timeline.sync();
    }
    void draw(){
        // Keep the destination lane, cursor and source indices stable until all probes finish.
        if(!pending.isEmpty()){
            a.title("Importing clips");
            a.hint("Reading "+pending.size()+" clips. Your existing edit is preserved.");
            a.body.addView(a.button("Cancel import",false,()->{pending.clear();placement=0;a.refresh();}),F,W);
            a.controlsPane();
            return;
        }
        LinearLayout intro=a.box(true);a.gap(a.body,4);
        TextView title=a.text(project.title.isBlank()?"Multitrack":project.title,19,a.ink,true);
        title.setEllipsize(TextUtils.TruncateAt.END);title.setSingleLine();intro.addView(title,a.weight());
        intro.addView(a.button("Save project",false,this::saveNamed));a.body.addView(intro,F,W);a.gap(a.body,8);
        if(project.video){
            monitor=new TrackMonitor(a);
            int h=a.getResources().getConfiguration().screenHeightDp;
            int width=(int)((a.twoPane?.57:1)*a.contentWidth())-a.pad*2;
            int max=Math.max(110,Math.min(a.twoPane?370:270,(int)(h*.31)));
            a.body.addView(monitor,F,a.dp(Math.max(96,Math.min(max,(int)(width*project.height/(double)project.width)))));
            a.gap(a.body,4);
        }
        LinearLayout clock=line();
        stamp=a.text("",14,a.ink,true);stamp.setTypeface(Typeface.MONOSPACE);stamp.setMinHeight(a.dp(42));stamp.setGravity(Gravity.CENTER_VERTICAL);
        stamp.setContentDescription("Set playhead");a.tap(stamp,this::seek);clock.addView(stamp,a.weight());
        TextView seek=a.button("Go to",false,this::seek);seek.setTextSize(13);clock.addView(seek);
        timeline=new TrackCanvas(a,project,this::selection,()->remember(project.copy()));
        timeline.onScrub(this::time);a.body.addView(timeline,F,W);a.gap(a.body,8);
        LinearLayout tools=line();
        key(tools,"＋ Track",true,this::newTrack);
        key(tools,"＋ Clip",false,this::addClip);
        key(tools,"Split",false,()->edit(project::split));
        LinearLayout history=line();
        undoKey=key(history,"Undo",false,()->history(true));redoKey=key(history,"Redo",false,()->history(false));
        key(history,"−",false,()->seekZoom(.5)).setContentDescription("Zoom out");
        key(history,"Fit",false,()->seekZoom(0));
        key(history,"＋",false,()->seekZoom(2)).setContentDescription("Zoom in");
        if(!a.failed.isEmpty())a.hint("One or more files are unavailable. Open Project → Sources to reconnect them.");
        else if(!a.expanded)a.hint("Tap the ruler to seek. Drag a selected clip or its edges to move or trim it. Pinch to zoom.");
        if(project.video)a.hint("The frame shows layer placement. Preview renders the final effects and audio from the playhead.");
        a.controlsPane();
        inspector=a.box(false);a.body.addView(inspector,F,W);
        selection();
    }
    private void selection(){
        if(inspector==null)return;
        time();available(undoKey,!undo.isEmpty());available(redoKey,!redo.isEmpty());
        LinearLayout outer=a.body;a.body=inspector;inspector.removeAllViews();
        try{
            Lane l=project.lane();Clip c=project.clip();
            if(panel==0&&c==null)panel=l==null?2:1;
            LinearLayout tabs=line();
            for(int k=0;k<ZONES.length;k++){
                int i=k;TextView t=key(tabs,ZONES[i],panel==i,()->{panel=i;selection();});
                available(t,i==2||i==0&&c!=null||i==1&&l!=null);
            }
            if(panel==0)clipPanel(l,c);else if(panel==1)trackPanel(l);else projectPanel();
        }finally{a.body=outer;}
    }
    private void newTrack(){
        String[] names=project.video?new String[]{"Video layer","Audio track","Empty video track","Empty audio track"}:new String[]{"Audio track","Empty audio track"};
        a.choose("Add track",names,i->{
            boolean video=project.video&&i%2==0;
            if(i<(project.video?2:1))pick(video?4:3);
            else edit(()->{addLane(video);panel=1;});
        });
    }
    private void addClip(){
        Lane lane=project.lane();
        if(lane==null){newTrack();return;}
        if(lane.locked){a.toast("Unlock this track first.");return;}
        a.choose("Add to "+lane.name,new String[]{"At playhead","Append to end","Reuse a source"},i->{
            if(i<2){pick(i==0?2:1);return;}
            a.choose("Reuse at playhead",sourceNames(),k->{placement=2;receive(List.of(a.sources.get(k)));});
        });
    }
    private void slider(String title,double current,int from,int to,DoubleConsumer update){
        LinearLayout b=a.box(false),r=a.box(true);a.pad(b,12,6);b.setBackground(a.round(a.panel,14));
        r.addView(a.text(title,14,a.ink,true),a.weight());
        TextView value=a.text(Math.round(current*100)+"%",14,a.accent,true);r.addView(value);
        b.addView(r,F,W);SeekBar bar=new SeekBar(a);bar.setContentDescription(title);
        bar.setMax(to-from);bar.setProgress((int)Math.round(current*100)-from);
        bar.setProgressTintList(ColorStateList.valueOf(a.accent));bar.setThumbTintList(ColorStateList.valueOf(a.accent));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            boolean tracking;
            public void onStartTrackingTouch(SeekBar v){tracking=true;remember(project.copy());}
            public void onStopTrackingTouch(SeekBar v){tracking=false;}
            public void onProgressChanged(SeekBar v,int n,boolean user){
                if(!user)return;
                if(!tracking)remember(project.copy());
                update.accept((n+from)/100d);value.setText((n+from)+"%");
                timeline.invalidate();time();available(undoKey,true);available(redoKey,false);
            }
        });
        b.addView(bar,F,a.dp(40));a.body.addView(b,F,W);a.gap(a.body,5);
    }
    private void clipPanel(Lane lane,Clip c){
        Media m=media(c.source);
        String name=m==null?"Source "+(c.source+1):m.name;
        TextView label=a.text(lane.name+"   ·   "+name,15,a.ink,true);
        label.setMaxLines(2);label.setEllipsize(TextUtils.TruncateAt.MIDDLE);a.pad(label,3,8);a.body.addView(label,F,W);
        if(lane.locked){a.hint("Unlock this track in Track to edit its clips.");return;}
        LinearLayout quick=line();
        key(quick,"Duplicate",false,()->edit(()->{
            Clip next=c.copy();next.start=c.end();put(lane,next);project.cursor=next.start;
        }));
        key(quick,"Move",false,()->moveClip(lane,c));
        key(quick,"Delete",false,()->edit(()->{
            lane.clips.remove(c);project.selectedClip=Math.min(lane.clips.size()-1,project.selectedClip);
        }));
        seconds("Starts at",c.start,0,LIMIT-c.length(),n->{c.start=n;project.cursor=n;});
        seconds("Source in",c.in,0,c.out-MIN*c.speed,n->{c.in=n;c.clampFades();});
        if(m!=null)seconds("Source out",c.out,c.in+MIN*c.speed,Math.min(m.input.duration,c.in+(LIMIT-c.start)*c.speed),n->{c.out=n;c.clampFades();});
        if(m!=null&&m.input.hasAudio){
            LinearLayout sound=line();
            key(sound,c.mute?"Unmute clip":"Mute clip",c.mute,()->edit(()->c.mute=!c.mute));
            if(lane.video)key(sound,"Detach audio",false,()->edit(()->{
                Clip audio=c.copy();audio.mute=false;
                Lane detached=addLane(false);detached.gain=lane.gain;detached.pan=lane.pan;detached.mute=lane.mute;detached.solo=lane.solo;
                put(detached,audio);c.mute=true;
            }));
            slider("Clip volume",c.gain,0,400,n->c.gain=n);
            if(a.expanded){
                slider("Clip pan",c.pan,-100,100,n->c.pan=n);
                if(m.audioTracks.length>1)a.row("Source audio",m.audioTracks[Math.min(m.audioTracks.length-1,c.audioTrack)],()->
                    a.choose("Source audio",m.audioTracks,k->edit(()->c.audioTrack=k)));
            }
        }
        if(lane.video){
            slider("Layer size",c.scale,5,100,n->c.scale=n);
            a.row("Position",Math.round(c.x*100)+"%, "+Math.round(c.y*100)+"%",()->
                a.choose("Position within frame",new String[]{"Top left","Top center","Top right","Middle left","Center","Middle right","Bottom left","Bottom center","Bottom right"},i->
                    edit(()->{c.x=i%3*.5;c.y=i/3*.5;})));
            if(a.expanded){
                slider("Horizontal",c.x,0,100,n->c.x=n);slider("Vertical",c.y,0,100,n->c.y=n);
                slider("Opacity",c.opacity,0,100,n->c.opacity=n);
            }
        }
        if(a.expanded){
            a.row("Clip speed",decimal(c.speed)+"×",()->number("Clip speed",c.speed,Math.max(.125,(c.out-c.in)/(LIMIT-c.start)),
                Math.min(8,(c.out-c.in)/MIN),n->{c.speed=n;c.clampFades();},true));
            seconds("Clip fade in",c.fadeIn,0,c.length(),n->c.fadeIn=n);
            seconds("Clip fade out",c.fadeOut,0,c.length(),n->c.fadeOut=n);
            a.row("Close gap before clip","Snap",()->edit(()->{
                double at=0;for(Clip old:lane.clips)if(old!=c&&old.end()<=c.start)at=Math.max(at,old.end());
                c.start=at;project.cursor=at;
            }));
        }
    }
    private void moveClip(Lane lane,Clip c){
        List<Lane> targets=new ArrayList<>();List<String> names=new ArrayList<>();
        names.add("Move to playhead");names.add("Move to project start");
        for(Lane dest:project.lanes)if(dest!=lane&&!dest.locked&&dest.video==lane.video){
            targets.add(dest);names.add(dest.name);
        }
        names.add("New "+(lane.video?"video":"audio")+" track");
        a.choose("Move clip",names.toArray(new String[0]),k->edit(()->{
            if(k<2){c.start=k==0?project.cursor:0;if(c.end()>LIMIT)throw new IllegalArgumentException("Position exceeds 24 hours.");}
            else{
                Lane dest=k==names.size()-1?addLane(lane.video):targets.get(k-2);
                lane.clips.remove(c);put(dest,c);
            }
            project.cursor=c.start;
        }));
    }
    private void trackPanel(Lane lane){
        a.row("Track name",lane.name,()->a.prompt("Track name","Name",lane.name,name->{
            if(!name.isBlank())edit(()->lane.name=name.substring(0,Math.min(48,name.length())));
        }));
        LinearLayout toggles=line();
        key(toggles,lane.mute?"Unmute":"Mute",lane.mute,()->edit(()->lane.mute=!lane.mute));
        key(toggles,"Solo",lane.solo,()->edit(()->lane.solo=!lane.solo));
        if(lane.video)key(toggles,lane.hidden?"Show":"Hide",lane.hidden,()->edit(()->lane.hidden=!lane.hidden));
        key(toggles,lane.locked?"Unlock":"Lock",lane.locked,()->edit(()->lane.locked=!lane.locked));
        slider("Track volume",lane.gain,0,400,n->lane.gain=n);
        if(a.expanded)slider("Track pan",lane.pan,-100,100,n->lane.pan=n);
        if(lane.locked){a.hint("Clip positions and contents are locked. You can still adjust the mix.");return;}
        LinearLayout order=line();
        key(order,lane.video?"Bring forward":"Move up",false,()->moveTrack(lane,lane.video?1:-1));
        key(order,lane.video?"Send back":"Move down",false,()->moveTrack(lane,lane.video?-1:1));
        if(a.expanded){
            seconds("Track starts at",firstTime(lane),0,LIMIT-lane.end()+firstTime(lane),n->{
                double delta=n-firstTime(lane);for(Clip c:lane.clips)c.start+=delta;
            });
            a.row("Duplicate track","Copy",()->edit(()->{
                if(project.count()+lane.clips.size()>MAX_CLIPS)throw new IllegalArgumentException("Use up to 64 clips.");
                addLane(lane.video);Lane copy=lane.copy();copy.name+=" copy";project.lanes.set(project.selectedLane,copy);
            }));
        }
        if(project.lanes.size()>1)a.row("Remove track","Delete",()->confirm("Remove this track and its clips?",()->edit(()->{
            project.lanes.remove(lane);project.selectedLane=Math.max(0,project.selectedLane-1);project.selectedClip=-1;
        })));
    }
    private double firstTime(Lane l){double t=l.end();for(Clip c:l.clips)t=Math.min(t,c.start);return t;}
    private void moveTrack(Lane l,int direction){
        int start=project.selectedLane;
        for(int i=start+direction;i>=0&&i<project.lanes.size();i+=direction){
            if(project.lanes.get(i).video!=l.video)continue;
            int end=i;
            edit(()->{Collections.swap(project.lanes,start,end);project.selectedLane=end;});return;
        }
        a.toast("This track is already at the edge.");
    }
    private String[] sourceNames(){
        String[] names=new String[a.sources.size()];
        for(int i=0;i<names.length;i++){
            Media m=media(i);names[i]=(i+1)+"   "+(m==null?"Unavailable source":m.name);
        }
        return names;
    }
    private void projectPanel(){
        a.hint(project.lanes.size()+" tracks   ·   "+project.count()+" clips   ·   "+clock(project.duration()));
        a.row("Sources",a.sources.size()+" files",()->a.choose("Source files",sourceNames(),index->{
            a.choose("Source "+(index+1),new String[]{"Replace or reconnect file","Remove unused files"},k->{
                if(k==0){pick(-index-1);return;}
                confirm("Clear unused sources and timeline undo history?",()->{
                    ArrayList<String> used=new ArrayList<>();Tracks next=project.pack(a.sources,used);
                    if(used.isEmpty()){a.toast("Add a clip first.");return;}
                    a.sources.clear();a.sources.addAll(used);a.failed.retainAll(used);project=next;undo.clear();redo.clear();a.refresh();
                });
            });
        }));
        if(project.video){
            String[] formats={"First video","Landscape  ·  1920 × 1080","Portrait  ·  1080 × 1920","Square  ·  1080 × 1080","Landscape  ·  1280 × 720","Portrait  ·  720 × 1280","UHD  ·  3840 × 2160"};
            a.row("Canvas",project.width+" × "+project.height,()->a.choose("Canvas",formats,i->edit(()->{
                if(i==0){
                    for(int index=0;index<a.sources.size();index++){Media m=media(index);if(m!=null&&m.input.width>0){sizeFrom(m.input);return;}}
                    throw new IllegalArgumentException("No video source.");
                }
                project.width=new int[]{0,1920,1080,1080,1280,720,3840}[i];
                project.height=new int[]{0,1080,1920,1080,720,1280,2160}[i];
            })));
            if(a.expanded)a.row("Timeline frame rate",project.fps+" fps",()->a.choose("Frames per second",new String[]{"24","25","30","50","60"},i->
                edit(()->project.fps=new int[]{24,25,30,50,60}[i])));
            a.hint("Layers use SDR. Multiple 4K clips can require substantial memory.");
        }
        a.row("Preview from playhead",project.previewSeconds==86400?"To end":project.previewSeconds+" s",()->
            a.choose("Preview length",new String[]{"5 seconds","15 seconds","30 seconds","To end"},i->{
                project.previewSeconds=new int[]{5,15,30,86400}[i];a.refresh();
            }));
        if(hasProjects())a.row("Open saved project","Browse",this::openNamed);
        a.hint("Projects store edits and local file references. Keep originals available or reconnect them in Sources.");
    }
}
