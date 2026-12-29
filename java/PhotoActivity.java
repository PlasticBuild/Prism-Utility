// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.app.*;
import android.content.*;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.*;
import static android.view.ViewGroup.LayoutParams.*;

/** Preview and export share a render path. Source documents are always read-only. */
@SuppressWarnings("deprecation")
public final class PhotoActivity extends Activity {
    static final int EDIT=0, CONVERT=1, COMBINE=2, COMPRESS=3;
    static final String[] TITLES={"Photo Editor","Photo Converter","Combine Photos","Compress Photo"};
    static final int[] COLORS={0xff8051bb,0xff117e87,0xffb34e69,0xff356bb0};
    static final String[] KEYWORDS={
        "image crop flip rotate text draw brightness contrast color filter looks",
        "image file type jpg jpeg png webp lossless bmp tiff heic avif batch",
        "image merge collage join side by side stack vertically horizontal top bottom grid border gap",
        "image reduce size quality jpeg jpg webp"
    };
    static ToolHelp.Info help(int index){
        return switch(index){
            case EDIT -> new ToolHelp.Info("Crop, turn and adjust a photo, then add a look, text or freehand drawing. Save a separate copy.","Photo","Edited copy",25,28);
            case COMBINE -> new ToolHelp.Info("Arrange two to eight photos side by side, stacked or in a grid. Set the space and background between photos.","Photos","Collage",25,23);
            case COMPRESS -> new ToolHelp.Info("Export smaller JPEG or WebP copies by changing image quality. Select multiple photos to compress a batch.","Photos","Smaller files",25,5);
            default -> new ToolHelp.Info("Change a photo’s file type to JPEG, PNG, WebP, BMP or TIFF. You can convert up to eight at once.","Photo","New format",25,30);
        };
    }
    static Intent intent(Context c,int mode,Uri input){
        return new Intent(c,PhotoActivity.class).putExtra("mode",mode).setData(input);
    }
    static boolean accepts(String name,String mime){
        return mime.toLowerCase(Locale.ROOT).matches("image/(jpeg|jpg|pjpeg|png|gif|webp|avif|heif|heic|bmp|x-ms-bmp)")
                ||name.toLowerCase(Locale.ROOT).matches(".*[.](jpe?g|jpe|jfif|png|gif|webp|avif|heif|heic|bmp)");
    }

    private final ArrayList<Uri> sources=new ArrayList<>();
    private final Map<Uri,String> names=new HashMap<>();
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private volatile int generation;
    private volatile boolean closed;
    private int mode,format,layout,gap,selected,quality=92,background=Color.WHITE;
    private int bg,panel,soft,ink,muted,accent;
    private boolean saving,ready,advanced;
    private ImageView preview;
    private TextView status,save;
    private PhotoEditor editor;
    private ScrollView scroller;
    private final Runnable render=this::preview;

    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        advanced=state==null?getSharedPreferences("settings",0).getBoolean("advanced",false):state.getBoolean("advanced");
        mode=getIntent().getIntExtra("mode",EDIT);
        if(mode==EDIT)editor=new PhotoEditor(this,this::schedule);
        if(mode==COMBINE)format=1;
        if(mode==COMPRESS)quality=74;
        if(state!=null){
            format=state.getInt("format");layout=state.getInt("layout");gap=state.getInt("gap");
            selected=state.getInt("selected");quality=state.getInt("quality");background=state.getInt("background");
            ArrayList<Uri> saved=state.getParcelableArrayList("sources");
            if(saved!=null)sources.addAll(saved);
            if(editor!=null)editor.restore(state);
        }else if(getIntent().getData()!=null)sources.add(getIntent().getData());
        refresh();
        if(state==null&&sources.isEmpty())pick();
    }
    @Override protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);
        out.putBoolean("advanced",advanced);out.putInt("format",format);out.putInt("layout",layout);out.putInt("gap",gap);
        out.putInt("quality",quality);out.putInt("background",background);out.putInt("selected",selected);
        out.putParcelableArrayList("sources",new ArrayList<>(sources));
        if(editor!=null)editor.save(out);
    }
    @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);refresh();}
    @Override public void onBackPressed(){
        if(saving){Toast.makeText(this,"Finishing your export…",Toast.LENGTH_SHORT).show();return;}
        super.onBackPressed();
    }
    @Override protected void onDestroy(){
        closed=true;generation++;ui.removeCallbacksAndMessages(null);io.shutdownNow();super.onDestroy();
    }

    private void pick(){
        if(saving)return;
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,mode!=EDIT)
            .putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/jpeg","image/png","image/webp","image/heic",
                "image/heif","image/avif","image/gif","image/bmp","image/x-ms-bmp"})
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try{startActivityForResult(pick,91);}
        catch(ActivityNotFoundException ex){notifyUser("Open the Files app to choose photos.");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=91||result!=RESULT_OK||data==null)return;
        List<Uri> picked=new ArrayList<>();
        if(data.getClipData()!=null){
            ClipData files=data.getClipData();
            for(int n=0;n<Math.min(9,files.getItemCount());n++)picked.add(files.getItemAt(n).getUri());
        }else if(data.getData()!=null)picked.add(data.getData());
        addPhotos(picked);
    }
    void addPhotos(List<Uri> picked){
        if(saving)return;
        for(Uri uri:picked){
            if(uri==null||!"content".equals(uri.getScheme()))continue;
            if(mode==EDIT){
                sources.clear();editor=new PhotoEditor(this,this::schedule);
            }
            if(sources.size()==8){notifyUser("Use up to eight photos per export.");break;}
            try{getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
            catch(SecurityException ignored){}
            FileHistory.record(this,uri);sources.add(uri);
            if(mode==EDIT)break;
        }
        refresh();
    }
    private int dp(int value){return Math.round(getResources().getDisplayMetrics().density*value);}
    private GradientDrawable shape(int color,int radius){
        GradientDrawable s=new GradientDrawable();s.setColor(color);s.setCornerRadius(dp(radius));return s;
    }
    private LinearLayout box(boolean row){
        LinearLayout b=new LinearLayout(this);b.setOrientation(row?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        if(row)b.setGravity(Gravity.CENTER_VERTICAL);return b;
    }
    private LinearLayout.LayoutParams fill(){return new LinearLayout.LayoutParams(0,WRAP_CONTENT,1);}
    private void space(LinearLayout box,int gap){box.addView(new Space(this),dp(gap),dp(gap));}
    private TextView text(String title,int size,int color,boolean strong){
        TextView t=new TextView(this);t.setText(title);t.setTextColor(color);t.setTextSize(size);
        t.setTypeface(Typeface.create(Typeface.SANS_SERIF,strong?650:400,false));t.setIncludeFontPadding(false);
        return t;
    }
    private TextView button(String title,boolean strong,Runnable tap){
        TextView t=text(title,15,strong?Appearance.onAccent(accent):accent,true);
        t.setMinHeight(dp(46));t.setGravity(Gravity.CENTER);t.setPadding(dp(10),dp(9),dp(10),dp(9));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x329e96de),shape(strong?accent:soft,23),null));
        t.setOnClickListener(v->{if(!saving)tap.run();});return t;
    }
    private void notifyUser(String message){Toast.makeText(this,message,Toast.LENGTH_LONG).show();}
    private void label(LinearLayout box,String heading){
        TextView h=text(heading,17,ink,true);h.setPadding(dp(3),dp(16),dp(3),dp(8));h.setAccessibilityHeading(true);
        box.addView(h,MATCH_PARENT,WRAP_CONTENT);
    }
    private void choice(LinearLayout target,String title,String[] items,int index,IntConsumer action){
        LinearLayout r=box(true);r.setPadding(dp(13),dp(12),dp(13),dp(12));r.setMinimumHeight(dp(54));
        r.setBackground(shape(panel,16));r.addView(text(title,15,ink,true),fill());
        TextView val=text(items[index]+"  ›",15,accent,true);val.setGravity(Gravity.END);
        r.addView(val,fill());r.setOnClickListener(v->{
            if(saving)return;
            new AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(items,index,(d,i)->{
                d.dismiss();action.accept(i);refresh();
            }).setNegativeButton("Cancel",null).show();
        });
        target.addView(r,MATCH_PARENT,WRAP_CONTENT);space(target,7);
    }
    private void slider(LinearLayout dest,String title,int current,int limit,String suffix,IntConsumer value){
        TextView t=text(title+"  ·  "+current+suffix,14,ink,true);t.setPadding(dp(4),dp(6),0,0);dest.addView(t);
        SeekBar bar=new SeekBar(this);bar.setMax(limit);bar.setProgress(current);bar.setContentDescription(title);
        bar.setProgressTintList(ColorStateList.valueOf(accent));bar.setThumbTintList(ColorStateList.valueOf(accent));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar v){}
            public void onStopTrackingTouch(SeekBar v){}
            public void onProgressChanged(SeekBar v,int i,boolean user){
                if(user){t.setText(title+"  ·  "+i+suffix);value.accept(i);}
            }
        });
        dest.addView(bar,MATCH_PARENT,dp(46));
    }
    private void orderButton(LinearLayout row,String symbol,String desc,Runnable action){
        TextView b=button(symbol,false,action);b.setContentDescription(desc);b.setTextSize(19);
        space(row,5);row.addView(b,dp(44),dp(46));
    }
    private void sourceRows(LinearLayout controls){
        for(int i=0;i<sources.size();i++){
            int at=i;Uri u=sources.get(i);String stem="Photo "+(i+1);
            LinearLayout row=box(true);
            TextView name=text(names.getOrDefault(u,stem),14,mode!=COMBINE&&selected==i?accent:ink,true);
            name.setMaxLines(2);name.setEllipsize(TextUtils.TruncateAt.MIDDLE);name.setMinHeight(dp(48));
            name.setGravity(Gravity.CENTER_VERTICAL);row.addView(name,fill());
            if(!names.containsKey(u))io.execute(()->{
                String display=sourceName(u,stem);
                ui.post(()->{if(!closed){names.put(u,display);name.setText(display);}});
            });
            if(mode!=COMBINE)name.setOnClickListener(v->{if(!saving){selected=at;refresh();}});
            else {
                if(i>0)orderButton(row,"↑","Move "+stem+" earlier",()->{Collections.swap(sources,at,at-1);refresh();});
                if(i+1<sources.size())orderButton(row,"↓","Move "+stem+" later",()->{Collections.swap(sources,at,at+1);refresh();});
            }
            orderButton(row,"×","Remove "+stem,()->{sources.remove(at);selected=Math.max(0,Math.min(selected,sources.size()-1));refresh();});
            controls.addView(row,MATCH_PARENT,WRAP_CONTENT);space(controls,5);
        }
        if(sources.size()<8)controls.addView(button(sources.isEmpty()?"Choose photos":mode==EDIT?"Replace photo":"＋  Add photos",false,this::pick),MATCH_PARENT,WRAP_CONTENT);
    }
    private void backgroundPicker(LinearLayout controls){
        int[] colors={Color.WHITE,Color.BLACK,0xff22242c,0xffffd8bc,0xffa8dfd1,0xffa9caff,accent};
        String[] labels={"White","Black","Charcoal","Peach","Mint","Sky","Accent"};
        LinearLayout row=box(true);
        for(int i=0;i<colors.length;i++){
            int c=colors[i];FrameLayout item=new FrameLayout(this);
            item.setContentDescription(labels[i]);item.setSelected(background==c);
            TextView swatch=text(background==c?"✓":"",18,Appearance.onAccent(c),true);swatch.setGravity(Gravity.CENTER);
            GradientDrawable dot=shape(c,18);dot.setStroke(dp(1),Appearance.mix(c,ink,.25f));swatch.setBackground(dot);
            item.addView(swatch,new FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER));
            item.setOnClickListener(v->{if(!saving){background=c;refresh();}});
            row.addView(item,new LinearLayout.LayoutParams(0,dp(46),1));
        }
        controls.addView(row);
    }
    void refresh(){
        int oldScroll=scroller==null?0:scroller.getScrollY();
        boolean light=Appearance.light(this),black=Appearance.theme(this).equals("AMOLED");
        accent=Appearance.accent(this,light);
        bg=light?0xfff6f5fb:black?Color.BLACK:0xff1c1c20;
        panel=light?Color.WHITE:black?0xff151517:0xff2b2b30;
        soft=light?0xffe9e6f8:0xff393841;ink=light?0xff222130:0xfff4f3f8;muted=light?0xff625e71:0xffb7b6c2;
        Configuration cfg=getResources().getConfiguration();
        boolean wide=cfg.screenWidthDp>=Math.max(720,Math.round(635*cfg.fontScale));
        LinearLayout root=box(false);root.setBackgroundColor(bg);setContentView(root);
        int bars=WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS|WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
        if(getWindow().getInsetsController()!=null)getWindow().getInsetsController().setSystemBarsAppearance(light?bars:0,bars);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            Insets z=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            int edge=Math.max(dp(14),(v.getWidth()-dp(wide?1540:780))/2);
            v.setPadding(Math.max(z.left,edge),z.top,Math.max(z.right,edge),z.bottom);return insets;
        });root.requestApplyInsets();
        LinearLayout head=box(true);head.setPadding(0,dp(8),0,dp(8));
        TextView back=button("‹",false,this::onBackPressed);back.setTextSize(22);back.setContentDescription("Back");
        head.addView(back,dp(46),dp(46));space(head,12);
        TextView heading=text(TITLES[mode],22,ink,true);heading.setAccessibilityHeading(true);head.addView(heading,fill());
        if(mode==EDIT){
            TextView details=button(advanced?"Advanced":"Basic",false,()->{advanced=!advanced;refresh();});
            details.setContentDescription("Switch editing mode");details.setTextSize(13);head.addView(details);
        }
        root.addView(head,MATCH_PARENT,WRAP_CONTENT);
        LinearLayout stage=box(wide);
        root.addView(stage,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        LinearLayout display=box(false);
        preview=new ImageView(this);preview.setContentDescription("Photo preview");
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);preview.setBackground(shape(panel,18));preview.setClipToOutline(true);
        if(editor!=null){editor.advanced=advanced;editor.attach(preview);}
        int height=dp(Math.min(335,Math.max(86,cfg.screenHeightDp/3)));
        if(wide)display.addView(preview,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        else display.addView(preview,MATCH_PARENT,height);
        status=text("",13,muted,false);status.setGravity(Gravity.CENTER);status.setPadding(0,dp(6),0,dp(6));
        status.setMaxLines(3);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        display.addView(status,MATCH_PARENT,WRAP_CONTENT);
        if(wide)stage.addView(display,new LinearLayout.LayoutParams(0,MATCH_PARENT,cfg.screenWidthDp>=1150?1.75f:1.22f));
        else stage.addView(display,MATCH_PARENT,WRAP_CONTENT);
        space(stage,wide?20:2);
        scroller=new ScrollView(this);scroller.setFillViewport(false);
        if(wide)stage.addView(scroller,new LinearLayout.LayoutParams(0,MATCH_PARENT,1));
        else stage.addView(scroller,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        LinearLayout controls=box(false);scroller.addView(controls,MATCH_PARENT,WRAP_CONTENT);
        if(editor!=null&&!sources.isEmpty())controls.addView(editor.controls(),MATCH_PARENT,WRAP_CONTENT);
        if(mode==COMBINE){
            choice(controls,"Layout",PhotoEngine.LAYOUTS,layout,i->layout=i);
            slider(controls,"Spacing",gap,512," px",i->{gap=i;schedule();});
            backgroundPicker(controls);
        }
        if(!sources.isEmpty()){
            label(controls,"Save a copy");
            if(mode==COMPRESS)choice(controls,"File type",new String[]{"JPEG","WebP"},format==0?0:1,i->format=i==0?0:2);
            else choice(controls,"File type",PhotoEngine.FORMATS,format,i->format=i);
            if(format==0||format==2)slider(controls,"Quality",quality,100,"%",i->quality=i);
            if(mode!=COMBINE&&(format==0||format>=4)){
                controls.addView(text("Fill transparent areas",14,muted,false));backgroundPicker(controls);
            }
        }
        if(!sources.isEmpty())label(controls,mode==COMBINE?"Photo order":"Source"+(sources.size()>1?"s  ·  Tap a name to preview":""));
        sourceRows(controls);
        space(controls,10);controls.addView(text("Still images only. Animated files use the first frame. Metadata is removed. Very large photos may be scaled down to fit memory.",13,muted,false));
        space(controls,14);
        space(root,7);
        save=button(mode!=COMBINE&&sources.size()>1?"Save "+sources.size()+" photos":"Save photo",true,this::export);
        root.addView(save,MATCH_PARENT,WRAP_CONTENT);space(root,8);
        if(oldScroll>0){ScrollView scroll=scroller;scroll.post(()->scroll.scrollTo(0,oldScroll));}
        schedule();
    }
    private void enableSave(){
        boolean enabled=ready&&!saving&&(mode!=COMBINE||sources.size()>1);
        save.setEnabled(enabled);save.setAlpha(enabled?1:.55f);
    }
    private void schedule(){
        generation++;ui.removeCallbacks(render);ready=false;enableSave();
        if(sources.isEmpty()){
            status.setText(mode==COMBINE?"Choose two to eight photos":"Choose a photo to get started");
            return;
        }
        if(saving){status.setText("Saving…");return;}
        if(preview.getDrawable()==null)status.setText("Preparing preview…");
        ui.postDelayed(render,70);
    }
    private record Render(List<Uri> photos,int layout,int gap,int background,PhotoEditor.Edit edits) {
        Bitmap render(Context ctx,int edge) throws IOException {
            Bitmap source=PhotoEngine.render(ctx,photos,layout,gap,background,edge);
            try{return edits==null?source:edits.apply(source);}
            catch(RuntimeException|OutOfMemoryError e){source.recycle();throw e;}
        }
    }
    private Render snapshot(int index){
        return new Render(mode==COMBINE?List.copyOf(sources):List.of(sources.get(index)),layout,gap,background,
                editor==null?null:editor.snapshot());
    }
    private String error(Throwable e){
        return e instanceof OutOfMemoryError?"Not enough memory. Try a smaller photo."
            :e instanceof IOException&&e.getMessage()!=null?e.getMessage():"Unable to process this photo. Check its format and folder access.";
    }
    private void preview(){
        int revision=generation;
        Render plan=snapshot(selected);
        io.execute(()->{
            if(closed||generation!=revision)return;
            try{
                Bitmap b=plan.render(this,1200);
                ui.post(()->{
                    if(closed||generation!=revision){b.recycle();return;}
                    preview.setImageBitmap(b);
                    preview.setBackground(shape(mode!=COMBINE&&(format==0||format>=4)?background:panel,18));
                    ready=true;enableSave();
                    status.setText(mode==COMBINE&&sources.size()==1?"Add another photo to combine":
                        (mode==COMBINE?sources.size()+" photos  ·  "+PhotoEngine.LAYOUTS[layout]
                            :sources.size()>1?"Preview "+(selected+1)+" of "+sources.size():"Preview")
                        +"   ·   "+PhotoEngine.FORMATS[format]);
                });
            }catch(Exception|OutOfMemoryError e){
                ui.post(()->{if(!closed&&revision==generation){
                    preview.setImageDrawable(null);status.setText(error(e));ready=false;enableSave();
                }});
            }
        });
    }
    private String sourceName(Uri u,String fallback){
        try{
            String name=FileHistory.describe(this,u).optString("name",fallback);
            return name.substring(name.lastIndexOf('/')+1);
        }catch(Exception ignored){return fallback;}
    }
    private void export(){
        if(saving||!ready||closed)return;
        saving=true;enableSave();status.setText("Saving…");
        generation++;
        int type=format,q=quality,count=mode==COMBINE?1:sources.size();
        String tree=getSharedPreferences("settings",0).getString("tree","");
        List<Render> plans=new ArrayList<>();
        for(int i=0;i<count;i++)plans.add(snapshot(i));
        io.execute(()->{
            int success=0;String failure="",details="";
            for(Render plan:plans){
                if(closed)return;
                File file=null;Bitmap b=null;
                try{
                    file=File.createTempFile("photo-",".part",getCacheDir());
                    b=plan.render(this,0);
                    PhotoEngine.write(b,file,type,q,plan.background);
                    String size=b.getWidth()+" × "+b.getHeight();
                    b.recycle();b=null;
                    String stem=mode==COMBINE?"Prism collage":sourceName(plan.photos.get(0),"Photo").replaceFirst("[.][^.]+$","");
                    if(stem.length()>55)stem=stem.substring(0,55);
                    String name=stem+(mode==EDIT?" edited":mode==COMPRESS?" compressed":mode==COMBINE?"":" converted")+"."+PhotoEngine.extension(type);
                    LibraryView.save(this,file,name,PhotoEngine.mime(type),tree,TITLES[mode]+"  ·  "+size,()->closed);
                    success++;details=size+"  ·  "+android.text.format.Formatter.formatShortFileSize(this,file.length());
                }catch(Exception|OutOfMemoryError e){failure=error(e);}
                finally{if(b!=null)b.recycle();if(file!=null)file.delete();}
            }
            String message=success==count?(count==1?"Saved copy  ·  "+details:"Saved "+success+" photos")+
                    "\nFiles → Exports":(count>1?"Saved "+success+" of "+count+". ":"")+failure;
            ui.post(()->{
                if(closed)return;
                saving=false;if(!ready)schedule();else enableSave();
                status.setText(message);notifyUser(message);
            });
        });
    }
}
