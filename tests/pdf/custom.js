window.prismInteractive = async function(tool) {
  const delay=ms=>new Promise(r=>setTimeout(r,ms));
  const test=window.__prismTest;
  await delay(250); // Let the initial file selector finish polling.
  test.status='running';
  test.stage='edit';
  const end=Date.now()+35000;
  const wait=async (label,get)=>{
    test.detail=label;
    while(Date.now()<end) {
      const value=get();
      if(value)return value;
      await delay(120);
    }
    throw Error('Timed out waiting for '+label);
  };
  const surface=()=>document.querySelector('embedpdf-container')?.shadowRoot||document;
  const shown=e=>e&&!e.disabled&&e.getClientRects().length&&getComputedStyle(e).visibility!=='hidden';
  const find=(selector,doc=surface())=>wait(selector,()=>Array.from(doc.querySelectorAll(selector)).find(shown));
  const byText=(label,last=false)=>wait(label,()=>{
    const hits=Array.from(surface().querySelectorAll('*')).filter(e=>e.textContent.trim()===label&&!e.children.length&&shown(e));
    return last?hits[hits.length-1]:hits[0];
  });
  function fire(el,type,x,y,down=false){
    const win=el.ownerDocument.defaultView;
    const EventType=type.startsWith('pointer')?win.PointerEvent:win.MouseEvent;
    el.dispatchEvent(new EventType(type,{bubbles:true,cancelable:true,view:win,clientX:x,clientY:y,buttons:down?1:0,button:0,pointerType:'mouse',pointerId:1,isPrimary:true}));
  }
  async function gesture(box,ax,ay,bx=ax,by=ay) {
    const rect=box.getBoundingClientRect();
    const x=rect.x+ax*rect.width, y=rect.y+ay*rect.height;
    const doc=box.ownerDocument;
    const layer=doc===document?surface():doc;
    const el=layer.elementFromPoint(x,y)||box;
    fire(el,'pointerdown',x,y,true);fire(el,'mousedown',x,y,true);
    for(let i=1;i<=9;i++){
      const px=x+(bx-ax)*rect.width*i/9,py=y+(by-ay)*rect.height*i/9;
      const target=layer.elementFromPoint(px,py)||el;
      fire(target,'pointermove',px,py,true);fire(target,'mousemove',px,py,true);
      await delay(23);
    }
    const ex=rect.x+bx*rect.width,ey=rect.y+by*rect.height;
    fire(el,'pointerup',ex,ey);fire(el,'mouseup',ex,ey);
    if(ax===bx&&ay===by)fire(el,'click',x,y);
  }
  function select(el,file){
    const dt=new DataTransfer();
    dt.items.add(file);el.files=dt.files;
    el.dispatchEvent(new Event('change',{bubbles:true}));
  }
  if(tool==='pdf-workflow'){
    const graph={version:1,nodes:['PDFInputNode','ReversePagesNode','DownloadNode'].map((type,i)=>({
      id:String(i),type,position:{x:28+270*i,y:80},controls:i===2?{filename:'reverse-prism'}:{}
    })),connections:[0,1].map(i=>({id:String(i),source:String(i),target:String(i+1),sourceOutput:'pdf',targetInput:'pdf'}))};
    const btn=await find('#import-btn');
    const original=HTMLInputElement.prototype.click;
    try{
      HTMLInputElement.prototype.click=function(){
        if(this.type==='file')select(this,new File([JSON.stringify(graph)],'reverse.json',{type:'application/json'}));
        else original.call(this);
      };
      btn.click();
    } finally{HTMLInputElement.prototype.click=original;}
    await delay(900);
    const node=await byText('PDF Input',true);
    node.scrollIntoView({block:'center',inline:'center'});await delay(200);
    fire(node,'pointerdown',75,100,true);fire(node,'mousedown',75,100,true);await delay(150);fire(node,'pointerup',75,100);fire(node,'mouseup',75,100);node.click();
    const input=await wait('workflow file',()=>document.querySelector('input[type=file][accept=".pdf"]'));
    const data=Uint8Array.from(atob(window.prismSamples.main),s=>s.charCodeAt(0));
    select(input,new File([data],'main.pdf',{type:'application/pdf'}));
    await delay(550);(await find('#run-btn')).click();
  } else if(tool==='crop-pdf') {
    const canvas=await find('.cropper-canvas');
    canvas.scrollIntoView({block:'center'});await delay(350);
    await gesture(canvas,.04,.07,.85,.75);
    const all=await find('#apply-to-all-toggle');
    if(!all.checked)all.click();
    await delay(330);(await find('#crop-button')).click();
  } else if(tool==='edit-pdf'){
    (await find('#embed-pdf-container',document)).scrollIntoView({block:'start'});await delay(450);
    (await byText('View')).click();await delay(300);
    (await byText('Shapes',true)).click();await delay(300);
    (await find('[aria-label=Rectangle],[title=Rectangle]')).click();await delay(450);
    await gesture(document.querySelector('#embed-pdf-container'),.38,.58,.70,.74);
    await delay(550);(await find('#download-edited-pdf',document)).click();
  } else if(tool==='sign-pdf'||tool==='add-stamps') {
    const frame=await find('iframe');
    frame.scrollIntoView({block:'start'});
    const doc=await wait('viewer',()=>frame.contentDocument?.querySelector('.page[data-page-number="1"]')?.ownerDocument);
    await delay(1000);
    if(tool==='sign-pdf'){
      (await find('#editorSignatureButton',doc)).click();
      (await find('#editorSignatureAddSignature',doc)).click();
      const inp=await find('#addSignatureTypeInput',doc);
      inp.value='Prism QA';inp.dispatchEvent(new Event('input',{bubbles:true}));
      const save=doc.querySelector('#addSignatureSaveCheckbox');
      if(save&&save.checked&&!save.disabled)save.click();
      await delay(450);(await find('#addSignatureAddButton',doc)).click();
      await delay(900);
      const flatten=await find('#flatten-signature-toggle');
      if(!flatten.checked)flatten.click();
      (await find('#process-btn')).click();
    }else{
      (await find('li[title=Stamp] > span',doc)).click();await delay(350);
      const stamp=await find('.StampPop-Container li img',doc);
      await stamp.decode();stamp.click();await delay(1000);
      await gesture(await find('.page[data-page-number="1"]',doc),.42,.40);
      await delay(900);
      // Route the nested viewer's generated clicks through the same test capture.
      const viewer=doc.defaultView;
      const anchors=viewer.HTMLAnchorElement.prototype;
      anchors.click=HTMLAnchorElement.prototype.click;
      anchors.dispatchEvent=HTMLAnchorElement.prototype.dispatchEvent;
      (await find('#save-stamped-btn')).click();
    }
  } else throw Error('Unknown interactive test '+tool);
  await wait('export',()=>test.status!=='running');
  if(test.status!=='pass')throw Error(test.detail);
};
