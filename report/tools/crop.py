# Auto-crop page background around centred cards (sign-in, tracking, error pages) and fix tall shots.
from PIL import Image, ImageChops
import sys, os
os.makedirs('shots/c', exist_ok=True)
for f in sorted(os.listdir('shots')):
    if not f.endswith('.jpg'): continue
    im = Image.open('shots/'+f).convert('RGB')
    key = f[:2]
    if key in ('01','02','03','20','21','22','23','30','31','32','33'):
        bg = Image.new('RGB', im.size, im.getpixel((5, im.size[1]-5)))
        diff = ImageChops.difference(im, bg).convert('L').point(lambda v: 255 if v > 18 else 0)
        box = diff.getbbox()
        if box:
            pad = 30
            box = (max(0, box[0]-pad), max(0, box[1]-pad), min(im.size[0], box[2]+pad), min(im.size[1], box[3]+pad))
            im = im.crop(box)
    im.save('shots/c/'+f, quality=90)
    print(f, im.size)
