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
    static final String[] PAGES={"Home","Video Tools","Audio Tools","Photo Tools","PDF Editing","Files"};
    private Activity a;
    private final StringBuilder report=new StringBuilder();
    private int savedPosition;
    private final HashMap<String,Integer> palette=new HashMap<>();
    private final HashSet<String> merged=new HashSet<>();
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
            category("Text",9,"Uppercase");home();
            tab(1);verifyPage(1,8,"Video Converter");
            tab(2);verifyPage(2,5,"Audio Converter");
            tab(3);photos();
            category("Colors",6,"Color contrast");photos();
            tab(4);verifyPage(4,126,"PDF Editor");
            ui(()->list().setSelectionFromTop(7,0));
            ui(()->{
                savedPosition=list().getFirstVisiblePosition();
                check(savedPosition>0,"Failed to move in PDF list");
            });
            tab(5);files();
            check(merged.size()==112,"Missing or overlapping merged tools "+merged.size());
            check(palette.size()==255,"Missing shortcut color coverage "+palette.size());
            check(new HashSet<>(palette.values()).size()==palette.size(),"Two unique tools share a color");
            report.append("Verified 255 distinct tool colors and readable white glyph contrast.\n");
            click("Settings");
            ui(()->heading("Settings"));
            back();files();
            back();
            ui(()->{
                selected(4);
                check(list().getFirstVisiblePosition()==savedPosition,"Lost PDF position after tab change");
                report.append("PDF position restored after Files / Settings and Back\n");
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
                tab(5);files();
            } finally {
                prefs.edit().putString("accent",previous).apply();
            }
            tab(0);home();
            report.append("Shortcut colors match across Photos, Files, Home, search, Lavender and Teal.\n");
            report.append("PASS: all six destinations, Settings, scrolling, search and Back\n");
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
            check(labels.containsAll(List.of("Video Editor","Photo Editor","Audio Editor","PDF Editor")),
                "Missing Home editors");
            var groups=List.of("Text","Lists","Code & data","Numbers & dates","Random");
            var adapter=list().getAdapter();
            ArrayList<String> sections=new ArrayList<>(),utilities=new ArrayList<>();
            String header="";
            for(int i=0;i<adapter.getCount();i++){
                View row=adapter.getView(i,null,list());
                if(!adapter.isEnabled(i)){
                    header=((TextView)row).getText().toString();
                    sections.add(header);
                }else if(groups.contains(header))readRow((ViewGroup)row,utilities);
            }
            check(sections.containsAll(List.of("Pinned tools","Frequently used","Essentials"))&&sections.containsAll(groups),"Missing Home groups "+sections);
            check(utilities.size()==47&&new HashSet<>(utilities).size()==47,"Home merged utility count "+utilities.size());
            check(utilities.containsAll(List.of("Uppercase","Sort lines","Text to Base64","Base converter","Random password")),"Misplaced general utilities "+utilities);
            merged.addAll(utilities);
        });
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
    private void category(String group,int count,String example){
        ui(()->{
            View chip=require(group,v->v instanceof TextView t&&t.isClickable()&&group.contentEquals(t.getText()));
            check(chip.performClick(),"Cannot filter "+group);
        });
        ui(()->{
            var subset=tiles();
            check(subset.size()==count&&subset.contains(example),"Unexpected "+group+" tools "+subset);
        });
        LayoutShot.save(this,a,group.toLowerCase(java.util.Locale.ROOT));
        back();
        report.append("Filtered ").append(group).append(" to ").append(count).append(" shortcuts and returned to All.\n");
    }
    private void mergedSearch(){
        ui(()->search().setText("pine"));
        ui(()->{
            heading("Search results");
            var matches=tiles();
            check(matches.size()==112&&merged.equals(new HashSet<>(matches)),"Merged search lost or duplicated tools "+matches);
            report.append("Found each of the 112 merged tools exactly once in search.\n");
        });
        back();
    }
    private void files(){
        long end=SystemClock.uptimeMillis()+8000;
        boolean[] shown={false};
        do{
            ui(()->{
                var section=find(a.getWindow().getDecorView(),v->v instanceof TextView t&&"File tools".contentEquals(t.getText()));
                shown[0]=section!=null&&section.isShown()&&section.getWidth()>0&&section.isLaidOut();
            });
            if(!shown[0])SystemClock.sleep(120);
        }while(!shown[0]&&SystemClock.uptimeMillis()<end);
        ui(()->{
            selected(5);require("file search",v->v instanceof EditText t&&"Search files".equals(t.getHint()));
            check(find(a.getWindow().getDecorView(),v->v instanceof ListView)==null,"Tool list leaked onto Files");
            check(shown[0],"Missing File tools section");
            for(String name:fileLabels){
                View tile=require(name,v->v instanceof TextView t&&name.contentEquals(t.getText()));
                while(tile!=null&&!tile.isLongClickable())tile=tile.getParent() instanceof View p?p:null;
                check(tile!=null&&tile.isClickable()&&tile.getWidth()>0,"Missing binary shortcut "+name);
                check(name.equals(readTile(tile)),"Incorrect label for "+name);
                merged.add(name);
            }
            report.append("Files: six inline tools and file search available\n");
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
