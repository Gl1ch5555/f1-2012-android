// Execute the exact SPIR-V embedded in the plugin. No game data or Android needed.
#include <vulkan/vulkan.h>
#include <array>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <vector>
#include "../../../sdk/src/graphics/shaders/vulkan_spirv/resolve_downscale_cs.h"
#define VK(call) do { auto err = call; if (err) { std::fprintf(stderr, "%d: %s -> %d\n",__LINE__,#call,err); std::exit(1); } } while(false)

int main() {
  VkInstance instance;
  VkInstanceCreateInfo ici{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
  VK(vkCreateInstance(&ici,nullptr,&instance));
  uint32_t count=1;
  VkPhysicalDevice gpu;
  auto result=vkEnumeratePhysicalDevices(instance,&count,&gpu);
  if (!count || result<0) return 2;
  VkPhysicalDeviceProperties props{};
  vkGetPhysicalDeviceProperties(gpu,&props);
  printf("%s\n",props.deviceName);
  vkGetPhysicalDeviceQueueFamilyProperties(gpu,&count,nullptr);
  std::vector<VkQueueFamilyProperties> families(count);
  vkGetPhysicalDeviceQueueFamilyProperties(gpu,&count,families.data());
  uint32_t family=0;
  while (family<count && !(families[family].queueFlags & VK_QUEUE_COMPUTE_BIT)) ++family;
  if (family==count) return 2;
  float priority=1.0f;
  VkDeviceQueueCreateInfo qi{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
  qi.queueFamilyIndex=family; qi.queueCount=1; qi.pQueuePriorities=&priority;
  VkDeviceCreateInfo di{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
  di.pQueueCreateInfos=&qi; di.queueCreateInfoCount=1;
  VkDevice device; VK(vkCreateDevice(gpu,&di,nullptr,&device));
  VkQueue queue; vkGetDeviceQueue(device,family,0,&queue);
  VkShaderModuleCreateInfo smci{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
  smci.codeSize=sizeof(resolve_downscale_cs); smci.pCode=resolve_downscale_cs;
  VkShaderModule shader; VK(vkCreateShaderModule(device,&smci,nullptr,&shader));
  VkDescriptorSetLayoutBinding bindings[2]{};
  for (unsigned i=0;i<2;++i)
    bindings[i]={i,VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,1,VK_SHADER_STAGE_COMPUTE_BIT,nullptr};
  VkDescriptorSetLayoutCreateInfo dsi{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
  dsi.bindingCount=2; dsi.pBindings=bindings;
  VkDescriptorSetLayout layout; VK(vkCreateDescriptorSetLayout(device,&dsi,nullptr,&layout));
  VkPushConstantRange range{VK_SHADER_STAGE_COMPUTE_BIT,0,24};
  VkPipelineLayoutCreateInfo pli{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
  pli.setLayoutCount=1; pli.pSetLayouts=&layout; pli.pushConstantRangeCount=1; pli.pPushConstantRanges=&range;
  VkPipelineLayout pl; VK(vkCreatePipelineLayout(device,&pli,nullptr,&pl));
  VkComputePipelineCreateInfo ci{VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};
  ci.stage={VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,nullptr,0,VK_SHADER_STAGE_COMPUTE_BIT,shader,"main",nullptr};
  ci.layout=pl;
  VkPipeline pipe; VK(vkCreateComputePipelines(device,VK_NULL_HANDLE,1,&ci,nullptr,&pipe));
  VkDescriptorPoolSize sz{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER,2};
  VkDescriptorPoolCreateInfo dpi{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
  dpi.maxSets=1; dpi.poolSizeCount=1; dpi.pPoolSizes=&sz;
  VkDescriptorPool pool; VK(vkCreateDescriptorPool(device,&dpi,nullptr,&pool));
  VkDescriptorSetAllocateInfo sai{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
  sai.descriptorPool=pool; sai.descriptorSetCount=1; sai.pSetLayouts=&layout;
  VkDescriptorSet set; VK(vkAllocateDescriptorSets(device,&sai,&set));
  constexpr uint32_t size=1u<<20;
  VkDeviceMemory memory[2]; VkBuffer buffer[2]; uint8_t* data[2];
  VkPhysicalDeviceMemoryProperties mp; vkGetPhysicalDeviceMemoryProperties(gpu,&mp);
  for (int i=0;i<2;++i) {
    VkBufferCreateInfo bi{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
    bi.size=size; bi.usage=VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;
    VK(vkCreateBuffer(device,&bi,nullptr,&buffer[i]));
    VkMemoryRequirements req; vkGetBufferMemoryRequirements(device,buffer[i],&req);
    VkMemoryAllocateInfo mai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    mai.allocationSize=req.size;
    constexpr auto flags=VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT|VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
    for (; mai.memoryTypeIndex<mp.memoryTypeCount; ++mai.memoryTypeIndex)
      if ((req.memoryTypeBits & (1u<<mai.memoryTypeIndex)) &&
          (mp.memoryTypes[mai.memoryTypeIndex].propertyFlags&flags)==flags) break;
    if (mai.memoryTypeIndex==mp.memoryTypeCount) return 3;
    VK(vkAllocateMemory(device,&mai,nullptr,&memory[i]));
    VK(vkBindBufferMemory(device,buffer[i],memory[i],0));
    void* mapping; VK(vkMapMemory(device,memory[i],0,size,0,&mapping));
    data[i]=static_cast<uint8_t*>(mapping);
  }
  VkCommandPoolCreateInfo cpi{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
  cpi.queueFamilyIndex=family; cpi.flags=VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
  VkCommandPool cp; VK(vkCreateCommandPool(device,&cpi,nullptr,&cp));
  VkCommandBufferAllocateInfo cai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
  cai.commandPool=cp; cai.commandBufferCount=1;
  VkCommandBuffer cb; VK(vkAllocateCommandBuffers(device,&cai,&cb));
  uint32_t seed=0x12345678;
  for (unsigned i=0;i<size;++i) {
    seed=1664525u*seed+1013904223u; data[0][i]=uint8_t(seed>>24);
  }
  unsigned cases=0,bytes=0;
  for (unsigned x : {2,3}) for (unsigned y : {2,3})
  for (unsigned b=0;b<4;++b) for (unsigned center : {0,1})
  for (unsigned bias : {0,64}) for (unsigned tiles : {1,5}) {
    unsigned pixel=1u<<b, length=tiles*1024*pixel;
    memset(data[1],0xCD,length+64);
    VkDescriptorBufferInfo db[2]={{buffer[0],256,bias+length*x*y},{buffer[1],0,length}};
    for (unsigned i=0;i<2;++i) {
      VkWriteDescriptorSet write{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
      write.dstSet=set; write.dstBinding=i; write.descriptorCount=1;
      write.descriptorType=VK_DESCRIPTOR_TYPE_STORAGE_BUFFER; write.pBufferInfo=&db[i];
      vkUpdateDescriptorSets(device,1,&write,0,nullptr);
    }
    VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    VK(vkBeginCommandBuffer(cb,&begin));
    vkCmdBindPipeline(cb,VK_PIPELINE_BIND_POINT_COMPUTE,pipe);
    vkCmdBindDescriptorSets(cb,VK_PIPELINE_BIND_POINT_COMPUTE,pl,0,1,&set,0,nullptr);
    unsigned push[6]={x,y,b,tiles,bias,center};
    vkCmdPushConstants(cb,pl,VK_SHADER_STAGE_COMPUTE_BIT,0,sizeof(push),push);
    vkCmdDispatch(cb,tiles,8,1);
    VkMemoryBarrier barrier{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
    barrier.srcAccessMask=VK_ACCESS_SHADER_WRITE_BIT; barrier.dstAccessMask=VK_ACCESS_HOST_READ_BIT;
    vkCmdPipelineBarrier(cb,VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,VK_PIPELINE_STAGE_HOST_BIT,0,1,&barrier,0,nullptr,0,nullptr);
    VK(vkEndCommandBuffer(cb));
    VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    submit.commandBufferCount=1; submit.pCommandBuffers=&cb;
    VK(vkQueueSubmit(queue,1,&submit,VK_NULL_HANDLE)); VK(vkQueueWaitIdle(queue));
    unsigned sample=center*(x/2+y/2*x);
    for (unsigned i=0;i<length;++i) {
      unsigned src=256+bias+(i/pixel*x*y+sample)*pixel+i%pixel;
      if (data[1][i]!=data[0][src]) {
        printf("FAIL x=%u y=%u b=%u center=%u bias=%u byte=%u\n",x,y,b,center,bias,i);
        return 4;
      }
    }
    for (unsigned i=length;i<length+64;++i) if (data[1][i]!=0xCD) return 5;
    ++cases; bytes+=length;
  }
  vkDestroyCommandPool(device,cp,nullptr);
  vkDestroyDescriptorPool(device,pool,nullptr);
  for (int i=0;i<2;++i) {
    vkUnmapMemory(device,memory[i]); vkDestroyBuffer(device,buffer[i],nullptr);
    vkFreeMemory(device,memory[i],nullptr);
  }
  vkDestroyPipeline(device,pipe,nullptr); vkDestroyPipelineLayout(device,pl,nullptr);
  vkDestroyDescriptorSetLayout(device,layout,nullptr); vkDestroyShaderModule(device,shader,nullptr);
  vkDestroyDevice(device,nullptr); vkDestroyInstance(instance,nullptr);
  printf("PASS Vulkan downscale: %u cases, %u output bytes and canary tails\n",cases,bytes);
}
