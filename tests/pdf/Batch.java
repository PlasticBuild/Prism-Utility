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
            if(names.contains("markdown-to-pdf"))checkPrint();
            status=-1;
        }catch(Throwable t){log(android.util.Log.getStackTraceString(t));}
        finish(status,new Bundle());
    }
}
