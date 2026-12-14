"""Exercise the real TrustedRuntime importer. Native calls are recorded, not executed."""
from pathlib import Path
import tempfile,subprocess as sp,sys,zipfile,os
root=Path(__file__).resolve().parents[2]
src=root/'android/app/src/main/java/com/f12012/android'
host=root/'tools/tests/runtime_host'
cfg=root/'android/app/build/generated/source/buildConfig/release/com/f12012/android/BuildConfig.java'
with tempfile.TemporaryDirectory() as work:
    tmp=Path(work)
    code=(src/'TrustedRuntime.java').read_text()
    assert code.count('System.load(')==1
    assert 'TrustedRuntime.loadGame(this);' in (src/'GameActivity.java').read_text()
    (tmp/'TrustedRuntime.java').write_text(code.replace('System.load(', 'Recorder.load('))
    with zipfile.ZipFile(sys.argv[2]) as z:
        gpu='librexgpu-xenos.so'
        (tmp/gpu).write_bytes(z.read('lib/arm64-v8a/'+gpu))
    sp.run(['javac','-d',str(tmp),*host.rglob('*.java'),src/'TrustedRuntimeManifest.java',
            tmp/'TrustedRuntime.java',cfg],check=True)
    sp.run(['java','-Djava.io.tmpdir='+str(tmp),'-cp',str(tmp),'com.f12012.android.InstallerHostCheck',
            str(Path(sys.argv[1]).resolve()),str(tmp)],check=True)
