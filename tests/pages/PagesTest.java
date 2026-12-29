// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** Run after installing both APKs with am instrument -w com.plasticbuild.prism.pages/.PagesTest */
@SuppressWarnings("deprecation")
public final class PagesTest extends Instrumentation {
    static final String TARGET="com.plasticbuild.prism";
    static final String[] PAGES={"Video Tools","Audio Tools","Photo Tools","PDF Editing","Pine Tools","Files"};
    private Activity a;
    private final StringBuilder report=new StringBuilder();
    private int savedPosition;

    public void onCreate(Bundle options){super.onCreate(options);start();}
    public void onStart(){
        Bundle outcome=new Bundle();
        int code=Activity.RESULT_CANCELED;
        try {
            a=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(TARGET,TARGET+".Main")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));
            waitForIdleSync();
            verifyPage(0,8,"Video Converter");
            tab(1);verifyPage(1,5,"Audio Converter");
            tab(2);verifyPage(2,56,"Photo Converter");
            ui(()->check(tiles().contains("Combine Photos"),"Missing Combine Photos"));
            tab(3);verifyPage(3,126,"PDF Editor");
            ui(()->list().setSelectionFromTop(7,0));
            ui(()->{
                savedPosition=list().getFirstVisiblePosition();
                check(savedPosition>0,"Failed to move in PDF list");
            });
            tab(4);verifyPage(4,112,"Rotate");
            tab(5);files();
            click("Settings");
            ui(()->heading("Settings"));
            back();files();
            back();ui(()->selected(4));
            tab(3);
            ui(()->{
                selected(3);
                check(list().getFirstVisiblePosition()==savedPosition,"Lost PDF position after tab change");
                report.append("PDF position restored after Pine / Files / Settings and Back\n");
            });
            tab(1);
            ui(()->search().setText("merge pdf"));
            ui(()->{
                heading("Search results");
                check(tiles().contains("Merge PDF"),"No Merge PDF result from Audio");
                report.append("Global search found Merge PDF from Audio\n");
            });
            back();verifyPage(1,5,"Audio Converter");
            ui(()->check(search().length()==0,"Back left query in search"));
            back();verifyPage(0,8,"Video Converter");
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
        for(int i=0;i<PAGES.length;i++)check(desc(PAGES[i]).isSelected()==(i==page),"Selection mismatch "+PAGES[i]);
    }
    private ListView list(){return (ListView)require("tool list",v->v instanceof ListView);}
    private EditText search(){return (EditText)require("tool search",v->v instanceof EditText t&&"Search all tools".equals(t.getHint()));}
    private void click(String item){ui(()->check(desc(item).performClick(),"Failed to select "+item));}
    private void tab(int id){click(PAGES[id]);}
    private void back(){ui(a::onBackPressed);}
    private void files(){
        ui(()->{
            selected(5);require("file search",v->v instanceof EditText t&&"Search files".equals(t.getHint()));
            check(find(a.getWindow().getDecorView(),v->v instanceof ListView)==null,"Tool list leaked onto Files");
            report.append("Files: file search available\n");
        });
    }
    private ArrayList<String> tiles(){
        ListView list=list();ListAdapter adapter=list.getAdapter();
        ArrayList<String> labels=new ArrayList<>();
        for(int pos=0;pos<adapter.getCount();pos++){
            if(!adapter.isEnabled(pos))continue;
            ViewGroup row=(ViewGroup)adapter.getView(pos,null,list);
            for(int j=0;j<row.getChildCount();j++){
                View tile=row.getChildAt(j);
                if(!tile.isClickable())continue;
                TextView title=(TextView)find(tile,v->v instanceof TextView);
                check(title!=null && title.length()>0,"Unlabeled tile on row "+pos);
                labels.add(title.getText().toString());
            }
        }
        return labels;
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
