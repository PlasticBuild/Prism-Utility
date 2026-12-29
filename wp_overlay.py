# SPDX-License-Identifier: GPL-3.0-only
"""Offline, text-first import of Windows Works and WordPerfect documents.

The parser reads the actual text ranges and referenced running heads. Formatting
and embedded objects are outside the text converter. No external engine is used.
File structures checked against libwpd 0.10.3 and libwps 0.4.14.
"""

READER = r"""
function prismCheck(test,issue='The document is incomplete or this version is unsupported.'){
  if(!test)throw new Error(issue);
}
function prismData(b){
  const v=new DataView(b.buffer,b.byteOffset,b.byteLength);
  return {
    u16:i=>v.getUint16(i,true),
    u32:i=>v.getUint32(i,true),
    s32:i=>v.getInt32(i,true)
  };
}

async function prismWorks(input){
  let b=input;
  if(b[0]===0xd0 && b[1]===0xcf){
    const {CFB}=(await import('./xlsx-BMObBrUT.js')).r;
    const container=CFB.read(input,{type:'array'});
    const stream=CFB.find(container,'/MN0') || CFB.find(container,'/CONTENTS');
    prismCheck(stream?.content,'This is not a supported Microsoft Works word-processing document.');
    b=new Uint8Array(stream.content);
  }
  const {u16,u32,s32}=prismData(b);
  prismCheck(b.length>=256);
  const signature=String.fromCharCode(...b.subarray(0,7));
  let text='',header='',footer='';
  if(signature==='CHNKINK' || signature==='CHNKWKS'){
    // Works 2000 and later store UTF-16 paragraphs in a typed text chunk.
    const entries=new Set();
    let index=24,found=false;
    while(index!==0xffffffff && !found){
      prismCheck(index+8<=b.length && !entries.has(index) && entries.size<512);
      entries.add(index);
      const end=index+u16(index),count=u16(index+2);
      prismCheck(end<=b.length && end>=index+8);
      let pos=index+8;
      for(let n=0;n<count;n++){
        prismCheck(pos+24<=end);
        const stride=u16(pos);
        prismCheck(stride>=24 && pos+stride<=end);
        if(u32(pos+2)===0x54584554 && u32(pos+12)===0x54584554){
          const start=u32(pos+16),size=u32(pos+20);
          prismCheck(start+size<=b.length && size%2===0);
          text=new TextDecoder('utf-16le').decode(b.subarray(start,start+size));
          found=true;
          break;
        }
        pos+=stride;
      }
      index=u32(index+4);
    }
    prismCheck(found,'Microsoft Works document has no supported text section.');
  }else{
    prismCheck(b[1]===0xfe && [1,4,6].includes(b[0]),'Choose a Works text document in WPS format.');
    const codepage=(u16(16)>>4)&2047;
    let codec;
    try{codec=new TextDecoder('windows-'+codepage);}
    catch(_){codec=new TextDecoder('windows-1252');}
    const start=Math.max(256,s32(26)),head=Math.max(start,s32(30));
    const body=Math.max(head,s32(34)),end=u32(38);
    prismCheck(end>=body && end<=b.length);
    header=codec.decode(b.subarray(start,head));
    footer=codec.decode(b.subarray(head,body));
    text=codec.decode(b.subarray(body,end));
  }
  const clean=s=>s.replace(/\r\n?|\v/g,'\n').replace(/\x11/g,'-').replace(/\x12/g,' ')
                   .replace(/[\x00-\x08\x0e-\x1f]/g,'').replace(/\n+$/,'');
  return clean(text).split('\f').map(body=>({body,header:clean(header),footer:clean(footer)}));
}

function prismWordPerfect(b){
  const {u16,u32}=prismData(b);
  prismCheck(b.length>=16 && u32(0)===0x435057ff && b[9]===10 && [0,2].includes(b[10]),
             'Only WordPerfect 5 and 6-family documents are supported.');
  prismCheck(u16(12)===0,'Use a document saved without a password.');
  const six=b[10]===2, start=u32(4), limit=six?u32(20):b.length;
  prismCheck(start>=16 && start<=limit && limit<=b.length);
  const ext='åÅæÆäÄáàâãÃçÇëéÉèêíñÑøØõÕöÖüÜúùß';
  const sizes=six?[4,5,3,3,3,3,4,4,4,5,5,6,6,8,8]:[4,9,11,3,3,5,6,7,4,5,6,6,8,10,10,12];
  const packets=new Map(), pages=[];
  if(six){
    const directory=u16(14);
    if(directory){
      const count=u16(directory+2);
      prismCheck(directory+14*count<=b.length);
      for(let id=1;id<count;id++){
        const rec=directory+14*id;
        if(b[rec+1]===8)packets.set(id,{offset:u32(rec+10),size:u32(rec+6),child:b[rec]&1});
      }
    }
  }
  let page={body:'',header:'',footer:''};
  function runningText(id){
    const packet=packets.get(id);
    if(!packet)return '';
    if(packet.text!==undefined)return packet.text;
    const end=packet.offset+packet.size;
    let begin=packet.offset;
    prismCheck(end<=b.length);
    if(packet.child)begin+=2+2*u16(begin);
    const count=u16(begin);
    let pos=begin+6+count*4, bytes=0;
    prismCheck(pos<=end);
    for(let j=0;j<count;j++)bytes+=u32(begin+6+j*4);
    prismCheck(pos+bytes<=end);
    return packet.text=decode(pos,pos+bytes,true).trim();
  }
  function decode(off,end,nested){
    let body='',discarded=false;
    function nextPage(){
      if(nested){body+='\n';return;}
      page.body=body;
      pages.push(page);
      prismCheck(pages.length<500,'Too many pages for this device.');
      page={...page,body:''};
      body='';
    }
    for(let i=off;i<end;){
      const code=b[i++];
      // WP6 can retain text inside discarded undo spans. Ignore its bytes,
      // walking control records by length until the matching end marker.
      if(!code || (discarded && code<208))continue;
      if(code<128){
        if(six && code<=32)body+=ext[code-1];
        else if(code>=32 || code===9 || code===10)body+=String.fromCharCode(code);
        else if(code===12)nextPage();
        else if(code===11 || code===13)body+=' ';
        continue;
      }
      if(six && code<208){
        if([128,129,186,187,188,205,206,207].includes(code))body+=' ';
        else if(code===132)body+='-';
        else if(code===198)body+='\t';
        else if(code===199 || code===180)nextPage();
        else if(code===135 || code>=181)body+='\n';
        continue;
      }
      if(!six && code<192){
        if([140,144,153].includes(code))body+='\n';
        else if([147,148,149,160].includes(code))body+=' ';
        else if(code>=169 && code<=171)body+='-';
        continue;
      }
      const at=i-1;
      if(six?code>=240:code<208){
        const size=sizes[code-(six?240:192)];
        prismCheck(size && at+size<=end && b[at+size-1]===code);
        if(six && code===241){
          if(b[i]===0)discarded=true;
          else if(b[i]===1)discarded=false;
        }
        if(discarded){i=at+size;continue;}
        if(code===193)body+='\t';
        if(code===(six?240:192))body+=b[i+1]===0?String.fromCharCode(b[i]):'�';
        i=at+size;
        continue;
      }
      const kind=b[i],size=u16(at+2)+(six?0:4);
      prismCheck(size>=5 && at+size<=end && b[at+size-1]===code);
      if(discarded){i=at+size;continue;}
      if(six && code===208){
        if(kind===9 || kind===28)nextPage();
        else if(kind===10)body+='\t';
        else if(kind<=3 || (kind>=20 && kind<=22))body+=' ';
        else body+='\n';
      }else if(six && code===224)body+='\t';
      else if(six && code===214 && !nested && kind<4 && size>=11 && (b[at+4]&128) && b[at+5]){
        page[kind<2?'header':'footer']=runningText(u16(at+6));
      }
      i=at+size;
    }
    return body;
  }
  const body=decode(start,limit,false);
  if(body || !pages.length){page.body=body;pages.push(page);}
  return pages;
}

async function prismLegacyPdf(file){
  prismCheck(file.size<=16*1024*1024,'Choose a legacy text document smaller than 16 MiB.');
  const data=new Uint8Array(await file.arrayBuffer());
  const sheets=/\.wpd$/i.test(file.name)?prismWordPerfect(data):await prismWorks(data);
  return prismTextPdf(file,sheets);
}
"""

TEXT_PDF = r"""
function prismCheckSize(test,issue){if(!test)throw new Error(issue);}
async function prismTextPdf(file,sheets){
  prismCheckSize(sheets.length<=500 && sheets.reduce((n,s)=>n+s.body.length+s.header.length+s.footer.length,0)<=1000000,
             'This document is too large for text conversion.');
  const api=await import('./es-BaHijgnO.js');
  api.n();const {a:PDFDocument}=api;
  const doc=await PDFDocument.create();
  doc.registerFontkit((await import('./fontkit.es-BtEsPlXE.js')).t);
  const res=await fetch('/pdfjs-viewer/standard_fonts/LiberationSans-Regular.ttf');
  prismCheckSize(res.ok,'The bundled font is not available.');
  const font=await doc.embedFont(await res.arrayBuffer(),{subset:true});
  doc.setTitle(file.name.replace(/\.[^.]+$/,''));
  doc.setCreator('Prism Utility');
  const size=12,margin=54,lineStep=16;
  let page,y;
  for(const sheet of sheets){
    function begin(){
      prismCheckSize(doc.getPageCount()<500,'Too many pages for this device.');
      page=doc.addPage([612,792]);y=708;
      if(sheet.header)page.drawText(sheet.header,{font,x:margin,y:752,size:10,lineHeight:12,maxWidth:504});
      if(sheet.footer)page.drawText(sheet.footer,{font,x:margin,y:44,size:10,lineHeight:12,maxWidth:504});
    }
    function draw(line){
      if(y<72)begin();
      if(line)page.drawText(line,{font,x:margin,y,size});
      y-=lineStep;
    }
    begin();
    for(const paragraph of sheet.body.replace(/\t/g,'    ').split('\n')){
      let line='',width=0;
      for(let word of paragraph.match(/\S+|\s+/gu)||[]){
        let w=font.widthOfTextAtSize(word,size);
        if(width+w>504 && line){draw(line);line='';width=0;if(!word.trim())continue;}
        if(w<=504){line+=word;width+=w;continue;}
        for(const char of word){
          const cw=font.widthOfTextAtSize(char,size);
          if(width+cw>504){draw(line);line='';width=0;}
          line+=char;width+=cw;
        }
      }
      draw(line);
    }
  }
  return new Blob([await doc.save()],{type:'application/pdf'});
}
"""


def wp_import(source):
    old = 'let n=d();if(c(`Loading engine...`),await n.initialize(e=>{c(e.message,e.percent)}),r.files.length===1)'
    assert source.count(old) == 1 and source.count("n.convertToPdf(") == 2
    source = source.replace('import{t as d}from"./libreoffice-loader-D0q3elZZ.js";', '')
    source = source.replace(old, 'let n={convertToPdf:prismLegacyPdf};if(r.files.length===1)')
    source = source.replace('Successfully converted ${e.name} to PDF.', 'Converted ${e.name} as text. Check page layout and embedded objects against the original.')
    source = source.replace('Successfully converted ${r.files.length} files to PDF.', 'Converted ${r.files.length} files as text. Check page layout and embedded objects against the originals.')
    return source + '\n' + READER + TEXT_PDF


WP_PATCHES = {
    "assets/wpd-to-pdf-DV5hSLc4.js": (
        "26667503ec2e590a91ee8a95728f4905d833ca7b965dd8b7806060cab93a209e", wp_import
    ),
    "assets/wps-to-pdf-CFIfV60S.js": (
        "aacfc6c93f5e95a3863d4c47b269b01ef9698f9fc64183fd838a10b2c2fd60f4", wp_import
    ),
}
