(async function(choices,formats,pdfScript,fileScript,parallel) {
const delay=ms=>new Promise(done=>setTimeout(done,ms));
const emit=(type,n,x)=>console.log("QA!"+type+" "+n+" "+JSON.stringify(x));
const root=document.body;
root.replaceChildren();
const run=async name=>{
 const start=Date.now(), f=document.createElement('iframe');
 f.style.cssText='position:fixed;top:0;left:0;width:380px;height:620px;z-index:5;opacity:.01;border:none';
 let watchdog;
 try{
  const loaded=new Promise((yes,no)=>{
    f.onload=yes; f.onerror=()=>no('frame load error');
    watchdog=setTimeout(()=>no('frame load timeout'),120000);
  });
  f.src='/'+name+'.html';root.appendChild(f);await loaded;clearTimeout(watchdog);
  let w=f.contentWindow;
  const body=w.document.body;
  if(!body||!body.textContent.trim().length||!w.__prismReady)throw Error('No document or bridge');
  emit("open",name,[w.document.querySelectorAll("input[type=file]").length, Date.now()-start,String(body.innerText).slice(0,60)]);
  w.__prismReady();
  if(parallel<0)return;
  if(['timestamp-pdf','unlock-pdf','remove-restrictions'].includes(name))return;
  if(formats[name])w.__fixture=formats[name];
  w.prismSamples=formats.samples;
  w.eval(formats[name]?fileScript:pdfScript);
  for(let i=0;i<108;i++){
   await delay(750);
   if(w.__prismTest && w.__prismTest.status!=='running')break;
  }
  if(w.prismInteractive && w.__prismTest?.status==='manual' && ['edit-pdf','sign-pdf','crop-pdf','add-stamps','pdf-workflow'].includes(name)){
    try{await w.prismInteractive(name)}catch(e){w.__prismTest.status='manual'; w.__prismTest.detail=String(e);}
  }
  const result=w.__prismTest||{status:'failed',detail:'Runner missing'};
  const b=w.__prismOutput;
  if(b && b.length<1500000){
   const base64=b.slice(b.indexOf(',')+1);
   result.magic=base64.slice(0,16); result.bytes64=base64.length;
   if(base64.length<1400000){
    for(let i=0;i<base64.length;i+=1750)emit("bytes",name,[i,base64.slice(i,i+1750)]);
   }
  }
  result.ms=Date.now()-start;
  emit("result",name,result);
 }catch(e){emit("error",name,String(e).slice(0,220));}
 finally{clearTimeout(watchdog);f.remove();}
};
try{
 emit('engine', 'wv',[navigator.userAgent,crossOriginIsolated,typeof Promise.withResolvers]);
 // The list is served by the Android host in the same order as the dashboard.
 const jobs=choices.slice();
 async function task(){while(jobs.length)await run(jobs.shift())}
 await Promise.all(Array.from({length:Math.abs(parallel)},task));
} catch(e){emit("fatal",'all',String(e));}finally{emit("done",'all',choices.length)}
})
