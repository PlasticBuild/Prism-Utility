import pymupdf as f,base64,json
from pathlib import Path
doc=f.open()
for pn in range(3):
 p=doc.new_page(width=260,height=336)
 if pn==1:
  p.draw_rect(f.Rect(50,50,100,100),color=(1,1,1),fill=(1,1,1))
  continue
 p.insert_text((18,32),f'Prism sample {pn+1}',fontsize=18)
 for j in range(3):
  p.draw_rect(f.Rect(20,50+j*25,220,75+j*25))
  for k in [0,1]:
   p.draw_rect(f.Rect(20+k*100,50+j*25,120+k*100,75+j*25))
   p.insert_text((25+k*100,66+j*25),['Item','Count','Apple','12','Orange','37'][2*j+k],fontsize=10)
 if pn==0:
  p.add_text_annot((15,225),'Prism sample comment')
  w=f.Widget();w.field_type=f.PDF_WIDGET_TYPE_TEXT;w.field_name='PrismField';w.rect=f.Rect(30,180,185,205);w.field_value='hello';p.add_widget(w)
  pix=f.Pixmap(f.csRGB,f.IRect(0,0,80,80));pix.clear_with(60);p.insert_image(f.Rect(30,240,110,320),pixmap=pix)
doc.set_toc([[1,'Heading one',1],[1,'Heading two',3]])
doc.set_metadata({'title':'Prism QA','author':'Example'})
doc.embfile_add('sample.txt',b'prism data',filename='sample.txt')
def pdf(doc,**kwargs):return base64.b64encode(doc.tobytes(garbage=4,deflate=True,**kwargs)).decode()
sm=f.open()
for j in range(3):
 p=sm.new_page(width=260,height=336);p.insert_text((18,30),f'Prism second sample {j+1}')
d={'main':pdf(doc),'other':pdf(sm)}
# Test password input only on a disposable document created for this run.
d['known']=pdf(sm, encryption=f.PDF_ENCRYPT_AES_256, user_pw="prism-sample",owner_pw="prism-sample")
small=f.open()
for n in range(3):
 page=small.new_page(width=100,height=96)
 page.insert_text((10,32),f"Prism {n+1}")
d['small']=pdf(small)
Path('fixtures.json').write_text(json.dumps(d))
