from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import subprocess, re, sys, zipfile
from xml.etree import ElementTree as ET
from hashlib import sha1
MAV='https://repo.maven.apache.org/maven2/'
GOO='https://dl.google.com/dl/android/maven2/'
def grab(dep):
    grp,art,ver,typ=dep
    f=art+'-'+ver+'.'+typ
    dest=Path('deps' if typ!='pom' else 'poms')/f
    dest.parent.mkdir(exist_ok=True)
    url=(GOO if grp.startswith('androidx.') else MAV)+grp.replace('.','/')+'/'+art+'/'+ver+'/'+f
    def run(*args):
        return subprocess.run(['curl','--fail','--silent','--show-error','--retry','2','--max-time','200',*args],check=True,stdout=subprocess.PIPE).stdout.decode()
    if not dest.exists():
        if 'size' in sys.argv and typ!='pom':
            results=run('-I',url)
            print(f,re.findall('content-length: (.*)',results,re.I))
            return
        partial=dest.with_suffix('.part'+dest.suffix)
        run('-o',str(partial),url)
        if typ!='pom':
            expected=run(url+'.sha1').split()[0].lower()
            if sha1(partial.read_bytes()).hexdigest()!=expected:
                raise ValueError(f"Checksum mismatch for {f}")
        partial.rename(dest)
        print(f,dest.stat().st_size,flush=True)
    if typ=='aar':
        Path(str(dest)+'.jar').write_bytes(zipfile.ZipFile(dest).read('classes.jar'))
    if typ=='pom':
        xml=ET.parse(dest).getroot()
        def get(x,name,d=''):
            return x.findtext('{*}'+name,d)
        return {(get(x,'groupId'),get(x,'artifactId'),get(x,'version'),get(x,'type','jar')) for x in xml.findall('{*}dependencies/{*}dependency') if get(x,'scope','compile') in ('compile','runtime') and get(x,'optional','false')=='false'}
rb='4.16.1'
deps={('org.robolectric','robolectric',rb,'jar'),('junit','junit','4.13.2','jar'),('org.hamcrest','hamcrest-core','1.3','jar'),('org.robolectric','android-all-instrumented','16-robolectric-13921718-i7','jar')}
with ThreadPoolExecutor(8) as th:
    collected=set()
    while todo:={d[:3]+('pom',) for d in deps if d[0]=='org.robolectric' and d[1] not in ['android-all-instrumented','nativeruntime-dist-compat']} - collected:
        collected.update(todo)
        for i in th.map(grab,todo):deps.update(i)
    deps.update({('org.ow2.asm','asm-tree','9.8','jar'),('org.ow2.asm','asm-util','9.8','jar'),('org.ow2.asm','asm-analysis','9.8','jar'),('com.google.guava','failureaccess','1.0.3','jar')})
    if 'get' in sys.argv: list(th.map(grab,sorted(deps)))
