# SPDX-License-Identifier: GPL-3.0-only
"""Build local fixes for document import, conversion and printing."""

from pathlib import Path
from wp_overlay import TEXT_PDF

XML_TO_PDF_JS = '''function prismXmlCells(node,label){
 const cells=Object.create(null);
 if(!Y(node)){cells[label]=node;return cells}
 for(const [key,value] of Object.entries(node)){
   const name=key===q?'#value':key.startsWith(K)?'@'+key.slice(K.length):key;
   cells[name]=value;
 }
 return cells;
}
function ht(entries){
 const groups=Object.create(null);
 for(const [name,value] of entries)
   groups[name]=(Array.isArray(value)?value:[value]).map(item=>prismXmlCells(item,name));
 return groups;
}'''


def xml_to_pdf(source):
    old = 'let c=s[0],l=o[c];'
    assert source.count(old) == 1 and source.count('function ht(e){let t={};') == 1
    source = source.replace(old, 'let c=s[0],l=prismXmlCells(o[c],c);')
    i = source.index('function ht(e){let t={};')
    j = source.index('function gt(e)', i)
    return source[:i] + XML_TO_PDF_JS + source[j:]



PAGES_TO_PDF_JS='''async function prismPages(file,engine) {
 // iWork '09 archives can carry a full multipage print PDF. Thumbnails
 // and first-page images alone are not complete documents.
 if(file.size < 67108864) {
   try {
     const JSZip=(await import('./jszip.min-H6xhvxwI.js')).t();
     const archive=await JSZip.loadAsync(file), entry=archive.file(/^QuickLook\\/Preview\\.pdf$/i)[0];
     const size=entry?._data?.uncompressedSize;
     if(size>10 && size<67108864){
       const data=await entry.async('uint8array'), decoder=new TextDecoder('latin1');
       if(data.length===size && decoder.decode(data.subarray(0,5))==='%PDF-' &&
          decoder.decode(data.slice(-1024)).includes('%%EOF')){
         prismPreview=true;
         return new Blob([data],{type:'application/pdf'});
       }
     }
   } catch (_) { /* Fall through to the converter for other packages. */ }
 }
 await engine.initialize(info=>c(info.message,info.percent));
 try { return await engine.convertToPdf(file); }
 catch (error) { throw new Error('Unable to read this Pages file. Export it as PDF or Word from Apple Pages and try again.',{cause:error}); }
}
let prismPreview=false;
'''

def pages_to_pdf(source):
    assert source.count('n.convertToPdf(') == 2
    source = source.replace('await n.initialize(e=>{c(e.message,e.percent)})', 'prismPreview=false')
    source = source.replace('n.convertToPdf(e)', 'prismPages(e,n)').replace('n.convertToPdf(t)', 'prismPages(t,n)')
    source = source.replace('var f=[`.pages`]', PAGES_TO_PDF_JS + 'var f=[`.pages`]')
    source = source.replace('`Successfully converted ${e.name} to PDF.`', 'prismPreview?"Saved the PDF preview embedded in this Pages file. Check that all pages are present.":`Successfully converted ${e.name} to PDF.`')
    source = source.replace('`Successfully converted ${r.files.length} files to PDF.`', 'prismPreview?"Saved the PDFs using embedded previews where available. Check that all pages are present.":`Successfully converted ${r.files.length} files to PDF.`')
    assert PAGES_TO_PDF_JS in source
    return source


LEGACY_TIMEOUT_JS='''async function prismConvert(owner,engine,bytes,ext){
 const args={outputFormat:'pdf',inputFormat:ext};
 if(!['pub','vsd'].includes(ext))return engine.convert(bytes,args);
 let timer;
 try{
   return await Promise.race([
     engine.convert(bytes,args),
     new Promise((_,reject)=>{timer=setTimeout(()=>{
       if(owner.converter===engine) owner.destroy().catch(()=>{});
       reject(Error('The '+ext.toUpperCase()+' importer stopped responding. Try exporting as PDF from the source application.'));
     },60000)})
   ]);
 } finally {clearTimeout(timer);}
}
'''

def legacy_timeout(source):
    old = 'a=await n.convert(r,{outputFormat:`pdf`,inputFormat:i})'
    assert source.count(old) == 1
    source = source.replace(old, 'a=await prismConvert(this,n,r,i)')
    replacements={
        'initialize(e){if(this.initialized)': 'initialize(e){if(prismTextOnly){this.initialized=true;return Promise.resolve()}if(this.initialized)',
        'isReady(){return this.initialized&&this.converter!==null}': 'isReady(){return this.initialized&&(prismTextOnly||this.converter!==null)}',
        'async convertToPdf(e){let t=this.session': 'async convertToPdf(e){if(prismTextOnly)return prismOfficeText(e);let t=this.session'
    }
    for previous, updated in replacements.items():
        assert source.count(previous)==1
        source=source.replace(previous,updated)
    readers = ['office.js','docs.js','sheets.js','slides.js']
    helpers = [Path(__file__).with_name(name).read_text(encoding='utf8') for name in readers]
    return '\n'.join([LEGACY_TIMEOUT_JS,source,TEXT_PDF,*helpers])


def markdown_print(source):
    # Keep editor chrome and unrelated controls out of Android print jobs.
    css = """@media print {
  body :not(:has(#mdPreview)):not(#mdPreview):not(#mdPreview *) {display:none !important;}
  html, body, body :has(#mdPreview), #mdPreview {
    display:block !important; background:white !important; color:black !important; position:static !important;
    width:auto !important; max-width:none !important; min-width:0 !important; height:auto !important;
    max-height:none !important; min-height:0 !important; margin:0 !important; padding:0 !important;
    overflow:visible !important; border:0 !important; box-shadow:none !important;
  }
  #mdPreview * {color:black !important; background-color:transparent !important;}
  #mdPreview pre {white-space:pre-wrap !important;}
  #mdPreview img, #mdPreview svg {max-width:100% !important;}
}
"""
    return source + "\n{const style=document.createElement('style');style.textContent=`" + css + "`;document.head.append(style);}"

FORMAT_PATCHES = {
    "assets/xml-to-pdf-Kk7uGVoc.js": (
        "c47d24155ed9cb2e0922657fb6c7fb7108f59418b74556668781183003826c28", xml_to_pdf
    ),
    "assets/pages-to-pdf-ncufgUeT.js": (
        "7a1a551c02049b530326a92164b732c80f0b976d2e75b5d18f362fbbe25fda99", pages_to_pdf
    ),
    "assets/libreoffice-loader-D0q3elZZ.js": (
        "1d73bb719e75868357b7a24f33d5e118a06d0a41f1d1ea0af1501fbbc0c7fe8a", legacy_timeout
    ),
    "assets/markdown-to-pdf-C8Omxbrh.js": (
        "32603cc99ba3290990b20debd0a06e8b239e2fb145f76841026d713599e8b615", markdown_print
    ),
}


def bmp_export(source):
    # Canvas.toBlob silently falls back to PNG for unsupported formats. Encode
    # the 24-bit DIB explicitly with BGR rows padded to four bytes, bottom up.
    call = 'await new Promise(e=>n.toBlob(e,`image/bmp`))'
    assert source.count(call) == 1
    return source.replace(call, 'prismBitmap(n,r)') + """
function prismBitmap(canvas,context) {
  const {width:w,height:h}=canvas, stride=Math.ceil(3*w/4)*4, size=stride*h;
  if(!w||!h||size>256*1024*1024) throw Error('Page is too large for a bitmap.');
  const bytes=new Uint8Array(54+size), view=new DataView(bytes.buffer);
  function u32(at,v){ view.setUint32(at,v,true); }
  bytes.set([66,77]); u32(2,bytes.length); u32(10,54); u32(14,40);
  u32(18,w); u32(22,h); view.setUint16(26,1,true); view.setUint16(28,24,true);
  u32(34,size); u32(38,5669); u32(42,5669);
  for(let top=0;top<h;top+=64){
    const count=Math.min(h-top,64);
    const pixels=context.getImageData(0,top,w,count).data;
    let pos=0;
    for(let y=top;y<top+count;y++) {
      let at=54+(h-1-y)*stride;
      for(let x=0;x<w;x++,pos+=4){
        bytes[at++]=pixels[pos+2]; bytes[at++]=pixels[pos+1]; bytes[at++]=pixels[pos];
      }
    }
  }
  return new Blob([bytes],{type:'image/bmp'});
}
"""


FORMAT_PATCHES["assets/pdf-to-bmp-C6KmObU_.js"] = (
    "efc6b5f205d66912b9c7e05214ff7de787eb6db1bdd4c912a3489df4b7830512", bmp_export
)


# CPDF can put arbitrary binary bytes into JSON string values, making the
# exported file unreadable as UTF-8. A tagged, reversible byte mapping keeps
# these documents importable without losing or replacing any stream bytes.
def json_export(source):
    key = 'const jsonBuffer = jsonData.buffer.slice(0);'
    assert source.count(key) == 1
    return source.replace(key, 'const jsonBuffer = prismJsonBytes(jsonData);') + r"""
function prismJsonBytes(data) {
  try {
    new TextDecoder('utf-8',{fatal:true}).decode(data);
    return data.slice().buffer;
  } catch (_) {
    const marker=new TextEncoder().encode('"/PrismByteStrings":true,');
    let extra=0;
    for(let i=0;i<data.length;i++) if(data[i]>=128)extra++;
    const at=data.indexOf(123);
    if(at<0)throw Error('No document data was produced.');
    const bytes=new Uint8Array(data.length+extra+marker.length);
    for(let i=0,j=0;i<data.length;i++){
      const val=data[i];
      if(val<128)bytes[j++]=val;
      else {bytes[j++]=192|(val>>6);bytes[j++]=128|(val&63);}
      if(i===at){bytes.set(marker,j);j+=marker.length;}
    }
    return bytes.buffer;
  }
}
"""


def json_import(source):
    key = 'coherentpdf.fromJSONMemory(uint8Array)'
    assert source.count(key) == 1
    return source.replace(key, 'coherentpdf.fromJSONMemory(prismRestoreBytes(uint8Array))') + r"""
function prismRestoreBytes(data) {
  const marker=/^(\s*\[\s*\[\s*-1\s*,\s*\{\s*)"\/PrismByteStrings"\s*:\s*true\s*,/;
  if(!marker.test(new TextDecoder().decode(data.subarray(0,512))))return data;
  const text=new TextDecoder('utf-8',{fatal:true}).decode(data).replace(marker,'$1');
  const bytes=new Uint8Array(text.length);
  for(let i=0;i<text.length;i++){
    const code=text.charCodeAt(i);
    if(code>255)throw Error('Unexpected character in a byte-encoded document.');
    bytes[i]=code;
  }
  return bytes;
}
"""


FORMAT_PATCHES.update({
    "workers/pdf-to-json.worker.js": (
        "4be7fce8ceda53be31e84cef50c85bf70b6086250ea52e49820979cd2efc3944", json_export
    ),
    "workers/json-to-pdf.worker.js": (
        "f53fbcd957f05a0799e39abdbdce01a2a93dcaabc534c8214065351f2398163c", json_import
    ),
})
