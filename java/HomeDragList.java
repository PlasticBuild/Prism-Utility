// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import com.plasticbuild.prism.HomeGroups.Group;
import java.util.ArrayList;
import static android.view.ViewGroup.LayoutParams.*;

/** Only a grip captures a drag. Touching the rest of a card scrolls the ordinary list. */
final class HomeDragList extends ListView {
    record Item(Group group,String id,String label){}
    interface Moves {
        void drop(Item source,Item target);
        void options(Item source);
    }
    boolean handles;
    private final Main a;
    private final Moves moves;
    private final int slop;
    private final ArrayList<Grip> visible=new ArrayList<>();
    private final Rect bounds=new Rect();
    private Grip start;
    private float downX,downY,x,y;
    private Item target;
    private TextView ghost;
    private GradientDrawable mark;
    private int scrollBy;
    private final Runnable scrollStep=new Runnable(){
        public void run(){
            if(start==null||ghost==null||scrollBy==0||!canScrollVertically(Integer.signum(scrollBy)))return;
            scrollListBy(scrollBy);
            highlight();
            postOnAnimation(this);
        }
    };
    HomeDragList(Main a,Moves moves){
        super(a);this.a=a;this.moves=moves;slop=ViewConfiguration.get(a).getScaledTouchSlop();
    }
    final class Grip extends View {
        final Item item;
        final View card;
        final Paint dots=new Paint(Paint.ANTI_ALIAS_FLAG);
        Grip(Item item,View card){
            super(a);this.item=item;this.card=card;dots.setColor(a.accent);
            setContentDescription("Move "+item.label);
            setBackground(a.round(a.soft,16));
            a.tap(this,()->moves.options(item));
        }
        protected void onDraw(Canvas c){
            super.onDraw(c);
            float density=getResources().getDisplayMetrics().density;
            for(int col:new int[]{-1,1})for(int row=-1;row<=1;row++)
                c.drawCircle(getWidth()/2f+col*3.5f*density,getHeight()/2f+row*7*density,1.85f*density,dots);
        }
    }
    View grip(Item item,View card){return new Grip(item,card);}
    private void collect(View view){
        if(view instanceof Grip grip)visible.add(grip);
        else if(view instanceof ViewGroup box)
            for(int i=0;i<box.getChildCount();i++)collect(box.getChildAt(i));
    }
    private void locate(View v){
        bounds.set(0,0,v.getWidth(),v.getHeight());offsetDescendantRectToMyCoords(v,bounds);
    }
    private Grip hit(){
        visible.clear();collect(this);
        for(Grip g:visible){
            locate(g);if(bounds.contains((int)x,(int)y))return g;
        }
        return null;
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        if(!handles)return super.dispatchTouchEvent(event);
        int action=event.getActionMasked();
        x=event.getX();y=event.getY();
        if(action==MotionEvent.ACTION_DOWN){
            clearDrag();
            start=hit();downX=x;downY=y;
            if(start!=null){
                smoothScrollBy(0,0);start.setPressed(true);requestDisallowInterceptTouchEvent(true);
            }
        }
        if(start==null)return super.dispatchTouchEvent(event);
        if(action==MotionEvent.ACTION_CANCEL||event.getPointerCount()>1){clearDrag();return true;}
        if(action==MotionEvent.ACTION_MOVE){
            if(ghost==null&&Math.hypot(x-downX,y-downY)>slop)beginDrag();
            if(ghost!=null){
                highlight();
                int edge=a.dp(50);
                scrollBy=y<edge?-a.dp(6):y>getHeight()-edge?a.dp(6):0;
                removeCallbacks(scrollStep);if(scrollBy!=0)postOnAnimation(scrollStep);
            }
        }else if(action==MotionEvent.ACTION_UP){
            Grip source=start;
            boolean click=ghost==null;
            if(!click)highlight();
            Item destination=target;
            clearDrag();
            if(click)source.performClick();
            else if(destination!=null&&!destination.equals(source.item))moves.drop(source.item,destination);
        }
        return true;
    }
    private void beginDrag(){
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        ghost=a.text(start.item.label,14,Appearance.onAccent(a.accent),true);
        ghost.setSingleLine();ghost.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ghost.setBackground(a.round(a.accent,15));a.pad(ghost,14,10);
        ghost.measure(MeasureSpec.makeMeasureSpec(Math.min(a.dp(255),getWidth()),MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED));
        ghost.layout(0,0,ghost.getMeasuredWidth(),ghost.getMeasuredHeight());
        mark=a.round(Appearance.mix(a.panel,a.accent,.17f),16);
        mark.setAlpha(165);mark.setStroke(a.dp(3),a.accent);
        getOverlay().add(mark);getOverlay().add(ghost);
    }
    private void highlight(){
        ghost.setX(Math.max(0,Math.min(getWidth()-ghost.getWidth(),x-ghost.getWidth()/2f)));
        ghost.setY(y>ghost.getHeight()+a.dp(10)?y-ghost.getHeight()-a.dp(8):y+a.dp(8));
        target=null;mark.setBounds(0,0,0,0);
        if(x<0||x>getWidth()||y<0||y>getHeight())return;
        visible.clear();collect(this);
        // Section drags can land anywhere in the target section, even between headers.
        for(Grip g:visible){
            locate(g.card);
            if(start.item.group==null&&g.item.group==null&&bounds.top<=y){
                target=g.item;mark.setBounds(bounds);
            }else if(start.item.group!=null&&g.item.group==start.item.group&&bounds.contains((int)x,(int)y)){
                target=g.item;mark.setBounds(bounds);break;
            }
        }
    }
    private void clearDrag(){
        removeCallbacks(scrollStep);
        if(ghost!=null){getOverlay().remove(ghost);getOverlay().remove(mark);ghost=null;mark=null;}
        if(start!=null){start.setPressed(false);start=null;requestDisallowInterceptTouchEvent(false);}
        target=null;visible.clear();
    }
    @Override protected void onDetachedFromWindow(){clearDrag();super.onDetachedFromWindow();}
}
