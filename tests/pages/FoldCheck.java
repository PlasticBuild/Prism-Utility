// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.EditText;
import android.view.inspector.WindowInspector;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Resize the disposable emulator with a real edit in progress, then return to phone size. */
final class FoldCheck {
    private final Instrumentation inst;
    private final Activity main;
    private FoldCheck(Instrumentation inst,Activity main){this.inst=inst;this.main=main;}
    static String run(Instrumentation inst,Activity main)throws Exception{
        return new FoldCheck(inst,main).test();
    }
    private String test()throws Exception{
        FilesTest.tapFile("prism-sample.mp4");FilesTest.pick("Video Editor");
        await("media metadata",()->!((Map<?,?>)field(main,"media")).isEmpty());
        tap("Open multitrack");
        await("phone timeline",()->project()!=null&&count()==1&&layout(false));
        // A metadata callback can trigger one final refresh after source selection.
        await("ready timeline",()->layout(false)&&canvas().isLaidOut());
        await("phone video frame",this::frameReady);
        await("timeline thumbnails",()->((android.util.LruCache<?,?>)field(canvas(),"cache")).size()>0);
        LayoutShot.save(inst,main,"timeline");
        // Select the first clip and scrub the ruler to its midpoint, using real view events.
        ui(()->gesture(.5,false,0,0));
        ui(()->gesture(.5,true,0,0));
        await("playhead",()->Math.abs(cursor()-.5)<.003&&(Integer)field(project(),"selectedClip")==0);
        tap("Split");await("split",()->count()==2);
        tap("Undo");await("undo",()->count()==1);
        tap("Redo");await("redo",()->count()==2&&layout(false));
        // Trim the newly split clip at its left handle, undo, then move it onto a new layer.
        ui(()->gesture(.51,false,24,0));
        await("trim from the left",()->(Double)field(clips(lanes().get(0)).get(1),"in")>.54);
        tap("Undo");
        await("restore source in point",()->Math.abs((Double)field(clips(lanes().get(0)).get(1),"in")-.5)<.003);
        tap("＋ Track");choose("Empty video track");
        await("new video layer",()->lanes().size()==2&&layout(false)&&canvas().getHeight()>=180);
        ui(()->gesture(.75,false,0,0));
        await("selected second clip",()->(Integer)field(project(),"selectedClip")==1);
        ui(()->gesture(.75,false,28,-72));
        await("cross-track move",()->clips(lanes().get(0)).size()==1&&clips(lanes().get(1)).size()==1
                &&(Double)field(clips(lanes().get(1)).get(0),"start")>.54&&(Integer)field(project(),"selectedLane")==1);
        tap("Clip");
        await("moved video frame",this::frameReady);
        String[] snapshot=new String[1];
        ui(()->snapshot[0]=fingerprint());
        try{
            size("1200x900");
            await("unfolded two-pane editor",()->layout(true));
            ui(()->check(snapshot[0].equals(fingerprint()),"Project changed while unfolding"));
            await("unfolded video frame",this::frameReady);
            LayoutShot.save(inst,main,"timeline");
            boolean[] previous=new boolean[1];
            ui(()->previous[0]=(Boolean)field(main,"expanded"));
            tap("Switch editing mode");
            await("editing mode switch",()->layout(true)&&(Boolean)field(main,"expanded")!=previous[0]
                    &&label(root(),previous[0]?"Basic":"Advanced")!=null
                    &&(label((View)field(main,"sideScroll"),"Clip speed")!=null)!=previous[0]);
            ui(()->check(snapshot[0].equals(fingerprint()),"Project changed on mode switch"));
        }finally{size("480x800");}
        await("refolded single-pane editor",()->layout(false));
        ui(()->check(snapshot[0].equals(fingerprint()),"Project changed after refolding"));
        await("refolded video frame",this::frameReady);
        saveAndReopen(snapshot[0]);
        return "PASS: selected, scrubbed, split, undid, redid, trimmed, moved across tracks and saved/reopened a project. Editing mode toggled. Verified preview image and thumbnails. Selection and playhead survived 480→1200→480dp.\n";
    }
    private void choose(String title){
        await("dialog option "+title,()->{
            AlertDialog d=(AlertDialog)field(main,"choiceDialog");
            if(d==null||!d.isShowing()||d.getListView()==null)return false;
            var list=d.getListView();
            for(int i=0;i<list.getCount();i++)if(title.equals(list.getItemAtPosition(i)))
                return list.performItemClick(null,i,i);
            return false;
        });
    }
    private void saveAndReopen(String snapshot){
        var prefs=main.getSharedPreferences("projects-vedit",0);
        String name="Prism fold check "+SystemClock.uptimeMillis();
        try{
            tap("Save project");
            await("project title prompt",()->{
                for(View window:WindowInspector.getGlobalWindowViews()){
                    var input=(EditText)find(window,v->v instanceof EditText);
                    var apply=label(window,"Apply");
                    if(input!=null&&apply!=null&&apply.isClickable()){
                        input.setText(name);
                        return apply.performClick();
                    }
                }
                return false;
            });
            await("saved project",()->prefs.contains(name)&&main.hasWindowFocus());
            // Make a visible change to distinguish a real reload from a no-op.
            tap("Zoom out");await("changed zoom",()->!snapshot.equals(fingerprint()));
            tap("Project");tap("Open saved project");choose(name);choose("Open project");
            await("confirm project load",()->{
                for(View window:WindowInspector.getGlobalWindowViews()){
                    var button=label(window,"Continue");
                    if(button!=null&&button.isClickable())return button.performClick();
                }
                return false;
            });
            await("reopened project",()->layout(false)&&snapshot.equals(fingerprint())
                    &&!((Map<?,?>)field(main,"media")).isEmpty());
        }finally{prefs.edit().remove(name).apply();}
    }
    private void size(String dimensions)throws Exception{
        try(var in=new ParcelFileDescriptor.AutoCloseInputStream(inst.getUiAutomation().executeShellCommand("wm size "+dimensions))){
            String output=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            check(!output.contains("Error"),"Resize failed "+output);
        }
    }
    private boolean frameReady(){
        var studio=field(main,"studio");
        var monitor=(android.widget.ImageView)field(studio,"monitor");
        var still=field(studio,"still");
        if(monitor==null||still==null||!field(still,"scene").equals(field(monitor,"next")))return false;
        if(!(monitor.getDrawable() instanceof android.graphics.drawable.BitmapDrawable art))return false;
        // The test pattern contains saturated colors. Blank frames and error text must not pass.
        var b=art.getBitmap();
        int vivid=0;
        for(int i=1;i<10;i++)for(int j=1;j<10;j++){
            int pixel=b.getPixel(i*b.getWidth()/10,j*b.getHeight()/10);
            int r=(pixel>>16)&255,g=(pixel>>8)&255,blue=pixel&255;
            if(Math.max(r,Math.max(g,blue))-Math.min(r,Math.min(g,blue))>55)vivid++;
        }
        return vivid>20;
    }
    private boolean layout(boolean wide){
        if((Integer)field(main,"page")!=3||(Boolean)field(main,"twoPane")!=wide)return false;
        var timeline=canvas();
        var left=(View)field(main,"scroll");
        var right=(View)field(main,"sideScroll");
        if(timeline==null||left==null||timeline.getWidth()<100||!timeline.isShown()||!inside(timeline,left))return false;
        if(!wide)return right==null;
        Rect l=new Rect(),r=new Rect();
        return right!=null&&right.isShown()&&left.getGlobalVisibleRect(l)&&right.getGlobalVisibleRect(r)
                &&r.width()>200&&l.width()>200&&!Rect.intersects(l,r)&&label(right,"Output")!=null;
    }
    private static boolean inside(View v,View ancestor){
        while(v!=null){if(v==ancestor)return true;v=v.getParent() instanceof View parent?parent:null;}
        return false;
    }
    private Object project(){return field(field(main,"studio"),"project");}
    private List<?> lanes(){return (List<?>)field(project(),"lanes");}
    private List<?> clips(Object lane){return (List<?>)field(lane,"clips");}
    private double cursor(){return (Double)field(project(),"cursor");}
    private int count(){int n=0;for(Object lane:lanes())n+=clips(lane).size();return n;}
    private String fingerprint(){
        Object p=project();var result=new StringBuilder();
        for(String k:new String[]{"cursor","selectedLane","selectedClip","zoom"})result.append(field(p,k)).append('/');
        for(Object lane:lanes()){
            result.append(field(lane,"name")).append('/');
            for(Object clip:clips(lane))for(String k:new String[]{"source","start","in","out","speed"})
                result.append(field(clip,k)).append('/');
        }
        return result.toString();
    }
    private View root(){return main.getWindow().getDecorView();}
    private View canvas(){return find(root(),v->"TrackCanvas".equals(v.getClass().getSimpleName()));}
    private static Object field(Object obj,String name){
        try{var f=obj.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(obj);}
        catch(Exception ex){throw new AssertionError("Missing "+name,ex);}
    }
    private static View find(View v,Predicate<View> check){
        if(v==null||v.getVisibility()!=View.VISIBLE)return null;
        if(check.test(v))return v;
        if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++){
            var match=find(g.getChildAt(i),check);if(match!=null)return match;
        }
        return null;
    }
    private static View label(View root,String title){
        return find(root,v->title.equals(v.getContentDescription())||
                (v instanceof TextView text&&title.contentEquals(text.getText())));
    }
    private void tap(String title){
        await(title,()->{
            View b=label(root(),title);
            while(b!=null&&!b.isClickable())b=b.getParent() instanceof View parent?parent:null;
            return b!=null&&b.isEnabled()&&b.performClick();
        });
    }
    private void gesture(double time,boolean ruler,int dx,int dy){
        View v=canvas();int row=0;
        for(Object i:(List<?>)field(v,"order")){
            if(!clips(lanes().get((Integer)i)).isEmpty())break;
            row++;
        }
        float x=(Float)field(v,"axis")+(float)((time-(Double)field(v,"offset"))*(Double)field(project(),"zoom")*(Float)field(v,"density"));
        float y=(Integer)field(v,"ruler")*(ruler?.5f:1)+(ruler?0:(row+.5f)*(Integer)field(v,"row"));
        check(x>=0&&x<v.getWidth()&&y>=0&&y<v.getHeight(),"Gesture outside timeline "+x+" "+y);
        long now=SystemClock.uptimeMillis();
        for(int action:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}){
            MotionEvent e=MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,x+(action==MotionEvent.ACTION_DOWN?0:dx),y+(action==MotionEvent.ACTION_DOWN?0:dy),0);
            try{check(v.dispatchTouchEvent(e),"Timeline ignored gesture");}finally{e.recycle();}
        }
    }
    private void await(String what,BooleanSupplier ready){
        long end=SystemClock.elapsedRealtime()+18000;boolean[] ok={false};
        while(SystemClock.elapsedRealtime()<end){
            ui(()->ok[0]=ready.getAsBoolean());
            if(ok[0])return;
            SystemClock.sleep(120);
        }
        throw new AssertionError("Missing "+what);
    }
    private void ui(Runnable action){
        var failure=new AtomicReference<Throwable>();
        inst.runOnMainSync(()->{try{action.run();}catch(Throwable t){failure.set(t);}});
        if(failure.get()!=null)throw new AssertionError("Fold test failed",failure.get());
        inst.waitForIdleSync();
    }
    private static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
}
