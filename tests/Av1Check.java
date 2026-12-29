// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.content.Context;
import android.net.Uri;
import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleConsumer;
import org.json.JSONObject;

/** Exercise the installed app's FFmpeg build, probe, Rust planner and export path.
 * Run from an instrumentation worker with the target context. No test codecs
 * are bundled with the instrumentation APK. */
public final class Av1Check {
    private static Class<?> app(String name) throws ClassNotFoundException {
        return Class.forName("com.plasticbuild.prism."+name);
    }

    private static void ff(String... args) throws Exception {
        Object session=Class.forName("com.arthenica.ffmpegkit.FFmpegKit")
                .getMethod("executeWithArguments",String[].class).invoke(null,(Object)args);
        Object rc=session.getClass().getMethod("getReturnCode").invoke(session);
        if(rc==null || !rc.getClass().getMethod("getValue").invoke(rc).equals(0)){
            String logs=String.valueOf(session.getClass().getMethod("getAllLogsAsString").invoke(session));
            throw new AssertionError("Codec test setup failed "+logs.substring(Math.max(0,logs.length()-650)));
        }
    }

    private static void render(Context c,File src,File dest,String codec,boolean ten) throws Exception {
        Class<?> media=app("Media");
        Method open=media.getDeclaredMethod("open",Context.class,Uri.class,File.class);
        open.setAccessible(true);
        try(AutoCloseable m=(AutoCloseable)open.invoke(null,c,Uri.fromFile(src),dest.getParentFile())){
            var field=media.getDeclaredField("input");
            field.setAccessible(true);
            Object input=field.get(m);
            Map<String,String> opts=new HashMap<>();
            opts.put("format",dest.getName().split("[.]")[1]);
            opts.put("vcodec",codec);
            opts.put("mode","2"); // deterministic software path, including 10-bit
            if(ten)opts.put("tenbit","true");
            Class<?> service=app("ExportService");
            Method render=service.getDeclaredMethod("render",String.class,List.class,media,Map.class,File.class,DoubleConsumer.class);
            render.setAccessible(true);
            try{
                render.invoke(service.getConstructor().newInstance(),"convert",List.of(input),m,opts,dest,(DoubleConsumer)x->{});
            }catch(InvocationTargetException ex){
                throw new AssertionError("Failed to export "+src.getName()+" to "+dest.getName(),ex.getCause());
            }
        }
        Method probe=media.getDeclaredMethod("probe",String.class);
        probe.setAccessible(true);
        JSONObject data=(JSONObject)probe.invoke(null,dest.getAbsolutePath());
        if(data==null)throw new AssertionError("Could not reopen "+dest.getName());
        JSONObject video=data.getJSONArray("streams").getJSONObject(0);
        String format=ten?"yuv420p10le":"yuv420p";
        if(!codec.equals(video.getString("codec_name")) || !format.equals(video.getString("pix_fmt"))
                || video.getInt("width")!=192 || video.getInt("height")!=108)
            throw new AssertionError("Unexpected video stream in "+dest.getName()+" "+video);
        // Decode every frame. A readable header alone does not verify the payload.
        ff("-v","error","-xerror","-i",dest.getPath(),"-map","0:V:0","-f","null","-");
    }

    public static String run(Context c) throws Exception {
        File dir=new File(c.getCacheDir(),"av1-test-"+System.nanoTime());
        if(!dir.mkdir())throw new AssertionError("Cannot create AV1 scratch folder");
        try{
            File source=new File(dir,"source.mp4");
            ff("-v","error","-y","-f","lavfi","-i","testsrc2=s=192x108:r=8:d=1",
                    "-f","lavfi","-i","sine=duration=1:sample_rate=48000",
                    "-c:v","libx264","-preset","ultrafast","-c:a","aac",source.getPath());
            File mp4=new File(dir,"eight.mp4"),mkv=new File(dir,"ten.mkv"),webm=new File(dir,"eight.webm");
            render(c,source,mp4,"av1",false);
            render(c,source,mkv,"av1",true);
            render(c,source,webm,"av1",false);
            render(c,mkv,new File(dir,"decoded.mp4"),"h264",false);
            for(String ext:List.of("ivf","obu")){
                File raw=new File(dir,"raw."+ext);
                ff("-v","error","-y","-i",mp4.getPath(),"-map","0:V:0","-c:v","copy","-f",ext,raw.getPath());
                render(c,raw,new File(dir,ext+".mp4"),"h264",false);
            }
            return "AV1 verified: MP4 8-bit, MKV 10-bit, WebM 8-bit, full decode and MKV/IVF/OBU to H.264";
        }finally{
            File[] files=dir.listFiles();
            if(files!=null)for(File file:files)file.delete();
            dir.delete();
        }
    }
}
