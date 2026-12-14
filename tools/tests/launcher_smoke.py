"""Run with python3 tools/tests/launcher_smoke.py; uses playwright and local Chromium."""
import json
import os
from pathlib import Path
from playwright.sync_api import sync_playwright

root = Path(__file__).resolve().parents[2]
entry = root / "android/app/src/main/assets/launcher/index.html"
out = Path(os.getenv("F1_SCREENSHOTS", "/tmp/f1-screenshots"))
out.mkdir(parents=True, exist_ok=True)
state = dict(
    version="0.5.14-renderfix.3", runtimeReady=True,runtimeSupported=True, hasXex=True, importStatus="Файлы готовы (f1-2012-android)",
    gameFolder="f1-2012-android", driverName="Системный", profileName="Balanced",
    drivers=[dict(id="quote'1", name="Turnip <2026>")], hasPresetBackup=True,
    options=[dict(title="Обработка кадра", key="output_pass", cvar="renderfix_output_pass",
                  value="raster",values=["raster","compute","raw"],labels=["Растр","Compute","Без LUT"],label="Растр"),
             dict(title="Пропуск неполных кадров", key="async_skip", cvar="vulkan_async_skip_incomplete_frames",
                  value="true", values=["true","false"], labels=["Вкл","Выкл"], label="Вкл")],
    renderer="vulkan", renderers=[
        dict(id="vulkan",name="Vulkan",available=True,reason=""),
        dict(id="gles-native-experimental",name="OpenGL ES • эксперимент",available=False,
             reason="В этой сборке нет игрового рендера OpenGL ES.")],
    touch=dict(tilt=False,haptics=True,hide_with_gamepad=True,opacity=75,tilt_sensitivity=100),
)
telemetry = dict(cpu=dict(coreCount=8,usagePercent=23,maxTempC=40,cores=[
    dict(id=i,curMhz=2400,maxMhz=3200,online=True,cluster="BIG") for i in range(8)]),
    memory=dict(storageFreeGb=45,storageTotalGb=128),gpu=dict(gpu="Adreno 740",vulkan="1.3.0"))
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv("CHROME","/usr/bin/chromium"),args=["--no-sandbox"])
    page = browser.new_page(is_mobile=True,has_touch=True, device_scale_factor=2)
    page.set_default_timeout(2500)
    errors = []
    page.on("pageerror",lambda e:errors.append(str(e)))
    page.on("console",lambda e:errors.append(e.text) if e.type == "error" else None)
    page.add_init_script("""window.calls=[];
      window.AndroidBridge=new Proxy({
        getStateJson:()=>JSON.stringify(%s), getTelemetryJson:()=>JSON.stringify(%s),
        readLogTail:()=>'test log'}, {get: (o,k)=> o[k] || ((...a)=>calls.push([k,...a]))});""" %
        (json.dumps(state),json.dumps(telemetry)))
    page.goto(entry.as_uri())
    assert page.evaluate("document.querySelector('img').naturalWidth") > 0
    tap = page.tap
    for w,h in ((896,414),(640,360),(568,320),(780,360),(960,432),(1024,768),(360,780),(320,570)):
        page.set_viewport_size(dict(width=w,height=h))
        for tab in ("home","graphics","controls","telemetry","system"):
            tap('[data-tab="'+tab+'"]')
            assert page.evaluate("""() => {const t=document.querySelector('.tab-pane.active');
             return t.scrollWidth<=t.clientWidth+1 && document.body.scrollWidth<=innerWidth+1}"""), (w,tab)
            if tab=="home":
                assert page.locator("#btnPlay").is_visible()
                tap("#btnPlay")
                assert page.evaluate('calls.pop()')==['play']
            if w in (896,568):
                page.wait_for_timeout(225)
                page.screenshot(path=out/f"{w}-{tab}.png")
        tap('[data-tab=graphics]')
        assert page.get_attribute('[data-renderer=vulkan]', 'aria-pressed') == 'true'
        gles = page.locator('[data-renderer=gles-native-experimental]')
        assert gles.is_disabled()
        assert 'нет игрового рендера' in gles.text_content()
        page.evaluate("data=>onNativeState(data)", dict(state, rendererFallback=True))
        assert page.is_visible('#rendererFallback')
        assert page.is_visible('#btnProbe')
        page.evaluate("data=>onNativeState(data)", state)
        assert not page.is_visible('#rendererFallback')
        assert page.is_enabled('#btnProbe')
        tap('#btnProbe')
        assert page.evaluate('calls.pop()')==['probeDriver']
        assert page.get_attribute('[data-output-pass=raster]', 'aria-pressed') == 'true'
        tap('[data-output-pass=raw]')
        assert page.evaluate('calls.pop()')==['setOption','output_pass','raw']
        different = [dict(state["options"][0],value="raw",label="Без LUT"), state["options"][1]]
        page.evaluate("data=>onNativeState(data)",dict(state,options=different))
        assert page.get_attribute('[data-output-pass=raw]', 'aria-pressed') == 'true'
        tap('[data-output-pass=compute]')
        assert page.evaluate('calls.pop()')==['setOption','output_pass','compute']
        page.evaluate("data=>onNativeState(data)", state)
        tap('#optionsContainer button')
        tap('.modal-choice >> nth=1')
        assert page.evaluate('calls.pop()')==['setOption','async_skip','false']
        tap('[data-tab=controls]')
        tap('#touchOptions button:first-child')
        assert page.evaluate('calls.pop()')==['setTouchOption','tilt',1]
        assert page.evaluate('handleBack()')
        page.evaluate("data=>onNativeState(data)", dict(state,runtimeReady=False))
        assert not page.is_visible('#btnPlay')
        assert page.is_visible('#runtimeNote')
        assert not page.is_visible('#btnInstalled')
        tap('#btnRuntime')
        assert page.evaluate('calls.pop()')==['selectRuntime']
        page.evaluate("data=>onNativeState(data)",dict(state,hasXex=False,runtimeReady=False,
                      installedDonor=True,importStatus="Выберите папку или архив с файлом default.xex."))
        assert page.is_visible('#btnInstalled')
        tap('#btnInstalled')
        assert page.evaluate('calls.pop()')==['useInstalledRuntime']
        if w in (896,568):
            page.screenshot(path=out/f"{w}-donor.png")
        page.evaluate("data=>onNativeState(data)", dict(state,runtimeReady=False,runtimeSupported=False))
        assert page.is_disabled('#btnRuntime')
        for data in (dict(hasXex=False,importStatus="Выберите папку или архив с файлом default.xex."),
                     dict(busy=True), dict(installingArchive=True,progressPercent=57), {}):
            page.evaluate("data=>onNativeState(data)", dict(state,**data))
            assert page.evaluate("typeof window.openDownloadModal === 'undefined'")
            assert page.locator("#btnDownload,#btnCancelDl,#dlUrlInput").count()==0
            if data.get("installingArchive"):
                assert page.is_visible("#progressBox")
                assert page.text_content("#progressPct") == "57%"
                assert not page.is_visible("#btnPlay")
            elif data.get('busy'):
                assert page.is_disabled('#btnPlay')
            elif not data.get('hasXex', True):
                assert 'локального импорта' in page.text_content('#importNote')
                tap('#btnFolder')
                assert page.evaluate('calls.pop()')==['selectGameFolder']
                tap('#btnArchive')
                assert page.evaluate('calls.pop()')==['selectLocalArchive']
                if w==896:
                    page.evaluate("document.getElementById('tab-home').scrollTop=0")
                    page.screenshot(path=out/f"{w}-empty.png")
        assert not page.evaluate("handleBack()")
    assert not errors,errors
    print("8 viewports passed: launcher, options, installer, Vulkan probe, navigation, controls, busy, local folder/archive, progress, back")
    browser.close()
