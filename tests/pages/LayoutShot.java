// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.os.SystemClock;
import java.io.File;
import java.io.FileOutputStream;

/** Capture only the tested activity on a disposable emulator using synthetic media. */
final class LayoutShot {
    static void save(Instrumentation test, Activity main, String name) {
        if(!android.os.Build.FINGERPRINT.contains("sdk_gphone")&&!android.os.Build.MODEL.contains("sdk_gphone"))return;
        test.waitForIdleSync();
        SystemClock.sleep(420);
        Bitmap[] frame=new Bitmap[1];
        var copied=new java.util.concurrent.CompletableFuture<Integer>();
        test.runOnMainSync(()->{
            var root=main.getWindow().getDecorView();
            if(root.getWidth()==0||root.getHeight()==0)return;
            frame[0]=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
            android.view.PixelCopy.request(main.getWindow(),frame[0],copied::complete,
                    new android.os.Handler(main.getMainLooper()));
        });
        if(frame[0]==null)return;
        try{
            if(copied.get(5,java.util.concurrent.TimeUnit.SECONDS)!=android.view.PixelCopy.SUCCESS)return;
        }catch(Exception e){return;}
        var dir=new File(main.getExternalFilesDir(null),"qa-layouts");
        dir.mkdirs();
        try(var out=new FileOutputStream(new File(dir,name+"-"+frame[0].getWidth()+".png"))){
            frame[0].compress(Bitmap.CompressFormat.PNG,100,out);
        }catch(java.io.IOException e){throw new AssertionError(e);}
        finally{frame[0].recycle();}
    }
}
