// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.*;
import android.widget.*;
import java.util.*;
import static android.view.ViewGroup.LayoutParams.*;

/** Edits use normalized positions. Preview and export always start from the original. */
final class PhotoEditor {
    boolean advanced;
    private static final int TURN=0,FLIP=1,RATIO=2,ZOOM=3,PAN_X=4,PAN_Y=5,
        EV=6,LIGHT=7,CONTRAST=8,SAT=9,HUE=10,TEMP=11,VIGNETTE=12,LOOK=13,
        FONT=14,TX=15,TY=16,INK=17,BOLD=18,WIDTH=19,HEIGHT=20;
    private static final int[] DEFAULT={0,0,0,100,50,50, 0,0,0,0,0,0,0,0, 9,50,50,0,1,100,100};
    private static final String[] RATIOS={"Original","Square","Custom","4:3","3:4","3:2","16:9","9:16","2:3"};
    private static final double[] ASPECT={0,1,0,4d/3,3d/4,1.5,16d/9,9d/16,2d/3};
    private static final String[] LOOKS={"Original","Mono","Vivid","Warm","Cool","Sepia","Fade","Noir","Invert"};
    private static final String[] TABS={"Crop","Adjust","Looks","Text","Draw"};
    private static final int[] COLORS={Color.WHITE,Color.BLACK,0xffff515e,0xffffcd42,0xff35d181,0xff4fc3ff,0xffb284ff};
    private static final String[] NAMES={"White","Black","Red","Yellow","Green","Blue","Purple"};
    private static final int MAX_POINTS=16_000,MAX_STROKES=300;

    private record Stroke(int color,int size,float[] xy) {
        void paint(Canvas canvas,RectF bounds){
            float w=bounds.width(),h=bounds.height();
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(color);p.setStrokeWidth(Math.max(1f,Math.min(w,h)*size/1000f));
            p.setStyle(Paint.Style.STROKE);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
            float x=bounds.left+xy[0]*w,y=bounds.top+xy[1]*h;
            if(xy.length==2){canvas.drawPoint(x,y,p);return;}
            Path path=new Path();path.moveTo(x,y);
            for(int i=2;i<xy.length;i+=2)path.lineTo(bounds.left+xy[i]*w,bounds.top+xy[i+1]*h);
            canvas.drawPath(path,p);
        }
    }

    /** Immutable snapshot for background rendering. Does not retain the Activity or source. */
    static final class Edit {
        private final int[] v;
        private final String caption;
        private final List<Stroke> strokes;
        private Edit(int[] values,String text,List<Stroke> paths){
            v=values.clone();caption=text;strokes=List.copyOf(paths);
        }
        private ColorMatrix colors(){
            ColorMatrix m=new ColorMatrix();
            m.setSaturation(1+v[SAT]/100f);
            if(v[HUE]!=0){
                double radians=Math.toRadians(v[HUE]);
                float c=(float)Math.cos(radians),s=(float)Math.sin(radians);
                m.postConcat(new ColorMatrix(new float[]{
                    .213f+.787f*c-.213f*s,.715f-.715f*c-.715f*s,.072f-.072f*c+.928f*s,0,0,
                    .213f-.213f*c+.143f*s,.715f+.285f*c+.140f*s,.072f-.072f*c-.283f*s,0,0,
                    .213f-.213f*c-.787f*s,.715f-.715f*c+.715f*s,.072f+.928f*c+.072f*s,0,0,
                    0,0,0,1,0}));
            }
            float contrast=1+v[CONTRAST]/100f;
            float offset=128*(1-contrast)+v[LIGHT]*1.6f;
            float exposure=contrast*(float)Math.pow(2,v[EV]/10d);
            m.postConcat(tone(exposure,offset,v[TEMP]*.55f));
            ColorMatrix look=new ColorMatrix();
            switch(v[LOOK]){
                case 1 -> look.setSaturation(0);
                case 2 -> {look.setSaturation(1.4f);look.postConcat(tone(1.12f,-14,0));}
                case 3 -> look=tone(1.03f,0,20);
                case 4 -> look=tone(1.03f,0,-20);
                case 5 -> look=new ColorMatrix(new float[]{
                    .393f,.769f,.189f,0,0, .349f,.686f,.168f,0,0,
                    .272f,.534f,.131f,0,0, 0,0,0,1,0});
                case 6 -> {look.setSaturation(.75f);look.postConcat(tone(.8f,35,5));}
                case 7 -> {look.setSaturation(0);look.postConcat(tone(1.55f,-66,0));}
                case 8 -> look=tone(-1,255,0);
            }
            m.postConcat(look);return m;
        }
        private static ColorMatrix tone(float scale,float offset,float temperature){
            return new ColorMatrix(new float[]{
                scale,0,0,0,offset+temperature, 0,scale,0,0,offset,
                0,0,scale,0,offset-temperature, 0,0,0,1,0});
        }
        private void text(Canvas canvas,int w,int h){
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTypeface(v[BOLD]!=0?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
            p.setTextSize(Math.min(w,h)*v[FONT]/100f);p.setTextAlign(Paint.Align.CENTER);
            float width=p.measureText(caption);
            if(width>w*.94f)p.setTextSize(p.getTextSize()*w*.94f/width);
            Paint.FontMetrics fm=p.getFontMetrics();
            float margin=p.getTextSize()*.06f;
            float half=p.measureText(caption)/2+margin;
            float x=half+(w-2*half)*v[TX]/100f;
            float y=margin-fm.ascent+(h-2*margin-fm.descent+fm.ascent)*v[TY]/100f;
            int color=COLORS[v[INK]];
            p.setColor(color==Color.BLACK?0xdeffffff:0xcc000000);p.setStyle(Paint.Style.STROKE);
            p.setStrokeJoin(Paint.Join.ROUND);p.setStrokeWidth(margin*1.3f);
            canvas.drawText(caption,x,y,p);p.setStyle(Paint.Style.FILL);p.setColor(color);
            canvas.drawText(caption,x,y,p);
        }
        /** Takes ownership of source, returning it unchanged or recycling it on replacement. */
        Bitmap apply(Bitmap source){
            if(strokes.isEmpty()&&caption.isEmpty()&&Arrays.equals(v,DEFAULT))return source;
            int sw=source.getWidth(),sh=source.getHeight();
            boolean odd=(v[TURN]&1)!=0;
            int fullW=odd?sh:sw,fullH=odd?sw:sh;
            double ratio=ASPECT[v[RATIO]],cw=fullW,ch=fullH;
            if(v[RATIO]==2){cw*=v[WIDTH]/100d;ch*=v[HEIGHT]/100d;}
            else if(ratio>0){cw=Math.min(fullW,fullH*ratio);ch=cw/ratio;}
            int w=Math.max(1,(int)Math.round(cw*100/v[ZOOM]));
            int h=Math.max(1,(int)Math.round(ch*100/v[ZOOM]));
            int left=Math.round((fullW-w)*v[PAN_X]/100f),top=Math.round((fullH-h)*v[PAN_Y]/100f);
            Matrix transform=new Matrix();
            transform.setTranslate(-sw/2f,-sh/2f);
            transform.postRotate(90f*v[TURN]);
            transform.postScale((v[FLIP]&1)==0?1:-1,(v[FLIP]&2)==0?1:-1);
            transform.postTranslate(fullW/2f-left,fullH/2f-top);
            Bitmap out=null;
            try{
                out=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                Canvas c=new Canvas(out);
                Paint p=new Paint(Paint.FILTER_BITMAP_FLAG);p.setColorFilter(new ColorMatrixColorFilter(colors()));
                c.drawBitmap(source,transform,p);
                if(v[VIGNETTE]>0){
                    Paint shade=new Paint();
                    shade.setShader(new RadialGradient(w/2f,h/2f,(float)Math.hypot(w,h)/2,
                        new int[]{0,0,Color.argb(v[VIGNETTE]*2,0,0,0)},new float[]{0,.35f,1},Shader.TileMode.CLAMP));
                    shade.setBlendMode(BlendMode.SRC_ATOP);c.drawRect(0,0,w,h,shade);
                }
                RectF bounds=new RectF(0,0,w,h);
                for(Stroke line:strokes)line.paint(c,bounds);
                if(!caption.isEmpty())text(c,w,h);
                out.setHasAlpha(source.hasAlpha());
                Bitmap done=out;out=null;return done;
            }finally{
                source.recycle();
                if(out!=null)out.recycle();
            }
        }
    }

    private final Activity a;
    private final Runnable changed;
    private final int ink,muted,accent,soft;
    private final Deque<Edit> past=new ArrayDeque<>(),future=new ArrayDeque<>();
    private Edit current=new Edit(DEFAULT,"",List.of());
    private int tab,brush=2,weight=14;
    private LinearLayout root;
    PhotoEditor(Activity activity,Runnable onChanged){
        a=activity;changed=onChanged;
        boolean light=Appearance.light(a);
        ink=light?0xff222130:0xfff4f3f8;muted=light?0xff625e71:0xffbab7c6;
        soft=light?0xffe9e6f8:0xff393841;accent=Appearance.accent(a,light);
    }
    Edit snapshot(){return current;}
    private void update(Edit next){
        if(Arrays.equals(next.v,current.v)&&next.caption.equals(current.caption)&&next.strokes.equals(current.strokes))return;
        past.push(current);if(past.size()>32)past.removeLast();
        future.clear();current=next;redraw();changed.run();
    }
    private void history(Deque<Edit> from,Deque<Edit> to){
        if(from.isEmpty())return;
        to.push(current);current=from.pop();redraw();changed.run();
    }
    private void set(int key,int value){
        int[] v=current.v.clone();v[key]=value;
        if(key==TURN&&(v[FLIP]==1||v[FLIP]==2))v[FLIP]=3-v[FLIP];
        if(key==RATIO){v[ZOOM]=100;v[PAN_X]=v[PAN_Y]=50;}
        update(new Edit(v,current.caption,current.strokes));
    }
    void save(Bundle state){
        Bundle b=new Bundle();b.putIntArray("values",current.v.clone());b.putString("caption",current.caption);
        b.putInt("tab",tab);b.putInt("brush",brush);b.putInt("weight",weight);b.putInt("lines",current.strokes.size());
        int i=0;
        for(Stroke s:current.strokes){
            b.putInt("color"+i,s.color);b.putInt("size"+i,s.size);b.putFloatArray("path"+i++,s.xy.clone());
        }
        state.putBundle("photo.edit",b);
    }
    void restore(Bundle state){
        Bundle b=state==null?null:state.getBundle("photo.edit");
        if(b==null)return;
        int[] values=b.getIntArray("values");
        if(values==null||values.length!=DEFAULT.length)return;
        tab=b.getInt("tab");brush=b.getInt("brush");weight=b.getInt("weight");
        ArrayList<Stroke> lines=new ArrayList<>();
        for(int i=0;i<b.getInt("lines");i++)
            lines.add(new Stroke(b.getInt("color"+i),b.getInt("size"+i),b.getFloatArray("path"+i).clone()));
        current=new Edit(values,b.getString("caption",""),lines);
        past.clear();future.clear();if(root!=null)redraw();
    }
    private int dp(int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}
    private LinearLayout row(){
        LinearLayout r=new LinearLayout(a);r.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(r,MATCH_PARENT,WRAP_CONTENT);return r;
    }
    private TextView label(String title,int color,boolean bold){
        TextView v=new TextView(a);v.setText(title);v.setTextColor(color);v.setTextSize(14);
        if(bold)v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(dp(3),dp(6),dp(3),dp(6));return v;
    }
    private TextView button(LinearLayout line,String title,boolean selected,Runnable action){
        TextView b=label(title,selected?Appearance.onAccent(accent):accent,true);
        b.setMinHeight(dp(46));b.setGravity(Gravity.CENTER);b.setSelected(selected);b.setFocusable(true);
        GradientDrawable shape=new GradientDrawable();shape.setCornerRadius(dp(17));shape.setColor(selected?accent:soft);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x338a8aff),shape,null));
        b.setOnClickListener(v->action.run());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,WRAP_CONTENT,1);
        lp.setMargins(dp(2),dp(3),dp(2),dp(3));line.addView(b,lp);return b;
    }
    private void choices(String[] labels,int key){
        LinearLayout line=null;
        for(int i=0;i<labels.length;i++){
            if(i%3==0)line=row();
            int n=i;button(line,labels[i],current.v[key]==n,()->set(key,n));
        }
    }
    private void slider(String title,int key,int min,int max,String suffix){
        int start=key<0?weight:current.v[key];
        LinearLayout line=row();
        line.addView(label(title,ink,true),new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
        TextView value=label("",accent,true);line.addView(value);
        SeekBar bar=new SeekBar(a);bar.setMax(max-min);bar.setProgress(start-min);bar.setContentDescription(title);
        bar.setProgressTintList(ColorStateList.valueOf(accent));bar.setThumbTintList(ColorStateList.valueOf(accent));
        root.addView(bar,MATCH_PARENT,dp(40));
        SeekBar.OnSeekBarChangeListener listener=new SeekBar.OnSeekBarChangeListener(){
            boolean dragging;
            private void commit(int n){if(key<0)weight=n;else set(key,n);}
            public void onStartTrackingTouch(SeekBar s){dragging=true;}
            public void onStopTrackingTouch(SeekBar s){dragging=false;commit(min+s.getProgress());}
            public void onProgressChanged(SeekBar s,int n,boolean user){
                int x=min+n;
                String text=(key==EV?String.format(Locale.ROOT,"%.1f",x/10f):Integer.toString(x))+suffix;
                value.setText(text);bar.setStateDescription(text);
                if(user&&!dragging)commit(x);
            }
        };
        bar.setOnSeekBarChangeListener(listener);listener.onProgressChanged(bar,start-min,false);
    }
    private void palette(boolean draw){
        LinearLayout line=row();
        for(int i=0;i<COLORS.length;i++){
            int n=i;boolean active=(draw?brush:current.v[INK])==n;
            TextView b=button(line,active?"✓":"",active,()->{if(draw){brush=n;redraw();}else set(INK,n);});
            b.setContentDescription(NAMES[i]);b.setTextColor(Appearance.onAccent(COLORS[i]));
            GradientDrawable fill=new GradientDrawable();fill.setCornerRadius(dp(14));fill.setColor(COLORS[i]);
            fill.setStroke(dp(active?3:1),active?accent:muted);b.setBackground(fill);
        }
    }
    private void caption(){
        EditText field=new EditText(a);field.setSingleLine();field.setHint("Add a caption");
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(160)});
        field.setText(current.caption);field.setSelection(field.length());
        new AlertDialog.Builder(a,Appearance.light(a)?android.R.style.Theme_Material_Light_Dialog_Alert:android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("Photo text").setView(field).setNegativeButton("Cancel",null)
            .setPositiveButton("Apply",(dialog,which)->update(new Edit(current.v,field.getText().toString().trim(),current.strokes))).show();
    }
    View controls(){
        root=new LinearLayout(a);root.setOrientation(LinearLayout.VERTICAL);redraw();return root;
    }
    private void redraw(){
        if(root==null)return;
        root.removeAllViews();
        LinearLayout tools=row();
        TextView undo=button(tools,"Undo",false,()->history(past,future));
        TextView redo=button(tools,"Redo",false,()->history(future,past));
        if(past.isEmpty()){undo.setEnabled(false);undo.setAlpha(.5f);}
        if(future.isEmpty()){redo.setEnabled(false);redo.setAlpha(.5f);}
        button(tools,"Reset",false,()->update(new Edit(DEFAULT,"",List.of())));
        LinearLayout tabs=row();
        for(int i=0;i<TABS.length;i++){
            int index=i;
            TextView b=button(tabs,TABS[i],tab==i,()->{tab=index;redraw();});
            b.setTextSize(13);b.setPadding(0,dp(6),0,dp(6));
        }
        int[] v=current.v;
        switch(tab){
            case 0 -> {
                LinearLayout rotate=row();
                button(rotate,"Rotate left",false,()->set(TURN,(v[TURN]+3)%4));
                button(rotate,"Rotate right",false,()->set(TURN,(v[TURN]+1)%4));
                LinearLayout flip=row();
                button(flip,"Flip X",(v[FLIP]&1)!=0,()->set(FLIP,v[FLIP]^1));
                button(flip,"Flip Y",(v[FLIP]&2)!=0,()->set(FLIP,v[FLIP]^2));
                root.addView(label("Crop ratio",ink,true));choices(RATIOS,RATIO);
                if(v[RATIO]==2){
                    slider("Width",WIDTH,1,100,"%");slider("Height",HEIGHT,1,100,"%");
                }
                slider("Zoom",ZOOM,100,500,"%");
                if(v[RATIO]!=0||v[ZOOM]>100){
                    slider("Horizontal position",PAN_X,0,100,"%");slider("Vertical position",PAN_Y,0,100,"%");
                }
            }
            case 1 -> {
                slider("Exposure",EV,-30,30," EV");slider("Brightness",LIGHT,-100,100,"");
                slider("Contrast",CONTRAST,-100,100,"");slider("Saturation",SAT,-100,100,"");
                if(advanced){slider("Hue",HUE,-180,180,"°");slider("Warmth",TEMP,-100,100,"");}
                if(advanced)slider("Vignette",VIGNETTE,0,100,"%");
            }
            case 2 -> choices(LOOKS,LOOK);
            case 3 -> {
                LinearLayout line=row();button(line,current.caption.isEmpty()?"Add text":"Edit text",false,this::caption);
                if(!current.caption.isEmpty()){
                    button(line,"Remove",false,()->update(new Edit(v,"",current.strokes)));
                    root.addView(label("Tap the photo to move the text.",muted,false));
                    palette(false);button(row(),"Bold",v[BOLD]==1,()->set(BOLD,1-v[BOLD]));
                    slider("Text size",FONT,2,40,"%");if(advanced){slider("Horizontal position",TX,0,100,"%");slider("Vertical position",TY,0,100,"%");}
                }
            }
            case 4 -> {
                root.addView(label("Draw on the photo with your finger or stylus.",muted,false));
                palette(true);slider("Brush size",-1,2,100,"");
                if(!current.strokes.isEmpty()){
                    LinearLayout line=row();
                    button(line,"Erase last",false,()->update(new Edit(v,current.caption,current.strokes.subList(0,current.strokes.size()-1))));
                    button(line,"Clear drawing",false,()->update(new Edit(v,current.caption,List.of())));
                }
            }
        }
    }

    // The live stroke is an overlay. No preview bitmap is mutated during touch input.
    private static final class InkPreview extends Drawable {
        final Path path=new Path();
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF photo;
        float[] xy=new float[256];
        int size,limit;
        InkPreview(RectF frame,int color,int width,int points){
            photo=frame;limit=points*2;
            paint.setColor(color);paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeJoin(Paint.Join.ROUND);paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(Math.max(1f,Math.min(frame.width(),frame.height())*width/1000f));
        }
        void add(float x,float y){
            if(size>=limit)return;
            x=Math.max(photo.left,Math.min(photo.right,x));y=Math.max(photo.top,Math.min(photo.bottom,y));
            if(size==0)path.moveTo(x,y);
            else{
                if(Math.hypot(x-photo.left-xy[size-2]*photo.width(),y-photo.top-xy[size-1]*photo.height())<1)return;
                path.lineTo(x,y);
            }
            if(size>=xy.length)xy=Arrays.copyOf(xy,size*2);
            xy[size++]=(x-photo.left)/photo.width();xy[size++]=(y-photo.top)/photo.height();
            invalidateSelf();
        }
        @Override public void draw(Canvas c){
            c.save();c.clipRect(photo);
            if(size==2)c.drawPoint(photo.left+xy[0]*photo.width(),photo.top+xy[1]*photo.height(),paint);
            else c.drawPath(path,paint);
            c.restore();
        }
        @Override public void setAlpha(int alpha){paint.setAlpha(alpha);}
        @Override public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    void attach(ImageView preview){
        preview.setOnTouchListener(new View.OnTouchListener(){
            InkPreview line;
            RectF photo;
            public boolean onTouch(View view,MotionEvent e){
                int action=e.getActionMasked();
                if(action==MotionEvent.ACTION_DOWN){
                    if((tab!=4&&(tab!=3||current.caption.isEmpty()))||preview.getDrawable()==null)return false;
                    photo=new RectF(preview.getDrawable().getBounds());
                    preview.getImageMatrix().mapRect(photo);
                    photo.offset(preview.getPaddingLeft(),preview.getPaddingTop());
                    if(!photo.contains(e.getX(),e.getY())){photo=null;return false;}
                    if(tab==4){
                        int left=MAX_POINTS;
                        for(Stroke s:current.strokes)left-=s.xy.length/2;
                        if(left<=0||current.strokes.size()>=MAX_STROKES){
                            Toast.makeText(a,"Drawing is full. Erase a stroke to continue.",Toast.LENGTH_SHORT).show();
                            photo=null;return false;
                        }
                        line=new InkPreview(photo,COLORS[brush],weight,left);
                        line.setBounds(0,0,view.getWidth(),view.getHeight());
                        preview.getOverlay().add(line);line.add(e.getX(),e.getY());
                    }
                    if(view.getParent()!=null)view.getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                }
                if(photo==null)return false;
                if(line!=null){
                    for(int i=0;i<e.getHistorySize();i++)line.add(e.getHistoricalX(i),e.getHistoricalY(i));
                    line.add(e.getX(),e.getY());
                }
                if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
                    if(view.getParent()!=null)view.getParent().requestDisallowInterceptTouchEvent(false);
                    if(line!=null)preview.getOverlay().remove(line);
                    if(action==MotionEvent.ACTION_UP&&line!=null){
                        ArrayList<Stroke> paths=new ArrayList<>(current.strokes);
                        paths.add(new Stroke(COLORS[brush],weight,Arrays.copyOf(line.xy,line.size)));
                        update(new Edit(current.v,current.caption,paths));
                    }else if(action==MotionEvent.ACTION_UP&&photo.contains(e.getX(),e.getY())){
                        int[] v=current.v.clone();
                        v[TX]=Math.round((e.getX()-photo.left)*100/photo.width());
                        v[TY]=Math.round((e.getY()-photo.top)*100/photo.height());
                        update(new Edit(v,current.caption,current.strokes));
                    }
                    line=null;photo=null;
                }
                return true;
            }
        });
    }
}
