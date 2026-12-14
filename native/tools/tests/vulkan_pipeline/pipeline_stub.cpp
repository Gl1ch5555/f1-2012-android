#include <rex/graphics/vulkan/late_bind.h>
#include <atomic>
#include <cassert>
#include <condition_variable>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <map>
#include <mutex>
#include <queue>
#include <thread>
#include <vector>

using VkPipeline = uintptr_t;
constexpr VkPipeline VK_NULL_HANDLE = 0;
#define REXCVAR_GET(x) (x)
#define assert_not_null(x) assert(x)
static unsigned error_messages, warn_messages;
template<typename... T> void count_log(unsigned& n, T&&...) { ++n; }
#define REXGPU_ERROR(...) count_log(error_messages, __VA_ARGS__)
#define REXGPU_WARN(...) count_log(warn_messages, __VA_ARGS__)

struct FakeShader {
  unsigned ucode_storage_index() {return 0;}
  void set_ucode_storage_index(unsigned){}
  unsigned writes_color_targets() {return 1;}
  bool writes_depth() {return false;}
};
struct VulkanShader { struct VulkanTranslation {
  FakeShader f;
  FakeShader& shader(){return f;}
}; };
struct PrimitiveProcessor {
  struct ProcessingResult {
    int guest_primitive_type=0,host_primitive_type=0,host_vertex_shader_type=0,
        tessellation_mode=0,host_primitive_reset_enabled=0;
  };
};
namespace reg {struct RB_DEPTHCONTROL{};}
struct VulkanRenderTargetCache {struct RenderPassKey {unsigned key;};};
namespace pipeline_util {
unsigned CalculatePipelinePriority(unsigned,unsigned,bool){return 1;}
unsigned GetBoundRTMaskFromNormalizedColorMask(unsigned m){return m;}
}

struct VulkanPipelineCache {
#include "state.inc"
  struct PipelineLayoutProvider{};
#include "members.inc"
  struct PipelineDescription {
    uint64_t vertex_shader_hash=11,pixel_shader_hash=22;
    VulkanRenderTargetCache::RenderPassKey render_pass_key{};
    uint64_t GetHash() const {return render_pass_key.key;}
    bool operator<(const PipelineDescription& rhs) const {return GetHash()<rhs.GetHash();}
    bool operator==(const PipelineDescription& rhs) const {return GetHash()==rhs.GetHash();}
  };
  using Node=std::pair<const PipelineDescription,Pipeline>;
  struct PipelineCreationArguments {
    uint8_t priority=0;
    Node* pipeline=nullptr;
    const PipelineLayoutProvider* pipeline_layout=nullptr;
  };
  struct PipelineStoredDescription {uint64_t description_hash; PipelineDescription description;};
  bool shader_storage_file_=false, pipeline_storage_file_=false;
  bool shader_storage_file_flush_needed_=false, pipeline_storage_file_flush_needed_=false;
  std::mutex storage_write_request_lock_, creation_request_lock_;
  std::condition_variable storage_write_request_cond_,creation_request_cond_;
  std::vector<FakeShader*> storage_write_shader_queue_;
  std::vector<PipelineStoredDescription> storage_write_pipeline_queue_;
  int storage_write_thread_=1;
  unsigned shader_storage_index_=0;
  bool async_shader_compilation=true;
  std::vector<int> creation_threads_{1};
  std::queue<PipelineCreationArguments> creation_queue_;
  Node const* last_pipeline_=nullptr;
  std::map<PipelineDescription,Pipeline> pipelines_;
  unsigned driver_calls=0;
  PipelineLayoutProvider layout;
  bool EnsureShadersTranslated(VulkanShader::VulkanTranslation*,VulkanShader::VulkanTranslation*) {
    return true;
  }
  bool GetCurrentStateDescription(VulkanShader::VulkanTranslation*, VulkanShader::VulkanTranslation*,
                                  const PrimitiveProcessor::ProcessingResult&, reg::RB_DEPTHCONTROL,
                                  uint32_t, VulkanRenderTargetCache::RenderPassKey key,
                                  PipelineDescription& out) {
    out.render_pass_key=key;
    return true;
  }
  bool TryGetPipelineCreationArgumentsForDescription(const PipelineDescription&,
                                                     Node* p,PipelineCreationArguments& a) {
    a.pipeline=p; a.pipeline_layout=&layout; return true;
  }
  bool EnsurePipelineCreated(const PipelineCreationArguments& creation_arguments) {
    auto& entry=creation_arguments.pipeline->second;
    ++driver_calls;
    if (creation_arguments.pipeline->first.GetHash()==2) return false; // injected driver failure
    auto pipeline=VkPipeline(21);
#include "publish.inc"
  void CreateLivePipeline(const PipelineCreationArguments& arguments);
  bool ConfigurePipeline(VulkanShader::VulkanTranslation*, VulkanShader::VulkanTranslation*,
                         const PrimitiveProcessor::ProcessingResult&,reg::RB_DEPTHCONTROL,uint32_t,
                         VulkanRenderTargetCache::RenderPassKey,VkPipeline&,
                         const PipelineLayoutProvider*&,PipelineState&, const std::atomic<VkPipeline>*&);
};
#include "methods.inc"
struct Frame {
  unsigned frame_pending_pipeline_draws_=0, frame_failed_pipeline_draws_=0, frame_current_=1;
  unsigned pipeline_degraded_frames_=0;
  bool vulkan_async_skip_incomplete_frames=true;
  bool draw_fail(const char*) {return false;}
  bool bound=false, presented=false;
  bool EndSubmission(bool){return true;}
  void Present() {
#include "present.inc"
    presented=true;
  }
  bool Draw(VulkanPipelineCache::PipelineState pipeline_state, VkPipeline pipeline,
            const VulkanPipelineCache::PipelineLayoutProvider* pipeline_layout_provider, const std::atomic<VkPipeline>* deferred_pipeline=nullptr) {
#include "draw.inc"
    bound=true;
    return true;
  }
};
int main(){
  using S=VulkanPipelineCache::PipelineState;
  VulkanPipelineCache cp;
  VulkanShader::VulkanTranslation shader;
  S state=S::kUninitialized;
  VkPipeline p=999;
  const std::atomic<VkPipeline>* slot=nullptr;
  const VulkanPipelineCache::PipelineLayoutProvider* l=&cp.layout;
  auto configure=[&](unsigned n, bool ps=true) {
    return cp.ConfigurePipeline(&shader,ps?&shader:nullptr,{}, {},15,{n},p,l,state,slot);
  };
  auto process=[](VulkanPipelineCache& cache){
    auto args=cache.creation_queue_.front();
    cache.creation_queue_.pop();
    cache.CreateLivePipeline(args);
  };
  assert(configure(1) && state==S::kPending && !p && l==&cp.layout && slot && !cp.driver_calls);
  for(unsigned i=0;i<32;++i) assert(configure(1) && state==S::kPending);
  assert(cp.creation_queue_.size()==1);
  Frame pending;
  auto first_slot=slot;
  assert(pending.Draw(state,p,l,slot));
  pending.Present();
  assert(pending.frame_pending_pipeline_draws_==0 && pending.bound && pending.presented);
  Frame show_pending; show_pending.vulkan_async_skip_incomplete_frames=false;
  assert(!show_pending.Draw(state,p,l)); show_pending.Present();
  assert(show_pending.presented && !show_pending.bound);
  std::thread worker(process,std::ref(cp));
  do {assert(configure(1));} while(state==S::kPending);
  assert(state==S::kReady && p==21 && l==&cp.layout);
  worker.join(); assert(cp.driver_calls==1);
  rex::graphics::vulkan::LateBind<VkPipeline> ready_at_replay;
  assert(ready_at_replay.resolve(true,0,first_slot)==21);
  assert(ready_at_replay.deferred==1 && ready_at_replay.draw_enabled);
  Frame ready; ready.Draw(state,p,l); ready.Present();
  assert(ready.bound && ready.presented);
  assert(configure(2) && state==S::kPending);
  auto failed_slot=slot;
  process(cp);
  assert(!ready_at_replay.resolve(true,0,failed_slot) && !ready_at_replay.draw_enabled);
  assert(ready_at_replay.resolve(false,42,nullptr)==42 && !ready_at_replay.draw_enabled);
  assert(ready_at_replay.resolve(true,21,nullptr)==21 && ready_at_replay.draw_enabled);
  Frame failed;
  for(unsigned i=0;i<32;++i){
    assert(configure(2) && state==S::kFailed && !p && !l);
    assert(failed.Draw(state,p,l));
  }
  failed.Present();
  assert(!failed.bound && failed.presented && failed.frame_failed_pipeline_draws_==32);
  assert(cp.driver_calls==2 && error_messages==1);
  assert(configure(3,false) && state==S::kReady && cp.driver_calls==3); // depth-only
  cp.async_shader_compilation=false;
  assert(configure(4) && state==S::kReady && cp.driver_calls==4);
  cp.pipelines_.try_emplace({11,22,{5}}); // preload failed, retry once live
  assert(configure(5) && state==S::kReady && cp.driver_calls==5);
  cp.async_shader_compilation=true;
  unsigned n=0, ps=0, events=0;
  std::vector<std::pair<VkPipeline,const std::atomic<VkPipeline>*>> recorded;
  const auto initial_calls=cp.driver_calls;
  while (scanf("%u %u",&n,&ps)==2) {
    assert(n>=100 && configure(n,ps));
    Frame f; assert(f.Draw(state,p,l,slot) && f.bound);
    recorded.emplace_back(p,slot);
    ++events;
  }
  while(!cp.creation_queue_.empty()) process(cp);
  rex::graphics::vulkan::LateBind<VkPipeline> replay;
  for(auto& d:recorded) assert(replay.resolve(true,d.first,d.second)==21 && replay.draw_enabled);
  if(events) printf("PASS %u logged pipeline events, %u distinct pairs, %u deferred, %u failed (order-only fixture)\n",
                  events,cp.driver_calls-initial_calls,replay.deferred,replay.failed);
  puts("PASS pending draw policy, one driver call, threaded ready publication, terminal failure, "
       "continued present, no retry storm, sync/depth-only and preload recovery");
}
