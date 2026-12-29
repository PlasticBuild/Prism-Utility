// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.app.AlertDialog;
import android.content.*;
import android.net.Uri;
import android.media.MediaMetadataRetriever;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import static android.view.ViewGroup.LayoutParams.*;

/** Catalog filtered for one readable, user-selected input. */
final class FileTools {
    private record Choice(String id,String group,String title,int icon,int color,ToolHelp.Info help,Runnable run){}
    static void show(Main a,Uri uri,String name,String mime,long bytes) {
        final boolean video=mime.startsWith("video/");
        final int generation=a.generation;
        var browser=a.browser;
        int request=++browser.selection;
        a.workers.execute(()->{
            boolean hasAudio=!name.toLowerCase(Locale.ROOT).matches(".*[.](av1|obu|ivf)");
            try(var fd=a.getContentResolver().openAssetFileDescriptor(uri,"r")){
                if(fd==null)throw new java.io.FileNotFoundException();
                if(video&&hasAudio)try(var meta=new MediaMetadataRetriever()){
                    meta.setDataSource(fd.getFileDescriptor());
                    if(meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)!=null)
                        hasAudio="yes".equals(meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO));
                }catch(Exception ignored){}
            }catch(Exception e){
                a.ui.post(()->{if(!a.isDestroyed()&&generation==a.generation&&request==browser.selection)
                    a.toast("Can’t read this file. Choose it again or restore folder access.");});
                return;
            }
            boolean sound=hasAudio;
            a.ui.post(()->{
                if(!a.isFinishing()&&!a.isDestroyed()&&generation==a.generation&&request==browser.selection&&a.page==1)
                    present(a,uri,name,mime,bytes,sound);
            });
        });
    }
    private static void keep(Main a,Uri uri){
        if(!SharedFiles.AUTHORITY.equals(uri.getAuthority())&&!android.provider.DocumentsContract.isTreeUri(uri))
            try{a.getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
            catch(Exception ignored){}
        FileHistory.record(a,uri);
    }
    private static void media(Main a,int index,Uri uri,boolean av1){
        a.reset(Main.tools[index]);
        if(av1)a.av1Profile();
        a.fromFiles=true;
        a.sources.add(uri.toString());
        a.go(3);
    }
    private static void present(Main a,Uri uri,String name,String mime,long bytes,boolean sound) {
        if(a.fileDialog!=null&&a.fileDialog.isShowing())return;
        var tools=new ArrayList<Choice>();
        boolean video=mime.startsWith("video/"),audio=mime.startsWith("audio/");
        if(video||audio){
            String editor=video?"vedit":"aedit";
            tools.add(new Choice(editor,video?"Video":"Audio",Main.label(editor),video?6:8,ToolColors.editor(video),Dashboard.editorHelp(video),()->{
                a.reset(editor);a.fromFiles=true;a.sources.add(uri.toString());a.go(3);
            }));
        }
        if(video||audio)for(int i=video?0:8;i<(video?(sound?8:7):11);i++){
            if((i==1||i==4)&&name.toLowerCase(Locale.ROOT).matches(".*[.](av1|obu)"))continue;
            int index=i;
            tools.add(new Choice(Main.tools[i],i<7?"Video":"Audio",Main.labels[i],i,Main.colors[i],ToolHelp.media(i),()->media(a,index,uri,false)));
            if(i==0)tools.add(new Choice("av1","Video","Convert to AV1",0,ToolColors.AV1,ToolHelp.media(11),()->media(a,0,uri,true)));
        }
        if(PhotoActivity.accepts(name,mime))for(int i=0;i<PhotoActivity.TITLES.length;i++){
            int index=i;
            tools.add(new Choice(ToolUsage.photo(i),"Photos",PhotoActivity.TITLES[i],25,PhotoActivity.COLORS[i],PhotoActivity.help(i),()->
                    a.startActivity(PhotoActivity.intent(a,index,uri))));
        }
        // Keep photo actions together, and keep general file operations after format-specific ones.
        var other=new ArrayList<Choice>();
        var utilities=new HashSet<String>();
        try{
            for(Pine.Group group:Pine.groups())for(Pine.Shortcut shortcut:group.items()){
                Utility u=shortcut.tool();
                if(!PineInputs.accepts(u,name,mime,bytes))continue;
                String id=shortcut.id();
                utilities.add(id);
                var dest=group.tab()==Dashboard.PHOTOS?tools:other;
                dest.add(new Choice(id,group.heading(),u.getLabel(),Dashboard.pineGlyph(group.title()),
                        ToolColors.badge(id),ToolHelp.pine(u),()->a.startActivity(
                        Pine.intent(a,shortcut.index()).setDataAndType(uri,mime).putExtra("inputName",name))));
            }
        }catch(RuntimeException|LinkageError e){
            android.util.Log.e("Prism","Some utilities unavailable",e);
        }
        for(String[] row:PdfCatalog.TOOLS){
            if(!PdfInputs.accepts(row[2],name,mime))continue;
            tools.add(new Choice(row[2],"PDF editing  ·  "+row[0],row[1],Dashboard.pdfGlyph(row[0]),ToolColors.badge(row[2]),ToolHelp.pdf(row),()->
                a.startActivity(new Intent(a,PdfActivity.class).putExtra("path",row[2])
                    .setDataAndType(uri,mime).putExtra("inputName",name))));
        }
        for(ArchiveTools op:List.of(ArchiveTools.EXTRACT, ArchiveTools.PACK)){
            if(op==ArchiveTools.EXTRACT&&!ArchiveTools.accepts(name,mime))continue;
            tools.add(new Choice(op.id,"Archives",op.title,op.icon,op.color,op.help,()->op.open(a,uri)));
        }
        tools.addAll(other);
        LinearLayout box=a.box(false);
        box.setBackgroundColor(a.bg); a.pad(box,14,14);
        var title=a.text(name,18,a.ink,true);title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        title.setAccessibilityHeading(true);box.addView(title,MATCH_PARENT,WRAP_CONTENT);a.gap(box,5);
        String summary=tools.isEmpty()?"No compatible Prism tools for this file.":tools.size()+" compatible tool"+(tools.size()==1?"":"s");
        box.addView(a.text(summary,14,a.muted,false),MATCH_PARENT,WRAP_CONTENT);
        var query=new EditText(a);
        query.setSingleLine();query.setHint("Search compatible tools");query.setHintTextColor(a.muted);
        query.setTextSize(15);query.setTextColor(a.ink);query.setBackground(a.round(a.panel,15));a.pad(query,14,10);
        if(tools.size()>6){a.gap(box,12);box.addView(query,MATCH_PARENT,a.dp(46));}
        ListView list=new ListView(a);
        list.setDivider(null);list.setDividerHeight(0);list.setCacheColorHint(0);
        if(!tools.isEmpty()){
            a.gap(box,5);
            int h=Math.min(a.dp(460),a.getResources().getDisplayMetrics().heightPixels/2);
            box.addView(list,new LinearLayout.LayoutParams(MATCH_PARENT,Math.min(h,a.dp(86*tools.size())),1));
        }
        var empty=a.text("No matching tools",15,a.muted,false);
        a.pad(empty,8,18);empty.setVisibility(View.GONE);
        if(!tools.isEmpty()){box.addView(empty,MATCH_PARENT,WRAP_CONTENT);list.setEmptyView(empty);}
        var bottom=a.box(true);
        bottom.addView(a.button("Open with…",false,()->{
            a.fileDialog.dismiss();
            try{
                var view=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                a.startActivity(Intent.createChooser(view,"Open with").putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,new ComponentName[]{a.getComponentName()}));
                keep(a,uri);
            }catch(Exception e){a.toast("No viewer available. Check file access.");}
        }),a.weight());
        a.gap(bottom,8);
        bottom.addView(a.button("Close",false,()->a.fileDialog.dismiss()),a.weight());
        a.gap(box,10);box.addView(bottom,MATCH_PARENT,WRAP_CONTENT);
        var dialog=new AlertDialog.Builder(a).setView(box).create();
        final class Choices extends BaseAdapter {
            final ArrayList<Choice> items=new ArrayList<>(tools);
            public int getCount(){return items.size();}
            public Object getItem(int pos){return items.get(pos).title;}
            public long getItemId(int pos){return pos;}
            public View getView(int pos,View reuse,ViewGroup parent){
                Choice c=items.get(pos);
                var col=a.box(false);
                if(pos==0||!items.get(pos-1).group.equals(c.group)){
                    var heading=a.text(c.group,13,a.accent,true);a.pad(heading,4,9);heading.setAccessibilityHeading(true);
                    col.addView(heading,MATCH_PARENT,WRAP_CONTENT);
                }
                var line=a.box(true);line.setBackground(a.round(a.panel,14));a.pad(line,12,9);line.setMinimumHeight(a.dp(52));
                var icon=new Glyph(a,c.icon,0xffffffff);icon.setBackground(a.round(c.color,10));a.pad(icon,5,5);
                line.addView(icon,a.dp(32),a.dp(32));a.gap(line,12);
                line.addView(a.text(c.title,15,a.ink,true),a.weight());
                boolean pinned=ToolUsage.pinned(a,c.id)>0;
                line.addView(new Glyph(a,pinned?22:14,pinned?a.accent:a.muted),a.dp(17),a.dp(17));
                if(pinned)col.setStateDescription("Pinned to Home");
                col.addView(line,MATCH_PARENT,WRAP_CONTENT);a.gap(col,4);
                return col;
            }
        }
        var adapter=new Choices();list.setAdapter(adapter);
        list.setOnItemClickListener((v,child,pos,id)->{
            var choice=adapter.items.get(pos);dialog.dismiss();
            try{choice.run.run();ToolUsage.visit(a,choice.id);keep(a,uri);}
            catch(RuntimeException e){a.toast("Unable to open this tool. Choose the file again.");}
        });
        list.setOnItemLongClickListener((v,child,pos,id)->{
            var choice=adapter.items.get(pos);
            ToolHelp.show(a,choice.id,choice.title,choice.help,choice.color,()->{
                dialog.dismiss();
                try{choice.run.run();ToolUsage.visit(a,choice.id);keep(a,uri);}
                catch(RuntimeException e){a.toast("Unable to open this tool. Choose the file again.");}
            },adapter::notifyDataSetChanged);return true;
        });
        query.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int p,int n,int m){}
            public void onTextChanged(CharSequence s,int p,int n,int m){}
            public void afterTextChanged(Editable text){
                String q=text.toString().trim().toLowerCase(Locale.ROOT);
                adapter.items.clear();
                for(Choice c:tools){
                    String key=(c.title+" "+c.group+ArchiveTools.search(c.id)+(utilities.contains(c.id)?" pine tools":"")).toLowerCase(Locale.ROOT);
                    if(Arrays.stream(q.split("\\s+")).allMatch(key::contains))adapter.items.add(c);
                }
                adapter.notifyDataSetChanged();list.setSelection(0);
            }
        });
        a.fileDialog=dialog;
        dialog.setOnDismissListener(d->{if(a.fileDialog==d)a.fileDialog=null;});
        box.setFocusableInTouchMode(true);box.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        dialog.getWindow().setLayout(Math.min(a.dp(620),a.getResources().getDisplayMetrics().widthPixels-a.dp(12)),WRAP_CONTENT);
    }
}
