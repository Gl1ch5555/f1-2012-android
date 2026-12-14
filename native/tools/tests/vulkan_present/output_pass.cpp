// SPDX-License-Identifier: BSD-3-Clause
// Real VK renderpass vs compute vs raw on identical padded inputs.
#include <vulkan/vulkan.h>
#include "fullscreen_cw_vs.h"
#include "apply_gamma_table_ps.h"
#include "apply_gamma_table_cs.h"
#include "renderfix_swap_raw_ps.h"
#include <array>
#include <algorithm>
#include <cassert>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <vector>
#define VK(call) do { VkResult r=(call); if (r!=VK_SUCCESS) { std::fprintf(stderr,"%d %s: %d\n",__LINE__,#call,r); std::exit(1); } } while(0)
constexpr uint32_t W=193,H=65,SW=224,SH=72;
constexpr VkFormat kOutput=VK_FORMAT_A2B10G10R10_UNORM_PACK32;
struct Buffer {VkBuffer handle; VkDeviceMemory memory;};
struct Image {VkImage handle; VkDeviceMemory memory; VkImageView view;};
constexpr VkImageSubresourceRange range{VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
constexpr VkImageSubresourceLayers layers{VK_IMAGE_ASPECT_COLOR_BIT,0,0,1};
template <size_t N> VkShaderModule MakeShader(VkDevice dev, const uint32_t (&words)[N]){
    VkShaderModuleCreateInfo s{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
    s.codeSize=sizeof(words); s.pCode=words;
    VkShaderModule m; VK(vkCreateShaderModule(dev,&s,nullptr,&m)); return m;
}
int main(){
    VkInstanceCreateInfo ci{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    VkApplicationInfo ai{VK_STRUCTURE_TYPE_APPLICATION_INFO}; ai.apiVersion=VK_API_VERSION_1_0;
    ci.pApplicationInfo=&ai;
    VkInstance instance; VK(vkCreateInstance(&ci,nullptr,&instance));
    VkPhysicalDevice gpu; uint32_t n=1;
    auto status=vkEnumeratePhysicalDevices(instance,&n,&gpu); assert(status>=0 && n);
    VkPhysicalDeviceProperties props{}; vkGetPhysicalDeviceProperties(gpu,&props);
    printf("%s\n",props.deviceName);
    VkPhysicalDeviceMemoryProperties mem{}; vkGetPhysicalDeviceMemoryProperties(gpu,&mem);
    vkGetPhysicalDeviceQueueFamilyProperties(gpu,&n,nullptr);
    std::vector<VkQueueFamilyProperties> f(n);
    vkGetPhysicalDeviceQueueFamilyProperties(gpu,&n,f.data());
    uint32_t qf=0; constexpr auto flags=VK_QUEUE_GRAPHICS_BIT|VK_QUEUE_COMPUTE_BIT;
    while(qf<n && (f[qf].queueFlags&flags)!=flags) ++qf;
    assert(qf<n);
    float priority=1.0f;
    VkDeviceQueueCreateInfo qi{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
    qi.queueFamilyIndex=qf; qi.queueCount=1; qi.pQueuePriorities=&priority;
    VkDeviceCreateInfo di{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
    di.pQueueCreateInfos=&qi; di.queueCreateInfoCount=1;
    VkDevice dev; VK(vkCreateDevice(gpu,&di,nullptr,&dev));
    VkQueue q; vkGetDeviceQueue(dev,qf,0,&q);
    auto alloc=[&](VkMemoryRequirements req,VkMemoryPropertyFlags flags) {
        VkMemoryAllocateInfo i{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        i.allocationSize=req.size;
        for(;i.memoryTypeIndex<mem.memoryTypeCount;++i.memoryTypeIndex)
          if((req.memoryTypeBits&(1u<<i.memoryTypeIndex)) &&
              (mem.memoryTypes[i.memoryTypeIndex].propertyFlags&flags)==flags) break;
        assert(i.memoryTypeIndex<mem.memoryTypeCount);
        VkDeviceMemory m; VK(vkAllocateMemory(dev,&i,nullptr,&m)); return m;
    };
    auto makebuffer=[&](uint32_t bytes,VkBufferUsageFlags usage) {
        Buffer b{};
        VkBufferCreateInfo i{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO}; i.size=bytes; i.usage=usage;
        VK(vkCreateBuffer(dev,&i,nullptr,&b.handle));
        VkMemoryRequirements req; vkGetBufferMemoryRequirements(dev,b.handle,&req);
        b.memory=alloc(req,VK_MEMORY_PROPERTY_HOST_COHERENT_BIT|VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT);
        VK(vkBindBufferMemory(dev,b.handle,b.memory,0)); return b;
    };
    auto makeimage=[&](uint32_t w,uint32_t h,VkFormat format,VkImageUsageFlags usage){
        Image b{};
        VkImageCreateInfo i{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        i.imageType=VK_IMAGE_TYPE_2D; i.format=format; i.extent={w,h,1};
        i.mipLevels=i.arrayLayers=1;i.samples=VK_SAMPLE_COUNT_1_BIT; i.usage=usage;
        VK(vkCreateImage(dev,&i,nullptr,&b.handle));
        VkMemoryRequirements req; vkGetImageMemoryRequirements(dev,b.handle,&req);
        b.memory=alloc(req,0);VK(vkBindImageMemory(dev,b.handle,b.memory,0));
        VkImageViewCreateInfo v{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        v.image=b.handle;v.viewType=VK_IMAGE_VIEW_TYPE_2D;v.format=format;v.subresourceRange=range;
        VK(vkCreateImageView(dev,&v,nullptr,&b.view));return b;
    };
    auto src=makeimage(SW,SH,VK_FORMAT_R8G8B8A8_UNORM,VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_SAMPLED_BIT);
    auto dst=makeimage(W,H,kOutput,VK_IMAGE_USAGE_STORAGE_BIT|VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT|VK_IMAGE_USAGE_TRANSFER_SRC_BIT|VK_IMAGE_USAGE_SAMPLED_BIT);
    auto upload=makebuffer(SW*SH*4,VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
    auto pixel=makebuffer(W*H*4,VK_BUFFER_USAGE_TRANSFER_DST_BIT);
    auto lut=makebuffer(256*4,VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT);
    std::array<uint32_t,256> table{};
    auto lut_r=[](unsigned x){return (x*37+17)&1023;};
    auto lut_g=[](unsigned x){return (x*4+3)&1023;};
    auto lut_b=[](unsigned x){return (1023-x*3)&1023;};
    for(unsigned i=0;i<256;++i) table[i]=lut_b(i)|(lut_g(i)<<10)|(lut_r(i)<<20);
    void* ptr; VK(vkMapMemory(dev,lut.memory,0,VK_WHOLE_SIZE,0,&ptr));
    std::memcpy(ptr,table.data(),sizeof(table)); vkUnmapMemory(dev,lut.memory);
    VkBufferViewCreateInfo bv{VK_STRUCTURE_TYPE_BUFFER_VIEW_CREATE_INFO};
    bv.buffer=lut.handle; bv.range=sizeof(table); bv.format=kOutput;
    VkBufferView lutView; VK(vkCreateBufferView(dev,&bv,nullptr,&lutView));
    constexpr VkDescriptorType types[]{VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER,VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE,VK_DESCRIPTOR_TYPE_STORAGE_IMAGE};
    std::array<VkDescriptorSetLayout,3> setLayouts{};
    std::array<VkDescriptorPoolSize,3> poolSizes{};
    for(unsigned i=0;i<3;++i){
        VkDescriptorSetLayoutBinding b{0,types[i],1,VK_SHADER_STAGE_FRAGMENT_BIT|VK_SHADER_STAGE_COMPUTE_BIT,nullptr};
        VkDescriptorSetLayoutCreateInfo l{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};l.bindingCount=1;l.pBindings=&b;
        VK(vkCreateDescriptorSetLayout(dev,&l,nullptr,&setLayouts[i]));
        poolSizes[i]={types[i],1};
    }
    VkDescriptorPoolCreateInfo dp{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
    dp.maxSets=3; dp.poolSizeCount=3; dp.pPoolSizes=poolSizes.data();
    VkDescriptorPool pool{}; VK(vkCreateDescriptorPool(dev,&dp,nullptr,&pool));
    VkDescriptorSetAllocateInfo alloc_sets{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
    alloc_sets.descriptorPool=pool;alloc_sets.descriptorSetCount=3;alloc_sets.pSetLayouts=setLayouts.data();
    std::array<VkDescriptorSet,3> sets{}; VK(vkAllocateDescriptorSets(dev,&alloc_sets,sets.data()));
    VkDescriptorImageInfo srcInfo{VK_NULL_HANDLE,src.view,VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL},dstInfo{VK_NULL_HANDLE,dst.view,VK_IMAGE_LAYOUT_GENERAL};
    std::array<VkWriteDescriptorSet,3> writes{};
    for(unsigned i=0;i<3;++i){
        auto& w=writes[i];w.sType=VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;w.dstSet=sets[i];w.descriptorCount=1;w.descriptorType=types[i];
    }
    writes[0].pTexelBufferView=&lutView;writes[1].pImageInfo=&srcInfo;writes[2].pImageInfo=&dstInfo;
    vkUpdateDescriptorSets(dev,3,writes.data(),0,nullptr);
    VkAttachmentDescription a{};
    a.format=kOutput;a.samples=VK_SAMPLE_COUNT_1_BIT; a.loadOp=VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    a.storeOp=VK_ATTACHMENT_STORE_OP_STORE; a.stencilLoadOp=VK_ATTACHMENT_LOAD_OP_DONT_CARE;
    a.stencilStoreOp=VK_ATTACHMENT_STORE_OP_DONT_CARE;
    a.initialLayout=a.finalLayout=VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
    VkAttachmentReference ref{0,a.initialLayout};
    VkSubpassDescription sub{};sub.pipelineBindPoint=VK_PIPELINE_BIND_POINT_GRAPHICS;sub.colorAttachmentCount=1;sub.pColorAttachments=&ref;
    VkSubpassDependency deps[]{
      {VK_SUBPASS_EXTERNAL,0,VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
       VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,VK_DEPENDENCY_BY_REGION_BIT},
      {0,VK_SUBPASS_EXTERNAL,VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
       VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,VK_DEPENDENCY_BY_REGION_BIT}};
    VkRenderPassCreateInfo ri{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
    ri.pAttachments=&a;ri.attachmentCount=1;ri.pSubpasses=&sub;ri.subpassCount=1;ri.pDependencies=deps;ri.dependencyCount=2;
    VkRenderPass pass;VK(vkCreateRenderPass(dev,&ri,nullptr,&pass));
    VkFramebufferCreateInfo fi{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
    fi.renderPass=pass; fi.width=W;fi.height=H;fi.layers=1;fi.attachmentCount=1;fi.pAttachments=&dst.view;
    VkFramebuffer fb; VK(vkCreateFramebuffer(dev,&fi,nullptr,&fb));
    VkPipelineLayoutCreateInfo li{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO}; li.setLayoutCount=2;li.pSetLayouts=setLayouts.data();
    VkPipelineLayout gfxLayout;VK(vkCreatePipelineLayout(dev,&li,nullptr,&gfxLayout));
    VkPushConstantRange pc{VK_SHADER_STAGE_COMPUTE_BIT,0,8};
    li.pushConstantRangeCount=1; li.pPushConstantRanges=&pc;li.setLayoutCount=3;
    VkPipelineLayout csLayout;VK(vkCreatePipelineLayout(dev,&li,nullptr,&csLayout));
    auto vs=MakeShader(dev,fullscreen_cw_vs), ps=MakeShader(dev,apply_gamma_table_ps),
         raw=MakeShader(dev,renderfix_swap_raw_ps),cs=MakeShader(dev,apply_gamma_table_cs);
    VkPipelineShaderStageCreateInfo stages[]{
        {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,nullptr,0,VK_SHADER_STAGE_VERTEX_BIT,vs,"main",nullptr},
        {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,nullptr,0,VK_SHADER_STAGE_FRAGMENT_BIT,ps,"main",nullptr}};
    VkPipelineVertexInputStateCreateInfo inputs{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
    VkPipelineInputAssemblyStateCreateInfo ia{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};ia.topology=VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
    const VkViewport viewport{0,0,float(W),float(H),0,1};const VkRect2D rect{{0,0},{W,H}};
    VkPipelineViewportStateCreateInfo vp{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
    vp.pViewports=&viewport;vp.viewportCount=1;vp.pScissors=&rect;vp.scissorCount=1;
    VkPipelineRasterizationStateCreateInfo rs{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};rs.lineWidth=1;
    VkPipelineMultisampleStateCreateInfo ms{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};ms.rasterizationSamples=VK_SAMPLE_COUNT_1_BIT;
    VkPipelineColorBlendAttachmentState mask{};mask.colorWriteMask=15;
    VkPipelineColorBlendStateCreateInfo cb{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};cb.attachmentCount=1;cb.pAttachments=&mask;
    VkGraphicsPipelineCreateInfo gp{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
    gp.stageCount=2;gp.pStages=stages;gp.pVertexInputState=&inputs;gp.pInputAssemblyState=&ia;
    gp.pViewportState=&vp;gp.pRasterizationState=&rs;gp.pMultisampleState=&ms;gp.pColorBlendState=&cb;
    gp.renderPass=pass;gp.layout=gfxLayout;
    std::array<VkPipeline,4> pipes{};
    VK(vkCreateGraphicsPipelines(dev,VK_NULL_HANDLE,1,&gp,nullptr,&pipes[0]));
    uint32_t rb=0;const VkSpecializationMapEntry ent{0,0,sizeof(rb)};
    const VkSpecializationInfo si{1,&ent,sizeof(rb),&rb};stages[1].module=raw;stages[1].pSpecializationInfo=&si;
    VK(vkCreateGraphicsPipelines(dev,VK_NULL_HANDLE,1,&gp,nullptr,&pipes[1]));
    rb=1;VK(vkCreateGraphicsPipelines(dev,VK_NULL_HANDLE,1,&gp,nullptr,&pipes[2]));
    VkComputePipelineCreateInfo cp{VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};cp.layout=csLayout;
    cp.stage={VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,nullptr,0,VK_SHADER_STAGE_COMPUTE_BIT,cs,"main",nullptr};
    VK(vkCreateComputePipelines(dev,VK_NULL_HANDLE,1,&cp,nullptr,&pipes[3]));
    VkCommandPoolCreateInfo pi{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};pi.queueFamilyIndex=qf;
    VkCommandPool cmds;VK(vkCreateCommandPool(dev,&pi,nullptr,&cmds));
    VkCommandBufferAllocateInfo ac{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};ac.commandPool=cmds;ac.commandBufferCount=1;
    VkCommandBuffer cmd;VK(vkAllocateCommandBuffers(dev,&ac,&cmd));
    auto sync_image=[&](Image b,VkImageLayout old_layout,VkImageLayout new_layout,VkPipelineStageFlags src_stage,VkPipelineStageFlags dst_stage,VkAccessFlags access_old,VkAccessFlags access_new){
        VkImageMemoryBarrier bar{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        bar.srcAccessMask=access_old;bar.dstAccessMask=access_new;bar.oldLayout=old_layout;bar.newLayout=new_layout;
        bar.srcQueueFamilyIndex=bar.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;bar.image=b.handle;bar.subresourceRange=range;
        vkCmdPipelineBarrier(cmd,src_stage,dst_stage,0,0,nullptr,0,nullptr,1,&bar);
    };
    auto finish=[&](){
        VK(vkEndCommandBuffer(cmd));VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};si.commandBufferCount=1;si.pCommandBuffers=&cmd;
        VK(vkQueueSubmit(q,1,&si,VK_NULL_HANDLE));VK(vkQueueWaitIdle(q));VK(vkResetCommandPool(dev,cmds,0));
    };
    std::vector<uint32_t> input(SW*SH);
    std::vector<uint32_t> raster;
    unsigned exact_gamma=0,raw_pixels=0,raw_rounded=0;
    for(unsigned frame=0;frame<6;++frame){
        VkCommandBufferBeginInfo b{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};VK(vkBeginCommandBuffer(cmd,&b));
        for(unsigned y=0;y<SH;++y)for(unsigned x=0;x<SW;++x){
            unsigned r=(x*3+y*7+frame*11)&255,g=(y*5+x+12)&255,b=(x*7+y+133)&255;
            input[y*SW+x]= x<W && y<H ? r|(g<<8)|(b<<16)|(255u<<24) : 0xffff00ffu;
        }
        // Keep input constant for each raster-vs-compute pair; get new values
        // for the next pair to catch reuse of stale output during the switch.
        if(frame==1||frame==5){
            for(unsigned y=0;y<H;++y)for(unsigned x=0;x<W;++x){
                unsigned seed=frame-1;
                input[y*SW+x]=( (x*3+y*7+seed*11)&255 )|(((y*5+x+12)&255)<<8)|(((x*7+y+133)&255)<<16)|(255u<<24);
            }
        }
        VK(vkMapMemory(dev,upload.memory,0,VK_WHOLE_SIZE,0,&ptr));
        std::memcpy(ptr,input.data(),input.size()*4);vkUnmapMemory(dev,upload.memory);
        VkBufferImageCopy copySrc{};copySrc.imageSubresource=layers;copySrc.imageExtent={SW,SH,1};
        constexpr auto both=VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT|VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT;
        sync_image(src,frame?VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL:VK_IMAGE_LAYOUT_UNDEFINED,
                   VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,frame?both:VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,VK_PIPELINE_STAGE_TRANSFER_BIT,frame?VK_ACCESS_SHADER_READ_BIT:0,VK_ACCESS_TRANSFER_WRITE_BIT);
        vkCmdCopyBufferToImage(cmd,upload.handle,src.handle,VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,1,&copySrc);
        sync_image(src,VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                   VK_PIPELINE_STAGE_TRANSFER_BIT,both,VK_ACCESS_TRANSFER_WRITE_BIT,VK_ACCESS_SHADER_READ_BIT);
        const std::array<unsigned,6> modes{0,3,1,2,0,3};
        const auto mode=modes[frame];
        bool compute=mode==3;
        const VkPipelineStageFlags write_stage=compute?VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT:VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
        const VkAccessFlags write_access=compute?VK_ACCESS_SHADER_WRITE_BIT:VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
        const auto write_layout=compute?VK_IMAGE_LAYOUT_GENERAL:VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
        sync_image(dst,frame?VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL:VK_IMAGE_LAYOUT_UNDEFINED,write_layout,
                   frame?VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT:VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,write_stage,
                   frame?VK_ACCESS_SHADER_READ_BIT:0,write_access);
        if(compute){
            const uint32_t size[]{W,H};
            vkCmdBindPipeline(cmd,VK_PIPELINE_BIND_POINT_COMPUTE,pipes[mode]);
            vkCmdBindDescriptorSets(cmd,VK_PIPELINE_BIND_POINT_COMPUTE,csLayout,0,3,sets.data(),0,nullptr);
            vkCmdPushConstants(cmd,csLayout,VK_SHADER_STAGE_COMPUTE_BIT,0,8,size);
            vkCmdDispatch(cmd,(W+15)/16,(H+7)/8,1);
        } else {
            VkRenderPassBeginInfo start{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
            start.renderPass=pass;start.framebuffer=fb;start.renderArea=rect;
            vkCmdBeginRenderPass(cmd,&start,VK_SUBPASS_CONTENTS_INLINE);
            vkCmdBindPipeline(cmd,VK_PIPELINE_BIND_POINT_GRAPHICS,pipes[mode]);
            const unsigned use_lut=(mode==0);
            vkCmdBindDescriptorSets(cmd,VK_PIPELINE_BIND_POINT_GRAPHICS,gfxLayout,1-use_lut,1+use_lut,sets.data()+1-use_lut,0,nullptr);
            vkCmdDraw(cmd,3,1,0,0);vkCmdEndRenderPass(cmd);
        }
        // The first transition and layout reuse match the producer. This host
        // fixture then routes the guest image to readback, not an Android swapchain.
        sync_image(dst,write_layout,VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,write_stage,VK_PIPELINE_STAGE_TRANSFER_BIT,write_access,VK_ACCESS_TRANSFER_READ_BIT);
        VkBufferImageCopy copy{};copy.imageSubresource=layers;copy.imageExtent={W,H,1};
        vkCmdCopyImageToBuffer(cmd,dst.handle,VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,pixel.handle,1,&copy);
        sync_image(dst,VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                   VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,VK_ACCESS_TRANSFER_READ_BIT,VK_ACCESS_SHADER_READ_BIT);
        VkMemoryBarrier bar{VK_STRUCTURE_TYPE_MEMORY_BARRIER};bar.srcAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT;bar.dstAccessMask=VK_ACCESS_HOST_READ_BIT;
        vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_HOST_BIT,0,1,&bar,0,nullptr,0,nullptr);
        finish();
        VK(vkMapMemory(dev,pixel.memory,0,VK_WHOLE_SIZE,0,&ptr));
        auto image=static_cast<uint32_t*>(ptr);
        auto u10=[](unsigned v){return unsigned(std::lround(v*(1023.0/255.0)));};
        for(unsigned y=0;y<H;++y)for(unsigned x=0;x<W;++x){
            const unsigned src=input[y*SW+x],r=src&255,g=(src>>8)&255,b=(src>>16)&255;
            bool apply=mode==0||mode==3;
            const auto e_r=apply?lut_r(r):u10(mode==2?b:r);
            const auto e_g=apply?lut_g(g):u10(g);
            const auto e_b=apply?lut_b(b):u10(mode==2?r:b);
            const auto actual=image[y*W+x], expected=e_r|(e_g<<10)|(e_b<<20)|(3u<<30);
            auto within_one=[](unsigned a,unsigned b) { return std::abs(int(a)-int(b))<=1; };
            bool matched=(actual==expected);
            if(!apply) {
                matched=(actual>>30)==3 && within_one(actual&1023,e_r) &&
                    within_one((actual>>10)&1023,e_g) && within_one((actual>>20)&1023,e_b);
                raw_rounded+=matched && actual!=expected;
            }
            if(!matched){
                std::fprintf(stderr,"frame %u mode %u x %u y %u: %#x vs %#x\n",frame,mode,x,y,actual,expected);
                return 1;
            }
        }
        if(mode==0)raster.assign(image,image+W*H);if(mode==3)assert(std::equal(raster.begin(),raster.end(),image));
        vkUnmapMemory(dev,pixel.memory);
        (mode==0||mode==3 ? exact_gamma : raw_pixels)+=W*H;
    }
    printf("PASS %u exact gamma pixels (raster and compute); %u raw pixels within 1 RGB code (%u rounded differently); 193x65 from padded 224x72, same output reused\n",exact_gamma,raw_pixels,raw_rounded);
    vkDestroyCommandPool(dev,cmds,nullptr);
    for(auto p:pipes)vkDestroyPipeline(dev,p,nullptr);
    for(auto m:{vs,ps,raw,cs})vkDestroyShaderModule(dev,m,nullptr);
    for(auto l:{gfxLayout,csLayout})vkDestroyPipelineLayout(dev,l,nullptr);
    vkDestroyFramebuffer(dev,fb,nullptr);vkDestroyRenderPass(dev,pass,nullptr);
    vkDestroyDescriptorPool(dev,pool,nullptr);
    for(auto l:setLayouts)vkDestroyDescriptorSetLayout(dev,l,nullptr);
    vkDestroyBufferView(dev,lutView,nullptr);
    for(auto b:{pixel,upload,lut}){vkDestroyBuffer(dev,b.handle,nullptr);vkFreeMemory(dev,b.memory,nullptr);}
    for(auto i:{src,dst}){vkDestroyImageView(dev,i.view,nullptr);vkDestroyImage(dev,i.handle,nullptr);vkFreeMemory(dev,i.memory,nullptr);}
    vkDestroyDevice(dev,nullptr);vkDestroyInstance(instance,nullptr);
}

