# SPDX-License-Identifier: GPL-3.0-only
"""Build the local, offline fixes on top of the pinned Ripple document pack.

The files from the original pack remain byte-identical and can be checked
against its manifest. Only the named scripts are served from prism-pdf.
"""

from hashlib import sha256
import re

from format_overlays import FORMAT_PATCHES
from wp_overlay import WP_PATCHES
from pub_overlay import PUB_PATCHES
from visio_overlay import VISIO_PATCHES
from tiff_overlay import TIFF_PATCHES


def form_creator(source):
    # The original renderer only knows about imported pages. The editable
    # document must also gain a page when the thumbnail strip does.
    assert source.count("function Si(){sr.push(") == 1
    assert source.count("wr.innerHTML=``,ur)try{") == 1
    return source.replace(
        "function Si(){sr.push(",
        "function Si(){if(lr)lr.addPage([fr.width,fr.height]);sr.push(",
    ).replace("wr.innerHTML=``,ur)try{", "wr.innerHTML=``,ur&&cr<ur.numPages)try{")


def annotation_date(source):
    # PDF comment dates are optional. Missing dates must not stop the editor.
    key = "function YN(e){"
    assert source.count(key) == 1
    # Also omit /M on export for annotations without a modification date.
    source, count = re.subn(r'\bM:IP\.of\((\w+)\.date\)',
                           r'...((\1.date)?{M:IP.of(\1.date)}:{})', source)
    assert count == 22, count
    # The Stamp tool owns stamps only. Keep comments, markup and other
    # annotations from the original even when the viewer has not loaded them.
    parser = "function C$(e,t,r){"
    assert source.count(parser) == 1
    source = source.replace(parser, """
    function prismStampTool(){
      return window.top.location.pathname==='/add-stamps.html';
    }
    function C$(e,t,r){
      if(prismStampTool() && e.pdfjsType!==Oo.STAMP)return Promise.resolve();
    """)
    # The viewer rebuilds its annotation collection on export. Keep other
    # interactive objects owned by the PDF form or by the original links.
    clear = "n.node.has(o)&&n.node.set(o,e.context.obj([]))"
    assert source.count(clear) == 1
    source = source.replace(clear, """
    if(n.node.has(o)){
      const old=n.node.lookup(o),keep=e.context.obj([]);
      for(let j=0; j<old.size(); j++){
        const a=old.lookup(j);
        const type=a && a.get && String(a.get(Dj.of("Subtype")));
        if(prismStampTool()?type!=="/Stamp":["/Widget","/Link"].includes(type))
          keep.push(old.get(j));
      }
      n.node.set(o,keep);
    }
    """)
    return source.replace(key, key + 'if(typeof e!=="string")return "";')


def worker_exports(source):
    # The Android WebView can decline a module worker. The PDF.js inline
    # fallback imports its named handler, while this bundle only sets a global.
    if "globalThis.pdfjsWorker={WorkerMessageHandler:xb}" not in source:
        raise ValueError("Unexpected PDF.js worker entry point")
    return source + "\nexport { xb as WorkerMessageHandler };\n"


def viewer_worker_path(source):
    # URL resolution for a Worker permits a bare filename, import() does not.
    return source.replace('value: "pdf.worker.mjs"', 'value: "./pdf.worker.mjs"')


PATCHES = {
    "assets/png-to-pdf-v6cqsmm_.js": (
        "6d50fca46b19bf461cea3f7281cabeb10996ff204d4ff6aa36e816133874ff6f",
        lambda source: source.replace("from_jpgs.pdf", "from_pngs.pdf"),
    ),
    "pdfjs-viewer/viewer.mjs": (
        "bb951611402be61c87e63fbb8cf30c354fb386c969fe717b4998cf73eb74a2e5", viewer_worker_path
    ),
    "pdfjs-viewer/pdf_viewer.mjs": (
        "f56f6c531dfb6e487ce72a4fe59dec4495e462cc18af4a453a79a38f5f59b7ad", viewer_worker_path
    ),
    "assets/pdf.worker-C317IdDw.js": (
        "20fccdda6f1a48c6a563a42ea6d33d7e47dd50191ad6a2f51c8fb300fa966dec", worker_exports
    ),
    **FORMAT_PATCHES,
    **WP_PATCHES,
    **PUB_PATCHES,
    **VISIO_PATCHES,
    **TIFF_PATCHES,
    "pdfjs-annotation-viewer/web/pdfjs-annotation-extension/pdfjs-annotation-extension.js": (
        "35ade15d4d52e810d5fac733652b14b34dab6ba457b8d98073b64d176034c635", annotation_date
    ),
    "assets/form-creator-E4htRNRe.js": (
        "6de0253711871eacfc11e860a84e5af1d950cd034474fb87ff34c40f3205a01f", form_creator
    ),
}


def overlay(path, data):
    digest, transform = PATCHES[path]
    if sha256(data).hexdigest() != digest:
        raise ValueError(f"Unexpected document component {path}")
    return transform(data.decode("utf-8")).encode("utf-8")
