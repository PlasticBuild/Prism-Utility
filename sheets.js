// Offline text export. Use stored values, never execute formulas or follow external links.
async function prismSheets(bytes, ext) {
  ext = ext.toLowerCase().replace(/^\./, "");
  const pages = [];
  let total = 0, lines = 0, page, gap;
  function check(ok) {
    if (!ok) throw Error("Spreadsheet exceeds the offline text import limits.");
  }
  function start(name) {
    check(pages.length < 256);
    page = [name || "Sheet " + (pages.length + 1)];
    pages.push(page);
    gap = 0;
  }
  // Keep internal empty rows and columns. Ignore trailing blank grid padding,
  // which ODS writers may encode as millions of repeated rows.
  function row(cells, copies = 1) {
    if (!cells.length) { gap += copies; return; }
    const text = cells.join(" | ");
    total += text.length * copies;
    check(total <= 4000000);
    const parts = text.split(/\r\n?|\n/);
    lines += copies * parts.length + gap;
    check(lines <= 30000);
    while (gap > 0) { page.push(""); gap--; }
    for (let i = 0; i < copies; i++) page.push(...parts);
  }
  function count(value) {
    const n = Number(value || 1);
    check(Number.isSafeInteger(n) && n > 0);
    return n;
  }
  function attr(node, key) {
    return Array.from(node.attributes).find(a => a.localName === key)?.value || "";
  }
  if (ext === "csv") {
    check(bytes.byteLength <= 4000000);
    const s = new TextDecoder().decode(bytes);
    start("CSV");
    let cells = [], field = "", quoted = false;
    for (let i = 0; i < s.length; i++) {
      const c = s[i];
      if (c === '"' && quoted && s[i+1] === '"') { field += '"'; i++; }
      else if (c === '"' && (quoted || !field)) quoted = !quoted;
      else if (!quoted && (c === "," || c === "\r" || c === "\n")) {
        check(cells.length < 16384);
        cells.push(field);
        field = "";
        if (c !== ",") {
          row(cells);
          cells = [];
          if (c === "\r" && s[i+1] === "\n") i++;
        }
      } else field += c;
    }
    if (quoted) throw Error("Unterminated quoted field in CSV.");
    if (field || cells.length) row([...cells, field]);
    return pages;
  }

  const zip = await prismZip(bytes);
  async function xml(path) {
    const part = zip.file(path);
    if (!part) throw Error("Missing spreadsheet component: " + path);
    const s = await part.async("string");
    check(s.length <= 16000000);
    return prismXml(s);
  }

  if (ext === "ods") {
    const book = prismTags(await xml("content.xml"), "spreadsheet")[0];
    if (!book) throw Error("No ODS spreadsheet found.");
    for (const table of Array.from(book.children).filter(t => t.localName === "table")) {
      if (attr(table, "display")==="false" || attr(table,"visibility")==="collapse") continue;
      start(attr(table, "name"));
      for (const tr of prismTags(table, "table-row")) {
        if (["collapse","filter"].includes(attr(tr, "visibility"))) continue;
        let col = 0, size = 0;
        const cells = [];
        for (const cell of tr.children) {
          if (!["table-cell", "covered-table-cell"].includes(cell.localName)) continue;
          const repeat = count(attr(cell, "number-columns-repeated"));
          const parts = prismTags(cell, "p");
          for (const p of parts) {
            for (const tag of prismTags(p, "s")) {
              const num = count(attr(tag, "c"));
              check((size += num) <= 1000000);
              tag.replaceWith(" ".repeat(num));
            }
            for (const tag of prismTags(p, "tab")) tag.replaceWith("\t");
            for (const tag of prismTags(p, "line-break")) tag.replaceWith("\n");
          }
          const text = parts.map(p => p.textContent).join("\n") ||
            attr(cell, "string-value") || attr(cell, "date-value") || attr(cell, "time-value") ||
            attr(cell, "boolean-value") || attr(cell, "value") || attr(cell, "formula");
          if (text) {
            check(col + repeat <= 16384 && (size += text.length * repeat) <= 4000000);
            for (let i = 0; i < repeat; i++) cells[col+i] = text;
          }
          col += repeat;
        }
        row(cells, count(attr(tr, "number-rows-repeated")));
      }
    }
  } else {
    const book = await xml("xl/workbook.xml");
    const rels = await xml("xl/_rels/workbook.xml.rels");
    const paths = new Map();
    for (const rel of prismTags(rels, "Relationship")) {
      if (attr(rel, "TargetMode") === "External") continue;
      const target = attr(rel, "Target");
      const path = target.startsWith("/") ? target.slice(1) : "xl/" + target.replace(/^\.\//, "");
      paths.set(attr(rel, "Id"), path);
    }
    const rich = node => prismTags(node, "t")
      .filter(t => t.parentNode.localName !== "rPh").map(t => t.textContent).join("");
    const strings = zip.file("xl/sharedStrings.xml") ?
      prismTags(await xml("xl/sharedStrings.xml"), "si").map(rich) : [];
    for (const sheet of prismTags(book, "sheet")) {
      if (["hidden", "veryHidden"].includes(attr(sheet, "state"))) continue;
      const path = paths.get(attr(sheet, "id"));
      if (!path) throw Error("Worksheet reference is missing.");
      const worksheet = await xml(path);
      const hidden = new Uint8Array(16384);
      for (const col of prismTags(worksheet, "col")) {
        if (["1","true"].includes(attr(col,"hidden")))
          hidden.fill(1, Math.max(0, Number(attr(col,"min"))-1), Number(attr(col,"max")));
      }
      const data = prismTags(worksheet, "sheetData")[0];
      if (!data) continue;
      start(attr(sheet, "name"));
      let previous = 0;
      for (const tr of prismTags(data, "row")) {
        const index = count(attr(tr, "r") || previous + 1);
        if (["1","true"].includes(attr(tr,"hidden"))) { previous=index; continue; }
        gap += Math.max(0, index - previous - 1);
        previous = index;
        const cells = [];
        let col = 0, size = 0;
        for (const cell of prismTags(tr, "c")) {
          const ref = /^[A-Z]+/.exec(attr(cell, "r").toUpperCase());
          if (ref) {
            col = 0;
            for (const letter of ref[0]) col = col * 26 + letter.charCodeAt(0) - 64;
            col--;
          }
          const type = attr(cell, "t");
          let text = prismTags(cell, "v")[0]?.textContent || "";
          if (type === "inlineStr") text = rich(cell);
          else if (type === "s" && text) {
            text = strings[Number(text)];
            if (text === undefined) throw Error("Invalid shared string reference.");
          } else if (type === "b" && text) text = text === "1" || text === "true" ? "TRUE" : "FALSE";
          if (!text) {
            const formula = prismTags(cell, "f")[0]?.textContent;
            if (formula) text = "=" + formula;
          }
          check(col < 16384 && (size += text.length) <= 4000000);
          if (text && !hidden[col]) cells[col] = text;
          col++;
        }
        row(cells);
      }
    }
  }
  if (!pages.length) throw Error("No worksheets found.");
  return pages;
}
