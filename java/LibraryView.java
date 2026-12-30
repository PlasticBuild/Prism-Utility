package com.plasticbuild.prism;

import android.app.AlertDialog;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.webkit.MimeTypeMap;
import android.net.Uri;
import android.os.Environment;
import android.provider.*;
import android.text.*;
import android.util.LruCache;
import android.util.Size;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

import org.json.JSONObject;

import java.io.*;
import java.text.DateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** File browser, recent documents and app-owned export history. */
public final class LibraryView {
    private static final String HISTORY = "prism_exports";
    private static final String DIR = Environment.DIRECTORY_DOWNLOADS + "/Prism/";
    private static final String NAME = OpenableColumns.DISPLAY_NAME;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final ExecutorService thumbs = Executors.newFixedThreadPool(2);
    private static final ExecutorService edits = Executors.newSingleThreadExecutor();
    private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getAllocationByteCount(); }
    };

    static SharedPreferences history(Context c) { return c.getSharedPreferences(HISTORY, Context.MODE_PRIVATE); }

    private static String displayName(ContentResolver cr, Uri uri, String fallback) {
        try (Cursor c = cr.query(uri, new String[]{NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
        } catch (RuntimeException ignored) {}
        return fallback;
    }

    private static String uniqueName(ContentResolver cr, Uri tree, String name) throws IOException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        HashSet<String> existing = new HashSet<>();
        try (Cursor c = cr.query(children, new String[]{NAME}, null, null, null)) {
            if (c == null) throw new IOException("Cannot access output folder");
            while (c.moveToNext()) {
                if (!c.isNull(0)) existing.add(c.getString(0).toLowerCase(Locale.ROOT));
            }
        }
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        String result = name;
        for (int n=1; existing.contains(result.toLowerCase(Locale.ROOT)); n++) result = stem + " (" + n + ")" + ext;
        return result;
    }

    private static boolean deleteFile(ContentResolver cr, Uri uri, boolean saf) throws IOException {
        return saf ? DocumentsContract.deleteDocument(cr,uri) : cr.delete(uri, null, null) > 0;
    }

    private static void check(BooleanSupplier cancel) {
        if (cancel.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    /** Always allocate a new URI. Never open an existing document for replacement. */
    public static Uri save(Context ctx, File output, String name, String mime, String tree,
                           String details, BooleanSupplier cancelled) throws Exception {
        check(cancelled);
        if (!output.isFile() || output.length() == 0) throw new IOException("Encoder produced no data");
        name = name.replace('/', '_').replace('\\', '_').trim();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) throw new IOException("Invalid output name");
        // Generic text, office, image, archive and PDF exports share this sink.
        mime=mime==null?"":mime.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
        if (!mime.matches("[a-z0-9_+.-]+/[a-z0-9_+.-]+") || mime.equals("application/octet-stream")) {
            String ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
            mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (mime==null) mime="application/octet-stream";
        }
        ContentResolver cr = ctx.getContentResolver();
        boolean saf = !TextUtils.isEmpty(tree);
        Uri dest;
        if (saf) {
            Uri root = Uri.parse(tree);
            Uri folder = DocumentsContract.buildDocumentUriUsingTree(root, DocumentsContract.getTreeDocumentId(root));
            dest = DocumentsContract.createDocument(cr, folder, mime, uniqueName(cr,root,name));
        } else {
            ContentValues data = new ContentValues();
            data.put(NAME, name);
            data.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            data.put(MediaStore.MediaColumns.RELATIVE_PATH, DIR);
            data.put(MediaStore.MediaColumns.IS_PENDING, 1);
            dest = cr.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), data);
        }
        if (dest == null) throw new IOException("Could not create output file");
        boolean done = false;
        try {
            try (InputStream input = new FileInputStream(output);
                 OutputStream stream = cr.openOutputStream(dest, "w")) {
                if (stream == null) throw new IOException("Cannot write to output folder");
                byte[] block = new byte[512 * 1024];
                for (int n; (n = input.read(block)) != -1;) {
                    check(cancelled);
                    stream.write(block, 0, n);
                }
                stream.flush();
            }
            check(cancelled);
            if (!saf) {
                ContentValues published = new ContentValues();
                published.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (cr.update(dest, published, null, null) <= 0) throw new IOException("Unable to publish output");
            }
            String key = UUID.randomUUID().toString();
            JSONObject meta = new JSONObject().put("uri", dest.toString()).put("name", displayName(cr,dest,name))
                    .put("mime", mime).put("size", output.length()).put("when", System.currentTimeMillis())
                    .put("tree", saf ? tree : "").put("details",details);
            check(cancelled);
            history(ctx).edit().putString(key, meta.toString()).apply();
            FileHistory.note(ctx,meta);
            done = true;
            return dest;
        } finally {
            if (!done) try { deleteFile(cr, dest, saf); } catch (Exception ignored) {}
        }
    }

    private static final class Item {
        final JSONObject json;
        final String key, name, mime, tree;
        final Uri uri;
        final long time, bytes;
        final int group;
        final boolean directory,local;
        Item(String id, String raw) throws Exception {
            key=id;
            json=new JSONObject(raw);
            uri=Uri.parse(json.getString("uri"));
            name=json.getString("name");
            if(!"content".equals(uri.getScheme()))throw new IOException();
            mime=FileHistory.type(name,json.getString("mime"));
            directory=json.optBoolean("folder");local=SharedFiles.AUTHORITY.equals(uri.getAuthority());
            tree=json.optString("tree");
            time=json.getLong("when");
            bytes=json.getLong("size");
            group=mime.startsWith("video/")?1:mime.startsWith("audio/")?2:mime.startsWith("image/")?3:4;
        }
        String size(Context c) { return bytes<0?"Unknown size":android.text.format.Formatter.formatFileSize(c, bytes); }
        String date() { return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(time)); }
        String ext() { int dot=name.lastIndexOf('.'); return dot>0 ? name.substring(dot) : ""; }
    }

    public static View create(Main a) { return new Browser(a).view(); }

    static final class Browser extends BaseAdapter implements SharedPreferences.OnSharedPreferenceChangeListener {
        final Main a;
        final SharedPreferences prefs;
        final SharedPreferences saved,recent,folders;
        final ArrayList<Item> all = new ArrayList<>(), shown = new ArrayList<>();
        final String[] sortLabels = {"Newest first", "Oldest first", "Largest first", "Smallest first", "Name A–Z", "Name Z–A"};
        final String[] categories = {"All", "Video", "Audio", "Images", "Documents"};
        final String[] sections = {"All", "Storage", "File tools"};
        static final int STORAGE_ONLY=1, TOOLS_ONLY=2;
        final TextView[] chips = new TextView[categories.length];
        HorizontalScrollView scroller;
        boolean centerChip;
        final GridView list;
        final FrameLayout body;
        ScrollView storageScroll;
        LinearLayout storageContent;
        View fileTools;
        int toolWidth, storageY;
        final TextView sort, layout, notice;
        final EditText search;
        final LinearLayout blank;
        final TextView action;
        boolean grid;
        int order, kind = 0;
        int dp(int value) { return a.dp(value); }
        Browser(Main main) {
            a=main;
            prefs=a.getSharedPreferences("prism_file_view", Context.MODE_PRIVATE);
            saved=history(a);recent=FileHistory.recent(a);folders=FileHistory.folders(a);
            tab=a.fileState.getInt("tab",ALL);kind=a.fileState.getInt("kind");
            restore=a.fileState.getInt("pos",0);
            storageY=a.fileState.getInt("storageY",0);
            var chain=a.fileState.getStringArrayList("folders");
            if(chain!=null)for(String json:chain)try{path.add(new Item(new JSONObject(json).getString("uri"),json));}catch(Exception e){path.clear();break;}
            if(everLocal()&&!Environment.isExternalStorageManager()){
                path.clear();
                if(tab==ALL)kind=0;
            }
            grid=prefs.getBoolean("grid",false);
            order=prefs.getInt("order"+tab,tab==ALL?4:prefs.getInt("order",0));
            body=new FrameLayout(a);
            list=new GridView(a){
                @Override protected void onMeasure(int w,int h){
                    // The root contains only storage locations. Let the shared scroll view
                    // scroll those cards and the tools together, even in short windows.
                    if(storageScroll!=null&&MeasureSpec.getMode(h)==MeasureSpec.UNSPECIFIED)
                        h=MeasureSpec.makeMeasureSpec(MEASURED_SIZE_MASK,MeasureSpec.AT_MOST);
                    super.onMeasure(w,h);
                }
            };
            list.setSelector(android.R.color.transparent);
            list.setHorizontalSpacing(dp(10));
            list.setVerticalSpacing(dp(10));
            list.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
            list.setClipToPadding(false);
            list.setOnItemClickListener((parent,v,pos,id) -> launch(shown.get(pos)));
            list.setOnItemLongClickListener((parent,v,pos,id) -> { menu(shown.get(pos)); return true; });
            search=new EditText(a);
            search.setSingleLine(true);
            search.setHint("Search files");
            search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            search.setTextColor(a.ink);
            search.setHintTextColor(a.muted);
            search.setTextSize(15);
            search.setPadding(dp(16),0,dp(12),0);
            search.setBackground(a.round(a.panel,17));
            search.setText(a.fileState.getString("query",""));
            search.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence t,int start,int count,int after) {}
                public void onTextChanged(CharSequence t,int start,int before,int count) {}
                public void afterTextChanged(Editable t) { filter(); scrollToStart(); }
            });
            layout=button("",14);
            layout.setOnClickListener(v -> {
                grid=!grid;
                prefs.edit().putBoolean("grid",grid).apply();
                arrange();
            });
            sort=button("",13);
            sort.setMinHeight(dp(43));
            sort.setMaxWidth(dp(Math.min(180,Math.max(82,a.contentWidth()/3))));
            sort.setPadding(dp(8),0,dp(8),0);
            sort.setOnClickListener(v -> new AlertDialog.Builder(a).setTitle("Sort files")
                    .setSingleChoiceItems(sortLabels,order,(dialog,n) -> {
                        order=n;
                        prefs.edit().putInt("order"+tab,n).apply();
                        filter();
                        dialog.dismiss();
                        list.setSelection(0);
                    }).show());
            blank=row(true);
            blank.setGravity(Gravity.CENTER);
            notice=a.text("",16,a.muted,false);
            notice.setGravity(Gravity.CENTER);
            notice.setPadding(0,dp(12),0,dp(18));
            blank.addView(notice,MATCH,WRAP);
            action=button("",15);
            action.setBackground(a.round(a.soft,24));
            blank.addView(action,dp(190),dp(48));
        }

        LinearLayout row(boolean vertical) {
            LinearLayout r=new LinearLayout(a);
            r.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            return r;
        }
        TextView button(String s,float size) {
            TextView t=a.text(s,size,a.accent,true);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            return t;
        }
        LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0,MATCH,1f); }

        View view() {
            LinearLayout root=row(true);
            root.setPadding(dp(14),dp(4),dp(14),0);
            LinearLayout bar=row(false);
            boolean inline=a.contentWidth()>=Math.max(580,Math.round(530*a.getResources().getConfiguration().fontScale));
            storageBar(root,inline?bar:root);
            bar.addView(search,weight());
            var toggleSize=new LinearLayout.LayoutParams(dp(84),MATCH);
            toggleSize.leftMargin=dp(8);
            bar.addView(layout,toggleSize);
            layout.setBackground(a.round(a.panel,17));
            var searchSize=new LinearLayout.LayoutParams(MATCH,dp(48));
            if(!inline)searchSize.topMargin=dp(8);
            root.addView(bar,searchSize);
            tools=row(false);
            tools.setPadding(0,dp(8),0,0);
            scroller=new HorizontalScrollView(a){
                @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
                    super.onLayout(changed,l,t,r,b);
                    if(changed||centerChip){
                        centerChip=false;
                        TextView chip=chips[kind];
                        scrollTo(chip.getLeft()-(getWidth()-chip.getWidth())/2,0);
                    }
                }
            };
            scroller.setContentDescription("File categories");
            scroller.setHorizontalScrollBarEnabled(false);
            LinearLayout filters=row(false);
            scroller.addView(filters,WRAP,WRAP);
            for (int i=0;i<chips.length;i++) {
                int index=i;
                chips[i]=button(categories[i],14);
                a.tap(chips[i],()->{
                    search.clearFocus();
                    a.getSystemService(android.view.inputmethod.InputMethodManager.class)
                            .hideSoftInputFromWindow(search.getWindowToken(),0);
                    kind=index;filter();scrollToStart();
                });
                var chipSize=new LinearLayout.LayoutParams(WRAP,WRAP);
                if(i>0)chipSize.setMarginStart(dp(7));
                filters.addView(chips[i],chipSize);
            }
            tools.addView(scroller,new LinearLayout.LayoutParams(0,WRAP,1));
            var sortSize=new LinearLayout.LayoutParams(WRAP,WRAP);
            sortSize.setMarginStart(dp(7));
            tools.addView(sort,sortSize);
            root.addView(tools,MATCH,WRAP);
            arrangeBody();
            var bodySize=new LinearLayout.LayoutParams(MATCH,0,1);
            // Keep the same gap when a storage search temporarily hides the filters.
            bodySize.topMargin=dp(12);
            root.addView(body,bodySize);
            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                public void onViewAttachedToWindow(View v) { attached=true;
                    for(var p:List.of(saved,recent,folders))p.registerOnSharedPreferenceChangeListener(Browser.this);reload(); }
                public void onViewDetachedFromWindow(View v) { attached=false;ticket++;
                    for(var p:List.of(saved,recent,folders))p.unregisterOnSharedPreferenceChangeListener(Browser.this); }
            });
            root.addOnLayoutChangeListener((v,l,t,r,b,oldL,oldT,oldR,oldB) -> {
                if (r-l != oldR-oldL) {
                    list.setNumColumns(columns(r-l));
                    sizeTools(r-l-v.getPaddingLeft()-v.getPaddingRight());
                }
            });
            arrange();
            return root;
        }

        // Use a single scrolling surface per destination. Large directories, Recent and
        // Exports keep the ordinary bounded GridView so they only inflate visible cards.
        void arrangeBody(){
            boolean storage=tab==ALL&&root();
            if(body.getChildCount()!=0&&storage==(storageScroll!=null))return;
            body.removeAllViews();
            if(storageContent!=null)storageContent.removeAllViews();
            list.setPadding(0,0,0,dp(storage?12:24));
            list.setVerticalScrollBarEnabled(!storage);
            if(storage){
                storageScroll=new ScrollView(a){
                    @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
                        super.onLayout(changed,l,t,r,b);
                        if(!loading&&storageY>0){scrollTo(0,storageY);storageY=0;}
                    }
                };
                storageContent=row(true);
                storageContent.addView(list,MATCH,WRAP);
                storageContent.addView(blank,MATCH,WRAP);
                storageContent.setPadding(0,0,0,dp(16));
                sizeTools(body.getWidth()>0?body.getWidth():dp(a.contentWidth()-28));
                storageScroll.addView(storageContent,MATCH,WRAP);
                body.addView(storageScroll,MATCH,MATCH);
            }else{
                storageScroll=null;storageContent=null;fileTools=null;storageY=0;
                body.addView(list,MATCH,MATCH);
                body.addView(blank,MATCH,MATCH);
            }
        }
        void sizeTools(int width){
            if(storageContent==null||width<=0||(fileTools!=null&&toolWidth==width))return;
            if(fileTools!=null)storageContent.removeView(fileTools);
            toolWidth=width;
            fileTools=Dashboard.fileTools(a,width/a.getResources().getDisplayMetrics().density);
            storageContent.addView(fileTools,MATCH,WRAP);
            fileTools.setVisibility(kind!=STORAGE_ONLY&&search.length()==0?View.VISIBLE:View.GONE);
        }

        int columns(int w) { return grid ? Math.max(2, Math.min(9,(w-dp(18))/dp(164))) : 1; }
        void arrange() {
            layout.setText(grid ? "☰  List" : "⊞  Grid");
            layout.setContentDescription(grid ? "Switch to list" : "Switch to grid");
            list.setNumColumns(columns(list.getWidth()+dp(28)));
            list.setAdapter(this);
        }

        @Override public void onSharedPreferenceChanged(SharedPreferences p,String key){
            if(!attached)return;
            if((p==recent&&tab==RECENT)||(p==saved&&tab==EXPORTS)||(p==folders&&tab==ALL&&root()))reload();
        }
        static final int ALL=0, RECENT=1, EXPORTS=2, PICK=811, ADD=812, ALLOW=813;
        final String[] titles={"All Files","Recent","Exports"};
        final TextView[] tabs=new TextView[3];
        final ArrayList<Item> path=new ArrayList<>();
        LinearLayout locations,tools;
        int selection;
        TextView up;
        int tab, ticket, restore;
        boolean attached,loading,permission;
        String problem="";
        boolean root(){return path.isEmpty();}
        Item folder(){return root()?null:path.get(path.size()-1);}
        void remember(){
            var b=a.fileState;
            b.putInt("tab",tab); b.putString("query",search.getText().toString());
            b.putInt("kind",kind);b.putInt("pos",Math.max(0,list.getFirstVisiblePosition()));
            b.putInt("storageY",storageScroll==null?0:storageScroll.getScrollY());
            ArrayList<String> chain=new ArrayList<>();
            for(Item it:path)chain.add(it.json.toString());
            b.putStringArrayList("folders",chain);
        }
        void resume(){
            if(!attached)return;
            boolean now=Environment.isExternalStorageManager();
            if(everLocal()&&!now){
                path.clear();
                if(tab==ALL)kind=0;
            }
            if(tab==ALL||permission!=now)reload();
        }
        boolean everLocal(){return !root()&&SharedFiles.AUTHORITY.equals(folder().uri.getAuthority());}
        void scrollToStart(){
            selection++;list.setSelection(0);storageY=0;
            if(storageScroll!=null)storageScroll.scrollTo(0,0);
        }
        void resetFilters(){
            kind=0;restore=0;
            if(search.length()!=0)search.setText("");
            else{filter();scrollToStart();}
        }
        void switchTo(int section){
            tab=section;order=prefs.getInt("order"+tab,tab==ALL?4:0);resetFilters();reload();
        }
        boolean back(){
            if(search.length()>0){search.setText("");return true;}
            if(kind!=0){resetFilters();return true;}
            if(tab==ALL&&!root()){path.remove(path.size()-1);resetFilters();reload();return true;}
            return false;
        }
        void enter(Item folder){
            if(folder.local&&!Environment.isExternalStorageManager()){requestStorage();return;}
            path.add(folder);resetFilters();reload();
        }
        void requestStorage(){
            new AlertDialog.Builder(a).setTitle("Browse shared storage?")
                .setMessage("Android’s All files access lets Prism read and change files in shared storage. Prism uses it to browse folders and open your selections. You can also choose individual files or add a folder without granting this permission.")
                .setPositiveButton("Open settings",(d,w)->{
                    try{a.startActivityForResult(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:"+a.getPackageName())),ALLOW);}
                    catch(Exception e){
                        try{a.startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),ALLOW);}
                        catch(Exception denied){a.toast("Use Choose file or Add folder to continue.");}
                    }
                }).setNeutralButton("Choose file",(d,w)->pick(false)).setNegativeButton("Cancel",null).show();
        }
        void pick(boolean tree){
            var intent=new Intent(tree?Intent.ACTION_OPEN_DOCUMENT_TREE:Intent.ACTION_OPEN_DOCUMENT);
            if(!tree)intent.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try{a.startActivityForResult(intent,tree?ADD:PICK);}
            catch(Exception e){a.toast("No document picker is available.");}
        }
        boolean result(int code,int ok,Intent data){
            if(code==ALLOW){resume();return true;}
            if(code!=PICK&&code!=ADD)return false;
            if(ok!=android.app.Activity.RESULT_OK||data==null)return true;
            Uri uri=data.getData();
            if(uri==null||!"content".equals(uri.getScheme()))return true;
            if(code==ADD)try{a.getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
            catch(Exception e){if(code==ADD){a.toast("Could not keep folder access. Try another folder.");return true;}}
            if(code==ADD){
                try{
                    Uri doc=DocumentsContract.buildDocumentUriUsingTree(uri,DocumentsContract.getTreeDocumentId(uri));
                    var entry=folderData(doc,DocumentsContract.getTreeDocumentId(uri),uri.toString());
                    String caption=entry.getString("name");
                    FileHistory.io.execute(()->{
                        try{
                            entry.put("name",displayName(a.getContentResolver(),doc,caption));
                            folders.edit().putString(uri.toString(),entry.toString()).apply();
                            a.ui.post(()->{
                                if(!attached||tab!=ALL)return;
                                try{path.clear();enter(new Item(uri.toString(),entry.toString()));}
                                catch(Exception ex){reload();}
                            });
                        }catch(Exception ex){message("Can’t open this folder.");}
                    });
                }catch(Exception e){a.toast("Select a folder to browse.");}
            }else FileHistory.io.execute(()->{
                try{
                    JSONObject file=FileHistory.describe(a,uri);
                    Item it=new Item(uri.toString(),file.toString());
                    a.ui.post(()->{if(attached)launch(it);});
                }catch(Exception e){message("Can’t read the selected file.");}
            });
            return true;
        }
        void launch(Item it){
            if(it.directory){enter(it);return;}
            FileTools.show(a,it.uri,it.name,it.mime,it.bytes);
        }
        static JSONObject folderData(Uri uri,String name,String tree)throws Exception{
            return FileHistory.metadata(uri,name,DocumentsContract.Document.MIME_TYPE_DIR,0,0)
                .put("folder",true).put("tree",tree);
        }
        void storageBar(LinearLayout root,LinearLayout actions){
            var nav=row(false);nav.setBackground(a.round(a.panel,19));nav.setPadding(dp(4),dp(4),dp(4),dp(4));
            boolean compact=a.inlineFilesHeader();
            if(compact){
                TextView heading=a.text("Files",18,a.ink,true);
                heading.setAccessibilityHeading(true);
                heading.setGravity(Gravity.CENTER_VERTICAL);
                heading.setPadding(dp(10),0,dp(10),0);
                nav.addView(heading,WRAP,MATCH);
            }
            for(int i=0;i<titles.length;i++){
                final int n=i;
                tabs[i]=button(titles[i],15);
                tabs[i].setContentDescription(titles[i]);
                tabs[i].setOnClickListener(v->switchTo(n));
                nav.addView(tabs[i],weight());
            }
            if(compact)nav.addView(a.ico(13,"Settings",()->a.go(2)),dp(44),dp(44));
            root.addView(nav,MATCH,dp(52));a.gap(root,8);
            locations=row(false);
            var pickOne=button("Choose file",14);pickOne.setOnClickListener(v->pick(false));
            var pickTree=button("Add folder",14);pickTree.setOnClickListener(v->pick(true));
            locations.addView(pickOne,weight());locations.addView(pickTree,weight());
            up=button("",15);up.setGravity(Gravity.CENTER_VERTICAL);
            up.setContentDescription("Up one folder");up.setOnClickListener(v->{
                if(!root())path.remove(path.size()-1);
                resetFilters();reload();
            });
            // Share the search row on a wide device to leave more room for file cards.
            for(View control:List.of(locations,up)){
                boolean inline=actions!=root;
                var params=new LinearLayout.LayoutParams(inline?dp(Math.min(350,a.contentWidth()*45/100)):MATCH,dp(44));
                if(inline)params.setMarginEnd(dp(8));
                actions.addView(control,params);
            }
        }
        void updateTabs(){
            arrangeBody();
            for(int i=0;i<titles.length;i++){
                boolean active=tab==i;
                tabs[i].setBackground(active?a.round(a.soft,16):null);
                tabs[i].setTextColor(active?a.accent:a.muted);tabs[i].setSelected(active);
            }
            locations.setVisibility(tab==ALL&&root()?View.VISIBLE:View.GONE);
            up.setVisibility(tab==ALL&&!root()?View.VISIBLE:View.GONE);
            if(!root())up.setText("‹   "+folder().name);
        }
        List<Item> directory(Item at,boolean allowed)throws Exception{
            var found=new ArrayList<Item>();
            if(at==null){
                var manager=a.getSystemService(android.os.storage.StorageManager.class);
                for(var volume:manager.getStorageVolumes()){
                    File dir=volume.getDirectory();
                    if(dir==null)continue;
                    String label=volume.isPrimary()?"Internal storage":volume.getDescription(a);
                    Uri uri=SharedFiles.uri(dir.getCanonicalFile());
                    found.add(new Item(uri.toString(),folderData(uri,label,"").toString()));
                }
                for(var e:folders.getAll().entrySet()){
                    try{found.add(new Item(e.getKey(),(String)e.getValue()));}catch(Exception ignored){}
                }
                return found;
            }
            if(at.local){
                if(!allowed)throw new IOException();
                File dir=SharedFiles.resolve(a,at.uri);
                File[] children=dir.listFiles();
                if(children==null)throw new IOException();
                for(File file:children){
                    if(Thread.currentThread().isInterrupted())break;
                    if(file.isHidden()||!file.canRead())continue;
                    boolean folder=file.isDirectory();
                    if(!folder&&!file.isFile())continue;
                    if(dir.getName().equalsIgnoreCase("Android")&&file.getName().matches("(?i)data|obb"))continue;
                    Uri uri=SharedFiles.uri(file);
                    JSONObject info=folder?folderData(uri,file.getName(),""):
                        FileHistory.metadata(uri,file.getName(),null,file.length(),file.lastModified());
                    found.add(new Item(uri.toString(),info.toString()));
                }
            }else{
                Uri tree=Uri.parse(at.tree);
                Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getDocumentId(at.uri));
                String[] columns={"document_id",NAME,"mime_type",OpenableColumns.SIZE,"last_modified"};
                try(Cursor c=a.getContentResolver().query(children,columns,null,null,null)){
                    if(c==null)throw new IOException();
                    while(c.moveToNext()){
                        if(c.isNull(0)||c.isNull(1))continue;
                        Uri uri=DocumentsContract.buildDocumentUriUsingTree(tree,c.getString(0));
                        String name=c.getString(1),mime=c.getString(2);
                        boolean folder=DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                        JSONObject info=folder?folderData(uri,name,at.tree):
                            FileHistory.metadata(uri,name,mime,c.isNull(3)?-1:c.getLong(3),c.getLong(4)).put("tree",at.tree);
                        found.add(new Item(uri.toString(),info.toString()));
                    }
                }
            }
            return found;
        }

        void reload(){
            int serial=++ticket;
            if(storageScroll!=null&&restore<0&&!loading)storageY=storageScroll.getScrollY();
            problem="";loading=false;
            updateTabs();
            permission=Environment.isExternalStorageManager();
            int position=restore>=0?restore:Math.max(0,list.getFirstVisiblePosition());
            if(tab!=ALL){
                all.clear();
                var store=tab==RECENT?recent:saved;
                for(var entry:store.getAll().entrySet()){
                    try{all.add(new Item(entry.getKey(),(String)entry.getValue()));}catch(Exception ignored){}
                }
                filter();list.setSelection(position);restore=-1;return;
            }
            final var at=folder();final boolean allowed=permission;
            loading=true;all.clear();filter();
            a.workers.execute(()->{
                List<Item> result=null;
                try{result=directory(at,allowed);}catch(Exception ignored){}
                List<Item> items=result;
                a.ui.post(()->{
                    if(serial!=ticket||!attached)return;
                    loading=false;
                    if(items==null)problem="This folder isn’t available. Check access or choose it again.";
                    else all.addAll(items);
                    filter();list.setSelection(position);restore=-1;
                });
            });
        }
        void filter() {
            boolean storage=storageScroll!=null;
            String[] labels=storage?sections:categories;
            if(kind<0||kind>=labels.length)kind=0;
            // Search always matches file and folder names. Clearing it brings back the
            // selected root section, including the tools-only view.
            boolean searching=search.length()!=0;
            boolean toolsOnly=storage&&!searching&&kind==TOOLS_ONLY;
            tools.setVisibility(storage&&searching?View.GONE:View.VISIBLE);
            layout.setVisibility(toolsOnly?View.GONE:View.VISIBLE);
            list.setVisibility(toolsOnly?View.GONE:View.VISIBLE);
            sort.setVisibility(storage?View.GONE:View.VISIBLE);
            String sortLabel=sortLabels[order]+"  ▾";
            sort.setText(sort.getPaint().measureText(sortLabel)>sort.getMaxWidth()-dp(16)?"Sort  ▾":sortLabel);
            sort.setContentDescription("Sort files, "+sortLabels[order]);
            for (int i=0;i<chips.length;i++) {
                TextView chip=chips[i];
                chip.setVisibility(i<labels.length?View.VISIBLE:View.GONE);
                if(i>=labels.length)continue;
                if(!labels[i].contentEquals(chip.getText()))chip.setText(labels[i]);
                if(i==kind&&!chip.isSelected())centerChip=true;
                Dashboard.styleChip(a,chip,i==kind);
            }
            if(centerChip)scroller.requestLayout();
            String query=search.getText().toString().trim().toLowerCase(Locale.ROOT);
            if(fileTools!=null)fileTools.setVisibility(kind!=STORAGE_ONLY&&!searching?View.VISIBLE:View.GONE);
            shown.clear();
            for (Item item : all) {
                if(!storage&&kind!=0&&!item.directory&&item.group!=kind)continue;
                if (item.name.toLowerCase(Locale.ROOT).contains(query)) shown.add(item);
            }
            Comparator<Item> cmp;
            if (order < 2) cmp=Comparator.comparingLong(x -> x.time);
            else if (order < 4) cmp=Comparator.comparingLong(x -> x.bytes);
            else cmp=(x,y)->x.name.compareToIgnoreCase(y.name);
            Comparator<Item> files=order==0||order==2||order==5?cmp.reversed():cmp;
            shown.sort((x,y)->x.directory!=y.directory?(x.directory?-1:1):
                    x.directory?x.name.compareToIgnoreCase(y.name):files.compare(x,y));
            notifyDataSetChanged();
            blank.setVisibility(shown.isEmpty()&&!toolsOnly ? View.VISIBLE : View.GONE);
            if (shown.isEmpty()) {
                boolean filtered=kind!=0||search.length()>0;
                action.setVisibility(loading?View.GONE:View.VISIBLE);
                notice.setText(loading?"Loading…":!problem.isEmpty()?problem:filtered?"No matching files":
                    tab==RECENT?"Files you open or save in Prism will appear here.":
                    tab==EXPORTS?"Your exports will appear here.":root()?"Choose a file or folder to get started.":"This folder is empty.");
                action.setText(filtered?"Clear filters":tab==EXPORTS?"Explore tools":tab==ALL&&!root()?"Up one folder":"Choose file");
                action.setOnClickListener(v -> {
                    if(filtered)resetFilters();
                    else if(tab==EXPORTS)a.home();
                    else if(tab==ALL&&!root())back();
                    else pick(false);
                });
            }
        }

        @Override public int getCount() { return shown.size(); }
        @Override public Item getItem(int position) { return shown.get(position); }
        @Override public long getItemId(int position) { return position; }

        final class Cell {
            final LinearLayout root;
            final TextView title, meta, more, placeholder;
            final ImageView image;
            final Glyph folderIcon;
            final boolean compact = grid;
            Cell() {
                root=row(compact);
                root.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
                root.setTag(this);
                root.setPadding(dp(10),dp(10),dp(4),dp(10));
                root.setBackground(a.round(a.panel,20));
                FrameLayout preview=new FrameLayout(a);
                preview.setBackground(a.round(a.soft,13));
                preview.setClipToOutline(true);
                placeholder=button("",21);
                preview.addView(placeholder,MATCH,MATCH);
                image=new ImageView(a);
                image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                preview.addView(image,MATCH,MATCH);
                folderIcon=new Glyph(a,12,a.accent);
                var iconSize=new FrameLayout.LayoutParams(dp(30),dp(30),Gravity.CENTER);
                preview.addView(folderIcon,iconSize);
                folderIcon.setVisibility(View.GONE);
                LinearLayout.LayoutParams picture=new LinearLayout.LayoutParams(compact? MATCH : dp(66),dp(compact?100:58));
                picture.rightMargin=dp(compact?0:10);
                picture.bottomMargin=dp(compact?8:0);
                root.addView(preview,picture);
                LinearLayout info=row(false);
                LinearLayout labels=row(true);
                title=a.text("",compact?14:15,a.ink,true);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                meta=a.text("",12,a.muted,false);
                meta.setSingleLine(true);
                meta.setEllipsize(TextUtils.TruncateAt.END);
                meta.setPadding(0,dp(4),0,0);
                labels.addView(title,MATCH,WRAP);
                labels.addView(meta,MATCH,WRAP);
                info.addView(labels,new LinearLayout.LayoutParams(0,WRAP,1));
                more=button("⋮",23);
                more.setTextColor(a.muted);
                more.setFocusable(false);
                info.addView(more,dp(42),dp(48));
                root.addView(info, compact ? new LinearLayout.LayoutParams(MATCH,WRAP) : new LinearLayout.LayoutParams(0,WRAP,1));
            }

            void bind(Item item) {
                title.setText(item.name);
                meta.setText(item.directory?(item.local&&root()&&!permission?"Tap to allow access":root()?"Storage location":"Folder"):
                    item.size(a)+(compact||item.time<=0?"":"  ·  "+item.date()));
                more.setContentDescription("Options for " + item.name);
                more.setVisibility(item.directory&&(item.local||!root())?View.GONE:View.VISIBLE);
                more.setOnClickListener(v -> menu(item));
                String suffix=item.ext().replace(".","").toUpperCase(Locale.ROOT);
                placeholder.setTextSize(item.group==4?12:21);
                placeholder.setText(item.group==1?"▶":item.group==2?"♫":item.group==3?"▧":
                        suffix.length()>0&&suffix.length()<=6?suffix:"FILE");
                folderIcon.setVisibility(item.directory?View.VISIBLE:View.GONE);
                placeholder.setVisibility(item.directory?View.GONE:View.VISIBLE);
                if(item.directory){
                    image.setImageDrawable(null);image.setTag(null);return;
                }
                String tag=item.key;
                Bitmap found=cache.get(tag);
                image.setImageBitmap(found);
                image.setTag(tag);
                if(found!=null||item.group==4)return;
                Context context=a.getApplicationContext();
                java.lang.ref.WeakReference<ImageView> target=new java.lang.ref.WeakReference<>(image);
                thumbs.execute(() -> {
                    if (target.get()==null) return;
                    Bitmap result=cache.get(tag);
                    if (result==null) result=thumbnail(context,item);
                    if (result==null) return;
                    cache.put(tag,result);
                    Bitmap value=result;
                    ImageView v=target.get();
                    if (v!=null) v.post(() -> { if (tag.equals(v.getTag())) v.setImageBitmap(value); });
                });
            }
        }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            Cell cell=convertView==null ? null : (Cell)convertView.getTag();
            if (cell==null || cell.compact!=grid) cell=new Cell();
            cell.bind(shown.get(position));
            return cell.root;
        }

        void open(Item item, boolean share) {
            try {
                Intent i;
                if (share) {
                    i=new Intent(Intent.ACTION_SEND).setType(item.mime);
                    i.putExtra(Intent.EXTRA_STREAM,item.uri);
                    i.setClipData(ClipData.newRawUri(item.name,item.uri));
                } else i=new Intent(Intent.ACTION_VIEW).setDataAndType(item.uri,item.mime);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Intent picker=Intent.createChooser(i,share?"Share file":"Open with");
                if(!share)picker.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,new ComponentName[]{a.getComponentName()});
                a.startActivity(picker);
                if(!share)FileHistory.note(a,item.json);
            } catch (ActivityNotFoundException ex) { a.toast("No app is installed for this file type."); }
            catch (Exception ex) { a.toast("Cannot access this file. It may have moved."); }
        }

        boolean referencesTree(String tree){
            for(var store:List.of(recent,saved))for(Object raw:store.getAll().values()){
                try{if(new JSONObject(raw.toString()).getString("uri").startsWith(tree+"/"))return true;}
                catch(Exception ignored){}
            }
            return false;
        }
        void menu(Item item) {
            if(item.directory){
                if(!item.local&&root())new AlertDialog.Builder(a).setTitle("Remove folder shortcut?")
                    .setMessage("Files in this folder will stay on your device.")
                    .setPositiveButton("Remove",(d,i)->{
                        folders.edit().remove(item.tree).apply();
                        if(!item.tree.equals(a.prefs.getString("tree",""))&&!referencesTree(item.tree))try{
                            a.getContentResolver().releasePersistableUriPermission(Uri.parse(item.tree),Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        }catch(Exception ignored){}
                    }).setNegativeButton("Cancel",null).show();
                return;
            }
            final int section=tab;
            String[] options=section==EXPORTS?new String[]{"Open with…","Share","File info","Rename","Delete file","Remove from history"}:
                section==RECENT?new String[]{"Open with…","Share","File info","Remove from Recent"}:
                new String[]{"Open with…","Share","File info"};
            new AlertDialog.Builder(a).setTitle(item.name).setItems(options,(d,i) -> {
                switch(i) {
                    case 0: open(item,false); break;
                    case 1: open(item,true); break;
                    case 2: info(item); break;
                    case 3: if(section==RECENT)FileHistory.remove(a,item.uri);else rename(item); break;
                    case 4: confirmDelete(item,true); break;
                    case 5: confirmDelete(item,false); break;
                }
            }).show();
        }

        void info(Item item) {
            String directory = item.local?new File(item.uri.getLastPathSegment()).getParent():
                !item.tree.isEmpty()?DocumentsContract.getTreeDocumentId(Uri.parse(item.tree)):
                (tab==EXPORTS || item.json.has("details"))?DIR:item.uri.getAuthority();
            String body = item.size(a) + "  ·  " + item.mime + "\n"
                    + DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(new Date(item.time))
                    + "\n\n" + item.json.optString("details","") + "\n\nFolder\n" + directory;
            new AlertDialog.Builder(a).setTitle(item.name).setMessage(body)
                    .setPositiveButton("Done",null).setNeutralButton("Share",(d,w) -> open(item,true)).show();
        }

        void rename(Item item) {
            EditText field=new EditText(a);
            String ext=item.ext();
            field.setSingleLine(true);
            field.setText(item.name.substring(0,item.name.length()-ext.length()));
            field.selectAll();
            FrameLayout area=new FrameLayout(a);
            area.setPadding(dp(18),dp(8),dp(18),0);
            area.addView(field,MATCH,WRAP);
            AlertDialog dialog=new AlertDialog.Builder(a).setTitle("Rename file").setView(area)
                    .setPositiveButton("Rename",null).setNegativeButton("Cancel",null).show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String stem=field.getText().toString().trim();
                if (stem.isEmpty() || stem.startsWith(".") || stem.contains("/") || stem.contains("\\")
                        || stem.length()>180) {
                    field.setError("Enter a plain filename of up to 180 characters");
                    return;
                }
                String next=stem+ext;
                dialog.dismiss();
                if (next.equals(item.name)) return;
                edits.execute(() -> {
                    try {
                        ContentResolver cr=a.getContentResolver();
                        Uri uri=item.uri;
                        if (item.tree.isEmpty()) {
                            ContentValues change=new ContentValues();
                            change.put(NAME,next);
                            if (cr.update(uri,change,null,null)!=1) throw new IOException();
                        } else {
                            if (!uniqueName(cr,Uri.parse(item.tree),next).equals(next)) {
                                message("That filename is already in use.");
                                return;
                            }
                            uri=DocumentsContract.renameDocument(cr,uri,next);
                            if (uri==null) throw new IOException();
                        }
                        JSONObject updated=new JSONObject(item.json.toString())
                                .put("uri",uri.toString()).put("name",displayName(cr,uri,next));
                        saved.edit().putString(item.key,updated.toString()).apply();
                        FileHistory.remove(a,item.uri);FileHistory.note(a,updated);
                        message("File renamed");
                    } catch (Exception ex) { message("Could not rename the file. Check access to the folder."); }
                });
            });
        }

        void confirmDelete(Item item, boolean file) {
            new AlertDialog.Builder(a).setTitle(file ? "Delete file?" : "Remove from history?")
                    .setMessage(item.name + (file ? "\n\nThis will delete the saved file." : "\n\nThe saved file will stay on your device."))
                    .setNegativeButton("Cancel",null)
                    .setPositiveButton(file ? "Delete" : "Remove",(d,w) -> edits.execute(() -> {
                        try {
                            if (file && !deleteFile(a.getContentResolver(),item.uri,!item.tree.isEmpty())) throw new IOException();
                            saved.edit().remove(item.key).apply();
                            if(file)FileHistory.remove(a,item.uri);
                            cache.remove(item.key);
                            message(file ? "File deleted" : "Removed from history");
                        } catch (Exception ex) { message("Could not delete the file. Check folder access or remove it from history."); }
                    })).show();
        }
        void message(String text) {
            a.runOnUiThread(() -> { if (!a.isDestroyed() && !a.isFinishing()) a.toast(text); });
        }
    }

    private static Bitmap thumbnail(Context c,Item item) {
        try { return c.getContentResolver().loadThumbnail(item.uri,new Size(400,240),null); }
        catch (Exception ignored) {}
        if (item.group!=1) return null;
        try (MediaMetadataRetriever m=new MediaMetadataRetriever()) {
            m.setDataSource(c,item.uri);
            return m.getScaledFrameAtTime(-1,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,400,240);
        } catch (Exception ignored) { return null; }
    }
}
