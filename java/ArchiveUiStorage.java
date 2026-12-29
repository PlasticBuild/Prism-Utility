// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.*;
import android.net.Uri;
import android.os.Environment;
import android.provider.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import org.json.JSONObject;

import static android.provider.DocumentsContract.*;
import static android.provider.DocumentsContract.Document.*;

/** A worker's private inputs and outputs. Only new provider documents are opened for writing. */
final class ArchiveUiStorage implements AutoCloseable {
    record Source(Uri uri,String name,long size,boolean folder){}
    record Published(int count, String name){}
    private record Saved(Uri uri,String name,String mime,long size){}
    private final Context context;
    private final ContentResolver cr;
    private final ArchiveEngine.Progress progress;
    private final byte[] block=new byte[256*1024];
    private final File job;
    private int count;
    private static final long RESERVE=32L*1024*1024;

    ArchiveUiStorage(Context context,ArchiveEngine.Progress progress)throws IOException{
        this.context=context;this.cr=context.getContentResolver();this.progress=progress;
        job=Files.createTempDirectory(context.getCacheDir().toPath(),"archive-").toFile();
    }
    static Source describe(Context context,Uri uri,boolean folder){
        if(folder)uri=buildDocumentUriUsingTree(uri,getTreeDocumentId(uri));
        try{
            var data=FileHistory.describe(context,uri);
            return new Source(uri,data.getString("name"),data.optLong("size",-1),folder);
        }catch(Exception e){
            String path=uri.getLastPathSegment();
            return new Source(uri,path==null?"File":path.substring(path.lastIndexOf('/')+1),-1,folder);
        }
    }
    File dir(String name)throws IOException{
        File f=new File(job,name);
        if(!f.mkdir())throw new IOException("Could not create the temporary folder.");
        return f;
    }
    private static void remove(File f){
        if(!Files.isSymbolicLink(f.toPath())&&f.isDirectory()){
            File[] files=f.listFiles();
            if(files!=null)for(File child:files)remove(child);
        }
        f.delete();
    }
    @Override public void close(){remove(job);}

    static String component(String name)throws IOException{
        if(name==null||name.isBlank()||name.contains("/")||name.contains("\\")||
                name.equals(".")||name.equals("..")||name.indexOf('\0')>=0)
            throw new IOException("Choose a valid name without path separators.");
        return ArchiveEngine.safeName(name);
    }
    static void requireSpace(File dir,long bytes)throws IOException{
        if(dir.getUsableSpace()-RESERVE<Math.max(bytes,0))
            throw new IOException("Free up device storage for the temporary copy, then try again.");
    }
    private void transfer(InputStream in,OutputStream out,String title,long length,boolean staging)throws IOException{
        if(in==null||out==null)throw new IOException("Could not open a file. Check folder access.");
        long done=0;
        progress.update(title,0,length);
        for(int n;(n=in.read(block))!=-1;){
            if(staging&&done/(4<<20)!=(done+n)/(4<<20))requireSpace(job,n);
            out.write(block,0,n);done+=n;progress.update(title,done,length);
        }
        if(length>=0&&done!=length)throw new IOException("A file changed size during the copy. Please try again.");
        out.flush();
    }
    private static String availableName(Set<String> used,String name){
        int dot=name.lastIndexOf('.');
        String stem=dot>0?name.substring(0,dot):name,suffix=dot>0?name.substring(dot):"";
        String result=name;
        for(int i=1;!used.add(result.toLowerCase(Locale.ROOT));i++)result=stem+" ("+i+")"+suffix;
        return result;
    }
    File stage(List<Source> inputs)throws IOException{
        File root=dir("inputs");
        var names=new HashSet<String>();
        for(Source source:inputs)stageOne(source,root,names,1);
        return root;
    }
    File singleFile(File staged)throws IOException{
        File[] files=staged.listFiles();
        if(files==null||files.length!=1||!files[0].isFile())throw new IOException("Choose one archive file.");
        return files[0];
    }
    private void stageOne(Source source,File dest,Set<String> names,int depth)throws IOException{
        if(++count>20000||depth>64)throw new IOException("Select fewer files or a less deeply nested folder.");
        String name=availableName(names,component(source.name));
        File target=new File(dest,name);
        if(!source.folder){
            requireSpace(job,source.size);
            try(InputStream in=cr.openInputStream(source.uri);OutputStream out=new FileOutputStream(target)){
                transfer(in,out,"Reading "+name,source.size,true);
            }
            return;
        }
        progress.update("Reading "+name,0,0);
        if(!target.mkdir())throw new IOException("Could not create a temporary folder.");
        Uri children=buildChildDocumentsUriUsingTree(source.uri,getDocumentId(source.uri));
        List<Source> nested=new ArrayList<>();
        String[] fields={COLUMN_DOCUMENT_ID,COLUMN_DISPLAY_NAME,COLUMN_SIZE,COLUMN_MIME_TYPE};
        try(var c=cr.query(children,fields,null,null,null)){
            if(c==null||c.getExtras().getBoolean(EXTRA_LOADING,false))throw new IOException("Folder unavailable. Check access and try again.");
            while(c.moveToNext()){
                if(nested.size()+count>=20000)throw new IOException("Choose fewer than 20,000 items.");
                Uri child=buildDocumentUriUsingTree(source.uri,c.getString(0));
                nested.add(new Source(child,c.getString(1),c.isNull(2)?-1:c.getLong(2),MIME_TYPE_DIR.equals(c.getString(3))));
            }
        }
        var used=new HashSet<String>();
        for(Source child:nested)stageOne(child,target,used,depth+1);
    }

    private String newFolderName(Uri tree,String name)throws IOException{
        var used=new HashSet<String>();
        if(tree!=null){
            Uri children=buildChildDocumentsUriUsingTree(tree,getTreeDocumentId(tree));
            try(var c=cr.query(children,new String[]{COLUMN_DISPLAY_NAME},null,null,null)){
                if(c==null)throw new IOException("Cannot read the destination folder.");
                while(c.moveToNext())if(!c.isNull(0))used.add(c.getString(0).toLowerCase(Locale.ROOT));
            }
        }else{
            File base=new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),"Prism");
            String[] names=base.list();
            if(names!=null)for(String child:names)used.add(child.toLowerCase(Locale.ROOT));
            String dir=Environment.DIRECTORY_DOWNLOADS+"/Prism/";
            String rel=MediaStore.MediaColumns.RELATIVE_PATH;
            try(var c=cr.query(downloads(),new String[]{rel},rel+" LIKE ?",new String[]{dir+"%"},null)){
                if(c!=null)while(c.moveToNext()){
                    String path=c.getString(0);
                    if(path!=null&&path.length()>dir.length())used.add(path.substring(dir.length()).split("/",2)[0].toLowerCase(Locale.ROOT));
                }
            }
        }
        return availableName(used,component(name));
    }
    private static Uri downloads(){return MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);}
    private Uri create(Uri parent,String type,String name)throws IOException{
        Uri created=createDocument(cr,parent,type,name);
        if(created==null)throw new IOException("Cannot create "+name+". Check destination access.");
        return created;
    }
    /** Copy only after the entire selection has passed decompression and integrity checks. */
    Published publish(File source,String name,String destination)throws Exception{
        Uri tree=destination.isEmpty()?null:Uri.parse(destination);
        String subfolder=newFolderName(tree,name);
        String path=Environment.DIRECTORY_DOWNLOADS+"/Prism/"+subfolder+"/";
        Uri root=null;
        var created=new ArrayList<Saved>();
        boolean complete=false;
        try{
            if(tree!=null)root=create(buildDocumentUriUsingTree(tree,getTreeDocumentId(tree)),MIME_TYPE_DIR,subfolder);
            publishChildren(source,root,path,created,1);
            if(tree==null){
                if(created.isEmpty())throw new IOException("To save only empty folders, choose a destination folder first.");
                var ready=new ContentValues();ready.put(MediaStore.MediaColumns.IS_PENDING,0);
                for(Saved item:created){
                    progress.update("Finishing "+item.name,0,0);
                    if(cr.update(item.uri,ready,null,null)<=0)throw new IOException("Could not publish "+item.name+".");
                }
            }
            complete=true;
            remember(created,destination);
            return new Published(created.size(),subfolder);
        }finally{
            if(!complete){
                if(root!=null){try{deleteDocument(cr,root);}catch(Exception ignored){}}
                else for(Saved item:created)try{cr.delete(item.uri,null,null);}catch(Exception ignored){}
            }
        }
    }
    private void publishChildren(File source,Uri parent,String path,List<Saved> created,int depth)throws IOException{
        if(depth>65)throw new IOException("This archive contains too many nested folders.");
        File[] children=source.listFiles();
        if(children==null)throw new IOException("Could not read the temporary copy.");
        for(File f:children){
            String name=component(f.getName());
            progress.update("Saving "+name,0,0);
            if(Files.isSymbolicLink(f.toPath()))throw new IOException("Cannot export symbolic links.");
            if(f.isDirectory()){
                Uri sub=parent==null?null:create(parent,MIME_TYPE_DIR,name);
                publishChildren(f,sub,path+name+"/",created,depth+1);
                continue;
            }
            if(!f.isFile())throw new IOException("Unsupported file in archive.");
            String mime=FileHistory.type(name,null);
            Uri out;
            if(parent!=null)out=create(parent,mime,name);
            else{
                ContentValues cv=new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME,name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE,mime);
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH,path);
                cv.put(MediaStore.MediaColumns.IS_PENDING,1);
                out=cr.insert(downloads(),cv);
                if(out==null)throw new IOException("Could not create "+name+".");
            }
            created.add(new Saved(out,name,mime,f.length()));
            try(InputStream in=new FileInputStream(f);OutputStream stream=cr.openOutputStream(out,"w")){
                transfer(in,stream,"Saving "+name,f.length(),false);
            }
        }
    }
    private void remember(List<Saved> files,String tree){
        var history=LibraryView.history(context).edit();
        // Keep history bounded even for archives with thousands of entries.
        for(Saved f:files.subList(Math.max(0,files.size()-100),files.size()))try{
            JSONObject meta=FileHistory.metadata(f.uri,f.name,f.mime,f.size,System.currentTimeMillis())
                .put("tree",tree).put("details","Extract files");
            history.putString(UUID.randomUUID().toString(),meta.toString());
            FileHistory.note(context,meta);
        }catch(Exception ignored){}
        history.apply();
    }
}
