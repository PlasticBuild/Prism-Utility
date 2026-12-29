// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static com.plasticbuild.prism.pages.PagesTest.PAGES;
import static com.plasticbuild.prism.pages.PagesTest.TARGET;

/** Drive touch streams through the Activity so child views see normal cancellation and scrolling. */
@SuppressWarnings("deprecation")
public final class SwipeTest extends Instrumentation {
    private Activity main;
    private final StringBuilder report=new StringBuilder();
    private int pdfRow;
    private boolean overflow;

    @Override public void onCreate(Bundle args){super.onCreate(args);start();}
    @Override public void onStart(){
        Bundle result=new Bundle();
        int code=Activity.RESULT_CANCELED;
        try{
            main=startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(TARGET,TARGET+".Main")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));
            waitForIdleSync();
            long end=SystemClock.uptimeMillis()+3000;
            while(!main.hasWindowFocus()&&SystemClock.uptimeMillis()<end)SystemClock.sleep(50);
            selected(0);
            // Exercise a gesture starting on a clickable tile, not just blank space.
            swipe(false,0);
            swipe(true,1);
            swipe(true,2);
            swipe(true,3);
            drag(ListView.class,.5f,.81f,.54f,.18f);
            selected(3);
            ui(()->{
                pdfRow=((ListView)required(ListView.class)).getFirstVisiblePosition();
                check(pdfRow>0,"PDF list did not scroll");
            });
            swipe(true,4);
            swipe(true,5);
            swipe(true,5);
            ui(()->check(button("Recent").performClick(),"Recent tab"));
            ui(()->overflow=required(HorizontalScrollView.class).canScrollHorizontally(1));
            if(overflow){
                drag(HorizontalScrollView.class,.85f,.5f,.15f,.5f);
                selected(5);
                ui(()->check(required(HorizontalScrollView.class).getScrollX()>0,"File filters did not scroll"));
                drag(HorizontalScrollView.class,.15f,.5f,.85f,.5f);
                selected(5);
                report.append("Files filters retained horizontal scrolling.\n");
            }
            ui(()->check(button("Settings").performClick(),"Settings button"));
            drag(ScrollView.class,.18f,.55f,.82f,.55f);
            ui(()->{heading("Settings");check(main.hasWindowFocus(),"Settings drag activated a row");});
            drag(ScrollView.class,.82f,.10f,.18f,.10f);
            ui(()->{heading("Settings");check(main.hasWindowFocus(),"Reverse Settings drag activated a row");});
            ui(()->main.onBackPressed());
            selected(5);
            swipe(false,4);
            swipe(false,3);
            ui(()->check(((ListView)required(ListView.class)).getFirstVisiblePosition()==pdfRow,
                    "PDF scroll position changed after swiping away and back"));
            swipe(false,2);
            swipe(false,1);
            swipe(false,0);
            report.append("PASS: swipe navigation at ").append(main.getResources().getConfiguration().screenWidthDp)
                    .append("dp, both directions, boundaries, vertical scrolling, PDF position and Settings.\n");
            code=Activity.RESULT_OK;
        }catch(Throwable t){
            report.append("FAIL: ").append(Log.getStackTraceString(t));
        }finally{
            if(main!=null)runOnMainSync(main::finish);
            result.putString("stream","\n"+report);
            finish(code,result);
        }
    }

    private void swipe(boolean left,int expected){
        drag(null,left?.86f:.14f,-1,left?.14f:.86f,-1);
        selected(expected);
    }
    private void drag(Class<? extends View> type,float x0,float y0,float x1,float y1){
        float[] ends=new float[4];
        ui(()->{
            View v=type!=null?required(type):find(root(),x->x instanceof ListView||x instanceof GridView);
            check(v!=null&&v.getWidth()>0&&v.getHeight()>0,"Missing gesture target "+type);
            int[] xy=new int[2];v.getLocationInWindow(xy);
            float h=v.getHeight(),w=v.getWidth();
            float row=Math.min(h*.5f,main.getResources().getDisplayMetrics().density*56);
            ends[0]=xy[0]+x0*w;ends[1]=xy[1]+(y0<0?row:y0*h);
            ends[2]=xy[0]+x1*w;ends[3]=xy[1]+(y1<0?row:y1*h);
        });
        long down=SystemClock.uptimeMillis();
        for(int i=0;i<=11;i++){
            float t=Math.min(i,10)/10f;
            int action=i==0?MotionEvent.ACTION_DOWN:i==11?MotionEvent.ACTION_UP:MotionEvent.ACTION_MOVE;
            if(i>0)SystemClock.sleep(i==11?95:13);
            runOnMainSync(()->{
                MotionEvent e=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,
                        ends[0]+t*(ends[2]-ends[0]),ends[1]+t*(ends[3]-ends[1]),0);
                e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                try{main.dispatchTouchEvent(e);}finally{e.recycle();}
            });
        }
        // Allow the release animation and any erroneous delayed child click to complete.
        SystemClock.sleep(350);
        waitForIdleSync();
    }
    private void selected(int index){
        ui(()->{
            check(main.hasWindowFocus(),"A child click or dialog stole focus on "+PAGES[index]);
            heading(PAGES[index]);
            for(int i=0;i<PAGES.length;i++)check(button(PAGES[i]).isSelected()==(i==index),
                    "Unexpected selection for "+PAGES[i]+" when expecting "+PAGES[index]);
        });
    }
    private void heading(String title){
        check(find(root(),v->v instanceof TextView t&&v.isAccessibilityHeading()&&title.contentEquals(t.getText()))!=null,
                "Expected heading "+title);
    }
    private View button(String name){
        View b=find(root(),v->v.isClickable()&&name.equals(v.getContentDescription()));
        check(b!=null,"Missing button "+name);
        return b;
    }
    private View required(Class<? extends View> type){
        View v=find(root(),type::isInstance);
        check(v!=null,"Missing "+type.getSimpleName());
        return v;
    }
    private View root(){return main.getWindow().getDecorView();}
    private View find(View v,Predicate<View> predicate){
        if(v.getVisibility()!=View.VISIBLE)return null;
        if(predicate.test(v))return v;
        if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++){
            View child=find(g.getChildAt(i),predicate);
            if(child!=null)return child;
        }
        return null;
    }
    private static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
    private void ui(Runnable task){
        AtomicReference<Throwable> failure=new AtomicReference<>();
        runOnMainSync(()->{try{task.run();}catch(Throwable t){failure.set(t);}});
        if(failure.get()!=null)throw new AssertionError("Swipe test",failure.get());
        waitForIdleSync();
    }
}
