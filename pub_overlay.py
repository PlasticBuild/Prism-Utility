# SPDX-License-Identifier: GPL-3.0-only
"""Legacy Publisher text frame importer for Prism's bundled PUB converter.

Format references: libmspub's MSPUBParser97, MSPUBParser2k and Quill readers.
Use the existing offline SheetJS compound-document reader and PDF editor fonts.
"""

PUB_READER = r"""
function prismPubReader(data) {
  const bytes=data instanceof Uint8Array?data:new Uint8Array(data);
  const view=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength);
  return {
    bytes, u16:i=>view.getUint16(i,true), u32:i=>view.getUint32(i,true),
    s32:i=>view.getInt32(i,true),
    range(start,len){
      if(start<0 || len<0 || start+len>bytes.length)throw Error('Incomplete Publisher record.');
      return bytes.subarray(start,start+len);
    }
  };
}

function prismPubQuill(data) {
  const {u16,u32,range}=prismPubReader(data);
  const seen=new Set(),records=new Map();
  let directory=24;
  while(directory!==0xffffffff && seen.size<128){
    if(seen.has(directory))throw Error('Circular Publisher text directory.');
    seen.add(directory);
    const count=u16(directory+2);
    if(count>4096)throw Error('Publisher text directory too large.');
    for(let i=0; i<count; i++){
      const pos=directory+8+24*i;
      const key=String.fromCharCode(...range(pos+2,4));
      if(['TEXT','SYID','STRS'].includes(key))
        records.set(key,prismPubReader(range(u32(pos+16),u32(pos+20))));
    }
    directory=u32(directory+4);
  }
  const text=records.get('TEXT'),ids=records.get('SYID'),lengths=records.get('STRS');
  if(!text || !lengths || lengths.u32(0)>8192)return new Map();
  const result=new Map(),utf16=new TextDecoder('utf-16le');
  let offset=0;
  for(let j=0;j<lengths.u32(0);j++){
    const size=2*lengths.u32(4+lengths.u32(4)+j*4);
    const id=ids && j<ids.u32(4)?ids.u32(8+j*4):j;
    result.set(id,{text:utf16.decode(text.range(offset,size)),pt:10});
    offset+=size;
  }
  return result;
}

function prismPubStories(src,blocks) {
  const {u16,u32,bytes,range}=src,info=u32(18)+14;
  const start=u32(info),end=u32(info+4);
  const text=range(start,end-start),fontTable=blocks.find(b=>b.kind===30);
  const fonts=[];
  if(fontTable){
    const base=fontTable.offset,latin=new TextDecoder('windows-1252');
    for(let i=0;i<Math.min(256,u16(base+4));i++){
      const namePos=base+16+u16(base+14+2*i);
      if(namePos>=bytes.length)break;
      fonts.push(latin.decode(bytes.subarray(namePos,namePos+96)).split('\0')[0]);
    }
  }
  // Character property pages index runs by their end offset and a halfword index.
  const runs=[];
  for(let page=u16(info+8);page<u16(info+10);page++){
    const pos=512*page,count=bytes[pos+511];
    if(count===undefined || count>101 || runs.length>65536)break;
    for(let n=0;n<count;n++){
      const stop=u32(pos+4+n*4),at=pos+2*bytes[pos+4+count*4+n];
      const len=bytes[at],font=len>=3?fonts[bytes[at+3]]:'';
      const delta=len>=6?(u16(at+5)<<16)>>16:len===5?(bytes[at+5]<<24)>>24:0;
      let code='windows-1252';
      if(/\b(Cyr|Cyrillic|RUS)\b/i.test(font))code='windows-1251';
      else if(/\bCE\b/i.test(font))code='windows-1250';
      else if(/\bGreek\b/i.test(font))code='windows-1253';
      else if(/\bTur\b/i.test(font))code='windows-1254';
      runs.push({stop,code,pt:Math.max(5,Math.min(144,10+delta/2)),flags:len?bytes[at+1]&3:0});
    }
  }
  const stories=new Map();
  let run=0,from=0;
  for(let i=0;i<=text.length;i++){
    if(i!==text.length && text[i]!==12)continue;
    if(stories.size>=8192)throw Error('Too many Publisher text frames.');
    while(run<runs.length && runs[run].stop<=from+start)run++;
    const style=runs[run]||{code:'windows-1252',pt:10};
    let str='';
    for(let k=from;k<i;){
      while(run<runs.length && runs[run].stop<=start+k)run++;
      const current=runs[run],stop=current?Math.min(i,current.stop-start):i;
      str+=new TextDecoder(current?.code||style.code).decode(text.subarray(k,stop));
      k=stop;
    }
    stories.set(stories.size,{text:str,pt:style.pt,flags:style.flags});
    from=i+1;
  }
  return stories;
}

function prismPubFrames(content,quill) {
  const src=prismPubReader(content),{u16,u32,s32}=src;
  if(u16(0)!==0xace8 || u16(2)!==0x22)return null;
  const dir=u32(22),count=u16(dir),blocks=[];
  if(count>16384)return null;
  for(let i=0;i<count;i++){
    const at=dir+2+10*i,offset=u32(at+6);
    blocks.push({id:u16(at+2),parent:u16(at+4),kind:u16(offset),offset});
  }
  const doc=blocks.find(b=>b.kind===21);
  if(!doc)return null;
  const w=u32(doc.offset+20)/12700,h=u32(doc.offset+24)/12700;
  if(w<1||h<1||w>14400||h>14400)return null;
  const delta=quill?0:(u16(doc.offset+18)===7?120:25)*72;
  const stories=quill?prismPubQuill(quill):prismPubStories(src,blocks);
  const used=new Set(),pages=new Map();
  for(const block of blocks){
    if(block.kind===20 && ![0x108,0x109,0x10b,0x10d,0x116,0x119].includes(block.id))
      pages.set(block.id,[]);
  }
  if(pages.size>512)return null;
  for(const {kind,parent,offset} of blocks){
    const frames=pages.get(parent);
    if(!frames || ![0,1,2,3,4,5,6,7,8,15].includes(kind))continue;
    const left=w/2+s32(offset+6)/12700-delta,top=h/2+s32(offset+10)/12700-delta;
    const width=(s32(offset+14)-s32(offset+6))/12700;
    const height=(s32(offset+18)-s32(offset+10))/12700;
    if(!width && !height)continue; // Zero-sized template definitions.
    if(kind!==(quill?8:0) || width<=0 || height<=0 || u16(offset+4)!==0)return null;
    const id=u16(offset+(quill?88:70)),story=stories.get(id);
    if(!story || used.has(id) || left<0 || top<0 || left+width>w+1 || top+height>h+1)return null;
    used.add(id);
    if(story.text.trim())frames.push({...story,x:left,top,width,height});
  }
  // If graphics or unassigned stories exist, let the full layout engine try.
  for(const [id,story] of stories)if(story.text.trim()&&!used.has(id))return null;
  const output=[...pages.values()].filter(frames=>frames.length);
  return output.length?{w,h,pages:output}:null;
}

async function prismPubPDF(layout) {
  const api=await import('./es-BaHijgnO.js');api.n();
  const doc=await api.a.create(),fonts=new Map();
  doc.registerFontkit((await import('./fontkit.es-BtEsPlXE.js')).t);
  for(const frames of layout.pages){
    const page=doc.addPage([layout.w,layout.h]);
    for(const frame of frames){
      const family=['Regular','Bold','Italic','BoldItalic'][frame.flags||0];
      if(!fonts.has(family)){
        const response=await fetch('/pdfjs-viewer/standard_fonts/LiberationSans-'+family+'.ttf');
        if(!response.ok)throw Error('The offline text font could not be loaded.');
        const font=await doc.embedFont(await response.arrayBuffer(),{subset:true});
        fonts.set(family,{font,chars:new Set(font.getCharacterSet())});
      }
      const {font,chars}=fonts.get(family);
      const clean=frame.text.replace(/\r\n?|\v/g,'\n').replace(/\t/g,'    ').trimEnd();
      for(const ch of clean)if(ch!=='\n' && !chars.has(ch.codePointAt(0)))return null;
      const rows=[],pt=frame.pt;
      for(const paragraph of clean.split('\n')){
        let line='',advance=0;
        for(const token of paragraph.match(/\S+|\s+/g)||[]){
          const width=font.widthOfTextAtSize(token,pt);
          if(advance+width>frame.width && line){
            rows.push(line.trimEnd());line='';advance=0;
            if(!token.trim())continue;
          }
          if(width>frame.width)return null;
          advance+=width;line+=token;
        }
        rows.push(line.trimEnd());
      }
      if((rows.length-1)*pt*1.2+pt>frame.height+1)return null;
      page.drawText(rows.join('\n'),{x:frame.x,y:layout.h-frame.top-pt,font,size:pt,lineHeight:1.2*pt});
    }
  }
  return new Blob([await doc.save()],{type:'application/pdf'});
}

let prismPubApproximate=false;
async function prismPubConvert(file,engine){
  if(file.size<32*1024*1024){
    const bytes=new Uint8Array(await file.arrayBuffer());
    if(bytes[0]===208 && bytes[1]===207 && bytes[2]===17 && bytes[3]===224){
      const {CFB}=(await import('./xlsx-BMObBrUT.js')).r;
      const compound=CFB.read(bytes,{type:'array'});
      const contents=CFB.find(compound,'/Contents')?.content;
      const quill=CFB.find(compound,'/Quill/QuillSub/CONTENTS')?.content;
      if(contents){
        const layout=prismPubFrames(contents,quill);
        if(layout){
          const result=await prismPubPDF(layout);
          if(result){prismPubApproximate=true;return result;}
        }
      }
    }
  }
  await engine.initialize(info=>c(info.message,info.percent));
  return engine.convertToPdf(file);
}
"""


def pub_converter(source):
    start = 'await n.initialize(e=>{c(e.message,e.percent)})'
    assert source.count(start) == 1 and source.count('n.convertToPdf(') == 2
    source = source.replace(start, 'prismPubApproximate=false')
    source = source.replace('n.convertToPdf(e)', 'prismPubConvert(e,n)')
    source = source.replace('n.convertToPdf(t)', 'prismPubConvert(t,n)')
    source = source.replace('var f=[`.pub`]', PUB_READER + 'var f=[`.pub`]')
    assert PUB_READER in source
    message = 'prismPubApproximate?"Legacy text frames converted. Check line wrapping and substituted fonts.":'
    return source.replace('`Successfully converted ${', message + '`Successfully converted ${')


PUB_PATCHES = {
    'assets/pub-to-pdf-DMRej7JY.js': (
        '5d701e9c1f19530c89fae4f6f12405cc7050b4b430831de0c4d3fcd4031b3433', pub_converter
    )
}
