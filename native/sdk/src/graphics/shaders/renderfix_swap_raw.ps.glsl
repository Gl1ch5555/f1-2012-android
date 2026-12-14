// SPDX-License-Identifier: BSD-3-Clause
#version 450
#extension GL_EXT_samplerless_texture_functions : require
layout(set = 1, binding = 0) uniform texture2D source_image;
layout(constant_id = 0) const uint swap_rb = 0;
layout(location = 0) out vec4 output_color;
void main() {
  vec3 c = texelFetch(source_image, ivec2(gl_FragCoord.xy), 0).rgb;
  output_color = vec4(swap_rb != 0 ? c.bgr : c, 1.0);
}
