// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.DialogInterface;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.SystemClock;
import android.webkit.WebView;
import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** Exercise the real picker handoff, editor, save dialog and Downloads entry. */
public final class PdfEntryCheck {
    public static String run(Instrumentation inst,Activity main) throws Exception {
        check(inst,main,true);
        check(inst,main,false);
        return "PASS: Split PDF opened three pages from Files and saved a readable two-page PDF. Merge PDF retained the first file and offered Add More Files.\n";
    }

    private static void check(Instrumentation inst,Activity main,boolean split)throws Exception {
        String tool=split?"Split PDF":"Merge PDF";
        FilesTest.tapFile("prism-sample.pdf");
        Activity a=FilesTest.pick(tool);
        if(a==null||a==main)throw new AssertionError("Missing editor for "+tool);
        try{
            if(!a.getClass().getName().equals("com.plasticbuild.prism.PdfActivity"))
                throw new AssertionError("Unexpected editor for "+tool);
            Field field=a.getClass().getDeclaredField("web");
            field.setAccessible(true);
            WebView web=(WebView)field.get(a);
            String condition=split?"""
                    if(!document.body.innerText.includes('3 pages'))return false;
                    const field=document.querySelector('#page-range'),btn=document.querySelector('#process-btn');
                    if(!field||!btn||btn.disabled||!btn.getClientRects().length)return false;
                    field.value='1-2';
                    for(const type of ['input','change'])field.dispatchEvent(new Event(type,{bubbles:true}));
                    btn.click();return true;
                    """:"""
                    const add=document.querySelector('#add-more-btn');
                    return !!(add&&!add.disabled&&add.getClientRects().length);
                    """;
            String js="""
                    (()=>{
                      const first=document.getElementById('file-input')?.files?.[0];
                      if(!first||first.name!=='prism-sample.pdf'||!first.size||first.type!=='application/pdf')return false;
                    """+condition+"})()";
            var history=a.getSharedPreferences("prism_exports",0);
            var initial=new HashSet<>(history.getAll().keySet());
            long end=SystemClock.elapsedRealtime()+60000;
            while(true){
                CompletableFuture<String> result=new CompletableFuture<>();
                inst.runOnMainSync(()->web.evaluateJavascript(js,result::complete));
                if("true".equals(result.get(10,TimeUnit.SECONDS)))break;
                if(SystemClock.elapsedRealtime()>=end){
                    CompletableFuture<String> info=new CompletableFuture<>();
                    inst.runOnMainSync(()->web.evaluateJavascript("document.body?.innerText?.slice(0,380)",info::complete));
                    throw new AssertionError(tool+" did not load the sample. "+info.get(5,TimeUnit.SECONDS));
                }
                Thread.sleep(250);
            }
            if("AMOLED".equals(a.getSharedPreferences("settings",0).getString("theme",""))){
                CompletableFuture<String> css=new CompletableFuture<>();
                inst.runOnMainSync(()->web.evaluateJavascript("getComputedStyle(document.documentElement).getPropertyValue('--color-gray-900').trim()",css::complete));
                if(!"\"#000\"".equals(css.get(5,TimeUnit.SECONDS)))throw new AssertionError("AMOLED PDF styling not applied");
            }
            if(!split)return;
            Field dialog=a.getClass().getDeclaredField("prompt");
            dialog.setAccessible(true);
            boolean confirmed=false;
            end=SystemClock.elapsedRealtime()+60000;
            while(SystemClock.elapsedRealtime()<end){
                Thread.sleep(250);
                if(!confirmed){
                    var alert=(AlertDialog)dialog.get(a);
                    if(alert!=null&&alert.isShowing()){
                        inst.runOnMainSync(()->alert.getButton(DialogInterface.BUTTON_POSITIVE).performClick());
                        confirmed=true;
                    }
                    continue;
                }
                for(var entry:history.getAll().entrySet()){
                    if(initial.contains(entry.getKey()))continue;
                    var data=new JSONObject((String)entry.getValue());
                    Uri uri=Uri.parse(data.getString("uri"));
                    try(var fd=a.getContentResolver().openFileDescriptor(uri,"r");
                        var pdf=new PdfRenderer(fd)){
                        if(pdf.getPageCount()!=2)throw new AssertionError("Unexpected split output");
                        try(var page=pdf.openPage(1)){
                            if(page.getWidth()<1||page.getHeight()<1)throw new AssertionError("Invalid second page");
                        }
                    }
                    return;
                }
            }
            throw new AssertionError("No exported split result. Confirmed="+confirmed);
        }finally{
            inst.runOnMainSync(a::finish);
            inst.waitForIdleSync();
        }
    }
}
