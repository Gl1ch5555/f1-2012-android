// SPDX-License-Identifier: BSD-3-Clause
#pragma once
#include <atomic>

namespace rex::graphics::vulkan {
// Replay-local state. A failed asynchronous compile must never reuse the
// previously bound graphics handle. Compute binds cannot restore graphics.
template <typename Handle>
struct LateBind {
  bool draw_enabled = true;
  unsigned deferred = 0, failed = 0;
  Handle resolve(bool graphics, Handle direct, const std::atomic<Handle>* pending) {
    if (!graphics) return direct;
    if (pending) {
      ++deferred;
      direct = pending->load(std::memory_order_acquire);
      if (!direct) ++failed;
    }
    draw_enabled = direct != Handle{};
    return direct;
  }
};
}  // namespace rex::graphics::vulkan
