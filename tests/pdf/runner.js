(() => {
  const w = window, q = s => document.querySelector(s), sleep = t => new Promise(r=>setTimeout(r,t));
  w.__prismOutput = null;
  const update = (stage,detail,status='running') => {w.__prismTest = {stage,detail:String(detail||'').slice(0,600),status}};
  update('initialize','Reading sample');
  const running = () => w.__prismTest.status === 'running';
  const fail = error => { if (running()) update(w.__prismTest.stage,error && error.message || error,'fail'); };
  let capturing = false;
  const objects = new Map(), create = URL.createObjectURL.bind(URL);
  URL.createObjectURL = b => {const url=create(b); objects.set(url,b); return url;};
  async function verify(url, name) {
    capturing = true;
    update('verify', name);
    const blob = objects.get(url) || await fetch(url).then(r=>r.blob());
    const b = new Uint8Array(await blob.arrayBuffer());
    const dec = new TextDecoder('latin1');
    const pdf = dec.decode(b.slice(0,5)) === '%PDF-' && dec.decode(b.slice(-1024)).includes('%%EOF');
    const zip = b[0]===80 && b[1]===75 && /\.pdf/i.test(dec.decode(b.slice(-65536))) && dec.decode(b.slice(-65536)).includes('PK\x05\x06');
    if (!pdf && !zip) throw Error('Unexpected or incomplete output: '+name+' ('+b.length+' bytes)');
    if (b.length < 1048576) {
      w.__prismOutput = await new Promise((resolve,reject) => {
        const reader = new FileReader();
        reader.onload = () => resolve(reader.result);
        reader.onerror = () => reject(reader.error);
        reader.readAsDataURL(blob);
      });
    }
    update('verify', (name||'download')+' '+(pdf?'PDF':'ZIP with PDF')+' '+b.length+' bytes','pass');
  }
  function capture(url,name) {
    if(!/^(blob:|data:)/.test(url)) return false;
    if (!capturing && running()) verify(url,name).catch(fail);
    return true;
  }
  const anchor = HTMLAnchorElement.prototype, click=anchor.click, dispatch=anchor.dispatchEvent;
  const consume = a => a.hasAttribute('download') && capture(a.href,a.download);
  anchor.click = function(...args){if (!consume(this)) return click.apply(this,args)};
  anchor.dispatchEvent = function(e,...args){if(e.type==='click' && consume(this))return true;return dispatch.call(this,e,...args)};
  w.__prismSave = capture;
  const visible = el => el && el.getClientRects().length && getComputedStyle(el).visibility!=='hidden';
  function dialog() {
    const a=q('#alert-message, #alertMessage, .swal2-html-container');
    return visible(a) ? a.textContent.trim() : '';
  }
  async function run() {
    const f=w.__fixture;
    if (!f || !f.base64) throw Error('Missing input fixture');
    const bytes=Uint8Array.from(atob(f.base64),c=>c.charCodeAt(0));
    await sleep(450);
    if (q('#mdTextarea')) {
      const md=q('#mdTextarea');
      md.value=new TextDecoder().decode(bytes);
      md.dispatchEvent(new Event('input',{bubbles:true}));
      await sleep(400);
      if(!q('#mdExport') || q('#mdExport').disabled)throw Error('No enabled print control');
      update('print','Markdown entered. Android print dialog needs separate output verification.','manual');
      return;
    }
    const inp=q('#file-input, #jsonFiles'), btn=q('#process-btn, #convertBtn');
    if(!inp || !btn) throw Error('Input or conversion button unavailable');
    update('input',f.name);
    const data=new DataTransfer();
    data.items.add(new File([bytes],f.name,{type:f.mime}));
    inp.files=data.files;
    inp.dispatchEvent(new Event('change',{bubbles:true}));
    let pressed=false;
    for(let i=0; i<500 && running(); i++) {
      await sleep(150);
      if(!running() || capturing) return;
      const msg=dialog();
      if(msg && /error|failed|unsupported|cannot|invalid/i.test(msg)) throw Error(msg);
      if(!pressed && visible(btn) && !btn.disabled) {
        update('convert',btn.textContent.trim());
        pressed=true;
        btn.click();
      }
    }
    if (running()) throw Error(dialog() || 'Timed out '+(pressed?'waiting for export':'waiting for conversion control'));
  }
  run().catch(fail);
  return true;
})()
