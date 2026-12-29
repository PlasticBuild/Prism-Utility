// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.graphics.Rect;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;

/** Swipe between home tabs. In Settings, consume sideways drags without triggering the row
 * under the finger. The scroll view itself handles only vertical gestures. */
final class HomeLayout extends LinearLayout {
    private final Main a;
    private final int slop;
    private final boolean tabs;
    private final Rect bounds=new Rect();
    private float x,y;
    private boolean candidate,drag;
    HomeLayout(Main a){
        super(a);this.a=a;tabs=a.page<2;setOrientation(VERTICAL);
        slop=ViewConfiguration.get(a).getScaledTouchSlop();
    }
    private boolean reserved(View view,int x,int y){
        if(!view.getGlobalVisibleRect(bounds)||!bounds.contains(x,y))return false;
        if(view instanceof HorizontalScrollView||view instanceof EditText||view instanceof SeekBar)return true;
        if(view instanceof ViewGroup g)for(int n=0;n<g.getChildCount();n++)if(reserved(g.getChildAt(n),x,y))return true;
        return false;
    }
    private View content(){return a.rail?((ViewGroup)getChildAt(0)).getChildAt(1):getChildAt(getChildCount()-2);}
    private int next(float dx){
        int step=(dx<0?1:-1)*(getLayoutDirection()==LAYOUT_DIRECTION_RTL?-1:1);
        return (a.page==1?Dashboard.FILES:a.catalogTab)+step;
    }
    private boolean canGo(int tab){return tab>=Dashboard.HOME&&tab<=Dashboard.FILES;}
    private void settle(float dx){
        int tab=next(dx);
        if(!canGo(tab)||Math.abs(dx)<Math.max(a.dp(52),slop*3)){
            content().animate().translationX(0).setDuration(130).start();return;
        }
        InputMethodManager ime=a.getSystemService(InputMethodManager.class);
        if(ime!=null)ime.hideSoftInputFromWindow(getWindowToken(),0);
        a.selectTab(tab);
        if(a.root instanceof HomeLayout home){
            View body=home.content();
            body.setTranslationX(Math.copySign(a.dp(42),-dx));body.setAlpha(.78f);
            body.animate().translationX(0).alpha(1).setDuration(150).start();
        }
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        if(a.dashboard!=null&&a.dashboard.editingHome())return super.dispatchTouchEvent(event);
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            x=event.getX();y=event.getY();drag=false;
            candidate=(a.rail||getChildCount()>=2)&&!reserved(this,(int)event.getRawX(),(int)event.getRawY());
            return super.dispatchTouchEvent(event)||candidate;
        }
        if(event.getPointerCount()>1||action==MotionEvent.ACTION_CANCEL)candidate=false;
        float dx=event.getX()-x,dy=event.getY()-y;
        if(candidate&&!drag){
            if(event.getEventTime()-event.getDownTime()>=ViewConfiguration.getLongPressTimeout())candidate=false;
            else if(Math.max(Math.abs(dx),Math.abs(dy))>slop){
                if(Math.abs(dx)<1.45f*Math.abs(dy))candidate=false;
                else {
                    MotionEvent cancel=MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);super.dispatchTouchEvent(cancel);cancel.recycle();
                    drag=true;
                    if(tabs){content().animate().cancel();content().setAlpha(1);}
                }
            }
        }
        if(!drag)return super.dispatchTouchEvent(event);
        if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
            drag=false;
            if(tabs)settle(candidate&&Math.abs(dx)>Math.abs(dy)*1.25f?dx:0);
            candidate=false;
        }else if(tabs&&candidate){
            float limit=a.dp(canGo(next(dx))?82:15);
            content().setTranslationX(Math.max(-limit,Math.min(limit,dx*.22f)));
        }
        return true;
    }
}
