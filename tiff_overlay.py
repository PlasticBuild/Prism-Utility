# SPDX-License-Identifier: GPL-3.0-only
"""Classic TIFF writer for WebViews without shared WebAssembly memory."""

TIFF = r"""
function prismTiffFallback() {
  return !window.crossOriginIsolated || typeof SharedArrayBuffer !== 'function';
}
function prismTiffOptions() {
  const select = document.getElementById('tiff-compression');
  if (!select) return;
  const deflate = typeof CompressionStream === 'function';
  for (const option of Array.from(select.options))
    if (option.value !== 'none' && !(option.value === 'deflate' && deflate)) option.remove();
  const note = select.nextElementSibling;
  if (note) {
    note.removeAttribute('data-i18n');
    note.textContent = deflate ? 'Deflate reduces file size without losing image quality.'
                               : 'This WebView supports uncompressed TIFF.';
  }
}

// Store up to 512 KiB of raw samples per strip. Every strip has its own
// zlib stream, so the decoder never needs to inflate the whole document.
async function prismTiffPage(page, opts, room) {
  const view = page.getViewport({scale: opts.dpi / 72});
  if (!(view.width >= 1 && view.height >= 1 && view.width <= 16384 &&
        view.height <= 16384 && view.width * view.height <= 12000000))
    throw Error('This page is too large. Lower the resolution and try again.');
  const {rgba, width, height} = await C(page, opts.dpi);
  const rgb = opts.colorMode === 'rgb', mono = opts.colorMode === 'bw';
  const stride = mono ? Math.ceil(width / 8) : width * (rgb ? 3 : 1);
  const rows = Math.max(1, Math.floor(524288 / stride));
  const strips = [], compress = opts.compression === 'deflate';
  for (let y = 0; y < height; y += rows) {
    const count = Math.min(rows, height - y);
    const raw = new Uint8Array(stride * count);
    let src = y * width * 4, dst = 0;
    for (let row = 0; row < count; row++) {
      for (let x = 0; x < width; x++, src += 4) {
        const alpha = rgba[src+3];
        let red = rgba[src], green = rgba[src+1], blue = rgba[src+2];
        if (alpha !== 255) {
          red = 255 - Math.round((255-red)*alpha/255);
          green = 255 - Math.round((255-green)*alpha/255);
          blue = 255 - Math.round((255-blue)*alpha/255);
        }
        if (rgb) {
          raw[dst++] = red; raw[dst++] = green; raw[dst++] = blue;
        } else {
          const gray = (77 * red + 150 * green + 29 * blue + 128) >> 8;
          if (!mono) raw[dst++] = gray;
          else if (gray >= 128) raw[row * stride + (x >> 3)] |= 128 >> (x & 7);
        }
      }
    }
    let data = new Blob([raw]);
    if (compress) data = await new Response(data.stream().pipeThrough(new CompressionStream('deflate'))).blob();
    room.left -= data.size;
    if (room.left < 0) throw Error('TIFF output is too large. Lower the resolution or convert fewer pages.');
    strips.push(data);
  }
  return {width, height, rows, strips, rgb, mono, compress, dpi: opts.dpi};
}

function prismTiffBlob(pages) {
  const parts = [new Uint8Array([73,73,42,0,8,0,0,0])];
  let base = 8;
  for (let index = 0; index < pages.length; index++) {
    const {width, height, rows, strips, rgb, mono, compress, dpi} = pages[index];
    // 13 directory entries, next-directory pointer, RGB bits, X/Y
    // resolution, then optional arrays of strip offsets and byte counts.
    const count = strips.length;
    const directory = new Uint8Array(184 + (count > 1 ? count * 8 : 0));
    const dv = new DataView(directory.buffer);
    const word = (at, n) => dv.setUint16(at, n, true);
    const long = (at, n) => dv.setUint32(at, n, true);
    let cursor = 2;
    function field(tag, type, n, value) {
      word(cursor, tag); word(cursor+2, type);
      long(cursor+4, n); long(cursor+8, value);
      cursor += 12;
    }
    word(0, 13);
    field(256,4,1,width);
    field(257,4,1,height);
    field(258,3,rgb ? 3 : 1,rgb ? base + 162 : mono ? 1 : 8);
    field(259,3,1,compress ? 8 : 1);
    field(262,3,1,rgb ? 2 : 1);
    field(273,4,count,base + 184);
    field(277,3,1,rgb ? 3 : 1);
    field(278,4,1,rows);
    field(279,4,count,count > 1 ? base + 184 + count * 4 : strips[0].size);
    field(282,5,1,base + 168);
    field(283,5,1,base + 176);
    field(284,3,1,1);
    field(296,3,1,2);
    word(162,8); word(164,8); word(166,8);
    long(168,dpi); long(172,1); long(176,dpi); long(180,1);
    parts.push(directory);
    base += directory.length;
    for (let i = 0; i < count; i++) {
      const data = strips[i];
      if (count > 1) {
        long(184 + 4*i, base);
        long(184 + 4*(count+i), data.size);
      }
      parts.push(data);
      base += data.size;
      if (base & 1) { parts.push(new Uint8Array(1)); base++; }
    }
    if (index + 1 < pages.length) long(cursor, base);
  }
  return new Blob(parts, {type:'image/tiff'});
}

async function prismTiffExport() {
  let pdf;
  try {
    const opts = b(), input = _[0];
    const opened = await p(input, _, 0);
    if (!opened) return;
    pdf = opened.pdf;
    if (pdf.numPages > 250) throw Error('Convert up to 250 pages at a time.');
    const zip = !opts.multiPage && pdf.numPages > 1 ? new h.default : null;
    const pages = [], room = {left: (zip ? 48 : 96) * 1048576};
    for (let number = 1; number <= pdf.numPages; number++) {
      u(i('tools:pdfToTiff.converting') + ' ' + number + ' / ' + pdf.numPages);
      const item = await prismTiffPage(await pdf.getPage(number), opts, room);
      if (zip) zip.file('page_' + number + '.tiff', prismTiffBlob([item]));
      else pages.push(item);
    }
    if (zip) l(await zip.generateAsync({type:'blob'}),s(input.name) + '_tiffs.zip');
    else l(prismTiffBlob(pages),s(input.name) + '.tiff');
    o(i('common.success'),i('tools:pdfToTiff.alert.conversionSuccess'),'success',S);
  } catch (err) {
    o(i('common.error'),err.message || i('tools:pdfToTiff.alert.conversionError'));
  } finally {
    d();
    if (pdf) await pdf.destroy();
  }
}
"""


def tiff_patch(source):
    run = 'u(i(`tools:pdfToTiff.loadingVips`));'
    init = 'document.addEventListener(`DOMContentLoaded`,()=>{'
    assert source.count(run) == source.count(init) == 1
    return (source.replace(init, init + 'if(prismTiffFallback())prismTiffOptions();')
            .replace(run, 'if(prismTiffFallback())return prismTiffExport();' + run)
            + '\n' + TIFF)


TIFF_PATCHES = {
    "assets/pdf-to-tiff-BlbdkUZC.js": (
        "49581964dfd47078aa03a16ba3573f3c6fba94d7da58515ebc7e0faba28a7d83", tiff_patch
    ),
}
