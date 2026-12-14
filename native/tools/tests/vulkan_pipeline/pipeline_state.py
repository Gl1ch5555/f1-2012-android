"""Compile the actual live dispatch decisions with a mocked Vulkan driver."""
import os, re, sys
from pathlib import Path
import subprocess
import tempfile

here = Path(__file__).resolve().parent
repo = here.parents[2]
src = (repo / 'sdk/src/graphics/vulkan/pipeline_cache.cpp').read_text()
hdr = (repo / 'sdk/include/rex/graphics/vulkan/pipeline_cache.h').read_text()
cmd = (repo / 'sdk/src/graphics/vulkan/command_processor.cpp').read_text()

def section(s, start, end):
    return s[s.index(start):s.index(end, s.index(start))]

with tempfile.TemporaryDirectory() as work:
    tmp = Path(work)
    inputs = {
        'state.inc': section(hdr, '  enum class PipelineState', '  bool ConfigurePipeline('),
        'members.inc': section(hdr, '  struct Pipeline {', '  // Description that can be passed'),
        'methods.inc': section(src, 'bool VulkanPipelineCache::ConfigurePipeline(',
                               'bool VulkanPipelineCache::IsCreatingPipelines') +
                       section(src, 'void VulkanPipelineCache::CreateLivePipeline(',
                               'void VulkanPipelineCache::CreationThread'),
        'publish.inc': section(src, '  entry.pipeline.store(pipeline, std::memory_order_release);',
                               'void VulkanPipelineCache::CreateLivePipeline('),
        'draw.inc': section(cmd, '  if (pipeline_state == VulkanPipelineCache::PipelineState::kPending && !deferred_pipeline)',
                            '  if (deferred_pipeline || current_guest_graphics_pipeline_ != pipeline)'),
        'present.inc': section(cmd, '  const bool skip_present_due_pending',
                               '  SwapPostEffect swap_post_effect ='),
    }
    for name,value in inputs.items():
        (tmp/name).write_text(value)
    subprocess.run([os.environ.get('CXX', 'c++'), '-std=c++17', '-pthread', '-Wall', '-Wextra',
                    '-I', str(repo/'sdk/include'), '-I', work, str(here/'pipeline_stub.cpp'), '-o', str(tmp/'test')], check=True)
    # Optional: pipe in a private game log. Keep only the order and equality
    # of shader hash pairs. This is NOT a captured frame or shader replay.
    keys = {}
    events = []
    if '--events' in sys.argv:
        for line in sys.stdin:
            pair = re.search(r'Creating graphics pipeline state with VS ([0-9a-fA-F]{16})(?:, PS ([0-9a-fA-F]{16}))?', line)
            if pair:
                key = keys.setdefault(pair.groups(), len(keys)+100)
                events.append(f'{key} {int(pair.group(2) is not None)}')
        if not events: raise SystemExit('No matching pipeline events')
    subprocess.run([str(tmp/'test')], input='\n'.join(events), text=True, check=True)
