// Offline text fallback. Only the main document is read, without linked resources.
async function prismDocs(bytes,ext) {
  const maxInput=16*1024*1024, maxXml=8*1024*1024;
  const limit=()=>{throw Error('This document exceeds the limits for offline text import.');};
  if(bytes.length>maxInput)limit();
  let chars=0, breaks=0, columns=0;
  const parts=[];
  function write(text){
    if(!text)return;
    chars+=text.length;
    if(chars>1000000 || parts.length>=300000)limit();
    parts.push(text);
  }
  function newline(){
    if(++breaks>40000)limit();
    write('\n');
  }
  function page(){
    if(parts.length && parts[parts.length-1]!=='\f'){
      if(++columns>999)limit();
      write('\f');
    }
  }

  if(ext==='rtf'){
    // Preserve the original byte offsets for binary skips and code-page changes.
    let input='';
    for(let i=0;i<bytes.length;i+=8192)
      input+=String.fromCharCode(...bytes.subarray(i,i+8192));
    if(!/^\s*\{\\rtf1\b/i.test(input))throw Error('Invalid RTF document.');
    const omit=new Set(('fonttbl colortbl stylesheet info pict object objdata datastore filetbl '+
      'header headerl headerr headerf footer footerl footerr footerf fldinst annotation '+
      'listtable listoverridetable listtext pntext xmlnstbl generator themedata colorschememapping '+
      'nonshppict shppict shp shppictlist latentstyles revtbl rsidtbl mmathPr').split(' '));
    const symbols={emdash:'—',endash:'–',bullet:'•',lquote:'‘',rquote:'’',ldblquote:'“',rdblquote:'”',tab:'    ',line:'\n',par:'\n',row:'\n',cell:' | '};
    const stack=[], pending=[], decoders=new Map();
    let state={omit:false,hidden:false,uc:1,cp:1252}, fallback=0;
    function flush(){
      if(!pending.length)return;
      let decoder=decoders.get(state.cp);
      if(!decoder){
        const encoding=({65001:'utf-8',932:'shift_jis',936:'gbk',949:'euc-kr',950:'big5',10000:'macintosh'})[state.cp]||'windows-'+state.cp;
        try{decoder=new TextDecoder(encoding);}
        catch{throw Error('Unsupported RTF text encoding.');}
        decoders.set(state.cp,decoder);
      }
      write(decoder.decode(Uint8Array.from(pending)));
      pending.length=0;
    }
    function byte(value){
      if(fallback){fallback--;return;}
      if(!state.omit&&!state.hidden)pending.push(value);
      if(pending.length>=65536)flush();
    }
    const token=/([a-zA-Z]+)(-?[0-9]+)? ?/y;
    for(let i=0;i<input.length;){
      const c=input[i++];
      if(c==='\n'||c==='\r')continue;
      if(c==='{'||c==='}'){
        flush();fallback=0;
        if(c==='{'){
          if(stack.length>=128)limit();
          stack.push(state);state={...state};
        }else{
          if(!stack.length)throw Error('Malformed RTF group.');
          state=stack.pop();
          if(!stack.length)break;
        }
        continue;
      }
      if(c!=='\\'){byte(c.charCodeAt(0));continue;}
      const ch=input[i];
      if(ch==="'"){
        const hex=input.slice(i+1,i+3);
        if(!/^[0-9a-f]{2}$/i.test(hex))throw Error('Invalid RTF escape.');
        byte(parseInt(hex,16));i+=3;continue;
      }
      if(ch==='\\'||ch==='{'||ch==='}'){byte(ch.charCodeAt(0));i++;continue;}
      flush();
      token.lastIndex=i;
      const match=token.exec(input);
      if(!match){
        i++;
        if(ch==='*')state.omit=true;
        else if(fallback)fallback--;
        else if(!state.omit&&!state.hidden){
          if(ch==='~')write(' ');
          if(ch==='_')write('-');
          if(ch==='\n'||ch==='\r')newline();
        }
        continue;
      }
      i=token.lastIndex;
      const word=match[1], value=Number(match[2]);
      if(word==='bin'){
        if(!Number.isSafeInteger(value)||value<0||i+value>input.length)throw Error('Invalid binary RTF block.');
        i+=value;continue;
      }
      if(omit.has(word))state.omit=true;
      if(state.omit)continue;
      if(word==='ansicpg')state.cp=value;
      else if(word==='mac')state.cp=10000;
      else if(word==='v')state.hidden=value!==0;
      else if(word==='plain')state.hidden=false;
      else if(word==='uc'&&Number.isInteger(value))state.uc=Math.max(0,Math.min(32,value));
      else if(word==='u'&&Number.isInteger(value)){
        if(!state.hidden)write(String.fromCharCode(value&65535));
        fallback=state.uc;
      }else if(fallback)fallback--;
      else if(!state.hidden){
        if(word==='page'||word==='sect')page();
        else if(Object.prototype.hasOwnProperty.call(symbols,word)){
          if(word==='row'&&parts[parts.length-1]===' | ')parts.pop();
          if(symbols[word]==='\n')newline();else write(symbols[word]);
        }
      }
    }
    flush();
    if(stack.length)throw Error('Truncated RTF document.');
  }else{
    if(ext!=='docx'&&ext!=='odt')throw Error('Unsupported text document format.');
    const word=ext==='docx', archive=await prismZip(bytes);
    const entry=archive.file(word?'word/document.xml':'content.xml');
    if(!entry)throw Error('Missing document body.');
    if(entry._data?.uncompressedSize>maxXml)limit();
    const xml=await entry.async('string');
    if(xml.length>maxXml)limit();
    if(/<!DOCTYPE|<!ENTITY/i.test(xml))throw Error('Unsupported document declarations.');
    const doc=prismXml(xml);
    const body=prismTags(doc,'body')[0];
    if(!body)throw Error('Missing document body.');
    const attr=(el,name)=>Array.from(el.attributes||[]).find(a=>a.localName===name)?.value;
    const breaksBefore=new Set(), breaksAfter=new Set();
    if(!word){
      for(const style of prismTags(doc,'style')){
        const name=attr(style,'name');
        if(!name)continue;
        const props=prismTags(style,'paragraph-properties')[0];
        if(props&&attr(props,'break-before')==='page')breaksBefore.add(name);
        if(props&&attr(props,'break-after')==='page')breaksAfter.add(name);
      }
    }
    const ignored=new Set(word?
      ['del','moveFrom','instrText','delText','pPr','rPr','drawing','object','pict','sectPr','tblPr','tcPr','trPr','fallback','Fallback']:
      ['annotation','note','tracked-changes','binary-data','object','image','frame']);
    let visited=0;
    function walk(el,depth=0,inPara=false){
      if(depth>100||++visited>240000)limit();
      if(el.nodeType===3||el.nodeType===4){
        if(!word&&inPara)write(el.nodeValue.replace(/[\t\r\n ]+/g,' '));
        return;
      }
      if(el.nodeType!==1)return;
      const n=el.localName;
      if(ignored.has(n))return;
      if(word){
        if(n==='t'){write(el.textContent);return;}
        if(n==='br'){if(attr(el,'type')==='page')page();else newline();return;}
        if(n==='cr'){newline();return;}
        if(n==='noBreakHyphen'){write('-');return;}
        if(n==='r'){
          const props=el.firstElementChild;
          if(props?.localName==='rPr'&&Array.from(props.children).some(e=>e.localName==='vanish'&&!['0','false','off'].includes(attr(e,'val'))))return;
        }
      }else{
        if(n==='s'){write(' '.repeat(Math.min(256,Math.max(1,parseInt(attr(el,'c'),10)||1))));return;}
        if(n==='line-break'){newline();return;}
        if(n==='soft-page-break'){page();return;}
      }
      if(n==='tab'){write('    ');return;}
      const para=n==='p'||(!word&&n==='h');
      const style=para?attr(el,'style-name'):null;
      if(para){
        if(word){
          const props=el.firstElementChild;
          if(props?.localName==='pPr'&&Array.from(props.children).some(e=>e.localName==='pageBreakBefore'&&!['0','false','off'].includes(attr(e,'val'))))page();
        }else if(breaksBefore.has(style))page();
      }
      const row=n===(word?'tr':'table-row');
      let cells=0;
      const start=parts.length;
      for(let c=el.firstChild;c;c=c.nextSibling){
        if(row&&c.localName===(word?'tc':'table-cell')){
          if(cells++)write(' | ');
          const from=parts.length;
          walk(c,depth+1);
          while(parts.length>from&&parts[parts.length-1]==='\n')parts.pop();
        }else walk(c,depth+1,inPara||para);
      }
      if(para||row){
        if(parts.length===start||parts[parts.length-1]!=='\f')newline();
        if(breaksAfter.has(style))page();
      }
    }
    walk(body);
  }
  const text=parts.join('').replace(/[\x00-\x08\x0b\x0e-\x1f]/g,'').replace(/\r\n?/g,'\n');
  if(!text.trim())throw Error('No readable text found in this document.');
  const pages=text.split('\f');
  if(pages.length>1000)limit();
  if(!pages[pages.length-1].trim())pages.pop();
  return pages.map(value=>value.replace(/\n$/,'').split('\n'));
}
