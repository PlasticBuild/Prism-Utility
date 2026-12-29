// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.app.*;
import android.content.*;
import android.content.res.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.*;

import static android.view.ViewGroup.LayoutParams.*;
import static com.plasticbuild.prism.ArchiveUiStorage.Source;

/** The foreground archive screen retains inputs, selections and active work during window resizes. */
@SuppressWarnings("deprecation")
public final class ArchiveActivity extends Activity {
    private static final int FILES=701, FOLDER=702, DEST=703;
    private static final String[] FORMATS={"ZIP","7z","TAR","TAR.GZ","TAR.BZ2","TAR.XZ","TAR.ZST","TAR.LZ4","GZ","BZ2","XZ","ZST","LZ4"};
    private static final String[] METHODS={"LZMA2","LZMA","Deflate","BZip2"};
    private static final String[] DICTIONARIES={"Auto","256 KiB","512 KiB","1 MiB","2 MiB","4 MiB","8 MiB"};
    private static final int[] DICT_KIB={0,256,512,1024,2048,4096,8192};
    private int method,dictionary;
    private static final String[] LEVELS={"Store","Fastest","Fast","Normal","Maximum","Ultra"};
    private static final int[] LEVEL_VALUES={0,1,3,5,7,9};
    private static final String[] MIME={"application/zip","application/x-7z-compressed","application/x-tar","application/gzip",
        "application/x-bzip2","application/x-xz","application/zstd","application/x-lz4","application/gzip",
        "application/x-bzip2","application/x-xz","application/zstd","application/x-lz4"};
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private volatile boolean closed,cancelled;
    private volatile Thread worker;
    private long lastUpdate,lastSpaceCheck;
    private boolean extract,busy,advanced,verify,customName,indexed;
    private final List<Source> sources=new ArrayList<>();
    private List<ArchiveEngine.Entry> entries=List.of();
    private final Set<String> selected=new HashSet<>();
    private String filename="Archive",password="",destination="",notice="",stage="";
    private int format,level=3,percent=-1;
    private int bg,panel,soft,ink,muted,accent;
    private boolean wide;
    private TextView status,action,count;
    private ProgressBar bar;
    private ScrollView settings;
    private ListView rows;
    private int first;
    private boolean showPassword;

    static Intent intent(Main a,boolean extract,Uri initial){
        return new Intent(a,ArchiveActivity.class).putExtra("extract",extract).setData(initial);
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        extract=getIntent().getBooleanExtra("extract",false);
        var prefs=getSharedPreferences("settings",0);
        advanced=prefs.getBoolean("advanced",false);destination=prefs.getString("tree","");
        if(state!=null){
            advanced=state.getBoolean("advanced");destination=state.getString("tree","");
            method=state.getInt("method");dictionary=state.getInt("dictionary");
            level=state.getInt("level",3);format=state.getInt("format");verify=state.getBoolean("verify");
            filename=state.getString("filename","Archive");customName=state.getBoolean("custom");
            List<Uri> uris=state.getParcelableArrayList("sources");
            boolean[] dirs=state.getBooleanArray("dirs");
            if(uris!=null&&dirs!=null){add(uris,dirs);return;}
        }
        Uri initial=getIntent().getData();
        if(initial!=null)add(List.of(initial),new boolean[]{false});else draw();
    }
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);
        b.putInt("method",method);b.putInt("dictionary",dictionary);
        b.putBoolean("advanced",advanced);b.putBoolean("verify",verify);b.putInt("level",level);b.putInt("format",format);
        b.putString("tree",destination);b.putString("filename",filename);b.putBoolean("custom",customName);
        // Keep binder transactions small. Never persist passwords.
        if(sources.size()<=200){
            var uris=new ArrayList<Uri>();boolean[] dirs=new boolean[sources.size()];
            for(Source s:sources){dirs[uris.size()]=s.folder();uris.add(s.uri());}
            b.putParcelableArrayList("sources",uris);b.putBooleanArray("dirs",dirs);
        }
    }
    @Override public void onConfigurationChanged(Configuration cfg){super.onConfigurationChanged(cfg);draw();}
    @Override protected void onDestroy(){closed=true;cancel();io.shutdownNow();ui.removeCallbacksAndMessages(null);super.onDestroy();}
    @Override public void onBackPressed(){
        if(!busy){super.onBackPressed();return;}
        new AlertDialog.Builder(this).setTitle("Cancel this task?")
            .setMessage("Prism will discard the unfinished output.")
            .setNegativeButton("Keep working",null).setPositiveButton("Cancel task",(d,i)->cancel()).show();
    }
    private void cancel(){
        cancelled=true;Thread t=worker;if(t!=null)t.interrupt();
        if(!closed&&status!=null)status.setText("Cancelling…");
    }
    private void pick(int kind){
        Intent request=new Intent(kind==FILES?Intent.ACTION_OPEN_DOCUMENT:Intent.ACTION_OPEN_DOCUMENT_TREE);
        if(kind==FILES)request.setType("*/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE,!extract);
        request.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        if(kind==DEST)request.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try{startActivityForResult(request,kind);}
        catch(ActivityNotFoundException e){message("Install or enable the Android file picker.");}
    }
    private void keep(Uri uri,boolean writable){
        try{getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION|
                (writable?Intent.FLAG_GRANT_WRITE_URI_PERMISSION:0));}catch(SecurityException ignored){}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK||data==null||busy)return;
        if(request==DEST&&data.getData()!=null){
            Uri tree=data.getData();keep(tree,true);destination=tree.toString();notice="";draw();return;
        }
        if(request!=FILES&&request!=FOLDER)return;
        var uris=new ArrayList<Uri>();
        if(data.getClipData()!=null){
            ClipData clip=data.getClipData();
            for(int i=0;i<clip.getItemCount();i++)uris.add(clip.getItemAt(i).getUri());
        }else if(data.getData()!=null)uris.add(data.getData());
        uris.removeIf(u->u==null||!"content".equals(u.getScheme()));
        if(uris.isEmpty())return;
        if(uris.size()+sources.size()>20000){message("Select fewer than 20,000 items.");return;}
        for(Uri u:uris)keep(u,false);
        boolean[] dirs=new boolean[uris.size()];Arrays.fill(dirs,request==FOLDER);add(uris,dirs);
    }
    private void add(List<Uri> uris,boolean[] dirs){
        if(uris.isEmpty()){draw();return;}
        if(extract&&!sources.isEmpty()){sources.clear();password="";customName=false;}
        indexed=false;entries=List.of();selected.clear();first=0;
        work("Reading selection…",()->{
            var added=new ArrayList<Source>();
            for(int i=0;i<uris.size();i++){
                check();Uri u=uris.get(i);
                if(!"content".equals(u.getScheme()))throw new IOException("Choose a file in the Android file picker.");
                added.add(ArchiveUiStorage.describe(this,u,dirs[i]));if(extract)break;
            }
            return ()->{
                var seen=new HashSet<Uri>();
                for(Source s:sources)seen.add(s.uri());
                for(Source s:added)if(seen.add(s.uri())){
                    sources.add(s);if(!s.folder())FileHistory.record(this,s.uri());
                }
                suggestName();
                if(extract)preview();
            };
        });
    }
    private void suggestName(){
        if(customName)return;
        filename="Archive";
        if(sources.size()!=1)return;
        Source src=sources.get(0);
        String stem=src.name();
        if(!src.folder()&&(extract||!single())){
            String ext=extract?"(?i)(?:\\.tar)?\\.[^.]+$":"\\.[^.]+$";
            stem=stem.replaceFirst(ext,"");
        }
        if(!stem.isBlank()&&!stem.startsWith("."))filename=stem.substring(0,Math.min(stem.length(),100));
    }

    private void check()throws IOException{
        if(closed||cancelled||Thread.currentThread().isInterrupted())throw new InterruptedIOException("Cancelled");
    }
    private void progress(String name,long done,long total)throws IOException{
        check();long now=SystemClock.elapsedRealtime();
        if(now-lastUpdate<130)return;
        if(now-lastSpaceCheck>800){
            ArchiveUiStorage.requireSpace(getCacheDir(),0);lastSpaceCheck=now;
        }
        lastUpdate=now;
        int progress=total<=0?-1:(int)Math.min(100,Math.max(0,100d*done/total));
        ui.post(()->{
            if(closed||cancelled||!busy)return;
            if(name!=null&&!name.isBlank())stage=name;
            percent=progress;showProgress();
        });
    }
    private void showProgress(){
        bar.setIndeterminate(percent<0);if(percent>=0)bar.setProgress(percent);
        status.setText(stage+(percent<0?"":"  ·  "+percent+"%"));
    }
    private void work(String title,Callable<Runnable> task){
        if(busy||closed)return;
        busy=true;cancelled=false;stage=title;notice="";percent=-1;lastUpdate=0;
        var keyboard=getSystemService(android.view.inputmethod.InputMethodManager.class);
        if(keyboard!=null&&getCurrentFocus()!=null)keyboard.hideSoftInputFromWindow(getCurrentFocus().getWindowToken(),0);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);draw();
        io.execute(()->{
            worker=Thread.currentThread();
            Runnable finish;
            try{check();finish=task.call();}
            catch(Exception|OutOfMemoryError|LinkageError e){
                String reason=cancelled?"Cancelled. Your originals are unchanged.":
                    e instanceof OutOfMemoryError?"Not enough memory. Try a smaller archive or lower compression level.":
                    e instanceof SecurityException?"Folder access changed. Choose the files and destination again.":
                    e instanceof IOException&&e.getMessage()!=null?e.getMessage():"Could not process the archive. Check the format, password and available space.";
                finish=()->notice=reason;
            }finally{worker=null;Thread.interrupted();}
            Runnable result=finish;
            ui.post(()->{
                if(closed)return;
                busy=false;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                result.run();if(!busy)draw();
            });
        });
    }
    private void preview(){
        if(sources.isEmpty())return;
        Source src=sources.get(0);String pwd=password;
        work("Reading archive…",()->{
            try(var storage=new ArchiveUiStorage(this,this::progress)){
                File archive=storage.singleFile(storage.stage(List.of(src)));
                List<ArchiveEngine.Entry> listing=ArchiveEngine.list(archive,pwd,this::progress);
                if(listing.isEmpty())throw new IOException("This archive is empty.");
                var files=new ArrayList<>(listing);
                files.sort(Comparator.comparing(ArchiveEngine.Entry::name,String.CASE_INSENSITIVE_ORDER));
                check();
                return ()->{
                    entries=files;selected.clear();
                    for(var item:entries)selected.add(item.name());
                    indexed=true;first=0;
                    if(entries.stream().allMatch(ArchiveEngine.Entry::directory))notice="Choose a destination folder to extract empty folders.";
                };
            }
        });
    }
    private boolean single(){return format>=8;}
    private boolean passwordAllowed(){return extract||format<2;}
    private String extension(){return FORMATS[format].toLowerCase(Locale.ROOT);}
    private void execute(){
        if(sources.isEmpty()){pick(FILES);return;}
        if(extract&&!indexed){preview();return;}
        if(extract&&destination.isEmpty()&&entries.stream().noneMatch(e->!e.directory()&&selected.contains(e.name()))){
            message("Choose a folder to preserve empty folders.");pick(DEST);return;
        }
        if(!extract&&single()&&(sources.size()!=1||sources.get(0).folder())){
            message("Choose one file or use a TAR format to combine multiple items.");return;
        }
        String name=filename.trim();
        if(!extract&&name.toLowerCase(Locale.ROOT).endsWith("."+extension()))name=name.substring(0,name.length()-extension().length()-1);
        try{ArchiveUiStorage.component(name);}
        catch(IOException e){message(e.getMessage());return;}
        if(name.length()>150){message("Choose a shorter name.");return;}
        if(!extract&&passwordAllowed()&&!password.isEmpty()&&!showPassword){
            var confirm=input("Confirm password","",true,s->{});
            var pad=box(false);pad.setPadding(dp(20),dp(10),dp(20),0);pad.addView(confirm,MATCH_PARENT,WRAP_CONTENT);
            var dlg=new AlertDialog.Builder(this).setTitle("Confirm password").setView(pad)
                 .setNegativeButton("Cancel",null).setPositiveButton("Create archive",null).show();
            final String valid=name;
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                if(!password.contentEquals(confirm.getText())){confirm.setError("Passwords must match.");return;}
                dlg.dismiss();export(valid);
            });
        }else export(name);
    }
    private void export(String name){
        List<Source> inputs=List.copyOf(sources);
        String tree=destination,ext=extension(),pwd=passwordAllowed()?password:"";
        Set<String> chosen=selected.size()==entries.size()?null:Set.copyOf(selected);
        List<ArchiveEngine.Entry> listing=entries;
        int strength=format==2?0:LEVEL_VALUES[level],type=format;
        boolean test=advanced&&verify;
        String codec=METHODS[advanced?method:0];
        int dict=advanced&&method<2?DICT_KIB[dictionary]:0;
        work(extract?"Preparing to extract…":"Preparing archive…",()->{
            try(var storage=new ArchiveUiStorage(this,this::progress)){
                File staged=storage.stage(inputs);
                if(extract){
                    File out=storage.dir("contents");
                    long need=0;
                    for(var entry:listing)if(chosen==null||chosen.contains(entry.name())){
                        if(entry.size()>Long.MAX_VALUE-need)throw new IOException("This archive is too large.");
                        need+=Math.max(0,entry.size());
                    }
                    ArchiveUiStorage.requireSpace(out,need);
                    ArchiveEngine.extract(storage.singleFile(staged),out,chosen,pwd,this::progress);
                    check();
                    var result=storage.publish(out,name,tree);
                    return ()->notice="Extracted "+result.count()+(result.count()==1?" file":" files")+" to "+result.name()+"/";
                }
                File archive=new File(storage.dir("output"),name+"."+ext);
                ArchiveEngine.compress(staged,archive,ext,strength,pwd,codec,dict,this::progress);
                check();
                if(test)ArchiveEngine.test(archive,pwd,this::progress);
                progress("Saving "+archive.getName(),0,0);
                Uri saved=LibraryView.save(this,archive,archive.getName(),MIME[type],tree,"Compress files",()->cancelled||closed);
                String label=ArchiveUiStorage.describe(this,saved,false).name();
                String size=size(archive.length());
                return ()->notice=(test?"Verified and saved ":"Saved ")+label+"  ·  "+size+"\nFiles → Exports";
            }
        });
    }

    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private String size(long n){return android.text.format.Formatter.formatShortFileSize(this,n);}
    private LinearLayout box(boolean row){
        LinearLayout b=new LinearLayout(this);b.setOrientation(row?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        if(row)b.setGravity(Gravity.CENTER_VERTICAL);return b;
    }
    private LinearLayout.LayoutParams fill(){return new LinearLayout.LayoutParams(0,WRAP_CONTENT,1);}
    private void space(LinearLayout b,int n){b.addView(new Space(this),dp(n),dp(n));}
    private GradientDrawable round(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    private TextView text(String title,int sp,int color,boolean bold){
        TextView t=new TextView(this);t.setText(title);t.setTextColor(color);t.setTextSize(sp);
        t.setTypeface(Typeface.create(Typeface.SANS_SERIF,bold?650:400,false));t.setIncludeFontPadding(false);return t;
    }
    private TextView button(String title,boolean primary,Runnable fn){
        TextView b=text(title,15,primary?Appearance.onAccent(accent):accent,true);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x336d69c7),round(primary?accent:soft,24),null));
        b.setGravity(Gravity.CENTER);b.setMinHeight(dp(48));b.setPadding(dp(10),dp(8),dp(10),dp(8));
        b.setOnClickListener(v->fn.run());return b;
    }
    private void heading(LinearLayout parent,String title){
        TextView h=text(title,17,ink,true);
        h.setAccessibilityHeading(true);h.setPadding(dp(2),dp(14),0,dp(9));parent.addView(h);
    }
    private void caption(LinearLayout parent,String label){
        TextView t=text(label,14,muted,false);t.setPadding(dp(2),dp(4),dp(2),dp(9));parent.addView(t);
    }
    private void option(LinearLayout parent,String title,String current,Runnable fn){
        LinearLayout row=box(true);row.setMinimumHeight(dp(54));row.setPadding(dp(14),dp(10),dp(14),dp(10));
        row.setBackground(round(panel,16));row.addView(text(title,15,ink,true),fill());
        TextView value=text(current,15,accent,true);
        value.setGravity(Gravity.END);value.setMaxLines(2);value.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        row.addView(value,fill());space(row,6);row.addView(new Glyph(this,14,accent),dp(17),dp(17));
        row.setContentDescription(title);row.setStateDescription(current);row.setOnClickListener(v->fn.run());
        parent.addView(row,MATCH_PARENT,WRAP_CONTENT);space(parent,6);
    }
    private void options(LinearLayout parent,String title,String[] values,int current,IntConsumer select){
        option(parent,title,values[current],()->new AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(values,current,(d,i)->{d.dismiss();select.accept(i);notice="";draw();})
            .setNegativeButton("Cancel",null).show());
    }
    private EditText input(String title,String value,boolean secret,Consumer<String> changed){
        EditText field=new EditText(this);
        field.setSingleLine();field.setMinHeight(dp(50));field.setTextSize(16);field.setTextColor(ink);field.setHintTextColor(muted);
        field.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        field.setHint(title);field.setContentDescription(title);field.setBackground(round(panel,16));
        field.setPadding(dp(14),dp(10),dp(14),dp(10));field.setSaveEnabled(false);field.setText(value);
        field.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable s){changed.accept(s.toString());}
        });return field;
    }
    private void draw(){
        int scroll=settings==null?0:settings.getScrollY();
        if(rows!=null)first=rows.getFirstVisiblePosition();
        boolean light=Appearance.light(this),black=Appearance.theme(this).equals("AMOLED");
        accent=Appearance.accent(this,light);
        bg=light?0xfff6f5fb:black?Color.BLACK:0xff1c1c20;
        panel=light?Color.WHITE:black?0xff151517:0xff2b2b30;
        soft=light?0xffe9e6f8:0xff393841;ink=light?0xff222130:0xfff4f3f8;muted=light?0xff625e71:0xffb7b6c2;
        Configuration cfg=getResources().getConfiguration();
        wide=cfg.screenWidthDp>=Math.max(720,Math.round(630*cfg.fontScale));
        LinearLayout root=box(false);root.setBackgroundColor(bg);setContentView(root);
        root.setFocusableInTouchMode(true);root.requestFocus();
        int bars=WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS|WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
        if(getWindow().getInsetsController()!=null)getWindow().getInsetsController().setSystemBarsAppearance(light?bars:0,bars);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            Insets z=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            int edge=Math.max(dp(14),(v.getWidth()-dp(wide?1350:760))/2);
            v.setPadding(Math.max(z.left,edge),z.top,Math.max(z.right,edge),z.bottom);return insets;
        });root.requestApplyInsets();
        LinearLayout header=box(true);header.setPadding(0,dp(7),0,dp(5));
        TextView back=button("‹",false,this::onBackPressed);back.setTextSize(23);back.setContentDescription("Back");
        header.addView(back,dp(48),dp(48));space(header,10);
        TextView title=text(extract?"Extract files":"Compress files",22,ink,true);
        title.setAccessibilityHeading(true);header.addView(title,fill());
        if(!extract&&!busy){
            TextView mode=button(advanced?"Advanced":"Basic",false,()->{advanced=!advanced;draw();});
            mode.setContentDescription("Switch editing mode");mode.setTextSize(13);header.addView(mode);
        }
        root.addView(header,MATCH_PARENT,WRAP_CONTENT);
        rows=null;action=null;
        status=text(notice,14,muted,false);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setGravity(Gravity.CENTER);status.setPadding(dp(5),dp(7),dp(5),dp(9));
        if(busy){
            LinearLayout progress=box(false);progress.setGravity(Gravity.CENTER);
            bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
            bar.setProgressTintList(ColorStateList.valueOf(accent));
            bar.setIndeterminateTintList(ColorStateList.valueOf(accent));bar.setMax(100);
            progress.addView(bar,MATCH_PARENT,dp(12));space(progress,8);
            status.setMaxLines(3);status.setEllipsize(TextUtils.TruncateAt.END);progress.addView(status,MATCH_PARENT,WRAP_CONTENT);
            showProgress();root.addView(progress,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
            root.addView(button("Cancel task",false,this::cancel),MATCH_PARENT,WRAP_CONTENT);space(root,10);
            return;
        }
        LinearLayout stage=box(wide);
        root.addView(stage,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        settings=new ScrollView(this);
        settings.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_INSET);
        settings.setPadding(0,0,dp(5),dp(8));
        LinearLayout options=box(false);settings.addView(options,MATCH_PARENT,WRAP_CONTENT);
        if(wide){
            LinearLayout side=box(false);
            ScrollView scrollLeft=new ScrollView(this);scrollLeft.addView(side,MATCH_PARENT,WRAP_CONTENT);
            stage.addView(scrollLeft,new LinearLayout.LayoutParams(0,MATCH_PARENT,cfg.screenWidthDp>=1090?1.35f:1f));
            sourceControls(side);
            space(stage,20);stage.addView(settings,new LinearLayout.LayoutParams(0,MATCH_PARENT,1));
        }else{
            stage.addView(settings,MATCH_PARENT,MATCH_PARENT);
            sourceControls(options);
        }
        if(!extract)compressionOptions(options);
        outputOptions(options);
        space(options,8);
        if(scroll>0){ScrollView view=settings;view.post(()->view.scrollTo(0,scroll));}
        status.setMaxLines(3);status.setEllipsize(TextUtils.TruncateAt.END);
        status.setVisibility(notice.isEmpty()?View.GONE:View.VISIBLE);
        root.addView(status,MATCH_PARENT,WRAP_CONTENT);space(root,6);
        action=button(!extract?"Create archive":sources.isEmpty()?"Choose archive":indexed?"Extract files":"Read contents",true,this::execute);
        action.setContentDescription("Run archive task");root.addView(action,MATCH_PARENT,WRAP_CONTENT);
        space(root,8);updateSelection();
    }
    private void message(String s){notice=s;status.setText(s);status.setVisibility(View.VISIBLE);}
    private void sourceControls(LinearLayout parent){
        heading(parent,extract?"Archive":"Files and folders");
        if(extract){
            if(sources.isEmpty())caption(parent,"Choose an archive to inspect its contents and select files to extract. ZIP, 7z, RAR, TAR and other common formats are supported.");
            else option(parent,"Change archive",sources.get(0).name(),()->pick(FILES));
            if(!sources.isEmpty())passwordField(parent);
        }else{
            LinearLayout add=box(true);
            add.addView(button("Add files",false,()->pick(FILES)),fill());space(add,8);
            add.addView(button("Add folder",false,()->pick(FOLDER)),fill());parent.addView(add,MATCH_PARENT,WRAP_CONTENT);
            if(sources.isEmpty())caption(parent,"Select files or whole folders. Originals stay in place.");
        }
        count=null;
        int n=extract?entries.size():sources.size();
        if(n==0)return;
        space(parent,8);
        LinearLayout summary=box(true);
        count=text("",14,muted,true);summary.addView(count,fill());
        if(extract){
            summary.addView(button("All",false,()->{
                for(var e:entries)selected.add(e.name());selectionChanged();
            }),dp(65),WRAP_CONTENT);space(summary,6);
            summary.addView(button("None",false,()->{selected.clear();selectionChanged();}),dp(75),WRAP_CONTENT);
        }else{
            long total=0;boolean unknown=false;
            for(Source s:sources)if(s.size()<0||s.folder())unknown=true;else total+=s.size();
            count.setText(n+(n==1?" item":" items")+(unknown?"":"  ·  "+size(total)));count.setMinHeight(dp(34));
            count.setGravity(Gravity.CENTER_VERTICAL);
        }
        parent.addView(summary,MATCH_PARENT,WRAP_CONTENT);space(parent,6);
        rows=new ListView(this);rows.setDivider(null);rows.setDividerHeight(0);rows.setBackground(round(panel,16));
        rows.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);rows.setClipToOutline(true);rows.setItemsCanFocus(true);rows.setScrollbarFadingEnabled(false);
        rows.setAdapter(new Contents());rows.setSelection(Math.min(n-1,first));
        rows.setOnTouchListener((v,e)->{
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN&&
                    (v.canScrollVertically(1)||v.canScrollVertically(-1)))v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        int unit=dp(Math.round(60*Math.max(1f,getResources().getConfiguration().fontScale)));
        int max=dp(Math.max(130,Math.round(getResources().getConfiguration().screenHeightDp*(wide?.52f:.34f))));
        parent.addView(rows,MATCH_PARENT,Math.min(unit*n,max));
    }
    private void select(String name,boolean folder,boolean checked){
        if(checked)selected.add(name);else selected.remove(name);
        // The engine interprets a checked directory as a recursive selection.
        if(folder){
            String prefix=name+"/";
            for(var item:entries)if(item.name().startsWith(prefix)){
                if(checked)selected.add(item.name());else selected.remove(item.name());
            }
        }
        if(!checked){
            for(int slash=name.lastIndexOf('/');slash>0;slash=name.lastIndexOf('/',slash-1))
                selected.remove(name.substring(0,slash));
        }
        selectionChanged();
    }
    private void selectionChanged(){
        ((Contents)rows.getAdapter()).notifyDataSetChanged();updateSelection();
    }
    private void updateSelection(){
        if(extract&&count!=null)count.setText(selected.size()+" of "+entries.size()+" selected");
        if(action!=null){
            boolean ready=extract?entries.isEmpty()||!selected.isEmpty():!sources.isEmpty();
            action.setEnabled(ready);action.setAlpha(ready?1f:.5f);
        }
    }
    private final class Contents extends BaseAdapter {
        public int getCount(){return extract?entries.size():sources.size();}
        public Object getItem(int n){return extract?entries.get(n):sources.get(n);}
        public long getItemId(int n){return n;}
        public View getView(int n,View old,ViewGroup parent){
            LinearLayout row=box(true);row.setPadding(dp(8),dp(4),dp(6),dp(4));
            int h=dp(Math.round(60*Math.max(1f,getResources().getConfiguration().fontScale)));
            row.setLayoutParams(new AbsListView.LayoutParams(MATCH_PARENT,h));
            String name=extract?entries.get(n).name():sources.get(n).name();
            long bytes=extract?entries.get(n).size():sources.get(n).size();
            boolean folder=extract?entries.get(n).directory():sources.get(n).folder();
            if(extract){
                CheckBox tick=new CheckBox(ArchiveActivity.this);tick.setChecked(selected.contains(name));
                tick.setContentDescription(name);tick.setButtonTintList(ColorStateList.valueOf(accent));
                tick.setOnCheckedChangeListener((v,b)->select(name,folder,b));
                row.setOnClickListener(v->tick.toggle());row.addView(tick,dp(44),MATCH_PARENT);
            }else{
                row.addView(new Glyph(ArchiveActivity.this,folder?12:24,accent),dp(24),dp(24));space(row,8);
            }
            LinearLayout details=box(false);TextView file=text(name,14,ink,true);
            file.setSingleLine();file.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            details.addView(file,MATCH_PARENT,WRAP_CONTENT);
            details.addView(text(folder?"Folder":bytes>=0?size(bytes):"File",12,muted,false));
            row.addView(details,fill());
            if(!extract){
                TextView remove=button("×",false,()->{sources.remove(n);suggestName();notice="";draw();});
                remove.setContentDescription("Remove "+name);remove.setTextSize(19);row.addView(remove,dp(48),dp(48));
            }
            return row;
        }
    }
    private void compressionOptions(LinearLayout parent){
        heading(parent,"Compression");
        options(parent,"Archive format",FORMATS,format,i->{format=i;if(format>=2&&level==0)level=3;suggestName();});
        String hint=switch(format){
            case 0->"Compatible with WinZip, Windows and Android.";
            case 1->"7z offers high compression. Opening it requires a compatible app.";
            case 2->"TAR bundles files and folders without compression.";
            default->single()?"Single file only. Choose TAR."+FORMATS[format]+" for multiple files or folders.":"Bundles files and folders before compression.";
        };
        caption(parent,hint);
        if(format!=2){
            int skip=format<2?0:1;
            options(parent,"Compression level",Arrays.copyOfRange(LEVELS,skip,LEVELS.length),level-skip,i->level=i+skip);
        }
        if(advanced){
            if(format==1&&level!=0){
                options(parent,"Compression method",METHODS,method,i->method=i);
                if(method<2){
                    options(parent,"Dictionary size",DICTIONARIES,dictionary,i->dictionary=i);
                    caption(parent,"Auto adapts to file size and compression level. Larger dictionaries use more memory.");
                }
            }
            CheckBox test=new CheckBox(this);test.setChecked(verify);test.setText("Test archive after creating");
            test.setTextColor(ink);test.setMinHeight(dp(48));test.setButtonTintList(ColorStateList.valueOf(accent));
            test.setOnCheckedChangeListener((v,b)->verify=b);parent.addView(test);
            caption(parent,"Verification reads back the finished archive before saving. This takes extra time.");
        }
        if(passwordAllowed())passwordField(parent);
    }
    private void passwordField(LinearLayout parent){
        heading(parent,"Password (optional)");
        LinearLayout row=box(true);
        EditText field=input("Password",password,true,s->password=s);
        field.setTransformationMethod(showPassword?null:android.text.method.PasswordTransformationMethod.getInstance());
        row.addView(field,fill());space(row,7);
        TextView toggle=button(showPassword?"Hide":"Show",false,()->{});
        toggle.setOnClickListener(v->{
            showPassword=!showPassword;toggle.setText(showPassword?"Hide":"Show");
            field.setTransformationMethod(showPassword?null:android.text.method.PasswordTransformationMethod.getInstance());
            field.setSelection(field.length());
        });
        row.addView(toggle);parent.addView(row,MATCH_PARENT,WRAP_CONTENT);
        if(!extract)caption(parent,"Leave blank for an unencrypted archive. Entry names remain visible. Prism does not store the password.");
    }
    private String destinationName(){
        if(destination.isEmpty())return "Downloads/Prism";
        try{
            String path=DocumentsContract.getTreeDocumentId(Uri.parse(destination));
            return path.substring(Math.max(path.lastIndexOf('/'),path.lastIndexOf(':'))+1);
        }catch(Exception e){return "Selected folder";}
    }
    private void outputOptions(LinearLayout parent){
        String title=extract?"Folder name":"Archive name";heading(parent,title);
        LinearLayout name=box(true);name.addView(input(title,filename,false,s->{filename=s;customName=true;}),fill());
        if(!extract){space(name,8);name.addView(text("."+extension(),15,accent,true));}
        parent.addView(name,MATCH_PARENT,WRAP_CONTENT);space(parent,8);
        option(parent,"Save to",destinationName(),()->new AlertDialog.Builder(this).setTitle("Save to")
                .setItems(new String[]{"Downloads/Prism","Choose a folder…"},(d,i)->{
                    if(i==0){destination="";notice="";draw();}
                    else pick(DEST);
                }).show());
        if(extract)caption(parent,"Files keep their paths in a new folder. To preserve empty folders, choose a destination with the file picker.");
    }
}
