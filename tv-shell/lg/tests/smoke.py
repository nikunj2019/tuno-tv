"""Run an isolated TV remote smoke test with the sibling Android fixture, never a live account."""
import functools, os, shutil, subprocess, sys, tempfile, threading, time, io, tarfile
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.request import urlopen, Request
from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parents[1]
class Assets(SimpleHTTPRequestHandler):
    def log_message(self, *a):
        pass

TV = """
// Exercise the shipped webOSTV.js bridge with synthetic OS callbacks.
window.PalmServiceBridge=class {
  call(uri,body){
    if(uri!=='luna://com.inditv.player.service/request')throw Error('Unexpected route');
    const request=JSON.parse(body);
    window.fixture(request.url,request.headers).then(text=>{
      if(!this.cancelled)this.onservicecallback(JSON.stringify({returnValue:true,text,status:200}));
    },()=>this.onservicecallback(JSON.stringify({returnValue:false,status:500,code:'network'})));
  }
  cancel(){this.cancelled=true;}
};
"""
def exercise(folder,out,work):
    def fixture(url,headers):
        assert url.startswith("https://provider.invalid/stalker_portal/")
        if (work/'fallback').exists() and 'type=series' in url:
            return '<html>Unavailable</html>'
        request = Request(url.replace("https://provider.invalid","http://127.0.0.1:18764"),headers=headers)
        with urlopen(request,timeout=8) as resp:
            data=resp.read().decode()
            if (work/'fallback').exists():
                data=data.replace("HINDI MOVIES | LATEST","HINDI TV SHOWS")
            return data.replace("http://127.0.0.1:18764","http://indi-fixture.test:18764")
    srv=ThreadingHTTPServer(('127.0.0.1',0),functools.partial(Assets,directory=str(folder)))
    threading.Thread(target=srv.serve_forever,daemon=True).start()
    with sync_playwright() as pw:
        browser=pw.chromium.launch(executable_path=os.environ.get("CHROME",shutil.which("chromium")),args=[
            "--no-sandbox","--no-proxy-server","--autoplay-policy=no-user-gesture-required","--disable-background-networking",
            "--host-resolver-rules=MAP indi-fixture.test 127.0.0.1, MAP * ~NOTFOUND, EXCLUDE localhost, EXCLUDE 127.0.0.1"])
        pg=browser.new_page(viewport={'width':1920,'height':1080})
        errors=[]
        pg.on("pageerror",lambda e:errors.append(str(e)))
        pg.set_default_timeout(7000)
        pg.add_init_script(TV)
        pg.expose_function("fixture",fixture)
        pg.route("http://indi-fixture.test:18764/**",lambda r: r.fulfill(response=pg.request.get(r.request.url.replace("indi-fixture.test","127.0.0.1"),headers={"Range":r.request.headers.get("range","")})))
        pg.goto("http://127.0.0.1:%d/index.html"%srv.server_port)
        def snap(name):
            pg.wait_for_timeout(230)
            if out:pg.screenshot(path=str(out/(name+'.jpg')),quality=85)
            assert not errors,errors
        def check():
            assert pg.locator(".focus").count()==1
            assert pg.evaluate('''()=>[...document.querySelectorAll(".card:not(.filler),.foot,nav button,.side button,.episode")].every(e=>{
              const r=e.getBoundingClientRect();return r.bottom<=innerHeight+1&&r.right<=innerWidth+1})'''),"content clipped"
        def key(*keys):
            for k in keys:
                if k=='Escape':
                    pg.evaluate('''()=>{for(const event of ['keydown','keyup'])document.dispatchEvent(new KeyboardEvent(event,{keyCode:461,which:461,bubbles:true}))}''')
                else:
                    pg.keyboard.press(k)
                pg.wait_for_timeout(35)
        def nav(text):
            pg.locator('nav button').filter(has_text=text).first.click()
        def wait(sel):
            pg.wait_for_selector(sel)
        try:
            wait('#mac.focus')
            assert not pg.locator('#mac').input_value()
            snap('01-signin')
            pg.locator('#url').fill("https://provider.invalid/stalker_portal/c")
            pg.locator('#mac').fill('020000000001')
            key("Enter","Enter")
            wait(".home .poster img")
            snap('02-home');check()
            key('ArrowDown','ArrowRight','ArrowDown','Enter')
            wait('.details')
            snap('03-title')
            key("ArrowRight","Enter")
            assert 'In My list' in pg.locator('.details').inner_text()
            key('Escape')
            pg.locator('.chip').filter(has_text="KIDS MOVIES").click()
            wait('.card[data-z="g2"][data-x="7"]')
            snap('04-kids');check()
            key('ArrowDown','ArrowDown','ArrowDown')
            wait('.card.focus')
            assert '9–32' in pg.locator('.sectionTitle').inner_text()
            key('Escape')
            nav('Live TV');key('ArrowDown','ArrowRight')
            wait('.wide.focus')
            snap('05-live');check()
            key('Enter')
            wait('#indi-player')
            pg.wait_for_function("document.querySelector('video').currentTime>0")
            key('Escape')
            nav('Guide')
            wait('.guideItem')
            snap('06-guide');check()
            key('ArrowRight','Enter')
            wait('.details .guideItem')
            snap('07-epg')
            key('Escape')
            nav('Movies')
            wait('.poster')
            snap('08-movies');check()
            key('ArrowRight','Enter')
            wait('.details')
            key('Enter')
            wait('#indi-player')
            pg.wait_for_function("document.querySelector('video').currentTime>0")
            key('ArrowRight')
            pg.wait_for_function("document.querySelector('video').currentTime>9")
            snap('09-seek')
            key('Escape')
            assert 'Resume' in pg.locator('.details').inner_text()
            key('Escape')
            nav('Series')
            wait('.poster img')
            key('ArrowRight','Enter')
            wait('.episode')
            snap('10-series');check()
            key('ArrowDown','ArrowDown','Enter')
            pg.wait_for_function("document.querySelector('video')&&document.querySelector('video').currentTime>0")
            key('ArrowRight')
            pg.wait_for_function("document.querySelector('video').currentTime>9")
            key('Escape')
            nav('Home')
            assert 'Continue watching' in pg.locator('.home').inner_text()
            assert 'Across the Salt' in pg.locator('[data-z="r1"]').first.inner_text()
            key('Escape')
            nav('Search')
            key('Enter')
            pg.keyboard.type('India')
            key('Enter')
            wait('.searchResults .card img')
            snap('11-search');check()
            key('ArrowRight','Enter')
            wait('.resultsGrid .card img')
            check()
            key('ArrowRight','Enter')
            wait('.resultsGrid .card img')
            check()
            nav('Settings')
            key('Enter')
            wait('.visibility')
            key('ArrowDown','Enter')
            assert 'Hidden' in pg.locator('.visibility').first.inner_text()
            snap('12-groups');check()
            nav('Home')
            assert not pg.locator('.chip').filter(has_text='HINDI NEWS').count()
            nav('Sports Mix')
            key('ArrowRight','Enter')
            wait('.pick .wide')
            key('ArrowRight','Enter','ArrowRight','Enter','ArrowRight','Enter','ArrowRight','Enter')
            assert 'Watch & switch (4)' in pg.locator('.wall').inner_text()
            key('Enter')
            wait('#indi-player')
            pg.wait_for_function("document.querySelector('video').currentTime>0")
            for slot in [2,3,4,1]:
                key('ArrowUp')
                pg.wait_for_function("n=>document.querySelector('.ip-subtitle')?.textContent?.includes(n+' / 4')",arg=slot)
                assert pg.locator('video').count()==1
            pg.wait_for_function("document.querySelector('video').currentTime>0")
            snap('13-mix')
            key('Escape')
            (work/'fallback').touch()
            pg.reload()
            wait('.home .poster')
            assert not pg.locator('.chip').filter(has_text='HINDI NEWS').count()
            nav('Series')
            wait('.side .active')
            assert 'HINDI TV SHOWS' in pg.locator('.side .active').inner_text()
            nav('My list')
            key('ArrowRight','Enter')
            wait('.poster img')
            nav('Settings')
            key('ArrowDown','ArrowDown','ArrowDown','ArrowDown','Enter','ArrowRight','Enter')
            wait('#mac.focus')
            assert pg.evaluate("localStorage.length") == 0
            (work/'reject').touch()
            pg.locator('#url').fill("https://provider.invalid/stalker_portal/c")
            pg.locator('#mac').fill('020000000001')
            key("Enter","Enter")
            wait('.status')
            assert pg.evaluate('localStorage.length')==0
            assert not errors,errors
            print("PASS 13 TV screens, fixture login, browsing, remote actions, playback, seeking, 4 quick-switch channels, storage and logout")
        except Exception:
            print("FAILED",errors,pg.locator('.focus').all_text_contents()[:1],pg.locator('#notice').inner_text())
            if out:pg.screenshot(path=str(out/'failure.jpg'))
            raise
        finally:
            pg.unroute_all(behavior='ignoreErrors')
            browser.close()
            srv.shutdown()

if __name__=='__main__':
    out=Path(os.environ['INDI_QA']) if 'INDI_QA' in os.environ else None
    if out:out.mkdir(exist_ok=True,parents=True)
    with tempfile.TemporaryDirectory() as tmp:
        work=Path(tmp)
        (work/'kids-grid').touch()
        proc=subprocess.Popen([sys.executable,str(ROOT.parent/'android/indi/fixture.py')],cwd=tmp,stderr=subprocess.DEVNULL)
        try:
            folder=ROOT/'app'
            if sys.argv[1:]:
                folder=work/'app'
                folder.mkdir()
                data=subprocess.check_output(['ar','p',sys.argv[1],'data.tar.gz'])
                with tarfile.open(fileobj=io.BytesIO(data),mode='r:gz') as archive:
                    for member in archive:
                        prefix='usr/palm/applications/com.inditv.player/'
                        if member.isfile() and member.name.startswith(prefix):
                            name=member.name[len(prefix):]
                            assert Path(name).name==name
                            (folder/name).write_bytes(archive.extractfile(member).read())
                assert (folder/'appinfo.json').is_file()
            time.sleep(.3)
            assert proc.poll() is None,'fixture port busy'
            exercise(folder,out,work)
        finally:
            proc.terminate()
            proc.wait()
