// SPDX-License-Identifier: BSD-3-Clause
// Host integration fixture for the actual DeferredCommandBuffer and driver cache.
#include <rex/graphics/vulkan/command_processor.h>
#include <rex/graphics/vulkan/deferred_command_buffer.h>
#include <rex/graphics/vulkan/driver_pipeline_cache.h>
#include "fullscreen_cw_vs.h"
#define XXH_INLINE_ALL
#include <xxhash.h>
#include <fstream>
#include <thread>
#include <array>
using namespace rex::graphics::vulkan;
#define VK(call) do { auto err = (call); if(err) {std::fprintf(stderr,"%d: %s -> %d\n",__LINE__,#call,err); std::exit(1);} } while(0)
int main(){
    VkInstance instance;
    VkInstanceCreateInfo ci{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    VK(vkCreateInstance(&ci,nullptr,&instance));
    VkPhysicalDevice gpu;
    uint32_t count=1;
    auto status=vkEnumeratePhysicalDevices(instance,&count,&gpu);
    assert(status>=0 && count);
    VkPhysicalDeviceProperties props{};
    vkGetPhysicalDeviceProperties(gpu,&props);
    printf("%s\n",props.deviceName);
    vkGetPhysicalDeviceQueueFamilyProperties(gpu,&count,nullptr);
    std::vector<VkQueueFamilyProperties> families(count);
    vkGetPhysicalDeviceQueueFamilyProperties(gpu,&count,families.data());
    uint32_t family=0;
    while (family<count && !(families[family].queueFlags & VK_QUEUE_GRAPHICS_BIT)) ++family;
    assert(family<count);
    float priority=1.0f;
    VkDeviceQueueCreateInfo qi{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
    qi.queueFamilyIndex=family; qi.queueCount=1; qi.pQueuePriorities=&priority;
    VkDeviceCreateInfo di{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
    di.pQueueCreateInfos=&qi; di.queueCreateInfoCount=1;
    VkDevice device; VK(vkCreateDevice(gpu,&di,nullptr,&device));
    VkQueue queue; vkGetDeviceQueue(device,family,0,&queue);
    auto hash=[](const void* p,size_t n)->uint64_t{return XXH3_64bits(p,n);};
    DriverPipelineCache cache;
    auto open_cache=[&](auto& metadata,bool warm) {
        cache.Init(device,metadata,vkGetDeviceProcAddr,"driver.dat",hash);
        assert(cache.handle() && cache.restored()==warm);
    };
    open_cache(props,false);
    VkPhysicalDeviceMemoryProperties mem{};
    vkGetPhysicalDeviceMemoryProperties(gpu,&mem);
    auto allocate=[&](auto req,VkMemoryPropertyFlags flags){
        VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        ai.allocationSize=req.size;
        for(;ai.memoryTypeIndex<mem.memoryTypeCount;++ai.memoryTypeIndex) {
            if((req.memoryTypeBits&(1u<<ai.memoryTypeIndex)) &&
              (mem.memoryTypes[ai.memoryTypeIndex].propertyFlags&flags)==flags) break;
        }
        assert(ai.memoryTypeIndex<mem.memoryTypeCount);
        VkDeviceMemory m; VK(vkAllocateMemory(device,&ai,nullptr,&m)); return m;
    };
    constexpr uint32_t W=192,H=64;
    VkImageCreateInfo ii{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    ii.imageType=VK_IMAGE_TYPE_2D; ii.format=VK_FORMAT_R8G8B8A8_UNORM;
    ii.extent={W,H,1}; ii.mipLevels=ii.arrayLayers=1; ii.samples=VK_SAMPLE_COUNT_1_BIT;
    ii.usage=VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT|VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
    VkImage image; VK(vkCreateImage(device,&ii,nullptr,&image));
    VkMemoryRequirements req;
    vkGetImageMemoryRequirements(device,image,&req);
    auto im=allocate(req,0); VK(vkBindImageMemory(device,image,im,0));
    VkBufferCreateInfo bi{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
    bi.size=W*H*4; bi.usage=VK_BUFFER_USAGE_TRANSFER_DST_BIT;
    VkBuffer buf; VK(vkCreateBuffer(device,&bi,nullptr,&buf));
    vkGetBufferMemoryRequirements(device,buf,&req);
    auto bm=allocate(req,VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT|VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
    VK(vkBindBufferMemory(device,buf,bm,0));
    VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
    vi.image=image; vi.viewType=VK_IMAGE_VIEW_TYPE_2D; vi.format=ii.format;
    vi.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
    VkImageView view; VK(vkCreateImageView(device,&vi,nullptr,&view));
    VkAttachmentDescription a{};
    a.format=ii.format; a.samples=ii.samples;
    a.loadOp=VK_ATTACHMENT_LOAD_OP_CLEAR; a.storeOp=VK_ATTACHMENT_STORE_OP_STORE;
    a.stencilLoadOp=VK_ATTACHMENT_LOAD_OP_DONT_CARE; a.stencilStoreOp=VK_ATTACHMENT_STORE_OP_DONT_CARE;
    a.finalLayout=VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
    VkAttachmentReference ref{0,VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    VkSubpassDescription sub{}; sub.colorAttachmentCount=1; sub.pColorAttachments=&ref;
    VkSubpassDependency dep{0,VK_SUBPASS_EXTERNAL,VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
        VK_PIPELINE_STAGE_TRANSFER_BIT,VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,VK_ACCESS_TRANSFER_READ_BIT,0};
    VkRenderPassCreateInfo ri{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
    ri.pAttachments=&a; ri.attachmentCount=1; ri.pSubpasses=&sub; ri.subpassCount=1;
    ri.dependencyCount=1; ri.pDependencies=&dep;
    VkRenderPass rp; VK(vkCreateRenderPass(device,&ri,nullptr,&rp));
    VkFramebufferCreateInfo fi{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
    fi.renderPass=rp; fi.attachmentCount=1; fi.pAttachments=&view;
    fi.width=W; fi.height=H; fi.layers=1;
    VkFramebuffer fb; VK(vkCreateFramebuffer(device,&fi,nullptr,&fb));
    VkPipelineLayoutCreateInfo li{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    VkPipelineLayout layout; VK(vkCreatePipelineLayout(device,&li,nullptr,&layout));
    auto module=[&](const uint32_t* code,size_t bytes) {
        VkShaderModuleCreateInfo s{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
        s.codeSize=bytes; s.pCode=code;
        VkShaderModule sh; VK(vkCreateShaderModule(device,&s,nullptr,&sh)); return sh;
    };
    std::ifstream in("green.spv",std::ios::binary|std::ios::ate);
    assert(in && in.tellg()>0); std::vector<uint32_t> frag(size_t(in.tellg())/4);
    in.seekg(0); in.read(reinterpret_cast<char*>(frag.data()),frag.size()*4); assert(in);
    auto vs=module(fullscreen_cw_vs,sizeof(fullscreen_cw_vs)), fs=module(frag.data(),frag.size()*4);
    VkPipelineShaderStageCreateInfo shaders[]={
        {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,nullptr,0,VK_SHADER_STAGE_VERTEX_BIT,vs,"main",nullptr},
        {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,nullptr,0,VK_SHADER_STAGE_FRAGMENT_BIT,fs,"main",nullptr}};
    VkPipelineVertexInputStateCreateInfo inputs{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
    VkPipelineInputAssemblyStateCreateInfo assembly{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};
    assembly.topology=VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
    VkViewport vp{0,0,float(W),float(H),0,1};
    VkPipelineViewportStateCreateInfo viewport{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
    viewport.viewportCount=viewport.scissorCount=1; viewport.pViewports=&vp;
    VkPipelineRasterizationStateCreateInfo raster{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
    raster.lineWidth=1.0f;
    VkPipelineMultisampleStateCreateInfo ms{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
    ms.rasterizationSamples=ii.samples;
    VkPipelineColorBlendAttachmentState mask{}; mask.colorWriteMask=15;
    VkPipelineColorBlendStateCreateInfo blend{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
    blend.pAttachments=&mask; blend.attachmentCount=1;
    VkDynamicState dyn=VK_DYNAMIC_STATE_SCISSOR;
    VkPipelineDynamicStateCreateInfo dynamic{VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO};
    dynamic.dynamicStateCount=1; dynamic.pDynamicStates=&dyn;
    VkGraphicsPipelineCreateInfo p{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
    p.stageCount=2; p.pStages=shaders; p.pVertexInputState=&inputs; p.pInputAssemblyState=&assembly;
    p.pViewportState=&viewport; p.pRasterizationState=&raster; p.pMultisampleState=&ms;
    p.pColorBlendState=&blend; p.pDynamicState=&dynamic; p.layout=layout; p.renderPass=rp;
    VkCommandPoolCreateInfo poolinfo{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
    poolinfo.queueFamilyIndex=family;
    VkCommandPool pool; VK(vkCreateCommandPool(device,&poolinfo,nullptr,&pool));
    VkCommandBufferAllocateInfo alloc{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
    alloc.commandPool=pool; alloc.commandBufferCount=1;
    VkCommandBuffer cmd; VK(vkAllocateCommandBuffers(device,&alloc,&cmd));
    VulkanCommandProcessor host;
    DeferredCommandBuffer stream(host,16);
    for(int warm=0;warm<2;++warm) {
        std::atomic<VkPipeline> pending{VK_NULL_HANDLE},failed{VK_NULL_HANDLE};
        VkRenderPassBeginInfo begin{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
        begin.renderPass=rp; begin.framebuffer=fb; begin.renderArea={{0,0},{W,H}};
        VkClearValue black{}; black.color.float32[3]=1;
        begin.clearValueCount=1; begin.pClearValues=&black;
        stream.Reset();
        stream.CmdVkBeginRenderPass(&begin,VK_SUBPASS_CONTENTS_INLINE);
        auto draw=[&](int x,VkPipeline direct,const std::atomic<VkPipeline>* slot){
            VkRect2D rect{{x,0},{64,H}};
            stream.CmdVkSetScissor(0,1,&rect);
            stream.CmdVkBindPipeline(VK_PIPELINE_BIND_POINT_GRAPHICS,direct,slot);
            stream.CmdVkDraw(3,1,0,0);
        };
        draw(0,VK_NULL_HANDLE,&pending);   // recorded BEFORE compiler completes
        draw(64,VK_NULL_HANDLE,&failed);   // must NOT reuse previous green shader
        std::thread worker([&]{
            VkPipeline pipe;
            VK(vkCreateGraphicsPipelines(device,cache.handle(),1,&p,nullptr,&pipe));
            pending.store(pipe,std::memory_order_release);
        });
        worker.join();
        draw(128,pending.load(),nullptr);  // regular binding recovers draw
        stream.CmdVkEndRenderPass();
        VkCommandBufferBeginInfo cb{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        VK(vkBeginCommandBuffer(cmd,&cb));
        stream.Execute(cmd);
        VkBufferImageCopy copy{};
        copy.imageSubresource={VK_IMAGE_ASPECT_COLOR_BIT,0,0,1}; copy.imageExtent=ii.extent;
        vkCmdCopyImageToBuffer(cmd,image,a.finalLayout,buf,1,&copy);
        VkMemoryBarrier bar{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
        bar.srcAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT; bar.dstAccessMask=VK_ACCESS_HOST_READ_BIT;
        vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_HOST_BIT,
                             0,1,&bar,0,nullptr,0,nullptr);
        VK(vkEndCommandBuffer(cmd));
        VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO}; submit.commandBufferCount=1;
        submit.pCommandBuffers=&cmd; VK(vkQueueSubmit(queue,1,&submit,VK_NULL_HANDLE));
        VK(vkQueueWaitIdle(queue));
        void* data; VK(vkMapMemory(device,bm,0,bi.size,0,&data));
        auto bytes=static_cast<uint8_t*>(data);
        for(unsigned i=0;i<W*H;++i) {
            const bool green=i%W<64 || i%W>=128;
            assert(bytes[4*i]==0 && bytes[4*i+1]==(green?255:0) && bytes[4*i+2]==0 && bytes[4*i+3]==255);
        }
        vkUnmapMemory(device,bm);
        printf("PASS %s: %u exact pixels, deferred green / failed black / direct green\n",warm?"warm":"cold",W*H);
        VK(vkResetCommandPool(device,pool,0));
        vkDestroyPipeline(device,pending.load(),nullptr);
        assert(cache.Save()); cache.Shutdown(); open_cache(props,true);
    }
    cache.Shutdown();
    auto other=props; other.driverVersion^=1; open_cache(other,false); cache.Shutdown();
    other=props; other.pipelineCacheUUID[0]^=1; open_cache(other,false); cache.Shutdown();
    std::ofstream("driver.dat",std::ios::binary|std::ios::app).put('x');
    open_cache(props,false); cache.Shutdown();
    std::ofstream("driver.dat",std::ios::binary|std::ios::trunc).put('x');
    open_cache(props,false); cache.Shutdown();
    puts("PASS driver cache: save/restore, reject foreign driver, UUID, excess bytes and truncation");
    vkDestroyCommandPool(device,pool,nullptr);
    vkDestroyShaderModule(device,vs,nullptr); vkDestroyShaderModule(device,fs,nullptr);
    vkDestroyPipelineLayout(device,layout,nullptr);
    vkDestroyFramebuffer(device,fb,nullptr); vkDestroyRenderPass(device,rp,nullptr);
    vkDestroyImageView(device,view,nullptr); vkDestroyImage(device,image,nullptr);
    vkDestroyBuffer(device,buf,nullptr); vkFreeMemory(device,im,nullptr); vkFreeMemory(device,bm,nullptr);
    vkDestroyDevice(device,nullptr); vkDestroyInstance(instance,nullptr);
}

