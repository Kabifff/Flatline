#include "vkbench.h"
#include "kernels.h"
#include <array>
#include <chrono>
#include <cmath>
#include <cstring>
#include <stdexcept>
#include <vulkan/vulkan.h>

namespace lp {
static const uint32_t FULL_VERT[] = {
#include "shaders/full.vert.inc"
};
static const uint32_t MARCH_FRAG[] = {
#include "shaders/march.frag.inc"
};
static const uint32_t MESH_VERT[] = {
#include "shaders/mesh.vert.inc"
};
static const uint32_t MESH_FRAG[] = {
#include "shaders/mesh.frag.inc"
};
static const uint32_t RAYS_COMP[] = {
#include "shaders/rays.comp.inc"
};
static const uint32_t CHECK_COMP[] = {
#include "shaders/check.comp.inc"
};

static void ok(VkResult r, const char* what) { if (r != VK_SUCCESS) throw std::runtime_error(std::string(what) + " failed (" + std::to_string(r) + ")"); }
static const uint32_t INSTANCES = 600, CHECK_ITEMS = 65536, CHECK_ROUNDS = 512;
static const VkFormat COLOR = VK_FORMAT_R8G8B8A8_UNORM, DEPTH = VK_FORMAT_D16_UNORM;
struct Push { float m[16]; float t, aspect; };
struct Buffer { VkBuffer b = VK_NULL_HANDLE; VkDeviceMemory m = VK_NULL_HANDLE; void* p = nullptr; VkDeviceAddress addr = 0; };
struct Image { VkImage i = VK_NULL_HANDLE; VkDeviceMemory m = VK_NULL_HANDLE; VkImageView v = VK_NULL_HANDLE; };

struct VkImpl {
    VkInstance inst = VK_NULL_HANDLE; VkPhysicalDevice phys = VK_NULL_HANDLE; VkDevice dev = VK_NULL_HANDLE; VkQueue queue = VK_NULL_HANDLE; uint32_t family = 0;
    VkPhysicalDeviceMemoryProperties mem{}; VkCommandPool pool = VK_NULL_HANDLE; VkCommandBuffer cmd = VK_NULL_HANDLE; VkFence fence = VK_NULL_HANDLE;
    VkPipelineLayout gfxLayout = VK_NULL_HANDLE, rtLayout = VK_NULL_HANDLE, chkLayout = VK_NULL_HANDLE; VkRenderPass pass = VK_NULL_HANDLE;
    VkPipeline march = VK_NULL_HANDLE, mesh = VK_NULL_HANDLE, rt = VK_NULL_HANDLE, chk = VK_NULL_HANDLE;
    VkDescriptorPool dpool = VK_NULL_HANDLE; VkDescriptorSetLayout rtSetL = VK_NULL_HANDLE, chkSetL = VK_NULL_HANDLE; VkDescriptorSet rtSet = VK_NULL_HANDLE, chkSet = VK_NULL_HANDLE;
    Buffer verts, index, inst_, scratch, blasB, tlasB, chkB; uint32_t indexCount = 0, vertCount = 0;
    VkAccelerationStructureKHR blas = VK_NULL_HANDLE, tlas = VK_NULL_HANDLE; VkDeviceSize blasScratch = 0, tlasScratch = 0; uint32_t scratchAlign = 1;
    PFN_vkCreateAccelerationStructureKHR createAS = nullptr; PFN_vkDestroyAccelerationStructureKHR destroyAS = nullptr; PFN_vkCmdBuildAccelerationStructuresKHR buildAS = nullptr;
    PFN_vkGetAccelerationStructureBuildSizesKHR sizesAS = nullptr; PFN_vkGetAccelerationStructureDeviceAddressKHR addrAS = nullptr;
    bool addresses = false;

    ~VkImpl() {
        if (dev) {
            vkDeviceWaitIdle(dev);
            if (tlas) destroyAS(dev, tlas, nullptr);
            if (blas) destroyAS(dev, blas, nullptr);
            for (Buffer* b : {&verts, &index, &inst_, &scratch, &blasB, &tlasB, &chkB}) drop(*b);
            for (VkPipeline p : {march, mesh, rt, chk}) vkDestroyPipeline(dev, p, nullptr);
            for (VkPipelineLayout l : {gfxLayout, rtLayout, chkLayout}) vkDestroyPipelineLayout(dev, l, nullptr);
            vkDestroyRenderPass(dev, pass, nullptr); vkDestroyDescriptorPool(dev, dpool, nullptr);
            vkDestroyDescriptorSetLayout(dev, rtSetL, nullptr); vkDestroyDescriptorSetLayout(dev, chkSetL, nullptr);
            vkDestroyFence(dev, fence, nullptr); vkDestroyCommandPool(dev, pool, nullptr); vkDestroyDevice(dev, nullptr);
        }
        if (inst) vkDestroyInstance(inst, nullptr);
    }
    uint32_t memType(uint32_t bits, VkMemoryPropertyFlags want) {
        for (uint32_t i = 0; i < mem.memoryTypeCount; i++) if ((bits >> i & 1) && (mem.memoryTypes[i].propertyFlags & want) == want) return i;
        throw std::runtime_error("No suitable GPU memory");
    }
    Buffer buffer(VkDeviceSize size, VkBufferUsageFlags use, bool host, bool address = false) {
        Buffer b; VkBufferCreateInfo ci{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO}; ci.size = size; ci.usage = use | (address ? VK_BUFFER_USAGE_SHADER_DEVICE_ADDRESS_BIT : 0);
        ok(vkCreateBuffer(dev, &ci, nullptr, &b.b), "Buffer"); VkMemoryRequirements r; vkGetBufferMemoryRequirements(dev, b.b, &r);
        VkMemoryAllocateFlagsInfo fi{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_FLAGS_INFO}; fi.flags = VK_MEMORY_ALLOCATE_DEVICE_ADDRESS_BIT;
        VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO}; ai.allocationSize = r.size; if (address) ai.pNext = &fi;
        ai.memoryTypeIndex = memType(r.memoryTypeBits, host ? VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT : 0);
        if (vkAllocateMemory(dev, &ai, nullptr, &b.m) != VK_SUCCESS) { drop(b); throw std::runtime_error("Out of GPU memory"); }
        ok(vkBindBufferMemory(dev, b.b, b.m, 0), "Bind buffer");
        if (host) ok(vkMapMemory(dev, b.m, 0, VK_WHOLE_SIZE, 0, &b.p), "Map");
        if (address) { VkBufferDeviceAddressInfo a{VK_STRUCTURE_TYPE_BUFFER_DEVICE_ADDRESS_INFO}; a.buffer = b.b; b.addr = vkGetBufferDeviceAddressPtr(dev, &a); }
        return b;
    }
    PFN_vkGetBufferDeviceAddress vkGetBufferDeviceAddressPtr = nullptr;
    void drop(Buffer& b) { if (b.b) vkDestroyBuffer(dev, b.b, nullptr); if (b.m) vkFreeMemory(dev, b.m, nullptr); b = {}; }
    Image image(int w, int h, VkFormat f, VkImageUsageFlags use, VkImageAspectFlags aspect) {
        Image im; VkImageCreateInfo ci{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO}; ci.imageType = VK_IMAGE_TYPE_2D; ci.format = f; ci.extent = {uint32_t(w), uint32_t(h), 1};
        ci.mipLevels = ci.arrayLayers = 1; ci.samples = VK_SAMPLE_COUNT_1_BIT; ci.usage = use; ok(vkCreateImage(dev, &ci, nullptr, &im.i), "Image");
        VkMemoryRequirements r; vkGetImageMemoryRequirements(dev, im.i, &r); VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO}; ai.allocationSize = r.size; ai.memoryTypeIndex = memType(r.memoryTypeBits, 0);
        if (vkAllocateMemory(dev, &ai, nullptr, &im.m) != VK_SUCCESS) { drop(im); throw std::runtime_error("Out of GPU memory"); }
        ok(vkBindImageMemory(dev, im.i, im.m, 0), "Bind image");
        VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO}; vi.image = im.i; vi.viewType = VK_IMAGE_VIEW_TYPE_2D; vi.format = f; vi.subresourceRange = {aspect, 0, 1, 0, 1};
        ok(vkCreateImageView(dev, &vi, nullptr, &im.v), "Image view"); return im;
    }
    void drop(Image& i) { if (i.v) vkDestroyImageView(dev, i.v, nullptr); if (i.i) vkDestroyImage(dev, i.i, nullptr); if (i.m) vkFreeMemory(dev, i.m, nullptr); i = {}; }
    template <size_t N> VkPipelineShaderStageCreateInfo stage(const uint32_t (&code)[N], VkShaderStageFlagBits s, VkShaderModule& m) {
        VkShaderModuleCreateInfo ci{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO}; ci.codeSize = N * 4; ci.pCode = code; ok(vkCreateShaderModule(dev, &ci, nullptr, &m), "Shader");
        VkPipelineShaderStageCreateInfo p{VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO}; p.stage = s; p.module = m; p.pName = "main"; return p;
    }
    void begin() { ok(vkResetCommandBuffer(cmd, 0), "Reset"); VkCommandBufferBeginInfo b{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO}; b.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT; ok(vkBeginCommandBuffer(cmd, &b), "Begin"); }
    void submit() {
        ok(vkEndCommandBuffer(cmd), "Record"); VkSubmitInfo s{VK_STRUCTURE_TYPE_SUBMIT_INFO}; s.commandBufferCount = 1; s.pCommandBuffers = &cmd;
        ok(vkResetFences(dev, 1, &fence), "Fence"); ok(vkQueueSubmit(queue, 1, &s, fence), "Submit"); ok(vkWaitForFences(dev, 1, &fence, VK_TRUE, 20'000'000'000ull), "GPU work");
    }
    void barrier(VkPipelineStageFlags a, VkAccessFlags aa, VkPipelineStageFlags b, VkAccessFlags ba) { VkMemoryBarrier m{VK_STRUCTURE_TYPE_MEMORY_BARRIER}; m.srcAccessMask = aa; m.dstAccessMask = ba; vkCmdPipelineBarrier(cmd, a, b, 0, 1, &m, 0, nullptr, 0, nullptr); }
    void layout(VkImage im, VkImageLayout from, VkImageLayout to, VkAccessFlags aa, VkAccessFlags ba, VkPipelineStageFlags a, VkPipelineStageFlags b) {
        VkImageMemoryBarrier m{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER}; m.oldLayout = from; m.newLayout = to; m.srcAccessMask = aa; m.dstAccessMask = ba; m.srcQueueFamilyIndex = m.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
        m.image = im; m.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1}; vkCmdPipelineBarrier(cmd, a, b, 0, 0, nullptr, 0, nullptr, 1, &m);
    }
    VkPipeline computePipe(VkPipelineShaderStageCreateInfo s, VkShaderModule m, VkPipelineLayout l) {
        VkComputePipelineCreateInfo c{VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO}; c.stage = s; c.layout = l; VkPipeline p = VK_NULL_HANDLE;
        VkResult r = vkCreateComputePipelines(dev, VK_NULL_HANDLE, 1, &c, nullptr, &p); vkDestroyShaderModule(dev, m, nullptr); ok(r, "Compute pipeline"); return p;
    }
    void setLayout(std::vector<VkDescriptorType> types, uint32_t pushSize, VkDescriptorSetLayout& sl, VkPipelineLayout& pl) {
        std::vector<VkDescriptorSetLayoutBinding> b; for (uint32_t i = 0; i < types.size(); i++) b.push_back({i, types[i], 1, VK_SHADER_STAGE_COMPUTE_BIT, nullptr});
        VkDescriptorSetLayoutCreateInfo li{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO}; li.bindingCount = uint32_t(b.size()); li.pBindings = b.data(); ok(vkCreateDescriptorSetLayout(dev, &li, nullptr, &sl), "Set layout");
        VkPushConstantRange pc{VK_SHADER_STAGE_COMPUTE_BIT, 0, pushSize}; VkPipelineLayoutCreateInfo pi{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO}; pi.setLayoutCount = 1; pi.pSetLayouts = &sl; pi.pushConstantRangeCount = 1; pi.pPushConstantRanges = &pc;
        ok(vkCreatePipelineLayout(dev, &pi, nullptr, &pl), "Layout");
    }
    VkDescriptorSet set(VkDescriptorSetLayout l) { VkDescriptorSetAllocateInfo a{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO}; a.descriptorPool = dpool; a.descriptorSetCount = 1; a.pSetLayouts = &l; VkDescriptorSet s; ok(vkAllocateDescriptorSets(dev, &a, &s), "Descriptor set"); return s; }

    void buildMesh() {
        const int a = 96, b = 24; std::vector<float> f; std::vector<uint16_t> ix;
        for (int u = 0; u < a; u++) for (int v = 0; v < b; v++) { double p = u*2*M_PI/a, q = v*2*M_PI/b, nx = cos(p)*cos(q), ny = sin(q), nz = sin(p)*cos(q); for (double x : {cos(p)+.35*nx, .35*ny, sin(p)+.35*nz, nx, ny, nz}) f.push_back(float(x)); }
        for (int u = 0; u < a; u++) for (int v = 0; v < b; v++) { int p = u*b+v, q = (u+1)%a*b+v, r = u*b+(v+1)%b, s = (u+1)%a*b+(v+1)%b; for (int x : {p, r, q, q, r, s}) ix.push_back(uint16_t(x)); }
        VkBufferUsageFlags as = rayTracing ? VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR : 0;
        verts = buffer(f.size() * 4, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | as, true, rayTracing); memcpy(verts.p, f.data(), f.size() * 4);
        index = buffer(ix.size() * 2, VK_BUFFER_USAGE_INDEX_BUFFER_BIT | as, true, rayTracing); memcpy(index.p, ix.data(), ix.size() * 2);
        indexCount = uint32_t(ix.size()); vertCount = a * b;
    }
    bool rayTracing = false;

    void buildRaster() {
        VkAttachmentDescription at[2]{}; at[0].format = COLOR; at[1].format = DEPTH;
        for (auto& x : at) { x.samples = VK_SAMPLE_COUNT_1_BIT; x.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR; x.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE; x.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE; }
        at[0].storeOp = VK_ATTACHMENT_STORE_OP_STORE; at[1].storeOp = VK_ATTACHMENT_STORE_OP_DONT_CARE; at[0].finalLayout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL; at[1].finalLayout = VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;
        VkAttachmentReference cr{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL}, dr{1, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL};
        VkSubpassDescription sp{}; sp.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS; sp.colorAttachmentCount = 1; sp.pColorAttachments = &cr; sp.pDepthStencilAttachment = &dr;
        VkSubpassDependency dep{0, VK_SUBPASS_EXTERNAL, VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT, 0};
        VkRenderPassCreateInfo ri{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO}; ri.attachmentCount = 2; ri.pAttachments = at; ri.subpassCount = 1; ri.pSubpasses = &sp; ri.dependencyCount = 1; ri.pDependencies = &dep; ok(vkCreateRenderPass(dev, &ri, nullptr, &pass), "Render pass");
        VkPushConstantRange pc{VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(Push)}; VkPipelineLayoutCreateInfo pi{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO}; pi.pushConstantRangeCount = 1; pi.pPushConstantRanges = &pc; ok(vkCreatePipelineLayout(dev, &pi, nullptr, &gfxLayout), "Layout");
        for (int k = 0; k < 2; k++) {
            VkShaderModule m[2]; VkPipelineShaderStageCreateInfo st[2] = {k ? stage(MESH_VERT, VK_SHADER_STAGE_VERTEX_BIT, m[0]) : stage(FULL_VERT, VK_SHADER_STAGE_VERTEX_BIT, m[0]), k ? stage(MESH_FRAG, VK_SHADER_STAGE_FRAGMENT_BIT, m[1]) : stage(MARCH_FRAG, VK_SHADER_STAGE_FRAGMENT_BIT, m[1])};
            VkVertexInputBindingDescription vb{0, 24, VK_VERTEX_INPUT_RATE_VERTEX}; VkVertexInputAttributeDescription va[2] = {{0, 0, VK_FORMAT_R32G32B32_SFLOAT, 0}, {1, 0, VK_FORMAT_R32G32B32_SFLOAT, 12}};
            VkPipelineVertexInputStateCreateInfo vi{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO}; if (k) { vi.vertexBindingDescriptionCount = 1; vi.pVertexBindingDescriptions = &vb; vi.vertexAttributeDescriptionCount = 2; vi.pVertexAttributeDescriptions = va; }
            VkPipelineInputAssemblyStateCreateInfo ia{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO}; ia.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
            VkPipelineViewportStateCreateInfo vp{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO}; vp.viewportCount = vp.scissorCount = 1;
            VkPipelineRasterizationStateCreateInfo rs{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO}; rs.lineWidth = 1;
            VkPipelineMultisampleStateCreateInfo ms{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO}; ms.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
            VkPipelineDepthStencilStateCreateInfo ds{VK_STRUCTURE_TYPE_PIPELINE_DEPTH_STENCIL_STATE_CREATE_INFO}; ds.depthTestEnable = ds.depthWriteEnable = k; ds.depthCompareOp = VK_COMPARE_OP_LESS;
            VkPipelineColorBlendAttachmentState ba{}; ba.colorWriteMask = 15; VkPipelineColorBlendStateCreateInfo cb{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO}; cb.attachmentCount = 1; cb.pAttachments = &ba;
            VkDynamicState dy[2] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR}; VkPipelineDynamicStateCreateInfo di{VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO}; di.dynamicStateCount = 2; di.pDynamicStates = dy;
            VkGraphicsPipelineCreateInfo g{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO}; g.stageCount = 2; g.pStages = st; g.pVertexInputState = &vi; g.pInputAssemblyState = &ia; g.pViewportState = &vp; g.pRasterizationState = &rs; g.pMultisampleState = &ms; g.pDepthStencilState = &ds; g.pColorBlendState = &cb; g.pDynamicState = &di; g.layout = gfxLayout; g.renderPass = pass;
            VkResult r = vkCreateGraphicsPipelines(dev, VK_NULL_HANDLE, 1, &g, nullptr, k ? &mesh : &march); for (auto x : m) vkDestroyShaderModule(dev, x, nullptr); ok(r, "Graphics pipeline");
        }
    }

    VkAccelerationStructureGeometryKHR blasGeo() {
        VkAccelerationStructureGeometryKHR g{VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_KHR}; g.geometryType = VK_GEOMETRY_TYPE_TRIANGLES_KHR; g.flags = VK_GEOMETRY_OPAQUE_BIT_KHR; auto& t = g.geometry.triangles; t = {VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_TRIANGLES_DATA_KHR};
        t.vertexFormat = VK_FORMAT_R32G32B32_SFLOAT; t.vertexData.deviceAddress = verts.addr; t.vertexStride = 24; t.maxVertex = vertCount - 1; t.indexType = VK_INDEX_TYPE_UINT16; t.indexData.deviceAddress = index.addr; return g;
    }
    VkAccelerationStructureGeometryKHR tlasGeo() {
        VkAccelerationStructureGeometryKHR g{VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_KHR}; g.geometryType = VK_GEOMETRY_TYPE_INSTANCES_KHR; g.flags = VK_GEOMETRY_OPAQUE_BIT_KHR; g.geometry.instances = {VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_GEOMETRY_INSTANCES_DATA_KHR}; g.geometry.instances.data.deviceAddress = inst_.addr; return g;
    }
    VkAccelerationStructureBuildGeometryInfoKHR info(bool top, const VkAccelerationStructureGeometryKHR* g) {
        VkAccelerationStructureBuildGeometryInfoKHR b{VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_BUILD_GEOMETRY_INFO_KHR}; b.type = top ? VK_ACCELERATION_STRUCTURE_TYPE_TOP_LEVEL_KHR : VK_ACCELERATION_STRUCTURE_TYPE_BOTTOM_LEVEL_KHR;
        b.flags = top ? VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_BUILD_BIT_KHR : VK_BUILD_ACCELERATION_STRUCTURE_PREFER_FAST_TRACE_BIT_KHR; b.mode = VK_BUILD_ACCELERATION_STRUCTURE_MODE_BUILD_KHR; b.geometryCount = 1; b.pGeometries = g;
        b.dstAccelerationStructure = top ? tlas : blas; b.scratchData.deviceAddress = (scratch.addr + scratchAlign - 1) / scratchAlign * scratchAlign; return b;
    }
    VkAccelerationStructureKHR makeAS(bool top, uint32_t prims, Buffer& store, VkDeviceSize& scratchSize) {
        auto g = top ? tlasGeo() : blasGeo(); auto b = info(top, &g); VkAccelerationStructureBuildSizesInfoKHR s{VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_BUILD_SIZES_INFO_KHR}; sizesAS(dev, VK_ACCELERATION_STRUCTURE_BUILD_TYPE_DEVICE_KHR, &b, &prims, &s);
        store = buffer(s.accelerationStructureSize, VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_STORAGE_BIT_KHR, false, true); scratchSize = s.buildScratchSize;
        VkAccelerationStructureCreateInfoKHR c{VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_CREATE_INFO_KHR}; c.buffer = store.b; c.size = s.accelerationStructureSize; c.type = b.type; VkAccelerationStructureKHR a; ok(createAS(dev, &c, nullptr, &a), "Acceleration structure"); return a;
    }
    void cmdBuild(bool top, uint32_t prims) {
        auto g = top ? tlasGeo() : blasGeo(); auto b = info(top, &g); VkAccelerationStructureBuildRangeInfoKHR r{prims, 0, 0, 0}; const VkAccelerationStructureBuildRangeInfoKHR* pr = &r; buildAS(cmd, 1, &b, &pr);
        barrier(VK_PIPELINE_STAGE_ACCELERATION_STRUCTURE_BUILD_BIT_KHR, VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR, VK_PIPELINE_STAGE_ACCELERATION_STRUCTURE_BUILD_BIT_KHR | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_ACCELERATION_STRUCTURE_READ_BIT_KHR | VK_ACCESS_ACCELERATION_STRUCTURE_WRITE_BIT_KHR);
    }
    void buildRays() {
        inst_ = buffer(INSTANCES * sizeof(VkAccelerationStructureInstanceKHR), VK_BUFFER_USAGE_ACCELERATION_STRUCTURE_BUILD_INPUT_READ_ONLY_BIT_KHR, true, true);
        blas = makeAS(false, indexCount / 3, blasB, blasScratch); tlas = makeAS(true, INSTANCES, tlasB, tlasScratch);
        scratch = buffer(std::max(blasScratch, tlasScratch) + scratchAlign, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, false, true);
        begin(); cmdBuild(false, indexCount / 3); submit();
        setLayout({VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE}, sizeof(Push), rtSetL, rtLayout);
        VkShaderModule m; auto s = stage(RAYS_COMP, VK_SHADER_STAGE_COMPUTE_BIT, m); rt = computePipe(s, m, rtLayout); rtSet = set(rtSetL);
        VkWriteDescriptorSetAccelerationStructureKHR wa{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET_ACCELERATION_STRUCTURE_KHR}; wa.accelerationStructureCount = 1; wa.pAccelerationStructures = &tlas;
        VkWriteDescriptorSet w{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET}; w.pNext = &wa; w.dstSet = rtSet; w.descriptorCount = 1; w.descriptorType = VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR; vkUpdateDescriptorSets(dev, 1, &w, 0, nullptr);
    }
    void moveInstances(float t) {
        VkAccelerationStructureDeviceAddressInfoKHR ai{VK_STRUCTURE_TYPE_ACCELERATION_STRUCTURE_DEVICE_ADDRESS_INFO_KHR}; ai.accelerationStructure = blas; auto ref = addrAS(dev, &ai);
        auto* p = static_cast<VkAccelerationStructureInstanceKHR*>(inst_.p);
        for (uint32_t k = 0; k < INSTANCES; k++) {
            float i = float(k), a = i*2.39996f + t*.1f, r = 1.5f + sqrtf(i)*.45f, s = t + i, c1 = cosf(s), s1 = sinf(s), c2 = cosf(s*.7f), s2 = sinf(s*.7f), z = .28f;
            VkAccelerationStructureInstanceKHR n{}; float M[3][4] = {{c1*z, -s1*c2*z, s1*s2*z, cosf(a)*r}, {s1*z, c1*c2*z, -c1*s2*z, sinf(i*.7f + t)*1.6f}, {0, s2*z, c2*z, sinf(a)*r}};
            memcpy(n.transform.matrix, M, sizeof M); n.mask = 0xff; n.flags = VK_GEOMETRY_INSTANCE_TRIANGLE_FACING_CULL_DISABLE_BIT_KHR; n.accelerationStructureReference = ref; memcpy(p + k, &n, sizeof n);
        }
    }
};

static bool hasExt(VkPhysicalDevice p, const char* n) {
    uint32_t c = 0; vkEnumerateDeviceExtensionProperties(p, nullptr, &c, nullptr); std::vector<VkExtensionProperties> e(c); vkEnumerateDeviceExtensionProperties(p, nullptr, &c, e.data());
    for (auto& x : e) if (!strcmp(x.extensionName, n)) return true;
    return false;
}

VkBench::VkBench() : d(new VkImpl) {
    try {
        VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO}; app.pApplicationName = "Flatline"; app.apiVersion = VK_API_VERSION_1_2;
        VkInstanceCreateInfo ii{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO}; ii.pApplicationInfo = &app; ok(vkCreateInstance(&ii, nullptr, &d->inst), "Vulkan");
        uint32_t n = 1; vkEnumeratePhysicalDevices(d->inst, &n, &d->phys); if (!n || !d->phys) throw std::runtime_error("No Vulkan GPU");
        VkPhysicalDeviceProperties pr; vkGetPhysicalDeviceProperties(d->phys, &pr); name = std::string(pr.deviceName) + " · Vulkan " + std::to_string(VK_API_VERSION_MAJOR(pr.apiVersion)) + "." + std::to_string(VK_API_VERSION_MINOR(pr.apiVersion)) + " · driver " + std::to_string(pr.driverVersion);
        vkGetPhysicalDeviceMemoryProperties(d->phys, &d->mem);
        uint32_t qn = 0; vkGetPhysicalDeviceQueueFamilyProperties(d->phys, &qn, nullptr); std::vector<VkQueueFamilyProperties> q(qn); vkGetPhysicalDeviceQueueFamilyProperties(d->phys, &qn, q.data());
        bool found = false; for (uint32_t i = 0; i < qn && !found; i++) if ((q[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) && (q[i].queueFlags & VK_QUEUE_COMPUTE_BIT)) { d->family = i; found = true; }
        if (!found) throw std::runtime_error("No usable GPU queue");

        VkPhysicalDeviceRayQueryFeaturesKHR rq{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_RAY_QUERY_FEATURES_KHR}; VkPhysicalDeviceAccelerationStructureFeaturesKHR as{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ACCELERATION_STRUCTURE_FEATURES_KHR}; as.pNext = &rq;
        VkPhysicalDeviceBufferDeviceAddressFeatures ba{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_BUFFER_DEVICE_ADDRESS_FEATURES}; ba.pNext = &as; VkPhysicalDeviceFeatures2 f2{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2}; f2.pNext = &ba;
        const char* ext[] = {VK_KHR_ACCELERATION_STRUCTURE_EXTENSION_NAME, VK_KHR_RAY_QUERY_EXTENSION_NAME, VK_KHR_DEFERRED_HOST_OPERATIONS_EXTENSION_NAME};
        bool rt = pr.apiVersion >= VK_API_VERSION_1_2; for (auto e : ext) rt = rt && hasExt(d->phys, e);
        if (rt) {
            vkGetPhysicalDeviceFeatures2(d->phys, &f2); rt = rq.rayQuery && as.accelerationStructure && ba.bufferDeviceAddress;
            VkPhysicalDeviceAccelerationStructurePropertiesKHR ap{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ACCELERATION_STRUCTURE_PROPERTIES_KHR}; VkPhysicalDeviceProperties2 p2{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2}; p2.pNext = &ap; vkGetPhysicalDeviceProperties2(d->phys, &p2); d->scratchAlign = std::max(1u, ap.minAccelerationStructureScratchOffsetAlignment);
            as.accelerationStructureCaptureReplay = as.accelerationStructureIndirectBuild = as.accelerationStructureHostCommands = as.descriptorBindingAccelerationStructureUpdateAfterBind = VK_FALSE; ba.bufferDeviceAddressCaptureReplay = ba.bufferDeviceAddressMultiDevice = VK_FALSE;
        }
        float prio = 1; VkDeviceQueueCreateInfo qi{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO}; qi.queueFamilyIndex = d->family; qi.queueCount = 1; qi.pQueuePriorities = &prio;
        VkDeviceCreateInfo di{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO}; di.queueCreateInfoCount = 1; di.pQueueCreateInfos = &qi; if (rt) { di.pNext = &ba; di.enabledExtensionCount = 3; di.ppEnabledExtensionNames = ext; }
        ok(vkCreateDevice(d->phys, &di, nullptr, &d->dev), "GPU device"); vkGetDeviceQueue(d->dev, d->family, 0, &d->queue);
        VkCommandPoolCreateInfo pi{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO}; pi.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT; pi.queueFamilyIndex = d->family; ok(vkCreateCommandPool(d->dev, &pi, nullptr, &d->pool), "Command pool");
        VkCommandBufferAllocateInfo ai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO}; ai.commandPool = d->pool; ai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY; ai.commandBufferCount = 1; ok(vkAllocateCommandBuffers(d->dev, &ai, &d->cmd), "Command buffer");
        VkFenceCreateInfo fi{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO}; ok(vkCreateFence(d->dev, &fi, nullptr, &d->fence), "Fence");
        std::vector<VkDescriptorPoolSize> ps = {{VK_DESCRIPTOR_TYPE_STORAGE_BUFFER, 1}, {VK_DESCRIPTOR_TYPE_STORAGE_IMAGE, 1}}; if (rt) ps.push_back({VK_DESCRIPTOR_TYPE_ACCELERATION_STRUCTURE_KHR, 1});
        VkDescriptorPoolCreateInfo dp{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO}; dp.maxSets = 2; dp.poolSizeCount = uint32_t(ps.size()); dp.pPoolSizes = ps.data(); ok(vkCreateDescriptorPool(d->dev, &dp, nullptr, &d->dpool), "Descriptor pool");
        if (rt) {
#define LOAD(member, fn) d->member = reinterpret_cast<PFN_##fn>(vkGetDeviceProcAddr(d->dev, #fn)); rt = rt && d->member
            LOAD(createAS, vkCreateAccelerationStructureKHR); LOAD(destroyAS, vkDestroyAccelerationStructureKHR); LOAD(buildAS, vkCmdBuildAccelerationStructuresKHR); LOAD(sizesAS, vkGetAccelerationStructureBuildSizesKHR); LOAD(addrAS, vkGetAccelerationStructureDeviceAddressKHR); LOAD(vkGetBufferDeviceAddressPtr, vkGetBufferDeviceAddress);
        }
        d->rayTracing = rt; d->buildMesh(); d->buildRaster();
        d->setLayout({VK_DESCRIPTOR_TYPE_STORAGE_BUFFER}, 8, d->chkSetL, d->chkLayout); VkShaderModule m; auto s = d->stage(CHECK_COMP, VK_SHADER_STAGE_COMPUTE_BIT, m); d->chk = d->computePipe(s, m, d->chkLayout); d->chkSet = d->set(d->chkSetL);
        d->chkB = d->buffer(CHECK_ITEMS * 4, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT, true); VkDescriptorBufferInfo bi{d->chkB.b, 0, VK_WHOLE_SIZE}; VkWriteDescriptorSet w{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET}; w.dstSet = d->chkSet; w.descriptorCount = 1; w.descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_BUFFER; w.pBufferInfo = &bi; vkUpdateDescriptorSets(d->dev, 1, &w, 0, nullptr);
        if (rt) { try { d->buildRays(); rays = true; } catch (const std::exception&) { rays = false; } } // a broken ray tracing driver must not take the 3D test with it
    } catch (const std::exception& e) { err = e.what(); }
}
VkBench::~VkBench() = default;

static void mul(const float* a, const float* b, float* o) { for (int c = 0; c < 4; c++) for (int r = 0; r < 4; r++) { float s = 0; for (int k = 0; k < 4; k++) s += a[k*4+r] * b[c*4+k]; o[c*4+r] = s; } }
static void camera(float t, float aspect, bool world, float* out) {
    float e[3] = {14*sinf(t*.3f), 5, 14*cosf(t*.3f)}, l = sqrtf(e[0]*e[0]+e[1]*e[1]+e[2]*e[2]), z[3] = {e[0]/l, e[1]/l, e[2]/l}, xl = sqrtf(z[2]*z[2]+z[0]*z[0]), x[3] = {z[2]/xl, 0, -z[0]/xl}, y[3] = {z[1]*x[2]-z[2]*x[1], z[2]*x[0]-z[0]*x[2], z[0]*x[1]-z[1]*x[0]};
    if (world) { float m[16] = {x[0],x[1],x[2],0, y[0],y[1],y[2],0, z[0],z[1],z[2],0, e[0],e[1],e[2],1}; memcpy(out, m, 64); return; }
    auto dot = [&](float* a) { return a[0]*e[0]+a[1]*e[1]+a[2]*e[2]; };
    float v[16] = {x[0],y[0],z[0],0, x[1],y[1],z[1],0, x[2],y[2],z[2],0, -dot(x),-dot(y),-dot(z),1}, n = .1f, f = 100, k = 1/tanf(55*float(M_PI)/360), p[16] = {k/aspect,0,0,0, 0,-k,0,0, 0,0,f/(n-f),-1, 0,0,f*n/(n-f),0}; // Vulkan: y down, depth 0..1
    mul(p, v, out);
}

std::vector<uint8_t> VkBench::capture(bool rt, int w, int h, float t) { std::vector<uint8_t> px; run(rt, w, h, 0, &px, t); return px; }

std::vector<double> VkBench::run(bool rt, int w, int h, int ms, std::vector<uint8_t>* out, float t0) {
    std::vector<double> times; if (!err.empty() || (rt && !rays)) return times;
    Image col, dep; Buffer back; VkFramebuffer fb = VK_NULL_HANDLE; VkDevice dev = d->dev; using C = std::chrono::steady_clock;
    try {
        col = d->image(w, h, COLOR, VK_IMAGE_USAGE_TRANSFER_SRC_BIT | (rt ? VK_IMAGE_USAGE_STORAGE_BIT : VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT), VK_IMAGE_ASPECT_COLOR_BIT);
        if (rt) { VkDescriptorImageInfo ii{VK_NULL_HANDLE, col.v, VK_IMAGE_LAYOUT_GENERAL}; VkWriteDescriptorSet s{VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET}; s.dstSet = d->rtSet; s.dstBinding = 1; s.descriptorCount = 1; s.descriptorType = VK_DESCRIPTOR_TYPE_STORAGE_IMAGE; s.pImageInfo = &ii; vkUpdateDescriptorSets(dev, 1, &s, 0, nullptr); }
        else { dep = d->image(w, h, DEPTH, VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT, VK_IMAGE_ASPECT_DEPTH_BIT); VkImageView v[2] = {col.v, dep.v}; VkFramebufferCreateInfo fi{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO}; fi.renderPass = d->pass; fi.attachmentCount = 2; fi.pAttachments = v; fi.width = uint32_t(w); fi.height = uint32_t(h); fi.layers = 1; ok(vkCreateFramebuffer(dev, &fi, nullptr, &fb), "Framebuffer"); }
        auto start = C::now(); int frame = 0; bool more = true;
        while (more && !g_cancel) {
            auto a = C::now(); Push pc; pc.t = t0 + float(frame++ % 3600) / 60; pc.aspect = float(w) / float(h); camera(pc.t, pc.aspect, rt, pc.m); d->begin(); auto cmd = d->cmd;
            if (rt) {
                d->moveInstances(pc.t); d->cmdBuild(true, INSTANCES);
                d->layout(col.i, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL, 0, VK_ACCESS_SHADER_WRITE_BIT, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT);
                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, d->rt); vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, d->rtLayout, 0, 1, &d->rtSet, 0, nullptr); vkCmdPushConstants(cmd, d->rtLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, sizeof pc, &pc);
                vkCmdDispatch(cmd, uint32_t(w + 7) / 8, uint32_t(h + 7) / 8, 1);
                d->layout(col.i, VK_IMAGE_LAYOUT_GENERAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_ACCESS_SHADER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT, VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
            } else {
                VkClearValue cv[2]{}; cv[1].depthStencil.depth = 1; VkRenderPassBeginInfo rb{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO}; rb.renderPass = d->pass; rb.framebuffer = fb; rb.renderArea.extent = {uint32_t(w), uint32_t(h)}; rb.clearValueCount = 2; rb.pClearValues = cv; vkCmdBeginRenderPass(cmd, &rb, VK_SUBPASS_CONTENTS_INLINE);
                VkViewport vp{0, 0, float(w), float(h), 0, 1}; VkRect2D sc{{0, 0}, {uint32_t(w), uint32_t(h)}}; vkCmdSetViewport(cmd, 0, 1, &vp); vkCmdSetScissor(cmd, 0, 1, &sc); vkCmdPushConstants(cmd, d->gfxLayout, VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof pc, &pc);
                vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, d->march); vkCmdDraw(cmd, 3, 1, 0, 0);
                VkDeviceSize off = 0; vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, d->mesh); vkCmdBindVertexBuffers(cmd, 0, 1, &d->verts.b, &off); vkCmdBindIndexBuffer(cmd, d->index.b, 0, VK_INDEX_TYPE_UINT16); vkCmdDrawIndexed(cmd, d->indexCount, INSTANCES, 0, 0, 0);
                vkCmdEndRenderPass(cmd);
            }
            if (out) { back = d->buffer(VkDeviceSize(w) * h * 4, VK_BUFFER_USAGE_TRANSFER_DST_BIT, true); VkBufferImageCopy bc{}; bc.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1}; bc.imageExtent = {uint32_t(w), uint32_t(h), 1}; vkCmdCopyImageToBuffer(cmd, col.i, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, back.b, 1, &bc); }
            d->submit(); auto b = C::now(); times.push_back(std::chrono::duration<double>(b - a).count());
            more = std::chrono::duration<double, std::milli>(b - start).count() < ms;
        }
        if (out) { out->resize(size_t(w) * size_t(h) * 4); memcpy(out->data(), back.p, out->size()); }
        if (g_cancel) times.clear();
    } catch (const std::exception& e) { times.clear(); err = e.what(); } // a lost device cannot be reused
    vkDeviceWaitIdle(dev); d->drop(back); if (fb) vkDestroyFramebuffer(dev, fb, nullptr); d->drop(col); d->drop(dep); return times;
}

uint32_t gpuCheckValue(uint32_t i, uint32_t seed, uint32_t rounds) { uint32_t x = i * 2654435761u + seed; for (uint32_t r = 0; r < rounds; r++) { x ^= x << 13; x ^= x >> 17; x ^= x << 5; x = x * 1664525u + r; } return x; }
int64_t VkBench::check(uint32_t seed, int64_t& checked) {
    if (!err.empty()) return -1;
    try {
        d->begin(); uint32_t pc[2] = {seed, CHECK_ROUNDS}; vkCmdBindPipeline(d->cmd, VK_PIPELINE_BIND_POINT_COMPUTE, d->chk); vkCmdBindDescriptorSets(d->cmd, VK_PIPELINE_BIND_POINT_COMPUTE, d->chkLayout, 0, 1, &d->chkSet, 0, nullptr); vkCmdPushConstants(d->cmd, d->chkLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, 8, pc); vkCmdDispatch(d->cmd, CHECK_ITEMS / 64, 1, 1);
        d->barrier(VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, VK_ACCESS_SHADER_WRITE_BIT, VK_PIPELINE_STAGE_HOST_BIT, VK_ACCESS_HOST_READ_BIT); d->submit();
        int64_t bad = 0; auto* p = static_cast<const uint32_t*>(d->chkB.p); for (uint32_t i = 0; i < CHECK_ITEMS; i++) bad += p[i] != gpuCheckValue(i, seed, CHECK_ROUNDS); checked += CHECK_ITEMS; return bad;
    } catch (const std::exception& e) { err = e.what(); return -1; }
}
}
