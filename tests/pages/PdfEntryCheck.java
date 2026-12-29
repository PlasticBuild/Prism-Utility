// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism.pages;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Instrumentation;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.Color;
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
        check(inst,main,"Split PDF");
        check(inst,main,"Merge PDF");
        check(inst,main,"PDF Editor");
        return "PASS: Split PDF opened three pages from Files and saved a readable two-page PDF. Merge PDF retained the first file and offered Add More Files. PDF Editor saved ink on a moved, rotated page after deleting a page.\n";
    }

    private static void check(Instrumentation inst,Activity main,String tool)throws Exception {
        boolean split=tool.equals("Split PDF"),editor=tool.equals("PDF Editor");
        FilesTest.tapFile("prism-sample.pdf");
        Activity a=FilesTest.pick(tool);
        if(a==null||a==main)throw new AssertionError("Missing editor for "+tool);
        try{
            if(!a.getClass().getName().equals("com.plasticbuild.prism.PdfActivity"))
                throw new AssertionError("Unexpected editor for "+tool);
            Field field=a.getClass().getDeclaredField("web");
            field.setAccessible(true);
            WebView web=(WebView)field.get(a);
            String condition=editor?"""
                    const el=id=>document.getElementById(id);
                    if(!el('process-btn')||el('process-btn').disabled)return false;
                    if(!window.testStep){
                      if(el('where').textContent!=='1 / 3')return false;
                      document.querySelector('[data-tool="pen"]').click();
                      const c=el('ink'),r=c.getBoundingClientRect();
                      for(const [type,x] of [['pointerdown',.2],['pointermove',.5],['pointerup',.8]]){
                        c.dispatchEvent(new PointerEvent(type,{pointerId:42,pointerType:'touch',
                          clientX:r.left+x*r.width,clientY:r.top+r.height*.4,bubbles:true}));
                      }
                      el('undo').click();el('redo').click();
                      el('page-tools').click();el('rotate').click();el('later').click();
                      if(el('where').textContent!=='2 / 3')return false;
                      window.testStep=1;el('next').click();return false;
                    }
                    if(window.testStep===1){
                      if(el('where').textContent!=='3 / 3')return false;
                      window.testStep=2;el('delete').click();return false;
                    }
                    if(el('where').textContent!=='2 / 2')return false;
                    el('process-btn').click();return true;
                    """:split?"""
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
            if(!split&&!editor)return;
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
                        if(pdf.getPageCount()!=2)throw new AssertionError("Unexpected page count from "+tool);
                        try(var page=pdf.openPage(1)){
                            if(page.getWidth()<1||page.getHeight()<1)throw new AssertionError("Invalid second page");
                            if(editor){
                                if(page.getWidth()<=page.getHeight())throw new AssertionError("Rotation lost");
                                Bitmap bitmap=Bitmap.createBitmap(page.getWidth(),page.getHeight(),Bitmap.Config.ARGB_8888);
                                try{
                                    page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                                    int count=0;
                                    for(int y=0;y<bitmap.getHeight();y++)for(int x=0;x<bitmap.getWidth();x++){
                                        int pixel=bitmap.getPixel(x,y);
                                        if(Color.blue(pixel)-Color.red(pixel)>70)count++;
                                    }
                                    if(count<80)throw new AssertionError("Ink missing from moved page");
                                }finally{bitmap.recycle();}
                            }
                        }
                    }
                    return;
                }
            }
            throw new AssertionError("No export for "+tool+". Confirmed="+confirmed);
        }finally{
            inst.runOnMainSync(a::finish);
            inst.waitForIdleSync();
        }
    }
}
