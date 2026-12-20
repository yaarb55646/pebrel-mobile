"""Collect resolved Go module notices and native hashes; fail on missing license."""
from pathlib import Path
import hashlib
import json
import os
import subprocess
import zipfile

root = Path(__file__).resolve().parent
output = root.parent / 'android/tailnet/assets/licenses/Tailscale'
output.mkdir(parents=True, exist_ok=True)
environment = dict(os.environ, GOOS='android', GOARCH='arm64', CGO_ENABLED='1')
raw = subprocess.check_output(['go', 'list', '-deps', '-json', '.', 'golang.org/x/mobile/bind'],
                              cwd=root, env=environment, text=True, encoding='utf-8')
decoder = json.JSONDecoder()
modules = []
seen = set()
while raw.strip():
    value, end = decoder.raw_decode(raw.lstrip())
    raw = raw.lstrip()[end:]
    value = value.get('Module')
    if not value or value.get('Main') or value['Path'] in seen:
        continue
    seen.add(value['Path'])
    directory = Path(value['Dir']) if value.get('Dir') else None
    if directory is None or not directory.is_dir():
        raise ValueError(f"Unresolved module: {value['Path']}")
    texts = [p for p in directory.iterdir() if p.is_file() and p.suffix not in {'.go', '.py', '.c', '.h'} and
             (p.name.lower().startswith(('license', 'copying', 'notice')) or p.name == 'PATENTS')]
    if not any(p.name.lower().startswith(('license', 'copying')) for p in texts):
        # Some Go submodules share the license in their downloaded parent module.
        raise ValueError(f"Missing license for {value['Path']}")
    label = value['Path'].replace('/', '_') + '@' + value['Version']
    records = []
    for file in sorted(texts):
        data = file.read_bytes()
        destination = output / label / file.name
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_bytes(data)
        records.append({'path': str(destination.relative_to(output)).replace('\\', '/'),
                        'sha256': hashlib.sha256(data).hexdigest()})
    modules.append({'module': value['Path'], 'version': value['Version'], 'notices': records})
goroot = Path(subprocess.check_output(['go', 'env', 'GOROOT'], text=True, encoding='utf-8').strip())
(output / 'Go-LICENSE.txt').write_bytes((goroot / 'LICENSE').read_bytes())
with zipfile.ZipFile(root.parent / 'android/tailnet/pebrel-tailnet.aar') as aar:
    libraries = {name: hashlib.sha256(aar.read(name)).hexdigest() for name in aar.namelist() if name.endswith('.so')}
manifest = {'tailscale': 'v1.104.5', 'libraries': libraries, 'modules': modules}
(output / 'BUILD.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding='utf-8')
print(f'Collected {len(modules)} resolved-module licenses and {len(libraries)} native library hashes')
