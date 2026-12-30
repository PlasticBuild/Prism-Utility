package com.plasticbuild.prism;
import android.app.*;
import android.content.*;
import android.content.res.*;
import android.os.*;
import android.net.Uri;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import android.text.*;
import android.util.Size;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import org.json.*;
import static android.view.ViewGroup.LayoutParams.*;
import static com.plasticbuild.prism.ExportService.*;

@SuppressWarnings("deprecation")
public class Main extends Activity {
    static final String[] tools="convert cut join speed reverse compress intro extract audio acut ajoin".split(" ");
    static final String[] labels={"Video Converter","Video Cutter","Join Video","Slow Motion","Reverse Video","Compress Video","Intro Maker","Video to Audio","Audio Converter","Cut Audio","Join Audio"};
    static final int[] colors={0xff763dea,0xff008980,0xffbc700a,0xff007abe,0xff168549,0xff365bbc,0xffbd1176,0xff1571b7,0xff4347ab,0xffcc583a,0xff008574};
    static String label(String key){
        if("vedit".equals(key))return "Video Editor";
        if("aedit".equals(key))return "Audio Editor";
        int i=Arrays.asList(tools).indexOf(key);return i<0?"Export":labels[i];}
    static final int F=MATCH_PARENT,W=WRAP_CONTENT;
    int bg,panel,soft,ink,muted,accent,pad,wide,page;
    boolean light,expanded,rail,twoPane;
    ScrollView sideScroll;
    LinearLayout side;
    boolean inlineFilesHeader(){
        Configuration c=getResources().getConfiguration();
        return c.screenHeightDp<480 && contentWidth()>=Math.max(500,Math.round(460*c.fontScale));
    }
    int contentWidth(){return Math.min(wide,1680)-(rail?96:0);}
    final TrackStudio studio=new TrackStudio(this);
    boolean editing(){return "aedit".equals(tool)||"vedit".equals(tool);}
    void openEditor(String id){
        reset(id);go(3);
        if(!studio.hasProjects())pick("sources");
    }
    void controlsPane(){if(side!=null)body=side;}
    LinearLayout sheet(ScrollView view){
        LinearLayout page=box(false);page.setPadding(dp(pad),dp(2),dp(pad),dp(26));
        view.addView(page,F,W);return page;
    }
    SharedPreferences prefs;
    Updates updates;
    String tool="convert",pickKey="",section="";
    final ArrayList<String> sources=new ArrayList<>();
    final HashMap<String,String> opts=new HashMap<>();
    final HashMap<String,Media> media=new HashMap<>();
    final HashMap<String,Bitmap> thumbs=new HashMap<>();
    final HashSet<String> loading=new HashSet<>(), failed=new HashSet<>();
    final ExecutorService workers=Executors.newFixedThreadPool(2);
    LinearLayout root,body;
    ScrollView scroll;
    Handler ui=new Handler(Looper.getMainLooper());
    int generation;
    int catalogTab=Dashboard.HOME,settingsOrigin;
    Dashboard dashboard;
    LibraryView.Browser browser;
    AlertDialog fileDialog,helpDialog,choiceDialog;
    final Bundle fileState=new Bundle();
    boolean fromFiles;
    void exports(){
        fileState.putInt("tab",2);fileState.remove("query");fileState.remove("kind");fileState.remove("pos");go(1);
    }
    final Bundle catalogPositions=new Bundle();
    String homeQuery="";
    boolean sawPreview;
    int dp(int n){return Math.round(getResources().getDisplayMetrics().density*n);}
    static String time(double s){int t=(int)s;return String.format(Locale.US,"%d:%02d",t/60,t%60);}
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    TextView text(String s,float size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextColor(color);t.setTextSize(size);
        t.setTypeface(Typeface.create(Typeface.SANS_SERIF,bold?700:400,false));t.setIncludeFontPadding(false);return t;
    }
    GradientDrawable round(int color,int r){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(r));return d;}
    void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    LinearLayout box(boolean horiz){LinearLayout b=new LinearLayout(this);b.setOrientation(horiz?0:1);if(horiz)b.setGravity(Gravity.CENTER_VERTICAL);return b;}
    void gap(LinearLayout parent,int n){parent.addView(new Space(this),dp(n),dp(n));}
    LinearLayout.LayoutParams weight(){return new LinearLayout.LayoutParams(0,W,1);}
    void flex(LinearLayout b,View v){b.addView(v,new LinearLayout.LayoutParams(F,0,1));}
    void tap(View v,Runnable r){
        v.setFocusable(true);v.setOnClickListener(x->r.run());v.setForeground(new RippleDrawable(ColorStateList.valueOf(0x30978fff),null,round(Color.WHITE,18)));
    }
    TextView button(String s,boolean primary,Runnable run){
        TextView t=text(s,15,primary?Appearance.onAccent(accent):accent,true);t.setBackground(round(primary?accent:soft,24));
        t.setGravity(Gravity.CENTER);pad(t,12,13);t.setMinHeight(dp(48));tap(t,run);return t;
    }
    View ico(int id,String desc,Runnable r){
        Glyph g=new Glyph(this,id,ink);g.setContentDescription(desc);g.setBackground(round(soft,16));tap(g,r);
        FrameLayout outer=new FrameLayout(this);FrameLayout.LayoutParams p=new FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER);
        g.setBackground(null);g.setForeground(null);g.setOnClickListener(null);g.setClickable(false);g.setFocusable(false);
        outer.setBackground(round(soft,16));outer.addView(g,p);outer.setContentDescription(desc);tap(outer,r);return outer;
    }
    void colors(){
        String theme=prefs.getString("theme","Dark");
        light=theme.equals("Light")||theme.equals("System")&&(getResources().getConfiguration().uiMode&48)==16;
        bg=light?0xfff6f5fb:theme.equals("AMOLED")?Color.BLACK:0xff1c1c20;
        panel=light?0xffffffff:theme.equals("AMOLED")?0xff151517:0xff2b2b30;
        soft=light?0xffe9e6f8:0xff393841;
        ink=light?0xff222130:0xfff4f3f8;muted=light?0xff625e71:0xffb7b6c2;
        accent=Appearance.accent(this,light);
        int bars=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        if(getWindow().getInsetsController()!=null)getWindow().getInsetsController().setSystemBarsAppearance(light?bars:0,bars);
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        if(!running&&worker==null)ExportService.clear(new File(getCacheDir(),"exports"));
        updates=new Updates(this);prefs=getSharedPreferences("settings",0);getWindow().setDecorFitsSystemWindows(false);
        if(b!=null){
            Bundle files=b.getBundle("files");if(files!=null)fileState.putAll(files);
            fromFiles=b.getBoolean("fromFiles");
            catalogTab=b.getInt("catalogTab");
            if(catalogTab<Dashboard.HOME||catalogTab>=Dashboard.FILES)catalogTab=Dashboard.HOME;
            settingsOrigin=b.getInt("settingsOrigin")==1?1:0;
            Bundle positions=b.getBundle("catalogPositions");if(positions!=null)catalogPositions.putAll(positions);
            homeQuery=b.getString("homeQuery","");tool=b.getString("tool","convert");page=b.getInt("page");pickKey=b.getString("key","");sources.addAll(b.getStringArrayList("sources"));parse(b.getString("opts","{}"));expanded=b.getBoolean("expanded");section=b.getString("section","");studio.restore(b);}
        else if(running)page=4;
        draw(false);if(b==null)incoming(getIntent());
    }
    void parse(String json){try{JSONObject j=new JSONObject(json);for(Iterator<String> it=j.keys();it.hasNext();){String k=it.next();opts.put(k,j.getString(k));}}catch(Exception ignored){}}
    @Override protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);
        if(dashboard!=null)dashboard.rememberPosition();
        if(browser!=null)browser.remember();
        b.putBundle("files",new Bundle(fileState));b.putBoolean("fromFiles",fromFiles);
        b.putInt("catalogTab",catalogTab);b.putInt("settingsOrigin",settingsOrigin);
        b.putBundle("catalogPositions",new Bundle(catalogPositions));b.putString("homeQuery",homeQuery);
        b.putInt("page",page);b.putString("tool",tool);b.putString("key",pickKey);b.putStringArrayList("sources",sources);b.putString("opts",new JSONObject(opts).toString());b.putBoolean("expanded",expanded);b.putString("section",section);studio.save(b);
    }
    @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);draw(true);}
    @Override protected void onResume(){super.onResume();updates.onResume();if(browser!=null)browser.resume();}
    @Override protected void onPause(){updates.onPause();super.onPause();}
    @Override protected void onDestroy(){if(fileDialog!=null)fileDialog.dismiss();if(helpDialog!=null)helpDialog.dismiss();if(choiceDialog!=null)choiceDialog.dismiss();updates.close();studio.detach();generation++;workers.shutdownNow();ui.removeCallbacksAndMessages(null);super.onDestroy();}
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);incoming(i);}
    void incoming(Intent i){
        if("progress".equals(i.getAction())){if(running||!status.isEmpty())go(4);else exports();return;}
        if(!Arrays.asList(Intent.ACTION_SEND,Intent.ACTION_VIEW,Intent.ACTION_SEND_MULTIPLE).contains(i.getAction()))return;
        ArrayList<Uri> files=new ArrayList<>();
        try{if(i.getData()!=null)files.add(i.getData());else if(Intent.ACTION_SEND_MULTIPLE.equals(i.getAction()))files.addAll(i.getParcelableArrayListExtra(Intent.EXTRA_STREAM));
            else {Uri u=i.getParcelableExtra(Intent.EXTRA_STREAM);if(u!=null)files.add(u);}}catch(Exception ignored){}
        ArrayList<String> paths=new ArrayList<>();
        for(Uri u:files)if(u!=null&&"content".equals(u.getScheme())&&!SharedFiles.AUTHORITY.equals(u.getAuthority()))paths.add(u.toString());
        if(paths.isEmpty())return;
        boolean song=i.getType()!=null&&i.getType().startsWith("audio/");
        var choices=new ArrayList<>(Arrays.asList(Arrays.copyOfRange(labels,song?8:0,song?11:8)));
        choices.add(0,song?"Audio Editor":"Video Editor");
        choose("Open with",choices.toArray(new String[0]),k->{reset(k==0?(song?"aedit":"vedit"):tools[k-1+(song?8:0)]);ToolUsage.visit(this,tool);sources.addAll(paths);for(String path:paths)FileHistory.record(this,Uri.parse(path));go(3);});
    }
    void go(int p){
        if(p==2&&page<2)settingsOrigin=page;
        page=p;draw(false);
    }
    void selectTab(int tab){
        if(tab==Dashboard.FILES){if(page!=1)go(1);return;}
        if(page==0&&tab==catalogTab&&dashboard!=null){
            if(!homeQuery.isEmpty())dashboard.clearSearch();
            else if(!dashboard.clearFilter())dashboard.toTop();
            return;
        }
        homeQuery="";catalogTab=tab;go(0);
    }
    void home(){go(0);}
    @Override public void onBackPressed(){
        if(page==1&&browser!=null&&browser.back())return;
        if(page==3&&fromFiles){fromFiles=false;go(1);}
        else if(page==2)go(settingsOrigin);
        else if(page==4&&!running&&!sources.isEmpty())go(3);
        else if(page!=0)home();
        else if(!homeQuery.isEmpty()&&dashboard!=null)dashboard.clearSearch();
        else if(dashboard!=null&&dashboard.clearFilter())return;
        else if(catalogTab!=Dashboard.HOME)selectTab(Dashboard.HOME);
        else super.onBackPressed();
    }
    void refresh(){draw(true);}
    void draw(boolean keep){
        if(browser!=null){browser.remember();browser=null;}
        if(dashboard!=null){dashboard.rememberPosition();dashboard=null;}
        int sy=keep&&sideScroll!=null?sideScroll.getScrollY():0;
        sideScroll=null;side=null;studio.detach();
        int y=keep&&scroll!=null?scroll.getScrollY():0;int revision=++generation;
        Configuration cfg=getResources().getConfiguration();
        wide=cfg.screenWidthDp;
        rail=page<2&&wide>=900&&cfg.screenHeightDp>=Math.max(620,Math.round(540*cfg.fontScale));
        twoPane=(page==2||page==3&&!sources.isEmpty())&&wide>=Math.max(790,Math.round(705*cfg.fontScale));
        pad=twoPane?16:wide>=720?24:14;
        root=page<=2?new HomeLayout(this):box(false);setContentView(root);colors();root.setBackgroundColor(bg);
        root.setOnApplyWindowInsetsListener((v,i)->{
            Insets z=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            int limit=Math.max(0,(v.getWidth()-dp(page<2||twoPane?1680:840))/2);v.setPadding(Math.max(limit,z.left),z.top,Math.max(limit,z.right),z.bottom);return i;
        });root.requestApplyInsets();
        LinearLayout pageBox=root;
        if(rail){
            LinearLayout across=box(true);
            across.addView(Dashboard.navigation(this),dp(96),F);
            pageBox=box(false);across.addView(pageBox,new LinearLayout.LayoutParams(0,F,1));
            flex(root,across);
        }
        LinearLayout head=box(true);pad(head,pad,cfg.screenHeightDp<495?5:10);
        if(page>1){head.addView(ico(15,"Back",this::onBackPressed),dp(42),dp(42));gap(head,12);}
        String title=new String[]{Dashboard.TITLES[catalogTab],"Files","Settings",label(tool),"Export"}[page];
        TextView h=text(title,page<=1?30:21,ink,true);h.setLetterSpacing(-.03f);h.setAccessibilityHeading(true);head.addView(h,weight());
        if(page<2)head.addView(ico(13,"Settings",()->go(2)),dp(44),dp(44));
        if(page==3){
            TextView mode=button(expanded?"Advanced":"Basic",false,()->{expanded=!expanded;section="";refresh();});
            mode.setContentDescription("Switch editing mode");mode.setTextSize(13);
            head.addView(mode);gap(head,6);
        }
        if(page==3&&(!editing()||expanded||wide>=480))head.addView(ico(12,"Presets",this::presets),dp(42),dp(42));
        if(page!=1||!inlineFilesHeader())pageBox.addView(head,F,W);
        if(page!=4&&running){TextView t=button("Export in progress   ·   Open queue",false,()->go(4));pageBox.addView(t,F,W);}
        if(page==0){scroll=null;dashboard=new Dashboard(this,h);flex(pageBox,dashboard);}
        else if(page==1){scroll=null;browser=new LibraryView.Browser(this);flex(pageBox,browser.view());}
        else{
            scroll=new ScrollView(this);scroll.setClipToPadding(false);scroll.setFillViewport(false);
            body=sheet(scroll);
            if(twoPane){
                LinearLayout across=box(true);across.setGravity(Gravity.TOP);flex(root,across);
                across.addView(scroll,new LinearLayout.LayoutParams(0,F,page==3?1.38f:1));
                View rule=new View(this);rule.setBackgroundColor(soft);across.addView(rule,dp(1),F);
                sideScroll=new ScrollView(this);side=sheet(sideScroll);
                sideScroll.setContentDescription("Editing controls");
                across.addView(sideScroll,new LinearLayout.LayoutParams(0,F,1));
                if(sy>0)sideScroll.post(()->{if(generation==revision&&sideScroll!=null)sideScroll.scrollTo(0,sy);});
            }else flex(root,scroll);
            if(page==2)settings();if(page==3)editor();if(page==4)progress(revision);
            if(y>0)scroll.post(()->{if(generation==revision)scroll.scrollTo(0,y);});
        }
        if(page<2&&!rail)root.addView(Dashboard.navigation(this),F,W);
    }
    void title(String name){gap(body,13);TextView t=text(name,21,ink,true);t.setLetterSpacing(-.02f);body.addView(t);gap(body,10);}
    void hint(String name){TextView t=text(name,13,muted,false);t.setLineSpacing(dp(3),1);pad(t,3,6);body.addView(t,F,W);}
    void reset(String t){studio.clear();fromFiles=false;tool=t;sources.clear();opts.clear();media.clear();thumbs.clear();failed.clear();defaults();section="";expanded=prefs.getBoolean("advanced",false);}
    void defaults(){opts.clear();opts.put("format",audio(tool)?"mp3":"mp4");opts.put("mode",prefs.getString("mode","0"));if(tool.equals("speed"))opts.put("speed","0.5");}
    void pick(String key){
        pickKey=key;
        Intent i=new Intent(key.equals("tree")?Intent.ACTION_OPEN_DOCUMENT_TREE:Intent.ACTION_OPEN_DOCUMENT);
        if(!key.equals("tree")){
            i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,key.equals("sources")||key.equals("multitrack"));
            if(key.startsWith("multi"))i.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"video/*","audio/*"});
        }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        if(key.equals("tree"))i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try{startActivityForResult(i,55);}catch(Exception e){toast("Open the Android Files app to enable document selection.");}
    }
    @Override protected void onActivityResult(int code,int ok,Intent data){
        super.onActivityResult(code,ok,data);
        if(browser!=null&&browser.result(code,ok,data))return;
        if(code!=55||ok!=RESULT_OK||data==null)return;
        ArrayList<Uri> picks=new ArrayList<>();if(data.getClipData()!=null)for(int j=0;j<data.getClipData().getItemCount();j++)picks.add(data.getClipData().getItemAt(j).getUri());
        else if(data.getData()!=null)picks.add(data.getData());
        ArrayList<String> mediaPicks=new ArrayList<>();
        for(Uri u:picks){
            if(u==null||!"content".equals(u.getScheme()))continue;
            try{getContentResolver().takePersistableUriPermission(u,data.getFlags()&3);}catch(Exception ignored){}
            if(!pickKey.equals("tree"))FileHistory.record(this,u);
            if(pickKey.startsWith("multi"))mediaPicks.add(u.toString());
            else if(pickKey.equals("sources"))sources.add(u.toString());
            else if(pickKey.equals("tree"))prefs.edit().putString("tree",u.toString()).apply();
            else opts.put(pickKey,u.toString());
        }
        if(!mediaPicks.isEmpty())studio.receive(mediaPicks);
        refresh();
    }
    void choose(String title,String[] names,IntConsumer action){
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(title).setItems(names,(d,k)->action.accept(k)).setNegativeButton("Cancel",null).create();
        choiceDialog=dialog;dialog.setOnDismissListener(d->{if(choiceDialog==dialog)choiceDialog=null;});dialog.show();
    }
    void info(String title,String message){new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("Done",null).show();}
    void prompt(String title,String hint,String value,Consumer<String> cb){
        EditText e=new EditText(this);e.setHint(hint);e.setSingleLine();e.setText(value);e.setSelection(value.length());e.setSelectAllOnFocus(true);
        FrameLayout frame=new FrameLayout(this);pad(frame,22,4);frame.addView(e,F,W);
        AlertDialog dlg=new AlertDialog.Builder(this).setTitle(title).setView(frame).setNegativeButton("Cancel",null)
            .setNeutralButton("Reset",(d,k)->cb.accept("")).setPositiveButton("Apply",(d,k)->cb.accept(e.getText().toString().trim())).create();
        dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);dlg.show();e.requestFocus();
    }
    LinearLayout row(String title,String value,Runnable cb){
        LinearLayout r=box(true);r.setBackground(round(panel,15));pad(r,15,13);r.setMinimumHeight(dp(54));
        TextView t=text(title,15,ink,false);r.addView(t,weight());gap(r,5);
        int paneWidth=twoPane?Math.round(contentWidth()/(page==3?2.38f:2f)):Math.min(840,wide);
        TextView val=text(value,14,accent,true);val.setMaxWidth(dp(Math.min(310,paneWidth*42/100)));val.setMaxLines(2);val.setEllipsize(TextUtils.TruncateAt.END);val.setGravity(Gravity.END);
        r.addView(val);gap(r,6);r.addView(new Glyph(this,14,muted),dp(14),dp(14));body.addView(r,F,W);gap(body,4);tap(r,cb);return r;
    }
    String val(String k,String def){return opts.getOrDefault(k,def);}
    void set(String k,String s){
        if(!s.isEmpty()&&!s.equals("auto"))opts.put(k,s);else opts.remove(k);
        if(k.matches("samplerate|channels")&&opts.containsKey("abitrate")){
            String rates=Commands.bitrates(val("format","mp4"),val("acodec","auto"),val("samplerate","auto"),val("channels","auto"));
            if(!rates.endsWith(" custom")&&!(rates+" ").contains(" "+opts.get("abitrate")+" "))opts.remove("abitrate");
        }
        if(k.matches("format|acodec")){
            opts.remove("abitrate");opts.remove("vbr");
            opts.remove("samplefmt");opts.remove("samplerate");opts.remove("channels");
        }
        if(k.equals("format")){
            opts.remove("acodec");
            if(!("av1".equals(opts.get("vcodec"))&&s.matches("mp4|mkv|webm"))){
                opts.remove("vcodec");opts.remove("tenbit");opts.remove("hdr");
            }
        }
        if(k.equals("vcodec")&&val("format","").equals("avi")&&!Commands.aviAudioAllowed(s,val("acodec","auto")))set("acodec","auto");
        if(k.equals("vcodec")&&!s.equals("av1")){
            if("AV1".equals(opts.get("profile")))opts.remove("profile");
            if(!s.matches("auto|hevc|h265|vp9|prores")){opts.remove("tenbit");opts.remove("hdr");}
        }
        if(k.matches("crf|vbitrate|target")&&!s.isEmpty())for(String other:new String[]{"crf","vbitrate","target"})if(!other.equals(k))opts.remove(other);
        if(k.equals("vbr"))opts.remove("abitrate");if(k.equals("abitrate"))opts.remove("vbr");
        if(k.matches("parts|segment")){opts.remove(k.equals("parts")?"segment":"parts");opts.remove("ranges");opts.remove("remove");}
        refresh();
    }
    void field(String label,String key,String example,String suffix){
        row(label,opts.containsKey(key)?opts.get(key)+suffix:"Auto",()->prompt(label,example,val(key,""),v->{
            if(!v.isEmpty()&&key.matches("fps|abitrate|channels|samplerate|vbitrate|volume|target|crf|speed|parts|segment|rotate|vbr")&&!v.matches("-?[0-9]+(\\.[0-9]+)?")){toast("Enter a number");return;}
            set(key,v);
        }));
    }
    String pretty(String id){
        switch(id){case "auto":return "Auto";case "copy":return "Copy original";case "none":return "No audio";
        case "h264":return "H.264 / AVC";case "hevc":return "H.265 / HEVC";case "h264baseline":return "H.264 Baseline";case "h264main":return "H.264 Main";case "h264high":return "H.264 High";case "h264high_l4":return "H.264 High L4.2";
        case "libkvazaar":case "h265":return "HEVC · Software (x265)";case "libtheora":return "Theora";case "libxvid":return "Xvid";case "custom":return "Custom…";case "prores":return "ProRes HQ";default:return id.toUpperCase(Locale.US).replace('_',' ');}
    }
    void select(String label,String key,String options){
        String[] items=options.split(" ");String[] names=new String[items.length];
        for(int j=0;j<items.length;j++)names[j]=pretty(items[j]);
        row(label,pretty(val(key,"auto")),()->choose(label,names,j->{
            if(items[j].equals("custom"))prompt(label,"Custom value",val(key,""),v->{if(v.isEmpty()||v.matches("-?[0-9]+(\\.[0-9]+)?"))set(key,v);else toast("Enter a number");});
            else set(key,items[j]);
        }));
    }
    void toggle(String label,String key,boolean def){
        boolean on="true".equals(val(key,""+def));
        row(label,on?"On":"Off",()->{if(on!=def)opts.remove(key);else opts.put(key,""+!on);refresh();});
    }
    static final String[] engines={"Automatic","Battery saver","Software","Prefer hardware","Prefer stream copy"};
    void engine(boolean global){
        int idx=global?Integer.parseInt(prefs.getString("mode","0")):n(opts,"mode",0);
        row("Processing",engines[idx],()->choose("Processing preference",engines,k->{if(global)prefs.edit().putString("mode",""+k).apply();else opts.put("mode",""+k);refresh();}));
    }
    void settings(){
        title("Appearance");
        row("Theme",prefs.getString("theme","Dark"),()->{String[] themes={"System","Light","Dark","AMOLED"};choose("Theme",themes,k->{prefs.edit().putString("theme",themes[k]).apply();refresh();});});
        row("Accent color",prefs.getString("accent","Lavender"),this::chooseAccent);
        row("Default controls",prefs.getBoolean("advanced",false)?"Advanced":"Basic",()->{prefs.edit().putBoolean("advanced",!prefs.getBoolean("advanced",false)).apply();refresh();});
        title("Exports");
        engine(true);
        row("Save to",prefs.contains("tree")?Uri.parse(prefs.getString("tree","")).getLastPathSegment():"Downloads/Prism",()->choose("Output folder",new String[]{"Downloads/Prism","Choose a folder…"},k->{if(k==0){prefs.edit().remove("tree").apply();refresh();}else pick("tree");}));
        hint("Exports can continue in the background. When an edit needs software processing, Prism uses FFmpeg.");
        row("Hardware encoders","Inspect",()->info("On this device",Hardware.summary()));
        row("Notifications","Android settings",()->startActivity(new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName())));
        controlsPane();title("Updates");
        row("Automatic update checks",updates.automatic()?"On":"Off",()->{updates.setAutomatic(!updates.automatic());refresh();});
        row("Check for updates","GitHub",updates::check);
        hint("Checks GitHub for new stable releases when opened, at most once per day. Installation is optional.");
        title("Prism Utility");
        hint("0.5.0  ·  PlasticBuild\nAll conversion and document processing runs locally. Internet access is for release checks and downloads.");
        row("Open source","Credits",()->info("Credits","Prism Utility • PlasticBuild\nRust planner and Android MediaCodec\nFFmpegKit Maintained 8.1.9 full GPL\nRipple AI Build 84 • document workspace and local utilities\nBentoPDF and VERT • see the PDF component credits\nGson and ZXing • Apache 2.0\nKotlin standard library • Apache 2.0"));
        row("PDF component credits","Licenses",()->startActivity(new Intent(this,PdfActivity.class).putExtra("path","ripple-credits.html")));
        row("Donate","Ko-fi",()->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://ko-fi.com/plasticbuild")));}catch(Exception e){info("Donate on Ko-fi","https://ko-fi.com/plasticbuild");}});
        row("Source code","GitHub",()->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/PlasticBuild/Prism-Utility")));}catch(Exception e){toast("github.com/PlasticBuild/Prism-Utility");}});
    }
    void chooseAccent(){
        String[] names=Arrays.copyOf(Appearance.NAMES,Appearance.NAMES.length+1);
        names[names.length-1]="Custom hex color…";
        choose("Accent color",names,i->{
            if(i<Appearance.NAMES.length){prefs.edit().putString("accent",names[i]).apply();refresh();}
            else prompt("Custom accent","Hex color, e.g. #33AAFF",Appearance.hex(accent),value->{
                String hex=value.trim();
                if(!hex.startsWith("#"))hex="#"+hex;
                if(!hex.matches("#[0-9a-fA-F]{6}")){toast("Enter six hexadecimal digits.");return;}
                prefs.edit().putString("accent",hex.toUpperCase(Locale.ROOT)).apply();refresh();
            });
        });
    }
    void presets(){
        SharedPreferences p=getSharedPreferences(audio(tool)?"AudioPresets":"VideoPresets",0);
        ArrayList<String> names=new ArrayList<>(p.getAll().keySet());Collections.sort(names);
        names.add(0,"Save current settings…");names.add(1,"Reset settings");
        choose("Presets",names.toArray(new String[0]),idx->{
            if(idx==0)prompt("Save preset","Preset name","",name->{if(name.isEmpty())return;
                HashMap<String,String> copy=new HashMap<>(opts);copy.keySet().removeIf(k->k.matches("externalAudio|externalSub|intro|outro|name|ranges|remove|segment|parts|crop|caption|title|artist|album|year|track|comment|genre|composer|atrack|strack"));
                p.edit().putString(name,new JSONObject(copy).toString()).apply();toast("Preset saved");});
            else if(idx==1){defaults();refresh();}
            else{String name=names.get(idx);choose(name,new String[]{"Apply","Delete"},k->{if(k==0){defaults();parse(p.getString(name,"{}"));refresh();}else new AlertDialog.Builder(this).setMessage("Delete "+name+"?").setPositiveButton("Delete",(d,j)->p.edit().remove(name).apply()).setNegativeButton("Cancel",null).show();});}
        });
    }
    final Runnable reload=()->{if(page==3&&!isDestroyed())refresh();};
    void inspect(String path){
        if(media.containsKey(path)||failed.contains(path)||!loading.add(path))return;
        workers.submit(()->{
            Uri uri=Uri.parse(path);
            try(Media m=Media.open(this,uri,new File(getCacheDir(),"analysis"))){
                Bitmap b=null;try{b=getContentResolver().loadThumbnail(uri,new Size(360,220),null);}catch(Exception ignored){}
                final Bitmap thumb=b;
                ui.post(()->{if(isDestroyed())return;loading.remove(path);if(!sources.contains(path))return;
                    media.put(path,m);if(thumb!=null&&thumbs.size()<32)thumbs.put(path,thumb);if(page==3){ui.removeCallbacks(reload);ui.postDelayed(reload,80);}});
            }catch(Throwable e){ui.post(()->{loading.remove(path);if(page==3&&!isDestroyed()&&sources.contains(path)){failed.add(path);toast("Cannot read file. "+message(e));refresh();}});}
        });
    }
    void file(int i){
        String path=sources.get(i);inspect(path);Media m=media.get(path);
        LinearLayout item=box(true);item.setBackground(round(panel,18));pad(item,10,10);
        FrameLayout cover=new FrameLayout(this);cover.setBackground(round(soft,12));cover.setClipToOutline(true);
        if(thumbs.get(path)!=null){ImageView img=new ImageView(this);img.setImageBitmap(thumbs.get(path));img.setScaleType(ImageView.ScaleType.CENTER_CROP);cover.addView(img,F,F);}
        cover.addView(new Glyph(this,18,Color.WHITE),new FrameLayout.LayoutParams(dp(26),dp(26),Gravity.CENTER));item.addView(cover,dp(64),dp(58));gap(item,11);
        tap(cover,()->play(Uri.parse(path)));
        LinearLayout label=box(false);TextView name=text(m==null?(failed.contains(path)?"Cannot read · Tap to retry":"Reading tracks…"):m.name,15,ink,true);name.setSingleLine();name.setEllipsize(TextUtils.TruncateAt.MIDDLE);label.addView(name);gap(label,5);
        if(m!=null)label.addView(text((m.input.width>0?m.input.width+"×"+m.input.height+(m.input.hdr?" HDR":"")+"  ·  ":"")+time(m.input.duration)+(m.size>0?String.format(Locale.US,"  ·  %.1f MB",m.size/1e6):""),12,muted,false));
        item.addView(label,weight());gap(item,5);
        tap(label,()->{if(m!=null)info(m.name,m.info);else if(failed.remove(path))refresh();});
        item.addView(ico(17,"Remove",()->{sources.remove(i);refresh();}),dp(38),dp(38));
        if(sources.size()>1){
            label.setOnLongClickListener(v->{v.startDragAndDrop(null,new View.DragShadowBuilder(item),i,0);return true;});
            item.setOnDragListener((v,e)->{if(!(e.getLocalState() instanceof Integer))return false;if(e.getAction()==DragEvent.ACTION_DROP){int old=(int)e.getLocalState();if(old<sources.size()){String s=sources.remove(old);sources.add(i,s);refresh();}}return true;});
            tap(label,()->choose("File "+(i+1),new String[]{"File information","Move up","Move down","Move to start"},k->{
                if(k==0){if(m!=null)info(m.name,m.info);else if(failed.remove(path))refresh();return;}String s=sources.remove(i);sources.add(k==1?Math.max(0,i-1):k==2?Math.min(i+1,sources.size()):0,s);refresh();}));
        }
        body.addView(item,F,W);gap(body,6);
    }
    void attach(String name,String k){
        row(name,opts.containsKey(k)?"Selected":"Choose",()->{
            if(!opts.containsKey(k)){pick(k);return;}
            choose(Media.name(this,Uri.parse(opts.get(k))),new String[]{"Replace","Remove"},i->{if(i==0)pick(k);else set(k,"");});
        });
    }
    void play(Uri u){
        VideoView player=new VideoView(this);player.setVideoURI(u);
        FrameLayout frame=new FrameLayout(this);frame.setBackgroundColor(Color.BLACK);
        frame.addView(player,new FrameLayout.LayoutParams(F,F,Gravity.CENTER));
        AlertDialog dlg=new AlertDialog.Builder(this).setView(frame).setPositiveButton("Close",null).create();
        dlg.setOnDismissListener(x->player.stopPlayback());dlg.show();
        dlg.getWindow().setLayout((int)(getResources().getDisplayMetrics().widthPixels*.94f),(int)(getResources().getDisplayMetrics().heightPixels*.73f));
        MediaController ctr=new MediaController(this);ctr.setAnchorView(player);player.setMediaController(ctr);
        player.setOnErrorListener((v,a,b)->{toast("Android cannot preview this format. Try the export preview.");return true;});
        player.start();
    }
    void editor(){
        boolean aud=audio(tool),join=joins(tool),cut=tool.matches("cut|acut"),editing=tool.matches("vedit|aedit");
        if(editing)studio.resolve();
        boolean multi=studio.active();
        if(!multi)for(int i=0;i<sources.size();i++)file(i);
        Media first=sources.isEmpty()?null:media.get(sources.get(0));
        if(!multi)body.addView(button(sources.isEmpty()?"Choose files":"＋  Add files",sources.isEmpty(),()->pick("sources")),F,W);
        if(editing&&!multi)studio.startControls();
        if(sources.isEmpty()){hint("Choose "+(tool.matches("acut|audio|ajoin|aedit")?"audio":"video")+" files from your device. You can select several at once.");return;}
        if(!multi&&sources.size()>1)hint(editing?"Open multitrack to combine these files, or export them separately.":join?"Hold a filename and drag to reorder the clips.":"Each file will be exported separately. Tap a filename for details.");
        if(!multi&&!join&&sources.size()>1)toggle("Smallest first","smallest",false);
        if(multi)studio.draw();
        if(editing)MediaEditor.controls(this);
        else controlsPane();
        if(tool.equals("intro")){title("Intro & outro");attach("Opening clip","intro");attach("Closing clip","outro");}
        if(cut){
            title("Trim & split");trim(first);
            toggle("Remove selected ranges","remove",false);
            toggle("Fast cut at keyframes","fast",false);
            field("Equal parts","parts","Number of files"," parts");field("Split every","segment","Seconds"," s");
        }
        if(!editing&&(tool.equals("speed")||aud)){
            title("Playback");select("Speed","speed","0.25 0.33 0.4 0.5 0.75 1 1.25 1.5 2 2.5 3 4 custom");
            if(!aud){toggle("Super smooth motion","smooth",false);toggle("Match audio speed","slowAudio",true);}
        }
        if(tool.equals("reverse")){title("Reverse");toggle("Reverse video","reverseVideo",true);toggle("Reverse audio","reverseAudio",false);}
        title("Output");
        if(!aud)profile();
        select("Format","format",aud?"mp3 m4a aac wav flac ogg opus alac ac3 eac3 wma amr asf lbc m4b mka spx wv mp2 aiff dts":formats());
        if(!aud){
            select("Video codec","vcodec",videoChoices());
            if("av1".equals(opts.get("vcodec"))){
                toggle("10-bit AV1","tenbit",false);
                hint("AV1 can reduce file size. HDR sources use 10-bit AV1 automatically. Software encoding can take longer.");
            }
            resolution();
            String[] qualities={"Low","Medium","Balanced","High","Ultra"};
            row("Quality",opts.containsKey("quality")?qualities[n(opts,"quality",2)]:tool.equals("compress")?"Medium":"Automatic",()->choose("Quality",qualities,i->set("quality",""+i)));
            if(!editing||expanded)field("Target size","target","Approximate size per file in MiB"," MiB");
            if(!multi&&(!editing||expanded))engine(false);
        }
        if(aud)audioSettings(first,true);
        if(!aud&&first!=null&&!multi)estimate(first);
        gap(body,7);
        if(!editing)row("Advanced controls",expanded?"Hide":"Show",()->{expanded=!expanded;refresh();});
        if(expanded){
            if(editing)title("Advanced controls");
            if(!aud){
                group("Video settings",()->{
                    select("Frame rate","fps",opts.containsKey("profile")?"auto 23.98 24 25 29.97 30 50 60":"auto 23.98 24 25 29.97 30 50 60 72 120 240 300 custom");
                    field("Video bitrate","vbitrate","Kilobits per second"," kb/s");
                    field("Constant rate factor","crf","Lower values keep more detail","");
                    select("Encoder preset","preset","auto ultrafast superfast veryfast faster fast medium slow slower veryslow");
                    if(!"av1".equals(opts.get("vcodec")))toggle("10-bit output","tenbit",false);if(!multi)toggle("Keep HDR tags","hdr",false);
                    hint("HEVC, VP9 and AV1 support 10-bit output. HDR needs a compatible source and player.");
                });
                if(!editing)group("Crop, rotate & flip",()->{
                    row("Crop",val("crop","Full frame"),()->{if(first==null||first.input.width==0)toast("Wait for a valid video");else Timeline.crop(this,Uri.parse(sources.get(0)),first.input.width,first.input.height,opts,this::refresh);});
                    select("Rotation","rotate","auto 90 -90 180 custom");select("Flip","flip","auto horizontal vertical both");
                    toggle("Stretch to fit","stretch",false);if(!cut&&!join&&!tool.equals("reverse"))trim(first);
                });
                if(!editing)group("Audio & tracks",()->{audioSettings(first,false);attach("External audio","externalAudio");if(opts.containsKey("externalAudio"))toggle("Keep source audio too","addAudio",false);});
                if(!multi&&!join&&!tool.matches("intro|reverse"))group("Subtitles",()->{track("Subtitle track","strack",first==null?new String[0]:first.subTracks);attach("External subtitles","externalSub");hint("Use text subtitles with MP4, MKV, MOV or WebM.");});
            }else if(!editing&&!cut&&!join)trim(first);
            group("Metadata",()->{
                toggle("Remove original tags","stripMetadata",false);
                for(String k:"title artist album genre year composer track comment".split(" "))field(Character.toUpperCase(k.charAt(0))+k.substring(1),k,"Leave blank to keep original","");
            });
        }
        row("File name",val("name","From source"),()->prompt("File name","Without extension",val("name",""),v->set("name",v)));
        row("Saved presets","Manage",this::presets);
        LinearLayout dock=box(true);pad(dock,pad,9);dock.setBackgroundColor(panel);
        dock.addView(button("Preview",false,()->run(true)),weight());gap(dock,10);
        dock.addView(button("Export"+(!multi&&sources.size()>1&&!join?"  ("+sources.size()+")":""),true,()->run(false)),weight());root.addView(dock,F,W);
    }
    void group(String s,Runnable draw){
        boolean open=section.equals(s);row(s,open?"Close":"Edit",()->{section=open?"":s;refresh();});
        if(open){gap(body,4);draw.run();gap(body,9);}
    }
    void trim(Media first){
        row("Trim timeline",val("ranges","Full length"),()->{
            if(first==null||first.input.duration<=0){toast("A known duration is required to trim.");return;}
            Timeline.trim(this,Uri.parse(sources.get(0)),first.input.duration,opts,()->{opts.remove("parts");opts.remove("segment");refresh();});
        });
        if(opts.containsKey("ranges"))row("Clear trim","Reset",()->{opts.remove("remove");set("ranges","");});
    }
    void track(String label,String k,String[] tracks){
        int idx=n(opts,k,-1);
        row(label,idx>=0&&idx<tracks.length?tracks[idx]:k.equals("atrack")?"Default":"Off",()->{
            if(tracks.length==0){toast("No tracks found");return;}
            String[] a=new String[tracks.length+1];a[0]=k.equals("atrack")?"Default":"Off";System.arraycopy(tracks,0,a,1,tracks.length);
            choose(label,a,i->set(k,i==0?"":""+(i-1)));
        });
    }
    void audioSettings(Media first,boolean aud){
        if(!studio.active()&&first!=null)track("Audio track","atrack",first.audioTracks);
        String f=val("format","mp4");String choices=(studio.active()?"auto ":"auto copy ")+(aud?"":"none ");
        if(aud){
            switch(f){
                case "mp3":choices+="mp3";break;case "m4a":case "m4b":choices+="aac alac";break;
                case "wav":choices+="wav16 wav32 adpcm_ima_wav adpcm_ms";break;
                case "ogg":choices+="vorbis opus flac";break;case "mka":choices+="aac mp3 opus vorbis ac3 flac alac dts";break;
                case "wma":case "asf":choices+="wmav1 wmav2";break;case "aiff":choices+="pcm_s16be";break;
                default:choices+=f;
            }
        }else switch(f){
            case "webm":choices+="opus vorbis";break;case "ogv":choices+="vorbis";break;
            case "wmv":case "asf":choices+="wmav2 wmav1 wav16 wav32 aac mp3";break;
            case "avi":
                for(String audio:"aac mp3 ac3 mp2 flac adpcm_ima_wav adpcm_ms".split(" "))
                    if(Commands.aviAudioAllowed(val("vcodec","auto"),audio))choices+=audio+" ";
                break;
            case "mpeg":case "mpg":case "vob":choices+="mp2 mp3 ac3";break;
            case "ts":case "m2ts":case "mts":choices+="aac mp3 ac3 eac3 mp2 dts";break;
            case "3gp":choices+="aac";break;case "flv":case "f4v":choices+="aac mp3";break;
            default:choices+=f.equals("mkv")?"aac mp3 ac3 eac3 mp2 opus vorbis flac alac dts":"aac mp3 ac3 eac3 mp2 alac dts";
        }
        select("Audio codec","acodec",choices);
        if(val("acodec","").matches("none|copy"))return;
        if(editing()&&!expanded){
            select("Volume (%)","volume","auto 0 25 50 75 100 125 150 175 200 300 400 custom");
            return;
        }
        String rates=Commands.bitrates(f,val("acodec","auto"),val("samplerate","auto"),val("channels","auto"));
        if(!rates.equals("auto"))select("Bitrate (kb/s)","abitrate",rates);
        if(val("acodec","auto").matches("vorbis|mp3")||(val("acodec","auto").equals("auto")&&f.matches("mp3|ogg|ogv")))select("VBR quality","vbr","auto 0 1 2 3 4 5 6 7 8 9");
        String codec=val("acodec","auto");
        for(String key:new String[]{"samplerate","channels","samplefmt"}){
            String values=Commands.audioChoices(f,codec,key);
            if(!values.equals("auto"))select(key.equals("samplerate")?"Sample rate (Hz)":key.equals("channels")?"Channels":"Sample format",key,values);
        }
        select("Volume (%)","volume","auto 0 25 50 75 100 125 150 175 200 300 400 custom");
    }
    String videoChoices(){
        String avc="h264 h264baseline h264main h264high h264high_l4 ";
        String options=studio.active()?"auto ":"auto copy ";
        switch(val("format","mp4")){
            case "webm":return options+"vp9 av1 vp8";case "gif":return "auto";case "ogv":return options+"libtheora";
            case "3gp":return options+avc+"mpeg4";case "f4v":return options+avc;case "flv":return options+"flv1 "+avc;
            case "avi":return options+avc+"mpeg4 mpeg2video mpeg1video vp9 vp8 libxvid";
            case "wmv":return options+"wmv2 wmv1 "+avc;
            case "asf":return options+avc+"mpeg4";
            case "mpeg":case "mpg":return options+"mpeg2video mpeg1video pal_vcd pal_svcd pal_dvd ntsc_vcd ntsc_svcd ntsc_dvd film_vcd film_svcd film_dvd";
            case "vob":return options+"mpeg2video mpeg1video";
            case "m2ts":case "mts":case "ts":return options+avc+"hevc mpeg2video mpeg4";
            case "mov":return options+avc+"hevc prores mpeg4 mpeg2video mpeg1video";
            case "mkv":return options+avc+"hevc av1 vp9 vp8 mpeg4 mpeg2video mpeg1video h265 prores";
            default:return options+avc+"hevc av1 mpeg4 mpeg2video mpeg1video h265";
        }
    }
    String formats(){
        switch(val("profile","")){
            case "AV1":return "mp4 mkv webm";
            case "YouTube":return "mp4 webm mov avi wmv flv";
            case "Facebook":return "mp4 mov webm avi wmv";
            case "Vimeo":return "mp4 mov webm wmv";
            case "Likee":return "mp4 mov 3gp";
            case "Instagram":case "TikTok":case "Amazon":case "eBay":return "mp4 mov";
            default:return "mp4 mkv mov webm m4v ts m2ts mts vob avi mpeg mpg f4v flv asf wmv ogv 3gp gif";
        }
    }
    String resolutions(){
        switch(val("profile","")){
            case "YouTube":return "4320p 2160p 1440p 1080p 720p 480p 360p 240p";
            case "Vimeo":return "4320p 2160p 1440p 1080p 720p 480p 360p";
            case "Facebook":return "1080p 720p 480p 360p 240p";
            case "Likee":return "1080p 720p 640p 540p 360p";
            case "TikTok":return "1080p 720p 540p 360p";
            case "Instagram":case "Amazon":case "eBay":return "1080p 720p 480p 360p";
            default:return "4320p 2160p 1440p 1200p 1080p 960p 720p 640p 540p 480p 360p 320p 240p 144p";
        }
    }
    void av1Profile(){
        for(String key:"acodec abitrate fps width height tenbit hdr".split(" "))opts.remove(key);
        opts.put("profile","AV1");opts.put("format","mp4");opts.put("vcodec","av1");
        if("4".equals(opts.get("mode")))opts.put("mode","0");
    }
    void profile(){
        String[] names={"Manual","YouTube","Facebook","Vimeo","Instagram","Likee","TikTok","Amazon","eBay","AV1"};
        row("Profile",val("profile","Manual"),()->choose("Start with a profile",names,k->{
            if(k==0){opts.remove("profile");refresh();return;}
            if("AV1".equals(names[k])){av1Profile();refresh();return;}
            opts.remove("tenbit");opts.remove("hdr");
            opts.put("profile",names[k]);opts.put("format","mp4");opts.put("vcodec","h264high");opts.put("acodec","aac");
            opts.put("abitrate","192");opts.put("fps","30");opts.put("quality","3");opts.put("width",k==4||k==5||k==6?"1080":"1920");opts.put("height",k==4||k==5||k==6?"1920":"1080");refresh();
        }));
    }
    void resolution(){
        String value=opts.containsKey("width")?opts.get("width")+" × "+val("height","Auto"):opts.containsKey("height")?opts.get("height")+"p":"Original";
        row("Resolution",value,()->{
            String[] presets=("Original Custom "+resolutions()).split(" ");
            choose("Resolution",presets,i->{
                if(i==1)prompt("Custom width × height","1920x1080","",x->{
                    if(x.isEmpty()){opts.remove("width");opts.remove("height");refresh();return;}
                    String[] parts=x.toLowerCase(Locale.ROOT).split("[x× ]+");
                    try{int w=Integer.parseInt(parts[0]),h=Integer.parseInt(parts[1]);
                        if(w<2||h<2||w>16384||h>16384||w%2!=0||h%2!=0)throw new Exception();
                        opts.put("width",""+w);opts.put("height",""+h);refresh();
                    }catch(Exception e){toast("Use two even dimensions, for example 1920x1080.");}
                });else{opts.remove("width");set("height",i==0?"":presets[i].replace("p",""));}
            });
        });
    }
    void estimate(Media m){
        if(m.input.duration<=0||m.input.width<=0)return;
        int h=n(opts,"height",m.input.height),w=n(opts,"width",(int)(h*m.input.width/(double)Math.max(1,m.input.height)));
        double sec=m.input.duration;
        try{
            if(joins(tool)||tool.equals("intro")){
                sec=0;for(String path:sources){if(!media.containsKey(path))return;sec+=media.get(path).input.duration;}
                if(tool.equals("intro"))return;
            }
            if(opts.containsKey("ranges")){sec=0;for(double[] r:Commands.ranges(opts.get("ranges"),m.input.duration,yes(opts,"remove")))sec+=r[1]-r[0];}
            sec/=d(opts,"speed",1);
            int q=n(opts,"quality",tool.equals("compress")?1:2);
            int a=val("acodec","").equals("none")||!m.input.hasAudio?0:n(opts,"abitrate",192);
            int[] plan=Planner.plan(w,h,(int)d(opts,"fps",m.input.fps),(long)(sec*1000),(long)(d(opts,"target",0)*1024),m.videoKbps,a,q<2?0:q==2?1:2,n(opts,"mode",0),false,false,val("vcodec","").matches("hevc|h265|libkvazaar")?1:val("vcodec","").equals("av1")?2:0);
            double mb=opts.containsKey("vbitrate")?(a+n(opts,"vbitrate",0))*sec/8388.608:plan[4]/1024.0;
            if(plan[5]==1)hint("The target is too small for this audio bitrate and duration.");
            else hint(String.format(Locale.US,"Estimated size  ≈  %.1f MiB%s",mb,sources.size()>1&&!joins(tool)?" for the first file":""));
        }catch(Exception ignored){}
    }
    void run(boolean preview){
        if(running){go(4);return;}
        if(studio.active()&&!studio.canExport())return;
        if(joins(tool)&&sources.size()<2){toast("Select at least two files.");return;}
        if(tool.equals("intro")&&!opts.containsKey("intro")&&!opts.containsKey("outro")){toast("Choose an opening or closing clip.");return;}
        if(tool.matches("cut|acut")&&!any(opts,"parts segment ranges")){toast("Choose a range or split the file into parts.");return;}
        if(opts.containsKey("parts")&&n(opts,"parts",0)<2||opts.containsKey("segment")&&d(opts,"segment",0)<=0){toast("Choose two or more parts, or a positive duration.");return;}
        if(tool.equals("reverse")&&val("reverseVideo","true").equals("false")&&!yes(opts,"reverseAudio")){toast("Choose video or audio to reverse.");return;}
        if(!preview&&Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0&&!prefs.getBoolean("asked",false)){
            prefs.edit().putBoolean("asked",true).apply();requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},21);return;
        }
        HashMap<String,String> p=new HashMap<>(opts);p.put("preview",""+preview);p.put("tree",prefs.getString("tree",""));
        Intent i=new Intent(this,ExportService.class).putExtra("tool",tool).putStringArrayListExtra("uris",new ArrayList<>(sources)).putExtra("options",new JSONObject(p).toString());
        if(studio.active())studio.export(i,p,preview);
        try{
            sawPreview=false;long before=started;
            startForegroundService(i);
            ui.postDelayed(new Runnable(){int tries;public void run(){if(isDestroyed())return;if(started==before&&++tries<50){ui.postDelayed(this,100);return;}if(started!=before)go(4);else toast("Export service could not start.");}},100);
        }catch(Exception e){toast(message(e));}
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){super.onRequestPermissionsResult(code,permissions,results);if(code==21&&!sources.isEmpty())run(false);}
    void progress(int revision){
        gap(body,20);TextView name=text(status,21,ink,true);body.addView(name);gap(body,22);
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);bar.setMax(100);bar.setProgressTintList(ColorStateList.valueOf(accent));body.addView(bar,F,dp(13));gap(body,10);
        TextView details=text("",15,muted,false);body.addView(details,F,W);gap(body,25);
        boolean working=running;
        Runnable poll=new Runnable(){public void run(){
            if(revision!=generation||isDestroyed())return;
            if(working!=running){refresh();return;}
            name.setText(status);bar.setProgress(pct);
            long secs=Math.max(0,((working?SystemClock.elapsedRealtime():finished)-started)/1000);
            details.setText(route+"\n"+pct+"%    ·    "+time(secs)+" elapsed"+(working&&pct>1?"    ·    ~"+time(secs*(100.0/pct-1))+" left":""));
            if(working)ui.postDelayed(this,400);
        }};ui.post(poll);
        if(working){
            body.addView(button("Continue in background",true,this::home),F,W);gap(body,8);
            body.addView(button("Stop export",false,()->new AlertDialog.Builder(this).setMessage("Stop the current export and cancel remaining files?").setPositiveButton("Stop",(d,i)->stopJob()).setNegativeButton("Keep going",null).show()),F,W);
        }else{
            if(!error.isEmpty())hint(error);
            if(!previewPath.isEmpty()){
                Uri uri=Uri.fromFile(new File(previewPath));body.addView(button("Play sample",true,()->play(uri)),F,W);
                if(!sawPreview){sawPreview=true;ui.post(()->{if(!isDestroyed()&&page==4&&hasWindowFocus())play(uri);});}
                hint("Preview uses a short compatible encode. Final quality, codec and file size can differ.");
            }else if(successes>0)body.addView(button("View files",true,this::exports),F,W);
            gap(body,9);if(!sources.isEmpty())body.addView(button(editing()?"Back to editor":"Back to settings",false,()->go(3)),F,W);
            gap(body,9);body.addView(button("Done",false,()->{
                if(!studio.active()){sources.clear();media.clear();thumbs.clear();}
                home();
            }),F,W);
        }
    }
}
