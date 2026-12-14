// Method-level test doubles only. Real shader execution is covered by downscale.cpp.
#include <vulkan/vulkan.h>
#include <cstdint>
#include <cstring>
#include <cstdio>
#include <unordered_map>
#include <vector>
#define REXCVAR_GET(...) false
#define REXGPU_ERROR(...) ((void)0)
namespace rex {
template <typename T, typename A> T align(T x,A y) { return (x+y-1)/y*y; }
template <typename T, typename A> T round_up(T x,A y) { return align(x,y); }
bool bit_scan_forward(uint32_t v, uint32_t* p){ *p=__builtin_ctz(v); return true; }
}
enum class ReadbackResolveMode { kDisabled,kFast,kSome,kFull,kSmall };
struct State {
  uint64_t current=1,completed=0;
  bool open=false, fail_invalidate=false, fail_wait=false;
  unsigned reads=0,early=0,destroyed=0,bad_dispatch=0,waits=0;
  uintptr_t id=1;
  VkDeviceSize base=0,range=0;
  std::unordered_map<uintptr_t,std::vector<uint8_t>> allocations;
  std::unordered_map<uintptr_t,uint64_t> writes;
} state;
namespace ui::vulkan {
struct VulkanDevice {
  struct Functions {
    VkResult vkMapMemory(VkDevice,VkDeviceMemory m,VkDeviceSize,VkDeviceSize,int,void** p) const {
      *p=state.allocations[uintptr_t(m)].data(); return VK_SUCCESS;
    }
    void vkUnmapMemory(VkDevice,VkDeviceMemory) const {}
    void vkDestroyBuffer(VkDevice,VkBuffer,void*) const {++state.destroyed;}
    void vkFreeMemory(VkDevice,VkDeviceMemory,void*) const {}
    void vkUpdateDescriptorSets(VkDevice,int,VkWriteDescriptorSet* p,int,void*) const {
      state.base=p[0].pBufferInfo->offset; state.range=p[0].pBufferInfo->range;
    }
    VkResult vkInvalidateMappedMemoryRanges(VkDevice,int,VkMappedMemoryRange* p) const {
      ++state.reads;
      if (state.writes[uintptr_t(p->memory)]>state.completed) ++state.early;
      return state.fail_invalidate ? VK_ERROR_DEVICE_LOST : VK_SUCCESS;
    }
  } f;
  struct Limits { VkDeviceSize minStorageBufferOffsetAlignment=256, nonCoherentAtomSize=64;
    uint32_t maxStorageBufferRange=128u<<20; } l;
  const auto& functions() const {return f;}
  const auto& properties() const {return l;}
  VkDevice device() const {return VK_NULL_HANDLE;}
};
namespace util {
enum class MemoryPurpose{kReadback,kDeviceLocal};
bool CreateDedicatedAllocationBuffer(const VulkanDevice*,uint32_t n,int,MemoryPurpose,
                                     VkBuffer& b,VkDeviceMemory& m) {
  auto id=state.id++; state.allocations[id].resize(n); b=VkBuffer(id); m=VkDeviceMemory(id);
  return true;
}
}
}
namespace reg { struct RB_COPY_DEST_INFO { int copy_dest_format=0; }; }
struct FormatInfo {
  unsigned bits_per_pixel=32;
  static const FormatInfo* Get(unsigned) {static FormatInfo f; return &f;}
};
struct VulkanSharedMemory {enum class Usage{kRead};};
struct Fake {
  unsigned scale=1, len=4096, addr=4096;
  std::vector<uint8_t> bytes=std::vector<uint8_t>(1u<<20,0);
  uint8_t* TranslatePhysical(unsigned) {return bytes.data();}
  bool Resolve(Fake&,Fake&,Fake&,uint32_t& a,uint32_t& n) {a=addr; n=len; return true;}
  bool IsDrawResolutionScaled() {return scale!=1;}
  unsigned draw_resolution_scale_x(){return scale;}
  unsigned draw_resolution_scale_y(){return scale;}
  bool GetScaledResolveRange(unsigned a,unsigned n,int,uint64_t& s,uint64_t& l) {
    s=uint64_t(a)*scale*scale; l=uint64_t(n)*scale*scale; return true;
  }
  VkBuffer scaled_resolve_buffer(){return VkBuffer(1);}
  void UseScaledResolveBufferForRead(){}
  void Use(VulkanSharedMemory::Usage){}
  VkBuffer buffer(){return VkBuffer(1);}
  template<class T> T Get(){return {};}
  template<class... T> void CmdVkPipelineBarrier(T...) {}
  template<class... T> void CmdVkPushConstants(T...) {}
  template<class... T> void CmdVkBindDescriptorSets(T...) {}
  void CmdVkDispatch(uint32_t,uint32_t y,int) {
    if (!state.open || y!=8) ++state.bad_dispatch;
  }
  void CmdVkCopyBuffer(VkBuffer,VkBuffer b,int,VkBufferCopy* region) {
    state.writes[uintptr_t(b)]=state.current;
    memset(state.allocations[uintptr_t(b)].data(),int(state.current),region->size);
  }
};
struct VulkanCommandProcessor {
#include "sdk_types.inc"
  std::unordered_map<uint64_t,ReadbackBuffer> readback_buffers_;
  Fake deferred_command_buffer_;
  Fake *memory_=&deferred_command_buffer_, *texture_cache_=memory_, *shared_memory_=memory_,
       *render_target_cache_=memory_,*register_file_=memory_;
  ui::vulkan::VulkanDevice dev;
  const auto* GetVulkanDevice(){return &dev;}
  VkBuffer resolve_downscale_buffer_{};
  VkDeviceMemory resolve_downscale_buffer_memory_{};
  uint32_t resolve_downscale_buffer_size_=0;
  bool device_lost_=false;
  uint64_t frame_current_=1;
  uint64_t& submission_completed_=state.completed;
  int resolve_downscale_pipeline_=1,resolve_downscale_pipeline_layout_=1;
  enum class SingleTransientDescriptorLayout{kStorageBufferPairCompute};
  VkDescriptorSet AllocateSingleTransientDescriptor(SingleTransientDescriptorLayout) {return VkDescriptorSet(1);}
  bool BeginSubmission(bool){state.open=true; return true;}
  uint64_t GetCurrentSubmission(){return state.current;}
  void CheckSubmissionFenceAndDeviceLoss(uint64_t wait){
    ++state.waits;
    if (state.fail_wait || !wait) return;
    if (wait==state.current){state.open=false; ++state.current;}
    state.completed=wait;
  }
  bool AwaitAllQueueOperationsCompletion(){CheckSubmissionFenceAndDeviceLoss(state.current);return !state.open;}
  void BindExternalComputePipeline(int){}
  void SubmitBarriers(bool){}
  template<class... T> void PushBufferMemoryBarrier(T...) {}
  ReadbackResolveMode mode=ReadbackResolveMode::kFast;
  ReadbackResolveMode GetReadbackResolveMode(bool){return mode;}
  bool IssueCopy();
  bool IssueCopy_ReadbackResolvePath();
};
#include "sdk_methods.inc"
int main(){
  unsigned failures=0;
  auto check=[&](bool ok,const char* what){printf("%s %s\n",ok?"PASS":"FAIL",what); failures+=!ok;};
  using M=ReadbackResolveMode;
  {
    VulkanCommandProcessor cp;
    cp.mode=M::kDisabled; cp.IssueCopy();
    check(!state.reads && state.allocations.empty(),"none: no CPU read");
    cp.mode=M::kFast; cp.IssueCopy(); cp.IssueCopy();
    ++state.current; state.open=false;
    cp.IssueCopy();
    check(!state.early && state.reads==3 && state.completed==2 && state.open &&
          cp.memory_->bytes[0]==2,"Fast: previous submission only");
    cp.IssueCopy();
    check(!state.early && state.completed==3,"Fast: same submission");
  }
  state={};
  {
    VulkanCommandProcessor cp;
    cp.mode=M::kSome;
    for (int i=0;i<5;++i) cp.IssueCopy();
    check(state.reads==1 && state.waits==1,"Some: only one cold read");
    cp.mode=M::kFull; cp.IssueCopy();
    check(state.reads==2 && state.completed==2 && !state.early,"Full: immediate");
    state.fail_invalidate=true; cp.memory_->bytes[0]=99; cp.IssueCopy();
    check(cp.memory_->bytes[0]==99,"invalidate failure: no copy");
    state.fail_wait=true; state.fail_invalidate=false; cp.memory_->bytes[0]=99; cp.IssueCopy();
    check(cp.memory_->bytes[0]==99 && !state.early,"fence timeout: no copy");
  }
  state={};
  {
    VulkanCommandProcessor cp;
    cp.mode=M::kSome; cp.IssueCopy(); cp.IssueCopy();
    auto& m=cp.readback_buffers_;
    auto rb=m.begin()->second;
    for (int i=0;i<256;++i) m[i]=rb;
    cp.EvictOldReadbackBuffers(m);
    check(!state.destroyed && m.size()==257,"no in-flight eviction at capacity");
    state.completed=state.current; cp.EvictOldReadbackBuffers(m);
    check(m.size()==256,"eviction resumes after fence");
  }
  state={};
  {
    VulkanCommandProcessor cp;
    cp.memory_->scale=2; cp.memory_->addr=4112; cp.IssueCopy();
    check(state.base==16384 && state.range==16448,"aligned descriptor + bias");
    cp.memory_->len=524288; cp.IssueCopy();
    check(!state.bad_dispatch && state.reads==2,"downscale buffer growth resumes recording");
    cp.memory_->scale=3; cp.memory_->addr=0x1f000000; cp.IssueCopy();
    check(state.base>UINT32_MAX && state.range==524288*9,"3x descriptor beyond 4 GiB");
  }
  state={};
  {
    VulkanCommandProcessor cp;
    cp.mode=M::kSmall; cp.memory_->len=256*1024; cp.IssueCopy();
    check(!state.reads && state.allocations.empty(),"Small: leave large surfaces on GPU");
    cp.memory_->len=4096; cp.IssueCopy(); cp.IssueCopy();
    check(state.reads==2 && !state.early && state.waits==1,"Small: cold wait then previous completion");
    cp.IssueCopy();
    check(state.reads==2 && !state.early,"Small: no stale or busy overwrite");
    state.completed=state.current++; state.open=false;
    cp.IssueCopy();
    check(state.reads==3 && !state.early && cp.memory_->bytes[0]==2,
          "Small: luminance buffer refresh, not first frame forever");
    check(cp.AlignReadbackBufferSize(1)==4096 && cp.AlignReadbackBufferSize(65536)==65536,
          "Small: compact slots");
  }
  return failures?1:0;
}
