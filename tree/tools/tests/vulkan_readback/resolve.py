"""Compile the actual IssueCopy and eviction methods against scripted queue/fence doubles."""
import argparse
import os
from pathlib import Path
import subprocess as sp
import tempfile

tests = Path(__file__).resolve().parent
root = tests.parents[2]
parser = argparse.ArgumentParser()
parser.add_argument('--ref', help='e.g. 8f2b044 for a negative control')
args = parser.parse_args()

def section(src, begin, end):
    raw = (sp.check_output(['git', 'show', f'{args.ref}:{src}'], cwd=root, text=True)
           if args.ref else (root / src).read_text())
    start = raw.index(begin)
    return raw[start:raw.index(end, start)]

header = section('sdk/include/rex/graphics/vulkan/command_processor.h',
                 '  struct ReadbackBuffer {', '  bool EnsureSwapFxaaSourceImage')
source = section('sdk/src/graphics/vulkan/command_processor.cpp',
                 'bool VulkanCommandProcessor::IssueCopy() {',
                 'bool VulkanCommandProcessor::InitializeOcclusionQueryResources()')
with tempfile.TemporaryDirectory() as t:
    t = Path(t)
    (t / 'sdk_types.inc').write_text(header)
    (t / 'sdk_methods.inc').write_text(source)
    sp.run([os.getenv('CXX', 'c++'), '-std=c++17', '-I', str(t),
            str(tests / 'resolve_stub.cpp'), '-o', str(t / 'resolve')], check=True)
    raise SystemExit(sp.call([str(t / 'resolve')]))
