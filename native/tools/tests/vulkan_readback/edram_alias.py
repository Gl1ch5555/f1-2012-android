#!/usr/bin/env python3
"""Compare the actual RB_SURFACE_INFO write and guest tile layout to the pinned base.
The alias geometry is a deliberately controlled regression case, not a game capture.
"""
from pathlib import Path
import os, tempfile, subprocess as sp
base = "8f2b0443378377cced917c9886b49a10294c91b1"
repo = Path(__file__).resolve().parents[3]
def piece(text,start,end):
    pos=text.index(start)
    return text[pos:text.index(end,pos)]
path="sdk/src/graphics/command_processor.cpp"
old=sp.check_output(["git","show",base+":"+path],cwd=repo,text=True)
new=(repo/path).read_text()
xenos=(repo/"sdk/include/rex/graphics/xenos.h").read_text()
cache=(repo/"sdk/src/graphics/pipeline/render_target/cache.cpp").read_text()
code="""#include <cassert>
#include <cstdint>
#include <cstdio>
#include <map>
#define REXCVAR_GET(name) true
#define REXGPU_WARN(...)
struct RegisterFile {
    static constexpr uint32_t kRegisterCount=2;
    uint32_t values[kRegisterCount]{};
};
constexpr uint32_t XE_GPU_REG_RB_SURFACE_INFO=1;
"""
code+=piece(xenos,"enum class MsaaSamples :","constexpr uint32_t kMsaaSamplesBits")
code+=piece(xenos,"constexpr uint32_t kEdramTileWidthSamples","// log2_ceil of the maximum value of GetSurfacePitchTiles")
for name,source in (("before",old),("after",new)):
    code+="namespace "+name+" {\n"
    code+="RegisterFile regs; RegisterFile* register_file_=&regs; std::map<uint32_t,uint32_t> extended_register_values_;\n"
    code+=piece(source,"void CommandProcessor::WriteRegister(","  if (!regs.GetRegisterInfo(index))").replace("CommandProcessor::","")
    code+="}\n}\n"
code+="""
uint32_t count_tiles(uint32_t surface, uint32_t h) {
    auto msaa_samples=MsaaSamples((surface>>16)&3);
    const auto pitch=GetSurfacePitchTiles(surface&0x3fffu,msaa_samples,false);
"""
code+=piece(cache,"uint32_t tile_height =", ";").replace("xenos::","") + ";\n"
code+="""
    return pitch*((h+tile_height-1)/tile_height);
}
int main() {
    constexpr uint32_t k=XE_GPU_REG_RB_SURFACE_INFO;
    unsigned cases=0,broken=0;
    for(uint32_t width: {1024u,1120u,1280u,1440u,1600u,1920u}){
      for(uint32_t h=1;h<=720;++h){
        const auto wide=width|(1u<<16), narrow=width/2|(2u<<16);
        before::WriteRegister(k,wide);
        auto before_wide=count_tiles(before::regs.values[k],h);
        before::WriteRegister(k,narrow);
        auto before_narrow=count_tiles(before::regs.values[k],h);
        after::WriteRegister(k,wide);
        assert(after::regs.values[k]==wide);
        auto after_wide=count_tiles(after::regs.values[k],h);
        after::WriteRegister(k,narrow);
        assert(after::regs.values[k]==narrow);
        auto after_narrow=count_tiles(after::regs.values[k],h);
        assert(after_wide==after_narrow);
        if(after_wide>kEdramTileCount) continue;
        ++cases; broken+=before_wide!=before_narrow;
        if(width==1280 && h==720){
            assert(before_wide==720 && before_narrow==1440 && after_wide==1440);
            printf("PASS 1280x720 2x and 640x720 4x: old %u/%u tiles, patched %u/%u tiles\\n",before_wide,before_narrow,after_wide,after_narrow);
        }
      }
    }
    printf("PASS %u in-range alias cases, old layout differed %u times, patched 0\\n", cases, broken);
}
"""
with tempfile.TemporaryDirectory() as work:
    src=Path(work)/'test.cpp'
    src.write_text(code)
    sp.run([os.environ.get('CXX','c++'),'-std=c++17',src,'-o',Path(work)/'test'],check=True)
    sp.run([Path(work)/'test'],check=True)

