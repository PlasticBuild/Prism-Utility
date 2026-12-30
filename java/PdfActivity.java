package com.plasticbuild.prism;

import android.app.*;
import android.content.*;
import android.content.res.AssetManager;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.print.PrintManager;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPInputStream;

/** One private, offline PDF workspace. No document is served by the asset router. */
public final class PdfActivity extends Activity {
    private static final String ROOT="https://prism.invalid/", PREFIX="offline-pdf/";
    private static final int PICK=35;
    private static final long MAX=512L*1024*1024;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final String nonce=UUID.randomUUID().toString();
    private final String inputUrl=ROOT+"open/"+UUID.randomUUID();
    private final AtomicReference<Uri> selectedInput=new AtomicReference<>();
    private String inputPage;
    private final Receiver receiver=new Receiver();
    private final ArrayDeque<Pending> outputs=new ArrayDeque<>();
    private volatile boolean closed;
    private boolean prompting;
    private Map<String,String> aliases;
    private WebView web;
    private TextView title;
    private ProgressBar loading;
    private ValueCallback<Uri[]> picker;
    private boolean rememberSelection;
    private File work;
    private int bg,ink,accent;
    private AlertDialog prompt,copyPrompt;

    private int dp(int x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private void tell(String s){
        runOnUiThread(()->{if(!closed&&!isFinishing()) Toast.makeText(this,s,Toast.LENGTH_LONG).show();});
    }
    private TextView button(String label,String desc,Runnable action){
        TextView t=new TextView(this);
        t.setText(label);
        t.setContentDescription(desc);
        t.setTextSize(label.equals("‹")?35:15);
        t.setGravity(Gravity.CENTER);
        t.setTextColor(accent);
        t.setOnClickListener(v->action.run());
        return t;
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        boolean light=Appearance.light(this),amoled=Appearance.theme(this).equals("AMOLED");
        bg=light?0xfff6f5fb:amoled?Color.BLACK:0xff1c1c20;
        ink=light?0xff222130:0xfff4f3f8;
        accent=Appearance.accent(this,light);
        int bars=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        getWindow().setDecorFitsSystemWindows(false);
        work=new File(getCacheDir(),"pdf-"+nonce);
        if(!work.mkdirs()){tell("Cannot create a temporary PDF folder.");finish();return;}
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        root.setOnApplyWindowInsetsListener((v,w)->{
            Insets i=w.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());
            v.setPadding(i.left,i.top,i.right,i.bottom);
            return WindowInsets.CONSUMED;
        });
        LinearLayout bar=new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(button("‹","Back",this::back),dp(54),-1);
        title=new TextView(this);
        title.setText("prism-editor.html".equals(getIntent().getStringExtra("path"))?"PDF Editor":"PDF Editing");
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ink);
        title.setTextSize(17);
        bar.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        bar.addView(button("Tools","Return to the tool list",this::finish),dp(70),-1);
        root.addView(bar,-1,dp(52));
        loading=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        loading.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
        root.addView(loading,-1,dp(3));
        try{
            web=new WebView(this);
            configure();
            root.addView(web,new LinearLayout.LayoutParams(-1,0,1));
            setContentView(root);
            if(root.getWindowInsetsController()!=null)root.getWindowInsetsController().setSystemBarsAppearance(light?bars:0,bars);
            root.requestApplyInsets();
            String path=getIntent().getStringExtra("path");
            if(path==null)path="index.html";
            if(path.startsWith("/"))path=path.substring(1);
            if(path.startsWith(PREFIX))path=path.substring(PREFIX.length());
            if(!path.matches("[a-zA-Z0-9_-]+(?:[.]html)?"))path="index.html";
            if(!path.endsWith(".html"))path+=".html";
            Uri uri=getIntent().getData();
            if(uri!=null&&"content".equals(uri.getScheme())
                    &&PdfInputs.accepts(path,getIntent().getStringExtra("inputName"),getIntent().getType()))
                inputPage=ROOT+path;
            web.loadUrl(ROOT+path);
        }catch(RuntimeException ex){
            tell("Update Android System WebView to use the offline PDF tools.");
            finish();
        }
    }

    private void themePage(WebView v){
        boolean black=Appearance.theme(this).equals("AMOLED");
        boolean custom=!getSharedPreferences("settings",0).getString("accent","Lavender").equals("Lavender");
        int bright=Appearance.accent(this,false);
        int filled=Appearance.readable(bright,true,Color.WHITE);
        String css=":root{--editor-bg:"+Appearance.hex(bg)+";--editor-ink:"+Appearance.hex(ink)
            +";--editor-accent:"+Appearance.hex(accent)+";--editor-on-accent:"+Appearance.hex(Appearance.onAccent(accent))
            +";--editor-panel:"+(Appearance.light(this)?"#e9e6f3":black?"#151517":"#2a292f")+";"+(black?"--color-gray-900:#000;--color-gray-950:#000;--color-gray-800:#151517;":"")
            +(custom?"--color-indigo-300:"+Appearance.hex(bright)+";--color-indigo-400:"+Appearance.hex(bright)
            +";--color-indigo-500:"+Appearance.hex(filled)+";--color-indigo-600:"+Appearance.hex(filled)
            +";--color-indigo-700:"+Appearance.hex(Appearance.mix(filled,Color.BLACK,.12f))+";":"")+"}";
        v.evaluateJavascript("(()=>{if(!document.body||window!==window.top)return;let s=document.getElementById('prism-appearance');if(!s){s=document.createElement('style');s.id='prism-appearance';document.head.appendChild(s);}s.textContent="+JSONObject.quote(css)+"})()",null);
    }

    private static boolean local(Uri url){
        return url!=null && "https".equals(url.getScheme()) && "prism.invalid".equals(url.getEncodedAuthority());
    }
    @SuppressWarnings("deprecation")
    private void configure(){
        WebSettings s=web.getSettings();
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setBlockNetworkLoads(true);
        android.webkit.ServiceWorkerController sw=android.webkit.ServiceWorkerController.getInstance();
        sw.getServiceWorkerWebSettings().setBlockNetworkLoads(true);
        sw.getServiceWorkerWebSettings().setAllowContentAccess(false);
        sw.getServiceWorkerWebSettings().setAllowFileAccess(false);
        sw.setServiceWorkerClient(new android.webkit.ServiceWorkerClient(){
            @Override public WebResourceResponse shouldInterceptRequest(WebResourceRequest r){return error(403);}
        });
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setGeolocationEnabled(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        web.setBackgroundColor(Appearance.theme(this).equals("AMOLED")?Color.BLACK:0xff111827);
        web.setSaveEnabled(false);
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
        web.addJavascriptInterface(receiver,"PrismFiles");
        web.setWebViewClient(new WebViewClient(){
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){
                if(closed||!local(r.getUrl())||!("GET".equals(r.getMethod())||"HEAD".equals(r.getMethod())))
                    return error(403);
                if(inputUrl.equals(r.getUrl().toString())){
                    if(r.isForMainFrame()||!"GET".equals(r.getMethod()))return error(403);
                    return openSelectedInput();
                }
                return serve(r.getUrl(),"HEAD".equals(r.getMethod()));
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest req){
                if(local(req.getUrl())){
                    String route=req.getUrl().getPath();
                    if(req.isForMainFrame()&&(route==null||route.equals("/")||route.equals("/index.html"))){finish();return true;}
                    return false;
                }
                String scheme=req.getUrl().getScheme();
                if(!req.isForMainFrame()&&("blob".equals(scheme)||"data".equals(scheme)))return false;
                if(req.isForMainFrame())tell("External links are disabled in the offline PDF tools.");
                return true;
            }
            @Override public void onPageStarted(WebView v,String url,Bitmap image){
                selectedInput.set(null);
                if(!url.equals(inputPage))inputPage=null;
                loading.setVisibility(View.VISIBLE);
                loading.setProgress(0);
                receiver.reset();
            }
            @Override public void onPageFinished(WebView v,String url){
                loading.setVisibility(View.INVISIBLE);
                if(local(Uri.parse(url))){
                    v.evaluateJavascript("if(window.__prismReady)window.__prismReady()",null);
                    themePage(v);
                }
                if(url.equals(inputPage)&&url.equals(v.getUrl())&&!closed){
                    inputPage=null;
                    loadSelectedInput(v,url);
                }
            }
            @Override public boolean onRenderProcessGone(WebView v,RenderProcessGoneDetail detail){
                tell("The document workspace closed. Try a smaller file or fewer pages.");
                if(v.getParent() instanceof ViewGroup)((ViewGroup)v.getParent()).removeView(v);
                v.destroy(); web=null;finish();return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient(){
            @Override public void onProgressChanged(WebView v,int p){loading.setProgress(p);}
            @Override public void onReceivedTitle(WebView v,String text){
                title.setText("prism-editor.html".equals(getIntent().getStringExtra("path"))?"PDF Editor":"PDF Editing");
            }
            @Override public boolean onShowFileChooser(WebView v,ValueCallback<Uri[]> callback,FileChooserParams params){
                if(picker!=null)picker.onReceiveValue(null);
                picker=callback;
                rememberSelection=true;
                try{
                    Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,params.getMode()==FileChooserParams.MODE_OPEN_MULTIPLE);
                    LinkedHashSet<String> types=new LinkedHashSet<>();
                    for(String spec:params.getAcceptTypes())for(String part:spec.split(",")){
                        String value=part.trim().toLowerCase(Locale.ROOT);
                        // Don't keep access to a signing key after its picker session.
                        if(value.matches("[.](p12|pfx|pem|crt|cer|der)")||value.contains("pkcs12"))
                            rememberSelection=false;
                        if(value.startsWith("."))value=MimeTypeMap.getSingleton().getMimeTypeFromExtension(value.substring(1));
                        if(value!=null&&value.matches("[a-z0-9*+.-]+/[a-z0-9*+._-]+"))types.add(value);
                    }
                    if(types.size()==1)i.setType(types.iterator().next());
                    else if(!types.isEmpty())i.putExtra(Intent.EXTRA_MIME_TYPES,types.toArray(new String[0]));
                    startActivityForResult(i,PICK);
                }catch(RuntimeException e){picker.onReceiveValue(null);picker=null;tell("No file picker available.");}
                return true;
            }
        });
        web.setDownloadListener((url,agent,disposition,type,length)->{
            if(url!=null&&(url.startsWith("blob:"+ROOT)||url.startsWith("data:"))&&url.length()<1048576){
                String name=URLUtil.guessFileName(url,disposition,type);
                web.evaluateJavascript("window.__prismSave && window.__prismSave("+JSONObject.quote(url)+","+JSONObject.quote(name)+")",null);
            }else tell("Use the document tool’s export button to save a local copy.");
        });
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=PICK||picker==null)return;
        ValueCallback<Uri[]> cb=picker;picker=null;
        if(result!=RESULT_OK||data==null){cb.onReceiveValue(null);return;}
        LinkedHashSet<Uri> selected=new LinkedHashSet<>();
        if(data.getData()!=null)selected.add(data.getData());
        ClipData clip=data.getClipData();
        if(clip!=null)for(int i=0;i<clip.getItemCount()&&selected.size()<=32;i++)selected.add(clip.getItemAt(i).getUri());
        if(selected.isEmpty()||selected.size()>32){tell("Select between 1 and 32 documents.");cb.onReceiveValue(null);return;}
        for(Uri u:selected)if(u==null||!"content".equals(u.getScheme())){cb.onReceiveValue(null);return;}
        if(rememberSelection)for(Uri u:selected){
            try{getContentResolver().takePersistableUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
            catch(SecurityException ignored){}
            FileHistory.record(this,u);
        }
        cb.onReceiveValue(selected.toArray(new Uri[0]));
    }

    // One opaque, single-use stream for the chosen file. JavaScript never sees
    // its content URI and cannot select any other path on the phone.
    private WebResourceResponse openSelectedInput(){
        Uri uri=selectedInput.getAndSet(null);
        if(uri==null||closed)return error(403);
        try{
            InputStream data=getContentResolver().openInputStream(uri);
            if(data==null)return error(404);
            return new WebResourceResponse("application/octet-stream",null,200,"OK",headers(),data);
        }catch(IOException|RuntimeException ex){return error(404);}
    }
    private void loadSelectedInput(WebView view,String page){
        Intent i=getIntent();
        String name=i.getStringExtra("inputName"),type=i.getType();
        JSONArray args=new JSONArray().put(page).put(inputUrl)
                .put(PdfInputs.inputName(name,type)).put(PdfInputs.inputType(name,type))
                .put(PdfInputs.node(name,type));
        selectedInput.set(i.getData());
        view.evaluateJavascript(OPEN_INPUT+"("+args+");true;",null);
    }
    private static final String OPEN_INPUT="""
        (async ([page,source,name,type,node])=>{
          if(location.href!==page||window!==window.top)return;
          const note=document.createElement('div');
          note.setAttribute('role','status');
          note.style.cssText='padding:10px 16px;background:#312b48;color:#eee8ff;overflow-wrap:anywhere';
          note.textContent='Opening '+name+'…';
          document.body.prepend(note);
          try {
            const route=location.pathname.slice(1,-5);
            const wait=ms=>new Promise(resolve=>setTimeout(resolve,ms));
            const find=async selector=>{
              for(let n=0;n<100;n++){
                const el=document.querySelector(selector);
                if(el)return el;
                await wait(100);
              }
              throw Error('Missing input');
            };
            const res=await fetch(source,{cache:'no-store',credentials:'omit',redirect:'error'});
            if(!res.ok)throw Error('Unable to open file');
            const blob=await res.blob();
            if(!blob.size)throw Error('Empty file');
            const file=new File([blob],name,{type});
            if(route==='markdown-to-pdf'){
              const field=await find('#mdTextarea');
              field.value=await file.text();
              field.dispatchEvent(new Event('input',{bubbles:true}));
            }else{
              let input;
              if(route==='pdf-workflow'){
                // Create an input node without replacing or running the user's graph.
                (await find('.toolbox-node-item[data-type="'+node+'"]')).click();
                const box=await find('#rete-container wf-node');
                await wait(150);
                const fire=(target,event)=>target.dispatchEvent(new PointerEvent(event,{
                  bubbles:true,view:window,pointerId:1,pointerType:'mouse',isPrimary:true,button:0,
                  buttons:event==='pointerdown'?1:0,clientX:80,clientY:100}));
                fire(box,'pointerdown');await wait(100);fire(box,'pointerup');box.click();
                input=await find('#settings-sidebar input[type=file]');
              }else{
                const id=({'pdf-multi-tool':'pdf-file-input','overlay-pdf':'base-file-input',
                  'compare-pdfs':'file-input-1','add-stamps':'pdfFile','form-creator':'pdfFileInput',
                  'json-to-pdf':'jsonFiles','pdf-to-json':'pdfFiles'})[route]||'file-input';
                input=await find('#'+id+'[type=file]');
              }
              const setFiles=files=>{
                const transfer=new DataTransfer();
                for(const f of files)transfer.items.add(f);
                input.files=transfer.files;
              };
              setFiles([file]);
              input.dispatchEvent(new Event('change',{bubbles:true}));
              if(route==='alternate-merge'){
                // This editor resets the list at each selection, unlike Merge PDF.
                input.addEventListener('change',()=>{
                  if(document.querySelector('#file-display-area button')&&input.files.length)
                    setFiles([file,...input.files]);
                },{capture:true,once:true});
              }
            }
            note.remove();
          }catch(error){
            note.textContent='Could not open '+name+'. Select the file again in this tool.';
          }
        })
        """;

    private static String read(InputStream src)throws IOException{
        try(InputStream in=src;ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
            byte[] b=new byte[16384];
            for(int n;(n=in.read(b))!=-1;){if(bytes.size()+n>2*1024*1024)throw new IOException();bytes.write(b,0,n);}
            return bytes.toString("UTF-8");
        }
    }
    private synchronized String asset(String path){
        if(path.equals("assets/wpd-to-pdf-DV5hSLc4.js")||
                path.equals("assets/wps-to-pdf-CFIfV60S.js")||
                path.equals("assets/pub-to-pdf-DMRej7JY.js")||
                path.equals("assets/vsd-to-pdf-B1ae4C1p.js")||
                path.equals("workers/pdf-to-json.worker.js")||
                path.equals("workers/json-to-pdf.worker.js")||
                path.equals("assets/pdf-to-bmp-C6KmObU_.js")||
                path.equals("assets/png-to-pdf-v6cqsmm_.js")||
                path.equals("pdfjs-viewer/viewer.mjs")||
                path.equals("pdfjs-viewer/pdf_viewer.mjs")||
                path.equals("assets/pdf.worker-C317IdDw.js")||
                path.equals("assets/pdf-to-tiff-BlbdkUZC.js")||
                path.equals("assets/xml-to-pdf-Kk7uGVoc.js")||
                path.equals("assets/pages-to-pdf-ncufgUeT.js")||
                path.equals("assets/libreoffice-loader-D0q3elZZ.js")||
                path.equals("assets/markdown-to-pdf-C8Omxbrh.js")||
                path.equals("assets/form-creator-E4htRNRe.js")||
                path.equals("pdfjs-annotation-viewer/web/pdfjs-annotation-extension/pdfjs-annotation-extension.js"))return "prism-pdf/"+path;
        if(path.equals("libreoffice-wasm/soffice.wasm.gz")||path.equals("libreoffice-wasm/soffice.data.gz"))
            return PREFIX+path.substring(0,path.length()-3)+".ripple-gzip";
        if(path.equals("wasm/ocr/lang-data/eng.traineddata.gz")) return "ocr-quality/eng.traineddata";
        if(path.equals("wasm/ocr/lang-data/tur.traineddata.gz")) return "ocr-quality/tur.traineddata";
        if(aliases==null){
            aliases=new HashMap<>();
            try {
                JSONArray map=new JSONObject(read(getAssets().open(PREFIX+"ripple-shared-assets.json"))).getJSONArray("aliases");
                for(int i=0;i<map.length();i++){
                    JSONObject pair=map.getJSONObject(i);
                    aliases.put(pair.getString("requestPath"),pair.getString("canonicalSource"));
                }
            }catch(Exception ignored){}
        }
        return PREFIX+aliases.getOrDefault(path,path);
    }
    private static String mime(String path){
        if(path.endsWith(".wasm.gz")||path.endsWith(".wasm"))return "application/wasm";
        if(path.endsWith(".gz"))return "application/octet-stream";
        String ext=path.substring(path.lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        switch(ext){
            case "html":case "htm":return "text/html";
            case "js":case "cjs":case "mjs":return "text/javascript";
            case "json":case "map":return "application/json";
            case "css":return "text/css";
            case "svg":return "image/svg+xml";
            case "ttf":case "otf":case "woff":case "woff2":return "font/"+ext;
            case "txt":case "md":case "csv":return "text/plain";
            case "pdf":return "application/pdf";
            default:
                String type=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                return type!=null?type:path.startsWith("notices/runtime/")?"text/plain":"application/octet-stream";
        }
    }
    private static Map<String,String> headers(){
        Map<String,String> headers=new HashMap<>();
        headers.put("Cache-Control","no-store");
        headers.put("X-Content-Type-Options","nosniff");
        headers.put("Cross-Origin-Opener-Policy","same-origin");
        headers.put("Cross-Origin-Embedder-Policy","require-corp");
        headers.put("Cross-Origin-Resource-Policy","same-origin");
        headers.put("Document-Isolation-Policy","isolate-and-require-corp");
        headers.put("Referrer-Policy","no-referrer");
        headers.put("X-DNS-Prefetch-Control","off");
        headers.put("Content-Security-Policy","default-src 'self' blob: data:; connect-src 'self' blob: data:; script-src 'self' 'unsafe-inline' 'unsafe-eval' blob:; worker-src 'self' blob:; style-src 'self' 'unsafe-inline'; img-src 'self' blob: data:; font-src 'self' blob: data:; frame-src 'self' blob: data:; object-src 'self' blob: data:; base-uri 'self'; form-action 'none'");
        return headers;
    }
    private static WebResourceResponse error(int code){
        String text=code==403?"Forbidden":"Not Found";
        return new WebResourceResponse("text/plain","UTF-8",code,text,headers(),new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    }
    private WebResourceResponse serve(Uri url,boolean head){
        String path=url.getPath(), raw=url.getEncodedPath();
        if(path==null||!path.startsWith("/")||raw==null||raw.toLowerCase(Locale.ROOT).contains("%2f")||
                path.contains("%")||path.contains("\\")||path.contains("//")||path.matches("(?s).*\\p{Cc}.*"))return error(403);
        path=path.substring(1);
        for(String part:path.split("/"))if(part.equals("..")||part.equals("."))return error(403);
        if(path.isEmpty()||path.endsWith("/"))path+="index.html";
        String[] candidates=path.substring(path.lastIndexOf('/')+1).contains(".")?new String[]{path}:new String[]{path,path+".html",path+"/index.html"};
        for(String candidate:candidates){
            String physical=asset(candidate);
            InputStream input=null;
            try{
                input=getAssets().open(physical,AssetManager.ACCESS_STREAMING);
                String type=mime(candidate);
                if(head){input.close();input=new ByteArrayInputStream(new byte[0]);}
                else if(physical.endsWith(".ripple-gzip"))input=new GZIPInputStream(input,65536);
                else if(type.equals("text/javascript") && candidate.contains("pdf.worker")){
                    // A PDF.js worker has a separate JS global, independent of the host page.
                    // Provide the full module length even when WebView checks available() first.
                    try(InputStream src=input; ByteArrayOutputStream module=new ByteArrayOutputStream()){
                        module.write(COMPAT.getBytes(StandardCharsets.UTF_8));
                        byte[] chunk=new byte[16384];
                        for(int n;(n=src.read(chunk))!=-1;){
                            if(module.size()+n>4*1024*1024)throw new IOException();
                            module.write(chunk,0,n);
                        }
                        input=new ByteArrayInputStream(module.toByteArray());
                    }
                }
                else if(type.equals("text/html")){
                    String html=read(input);
                    String script="<style>nav[data-simple-nav=true],nav[aria-label='PDF workspace'],#footer-brand,#app-version{display:none!important}</style><script>"+COMPAT+BRIDGE.replace("__TOKEN__",nonce)+"</script>";
                    html=html.replace("<title>Ripple</title>","<title>PDF Editing</title>")
                            .replace("Ripple includes its processing engines", "Prism includes its processing engines");
                    int offset=html.toLowerCase(Locale.ROOT).indexOf("<head");
                    if(offset>=0)offset=html.indexOf('>',offset)+1;
                    if(offset<=0)offset=0;
                    input=new ByteArrayInputStream((html.substring(0,offset)+script+html.substring(offset)).getBytes(StandardCharsets.UTF_8));
                }
                return new WebResourceResponse(type,type.startsWith("text/")||type.equals("application/json")?"UTF-8":null,200,"OK",headers(),input);
            }catch(IOException e){if(input!=null)try{input.close();}catch(IOException ignored){}}
        }
        return error(404);
    }

    // Install before the PDF tools. Capture attached and detached download
    // anchors, including FileSaver's synthetic dispatchEvent click. Capture the
    // Blob itself before the producer can revoke its object URL.
    // Newer PDF.js bundles use APIs missing from some Android System WebView releases.
    private static final String COMPAT="""
        // Android WebView 124 has the URL constructor but lacks URL.parse.
        // PDF.js needs both forms in the viewer and in its module workers.
        if(typeof URL.parse!=='function')URL.parse=function(value,base){
         try{return base===undefined?new URL(value):new URL(value,base);}catch(e){return null;}
        };
        if(typeof URL.canParse!=='function')URL.canParse=function(value,base){
         return URL.parse(value,base)!==null;
        };
        for(const api of [globalThis.Response,globalThis.Request,globalThis.Blob]){
         if(api&&api.prototype.arrayBuffer&&!api.prototype.bytes)
          Object.defineProperty(api.prototype,'bytes',{value:async function(){
           return new Uint8Array(await this.arrayBuffer());
          },configurable:true,writable:true});
        }
        if(!Uint8Array.prototype.toHex) Object.defineProperty(Uint8Array.prototype,'toHex',{value:function(){
          var s=''; for(var i=0;i<this.length;i++)s+=('0'+this[i].toString(16)).slice(-2); return s;
        },configurable:true,writable:true});
        if(!Promise.withResolvers) Promise.withResolvers=function(){
         var resolve,reject,promise=new this(function(a,b){resolve=a;reject=b;});
         return {resolve:resolve,reject:reject,promise:promise};
        };
        if(!Promise.try) Promise.try=function(fn){
         var args=Array.prototype.slice.call(arguments,1);
         return new this(function(resolve){resolve(fn.apply(undefined,args));});
        };
        if(!Uint8Array.fromBase64) Uint8Array.fromBase64=function(s){
         var raw=atob(s),u=new Uint8Array(raw.length);
         for(var i=0;i<u.length;i++)u[i]=raw.charCodeAt(i);
         return u;
        };
        if(!Uint8Array.prototype.toBase64) Object.defineProperty(Uint8Array.prototype,'toBase64',{value:function(){
         var raw='';
         for(var i=0;i<this.length;i+=8192)raw+=String.fromCharCode.apply(null,this.subarray(i,i+8192));
         return btoa(raw);
        },configurable:true,writable:true});
        """;
    private static final String BRIDGE="""
        (() => {
          'use strict';
          if (location.origin !== 'https://prism.invalid') return;
          const native=window.PrismFiles, key='__TOKEN__', blobs=new Map();
          if(location.pathname==='/markdown-to-pdf.html')
            window.print=()=>native.requestPrint(key);
          const officeText=(!globalThis.crossOriginIsolated || typeof SharedArrayBuffer==='undefined') &&
            /^[/](word|excel|powerpoint|odt|ods|odp|odg|rtf)-to-pdf[.]html$/.test(location.pathname);
          const notice=officeText?'Text import mode. This WebView supports text and page breaks. Images and formatting may be lost. Check for hidden content and formula text before sharing.':{
            '/timestamp-pdf.html':'Timestamping needs an online timestamp authority. This offline workspace cannot contact one.',
            '/pages-to-pdf.html':'Some Pages files contain a built-in PDF preview. If used, check its page count against the original.',
            '/vsd-to-pdf.html':'Check complex Visio drawings for layout differences. Legacy VSD needs the full office engine. Use VSDX on devices without it.',
            '/pub-to-pdf.html':'Legacy Publisher import is designed for text frames. Fonts, graphics and page layouts may differ.',
            '/pdf-to-pdfa.html':'Verify the result with a PDF/A validator before archiving.'
          }[location.pathname] || (/^[/](wps|wpd)-to-pdf[.]html$/.test(location.pathname)
              ? 'This converter preserves text and basic page breaks. Complex layout and embedded objects may be omitted.' : '');
          if(notice)document.addEventListener('DOMContentLoaded',()=>{
            const note=document.createElement('p');
            note.setAttribute('role','note');
            note.style.cssText='background:#332b1d;color:#ffe1a3;padding:12px 16px;font:15px/1.45 sans-serif';
            note.textContent=notice;
            document.body.prepend(note);
          },{once:true});
          let tail=Promise.resolve(), queued=0;
          const make=URL.createObjectURL.bind(URL), revoke=URL.revokeObjectURL.bind(URL);
          URL.createObjectURL=function(blob){ const u=make(blob);if(blob instanceof Blob)blobs.set(u,blob);return u; };
          URL.revokeObjectURL=function(u){ blobs.delete(String(u));return revoke(u); };
          const read = b => new Promise((resolve,reject) => {
            const reader=new FileReader();
            reader.onload=()=>resolve(reader.result.split(',')[1]);
            reader.onerror=reader.onabort=()=>reject(Error('Read failed'));
            reader.readAsDataURL(b);
          });
          function save(url,name) {
            if(typeof url!=='string'||!(url.startsWith('blob:'+location.origin+'/')||url.startsWith('data:')))return false;
            if(queued>=32){native.failed(key);return true;}
            const source=blobs.has(url) ? Promise.resolve(blobs.get(url)) : fetch(url).then(r=>r.blob()).catch(()=>null);
            queued++;
            tail=tail.then(async ()=>{
              const b=await source;
              if(!b||!native.begin(key,String(name||'Document'),b.type||'',b.size))throw Error('Begin failed');
              try {
                let seq=0;
                for(let off=0;off<b.size;off+=49152){
                  if(!native.append(key,seq++,await read(b.slice(off,off+49152))))throw Error('Chunk failed');
                }
                if(!native.complete(key))throw Error('Incomplete export');
              }catch(e){native.abort(key);throw e;}
            }).catch(()=>native.failed(key)).finally(()=>queued--);
            return true;
          }
          window.__prismSave=save;
          // Prefer WebView's normal focused clipboard. Some WebView builds lack
          // async clipboard support. The fallback can only request a confirmed
          // write, never read back clipboard contents.
          try {
            const api=navigator.clipboard||{};
            const write=api.writeText && api.writeText.bind(api);
            const copy=async text=>{
              if(write){try{return await write(text);}catch(_){}}
              if(!native.copyText(key,String(text)))throw Error('Clipboard unavailable');
            };
            if(!navigator.clipboard)Object.defineProperty(navigator,'clipboard',{value:api});
            Object.defineProperty(api,'writeText',{configurable:true,value:copy});
          } catch(_) {}
          const anchor=HTMLAnchorElement.prototype, click=anchor.click, dispatch=anchor.dispatchEvent;
          const consume=a=>a && a.hasAttribute('download') && save(a.href,a.download);
          anchor.click=function(...args){if(!consume(this))return click.apply(this,args);};
          anchor.dispatchEvent=function(e){if(e.type==='click'&&consume(this))return false;return dispatch.call(this,e);};
          document.addEventListener('click',e=>{
            if(consume(e.target?.closest?.('a[download]'))){e.preventDefault();e.stopImmediatePropagation();}
          },true);
          window.__prismReady=()=>{
            const open=window.open;
            window.open=(url,...args)=>save(String(url),'Document')?null:open.call(window,url,...args);
          };
        })();
        """;

    private static final class Pending {
        final File file;
        final String name,mime;
        final long size;
        Pending(File file,String name,String mime,long size){
            this.file=file;this.name=name;this.mime=mime;this.size=size;
        }
    }

    /** A write-only interface. JavaScript cannot supply a path or publish files. */
    public final class Receiver {
        private Pending item;
        private FileOutputStream sink;
        private long total,written;
        private int count,next;
        private boolean valid(String key){return !closed&&nonce.equals(key);}
        @JavascriptInterface public synchronized boolean begin(String key,String raw,String type,long bytes){
            if(!valid(key)||item!=null||count>=32||bytes<=0||bytes>MAX-total||raw==null||raw.length()>1024)return false;
            String name=raw.replaceAll("[\\p{Cc}\\p{Cf}/\\\\:*?\"<>|]","_").trim().replaceFirst("^[. ]+","");
            if(name.isEmpty())name="Document";
            if(type==null)type="";
            String mime=type.split(";",2)[0].trim().toLowerCase(Locale.ROOT);
            if(mime.length()>125||!mime.matches("[a-z0-9_+.-]+/[a-z0-9_+.-]+"))mime="application/octet-stream";
            int dot=name.lastIndexOf('.');
            String ext=dot>0?name.substring(dot+1).toLowerCase(Locale.ROOT):"";
            if(ext.isEmpty()){
                String guessed=MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
                if(guessed!=null)name+="."+guessed;
            } else if(mime.equals("application/octet-stream")){
                String guessed=MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if(guessed!=null)mime=guessed;
            }
            // Keep the extension even when Android must shorten a long display name.
            if(name.length()>110)name=name.substring(0,90)+"_"+name.substring(name.length()-18);
            try{
                File file=File.createTempFile("result-",".part",work);
                item=new Pending(file,name,mime,bytes);
                total+=bytes;count++;written=0;next=0;
                sink=new FileOutputStream(file);
                return true;
            }catch(IOException ex){reset();return false;}
        }
        @JavascriptInterface public synchronized boolean append(String key,int sequence,String encoded){
            if(!valid(key)||item==null||sequence!=next||encoded==null||encoded.length()>65536)return false;
            try{
                byte[] b=Base64.getDecoder().decode(encoded);
                if(b.length==0||b.length>49152||written+b.length>item.size)return false;
                sink.write(b);written+=b.length;next++;return true;
            }catch(IOException|IllegalArgumentException ex){reset();return false;}
        }
        @JavascriptInterface public synchronized boolean complete(String key){
            if(!valid(key)||item==null||written!=item.size)return false;
            try{
                sink.close();
                Pending ready=item;
                sink=null;item=null;
                runOnUiThread(()->{if(closed)discard(ready);else{outputs.add(ready);confirm();}});
                return true;
            }catch(IOException ex){reset();return false;}
        }
        @JavascriptInterface public void requestPrint(String key){
            if(!valid(key))return;
            runOnUiThread(()->{
                if(closed||isFinishing()||web==null||!((ROOT+"markdown-to-pdf.html").equals(web.getUrl())))return;
                try{
                    PrintManager manager=getSystemService(PrintManager.class);
                    manager.print("Prism Markdown",web.createPrintDocumentAdapter("Prism Markdown"),null);
                }catch(RuntimeException e){tell("Android printing is unavailable on this device.");}
            });
        }
        @JavascriptInterface public boolean copyText(String key,String text){
            if(!valid(key)||text==null||text.isEmpty()||text.length()>200000)return false;
            runOnUiThread(()->{
                if(closed||isFinishing()||copyPrompt!=null&&copyPrompt.isShowing())return;
                String preview=text.length()>180?text.substring(0,180)+"…":text;
                copyPrompt=new AlertDialog.Builder(PdfActivity.this).setTitle("Copy text to clipboard?")
                        .setMessage(preview).setNegativeButton("Cancel",null)
                        .setPositiveButton("Copy",(d,i)->{
                            try{getSystemService(android.content.ClipboardManager.class)
                                    .setPrimaryClip(ClipData.newPlainText("PDF text",text));}
                            catch(RuntimeException e){tell("The clipboard is unavailable.");}
                        }).show();
            });
            return true;
        }
        @JavascriptInterface public void abort(String key){if(valid(key))reset();}
        @JavascriptInterface public void failed(String key){if(valid(key))tell("Could not prepare the export. Save one file at a time, up to 512 MiB.");}
        synchronized void reset(){
            if(sink!=null)try{sink.close();}catch(IOException ignored){}
            if(item!=null)discard(item);
            sink=null;item=null;
        }
        synchronized void discard(Pending p){
            p.file.delete();total-=p.size;count--;
            if(closed)work.delete();
        }
    }
    private String folder(){return getSharedPreferences("settings",0).getString("tree","");}
    private void confirm(){
        if(prompting||outputs.isEmpty()||closed||isFinishing())return;
        prompting=true;
        Pending p=outputs.peek();
        prompt=new AlertDialog.Builder(this)
                .setTitle(folder().isEmpty()?"Save to Downloads/Prism?":"Save to your output folder?")
                .setMessage(p.name+"\n"+android.text.format.Formatter.formatFileSize(this,p.size))
                .setPositiveButton("Save",(d,i)->resolve(true))
                .setNegativeButton("Discard",(d,i)->resolve(false))
                .setOnCancelListener(d->resolve(false)).show();
    }
    private void resolve(boolean save){
        if(closed||outputs.isEmpty())return;
        prompt=null;
        Pending p=outputs.remove();
        if(!save){receiver.discard(p);prompting=false;confirm();return;}
        io.execute(()->{
            try{
                LibraryView.save(this,p.file,p.name,p.mime,folder(),"Offline PDF tools",()->closed);
                tell(folder().isEmpty()?"Saved to Downloads/Prism":"Saved to your output folder");
            }catch(Exception ex){tell("Could not save this document. Check free storage and try again.");}
            finally{receiver.discard(p);runOnUiThread(()->{prompting=false;confirm();});}
        });
    }
    private void back(){if(web!=null&&web.canGoBack())web.goBack();else finish();}
    @SuppressWarnings("deprecation") @Override public void onBackPressed(){back();}
    @Override protected void onDestroy(){
        closed=true;
        if(prompt!=null)prompt.dismiss();
        if(copyPrompt!=null)copyPrompt.dismiss();
        if(picker!=null){picker.onReceiveValue(null);picker=null;}
        if(web!=null){
            web.stopLoading();
            web.removeJavascriptInterface("PrismFiles");
            if(web.getParent() instanceof ViewGroup)((ViewGroup)web.getParent()).removeView(web);
            web.clearHistory();web.clearCache(true);web.destroy();web=null;
            WebStorage.getInstance().deleteOrigin("https://prism.invalid");
        }
        receiver.reset();
        while(!outputs.isEmpty())receiver.discard(outputs.remove());
        io.shutdown();
        if(work!=null)work.delete();
        super.onDestroy();
    }
}
