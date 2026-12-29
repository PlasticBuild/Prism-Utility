// Text fallback for WebViews that cannot run the threaded office engine.
// Keep page boundaries, drawing order and table rows. Skip presenter notes.
async function prismSlides(bytes, ext) {
  const ppt = ext === 'pptx';
  if (!ppt && ext !== 'odp' && ext !== 'odg')
    throw Error('Choose a PPTX, ODP or ODG file for text import.');
  const zip = await prismZip(bytes), pages = [];
  let budget = 16 * 1024 * 1024, remaining = 500000;
  async function read(path) {
    const file = zip.file(path);
    if (!file) throw Error('The document is missing a required page or index.');
    const large = 'Slide data exceeds the 16 MiB text import limit.';
    if (file._data?.uncompressedSize > budget) throw Error(large);
    const xml = await file.async('string');
    if ((budget -= xml.length) < 0) throw Error(large);
    return prismXml(xml);
  }
  function check(count) {
    if (!count) throw Error('No slides or drawing pages were found.');
    if (count > 250) throw Error('Text import supports up to 250 pages.');
  }
  function page(root) {
    if (['0','false'].includes(root.getAttribute('show')) ||
        Array.from(root.attributes).some(a=>a.localName==='visibility' && a.value==='hidden')) return;
    const lines = [];
    function visit(node, depth, paragraph, out) {
      if (depth > 80) throw Error('This drawing is too complex for text import.');
      if (node.nodeType === 3 || node.nodeType === 4)
        return paragraph && !ppt ? node.nodeValue : '';
      if (node.nodeType !== 1) return '';
      const tag = node.localName;
      if (tag === 'notes' || tag === 'annotation' || tag === 'timing' || tag === 'extLst') return '';
      if (ppt && tag === 't') return node.textContent;
      if (tag === 'br' || tag === 'line-break') return '\n';
      if (tag === 'tab') return '\t';
      if (!ppt && tag === 's') {
        const n = Number(Array.from(node.attributes).find(a => a.localName === 'c')?.value);
        return ' '.repeat(Number.isInteger(n) && n > 0 ? Math.min(n, 100) : 1);
      }
      const p = tag === 'p' || tag === 'h';
      if (tag === 'tr' || tag === 'table-row') {
        const cells = [];
        for (const cell of node.children) {
          if (!['tc','table-cell','covered-table-cell'].includes(cell.localName)) continue;
          const cellLines = [];
          visit(cell, depth + 1, false, cellLines);
          cells.push(cellLines.join(' '));
        }
        if (cells.some(Boolean)) out.push(cells.join(' | '));
        return '';
      }
      let text = '';
      for (const child of node.childNodes) text += visit(child, depth + 1, paragraph || p, out);
      if (!p) return text;
      if ((remaining -= text.length) < 0) throw Error('Slide text exceeds 500,000 characters.');
      if (text.trim()) {
        for (const line of text.trim().split(/\r?\n/)) {
          if (out.length >= 10000) throw Error('Too many lines of text on a single slide.');
          out.push(line);
        }
      }
      return '';
    }
    visit(root, 0, false, lines);
    pages.push(lines);
  }
  if (ppt) {
    // The relationship order can differ from the slide filenames.
    const index = await read('ppt/presentation.xml');
    const list = prismTags(index, 'sldIdLst')[0];
    const slides = list ? prismTags(list, 'sldId') : [];
    check(slides.length);
    const rels = await read('ppt/_rels/presentation.xml.rels'), paths = new Map();
    for (const rel of prismTags(rels, 'Relationship')) {
      if (!(rel.getAttribute('Type') || '').endsWith('/slide') || rel.getAttribute('TargetMode') === 'External') continue;
      const path = (rel.getAttribute('Target') || '').replace(/^\/ppt\//, '').replace(/^\.\//, '');
      if (/^slides\/[^/]+\.xml$/i.test(path)) paths.set(rel.getAttribute('Id'), 'ppt/' + path);
    }
    for (const slide of slides) {
      const id = Array.from(slide.attributes).find(a => a.localName === 'id' && a.namespaceURI)?.value;
      if (!paths.has(id)) throw Error('Could not locate a linked slide in this presentation.');
      page((await read(paths.get(id))).documentElement);
    }
  } else {
    const doc = await read('content.xml');
    const body = prismTags(doc, 'body')[0];
    const drawing = body && prismTags(body, ext === 'odp' ? 'presentation' : 'drawing')[0];
    const sheets = drawing ? Array.from(drawing.children).filter(el => el.localName === 'page') : [];
    check(sheets.length);
    for (const sheet of sheets) page(sheet);
  }
  if (!pages.some(lines => lines.length))
    throw Error('No selectable text was found. Image-only slides and drawings need a visual converter.');
  return pages;
}
