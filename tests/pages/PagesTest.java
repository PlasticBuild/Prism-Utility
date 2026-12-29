// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.widget.FrameLayout;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** Run after installing both APKs with am instrument -w com.plasticbuild.prism.pages/.PagesTest */
@SuppressWarnings("deprecation")
public final class PagesTest extends Instrumentation {
    static final String TARGET="com.plasticbuild.prism";
    static final String[] PAGES={"Home","Video Tools","Audio Tools","Photo Tools","PDF Editing","Utilities","Files"};
    private Activity a;
    private final StringBuilder report=new StringBuilder();
    private int savedPosition;
    private final HashMap<String,Integer> palette=new HashMap<>();
    private final HashSet<String> merged=new HashSet<>();
    private static final List<String> archiveLabels=List.of("Compress files","Extract files");
    private static final List<String> fileLabels=List.of("Split by part count","Split by byte size","Join binary files",
            "File to Base64","Base64 file to bytes","Random binary file");

    public void onCreate(Bundle options){super.onCreate(options);start();}
    public void onStart(){
        Bundle outcome=new Bundle();
        int code=Activity.RESULT_CANCELED;
        try {
            a=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(TARGET,TARGET+".Main")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));
            waitForIdleSync();
            home();
            tab(1);verifyPage(1,8,"Video Converter");
            categories(new Group("Edit",4,"Video Editor","Video Cutter","Join Video","Intro Maker"),
                    new Group("Convert",2,"Video Converter","Compress Video"),
                    new Group("Speed & motion",2,"Slow Motion","Reverse Video"));
            tab(2);verifyPage(2,5,"Audio Converter");
            categories(new Group("Edit",3,"Audio Editor","Cut Audio","Join Audio"),
                    new Group("Convert",2,"Audio Converter","Video to Audio"));
            tab(3);photos();
            categories(new Group("Essentials",4,"Photo Editor","Photo Converter","Combine Photos","Compress Photo"),
                    new Group("Image editing",11,"Merge images","Rotate"),
                    new Group("Image effects",34,"Invert"),new Group("Image analysis",4,"Extract palette"),
                    new Group("Generators",4,"QR code"),new Group("Colors",6,"Color contrast"));
            tab(4);verifyPage(4,126,"PDF Editor");
            categories(new Group("Edit & organize",30,"Merge PDF"),new Group("Annotate & sign",16,"Sign PDF"),
                    new Group("Compress & repair",10,"Compress PDF"),new Group("Convert to PDF",33,"BMP to PDF"),
                    new Group("Convert from PDF",15,"PDF to BMP"),new Group("Color & appearance",5,"Adjust Colors"),
                    new Group("Security & information",17,"Protect PDF"));
            ui(()->list().setSelectionFromTop(7,0));
            ui(()->{
                savedPosition=list().getFirstVisiblePosition();
                check(savedPosition>0,"Failed to move in PDF list");
            });
            tab(5);utilities();
            categories(new Group("Text",9,"Uppercase"),new Group("Lists",16,"Sort lines"),
                    new Group("Code & data",8,"Text to Base64"),new Group("Numbers & dates",7,"Base converter"),
                    new Group("Random",7,"Random password"));
            tab(6);files();
            check(merged.size()==112,"Missing or overlapping merged tools "+merged.size());
            check(palette.size()==257,"Missing shortcut color coverage "+palette.size());
            check(new HashSet<>(palette.values()).size()==palette.size(),"Two unique tools share a color");
            report.append("Verified 257 distinct tool colors and readable white glyph contrast.\n");
            click("Settings");
            ui(()->heading("Settings"));
            back();files();
            back();ui(()->selected(5));
            tab(4);
            ui(()->{
                selected(4);
                check(list().getFirstVisiblePosition()==savedPosition,"Lost PDF position after tab change");
                report.append("PDF position restored after Utilities / Files / Settings and Back\n");
            });
            tab(2);
            ui(()->search().setText("merge pdf"));
            ui(()->{
                heading("Search results");
                check(tiles().contains("Merge PDF"),"No Merge PDF result from Audio");
                report.append("Global search found Merge PDF from Audio\n");
            });
            back();verifyPage(2,5,"Audio Converter");
            mergedSearch();
            ui(()->check(search().length()==0,"Back left query in search"));
            back();home();
            var prefs=a.getSharedPreferences("settings",0);
            String previous=prefs.getString("accent",null);
            try{
                prefs.edit().putString("accent","Teal").apply();
                tab(4);verifyPage(4,126,"PDF Editor");
                tab(3);photos();
                tab(0);home();
                mergedSearch();
                tab(5);utilities();
                tab(6);files();
            } finally {
                prefs.edit().putString("accent",previous).apply();
            }
            tab(0);home();
            report.append("Shortcut colors match across Photos, Utilities, Files, Home, search, Lavender and Teal.\n");
            report.append("PASS: all seven destinations, Settings, scrolling, search and Back\n");
            code=Activity.RESULT_OK;
        } catch(Throwable problem){
            report.append("FAIL: ").append(Log.getStackTraceString(problem));
        } finally {
            if(a!=null)runOnMainSync(a::finish);
            outcome.putString("stream","\n"+report);
            finish(code,outcome);
        }
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private void ui(Runnable step){
        AtomicReference<Throwable> error=new AtomicReference<>();
        runOnMainSync(()->{try {step.run();} catch(Throwable failure){error.set(failure);}});
        waitForIdleSync();
        if(error.get()!=null)throw new AssertionError("UI step failed",error.get());
    }
    private View find(View v,Predicate<View> matcher){
        if(matcher.test(v))return v;
        if(v instanceof ViewGroup group)for(int i=0;i<group.getChildCount();i++){
            View found=find(group.getChildAt(i),matcher);
            if(found!=null)return found;
        }
        return null;
    }
    private View require(String item,Predicate<View> matcher){
        View found=find(a.getWindow().getDecorView(),matcher);
        check(found!=null && found.isShown(),"Missing "+item);
        return found;
    }
    private View desc(String title){return require(title,v->title.equals(v.getContentDescription())&&v.isClickable());}
    private void heading(String title){require(title,v->v instanceof TextView t&&v.isAccessibilityHeading()&&title.contentEquals(t.getText()));}
    private void selected(int page){
        heading(PAGES[page]);
        check(find(a.getWindow().getDecorView(),v->"Pine Tools".equals(v.getContentDescription()))==null,"Legacy destination remains");
        for(int i=0;i<PAGES.length;i++)check(desc(PAGES[i]).isSelected()==(i==page),"Selection mismatch "+PAGES[i]);
    }
    private ListView list(){return (ListView)require("tool list",v->v instanceof ListView);}
    private EditText search(){return (EditText)require("tool search",v->v instanceof EditText t&&"Search all tools".equals(t.getHint()));}
    private void click(String item){ui(()->check(desc(item).performClick(),"Failed to select "+item));}
    private void tab(int id){click(PAGES[id]);}
    private void back(){ui(a::onBackPressed);}
    private void home(){
        ui(()->{
            selected(0);search();
            var labels=tiles();
            var essentials=List.of("Video Editor","Photo Editor","Audio Editor","PDF Editor","Video Converter","Photo Converter");
            check(labels.size()==essentials.size()&&labels.containsAll(essentials),"Unexpected Home defaults "+labels);
            check(find(a.getWindow().getDecorView(),v->"Tool categories".equals(v.getContentDescription()))==null,
                    "Home should have no category strip");
            var adapter=list().getAdapter();
            ArrayList<String> sections=new ArrayList<>();
            for(int i=0;i<adapter.getCount();i++){
                if(adapter.isEnabled(i))continue;
                var row=(TextView)adapter.getView(i,null,list());
                if(row.isAccessibilityHeading())sections.add(row.getText().toString());
            }
            var expected=List.of("Pinned tools","Frequently used","Recently used","Essentials");
            check(sections.size()==expected.size()&&sections.containsAll(expected),"Unexpected Home groups "+sections);
        });
    }
    private void utilities(){
        verifyPage(5,47,"Uppercase");
        ui(()->merged.addAll(tiles()));
    }
    private void photos(){
        verifyPage(3,63,"Photo Converter");
        ui(()->{
            var labels=tiles();
            var primary=List.of("Photo Editor","Photo Converter","Combine Photos","Compress Photo");
            check(labels.containsAll(primary),"Missing photo editor shortcuts");
            labels.removeAll(primary);
            check(labels.containsAll(List.of("Rotate","Merge images","QR code","Color contrast","Extract palette")),"Misplaced image tools "+labels);
            merged.addAll(labels);
        });
    }
    private record Group(String name,int count,String... examples){}
    private View chip(String name){
        return require(name,v->v instanceof TextView t&&t.isClickable()&&name.contentEquals(t.getText()));
    }
    private void categories(Group... groups){
        var all=new HashSet<String>();
        var categorized=new HashSet<String>();
        ui(()->{
            check(chip("All").isSelected(),"Missing default All selection");
            all.addAll(tiles());
        });
        for(var group:groups){
            ui(()->check(chip(group.name).performClick(),"Cannot filter "+group.name));
            ui(()->{
                check(chip(group.name).isSelected()&&!chip("All").isSelected(),"Filter selection "+group.name);
                var subset=tiles();
                check(subset.size()==group.count&&subset.containsAll(List.of(group.examples)),
                        "Unexpected "+group.name+" tools "+subset);
                for(String label:subset)check(categorized.add(label),"Multiple categories for "+label);
            });
            if(group.name.equals("Text")||group.name.equals("Colors"))
                LayoutShot.save(this,a,group.name.toLowerCase(java.util.Locale.ROOT));
            back();
            ui(()->check(chip("All").isSelected(),"Back should reset "+group.name));
        }
        ui(()->check(all.equals(categorized)&&all.equals(new HashSet<>(tiles())),"Filters do not cover all shortcuts"));
        report.append("Filtered ").append(groups.length).append(" groups covering ").append(all.size()).append(" shortcuts and returned to All.\n");
    }
    private void mergedSearch(){
        ui(()->search().setText("pine"));
        ui(()->{
            heading("Search results");
            var matches=tiles();
            check(matches.size()==112&&merged.equals(new HashSet<>(matches)),"Merged search lost or duplicated tools "+matches);
            report.append("Found each of the 112 merged tools exactly once in search.\n");
        });
        ui(()->search().setText("archive"));
        ui(()->check(tiles().containsAll(archiveLabels),"Missing archive shortcuts in search"));
        back();
    }
    private void files(){
        long end=SystemClock.uptimeMillis()+8000;
        boolean[] shown={false};
        do{
            ui(()->{
                var section=find(a.getWindow().getDecorView(),v->v instanceof TextView t&&t.isAccessibilityHeading()&&"File tools".contentEquals(t.getText()));
                shown[0]=section!=null&&section.isShown()&&section.getWidth()>0&&section.isLaidOut();
            });
            if(!shown[0])SystemClock.sleep(120);
        }while(!shown[0]&&SystemClock.uptimeMillis()<end);
        ui(()->{
            selected(6);require("file search",v->v instanceof EditText t&&"Search files".equals(t.getHint()));
            check(find(a.getWindow().getDecorView(),v->v instanceof ListView)==null,"Tool list leaked onto Files");
            check(shown[0],"Missing File tools section");
            var allFiles=new ArrayList<>(fileLabels);
            allFiles.addAll(archiveLabels);
            for(String name:allFiles){
                View tile=require(name,v->v instanceof TextView t&&name.contentEquals(t.getText()));
                while(tile!=null&&!tile.isLongClickable())tile=tile.getParent() instanceof View p?p:null;
                check(tile!=null&&tile.isClickable()&&tile.getWidth()>0,"Missing binary shortcut "+name);
                check(name.equals(readTile(tile)),"Incorrect label for "+name);
                if(fileLabels.contains(name))merged.add(name);
            }
            report.append("Files: eight inline tools and file search available\n");
        });
    }
    private ArrayList<String> tiles(){
        ListView list=list();ListAdapter adapter=list.getAdapter();
        ArrayList<String> labels=new ArrayList<>();
        for(int pos=0;pos<adapter.getCount();pos++){
            if(!adapter.isEnabled(pos))continue;
            readRow((ViewGroup)adapter.getView(pos,null,list),labels);
        }
        check(labels.size()==new HashSet<>(labels).size(),"Duplicate shortcuts "+labels);
        return labels;
    }
    private void readRow(ViewGroup row,List<String> labels){
        for(int j=0;j<row.getChildCount();j++){
            View tile=row.getChildAt(j);
            if(tile.isClickable())labels.add(readTile(tile));
        }
    }
    private String readTile(View tile){
        TextView title=(TextView)find(tile,v->v instanceof TextView);
        check(title!=null&&title.length()>0,"Unlabeled shortcut");
        String name=title.getText().toString();
        View icon=find(tile,v->v instanceof FrameLayout&&v.getBackground() instanceof GradientDrawable);
        check(icon!=null,"Missing icon "+name);
        int color=((GradientDrawable)icon.getBackground()).getColor().getDefaultColor();
        check(Color.alpha(color)==255&&1.05/(Color.luminance(color)+.05)>=3.5,"Weak icon contrast "+name);
        Integer previous=palette.putIfAbsent(name,color);
        check(previous==null||previous==color,"Icon color changed for "+name);
        return name;
    }
    private void verifyPage(int page,int count,String example){
        ui(()->{
            selected(page);search();
            ArrayList<String> labels=tiles();
            check(labels.size()==count,PAGES[page]+" expected "+count+" but got "+labels.size());
            check(labels.contains(example),"Missing "+example);
            report.append(PAGES[page]).append(": ").append(count).append(" clickable tiles, including ").append(example).append("\n");
        });
    }
}
