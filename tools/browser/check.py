"""Run the actual APK web resources on a simulated Android origin. No network or device data."""
from pathlib import Path
from playwright.sync_api import sync_playwright
import os, sys, mimetypes

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT/'app/src/main/assets'
OUT = Path(os.environ.get('PROOF_DIR', str(ROOT/'app/build/web-proof')))
URL = 'https://appassets.androidplatform.net/assets/'
OUT.mkdir(exist_ok=True, parents=True)

def case(browser, width=390, height=810, dark=False, video=False):
    size = dict(width=width, height=height)
    context = browser.new_context(viewport=size, has_touch=True, is_mobile=True, device_scale_factor=1,
        timezone_id='Asia/Shanghai', color_scheme='dark' if dark else 'light', locale='zh-CN',
        **(dict(record_video_dir=str(OUT),record_video_size=size) if video else {}))
    page = context.new_page()
    page.set_default_timeout(4200)
    page.add_init_script(path=str(ROOT/'tools/browser/fixture.js'))
    failures=[]
    def serve(route):
        url=route.request.url
        if url.startswith(URL):
            path=(ASSETS/url[len(URL):]).resolve()
            if path.is_relative_to(ASSETS) and path.is_file():
                kind=mimetypes.guess_type(path)[0] or 'application/octet-stream'
                return route.fulfill(path=path,content_type='application/javascript' if path.suffix=='.js' else kind)
        if not url.endswith('favicon.ico'): failures.append('Unexpected request '+url)
        route.abort()
    page.route('**/*',serve)
    page.on('console',lambda msg: print('Console',msg.text[:130]) if msg.type=='error' else None)
    page.on('pageerror',lambda error:failures.append(str(error)))
    def shot(name):
        page.wait_for_timeout(530 if not video else 950)
        page.screenshot(path=str(OUT/f'{width}-{name}.png'))
        problems = page.evaluate('''() => {
          const page = document.querySelector('.page.active');
          const body = page?.querySelector('.page-body');
          return [body, page].filter(n=>n && n.scrollWidth>n.clientWidth+2).map(n=>[n.className,n.scrollWidth,n.clientWidth]);
        }''')
        if problems:failures.append((name,problems))
    def active(name):
        page.locator(f'.page.active[data-page="{name}"]').wait_for()
    def tap(selector,hold=0):
        target=page.locator('.page.active '+selector).first
        target.wait_for()
        if video or hold:
            target.scroll_into_view_if_needed(); r=target.bounding_box();page.mouse.move(r['x']+r['width']/2,r['y']+r['height']/2);page.mouse.down();page.wait_for_timeout(hold or 138);page.mouse.up()
        else:target.tap()
        page.wait_for_timeout(540 if video else 405)
    def send(text):
        if video:
            tap('#composer');page.locator('#composer').press_sequentially(text,delay=134);page.wait_for_timeout(340)
        else:page.locator('#composer').fill(text)
        tap('#send')
    def back():
        page.evaluate('B.handleBack()');page.wait_for_timeout(485 if video else 321)
    def verify_filter_scroll():
        # A tap would auto-scroll the element, hiding a broken horizontal swipe on phones.
        strip=page.locator('.page.active .scroll-strip')
        rect=strip.bounding_box()
        y=rect['y']+rect['height']*.4
        cdp=context.new_cdp_session(page)
        try:
            for step in range(21):
                kind='touchStart' if step==0 else 'touchEnd' if step==20 else 'touchMove'
                points=[] if step==20 else [{'x':rect['x']+rect['width']*(.89-step*.038),'y':y}]
                cdp.send('Input.dispatchTouchEvent',{'type':kind,'touchPoints':points})
                page.wait_for_timeout(18)
        finally:
            cdp.detach()
        page.wait_for_timeout(500)
        assert strip.evaluate('''s=>s.scrollLeft>0 && s.querySelector('button:last-child').getBoundingClientRect().right<=innerWidth
            && s.querySelector('button').getAttribute('aria-checked')==='true' ''')
        tap('.scroll-strip button:last-child')
        assert strip.locator('button:last-child').get_attribute('aria-checked')=='true'
    try:
        page.goto(URL+'index.html');page.wait_for_function('!!window.B?.state');page.evaluate('document.fonts.ready');active('home');shot('empty')
        tap('.sig-kitten');send('快递 电话 洗');active('meanings');shot('meanings');tap('#resolve');active('home')
        page.wait_for_function('B.state.todos.length===3');tap('#sky');active('sky');tap('[data-weather="晴"]');shot('sky');tap('#save-sky');active('home')
        send('河边的风很舒服，想在这里再走一会儿。');tap('.task:has-text("取快递")');shot('today')
        page.wait_for_function('B.state.todos.some(t=>t.done)');tap('.task:has-text("取快递")');page.wait_for_function('B.state.todos.every(t=>!t.done)')
        tap('.task:has-text("取快递")',650);active('edit');tap('[role=switch]');shot('edit');tap('#save-task');active('home')
        tap('#history');active('history');shot('history');back();tap('#search');active('search');shot('search');tap('.library-entry');active('detail');shot('detail');back()
        if not video:verify_filter_scroll()
        back()
        tap('#settings');active('settings');shot('settings');tap('#alerts');active('alerts');shot('alerts');back();tap('#models');active('models');shot('models');back();tap('#words');active('words');shot('words');back();
        tap('.mc-strip button:last-child');shot('dark');back();shot('home-dark');tap('#more');shot('more');back();tap('#calendar');active('calendar');shot('calendar');tap('[data-cal=new]');shot('calendar-edit');back();back();
        if not video:
            active('home');send('<b>plain</b> 第三天');assert page.locator('.note-line b').count()==0
            page.locator('#composer').fill('保留这条草稿');
            page.evaluate('''async()=>{for(let i=0;i<18;i++){await B.go('settings');B.back();} }''');page.wait_for_timeout(460)
            assert page.locator('#composer').input_value()=='保留这条草稿'
            page.emulate_media(reduced_motion='reduce');page.locator('html.no-motion').wait_for(state='attached')
            tap('#history');back();active('home');assert page.locator('.page').count()==1
        assert not page.evaluate('B.errors'),page.evaluate('B.errors')
        assert not failures,failures
        print('Passed',width,height,dark)
    except Exception:
        print('Issues',failures,page.evaluate('document.body.innerText.slice(-450)'),page.evaluate('window.B?.errors'))
        page.screenshot(path=str(OUT/f'{width}-failure.png'));raise
    finally:
        context.close()
        if video:print('Recorded',page.video.path())

if __name__=='__main__':
    with sync_playwright() as p:
        browser=p.chromium.launch()
        case(browser,video='--video' in sys.argv)
        if '--video' not in sys.argv:case(browser,320,640,True)
        browser.close()
