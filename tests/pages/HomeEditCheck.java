// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import static com.plasticbuild.prism.pages.FilesTest.*;

/** The second instrumentation process reopens the customized Home at tablet width. */
final class HomeEditCheck {
    private final Instrumentation test;
    private final Activity main;
    private HomeEditCheck(Instrumentation test,Activity main){this.test=test;this.main=main;}
    static String run(Instrumentation test,Activity main,boolean reset){
        return new HomeEditCheck(test,main).exercise(reset);
    }
    private String exercise(boolean reset){
        if(reset){
            verify(true);
            LayoutShot.save(test,main,"home-reopened");
            tap("Edit Home");
            tap("Reset");
            expect("reset confirmation",()->{
                AlertDialog dialog=(AlertDialog)field(main,"choiceDialog");
                if(dialog==null||!dialog.isShowing())return false;
                View confirm=button(dialog.getWindow().getDecorView(),"Reset");
                return confirm!=null&&confirm.performClick();
            });
            tap("Done");
            verify(false);
            return "PASS: Home order and Essentials survived a process restart and a wider screen. Reset restored all defaults.\n";
        }
        verify(false);
        tap("Edit Home");
        LayoutShot.save(test,main,"home-edit");
        drag("Move Essentials","Move Pinned tools");
        expect("Essentials at top",()->before("Move Essentials","Move Pinned tools"));
        drag("Move Video Editor","Move Audio Editor");
        expect("Audio Editor before Video Editor",()->before("Move Audio Editor","Move Video Editor"));
        tap("Edit Essentials");
        choose("Uppercase",false);
        tap("Cancel");
        tap("Edit Essentials");
        choose("Photo Converter",true);
        choose("Uppercase",false);
        LayoutShot.save(test,main,"essentials-picker");
        tap("Apply");tap("Done");
        verify(true);
        return "PASS: dragged a Home section and a shortcut. Removed an essential, added a utility and saved the custom order.\n";
    }
    private View root(){return main.getWindow().getDecorView();}
    private static View button(View root,String label){
        return find(root,v->v.isEnabled()&&v.isClickable()&&(label.equals(v.getContentDescription())
                ||v instanceof TextView t&&!(v instanceof EditText)&&label.contentEquals(t.getText())));
    }
    private void tap(String label){
        expect(label,()->{
            View target=button(root(),label);
            return target!=null&&target.performClick();
        });
    }
    private void choose(String label,boolean wasSelected){
        expect("Find a tool",()->{
            var field=(EditText)find(root(),v->v instanceof EditText e&&"Find a tool".contentEquals(e.getHint()));
            if(field==null)return false;
            field.setText(label);
            return true;
        });
        expect("toggle "+label,()->{
            var item=button(root(),label);
            return item!=null&&item.isSelected()==wasSelected&&item.performClick();
        });
    }
    private Rect bounds(String label){
        View v=button(root(),label);
        Rect r=new Rect();
        if(v==null||!v.getGlobalVisibleRect(r)||r.isEmpty())return null;
        return r;
    }
    private boolean before(String left,String right){
        Rect a=bounds(left),b=bounds(right);
        return a!=null&&b!=null&&(a.bottom<=b.top||a.right<=b.left);
    }
    private void drag(String source,String destination){
        Rect[] targets=new Rect[2];
        expect("visible grips "+source+" and "+destination,()->{
            targets[0]=bounds(source);targets[1]=bounds(destination);
            return targets[0]!=null&&targets[1]!=null;
        });
        long started=SystemClock.uptimeMillis();
        int steps=15;
        for(int i=0;i<=steps+1;i++){
            int action=i==0?MotionEvent.ACTION_DOWN:i==steps+1?MotionEvent.ACTION_UP:MotionEvent.ACTION_MOVE;
            float t=Math.min(i,steps)/(float)steps;
            float x=targets[0].centerX()*(1-t)+targets[1].centerX()*t;
            float y=targets[0].centerY()*(1-t)+targets[1].centerY()*t;
            if(i>0)SystemClock.sleep(22);
            test.runOnMainSync(()->{
                MotionEvent event=MotionEvent.obtain(started,SystemClock.uptimeMillis(),action,x,y,0);
                event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                try{main.dispatchTouchEvent(event);}finally{event.recycle();}
            });
        }
        test.waitForIdleSync();
    }
    private void verify(boolean edited){
        expect("Home outside edit mode",()->button(root(),"Edit Home")!=null);
        ui(()->{
            var list=(ListView)find(root(),v->v instanceof ListView);
            var adapter=list.getAdapter();
            var groups=new ArrayList<String>();
            var shortcuts=new ArrayList<String>();
            for(int i=0;i<adapter.getCount();i++){
                View item=adapter.getView(i,null,list);
                if(!adapter.isEnabled(i)){
                    var heading=(TextView)find(item,v->v instanceof TextView&&v.isAccessibilityHeading());
                    if(heading!=null)groups.add(heading.getText().toString());
                    continue;
                }
                var row=(ViewGroup)item;
                for(int j=0;j<row.getChildCount();j++){
                    View tile=row.getChildAt(j);
                    if(!tile.isClickable())continue;
                    var title=(TextView)find(tile,v->v instanceof TextView t&&t.length()>0);
                    shortcuts.add(title.getText().toString());
                }
            }
            List<String> headings=edited?List.of("Essentials","Pinned tools","Frequently used","Recently used"):
                    List.of("Pinned tools","Frequently used","Recently used","Essentials");
            List<String> tools=edited?List.of("Audio Editor","Video Editor","Photo Editor","PDF Editor","Video Converter","Uppercase"):
                    List.of("Video Editor","Audio Editor","Photo Editor","PDF Editor","Video Converter","Photo Converter");
            if(!groups.equals(headings)||!shortcuts.equals(tools))throw new AssertionError("Expected "+headings+" and "+tools+
                    " but found "+groups+" and "+shortcuts);
        });
    }
}
