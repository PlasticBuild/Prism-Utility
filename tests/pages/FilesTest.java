// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.*;
import android.content.Intent;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.*;
import org.json.JSONObject;

/** End-to-end checks on an ephemeral emulator with the fixtures from run.sh. */
@SuppressWarnings("deprecation")
public final class FilesTest extends Instrumentation {
    private static final String APP="com.plasticbuild.prism";
    private static Activity main;
    private static FilesTest inst;
    private String mode;

    public void onCreate(Bundle options){
        super.onCreate(options);
        mode=options.getString("mode","files");
        start();
    }
    public void onStart(){
        inst=this;
        Bundle outcome=new Bundle();
        int code=Activity.RESULT_CANCELED;
        StringBuilder report=new StringBuilder();
        try{
            if("av1".equals(mode))report.append(Av1Check.run(getTargetContext())).append("\n");
            else {
                main=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(APP,APP+".Main")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));
                waitForIdleSync();
                click("Files"); click("All Files");
                tapFile("Internal storage");tapFile("Download");
                switch(mode){
                    case "files","wide" -> {
                        tapFile("prism-sample.mp4");
                        options(List.of("Video Converter","Convert to AV1","Video to Audio","Join Video"),List.of("Split PDF","Cut Audio"));
                        pick("Convert to AV1");
                        expect("AV1 prefill",()->((List<?>)field(main,"sources")).size()==1
                                && "av1".equals(((Map<?,?>)field(main,"opts")).get("vcodec"))
                                && (Integer)field(main,"page")==3);
                        ui(main::onBackPressed);
                        tapFile("prism-sample.pdf");
                        options(List.of("Split PDF","Merge PDF"),List.of("Video Converter","Convert to AV1","Cut Audio"));
                        ui(()->dialog().dismiss());
                        click("Recent");
                        tapFile("prism-sample.mp4");
                        options(List.of("Video Converter","Convert to AV1"),List.of("Merge PDF"));
                        ui(()->dialog().dismiss());
                        click("All Files");
                        tapFile("prism-sample.wav");
                        options(List.of("Cut Audio","Join Audio","Audio Converter"),List.of("Video Converter","Video to Audio","Merge PDF"));
                        ui(()->dialog().dismiss());
                        ui(main::onBackPressed);
                        tapFile("Download");
                        report.append("Verified folder navigation, video/audio/PDF filtering, AV1 prefill, Recent and Back.\n");
                    }
                    case "pdf" -> {
                        report.append(PdfEntryCheck.run(this,main));
                        click("Exports");
                        String output="";
                        for(Object row:main.getSharedPreferences("prism_exports",0).getAll().values()){
                            String name=new JSONObject(row.toString()).getString("name");
                            if(name.endsWith(".pdf"))output=name;
                        }
                        if(output.isEmpty())throw new AssertionError("Missing PDF export");
                        tapFile(output);
                        options(List.of("Split PDF","Merge PDF"),List.of("Video Converter"));
                        ui(()->dialog().dismiss());
                        report.append("Verified Exports and PDF tools on a saved file.\n");
                    }
                    case "pine" -> report.append(PineEntryCheck.run(this,main));
                    default -> throw new AssertionError(mode);
                }
            }
            report.append("PASS: mode ").append(mode).append("\n");
            code=Activity.RESULT_OK;
        }catch(Throwable t){
            report.append("FAIL: ").append(mode).append(" ").append(Log.getStackTraceString(t));
        }finally{
            if(main!=null)runOnMainSync(main::finish);
            outcome.putString("stream","\n"+report);
            finish(code,outcome);
        }
    }
    private static Object field(Object o,String name){
        try{var f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}
        catch(Exception e){throw new AssertionError(e);}
    }
    private static void ui(Runnable task){
        var error=new AtomicReference<Throwable>();
        inst.runOnMainSync(()->{try{task.run();}catch(Throwable e){error.set(e);}});
        if(error.get()!=null)throw new AssertionError("UI failed",error.get());
        inst.waitForIdleSync();
    }
    private static void expect(String title,BooleanSupplier ready){
        long end=SystemClock.elapsedRealtime()+16000;
        boolean[] done={false};
        while(SystemClock.elapsedRealtime()<end){
            ui(()->done[0]=ready.getAsBoolean());
            if(done[0])return;
            SystemClock.sleep(150);
        }
        throw new AssertionError("Missing "+title);
    }
    private static View find(View v,Predicate<View> test){
        if(v==null||v.getVisibility()!=View.VISIBLE)return null;
        if(test.test(v))return v;
        if(v instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View child=find(group.getChildAt(i),test);
            if(child!=null)return child;
        }
        return null;
    }
    private static View root(){return main.getWindow().getDecorView();}
    private static void click(String text){
        expect(text,()->{
            var v=find(root(),x->text.equals(x.getContentDescription())&&x.isClickable());
            return v!=null&&v.performClick();
        });
    }
    static void tapFile(String name){
        expect(name,()->{
            var g=(GridView)find(root(),v->v instanceof GridView);
            if(g==null)return false;
            for(int i=0;i<g.getCount();i++)if(name.equals(field(g.getItemAtPosition(i),"name")))
                return g.performItemClick(null,i,i);
            return false;
        });
    }
    private static AlertDialog dialog(){return (AlertDialog)field(main,"fileDialog");}
    private static ListView choices(){
        var d=dialog();
        return d==null||!d.isShowing()?null:(ListView)find(d.getWindow().getDecorView(),v->v instanceof ListView);
    }
    private static void options(List<String> includes,List<String> excludes){
        expect("tool chooser",()->choices()!=null);
        ui(()->{
            ListView l=choices();
            Set<String> available=new HashSet<>();
            for(int i=0;i<l.getCount();i++)available.add(l.getItemAtPosition(i).toString());
            if(!available.containsAll(includes)||!Collections.disjoint(available,excludes))
                throw new AssertionError("Wrong tool choices "+available);
        });
    }
    static Activity pick(String title){
        String target=title.equals("Convert to AV1")?null:title.endsWith(" PDF")?"PdfActivity":"PineActivity";
        ActivityMonitor monitor=target==null?null:inst.addMonitor(APP+"."+target,null,false);
        try{
            expect("choices for "+title,()->choices()!=null);
            ui(()->{
                var input=(EditText)find(dialog().getWindow().getDecorView(),v->v instanceof EditText);
                if(input!=null)input.setText(title);
            });
            expect(title,()->{
                var l=choices();
                if(l==null)return false;
                for(int i=0;i<l.getCount();i++)if(title.equals(l.getItemAtPosition(i)))return l.performItemClick(null,i,i);
                return false;
            });
            return monitor==null?main:inst.waitForMonitorWithTimeout(monitor,15000);
        }finally{if(monitor!=null)inst.removeMonitor(monitor);}
    }
}
