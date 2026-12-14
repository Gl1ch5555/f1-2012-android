#!/usr/bin/env python3
"""Exercise the actual SDK deferred stream on a Vulkan device, not a model.
Run from an overlaid source checkout with Vulkan 1.3 loader + glslc installed.
"""
import os, re, subprocess as sp, tempfile
from pathlib import Path
here = Path(__file__).resolve().parent
sdk = here.parents[2]/'sdk'
impl = sdk/'src/graphics/vulkan/deferred_command_buffer.cpp'
with tempfile.TemporaryDirectory() as work:
    root = Path(work)
    def write(name, text):
        f = root/name
        f.parent.mkdir(parents=True,exist_ok=True)
        f.write_text(text)
    # Isolate SDK host services. All recorded Vulkan commands dispatch through
    # the system Vulkan loader. The production record/replay source is unchanged.
    write('rex/assert.h','#pragma once\n#include <cassert>\n#define assert_null(x) assert(!(x))\n#define assert_unhandled_case(x) assert(false)\n')
    write('rex/dbg.h','')
    write('rex/graphics/flags.h','')
    write('rex/ui/vulkan/api.h','#include <vulkan/vulkan.h>\n')
    write('rex/math.h','#pragma once\n#include <cstddef>\nnamespace rex { constexpr size_t align(size_t n, size_t a){return (n+a-1)&~(a-1);} }\n')
    members = '\n'.join(f'PFN_{f} {f} = ::{f};' for f in sorted(set(re.findall(r'dfn\.(vkCmd\w+)',impl.read_text()))))
    write('rex/graphics/vulkan/command_processor.h', '''#pragma once
#include <vulkan/vulkan.h>
namespace rex::ui::vulkan {
struct VulkanDevice {
    struct Functions {''' + members + '''};
    const Functions& functions() const { return dfn; }
    Functions dfn;
};
}
namespace rex::graphics::vulkan {
struct VulkanCommandProcessor {
    const ui::vulkan::VulkanDevice* GetVulkanDevice() const { return &device; }
    ui::vulkan::VulkanDevice device;
};
}
''')
    write('green.frag', '#version 450\nlayout(location=0) out vec4 paint; void main(){paint=vec4(0,1,0,1);}\n')
    sp.run([os.environ.get('GLSLC','glslc'), 'green.frag', '-o', 'green.spv'],cwd=root,check=True)
    sp.run([os.environ.get('CXX','c++'),'-std=c++20','-O1','-pthread','-I',root,
            '-I',sdk/'include','-I',sdk/'thirdparty/vulkan-headers/include',
            '-I',sdk/'thirdparty/xxHash','-I',sdk/'src/graphics/shaders/vulkan_spirv',
            here/'live_replay.cpp',impl,'-l:libvulkan.so.1','-o',root/'run'],cwd=root,check=True)
    sp.run([root/'run'],cwd=root,check=True)

