#!/usr/bin/env python3
"""Check all non-weak plugin imports against the pinned libraries + Android's API-26 stub DSOs."""
from pathlib import Path
import os, subprocess as sp, re, sys, hashlib
plugin=Path(sys.argv[1])
donor=Path(sys.argv[2])
android=Path(os.environ['ANDROID_NDK_HOME'])/'toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/26'
needed=re.findall(r'Shared library: \[([^\]]+)\]',sp.check_output(['llvm-readelf','-d',plugin],text=True))
def readsyms(path,mode):
    syms=sp.check_output(['llvm-nm','-D',mode,path],text=True)
    return {i.split()[-1].split('@')[0] for i in syms.splitlines() if i.strip() and ' w ' not in i and ' v ' not in i}
def deps(names):
    syms=set()
    for name in names:
        path=android/name if (android/name).exists() else donor/name
        syms.update(readsyms(path,'--defined-only'))
    return syms
assert set(needed)=={'librexruntime.so','liblog.so','libSDL3.so','libm.so','libc++_shared.so','libdl.so','libc.so'},needed
assert {'rex_gpu_create','rex_gpu_abi_version'} <= readsyms(plugin,'--defined-only')
loads=sp.check_output(['llvm-readelf','-lW',plugin],text=True).splitlines()
alignment=[int(i.split()[-1],16) for i in loads if i.strip().startswith('LOAD')]
assert alignment and min(alignment)>=16384
syms=readsyms(plugin,'--undefined-only')
unresolved=syms-deps(needed)
assert not unresolved, sorted(unresolved)[:20]
print('PASS ELF:',len(syms),'strong imports resolved by',len(needed),'dependencies; segment alignment',min(alignment),'bytes; SHA256',hashlib.sha256(plugin.read_bytes()).hexdigest())
