"""Compile the actual live dispatch decisions with a mocked Vulkan driver."""
import os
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
        'publish.inc': section(src, '  entry.pipeline.store(pipeline, std::memory_order_relaxed);',
                               'void VulkanPipelineCache::CreateLivePipeline('),
        'draw.inc': section(cmd, '  if (pipeline_state == VulkanPipelineCache::PipelineState::kPending)',
                            '  if (current_guest_graphics_pipeline_ != pipeline)'),
        'present.inc': section(cmd, '  const bool skip_present_due_pending',
                               '  SwapPostEffect swap_post_effect ='),
    }
    for name,value in inputs.items():
        (tmp/name).write_text(value)
    subprocess.run([os.environ.get('CXX', 'c++'), '-std=c++17', '-pthread', '-Wall', '-Wextra',
                    '-I', work, str(here/'pipeline_stub.cpp'), '-o', str(tmp/'test')], check=True)
    subprocess.run([str(tmp/'test')], check=True)
