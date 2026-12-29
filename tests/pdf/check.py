"""Reopen test downloads on the host. Keep raw samples out of job logs."""
import json, base64, io, zipfile, sys, pathlib, re, collections
import pymupdf as pdf
from PIL import Image

def check(data, key):
    assert data
    if data.startswith(b"%PDF-"):
        with pdf.open(stream=data, filetype="pdf") as doc:
            if key in ("unlock-pdf","remove-restrictions"):
                assert not doc.needs_pass and len(doc)==3
                assert "Prism second sample 1" in doc[0].get_text()
            if key in ("protect-pdf", "change-permissions"):
                assert doc.needs_pass and doc.authenticate("testUser")
                assert len(doc) == 3 and "Prism sample 1" in doc[0].get_text()
            elif doc.needs_pass:
                raise ValueError("Unexpected password prompt")
            assert doc.page_count > 0
            for page in doc:
                page.get_pixmap(matrix=pdf.Matrix(0.25, 0.25))
            if key in ("wps-to-pdf","wpd-to-pdf","pub-to-pdf"):
                text=" ".join(page.get_text() for page in doc)
                assert {"wps-to-pdf":"Second paragraph","wpd-to-pdf":"Header Type A but changed","pub-to-pdf":"Русский текст"}[key] in text
            if key=="vsd-to-pdf":
                assert len(doc[0].get_drawings()) >= 5
            if key in {n+"-to-pdf" for n in ("word","excel","powerpoint","odt","ods","odp","odg","rtf")}:
                assert "Prism" in "".join(p.get_text() for p in doc)
            if key=="merge-pdf":
                assert len(doc)==6
            if key=="form-filler":
                assert len(doc)==3
                assert any(w.field_name=="PrismField" and w.field_value=="Prism filled"
                           for w in doc[0].widgets()), "Edited form value missing"
            if key=="edit-pdf-text":
                assert "ALPHA" in doc[0].get_text()
            if key=="crop-pdf":
                assert len(doc)==3 and all(p.rect.width<259 and p.rect.height<335 for p in doc)
            if key=="edit-pdf":
                assert any(a.type[1]=="Square" for page in doc for a in page.annots())
            if key=="sign-pdf":
                assert len([x for x in doc[0].get_xobjects() if x[1].startswith("FlatAnnot-")])>=2
            if key=="add-stamps":
                assert any(a.type[1]=="Stamp" for page in doc for a in page.annots()) or len(doc[0].get_images())>1
            if key=="pdf-workflow":
                assert "Prism sample 3" in doc[0].get_text()
            if key=="digital-sign-pdf":
                assert b"/ByteRange" in data
            return "PDF reopened"
    if data.startswith(b"PK"):
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            assert z.namelist() and z.testzip() is None
            if key in ("pdf-to-tiff","pdf-to-bmp"):
                assert len(z.namelist())==3
                for idx,path in enumerate(sorted(z.namelist())):
                    with Image.open(io.BytesIO(z.read(path))) as im:
                        im.load()
                        assert im.format == key.split("-")[-1].upper()
                        if idx!=1:
                            lo,hi=im.convert("L").getextrema()
                            assert lo<128 and hi>240
            for f in z.namelist():
                if f.lower().endswith(".pdf"):
                    check(z.read(f),key)
        return "Archive checked"
    if key in {"pdf-to-csv","pdf-to-markdown","page-dimensions","ocr-pdf","prepare-pdf-for-ai"}:
        text = data.decode("utf-8-sig")
        if key == "ocr-pdf":
            assert "Prism sample 1" in text and "Prism sample 3" in text
        if key == "pdf-to-csv":
            assert "Apple,12" in text and "Orange,37" in text
        if key == "pdf-to-markdown":
            assert "Prism sample 3" in text and "|Apple|12|" in text
        if key == "page-dimensions":
            assert text.count("260.00,336.00") == 3
        if key == "prepare-pdf-for-ai":
            chunks = json.loads(text)
            assert "Prism sample 1" in chunks[0]["text"]
            assert chunks[0]["metadata"]["total_pages"] == 3
        return "Text checked"
    if key=="pdf-to-text":
        assert b"Prism sample" in data
        return "Text checked"
    return "Output captured"

parts=collections.defaultdict(dict)
opened=set()
results={}
for line in pathlib.Path(sys.argv[1]).read_text(errors="replace").splitlines():
    m=re.search(r"QA!(open|result|bytes|error) (\S+) (.+)", line)
    if not m: continue
    action,k,payload=m.groups()
    obj=json.loads(payload)
    if action=="open": opened.add(k)
    if action=="bytes": parts[k][obj[0]]=obj[1]
    if action=="result":
        result=obj["status"]
        if result=="pass":
            if k in parts:
                try:
                    data=base64.b64decode("".join(v for _,v in sorted(parts[k].items())),validate=True)
                    assert len(data)==obj.get("bytes",len(data))
                    result=check(data,k)
                except Exception as error:
                    print("Recheck",k,str(error)[:90])
                    result="Check failed"
            elif obj.get("magic"):
                result="Output captured"
            else:
                result="On screen"
        results[k]=result
        print("QA!checked",k,json.dumps(result))
print("Opened",len(opened),"tools.",dict(collections.Counter(results.values())))
if len(sys.argv)==2:
    assert len(opened)==125, "Missing tools"
    assert all(results.get(k+"-to-pdf")=="PDF reopened" for k in ("pub","vsd","wpd","wps"))
else:
    assert opened==set(sys.argv[2].split(",")), "Not all tools opened"
    for key in opened & {"wpd-to-pdf","wps-to-pdf","pub-to-pdf","vsd-to-pdf"}:
        assert results.get(key)=="PDF reopened", key
if len(sys.argv) > 2:
    assert set(results) == opened
    for key, status in results.items():
        if key == "timestamp-pdf":
            assert status == "notice"
        elif key == "markdown-to-pdf":
            assert "QA!print markdown-to-pdf true" in pathlib.Path(sys.argv[1]).read_text()
        else:
            assert status in ("PDF reopened","Archive checked","Text checked","On screen"), (key,status)
assert not any(status in ("Check failed","fail","timeout","running") for status in results.values())
