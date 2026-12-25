"""Build an unsigned, reproducible Samsung Tizen widget with an optional HTTPS portal preset."""
from pathlib import Path
from urllib.parse import urlsplit
import argparse, json, zipfile, hashlib, re, sys

ROOT = Path(__file__).resolve().parent
sys.path.insert(0,str(ROOT/'tests'))
from package_check import check, bundle

def build(path, preset):
    if preset:
        url=urlsplit(preset)
        if url.scheme!='https' or not url.hostname or url.username is not None or url.password is not None or url.query or url.fragment:
            raise ValueError('Use an HTTPS portal only. Credentials and query strings are not allowed.')
        if re.search(r'([a-f0-9]{2}[:-]){5}[a-f0-9]{2}',preset,re.I):
            raise ValueError('MAC presets are not supported')
    files=bundle(ROOT/'app')
    allow={'app.js','mix.js','player.js','portal.js','style.css','player.css','icon.png',
           'defaults.js','cinema.webp','topics.webp','index.html','config.xml'}
    if set(files)!=allow:
        raise ValueError('Check for missing files or unexpected files in app/')
    files['defaults.js']=('window.IndiDefaultPortal = '+json.dumps(preset)+';\n').encode()
    check(files)
    with zipfile.ZipFile(path,'x') as archive:
        for name in sorted(files):
            meta=zipfile.ZipInfo(name,date_time=(2020,1,1,0,0,0))
            meta.external_attr=0o100644 << 16
            archive.writestr(meta,files[name],compress_type=zipfile.ZIP_DEFLATED,compresslevel=9)
    packaged=bundle(path)
    if packaged!=files:
        raise ValueError('Unexpected packaged content')
    print('Indi TV',check(packaged),path.name,path.stat().st_size,'bytes',hashlib.sha256(path.read_bytes()).hexdigest())

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output',type=Path)
    parser.add_argument('--portal',default='')
    opts=parser.parse_args()
    build(opts.output,opts.portal)
