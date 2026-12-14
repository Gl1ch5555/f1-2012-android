// SPDX-License-Identifier: BSD-3-Clause
#pragma once
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <vector>
#include <vulkan/vulkan.h>

namespace rex::graphics::vulkan {
// Android handles (v0.5.14): resolve core 1.0 functions from the same
// VkDevice as the game without changing rexruntime's shared dispatch ABI.
class DriverPipelineCache {
 public:
  DriverPipelineCache() = default;
  DriverPipelineCache(const DriverPipelineCache&) = delete;
  DriverPipelineCache& operator=(const DriverPipelineCache&) = delete;
  VkPipelineCache handle() const { return handle_; }
  static constexpr size_t kLimit = 32 * 1024 * 1024;
  using Hash = uint64_t (*)(const void*, size_t);
  bool restored() const { return restored_; }
  void Init(VkDevice device, const VkPhysicalDeviceProperties& gpu,
            PFN_vkGetDeviceProcAddr resolve, std::filesystem::path file, Hash hash) {
    if (handle_ || !device || !resolve || !hash) return;
    auto create = reinterpret_cast<PFN_vkCreatePipelineCache>(
        resolve(device, "vkCreatePipelineCache"));
    read_ = reinterpret_cast<PFN_vkGetPipelineCacheData>(
        resolve(device, "vkGetPipelineCacheData"));
    destroy_ = reinterpret_cast<PFN_vkDestroyPipelineCache>(
        resolve(device, "vkDestroyPipelineCache"));
    if (!create || !read_ || !destroy_) return;
    gpu_ = gpu;
    file_ = std::move(file);
    hash_ = hash;
    device_ = device;
    auto bytes = Load();
    // Omit EXTERNALLY_SYNCHRONIZED: multiple compiler threads may use this handle.
    VkPipelineCacheCreateInfo info{};
    info.sType = VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO;
    if (!bytes.empty()) {
      info.initialDataSize = bytes.size();
      info.pInitialData = bytes.data();
      if (create(device_, &info, nullptr, &handle_) == VK_SUCCESS) {
        restored_ = true;
        return;
      }
    }
    info.initialDataSize = 0;
    info.pInitialData = nullptr;
    if (create(device_, &info, nullptr, &handle_) != VK_SUCCESS) handle_ = VK_NULL_HANDLE;
  }
  // Serialize only on the storage worker or after every worker has joined.
  bool Save() const {
    if (!handle_) return false;
    size_t size = 0;
    if (read_(device_, handle_, &size, nullptr) != VK_SUCCESS ||
        size < sizeof(VkPipelineCacheHeaderVersionOne) || size > kLimit) return false;
    std::vector<uint8_t> bytes(size);
    if (read_(device_, handle_, &size, bytes.data()) != VK_SUCCESS ||
        size > bytes.size() || !Matches(bytes.data(), size)) return false;
    Envelope h{kMagic, gpu_.driverVersion, uint64_t(size), hash_(bytes.data(),size)};
    auto temp = file_; temp += ".tmp";
    FILE* out = std::fopen(temp.c_str(), "wb");
    if (!out) return false;
    bool ok = std::fwrite(&h, sizeof(h), 1, out) == 1 &&
              std::fwrite(bytes.data(), 1, size, out) == size;
    ok = std::fclose(out) == 0 && ok;
    if (ok && std::rename(temp.c_str(), file_.c_str()) == 0) return true;
    std::remove(temp.c_str());
    return false;
  }
  void Shutdown() {
    if (handle_) destroy_(device_, handle_, nullptr);
    handle_ = VK_NULL_HANDLE;
    restored_ = false;
  }
 private:
  static constexpr uint32_t kMagic = 0x32465250;
  struct Envelope { uint32_t magic, driver; uint64_t size, digest; };
  bool Matches(const uint8_t* bytes, size_t size) const {
    VkPipelineCacheHeaderVersionOne h{};
    if (size < sizeof(h)) return false;
    std::memcpy(&h, bytes, sizeof(h));
    return h.headerVersion == VK_PIPELINE_CACHE_HEADER_VERSION_ONE &&
           h.headerSize == sizeof(h) && h.vendorID == gpu_.vendorID &&
           h.deviceID == gpu_.deviceID &&
           !std::memcmp(h.pipelineCacheUUID, gpu_.pipelineCacheUUID, VK_UUID_SIZE);
  }
  std::vector<uint8_t> Load() const {
    FILE* f = std::fopen(file_.c_str(), "rb");
    if (!f) return {};
    std::vector<uint8_t> b;
    Envelope h{};
    if (std::fread(&h, sizeof(h), 1, f) == 1 && h.magic == kMagic &&
        h.driver == gpu_.driverVersion && h.size >= sizeof(VkPipelineCacheHeaderVersionOne) &&
        h.size <= kLimit) {
      b.resize(size_t(h.size));
      if (std::fread(b.data(),1,b.size(),f) != b.size() || std::fgetc(f) != EOF ||
          std::ferror(f) || h.digest != hash_(b.data(),b.size()) ||
          !Matches(b.data(),b.size())) b.clear();
    }
    std::fclose(f);
    return b;
  }
  VkDevice device_ = VK_NULL_HANDLE;
  VkPhysicalDeviceProperties gpu_{};
  PFN_vkGetPipelineCacheData read_ = nullptr;
  PFN_vkDestroyPipelineCache destroy_ = nullptr;
  VkPipelineCache handle_ = VK_NULL_HANDLE;
  Hash hash_ = nullptr;
  std::filesystem::path file_;
  bool restored_ = false;
};
}  // namespace rex::graphics::vulkan

