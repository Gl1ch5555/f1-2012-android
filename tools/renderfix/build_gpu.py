#!/usr/bin/env python3
"""Build only the Vulkan plug-in against two ABI-pinned DSOs (never link any guest code).
Uses the original CMake/Ninja compile graph and checks each substituted link input.
"""
from pathlib import Path
import subprocess as sp, sys, os, shlex, hashlib
base=Path(sys.argv[1]).resolve(); sdk=Path(sys.argv[2]).resolve(); donor=Path(sys.argv[3]).resolve()
out=Path(sys.argv[4]).resolve()
pins={'librexruntime.so':'ed9e133d8d29f1fc3ef6ac6be3df28f8fdca7a7a59c57d10492ee18917c9a93f',
      'libSDL3.so':'52feae6af34de043281e09cebf6306a71e35a457884eb8f8529db9bf99866c3c'}
for name,h in pins.items():
    if hashlib.sha256((donor/name).read_bytes()).hexdigest()!=h: raise SystemExit('ABI dependency does not match: '+name)
def ninja(*args):return sp.check_output(['ninja','-t',*args],cwd=base,text=True)
objects=[x.partition(':')[0] for x in ninja('targets','all').splitlines() if '/rexgpu-xenos.dir/' in x and '.o: ' in x]
if len(objects)!=35:raise SystemExit(f'Expected 35 source objects for pinned SDK, found {len(objects)}')
sp.run(['ninja','-j'+os.environ.get('JOBS','5'),*objects,'xxhash','spdlog','fmt','glslang','SPIRV','MachineIndependent','OSDependent','GenericCodeGen','OGLCompiler'],cwd=base,check=True)
cmd=shlex.split(ninja('commands','rexgpu-xenos').splitlines()[-1])
if cmd[:2]!=[':','&&'] or cmd[-2:]!=['&&',':'] or '-shared' not in cmd: raise SystemExit('Unexpected link command')
cmd=cmd[2:-2]
for name in pins:
    index=cmd.index(str(sdk/'out/android-arm64'/name))
    cmd[index]=str(donor/name)
if any('libmain' in t or 'libavcodec' in t for t in cmd): raise SystemExit('Unexpected link dependency')
sp.run(cmd,cwd=base,check=True)
out.parent.mkdir(parents=True,exist_ok=True)
sp.run(['llvm-strip','--strip-unneeded','-o',out,sdk/'out/android-arm64/librexgpu-xenos.so'],check=True)
print('GPU:',out, len(out.read_bytes()),hashlib.sha256(out.read_bytes()).hexdigest())

