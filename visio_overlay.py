# SPDX-License-Identifier: GPL-3.0-only
"""Route Open Packaging Visio diagrams through the local vector renderer."""

from pathlib import Path


def visio_import(source):
    init = 'await n.initialize(e=>{c(e.message,e.percent)})'
    assert source.count(init) == 1 and source.count('n.convertToPdf(') == 2
    # Keep the existing office converter for binary VSD inputs, including
    # mixed batches. A VSDX-only conversion does not load the WASM engine.
    source = source.replace(init, 'r.files.some(f=>!prismIsVsdx(f)) && ' + init)
    for name in ('e', 't'):
        source = source.replace('n.convertToPdf(' + name + ')', 'prismVisio(n,' + name + ')')
    source = source.replace('Successfully converted ${e.name} to PDF.',
                            'Successfully converted ${e.name} to PDF. Check complex drawings for style or layout differences.')
    source = source.replace('Successfully converted ${r.files.length} files to PDF.',
                            'Successfully converted ${r.files.length} files to PDF. Check complex drawings for style or layout differences.')
    return source + '\n' + Path(__file__).with_name('visio.js').read_text(encoding='utf-8')


VISIO_PATCHES = {
    "assets/vsd-to-pdf-B1ae4C1p.js": (
        "32e91c5afb2b602cadb4a59bd1b18a5e634718fd98d4d04d8ba252db169c41ce", visio_import
    )
}
