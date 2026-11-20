"""往界面字符串资源里同时加中、英两份：python3 tools/add_strings.py strings.json
json 格式：{"键": ["中文", "English"]}。已有的键会报错，免得两边不一致。"""
import json, re, sys, os
root = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'app', 'src', 'main', 'res')
data = json.load(open(sys.argv[1], encoding='utf-8'))
def esc(v):
    v = v.replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;')
    v = v.replace("'", "\\'").replace('"', '\\"')
    if v.startswith('@') or v.startswith('?'): v = '\\' + v
    return v
for folder, idx in (('values-zh', 0), ('values', 1)):
    p = os.path.join(root, folder, 'strings.xml'); s = open(p, encoding='utf-8').read()
    for k in data:
        if f'name="{k}"' in s: raise SystemExit(f'{folder} 已有 {k}')
    block = ''.join(f'    <string name="{k}">{esc(v[idx])}</string>\n' for k, v in data.items())
    i = s.rindex('</resources>')
    open(p, 'w', encoding='utf-8').write(s[:i] + block + s[i:])
print(len(data), 'strings')
