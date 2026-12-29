// SPDX-License-Identifier: GPL-3.0-only
// Offline VSDX import. Use stored ShapeSheet values, not executable formulas.
// Visio and PDF both start at the bottom left, with 72 PDF points per inch.
function prismIsVsdx(file) { return /[.]vsdx$/i.test(file.name); }

async function prismVisio(engine, file) {
  if (!prismIsVsdx(file)) return engine.convertToPdf(file);
  const pdfLib = await import('./es-BaHijgnO.js');
  const Zip = (await import('./jszip.min-H6xhvxwI.js')).t();
  pdfLib.n();
  const zip = await Zip.loadAsync(file);
  const pdf = await pdfLib.a.create();
  const fonts = await Promise.all(['Helvetica','Helvetica-Bold','Helvetica-Oblique','Helvetica-BoldOblique']
    .map(name => pdf.embedFont(name)));
  const partCache = new Map(), parser = new DOMParser();
  const invalid = msg => { throw Error('Visio import: ' + msg); };
  let remaining = 64 * 1024 * 1024, shapesLeft = 30000;
  async function bytes(path) {
    const part = zip.file(path);
    if (!part) invalid('missing ' + path);
    const size = part._data?.uncompressedSize;
    if (!(size >= 0 && size <= Math.min(remaining, 16*1024*1024))) invalid('drawing exceeds the import size limit.');
    remaining -= size;
    const data = await part.async('uint8array');
    if (size !== data.length) invalid('invalid archive entry.');
    return data;
  }
  async function xml(path) {
    if (!partCache.has(path)) {
      const source = new TextDecoder().decode(await bytes(path));
      if (source.includes('<!DOCTYPE')) invalid('unsupported XML document type.');
      const root = parser.parseFromString(source, 'application/xml').documentElement;
      if (!root || root.localName === 'parsererror') invalid('invalid XML in ' + path);
      partCache.set(path, root);
    }
    return partCache.get(path);
  }
  const all = (node, tag) => Array.from(node?.children || []).filter(item => item.localName === tag);
  const one = (node, tag) => all(node, tag)[0];
  const attr = (node, key) => node?.getAttribute(key);
  const cells = node => Object.fromEntries(all(node,'Cell').map(cell => [attr(cell,'N'),attr(cell,'V')]));
  const shapes = node => all(one(node,'Shapes'),'Shape');
  const byId = nodes => new Map(nodes.map(node => [attr(node,'ID'),node]));
  const section = (node, name) => all(node,'Section').find(s => attr(s,'N') === name);
  const number = (value, fallback=0) => value != null && value !== '' && Number.isFinite(+value) ? +value : fallback;
  const fmt = v => {
    if (!Number.isFinite(v) || Math.abs(v) > 1e7) invalid('unsupported drawing dimensions.');
    return String(Math.round(v*1e5)/1e5);
  };
  const values = (...numbers) => numbers.map(fmt).join(' ');
  const translate = (x,y) => '1 0 0 1 ' + values(x,y) + ' cm';
  const rotate = angle => values(Math.cos(angle), Math.sin(angle), -Math.sin(angle), Math.cos(angle),0,0) + ' cm';
  const mi = x => number(x,1);
  async function related(path, owner) {
    const id = one(owner,'Rel')?.getAttributeNS('http://schemas.openxmlformats.org/officeDocument/2006/relationships','id');
    const pos = path.lastIndexOf('/')+1;
    const rels = await xml(path.slice(0,pos)+'_rels/'+path.slice(pos)+'.rels');
    const rel = all(rels,'Relationship').find(item => attr(item,'Id') === id);
    if (!id || !rel || attr(rel,'TargetMode') === 'External') invalid('missing or external document part.');
    const target = new URL(attr(rel,'Target'), 'https://prism.invalid/'+path);
    if (target.origin !== 'https://prism.invalid') invalid('external part.');
    return decodeURIComponent(target.pathname.slice(1));
  }

  const documentXml = await xml('visio/document.xml');
  const styles = byId(all(one(documentXml,'StyleSheets'),'StyleSheet'));
  const palette = ['#000000','#ffffff','#ff0000','#00ff00','#0000ff','#ffff00','#ff00ff','#00ffff'];
  for (const item of all(one(documentXml,'Colors'),'ColorEntry')) {
    const ix = +attr(item,'IX');
    if (ix >= 0 && ix < 256) palette[ix] = attr(item,'RGB');
  }
  const themes = [];
  if (zip.file('visio/theme/theme1.xml')) {
    const scheme = one(one(await xml('visio/theme/theme1.xml'),'themeElements'),'clrScheme');
    for (let i=1; i<=6; i++) {
      const val = attr(one(one(scheme,'accent'+i),'srgbClr'),'val');
      if (val) themes[i] = '#' + val;
    }
  }
  function color(value, quick, fallback) {
    const key = number(quick,0);
    const rgb = value === 'Themed' || value == null
      ? (themes[key-100] || fallback) : (palette[value] || value);
    return /^#[a-f0-9]{6}$/i.test(rgb) ? rgb : fallback;
  }
  const rgb = hex => values(...hex.slice(1).match(/../g).map(h => parseInt(h,16)/255));
  function style(node, type) {
    const chain = [], seen = new Set();
    for (let ref = styles.get(attr(node,type)); ref && !seen.has(ref); ref = styles.get(attr(ref,type))) {
      seen.add(ref);
      chain.unshift(cells(ref));
    }
    return Object.assign({},...chain);
  }

  const pagesPath = 'visio/pages/pages.xml', masterPath = 'visio/masters/masters.xml';
  const pages = byId(all(await xml(pagesPath),'Page'));
  const masters = zip.file(masterPath) ? byId(all(await xml(masterPath),'Master')) : new Map();
  if (!pages.size || pages.size>200) invalid('drawing must contain 1 to 200 pages.');
  let current, commands, fontKeys, painted;
  const emit = (...lines) => commands.push(...lines);

  function geometry(shape, base, prop, w, h, sx, sy, line, fill) {
    const sections = new Map();
    for (const node of [base,shape]) {
      for (const section of all(node,'Section').filter(s => attr(s,'N')==='Geometry')) {
        const id = attr(section,'IX') || '0';
        if (attr(section,'Del')==='1') { sections.delete(id); continue; }
        const g = sections.get(id) || {props:{},rows:new Map()};
        Object.assign(g.props,cells(section));
        for (const row of all(section,'Row')) {
          const ix = attr(row,'IX') || String(g.rows.size+1);
          if (attr(row,'Del')==='1') { g.rows.delete(ix); continue; }
          const prior = g.rows.get(ix);
          g.rows.set(ix, {type:attr(row,'T')||prior?.type, data:{...prior?.data,...cells(row)}, inherited:node===base});
        }
        sections.set(id,g);
      }
    }
    for (const {props, rows} of sections.values()) {
      if (number(props.NoShow)) continue;
      const stroke = !number(props.NoLine) && mi(prop.LinePattern) && number(prop.LineColorTrans)<1;
      const paint = !number(props.NoFill) && mi(prop.FillPattern) && number(prop.FillForegndTrans)<1;
      if (!stroke && !paint) continue;
      let x=0, y=0, started=false, count=0;
      const path=[];
      for (const {type,data,inherited} of rows.values()) {
        const relative = type?.startsWith('Rel');
        const dx = relative ? w : (inherited ? sx : 1), dy = relative ? h : (inherited ? sy : 1);
        const ex=number(data.X)*dx, ey=number(data.Y)*dy;
        const a=number(data.A)*dx, b=number(data.B)*dy, c=number(data.C)*dx, d=number(data.D)*dy;
        if (type==='Ellipse') {
          const rx=Math.hypot(a-ex,b-ey), ry=Math.hypot(c-ex,d-ey), u=.55228475;
          path.push(values(ex+rx,ey)+' m');
          for (const [p,q,r,s] of [[1,0,0,1],[0,1,-1,0],[-1,0,0,-1],[0,-1,1,0]]) {
            path.push(values(ex+(p+r*u)*rx,ey+(q+s*u)*ry,ex+(r+p*u)*rx,ey+(s+q*u)*ry,ex+r*rx,ey+s*ry)+' c');
          }
          path.push('h'); started=true; count++; continue;
        }
        if (type==='MoveTo'||type==='RelMoveTo'||!started) {
          path.push(values(ex,ey)+' m'); started=true;
        } else {
          if (type==='RelCubBezTo'||type==='CubBezTo') path.push(values(a,b,c,d,ex,ey)+' c');
          else if(type==='RelQuadBezTo'||type==='QuadBezTo') path.push(values((x+2*a)/3,(y+2*b)/3,(ex+2*a)/3,(ey+2*b)/3,ex,ey)+' c');
          else if (type==='ArcTo' && Math.hypot(ex-x,ey-y)>0) {
            const k=4*a/(3*Math.hypot(ex-x,ey-y));
            path.push(values(x+(ex-x)/3-(ey-y)*k,y+(ey-y)/3+(ex-x)*k,
                             ex-(ex-x)/3-(ey-y)*k,ey-(ey-y)/3+(ex-x)*k,ex,ey)+' c');
          } else path.push(values(ex,ey)+' l');
          count++;
        }
        x=ex; y=ey;
      }
      if (!count) continue;
      emit('q', rgb(fill)+' rg',rgb(line)+' RG', fmt(number(prop.LineWeight,.012))+' w',
           mi(prop.LinePattern)===2?'[.07 .04] 0 d':'[] 0 d', path.join('\n'),
           paint ? (stroke?'B*':'f*') : 'S', 'Q');
      painted++;
    }
    if (!sections.size && prop.BeginX!=null && prop.EndX!=null) {
      emit('q', rgb(line)+' RG',fmt(number(prop.LineWeight,.012))+' w','0 0 m', values(w,h)+' l S Q');
      painted++;
    }
  }

  async function drawImage(image, x,y,w,h) {
    const key = current.node.newXObject('Diagram',image.ref);
    emit('q',values(w,0,0,h,x,y)+' cm',key+' Do','Q');
    painted++;
  }
  async function label(shape,base,prop,w,h) {
    if (number(prop.HideText)) return;
    const text = (one(shape,'Text')||one(base,'Text'))?.textContent.replace(/\t/g,'    ').trim();
    if (!text) return;
    const row = (node,name) => cells(one(section(node,name),'Row'));
    const baseStyle = styles.get(attr(shape,'TextStyle')||attr(base,'TextStyle'));
    const props = name => ({...row(baseStyle,name),...row(base,name),...row(shape,name)});
    const style = props('Character'), align = number(props('Paragraph').HorzAlign,1);
    const size = Math.min(10,Math.max(.01,number(style.Size,10/72)));
    const index = number(style.Style)&3, font=fonts[index];
    const ink = color(style.Color,prop.QuickStyleFontColor,'#151515');
    const tw=number(prop.TxtWidth,w), th=number(prop.TxtHeight,h);
    const ox=number(prop.TxtPinX,w/2), oy=number(prop.TxtPinY,h/2);
    const maxWidth=Math.max(tw-size*.4,size);
    emit('q', translate(ox,oy),rotate(number(prop.TxtAngle)),translate(-number(prop.TxtLocPinX,tw/2),-number(prop.TxtLocPinY,th/2)));
    const lines=[];
    let vector=true;
    try {
      for (const para of text.split(/\r?\n/)) {
        let line='';
        for (const word of para.split(' ')) {
          const next = line ? line+' '+word : word;
          if (line && font.widthOfTextAtSize(next,size)>maxWidth) { lines.push(line); line=word; }
          else line=next;
        }
        lines.push(line);
      }
      font.encodeText(lines.join(' '));
    } catch (_) { vector=false; }
    if (vector) {
      emit(rgb(ink)+' rg');
      let y=th/2+((lines.length-1)*.59-.34)*size;
      for (const line of lines) {
        const width=font.widthOfTextAtSize(line,size);
        const x=align===0 ? .2*size : align===2 ? tw-width-.2*size : (tw-width)/2;
        emit('BT',fontKeys[index]+' '+fmt(size)+' Tf',values(x,y)+' Td',font.encodeText(line)+' Tj','ET');
        y -= size*1.18;
      }
      painted++;
    } else {
      // Preserve non-WinAnsi labels using Android's installed fallback fonts.
      const raster = document.createElement('canvas');
      const lw=Math.max(tw,size), labels=text.split(/\r?\n/), lh=Math.max(th,labels.length*size*1.3);
      raster.width=Math.max(1,Math.min(2048,Math.ceil(lw*216)));
      raster.height=Math.max(1,Math.min(2048,Math.ceil(lh*216)));
      const ctx=raster.getContext('2d');
      ctx.scale(raster.width/lw,raster.height/lh);
      ctx.font=(index&1?'bold ':'')+size+'px sans-serif';
      ctx.fillStyle=ink;ctx.textBaseline='middle';ctx.textAlign='center';
      labels.forEach((line,i)=>ctx.fillText(line,lw/2,lh/2+(i-(labels.length-1)/2)*size*1.25,lw));
      await drawImage(await pdf.embedPng(raster.toDataURL()),(tw-lw)/2,(th-lh)/2,lw,lh);
    }
    emit('Q');
  }
  async function drawShape(shape,path,master=null,depth=0) {
    if (depth>48 || --shapesLeft<0) invalid('diagram is too complex.');
    if (attr(shape,'Del')==='1'||attr(shape,'Type')==='Guide') return;
    const masterId=attr(shape,'Master');
    if (masterId!=null) {
      const entry=masters.get(masterId);
      if (!entry) invalid('missing master shape.');
      const part=await related(masterPath,entry);
      const tree=await xml(part);
      master={path:part,root:shapes(tree)[0],ids:byId(Array.from(tree.getElementsByTagNameNS('*','Shape')))};
    }
    const base=masterId!=null ? master.root : master?.ids.get(attr(shape,'MasterShape'));
    const inherited=cells(base), local=cells(shape);
    const props = key => style(attr(shape,key)!=null?shape:base,key);
    const lineProps = props('LineStyle'), fillProps = props('FillStyle');
    const prop = {...inherited,...local};
    for (const [key,val] of Object.entries(lineProps)) if (key.startsWith('Line')||key.startsWith('QuickStyleLine')) prop[key]??=val;
    for (const [key,val] of Object.entries(fillProps)) if (key.startsWith('Fill')||key.startsWith('QuickStyleFill')) prop[key]??=val;
    const w=number(prop.Width,Math.hypot(number(prop.EndX)-number(prop.BeginX),number(prop.EndY)-number(prop.BeginY)));
    const h=number(prop.Height), sx=number(inherited.Width)?w/+inherited.Width:1, sy=number(inherited.Height)?h/+inherited.Height:1;
    const angle=number(prop.Angle,prop.BeginX!=null ? Math.atan2(number(prop.EndY)-number(prop.BeginY),number(prop.EndX)-number(prop.BeginX)) : 0);
    const x=number(prop.PinX,prop.BeginX!=null?(number(prop.BeginX)+number(prop.EndX))/2:w/2);
    const y=number(prop.PinY,prop.BeginY!=null?(number(prop.BeginY)+number(prop.EndY))/2:h/2);
    const px=number(local.LocPinX,number(inherited.LocPinX,w/2/sx)*sx || 0);
    const py=number(local.LocPinY,number(inherited.LocPinY,h/2/sy)*sy || 0);
    for (const key of ['TxtPinX','TxtPinY','TxtWidth','TxtHeight','TxtLocPinX','TxtLocPinY']) {
      if (local[key]==null && inherited[key]!=null) prop[key]=number(inherited[key])*(key.endsWith('X')||key==='TxtWidth'?sx:sy);
    }
    emit('q',translate(x,y),rotate(angle),values(number(prop.FlipX)?-1:1,0,0,number(prop.FlipY)?-1:1,0,0)+' cm',translate(-px,-py));
    const line=color(prop.LineColor,prop.QuickStyleLineColor,'#254257');
    const fill=color(prop.FillForegnd,prop.QuickStyleFillColor,prop.FillForegnd==='Themed' ? themes[1]||'#deedf7':'#ffffff');
    geometry(shape,base,prop,w,h,sx,sy,line,fill);
    const foreign=one(shape,'ForeignData')||one(base,'ForeignData');
    if (foreign) {
      const imagePath=await related(one(shape,'ForeignData')?path:master.path,foreign);
      const img=await bytes(imagePath);
      let image;
      if (img[0]===137 && img[1]===80) image=await pdf.embedPng(img);
      else if(img[0]===255 && img[1]===216) image=await pdf.embedJpg(img);
      else invalid('this diagram contains an unsupported embedded object.');
      await drawImage(image,0,0,w,h);
    }
    const children=shapes(shape);
    if ((children.length||shapes(base).length) && base && (sx!==1||sy!==1)) emit('q',values(sx,0,0,sy,0,0)+' cm');
    if(children.length) {
      for(const item of children) await drawShape(item,path,master,depth+1);
    } else if(base) {
      for(const item of shapes(base)) await drawShape(item,master.path,null,depth+1);
    }
    if ((children.length||shapes(base).length) && base && (sx!==1||sy!==1)) emit('Q');
    await label(shape,base,prop,w,h);
    emit('Q');
  }
  async function drawPage(page, seen) {
    if (seen.has(page)) invalid('circular background reference.');
    seen.add(page);
    const back=pages.get(attr(page,'BackPage'));
    if(back) await drawPage(back,seen);
    const path=await related(pagesPath,page);
    const nodes=shapes(await xml(path));
    const before=painted;
    for (const node of nodes) await drawShape(node,path);
    if(nodes.length && before===painted) invalid('page contains no supported geometry or labels.');
  }
  const visible=[...pages.values()].filter(page=>attr(page,'Background')!=='1');
  for(const page of visible.length ? visible : pages.values()) {
    const props=cells(one(page,'PageSheet'));
    const scale=number(props.PageScale,1)/number(props.DrawingScale,1);
    const width=number(props.PageWidth,8.5)*scale*72, height=number(props.PageHeight,11)*scale*72;
    if(!(width>0 && height>0 && width<=14400 && height<=14400)) invalid('invalid or oversized page.');
    current=pdf.addPage([width,height]);
    fontKeys=fonts.map(font=>current.node.newFontDictionary(font.name,font.ref));
    commands=[];painted=0;
    emit('q',values(72*scale,0,0,72*scale,0,0)+' cm','1 J 1 j');
    await drawPage(page,new Set());
    emit('Q');
    current.node.addContentStream(pdf.context.register(pdf.context.flateStream(commands.join('\n'))));
  }
  return new Blob([await pdf.save()],{type:'application/pdf'});
}
