(function(){
'use strict';
if(window.__prismTest)return;
var fixtures=window.prismSamples;
var test=window.__prismTest={status:'running',stage:'load',detail:''};
var tool=location.pathname.split('/').pop().replace(/\.html$/,'');
var by=function(id){return document.getElementById(id)};
function done(status,detail){if(test.status==='running'){test.status=status;test.detail=String(detail).slice(0,300);}}
function event(el,name){el.dispatchEvent(new Event(name,{bubbles:true}));}
function set(el,val){if(typeof el==='string')el=by(el);if(el){el.value=val;event(el,'input');event(el,'change');}}
function shown(el){if(!el||el.disabled||!el.getClientRects().length)return false;return getComputedStyle(el).visibility!=='hidden';}
function click(id){var e=by(id);if(e&&!e.disabled){e.click();return true;}return false;}
function upload(id,keys){
 var input=by(id);if(!input)throw Error('Missing input '+id);
 var dt=new DataTransfer();
 keys.forEach(function(key){
  if(key==='text')dt.items.add(new File(['Prism test'],'test.txt',{type:'text/plain'}));
  else{var b=atob(fixtures[key]),bytes=new Uint8Array(b.length);for(var i=0;i<b.length;i++)bytes[i]=b.charCodeAt(i);dt.items.add(new File([bytes],key==='cert'?'test.p12':key+'.pdf',{type:key==='cert'?'application/x-pkcs12':'application/pdf'}));}
 });
 input.files=dt.files;event(input,'change');
}
var blobs=new Map(),make=URL.createObjectURL.bind(URL),revoke=URL.revokeObjectURL.bind(URL);
URL.createObjectURL=function(b){var u=make(b);if(b instanceof Blob)blobs.set(u,b);return u;};
URL.revokeObjectURL=function(u){blobs.delete(u);return revoke(u);};
var saved=false;
function save(u,name){
 if(!/^(blob:|data:)/.test(u))return false;
 if(saved)return true;
 saved=true;test.stage='download';test.name=name;
 (blobs.has(u)?Promise.resolve(blobs.get(u)):fetch(u).then(function(r){return r.blob()})).then(function(b){
  test.bytes=b.size;test.mime=b.type;
  if(!b.size)return done('fail','Empty download');
  if(b.size>=1048576)return done('manual','Large output captured, not reopened');
  var r=new FileReader();r.onload=function(){window.__prismOutput=String(r.result);done('pass','Download captured; output verification separate')};r.onerror=function(){done('fail','Output read error')};r.readAsDataURL(b);
 }).catch(function(e){done('fail',e.message)});
 return true;
}
var anchor=HTMLAnchorElement.prototype,ac=anchor.click,ad=anchor.dispatchEvent;
function cap(a){return a.hasAttribute('download')&&save(a.href,a.download);}
anchor.click=function(){if(!cap(this))return ac.apply(this,arguments)};
anchor.dispatchEvent=function(e){if(e.type==='click'&&cap(this))return false;return ad.call(this,e)};
var wo=window.open;window.open=function(u){if(!save(String(u),'window'))return wo.apply(this,arguments);};
window.addEventListener('error',function(e){test.error=e.message||'Script error';});
window.addEventListener('unhandledrejection',function(e){test.error=String(e.reason).slice(0,180)});
var inputs={'add-stamps':'pdfFile','pdf-to-json':'pdfFiles','form-creator':'pdfFileInput','pdf-multi-tool':'pdf-file-input'};
var buttons={'pdf-multi-tool':'export-pdf-btn','edit-pdf-text':'save','pdf-to-json':'convertBtn','crop-pdf':'crop-button','pdf-booklet':'download-btn','page-dimensions':'export-csv-btn','add-stamps':'save-stamped-btn',bookmark:'download-btn','table-of-contents':'generate-btn','form-creator':'downloadBtn'};
var mainButtons=['merge-pdf','alternate-merge','pdf-to-zip'];
var fields={'page-range':'1-2','pages-to-delete':'2','pages-to-extract':'1-2','page-position':'1','page-count':'1','batch-custom-angle':'30','header-left':'Prism Test','watermark-text':'PRISM','user-password-input':'testUser','owner-password-input':'testOwner','new-owner-password':'testOwner','new-user-password':'testUser','meta-title':'Prism Updated','rasterize-dpi':'72','posterize-rows':'2','posterize-cols':'1','tiff-dpi':'72','setting-brightness':'10','background-color':'#ffeedd','text-color-input':'#0000aa'};
function run(){
 if(tool==='wasm-settings')return done(document.body.innerText.includes('Offline processing engines')?'pass':'fail','Static engine information page');

 if(tool==='pdf-workflow')return done('manual','Workflow requires graph creation');
 if(tool==='timestamp-pdf')return done(document.body.innerText.includes('This offline workspace cannot contact one')?'notice':'fail','Checked the offline warning. No timestamp requested.');
 test.stage='upload';
 if(tool==='unlock-pdf'||tool==='remove-restrictions')upload('file-input',['known']);
 else if(tool==='pdf-to-bmp')upload('file-input',['small']);
 else if(tool==='overlay-pdf'){upload('base-file-input',['main']);upload('overlay-file-input',['other']);}
 else if(tool==='compare-pdfs'){upload('file-input-1',['main']);upload('file-input-2',['other']);}
 else upload(inputs[tool]||'file-input',mainButtons.indexOf(tool)!==-1?['main','other']:['main']);
 test.stage='file selected';
 var tick=0,configured=false,ran=false;
 var interval=setInterval(function(){try{
  if(test.status!=='running'){clearInterval(interval);return;}
  if(++tick>180){clearInterval(interval);return done('timeout',test.error||'No completed result');}
  if(saved)return;
  var msg=by('alert-message')||by('errorModalMessage');
  if(shown(msg)&&msg.innerText){
   test.alert=msg.innerText.trim().slice(0,220);
   if(/error|fail|cannot |could not|invalid|missing|not found|unable|unsupported/i.test(test.alert))return done('fail',test.alert);
  }
  if(shown(by('loader-modal'))||shown(by('loading-overlay')))return;
  if(tool==='validate-signature-pdf'&&by('results-container')&&by('results-container').innerText.trim())return done('pass','Unsigned document report: '+by('results-container').innerText);
  if(tool==='view-metadata'&&by('metadata-display')&&/Prism QA/.test(by('metadata-display').innerText))return done('pass','Fixture title verified');
  if(tool==='compare-pdfs'&&shown(by('compare-viewer'))&&/3/.test(by('total-pages-display-compare').innerText)){if(+by('summary-removed-count').innerText&&+by('summary-added-count').innerText)return done('pass','Added and deleted items detected');return;}
  if(tool==='extract-images'&&shown(by('download-all-btn'))&&by('images-grid').children.length){click('download-all-btn');return;}
  if(tool==='ocr-pdf'&&shown(by('download-txt-btn'))){click('download-txt-btn');return;}
  if(tool==='pdf-booklet'&&!shown(by('download-btn'))&&shown(by('preview-btn'))&&!ran){click('preview-btn');ran=true;return;}
  if(!!by('confirm-proceed')&&shown(by('confirm-proceed')))click('confirm-proceed');
  if(tool==='pdf-layers'&&shown(by('new-layer-name'))){
   if(!ran){set('new-layer-name','Prism test');click('add-layer-btn');ran=true;return;}
   if(shown(by('save-layers-btn'))&&test.stage!=='save'){click('save-layers-btn');test.stage='save';}
   return;
  }
  if(!configured&&tick>=3){
    if(tool==='edit-attachments'){
      var remove=document.querySelector('#attachments-list button');if(!remove)return;remove.click();
    }
    if(tool==='ocr-pdf'){
      var lang=document.querySelector('.lang-checkbox[value=eng]')||document.querySelector('.lang-checkbox');if(!lang)return;
      if(!lang.checked)lang.click();
    }
    if(tool==='organize-pdf'&&by('page-grid').children.length!==3)return;
    if(tool==='pdf-multi-tool'&&(!/Page 3/.test(by('pages-container').innerText)||tick<6))return;
    if(tool==='rotate-pdf'&&by('page-thumbnails').children.length!==3)return;
    if(tool==='form-filler'){
     const frame=document.querySelector('#pdf-viewer-container iframe');
     const view=frame?.contentWindow, app=view?.PDFViewerApplication;
     const field=frame?.contentDocument?.querySelector('.annotationLayer input[type=text],.annotationLayer textarea');
     const button=frame?.contentDocument?.getElementById('downloadButton');
     if(!field||!app?.pdfDocument||!app.downloadManager||!button||button.disabled)return;
     // The embedded PDF.js viewer owns the download. Capture its serialized
     // output after the real form and Save controls have handled the edit.
     // Cross-frame anchor hooks can miss the viewer's short-lived blob URL.
     if(!ran){
       app.downloadManager.download=function(data,url,name){
         if(!data?.byteLength)return done('fail','No serialized form data');
         const blob=new Blob([data],{type:'application/pdf'});
         const local=URL.createObjectURL(blob);
         save(local,name);
         URL.revokeObjectURL(local);
       };
       field.focus();
       field.value='Prism filled';
       field.dispatchEvent(new view.Event('input',{bubbles:true}));
       field.dispatchEvent(new view.Event('change',{bubbles:true}));
       field.blur();
       ran=true;
       test.stage='field edited';
       return;
     }
     if(!app.pdfDocument.annotationStorage.size)return;
    }
    if(tool==='edit-pdf-text'){
      var findControl=Array.from(document.querySelectorAll('[title="Find & replace"],#find')).find(shown);
      if(!ran&&!findControl)return;
      if(!ran){findControl.click();set('findText','Prism');ran=tick;return;}
      if(tick-ran<5)return;
      set('replText','ALPHA');click('replAll');
    }
    if(tool==='form-creator'){
      if(!shown(by('addPageBtn')))return;
      click('addPageBtn');
    }
    if(tool==='pdf-multi-tool'){click('select-all-btn');click('bulk-rotate-btn');}

    Object.keys(fields).forEach(function(key){var e=by(key);if(e&&e.tagName==='SELECT'&&![].some.call(e.options,function(o){return o.value===fields[key]}))return;if(e&&shown(e))set(e,fields[key]);});
    if(tool==='add-attachments')upload('attachment-files-input',['text']);
    if(tool==='rotate-pdf')click('rotate-all-right');
    if(tool==='rotate-custom')click('batch-apply');
    if(tool==='organize-pdf'){set('page-order-input','3,1,2');click('apply-order-btn');}
    if(tool==='remove-blank-pages')click('detect-btn');
    if(tool==='bookmark'){click('show-bookmarks-btn');set('bookmark-title','Prism QA');click('add-top-level-btn');}
    if(tool==='add-page-labels'){if(!document.querySelector('#label-rules input'))click('add-rule-btn');set(document.querySelector('input[placeholder*="1-"]'),'1-3');}
    if(tool==='duplex-collate')click('auto-split-btn');
    if(tool==='digital-sign-pdf'){
      if(!shown(by('certificate-section')))return;
      upload('cert-input',['cert']);
      setTimeout(function(){set('cert-password','test-only')},750);
      configured=true;test.stage='configured';return;
    }
    if(tool==='sign-pdf'||tool==='add-stamps'||tool==='crop-pdf'||tool==='edit-pdf')return done('manual','Interactive edit or signature required after file selection');
    configured=true;test.stage='configured';return;
  }
  if(configured&&test.stage==='configured'&&shown(by(buttons[tool]||'process-btn'))){
    if(tool==='unlock-pdf')set('password-input','prism-sample');
    if(tool==='remove-restrictions')set('owner-password-remove','prism-sample');
    if(tool==='split-pdf')set('page-range','1-2');
    test.stage='process';click(buttons[tool]||'process-btn');
  }
 }catch(e){done('fail',e.message);}},180);
}
try{run();}catch(e){done('fail',e.message);}
})();
