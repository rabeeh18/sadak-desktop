import sys, glob
from PIL import Image, ImageDraw
files = sys.argv[2:]
W=640; cols=4
thumbs=[]
for f in files:
    im=Image.open(f); im.thumbnail((W, 900)); thumbs.append((f,im))
rows=(len(thumbs)+cols-1)//cols
H=max(t.size[1] for _,t in thumbs)+20
sheet=Image.new('RGB',(W*cols,H*rows),'white'); d=ImageDraw.Draw(sheet)
for i,(f,t) in enumerate(thumbs):
    x=(i%cols)*W; y=(i//cols)*H; sheet.paste(t,(x,y+20)); d.text((x+4,y+4),f.split('/')[-1],fill='red')
sheet.save(sys.argv[1])
