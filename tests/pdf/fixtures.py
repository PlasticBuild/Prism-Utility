#!/usr/bin/env python3
"""Build inputs for all 33 document-to-PDF tools. Use only in the test APK.

On Ubuntu with Python 3.12, install curl, pandoc, imagemagick and requirements.txt.
Run python3 fixtures.py [path/to/fixtures.json]. All source documents are temporary.
"""

import argparse
import base64
import json
import hashlib
import shutil
import struct
import subprocess
import zipfile
from concurrent.futures import ThreadPoolExecutor
from contextlib import chdir
from pathlib import Path
from tempfile import TemporaryDirectory

import openpyxl
import pillow_heif
from PIL import Image, ImageDraw, ImageFont
from odf.opendocument import (
    OpenDocumentDrawing,
    OpenDocumentPresentation,
    OpenDocumentSpreadsheet,
)
from odf.draw import Page, Frame, TextBox
from odf.style import MasterPage, PageLayout, PageLayoutProperties
from odf.table import Table, TableRow, TableCell
from odf.text import P

# Pin LibreOffice's writerperfect regression files to both a revision and file hashes.
BASE = (
    "https://raw.githubusercontent.com/LibreOffice/core/"
    "22eb8448bdb03312437ad4c8965da7731fdb8185/writerperfect/qa/unit/data/"
)
SAMPLES = {
    "sample.wpd": (
        "writer/libwpd/pass/WP6.wpd",
        "d5fde49f38d0dd73c65c0d19cb132defcc037dc09c8c405a2dfbaba457d65150",
    ),
    "sample.wps": (
        "writer/libwps/pass/Works_4.5.wps",
        "065c77468ba26c2bd21a30ca67e329e1b9323a605f13cbf57798a5aa35f56cfa",
    ),
    "sample.pub": (
        "draw/libmspub/pass/fdo59355-1.pub",
        "79f9a8d99ed18faa174fa7200dbe91627015e2b77439a20421119abc128d62f7",
    ),
    "sample.pages": (
        "writer/libetonyek/pass/Pages_4.pages",
        "eddc5d4f339143ccd45994bc18da067c98bbf0aae8f9852da1ccf052cd8b6253",
    ),
    "sample.vsdx": (
        "draw/libvisio/pass/Visio2013drawing.vsdx",
        "d5930630e0f7a321a95a3fc4a8c2467218914f70f5a2dba0159438296892a396",
    ),
}


def download(name):
    rel, expected = SAMPLES[name]
    raw = subprocess.check_output(
        [
            "curl",
            "-fsSL",
            "--retry",
            "2",
            "--max-time",
            "30",
            "--max-filesize",
            "100000",
            BASE + rel,
        ]
    )
    if hashlib.sha256(raw).hexdigest() != expected:
        raise ValueError(f"Regression fixture changed: {rel}")
    if name == "sample.wps":
        # This particular Works 4.5 sample has only empty paragraphs.
        # Populate its existing text area and adjust all four end offsets.
        text = b"\r\nPrism Works 4\r\nSecond paragraph.\r\n"
        raw = bytearray(raw)
        raw[2368 : 2368 + len(text)] = text
        for pos in (2150, 2500, 2640, 2756):
            struct.pack_into("<I", raw, pos, 256 + len(text))
        name = "words.wps"
    Path(name).write_bytes(raw)


def make_samples():
    label = "Prism sample"
    im = Image.new("RGB", (120, 60), "#f8f5fe")
    ImageDraw.Draw(im).rectangle((8, 9, 24, 25), fill="#6553c0")
    ImageDraw.Draw(im).text(
        (8, 30), label, font=ImageFont.load_default(), fill="#1f1333"
    )
    for ext in ["bmp", "jpg", "png", "webp", "tiff"]:
        im.save("sample." + ext)
    subprocess.run(
        [
            shutil.which("magick") or "convert",
            "sample.png",
            "-alpha",
            "off",
            "-depth",
            "8",
            "sample.psd",
        ],
        check=True,
    )
    pillow_heif.from_pillow(im).save("sample.heic")
    with zipfile.ZipFile("sample.cbz", "w", zipfile.ZIP_DEFLATED) as z:
        z.write("sample.jpg", "1.jpg")

    def write(ext, s):
        Path("sample." + ext).write_text(s)

    write("txt", "Prism sample\nExample text for PDF conversion.\n")
    write("md", "# Prism sample\n\nExample **bold** conversion.\n")
    write("csv", "Name,Quality\nPrism,85\nExample,95\n")
    write(
        "svg",
        '<svg xmlns="http://www.w3.org/2000/svg" width="120" height="60" viewBox="0 0 120 60"><rect x="10" y="10" width="60" height="30" fill="#6553c0"/><text x="15" y="55" font-size="12">Prism sample</text></svg>',
    )
    write(
        "xml",
        '<?xml version="1.0" encoding="UTF-8"?><document><title>Prism sample</title><line>PDF conversion example</line></document>',
    )
    write(
        "eml",
        "From: Prism <prism@example.com>\r\nTo: Test <test@example.com>\r\nDate: Mon, 28 Dec 2026 09:00:00 +0000\r\nSubject: Prism sample\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\nPDF conversion example.\r\n",
    )
    write(
        "rtf",
        r"{\rtf1\ansi\deff0 {\fonttbl{\f0 Arial;}}\f0\fs28 Prism sample\par PDF conversion example.\par}",
    )
    write(
        "fb2",
        """<?xml version="1.0" encoding="UTF-8"?>
    <FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink">
    <description><title-info><genre>other</genre><author><first-name>Prism</first-name><last-name>Example</last-name></author><book-title>Prism sample</book-title><lang>en</lang></title-info><document-info><author><nickname>Prism</nickname></author><date value="2026-01-01">2026</date><id>12345678-1234-1234-1234-123456789012</id><version>1.0</version></document-info></description>
    <body><section><title><p>Prism sample</p></title><p>Example text.</p></section></body></FictionBook>""",
    )
    for ext in ["odt", "epub", "docx", "pptx"]:
        subprocess.run(
            ["pandoc", "sample.md", "-o", "sample." + ext, "-M", "title=Prism sample"],
            check=True,
        )
    w = openpyxl.Workbook()
    w.active.append(["Prism sample", "Count"])
    w.active.append(["Prism", 42])
    w.save("sample.xlsx")
    with zipfile.ZipFile("sample.xps", "w", zipfile.ZIP_DEFLATED) as z:
        files = {
            "[Content_Types].xml": '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="fdseq" ContentType="application/vnd.ms-package.xps-fixeddocumentsequence+xml"/><Default Extension="fdoc" ContentType="application/vnd.ms-package.xps-fixeddocument+xml"/><Default Extension="fpage" ContentType="application/vnd.ms-package.xps-fixedpage+xml"/></Types>',
            "_rels/.rels": '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.microsoft.com/xps/2005/06/fixedrepresentation" Target="/FixedDocumentSequence.fdseq"/></Relationships>',
            "FixedDocumentSequence.fdseq": '<FixedDocumentSequence xmlns="http://schemas.microsoft.com/xps/2005/06"><DocumentReference Source="/Documents/1/FixedDocument.fdoc"/></FixedDocumentSequence>',
            "Documents/1/FixedDocument.fdoc": '<FixedDocument xmlns="http://schemas.microsoft.com/xps/2005/06"><PageContent Source="/Documents/1/Pages/1.fpage" Width="180" Height="130"/></FixedDocument>',
            "Documents/1/Pages/1.fpage": '<FixedPage xmlns="http://schemas.microsoft.com/xps/2005/06" Width="180" Height="130" xml:lang="en-US"><Path Fill="#FF6553C0" Data="M 5,5 L 175,5 175,125 5,125 Z"/><Path Fill="#FFF8F5FE" Data="M 10,10 L 135,10 135,75 10,75 Z"/></FixedPage>',
        }
        for n, s in files.items():
            z.writestr(n, s)

    for ext, doc in [
        ("odg", OpenDocumentDrawing()),
        ("odp", OpenDocumentPresentation()),
    ]:
        layout = PageLayout(name="DefaultLayout")
        layout.addElement(
            PageLayoutProperties(
                pagewidth="16cm", pageheight="10cm", printorientation="landscape"
            )
        )
        doc.automaticstyles.addElement(layout)
        master = MasterPage(name="Default", pagelayoutname=layout)
        doc.masterstyles.addElement(master)
        pg = Page(name="Prism", masterpagename=master)
        box = Frame(width="10cm", height="3cm", x="1cm", y="1cm")
        tb = TextBox()
        tb.addElement(P(text="Prism sample"))
        box.addElement(tb)
        pg.addElement(box)
        (doc.drawing if ext == "odg" else doc.presentation).addElement(pg)
        doc.save("sample." + ext)
    doc = OpenDocumentSpreadsheet()
    t = Table(name="Prism")
    row = TableRow()
    cell = TableCell(valuetype="string")
    cell.addElement(P(text="Prism sample"))
    row.addElement(cell)
    t.addElement(row)
    doc.spreadsheet.addElement(t)
    doc.save("sample.ods")

    # Construct a single-record MOBI book.
    html = b"<html><body><h1>Prism Test</h1><p>Sample book page.</p></body></html>"
    title = b"Prism"
    m = bytearray(232)
    struct.pack_into(">4s5I", m, 0, b"MOBI", 232, 2, 65001, 525, 6)
    m[24:64] = b"\xff" * 40
    struct.pack_into(">4I", m, 64, 2, 248, len(title), 9)
    struct.pack_into(">II", m, 88, 6, 0xFFFFFFFF)
    struct.pack_into(">I", m, 152, 0xFFFFFFFF)
    struct.pack_into(">HH", m, 176, 1, 1)
    m[208:232] = b"\xff" * 24
    m[224:228] = b"\x00" * 4
    hdr = struct.pack(">HHIHHI", 1, 0, len(html), 1, 4096, 0) + m + title
    p = bytearray(96)
    p[:5] = title
    p[60:68] = b"BOOKMOBI"
    struct.pack_into(">HIIII", p, 76, 2, 96, 0, 96 + len(hdr), 2)
    Path("sample.mobi").write_bytes(p + hdr + html)
    # CPDF's JSON representation of a one-page sample with a text operator.
    page = [
        [
            -1,
            {
                "/CPDFJSONformatversion": {"I": 2},
                "/CPDFJSONcontentparsed": True,
                "/CPDFJSONstreamdataincluded": True,
                "/CPDFJSONmajorpdfversion": {"I": 1},
                "/CPDFJSONminorpdfversion": {"I": 7},
            },
        ],
        [
            0,
            {
                "/Root": 9,
                "/ID": ["prism-sample-id1", "prism-sample-id2"],
                "/Size": {"I": 6},
            },
        ],
        [
            5,
            {
                "/Type": {"N": "/Font"},
                "/Subtype": {"N": "/Type1"},
                "/BaseFont": {"N": "/Helvetica"},
                "/Encoding": {"N": "/WinAnsiEncoding"},
            },
        ],
        [
            6,
            {
                "S": [
                    {},
                    [
                        ["q"],
                        ["BT"],
                        [
                            {"F": 1.0},
                            {"F": 0.0},
                            {"F": 0.0},
                            {"F": 1.0},
                            {"F": 15.0},
                            {"F": 140.0},
                            "Tm",
                        ],
                        ["/helv", {"F": 11.0}, "Tf"],
                        [["Prism sample"], "TJ"],
                        ["ET"],
                        ["Q"],
                    ],
                ]
            },
        ],
        [7, {"/Type": {"N": "/Pages"}, "/Kids": [8], "/Count": {"I": 1}}],
        [
            8,
            {
                "/Type": {"N": "/Page"},
                "/Parent": 7,
                "/Resources": {"/Font": {"/helv": 5}},
                "/MediaBox": [{"I": 0}, {"I": 0}, {"I": 200}, {"I": 200}],
                "/Rotate": {"I": 0},
                "/Contents": [6],
            },
        ],
        [9, {"/Type": {"N": "/Catalog"}, "/Pages": 7}],
    ]
    Path("sample.json").write_text(json.dumps(page), encoding="utf-8")


# Define MIME types explicitly so the runner's system MIME table doesn't affect tests.
FORMATS = {
    "bmp-to-pdf": ("sample.bmp", "image/bmp"),
    "cbz-to-pdf": ("sample.cbz", "application/vnd.comicbook+zip"),
    "csv-to-pdf": ("sample.csv", "text/csv"),
    "email-to-pdf": ("sample.eml", "message/rfc822"),
    "epub-to-pdf": ("sample.epub", "application/epub+zip"),
    "excel-to-pdf": (
        "sample.xlsx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    ),
    "fb2-to-pdf": ("sample.fb2", "application/x-fictionbook+xml"),
    "heic-to-pdf": ("sample.heic", "image/heic"),
    "image-to-pdf": ("sample.png", "image/png"),
    "jpg-to-pdf": ("sample.jpg", "image/jpeg"),
    "json-to-pdf": ("sample.json", "application/json"),
    "markdown-to-pdf": ("sample.md", "text/markdown"),
    "mobi-to-pdf": ("sample.mobi", "application/x-mobipocket-ebook"),
    "odg-to-pdf": ("sample.odg", "application/vnd.oasis.opendocument.graphics"),
    "odp-to-pdf": ("sample.odp", "application/vnd.oasis.opendocument.presentation"),
    "ods-to-pdf": ("sample.ods", "application/vnd.oasis.opendocument.spreadsheet"),
    "odt-to-pdf": ("sample.odt", "application/vnd.oasis.opendocument.text"),
    "pages-to-pdf": ("sample.pages", "application/vnd.apple.pages"),
    "png-to-pdf": ("sample.png", "image/png"),
    "powerpoint-to-pdf": (
        "sample.pptx",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    ),
    "psd-to-pdf": ("sample.psd", "image/vnd.adobe.photoshop"),
    "pub-to-pdf": ("sample.pub", "application/x-mspublisher"),
    "rtf-to-pdf": ("sample.rtf", "application/rtf"),
    "svg-to-pdf": ("sample.svg", "image/svg+xml"),
    "tiff-to-pdf": ("sample.tiff", "image/tiff"),
    "txt-to-pdf": ("sample.txt", "text/plain"),
    "vsd-to-pdf": ("sample.vsdx", "application/vnd.ms-visio.drawing"),
    "webp-to-pdf": ("sample.webp", "image/webp"),
    "word-to-pdf": (
        "sample.docx",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    ),
    "wpd-to-pdf": ("sample.wpd", "application/vnd.wordperfect"),
    "wps-to-pdf": ("words.wps", "application/vnd.ms-works"),
    "xml-to-pdf": ("sample.xml", "application/xml"),
    "xps-to-pdf": ("sample.xps", "application/vnd.ms-xpsdocument"),
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", nargs="?", type=Path, default=Path("fixtures.json"))
    target = parser.parse_args().output.resolve()
    with TemporaryDirectory() as tmp, chdir(tmp):
        with ThreadPoolExecutor(max_workers=5) as pool:
            downloads = list(pool.submit(download, n) for n in SAMPLES)
            make_samples()
            for task in downloads:
                task.result()
        payload = {}
        for route, (name, mime) in FORMATS.items():
            raw = Path(name).read_bytes()
            if not raw:
                raise ValueError(f"Empty sample: {name}")
            payload[route] = {
                "name": name,
                "mime": mime,
                "base64": base64.b64encode(raw).decode("ascii"),
            }
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(json.dumps(payload), encoding="utf-8")
    print(f"Generated {len(payload)} conversion samples")


if __name__ == "__main__":
    main()
