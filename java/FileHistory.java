// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.content.*;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

/** Device-local record of the last 100 distinct documents used by Prism. */
public final class FileHistory {
    static final ExecutorService io=Executors.newSingleThreadExecutor();
    static SharedPreferences recent(Context c){return c.getSharedPreferences("prism_recent",0);}
    static SharedPreferences folders(Context c){return c.getSharedPreferences("prism_folders",0);}

    static String type(String name,String mime){
        String t=mime==null?"":mime.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
        String ext=name.substring(name.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        if(!ext.equals(name.toLowerCase(Locale.ROOT)) && ext.matches("av1|obu|ivf"))return "video/av01";
        if(!t.isEmpty()&&!t.equals("application/octet-stream")&&!t.endsWith("/*"))return t;
        String guessed=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if(guessed!=null)return guessed;
        return switch(ext){
            case "m4v","ts","mpeg","3gp","avi","m2ts","mts","mkv","wmv","mpg","asf","ogv","flv","vob","f4v","webm","mov","hevc","mxf" -> "video/"+ext;
            case "m4a","aac","wma","aiff","mka","dts","alac","opus","oga","ogg","ac3","eac3","mp2","m4b","spx","wv","amr","wav","flac" -> "audio/"+ext;
            case "bmp","webp","tif","tiff","heic","heif","avif","jpeg","jpg","png","gif" -> "image/"+ext;
            case "md","csv","txt","log" -> "text/plain";
            case "pdf" -> "application/pdf";
            default -> "application/octet-stream";
        };
    }
    static JSONObject metadata(Uri uri,String name,String mime,long size,long time)throws Exception{
        return new JSONObject().put("uri",uri.toString()).put("name",name)
            .put("mime",type(name,mime)).put("size",size).put("when",time);
    }
    static JSONObject describe(Context c,Uri uri)throws Exception{
        String name=null; long size=-1;
        ContentResolver cr=c.getContentResolver();
        try(var cur=cr.query(uri,new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE},null,null,null)){
            if(cur!=null&&cur.moveToFirst()){
                int n=cur.getColumnIndex(OpenableColumns.DISPLAY_NAME),s=cur.getColumnIndex(OpenableColumns.SIZE);
                if(n>=0)name=cur.getString(n);
                if(s>=0&&!cur.isNull(s))size=cur.getLong(s);
            }
        }
        if(name==null||name.isBlank())name=uri.getLastPathSegment();
        return metadata(uri,name==null?"Document":name,cr.getType(uri),size,System.currentTimeMillis());
    }
    public static void record(Context context, Uri uri){
        if(uri==null||!"content".equals(uri.getScheme()))return;
        Context app=context.getApplicationContext();
        io.execute(()->{try{remember(app,describe(app,uri));}catch(Exception ignored){}});
    }
    static void note(Context context,JSONObject file){
        Context app=context.getApplicationContext();
        io.execute(()->{try{remember(app,new JSONObject(file.toString()));}catch(Exception ignored){}});
    }
    private static void remember(Context app,JSONObject data)throws Exception{
        String key=data.getString("uri");
        if(!"content".equals(Uri.parse(key).getScheme()))return;
        var p=recent(app);
        var edit=p.edit();
        var items=new ArrayList<Map.Entry<String,?>>(p.getAll().entrySet());
        items.removeIf(e->key.equals(e.getKey()));
        if(items.size()>=100){
            items.sort(Comparator.comparingLong(e->{
                try{return new JSONObject((String)e.getValue()).getLong("when");}catch(Exception ignored){return 0L;}
            }));
            for(int i=0;i<=items.size()-100;i++)edit.remove(items.get(i).getKey());
        }
        data.put("when",System.currentTimeMillis());
        edit.putString(key,data.toString()).apply();
    }
    static void remove(Context c,Uri uri){
        var p=recent(c);
        io.execute(()->p.edit().remove(uri.toString()).apply());
    }
}
