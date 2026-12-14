"""Read-only release audit. Android signature/manifest checks separately need SDK Build Tools."""
from hashlib import sha256
from pathlib import Path
import re
import sys
from zipfile import ZipFile

apk = Path(sys.argv[1])
forbidden = re.compile(rb'https?://(?:drive\.google\.com|drive\.usercontent\.google\.com)|magnet:\?|-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----', re.I)
with ZipFile(apk) as z:
    assert z.testzip() is None, "corrupt ZIP"
    for name in z.namelist():
        assert not name.startswith("lib/"), name
        assert not name.lower().endswith((".so",".xex",".iso",".p12",".jks",".keystore",".zip",".bik")),name
        if name.lower().endswith((".png",".jpg",".webp")):
            assert name.startswith("res/"), name # generated AndroidX notification resources only
        assert not forbidden.search(z.read(name)), name
    dex=b"".join(z.read(n) for n in z.namelist() if re.fullmatch(r"classes\d*\.dex",n))
    for marker in (b"TrustedRuntimeManifest", b"selectRuntime", b"selectGameFolder", b"selectLocalArchive",
                   b"1f99d130d0e86bd3fa9b4a37002f3958eac72e6cb079c52fa54f96785c3412b7"):
        assert marker in dex, marker
    for bad in (b"DEFAULT_GAME_URL",b"startDownloadUrl",b"DownloadService",b"importDriverZip"):
        assert bad not in dex, bad
    for path in ("assets/PADDOCK-GPL-3.0.txt","assets/SDL3-LICENSE.txt","assets/licenses/Apache-2.0.txt",
                 "assets/licenses/XZ-for-Java-0BSD.txt","assets/licenses/Commons-Compress-NOTICE.txt"):
        assert path in z.namelist(), path
    print(f"APK {len(z.namelist())} checked members; no native/game binaries, game download, keys or inherited raster art.")
print("APK SHA256",sha256(apk.read_bytes()).hexdigest())
