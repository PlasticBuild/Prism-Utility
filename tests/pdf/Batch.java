package com.plasticbuild.prism.batch;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.webkit.*;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Exercise the real activity and bundled assets. No external picker or user content. */
public final class Batch extends Instrumentation {
    private Bundle options;
    private WebView web;
    private volatile CountDownLatch done;
    private volatile String current;
    private volatile boolean gone;
    private final CountDownLatch ready=new CountDownLatch(1);

    public void onCreate(Bundle b){super.onCreate(b);options=b;start();}
    private void log(String s){
        Bundle b=new Bundle();
        b.putString("stream",s+"\n");
        sendStatus(0,b);
    }
    private String asset(String name)throws Exception {
        try(InputStream in=getContext().getAssets().open(name)){
            return new String(in.readAllBytes(), "UTF-8");
        }
    }
    /** Open the actual print screen without starting a printer or selecting a destination. */
    private void checkPrint() throws Exception {
        String url="https://prism.invalid/markdown-to-pdf.html";
        runOnMainSync(()->web.loadUrl(url));
        boolean submitted=false;
        for(int i=0;i<60 && !gone && !submitted;i++){
            Thread.sleep(350);
            CompletableFuture<String> result=new CompletableFuture<>();
            runOnMainSync(()->web.evaluateJavascript("""
                (() => {
                    const md=document.querySelector('#mdTextarea');
                    if(!md || !document.querySelector('#mdExport'))return false;
                    md.value='# Prism preview';
                    md.dispatchEvent(new Event('input',{bubbles:true}));
                    setTimeout(()=>document.querySelector('#mdExport').click(),750);
                    return true;
                })()
            """,result::complete));
            submitted="true".equals(result.get(5, TimeUnit.SECONDS));
        }
        if(!submitted)return;
        android.app.UiAutomation ui=getUiAutomation();
        for(int i=0;i<32;i++){
            Thread.sleep(500);
            var root=ui.getRootInActiveWindow();
            if(root!=null&&String.valueOf(root.getPackageName()).contains("printspooler")){
                log("QA!print markdown-to-pdf true");
                ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
                return;
            }
        }
        log("QA!print markdown-to-pdf false");
    }
    /** Exercise the app's actual download bridge on the disposable emulator. */
    private void verifySave(Activity activity, String name) throws Exception {
        var prefs=activity.getSharedPreferences("prism_exports",0);
        Set<String> before=new HashSet<>(prefs.getAll().keySet());
        String url="https://prism.invalid/"+name+".html";
        var fixture=new JSONObject(asset("fixtures.json")).getJSONObject(name);
        runOnMainSync(()->web.loadUrl(url));
        boolean submitted=false;
        for(int i=0; i<80 && !gone && !submitted; i++) {
            Thread.sleep(250);
            CompletableFuture<String> result=new CompletableFuture<>();
            String js="""
                (f=>{
                    const input=document.querySelector('#file-input');
                    const process=document.querySelector('#process-btn');
                    if(!input||!process||document.readyState!=='complete')return false;
                    const dt=new DataTransfer();
                    dt.items.add(new File([Uint8Array.from(atob(f.base64),c=>c.charCodeAt(0))],f.name,{type:f.mime}));
                    input.files=dt.files;
                    input.dispatchEvent(new Event('change',{bubbles:true}));
                    const timer=setInterval(()=>{
                        if(!process.disabled && process.getClientRects().length){
                            clearInterval(timer);
                            process.click();
                        }
                    },250);
                    return true;
                })
                """+"("+fixture+")";
            runOnMainSync(()->web.evaluateJavascript(js,result::complete));
            submitted="true".equals(result.get(5,TimeUnit.SECONDS));
        }
        if(!submitted)throw new Exception("Could not select "+name+" sample");
        Field dialog=activity.getClass().getDeclaredField("prompt");
        dialog.setAccessible(true);
        boolean saved=false;
        for(int i=0;i<100&&!gone;i++){
            Thread.sleep(300);
            if(!saved){
                var alert=(android.app.AlertDialog)dialog.get(activity);
                if(alert!=null&&alert.isShowing()){
                    runOnMainSync(()->alert.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick());
                    saved=true;
                }
                continue;
            }
            for(var item:prefs.getAll().entrySet()){
                if(before.contains(item.getKey()))continue;
                var record=new JSONObject((String)item.getValue());
                if(!record.getString("name").endsWith(".pdf"))continue;
                var uri=android.net.Uri.parse(record.getString("uri"));
                try(var fd=activity.getContentResolver().openFileDescriptor(uri,"r");
                    var pdf=new android.graphics.pdf.PdfRenderer(fd)){
                    int expected=name.equals("wpd-to-pdf")?2:1;
                    if(pdf.getPageCount()!=expected)throw new Exception("Unexpected page count");
                    for(int n=0;n<expected;++n)try(var page=pdf.openPage(n)){
                        var bmp=android.graphics.Bitmap.createBitmap(250,300,android.graphics.Bitmap.Config.ARGB_8888);
                        page.render(bmp,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        bmp.recycle();
                    }
                    log("QA!saved "+name+" "+expected);
                    return;
                }
            }
        }
        throw new Exception("No saved document from "+name);
    }
    public void onStart(){
        int status=0;
        try{
            String pkg=getTargetContext().getPackageName();
            Activity a=startActivitySync(new Intent().setClassName(pkg,pkg+".PdfActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("path","wasm-settings.html"));
            Field field=a.getClass().getDeclaredField("web");
            field.setAccessible(true);
            web=(WebView)field.get(a);
            Field tools=Class.forName(pkg+".PdfCatalog",true,getTargetContext().getClassLoader()).getDeclaredField("TOOLS");
            tools.setAccessible(true);
            List<String> names=new ArrayList<>();
            for(String[] info:(String[][])tools.get(null))names.add(info[2].replace(".html",""));
            log("WebView "+WebView.getCurrentWebViewPackage().versionName);
            String mode=options.getString("mode","all");
            if(!mode.equals("all")) {
                List<String> subset=Arrays.asList(mode.split(","));
                if(!names.containsAll(subset))throw new IllegalArgumentException("Not a PDF tool");
                names=new ArrayList<>(subset);
            }else{
                for(String first:List.of("pdf-to-text","jpg-to-pdf","merge-pdf","wps-to-pdf","wpd-to-pdf","pub-to-pdf","vsd-to-pdf")){
                    if(names.remove(first)) names.add(0,first);
                }
            }
            runOnMainSync(()->{
                // Keep CI bitmap rendering independent of the virtual GPU.
                web.setLayerType(android.view.View.LAYER_TYPE_SOFTWARE,null);
                web.setWebChromeClient(new WebChromeClient(){
                    @Override public boolean onConsoleMessage(ConsoleMessage msg){
                        String text=msg.message();
                        if(text.startsWith("QA!")){
                            log(text);
                            if(text.startsWith("QA!done "))done.countDown();
                        }else if(msg.messageLevel()==ConsoleMessage.MessageLevel.ERROR){
                            log("JS "+msg.sourceId()+" "+msg.lineNumber()+" "+text.substring(0,Math.min(text.length(),170)));
                        }
                        return true;
                    }
                });
                WebViewClient original=web.getWebViewClient();
                web.setWebViewClient(new WebViewClient(){
                    @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest req){
                        return original.shouldInterceptRequest(view,req);
                    }
                    @Override public void onPageStarted(WebView v,String u,android.graphics.Bitmap image){
                        original.onPageStarted(v,u,image);
                    }
                    @Override public void onPageFinished(WebView v,String url){
                        original.onPageFinished(v,url);
                        if(url.equals(current))ready.countDown();
                    }
                    @Override public boolean onRenderProcessGone(WebView v,RenderProcessGoneDetail detail){
                        gone=true;log("Renderer exited, didCrash="+detail.didCrash());
                        ready.countDown();if(done!=null)done.countDown();
                        return original.onRenderProcessGone(v,detail);
                    }
                });
                current="https://prism.invalid/wasm-settings.html?qa=1";
                web.loadUrl(current);
            });
            if(!ready.await(80,TimeUnit.SECONDS)||gone)throw new Exception("WebView startup failed");
            done=new CountDownLatch(1);
            String cmd=asset("batch.js")+"("+new JSONArray(names)+","+asset("fixtures.json")+","
                +JSONObject.quote(asset("pdf.js"))+","+JSONObject.quote(asset("runner.js"))+","
                +Integer.parseInt(options.getString("count","1"))+");true;";
            runOnMainSync(()->web.evaluateJavascript(cmd,x->log("Submitted "+x)));
            if(!done.await(1800,TimeUnit.SECONDS)||gone)throw new Exception("Incomplete WebView run");
            if(!options.getString("count","1").startsWith("-")){
            for(String name:List.of("wpd-to-pdf","wps-to-pdf","pub-to-pdf","vsd-to-pdf")){
                if(names.contains(name))verifySave(a,name);
            }
            if(names.contains("markdown-to-pdf"))checkPrint();
            }
            status=-1;
        }catch(Throwable t){log(android.util.Log.getStackTraceString(t));}
        finish(status,new Bundle());
    }
}
