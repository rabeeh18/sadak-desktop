import re, html, json, subprocess, shutil, textwrap
from pypdf import PdfReader, PdfWriter
B = 'build/'; S = 'src/'
shutil.copy(S + 'report.css', B + 'report.css')
shutil.copy(S + 'cover.html', B + 'cover.html')

def node(*a): subprocess.run(['node', 'tools/print.mjs', *a], check=True)

# ---------------------------------------------------------------- body with snippets and anchors
body = open(S + 'body.html', encoding='utf8').read()
body = re.sub(r'\{\{snip:(\w+)\}\}', lambda m: html.escape(textwrap.dedent(open(S + 'snip/' + m.group(1) + '.txt', encoding='utf8').read()).strip('\n'), quote=False), body)
body = re.sub(r'<div class="num">CHAPTER (\d)</div><h1>', r'<div class="num">CHAPTER \1</div><h1 id="ch-\1">', body)
body = re.sub(r'<h2 data-toc="([\d.]+)">', lambda m: f'<h2 data-toc="{m.group(1)}" id="s-{m.group(1)}">', body)
body = body.replace('<h1 data-toc="ref">', '<h1 data-toc="ref" id="refs">')
body = body.replace('<section class="chapter" style="break-before:auto">', '<section class="chapter">')

# TOC entries: (kind, title, search key, anchor)
entries = []
for m in re.finditer(r'(?:<div class="num">(CHAPTER (\d))</div><h1 id="ch-\d">([^<]+)</h1>)|(?:<h2 data-toc="([\d.]+)" id="s-[\d.]+">([^<]+)</h2>)|(?:<h1 data-toc="ref" id="refs">(References)</h1>)', body):
    if m.group(1): entries.append(('ch', m.group(1) + ': ' + m.group(3), m.group(1), 'ch-' + m.group(2)))
    elif m.group(4): t = html.unescape(m.group(5)); entries.append(('sec', t, t, 's-' + m.group(4)))
    else: entries.append(('ch', 'References', 'References', 'refs'))

front = open(S + 'front.html', encoding='utf8').read()
front_style = re.search(r'<style>(.*?)</style>', front, re.S).group(1)
front_body = re.search(r'<body>(.*?)</body>', front, re.S).group(1)
body_inner = re.search(r'<body>(.*?)</body>', body, re.S).group(1)

def toc(pages):
    rows = []
    for i, (k, t, _, a) in enumerate(entries):
        rows.append(f'<tr class="{k}"><td class="t"><a href="#{a}" class="dots"><span>{html.escape(t)}</span><span class="f"></span></a></td>'
                    f'<td class="n"><a href="#{a}">{pages.get(i, "")}</a></td></tr>')
    return '<table class="toc">' + ''.join(rows) + '</table>'

def write_doc(pages):
    doc = ('<!doctype html><html lang="en"><head><meta charset="utf-8"><title>Sadak: Fleet Operations Control Tower</title>'
           '<link rel="stylesheet" href="report.css"><style>' + front_style +
           '.toc a { color: inherit; } </style></head><body>' + front_body.replace('{{TOC}}', toc(pages)) + body_inner + '</body></html>')
    open(B + 'report.html', 'w', encoding='utf8').write(doc)

norm = lambda s: re.sub(r'\s+', ' ', (s or '').replace('’', "'"))

def locate():
    texts = [norm(p.extract_text()) for p in PdfReader(B + 'report.pdf').pages]
    nf = next(i for i, t in enumerate(texts) if 'Every day a regional delivery company' in t)
    pages = {}; cur = nf
    for i, (k, t, key, _) in enumerate(entries):
        key = norm(key); found = None
        for pi in range(cur, len(texts)):
            hit = key in texts[pi] if k == 'sec' else key.upper() in texts[pi].upper()
            if k == 'ch' and key == 'References': hit = hit and pi >= len(texts) - 3
            if hit: found = pi; break
        if found is None: print('NOT FOUND', key); found = cur
        pages[i] = found - nf + 1; cur = found
    return nf, len(texts), pages

write_doc({i: '00' for i in range(len(entries))})
node(B + 'cover.html', B + 'cover.pdf', B + 'report.html', B + 'report.pdf')
nf, total, pages = locate()
write_doc(pages)
node(B + 'report.html', B + 'report.pdf')
nf2, total, pages2 = locate()
assert nf2 == nf and pages2 == pages, 'page numbers moved between passes'
print(json.dumps({entries[i][1]: p for i, p in pages.items()}, indent=0))

# ---------------------------------------------------------------- border and page numbers
def roman(n):
    r = ''
    for a, s in [(10, 'x'), (9, 'ix'), (5, 'v'), (4, 'iv'), (1, 'i')]:
        while n >= a: r += s; n -= a
    return r
labels = [''] + [roman(i + 1) for i in range(nf)] + [str(i + 1) for i in range(total - nf)]
pg = ''.join(f'<div class="pg"><div class="fr"></div><div class="no">{l}</div></div>' for l in labels)
open(B + 'overlay.html', 'w', encoding='utf8').write('''<!doctype html><html><head><meta charset="utf-8"><style>@page{size:A4;margin:0}body{margin:0}
.pg{width:210mm;height:297mm;position:relative;break-after:page;overflow:hidden}
.fr{position:absolute;left:12mm;top:12mm;right:12mm;bottom:12mm;border:1.2pt solid #000}
.no{position:absolute;left:0;right:0;bottom:16mm;text-align:center;font:11pt "Times New Roman",serif}</style></head><body>''' + pg + '</body></html>')
node(B + 'overlay.html', B + 'overlay.pdf')

# ---------------------------------------------------------------- assemble: keeps Chrome's internal links
out = PdfWriter(clone_from=B + 'report.pdf')
out.insert_page(PdfReader(B + 'cover.pdf').pages[0], 0)
ov = PdfReader(B + 'overlay.pdf')
for i, page in enumerate(out.pages):
    page.merge_page(ov.pages[i])

# Bookmarks for the PDF sidebar (writer page index = 1 cover + report index)
out.add_outline_item('Cover', 0)
out.add_outline_item('Abstract', 1)
out.add_outline_item('Table of Contents', 2)
parent = None
for i, (k, t, _, _) in enumerate(entries):
    idx = 1 + nf + pages[i] - 1
    if k == 'ch':
        parent = out.add_outline_item(t, idx)
    else:
        out.add_outline_item(t, idx, parent=parent)
out.page_mode = '/UseOutlines'
out.add_metadata({'/Title': 'Sadak: Fleet Operations Control Tower', '/Subject': 'UCS553 Enterprise Web Application, Mini Project Report',
                  '/Author': '', '/Creator': '', '/Producer': ''})
out.write('Sadak_Project_Report.pdf')
print('pages', len(out.pages), 'front', nf)
