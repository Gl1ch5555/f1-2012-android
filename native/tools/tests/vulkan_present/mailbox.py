#!/usr/bin/env python3
"""Exercise the actual Vulkan command processor completion and mailbox gates.
Driver return codes are simulated. Source snippets are read from the pinned SDK.
"""
import os,subprocess as sp,tempfile
from pathlib import Path
sdk=Path(__file__).resolve().parents[3]/'sdk'
swap=(sdk/'src/graphics/vulkan/command_processor.cpp').read_text()
swap=swap[swap.index('void VulkanCommandProcessor::IssueSwap('):swap.index('bool VulkanCommandProcessor::PushBufferMemoryBarrier(')]
mail=(sdk/'src/ui/presenter.cpp').read_text()
mail=mail[mail.index('bool Presenter::RefreshGuestOutput('):]
finish=swap[swap.index('        // A failed vkQueueSubmit must not rotate'):swap.index('      });',swap.index('        // A failed vkQueueSubmit must not rotate'))]
post=swap[swap.index('  if (!published) {'):swap.rindex('\n}')]
missing=swap[swap.index('  if (swap_texture_view == VK_NULL_HANDLE) {'):swap.index('  // The swap gamma')]
gate=mail[mail.index('    if (!RefreshGuestOutputImpl'):mail.index('    guest_output_active_last_refresh_ = true;')]
code=r'''
#include <cassert>
#include <cstdint>
#include <cstdio>
#define REXGPU_WARN(...)
constexpr int VK_NULL_HANDLE=0;
struct Fixture {
  bool ok=false, had_image=true, activate=true;
  uint64_t rejected_swap_submissions_=0;
  unsigned attempts=0, active=7;
  bool EndSubmission(bool close) { assert(close); ++attempts; return ok; }
  bool close_swap() {
'''+finish+'''
  }
  template <typename Refresh> bool RefreshGuestOutputImpl(int,int,int,const Refresh& cb,bool&) {
      return activate && cb();
  }
  bool Present() {
    struct { bool is_8bpc=false; } writable_properties;
    int guest_output_mailbox_writable_=1, frontbuffer_width=3, frontbuffer_height=3;
    auto refresher=[this]{return close_swap();};
'''+gate+'''
    ++active; return true;
  }
  void Issue() {
    int swap_texture_view=had_image?1:0;
'''+missing+'''
    bool published=Present();
'''+post+'''
  }
};
int main(){
    Fixture valid; valid.ok=true;valid.Issue();
    assert(valid.attempts==1 && valid.active==8 && !valid.rejected_swap_submissions_);
    Fixture bad;bad.Issue();
    assert(bad.attempts==2 && bad.active==7 && bad.rejected_swap_submissions_==1);
    bad.ok=true;bad.Issue();
    assert(bad.attempts==3 && bad.active==8 && bad.rejected_swap_submissions_==1);
    Fixture no_image; no_image.had_image=false; no_image.Issue();
    assert(no_image.attempts==1 && no_image.active==7 && no_image.rejected_swap_submissions_==1);
    Fixture rejected; rejected.activate=false; rejected.Issue();
    assert(rejected.attempts==1 && rejected.active==7 && rejected.rejected_swap_submissions_==1);
    puts("PASS actual callback/mailbox gate: submitted image, failed submit, recovery, missing swap, refresh allocation failure");
}
'''
with tempfile.TemporaryDirectory() as work:
    src=Path(work)/'mail.cpp';src.write_text(code)
    exe=Path(work)/'mail'
    sp.run([os.environ.get('CXX','c++'),'-std=c++17',src,'-o',exe],check=True)
    sp.run([exe],check=True)

