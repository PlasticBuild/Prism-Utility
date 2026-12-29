// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.*;
import android.os.storage.*;
import android.provider.OpenableColumns;
import java.io.*;
import java.util.*;

/** Read-only handles for individual files chosen in Prism's shared-storage browser. */
public final class SharedFiles extends ContentProvider {
    static final String AUTHORITY="com.plasticbuild.prism.shared";
    static Uri uri(File file){
        return new Uri.Builder().scheme("content").authority(AUTHORITY)
            .appendPath("shared").appendPath(file.getPath()).build();
    }
    static List<File> roots(Context c){
        var roots=new ArrayList<File>();
        for(StorageVolume v:c.getSystemService(StorageManager.class).getStorageVolumes()){
            File f=v.getDirectory();
            if(f!=null&&!roots.contains(f))roots.add(f);
        }
        return roots;
    }
    static File resolve(Context c,Uri uri)throws FileNotFoundException{
        if(!Environment.isExternalStorageManager()||!AUTHORITY.equals(uri.getAuthority())
            ||uri.getPathSegments().size()!=2||!"shared".equals(uri.getPathSegments().get(0)))throw new FileNotFoundException();
        try{
            File f=new File(uri.getLastPathSegment()).getCanonicalFile();
            if(!uri.equals(uri(f)))throw new FileNotFoundException();
            for(File volume:roots(c)){
                String root=volume.getCanonicalPath();
                if(f.getPath().equals(root))return f;
                if(!f.getPath().startsWith(root+"/"))continue;
                String sub=f.getPath().substring(root.length()+1);
                if(!sub.matches("(?i)Android/(data|obb)(/.*)?"))return f;
            }
        }catch(IOException ignored){}
        throw new FileNotFoundException("File unavailable");
    }
    public boolean onCreate(){return true;}
    @Override public String getType(Uri u){
        try{return FileHistory.type(resolve(getContext(),u).getName(),null);}
        catch(Exception ignored){return null;}
    }
    @Override public Cursor query(Uri u,String[] projection,String selection,String[] args,String sort){
        String[] cols=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor result=new MatrixCursor(cols);
        try{
            File f=resolve(getContext(),u);
            if(!f.isFile())return result;
            MatrixCursor.RowBuilder row=result.newRow();
            for(String col:cols)row.add(switch(col){
                case OpenableColumns.DISPLAY_NAME -> f.getName();
                case OpenableColumns.SIZE -> f.length();
                default -> null;
            });
        }catch(Exception ignored){}
        return result;
    }
    @Override public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
        if(!"r".equals(mode))throw new FileNotFoundException("Read only");
        File f=resolve(getContext(),u);
        if(!f.isFile())throw new FileNotFoundException();
        return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Uri insert(Uri uri,ContentValues v){throw new UnsupportedOperationException();}
    public int update(Uri uri,ContentValues v,String q,String[] args){throw new UnsupportedOperationException();}
    public int delete(Uri uri,String q,String[] args){throw new UnsupportedOperationException();}
}
