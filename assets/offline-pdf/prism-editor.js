// SPDX-License-Identifier: GPL-3.0-only
// Both modules are part of the pinned offline pack. PDF.js renders one page at
// a time. pdf-lib adds transparent artwork while keeping the source PDF text.
import {getDocument, GlobalWorkerOptions} from './pdfjs-viewer/pdf.mjs';
import {n as initPdfLib, t as pdfLib} from './assets/es-BaHijgnO.js';
initPdfLib();
GlobalWorkerOptions.workerSrc='/pdfjs-viewer/pdf.worker.mjs';

const $=id=>document.getElementById(id);
const stage=$('stage'), paper=$('paper'), base=$('preview'), ink=$('ink'), pad=$('pad');
const saveButton=$('process-btn');
const instructions={
  pan:'Drag to scroll. Swipe the toolbar for more tools.',
  text:'Tap the page where the text should start.',
  pen:'Draw on the page. Switch to Pan to scroll.',
  highlight:'Drag across a line of text to highlight it.',
  sign:'Tap to place your signature or drag to set its width.',
  shape:'Drag on the page to draw the selected shape.',
  pages:'Move, rotate or delete the current page. Undo restores it.'
};
const sizes={text:16,pen:2,highlight:14,shape:2};
const colors={text:'#15151c',pen:'#224ec6',highlight:'#ffe200',shape:'#cb3354'};
let source, reader, pages=[], index=0, zoom=1, mode='pan', visible=-1, rendering=false, saving=false;
let draft=null, pointer=null, stamp=null, point=null, alertTimer;
const undo=[], redo=[];
const active=()=>pages[index];
const radians=deg=>deg*Math.PI/180;
const clamp=(value,min,max)=>Math.max(min,Math.min(value,max));

function warn(text){
  $('error').textContent=text;
  $('error').hidden=false;
  clearTimeout(alertTimer);
  alertTimer=setTimeout(()=>$('error').hidden=true,5200);
}
$('error').onclick=()=>$('error').hidden=true;
$('acquire').onclick=()=>$('file-input').click();
$('file-input').onchange=async ev=>{
  const file=ev.target.files?.[0];
  if(!file)return;
  $('acquire').disabled=true;
  $('message').textContent='Opening PDF…';
  try{
    // PDF.js transfers its buffer to a worker. Keep just the File for export.
    reader=await getDocument({data:await file.arrayBuffer(),isEvalSupported:false,
      cMapUrl:'/pdfjs-viewer/cmaps/',cMapPacked:true,standardFontDataUrl:'/pdfjs-viewer/standard_fonts/',
      wasmUrl:'/pdfjs-viewer/wasm/',iccUrl:'/pdfjs-viewer/iccs/'}).promise;
    if(!reader.numPages)throw Error('No pages');
    source=file;
    pages=Array.from({length:reader.numPages},(_,i)=>({id:i,turn:0,marks:[]}));
    $('name').textContent=file.name;
    $('start').hidden=true;
    $('editor').hidden=false;
    choose('pan');
    showPage();
  }catch(e){
    ev.target.value='';
    $('message').textContent=e.name==='PasswordException'?'Unlock this PDF first, then open the unlocked copy.':'Could not open that PDF. Try a different file.';
  }finally{$('acquire').disabled=false;}
};

function update(){
  $('where').textContent=(index+1)+' / '+pages.length;
  $('prev').disabled=$('earlier').disabled=index===0;
  $('next').disabled=$('later').disabled=index===pages.length-1;
  $('delete').disabled=pages.length===1;
  $('undo').disabled=!undo.length;
  $('redo').disabled=!redo.length;
  $('zoom-out').disabled=zoom<=0.5;
  $('zoom-in').disabled=zoom>=4;
  saveButton.disabled=rendering||saving||visible<0;
  $('hint').textContent=saving?'Preparing a copy…':rendering?'Rendering page…':instructions[mode];
}
function choose(tool){
  mode=tool;
  for(const button of $('tools').children)button.setAttribute('aria-pressed',button.dataset.tool===tool);
  $('style').hidden=!(tool in sizes);
  $('shape').hidden=tool!=='shape';
  $('organize').hidden=tool!=='pages';
  ink.classList.toggle('pan',tool==='pan'||tool==='pages');
  if(tool in sizes){
    $('color').value=colors[tool];
    $('size').min=tool==='text'?6:1;
    $('size').max=tool==='text'?72:tool==='highlight'?48:18;
    $('size').value=sizes[tool];
    $('size-label').textContent=sizes[tool]+' pt';
  }
  update();
}
for(const button of $('tools').children)button.onclick=()=>{
  if(button.dataset.tool==='sign'){
    clearPad();
    $('signature').showModal();
  }else choose(button.dataset.tool);
};
$('page-tools').onclick=()=>choose(mode==='pages'?'pan':'pages');
$('color').oninput=e=>colors[mode]=e.target.value;
$('size').oninput=e=>{
  sizes[mode]=Number(e.target.value);
  $('size-label').textContent=sizes[mode]+' pt';
};

let width=0,height=0,angle=0;
function layout(){
  if(!width||visible!==active()?.id)return;
  angle=(active().turn+active().rotation)%360;
  const sideways=angle%180!==0;
  const w=sideways?height:width,h=sideways?width:height;
  const scale=zoom*Math.min((stage.clientWidth-24)/w,(stage.clientHeight-24)/h);
  $('frame').style.width=w*scale+'px';
  $('frame').style.height=h*scale+'px';
  $('frame').style.marginTop=Math.max(0,(stage.clientHeight-24-h*scale)/2)+'px';
  paper.style.width=width*scale+'px';
  paper.style.height=height*scale+'px';
  paper.style.transform='translate(-50%, -50%) rotate('+angle+'deg)';
}
new ResizeObserver(layout).observe(stage);
function resolution(w,h,target){
  return Math.min(target/Math.max(w,h),Math.sqrt(4200000/(w*h)),4);
}
async function showPage(){
  draft=null;pointer=null;
  update();
  if(visible===active().id){layout();redraw();return;}
  if(rendering)return;
  rendering=true;
  visible=-1;
  paper.hidden=true;
  $('editor').inert=true;
  update();
  const page=active();
  try{
    const pdfPage=await reader.getPage(page.id+1);
    // Keep the original coordinate system. Rotate the preview and annotation
    // layer together, even for documents that arrived with a /Rotate value.
    const view=pdfPage.getViewport({scale:1,rotation:0});
    width=view.width;height=view.height;
    page.rotation=(pdfPage.rotate+360)%360;
    const viewport=pdfPage.getViewport({scale:resolution(width,height,2300),rotation:0});
    base.width=ink.width=Math.ceil(viewport.width);
    base.height=ink.height=Math.ceil(viewport.height);
    await pdfPage.render({canvasContext:base.getContext('2d'),viewport}).promise;
    pdfPage.cleanup();
    visible=page.id;
    paper.hidden=false;
    layout();redraw();
    stage.scrollTo(0,0);
  }catch(e){warn('Cannot display this page. Try another page.');}
  finally{rendering=false;$('editor').inert=false;update();}
}
function go(n){
  if(n<0||n>=pages.length||rendering)return;
  index=n;showPage();
}
$('prev').onclick=()=>go(index-1);
$('next').onclick=()=>go(index+1);
$('where').onclick=()=>{
  $('number').max=pages.length;
  $('number').value=index+1;
  $('jump').showModal();
  $('number').select();
};
$('jump-form').onsubmit=e=>{e.preventDefault();$('jump').close();go(Number($('number').value)-1);};
for(const button of document.querySelectorAll('[data-close]'))button.onclick=()=>button.closest('dialog').close();
for(const [id,delta] of [['zoom-in',0.5],['zoom-out',-0.5],['fit',0]]){
  $(id).onclick=()=>{zoom=delta?clamp(zoom+delta,0.5,4):1;layout();update();};
}

// Immutable page data lets undo restore a deleted page with its marks without
// retaining a canvas or duplicating the entire PDF for each operation.
function commit(next,pos=index){
  undo.push({pages,index});if(undo.length>60)undo.shift();
  redo.length=0;
  pages=next;index=pos;
  showPage();
}
function replacePage(changes){
  const next=pages.slice();
  next[index]={...active(),...changes};
  commit(next);
}
function restore(from,to){
  if(!from.length)return;
  to.push({pages,index});
  ({pages,index}=from.pop());
  showPage();
}
$('undo').onclick=()=>restore(undo,redo);
$('redo').onclick=()=>restore(redo,undo);
$('rotate').onclick=()=>replacePage({turn:(active().turn+90)%360});
$('delete').onclick=()=>{
  if(pages.length>1)commit(pages.filter((p,i)=>i!==index),Math.min(index,pages.length-2));
};
function move(delta){
  const next=pages.slice(),target=index+delta;
  next.splice(target,0,...next.splice(index,1));
  commit(next,target);
}
$('earlier').onclick=()=>move(-1);
$('later').onclick=()=>move(1);

function paint(ctx,mark){
  const {kind,points,color,size}=mark;
  const [x,y]=points[0], [u,v]=points[points.length-1];
  ctx.save();
  ctx.lineWidth=size;
  ctx.lineCap='round';ctx.lineJoin='round';
  ctx.fillStyle=ctx.strokeStyle=color;
  ctx.beginPath();
  if(kind==='text'||kind==='sign'){
    ctx.translate(x,y);ctx.rotate(-radians(mark.angle));
    if(kind==='text'){
      ctx.font=size+'px sans-serif';ctx.textBaseline='top';
      mark.value.split('\n').forEach((line,i)=>ctx.fillText(line,0,i*size*1.2));
    }else{
      const d=Math.hypot(u-x,v-y), w=d>5?d:mark.defaultWidth;
      ctx.drawImage(mark.stamp,0,0,w,w*mark.stamp.height/mark.stamp.width);
    }
  }else if(kind==='shape'&&mark.shape==='Rectangle')ctx.strokeRect(x,y,u-x,v-y);
  else if(kind==='shape'&&mark.shape==='Ellipse'){
    ctx.ellipse((x+u)/2,(y+v)/2,Math.abs(x-u)/2,Math.abs(y-v)/2,0,0,2*Math.PI);ctx.stroke();
  }else{
    if(kind==='highlight'){ctx.globalAlpha=.36;ctx.lineCap='square';}
    ctx.moveTo(x,y);
    if(kind==='pen')for(const [px,py] of points)ctx.lineTo(px,py);
    else ctx.lineTo(u,v);
    ctx.stroke();
  }
  ctx.restore();
}
function renderMarks(canvas,page,preview=false){
  const ctx=canvas.getContext('2d');
  ctx.resetTransform();ctx.clearRect(0,0,canvas.width,canvas.height);
  ctx.scale(canvas.width/page.w,canvas.height/page.h);
  for(const mark of page.marks)paint(ctx,mark);
  if(preview&&draft)paint(ctx,draft);
}
function redraw(){
  renderMarks(ink,{w:width,h:height,marks:active().marks},true);
}
function add(mark){replacePage({marks:[...active().marks,mark],w:width,h:height});}
function position(e){
  const rect=ink.getBoundingClientRect();
  const x=clamp((e.clientX-rect.left)/rect.width,0,1),y=clamp((e.clientY-rect.top)/rect.height,0,1);
  const [a,b]=angle===90?[y,1-x]:angle===180?[1-x,1-y]:angle===270?[1-y,x]:[x,y];
  return [a*width,b*height];
}
ink.onpointerdown=e=>{
  if(pointer!==null||ink.classList.contains('pan')||rendering||saving)return;
  point=position(e);
  if(mode==='text'){
    $('words').value='';$('entry').showModal();$('words').focus();return;
  }
  pointer=e.pointerId;
  if(ink.hasPointerCapture(pointer)||e.isTrusted)ink.setPointerCapture(pointer);
  draft={kind:mode,points:[point],color:colors[mode],size:sizes[mode],angle,shape:$('shape').value};
  if(mode==='sign')Object.assign(draft,{stamp,defaultWidth:(angle%180?height:width)*0.3});
};
ink.onpointermove=e=>{
  if(!draft||pointer!==e.pointerId)return;
  if(mode==='pen')draft.points.push(position(e));else draft.points[1]=position(e);
  redraw();
};
ink.onpointerup=e=>{
  if(!draft||pointer!==e.pointerId)return;
  ink.onpointermove(e);
  const mark=draft;pointer=null;draft=null;
  add(mark);
};
ink.onpointercancel=()=>{pointer=null;draft=null;redraw();};
$('text-form').onsubmit=e=>{
  e.preventDefault();
  const value=$('words').value;
  if(!value.trim())return;
  $('entry').close();
  add({kind:'text',points:[point],color:colors.text,size:sizes.text,angle,value});
};

let signing=null;
const pen=pad.getContext('2d');
function clearPad(){
  signing=null;pen.clearRect(0,0,pad.width,pad.height);$('use').disabled=true;
}
$('clear').onclick=clearPad;
function padPoint(e){
  const rect=pad.getBoundingClientRect();
  return [(e.clientX-rect.left)*pad.width/rect.width,(e.clientY-rect.top)*pad.height/rect.height];
}
pad.onpointerdown=e=>{
  if(signing!==null)return;
  signing=e.pointerId;
  if(e.isTrusted)pad.setPointerCapture(signing);
  pen.strokeStyle='#131a38';pen.lineWidth=6;pen.lineCap='round';pen.lineJoin='round';
  pen.beginPath();pen.moveTo(...padPoint(e));
};
pad.onpointermove=e=>{
  if(signing!==e.pointerId)return;
  pen.lineTo(...padPoint(e));pen.stroke();$('use').disabled=false;
};
pad.onpointercancel=pad.onpointerup=()=>signing=null;
$('use').onclick=()=>{
  stamp=document.createElement('canvas');stamp.width=pad.width;stamp.height=pad.height;
  stamp.getContext('2d').drawImage(pad,0,0);
  $('signature').close();choose('sign');
};

async function save(){
  saving=true;$('editor').inert=true;update();
  try{
    const pdf=await pdfLib.PDFDocument.load(await source.arrayBuffer());
    const original=pdf.getPages();
    // Reorder within the source document, preserving original content streams,
    // page references and fonts. Only new marks are flattened to transparency.
    if(pages.length!==original.length||pages.some((p,i)=>p.id!==i)){
      for(let i=original.length-1;i>=0;i--)pdf.removePage(i);
      for(const item of pages)pdf.addPage(original[item.id]);
    }
    for(const item of pages){
      const page=original[item.id];
      if(item.turn)page.setRotation(pdfLib.degrees((page.getRotation().angle+item.turn)%360));
      if(!item.marks.length)continue;
      const layer=document.createElement('canvas');
      const s=resolution(item.w,item.h,3000);
      layer.width=Math.ceil(item.w*s);layer.height=Math.ceil(item.h*s);
      renderMarks(layer,item);
      const png=await new Promise(resolve=>layer.toBlob(resolve,'image/png'));
      layer.width=layer.height=1;
      const image=await pdf.embedPng(await png.arrayBuffer());
      page.drawImage(image,page.getCropBox());
    }
    const bytes=await pdf.save();
    const a=document.createElement('a');
    a.download=source.name.replace(/\.pdf$/i,'')+'-edited.pdf';
    a.href=URL.createObjectURL(new Blob([bytes],{type:'application/pdf'}));
    a.click();
    setTimeout(()=>URL.revokeObjectURL(a.href),20000);
  }catch(e){warn('Could not save a copy. Check that this PDF is unlocked and try again.');}
  finally{saving=false;$('editor').inert=false;update();}
}
saveButton.onclick=save;
