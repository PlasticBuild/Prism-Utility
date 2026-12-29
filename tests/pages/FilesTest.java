// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.*;
import android.content.Intent;
import android.content.IntentFilter;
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
                if(!mode.startsWith("home-")&&!mode.equals("archivetypes")){
                    click("Files");click("All Files");
                }
                if(mode.startsWith("home-")){
                    report.append(HomeEditCheck.run(this,main,mode.equals("home-reset")));
                }else if(mode.equals("archivetypes")){
                    Object verified=Class.forName(APP+".ArchiveCheck").getMethod("run",android.content.Context.class).invoke(null,main);
                    if(!(verified instanceof String passed)||!passed.startsWith("PASS"))throw new AssertionError("Archive format checks: "+verified);
                    report.append(passed).append("\n");
                }else if(mode.startsWith("spacing")){
                    spacing(report);
                }else if("help".equals(mode)){
                    helpChecks(report);
                }else if("appearance".equals(mode)){
                    appearance(report);
                }else {
                tapFile("Internal storage");tapFile("Download");
                switch(mode){
                    case "files","wide" -> {
                        tapFile("prism-sample.mp4");
                        options(List.of("Video Converter","Convert to AV1","Video to Audio","Join Video","Compress files"),List.of("Split PDF","Cut Audio","Extract files"));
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
                    case "pdf","pdf-theme" -> {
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
                    case "archives","archives-wide" -> report.append(ArchiveEditorCheck.run(this,main,mode.equals("archives-wide")));
                    case "mix" -> report.append(MixCheck.run(this,main));
                    case "fold" -> report.append(FoldCheck.run(this,main));
                    case "editors" -> {mediaEditor(true,report);mediaEditor(false,report);}
                    case "photos" -> report.append(PhotoCheck.run(this,main));
                    case "pine" -> report.append(PineEntryCheck.run(this,main));
                    default -> throw new AssertionError(mode);
                }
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

    private static View shortcut(String name){
        View tile=find(root(),v->v instanceof TextView t&&!(v instanceof EditText)&&name.contentEquals(t.getText()));
        while(tile!=null&&!tile.isLongClickable())tile=tile.getParent() instanceof View parent?parent:null;
        return tile;
    }
    private static void preview(String name,String description){
        expect("long press "+name,()->{
            var tile=shortcut(name);
            return tile!=null&&tile.performLongClick();
        });
        expect("tool description for "+name,()->{
            AlertDialog d=(AlertDialog)field(main,"helpDialog");
            return d!=null&&d.isShowing()&&find(d.getWindow().getDecorView(),v->v instanceof TextView t&&t.getText().toString().startsWith(description))!=null
                &&find(d.getWindow().getDecorView(),v->v.getClass().getSimpleName().equals("Glyph"))!=null;
        });
    }
    private static void helpButton(String label){
        expect(label,()->{
            AlertDialog d=(AlertDialog)field(main,"helpDialog");
            if(d==null||!d.isShowing())return false;
            View button=find(d.getWindow().getDecorView(),v->v instanceof TextView t&&label.contentEquals(t.getText()));
            return button!=null&&button.performClick();
        });
    }
    private static void pinAndRemove(String name,String id){
        helpButton("Pin to Home");
        click("Home");
        expect("pinned "+name+" shortcut on Home",()->{
            View tile=shortcut(name);
            return tile!=null&&"Pinned to Home".equals(tile.getStateDescription())&&tile.performLongClick();
        });
        helpButton("Unpin from Home");
        expect("pin removed",()->find(root(),v->v instanceof TextView t&&"Long-press any tool to pin it here.".contentEquals(t.getText()))!=null);
        if(main.getSharedPreferences("prism_tools",0).getLong("pin."+id,0)!=0)throw new AssertionError("Pin was not removed "+name);
    }
    private static void launchShortcut(String label){
        ActivityMonitor monitor=inst.addMonitor(APP+".PineActivity",null,false);
        try{
            expect("open "+label,()->{
                View tile=shortcut(label);
                return tile!=null&&tile.performClick();
            });
            Activity tool=inst.waitForMonitorWithTimeout(monitor,10000);
            if(tool==null)throw new AssertionError("Editor not launched for "+label);
            try{
                expect("editor for "+label,()->find(tool.getWindow().getDecorView(),
                        v->v instanceof TextView t&&label.contentEquals(t.getText()))!=null);
            }finally{ui(tool::finish);}
            expect("back to main after "+label,main::hasWindowFocus);
        }finally{inst.removeMonitor(monitor);}
    }
    private static void helpChecks(StringBuilder report){
        preview("Compress files","Pack files");helpButton("Close");
        preview("Extract files","Look inside");pinAndRemove("Extract files","archive-extract");
        click("Files");
        preview("Join binary files","Combine binary files");
        pinAndRemove("Join binary files","FILE_JOIN");
        for(String[] entry:new String[][]{{"Video Tools","Video Converter","Change the video format"},{"PDF Editing","PDF Editor","Annotate"},{"Photo Tools","Rotate","Rotate an image"}}){
            click(entry[0]);
            expect("tool "+entry[1],()->{
                var search=(EditText)find(root(),v->v instanceof EditText&&"Search all tools".contentEquals(((EditText)v).getHint()));
                if(search==null)return false;
                if(!entry[1].contentEquals(search.getText()))search.setText(entry[1]);
                return true;
            });
            preview(entry[1],entry[2]);
            if(entry[1].equals("Rotate"))pinAndRemove("Rotate","ROTATE");
            else helpButton("Close");
        }
        report.append("PASS: long press previews contain operation-specific descriptions and illustrations.\n");
        report.append("PASS: pin to Home from Files and search, then unpin from Home.\n");
        click("Files");launchShortcut("Join binary files");
        click("Home");ranked("Recently used","Join binary files");
        click("Files");launchShortcut("Join binary files");
        click("Home");ranked("Frequently used","Join binary files");
        report.append("PASS: repeated Files visits move the shortcut from Recently used to Frequently used.\n");
        click("Utilities");rowClick("Text");
        preview("Uppercase","Convert letters to uppercase");helpButton("Close");
        launchShortcut("Uppercase");
        click("Photo Tools");rowClick("Image editing");
        launchShortcut("Rotate");
        report.append("PASS: Files, Utilities and Photo Tools opened the selected utility directly.\n");
    }
    private static void ranked(String group,String title){
        expect(title+" under "+group,()->{
            var list=(ListView)find(root(),v->v instanceof ListView);
            if(list==null)return false;
            var adapter=list.getAdapter();
            boolean active=false;
            int found=0;
            for(int i=0;i<adapter.getCount();i++){
                View row=adapter.getView(i,null,list);
                if(row instanceof TextView h&&h.isAccessibilityHeading())active=group.contentEquals(h.getText());
                if(find(row,v->v instanceof TextView t&&title.contentEquals(t.getText()))!=null){
                    if(!active)throw new AssertionError(title+" in wrong Home group");
                    found++;
                }
            }
            return found==1;
        });
    }
    private static int top(View v){int[] xy=new int[2];v.getLocationOnScreen(xy);return xy[1];}
    private static int left(View v){int[] xy=new int[2];v.getLocationOnScreen(xy);return xy[0];}
    private static int dp(int n){return Math.round(main.getResources().getDisplayMetrics().density*n);}
    private static void geometry(){
        expect("laid out Files controls",()->{
            var b=field(main,"browser");
            var search=(View)field(b,"search");
            var toggle=(View)field(b,"layout");
            var tools=(View)field(b,"tools");
            var grid=(GridView)field(b,"list");
            var blank=(View)field(b,"blank");
            if(grid.getHeight()<1||search.getWidth()<1||toggle.getWidth()<1)return false;
            int headerEnd=tools.isShown()?top(tools)+tools.getHeight():top(search)+search.getHeight();
            if(top(grid)-headerEnd<dp(12))throw new AssertionError("File rows overlap search/filter controls");
            if(left(toggle)-(left(search)+search.getWidth())<dp(8))throw new AssertionError("Layout toggle touches search field");
            if(grid.getCount()>0){
                if(grid.getChildCount()==0)return false;
                if(top(grid.getChildAt(0))<headerEnd+dp(12))throw new AssertionError("First card overlaps header");
            }else if(blank.isShown()&&top(blank)<headerEnd+dp(12))throw new AssertionError("Empty state overlaps header");
            return true;
        });
    }
    private static void fileTools(boolean present){
        expect("inline file tools visibility "+present,()->{
            View name=find(root(),v->v instanceof TextView t&&t.isAccessibilityHeading()&&"File tools".contentEquals(t.getText()));
            for(String label:List.of("Compress files","Extract files","Join binary files"))
                if((shortcut(label)!=null)!=present)return false;
            if(!present)return name==null;
            if(name==null||name.getHeight()==0)return false;
            var grid=(GridView)field(field(main,"browser"),"list");
            if(!grid.isShown())return true;
            if(grid.getChildCount()==0)return false;
            for(int i=0;i<grid.getChildCount();i++){
                var card=grid.getChildAt(i);
                if(top(card)+card.getHeight()>top(name))throw new AssertionError("File tools overlap storage cards");
            }
            return true;
        });
    }
    private static View fileFilter(String label){
        return find(root(),v->v instanceof TextView t&&t.isClickable()&&label.contentEquals(t.getText()));
    }
    private static void rootFilter(String label,boolean apply){
        if(apply)expect("choose "+label,()->{
            View v=fileFilter(label);
            return v!=null&&v.performClick();
        });
        expect("selected "+label,()->{
            View v=fileFilter(label);
            View grid=(View)field(field(main,"browser"),"list");
            return v!=null&&v.isSelected()&&grid.isShown()!=label.equals("File tools");
        });
        fileTools(!label.equals("Storage"));
    }
    private static void spacing(StringBuilder r){
        for(String tab:new String[]{"All Files","Recent","Exports"}){
            click(tab);geometry();
            if((Boolean)field(field(main,"browser"),"grid"))click("Switch to list");
            click("Switch to grid");geometry();fileTools(tab.equals("All Files"));
            click("Switch to list");geometry();fileTools(tab.equals("All Files"));
        }
        click("All Files");rootFilter("All",false);
        rootFilter("Storage",true);geometry();
        rootFilter("File tools",true);
        LayoutShot.save(inst,main,"file-tools-"+inst.mode);
        ui(()->((EditText)field(field(main,"browser"),"search")).setText("Internal"));
        fileTools(false);
        expect("file search shows storage",()->fileFilter("File tools")==null&&
                find(root(),v->v instanceof TextView t&&"Internal storage".contentEquals(t.getText()))!=null);
        ui(main::onBackPressed);rootFilter("File tools",false);
        ui(main::onBackPressed);rootFilter("All",false);
        r.append("PASS: Storage and File tools filtering, file search and Back restore the correct selections.\n");
        if(!inst.mode.equals("spacing-no-access")){
            tapFile("Internal storage");geometry();fileTools(false);tapFile("Download");geometry();
            click("Switch to grid");geometry();click("Switch to list");geometry();
        }
        r.append("PASS: minimum 12dp vertical and 8dp horizontal spacing, three sections, list and grid.\n");
    }
    private static void rowClick(String name){
        expect(name,()->{
            View v=find(root(),x->x instanceof TextView t&&name.contentEquals(t.getText()));
            if(v==null)return false;
            while(v!=null&&!v.isClickable())v=v.getParent() instanceof View parent?parent:null;
            return v!=null&&v.performClick();
        });
    }
    private static void selectDialog(String label){
        expect("dialog choice "+label,()->{
            AlertDialog d=(AlertDialog)field(main,"choiceDialog");
            if(d==null||!d.isShowing())return false;
            ListView l=d.getListView();if(l==null)return false;
            for(int i=0;i<l.getCount();i++)if(label.equals(l.getItemAtPosition(i)))return l.performItemClick(null,i,i);
            return false;
        });
    }
    private static void appearance(StringBuilder r){
        click("Settings");
        rowClick("Theme");selectDialog("AMOLED");
        expect("true black",()->(Integer)field(main,"bg")==0xff000000);
        rowClick("Accent color");selectDialog("Teal");
        expect("Teal accent",()->main.getSharedPreferences("settings",0).getString("accent","").equals("Teal")
                && (Integer)field(main,"accent")!=0xffc2b5ff);
        int selected=(Integer)field(main,"accent");
        IntentFilter filter=new IntentFilter(Intent.ACTION_VIEW);
        filter.addDataScheme("https");filter.addDataAuthority("ko-fi.com",null);
        ActivityMonitor monitor=inst.addMonitor(filter,null,true);
        try {
            rowClick("Donate");
            if(monitor.getHits()!=1)throw new AssertionError("Donation browser intent did not match Ko-fi");
        }finally{inst.removeMonitor(monitor);}
        ui(main::onBackPressed);
        expect("accent retained in Files",()->(Integer)field(main,"accent")==selected&&(Integer)field(main,"bg")==0xff000000);
        geometry();
        r.append("PASS: AMOLED black, Teal accent, settings persisted and Ko-fi browser intent.\n");
    }
    static Object field(Object o,String name){
        try{var f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}
        catch(Exception e){throw new AssertionError(e);}
    }
    static void ui(Runnable task){
        var error=new AtomicReference<Throwable>();
        inst.runOnMainSync(()->{try{task.run();}catch(Throwable e){error.set(e);}});
        if(error.get()!=null)throw new AssertionError("UI failed",error.get());
        inst.waitForIdleSync();
    }
    static void expect(String title,BooleanSupplier ready){
        long end=SystemClock.elapsedRealtime()+16000;
        boolean[] done={false};
        while(SystemClock.elapsedRealtime()<end){
            ui(()->done[0]=ready.getAsBoolean());
            if(done[0])return;
            SystemClock.sleep(150);
        }
        throw new AssertionError("Missing "+title);
    }
    static View find(View v,Predicate<View> test){
        if(v==null||v.getVisibility()!=View.VISIBLE)return null;
        if(test.test(v))return v;
        if(v instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View child=find(group.getChildAt(i),test);
            if(child!=null)return child;
        }
        return null;
    }
    private static View root(){return main.getWindow().getDecorView();}
    static void click(String text){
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
    // Exercise actual Android foreground exports, including our bundled filters and codecs.
    @SuppressWarnings("unchecked")
    private static void mediaEditor(boolean video,StringBuilder report)throws Exception{
        String title=video?"Video Editor":"Audio Editor";
        tapFile(video?"prism-sample.mp4":"prism-sample.wav");
        pick(title);
        expect(title+" timeline",()->(Integer)field(main,"page")==3
            &&!((Map<?,?>)field(main,"media")).isEmpty()
            &&find(root(),v->v instanceof TextView t&&"Trim timeline".contentEquals(t.getText()))!=null);
        var history=main.getSharedPreferences("prism_exports",0);
        var before=new HashSet<>(history.getAll().keySet());
        var service=Class.forName(APP+".ExportService");
        var error=service.getDeclaredField("error");error.setAccessible(true);
        var busy=service.getDeclaredField("running");busy.setAccessible(true);
        ui(()->{
            Map<String,String> opts=(Map<String,String>)field(main,"opts");
            opts.put("ranges","0-0.4,0.6-1");opts.put("volume","85");
            opts.put("aFadeIn","0.15");opts.put("aFadeOut","0.2");
            if(video){
                opts.put("look","mono");opts.put("brightness","0.03");opts.put("speed","1.25");
                opts.put("vFadeIn","0.1");opts.put("vFadeOut","0.15");
                opts.put("caption","Prism");opts.put("captionStart","0.1");opts.put("captionEnd","0.5");
            }else{
                opts.put("bass","3");opts.put("mids","-2");opts.put("treble","1");
                opts.put("normalize","true");opts.put("limiter","true");
            }
            View b=find(root(),v->v instanceof TextView t&&"Export".contentEquals(t.getText())&&v.isClickable());
            if(b==null||!b.performClick())throw new AssertionError("Missing Export");
        });
        expect("active export",()->(Integer)field(main,"page")==4);
        long end=SystemClock.elapsedRealtime()+60000;
        while(busy.getBoolean(null)&&SystemClock.elapsedRealtime()<end)SystemClock.sleep(100);
        if(busy.getBoolean(null)||!"".equals(error.get(null)))throw new AssertionError(title+" export failed "+error.get(null));
        var after=new HashSet<>(history.getAll().keySet());after.removeAll(before);
        if(after.size()!=1)throw new AssertionError(title+" did not create one file");
        var file=new JSONObject(history.getString(after.iterator().next(),""));
        var output=android.net.Uri.parse(file.getString("uri"));
        try(var md=new android.media.MediaMetadataRetriever()){
            md.setDataSource(main,output);
            long duration=Long.parseLong(md.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION));
            if(duration<350||duration>=1000)throw new AssertionError("Unexpected edit length "+duration);
            if(!"yes".equals(md.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)))
                throw new AssertionError("No audio");
            if(video){
                var frame=md.getFrameAtTime(260000,android.media.MediaMetadataRetriever.OPTION_CLOSEST);
                if(frame==null)throw new AssertionError("No video");
                int max=0;
                for(int x=2;x<frame.getWidth();x+=10){
                    int pixel=frame.getPixel(x,frame.getHeight()/3);
                    max=Math.max(max,Math.abs(android.graphics.Color.red(pixel)-android.graphics.Color.blue(pixel)));
                }
                frame.recycle();if(max>15)throw new AssertionError("Monochrome look missing "+max);
            }
            report.append("PASS: ").append(title).append(" saved and reopened ").append(duration).append(" ms with audio.\n");
        }
        ui(main::onBackPressed);expect("back to editor",()->(Integer)field(main,"page")==3);
        ui(main::onBackPressed);expect("back to Files",()->(Integer)field(main,"page")==1);
    }
    static Activity pick(String title){
        String target=title.matches("Convert to AV1|Video Editor|Audio Editor")?null:
                title.matches("Compress files|Extract files")?"ArchiveActivity":title.contains("Photo")?"PhotoActivity":title.endsWith(" PDF")||title.equals("PDF Editor")?"PdfActivity":"PineActivity";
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
