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

/** App-owned export history. Files live in Downloads/Prism or a SAF directory. */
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

    private static SharedPreferences history(Context c) { return c.getSharedPreferences(HISTORY, Context.MODE_PRIVATE); }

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
        Item(String id, String raw) throws Exception {
            key=id;
            json=new JSONObject(raw);
            uri=Uri.parse(json.getString("uri"));
            name=json.getString("name");
            mime=json.getString("mime");
            tree=json.optString("tree");
            time=json.getLong("when");
            bytes=json.getLong("size");
            group=mime.startsWith("video/")?1:mime.startsWith("audio/")?2:mime.startsWith("image/")?3:4;
        }
        String size(Context c) { return android.text.format.Formatter.formatFileSize(c, bytes); }
        String date() { return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(time)); }
        String ext() { int dot=name.lastIndexOf('.'); return dot>0 ? name.substring(dot) : ""; }
    }

    public static View create(Main a) { return new Browser(a).view(); }

    private static final class Browser extends BaseAdapter implements SharedPreferences.OnSharedPreferenceChangeListener {
        final Main a;
        final SharedPreferences prefs;
        final SharedPreferences saved;
        final ArrayList<Item> all = new ArrayList<>(), shown = new ArrayList<>();
        final String[] sortLabels = {"Newest first", "Oldest first", "Largest first", "Smallest first", "Name A–Z", "Name Z–A"};
        final String[] categories = {"All", "Video", "Audio", "Images", "Documents"};
        final TextView[] chips = new TextView[categories.length];
        final GridView list;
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
            saved=history(a);
            grid=prefs.getBoolean("grid",false);
            order=prefs.getInt("order",0);
            list=new GridView(a);
            list.setSelector(android.R.color.transparent);
            list.setHorizontalSpacing(dp(10));
            list.setVerticalSpacing(dp(10));
            list.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
            list.setClipToPadding(false);
            list.setPadding(0,0,0,dp(24));
            list.setOnItemClickListener((parent,v,pos,id) -> open(shown.get(pos),false));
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
            search.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence t,int start,int count,int after) {}
                public void onTextChanged(CharSequence t,int start,int before,int count) {}
                public void afterTextChanged(Editable t) { filter(); }
            });
            layout=button("",14);
            layout.setOnClickListener(v -> {
                grid=!grid;
                prefs.edit().putBoolean("grid",grid).apply();
                arrange();
            });
            sort=button("",13);
            sort.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            sort.setOnClickListener(v -> new AlertDialog.Builder(a).setTitle("Sort files")
                    .setSingleChoiceItems(sortLabels,order,(dialog,n) -> {
                        order=n;
                        prefs.edit().putInt("order",n).apply();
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
            bar.addView(search,weight());
            bar.addView(layout,dp(72),MATCH);
            root.addView(bar,MATCH,dp(48));
            LinearLayout tools=row(false);
            tools.setPadding(0,dp(10),0,dp(12));
            HorizontalScrollView scroller=new HorizontalScrollView(a);
            scroller.setHorizontalScrollBarEnabled(false);
            LinearLayout filters=row(false);
            scroller.addView(filters,WRAP,MATCH);
            for (int i=0;i<chips.length;i++) {
                int index=i;
                chips[i]=button(categories[i],14);
                chips[i].setOnClickListener(v -> { kind=index; filter(); list.setSelection(0); });
                chips[i].setPadding(dp(12),0,dp(12),0);
                filters.addView(chips[i],WRAP,MATCH);
            }
            tools.addView(scroller,weight());
            tools.addView(sort,dp(117),MATCH);
            root.addView(tools,MATCH,dp(60));
            FrameLayout body=new FrameLayout(a);
            body.addView(list,MATCH,MATCH);
            body.addView(blank,MATCH,MATCH);
            root.addView(body,new LinearLayout.LayoutParams(MATCH,0,1));
            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                public void onViewAttachedToWindow(View v) { saved.registerOnSharedPreferenceChangeListener(Browser.this); reload(); }
                public void onViewDetachedFromWindow(View v) { saved.unregisterOnSharedPreferenceChangeListener(Browser.this); }
            });
            root.addOnLayoutChangeListener((v,l,t,r,b,oldL,oldT,oldR,oldB) -> {
                if (r-l != oldR-oldL) list.setNumColumns(columns(r-l));
            });
            arrange();
            reload();
            return root;
        }

        int columns(int w) { return grid ? Math.max(2, Math.min(6,(w-dp(18))/dp(164))) : 1; }
        void arrange() {
            layout.setText(grid ? "☰  List" : "⊞  Grid");
            layout.setContentDescription(grid ? "Switch to list" : "Switch to grid");
            list.setNumColumns(columns(list.getWidth()+dp(28)));
            list.setAdapter(this);
        }

        @Override public void onSharedPreferenceChanged(SharedPreferences p,String key) { reload(); }

        void reload() {
            all.clear();
            for (Map.Entry<String,?> e:saved.getAll().entrySet()) {
                try { all.add(new Item(e.getKey(), String.valueOf(e.getValue()))); } catch (Exception ignored) {}
            }
            filter();
        }

        void filter() {
            sort.setText(sortLabels[order]+"  ▾");
            for (int i=0;i<chips.length;i++) {
                chips[i].setTextColor(kind==i ? a.accent : a.muted);
                chips[i].setBackground(kind==i ? a.round(a.soft,22) : null);
                chips[i].setSelected(kind==i);
            }
            String query=search.getText().toString().trim().toLowerCase(Locale.ROOT);
            shown.clear();
            for (Item item : all) {
                if (kind!=0 && item.group!=kind) continue;
                if (item.name.toLowerCase(Locale.ROOT).contains(query)) shown.add(item);
            }
            Comparator<Item> cmp;
            if (order < 2) cmp=Comparator.comparingLong(x -> x.time);
            else if (order < 4) cmp=Comparator.comparingLong(x -> x.bytes);
            else cmp=(x,y)->x.name.compareToIgnoreCase(y.name);
            shown.sort(order==0 || order==2 || order==5 ? cmp.reversed() : cmp);
            notifyDataSetChanged();
            blank.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
            if (shown.isEmpty()) {
                notice.setText(all.isEmpty() ? "Your exports will appear here." : "No matching files");
                action.setText(all.isEmpty() ? "Explore tools" : "Clear filters");
                action.setOnClickListener(v -> {
                    if (all.isEmpty()) a.home(); else { kind=0; search.setText(""); filter(); }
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
                LinearLayout.LayoutParams picture=new LinearLayout.LayoutParams(compact? MATCH : dp(66),dp(compact?100:58));
                picture.rightMargin=dp(compact?6:10);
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
                meta.setText(item.size(a) + (compact ? "" : "  ·  " + item.date()));
                more.setContentDescription("Options for " + item.name);
                more.setOnClickListener(v -> menu(item));
                String suffix=item.ext().replace(".","").toUpperCase(Locale.ROOT);
                placeholder.setTextSize(item.group==4?12:21);
                placeholder.setText(item.group==1?"▶":item.group==2?"♫":item.group==3?"▧":
                        suffix.length()>0&&suffix.length()<=6?suffix:"FILE");
                String tag=item.key;
                Bitmap found=cache.get(tag);
                image.setImageBitmap(found);
                image.setTag(tag);
                if (found != null) return;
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
                a.startActivity(share ? Intent.createChooser(i,"Share export") : i);
            } catch (ActivityNotFoundException ex) { a.toast("No app is installed for this file type."); }
            catch (Exception ex) { a.toast("Cannot access this export. It may have moved."); }
        }

        void menu(Item item) {
            String[] options={"Open","Share","File info","Rename","Delete file","Remove from history"};
            new AlertDialog.Builder(a).setTitle(item.name).setItems(options,(d,i) -> {
                switch(i) {
                    case 0: open(item,false); break;
                    case 1: open(item,true); break;
                    case 2: info(item); break;
                    case 3: rename(item); break;
                    case 4: confirmDelete(item,true); break;
                    case 5: confirmDelete(item,false); break;
                }
            }).show();
        }

        void info(Item item) {
            String directory = item.tree.isEmpty() ? DIR : DocumentsContract.getTreeDocumentId(Uri.parse(item.tree));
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
