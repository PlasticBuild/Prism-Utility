// SPDX-License-Identifier: GPL-3.0-only
// Android WebView can lack shared memory even when isolation headers are set.
// Use the text readers only when the full threaded office runtime cannot start.
const prismTextOnly = !globalThis.crossOriginIsolated || typeof SharedArrayBuffer === 'undefined';
async function prismZip(bytes) {
  const Zip = (await import('./jszip.min-H6xhvxwI.js')).t();
  const zip = await Zip.loadAsync(bytes);
  const parts = Object.values(zip.files);
  if (parts.length > 5000) throw Error('Document contains too many parts.');
  let xmlBytes=0;
  for(const part of parts) {
    if(part.dir || !/\.(xml|rels)$/i.test(part.name)) continue;
    const length=part._data?.uncompressedSize;
    if(!Number.isSafeInteger(length) || length<0 || length>16*1024*1024 ||
       (xmlBytes+=length)>48*1024*1024)throw Error('Document exceeds the local text import limit.');
  }
  return zip;
}
function prismXml(s) {
  if(typeof s!=='string' || s.length>16*1024*1024 || /<!DOCTYPE/i.test(s))
    throw Error('Unsupported XML document.');
  const xml=new DOMParser().parseFromString(s,'application/xml');
  if(xml.querySelector('parsererror'))throw Error('This document contains invalid XML.');
  return xml;
}
function prismTags(node,localName){return Array.from(node.getElementsByTagNameNS('*',localName));}
async function prismOfficeText(file) {
  if(!file.size || file.size>32*1024*1024)throw Error('Choose a nonempty office file up to 32 MiB for text import.');
  const bytes=new Uint8Array(await file.arrayBuffer());
  const ext=file.name.split('.').pop().toLowerCase();
  let pages;
  switch(ext) {
    case 'xlsx': case 'ods': case 'csv':
      pages=await prismSheets(bytes,ext);break;
    case 'pptx': case 'odp': case 'odg':
      pages=await prismSlides(bytes,ext);break;
    case 'docx': case 'odt': case 'rtf':
      pages=await prismDocs(bytes,ext);break;
    default:
      throw Error('This format requires the full office engine, which this WebView cannot run. Save as a modern Office or OpenDocument file and try again.');
  }
  if(pages.length>500 || !pages.some(lines=>lines.some(line=>line.trim())))
    throw Error('No readable text found, or the document exceeds 500 pages. Try exporting it from the original app.');
  const sheets=pages.map(lines=>({header:'',footer:'',body:lines.join('\n').replace(/[\u0000-\u0008\u000b-\u001f]/g,' ')}));
  return prismTextPdf(file,sheets);
}
