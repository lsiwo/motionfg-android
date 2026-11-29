#version 300 es
precision highp float;
in vec2 uv;
uniform highp sampler2D image;
uniform int hdr;
uniform int hdrWindow;
out vec4 color;
/* COLOR_FUNCTIONS */

void main() {
    // This is only the mandatory output-size sample. It deliberately performs
    // no sharpening or secondary reconstruction pass.
    vec3 source = texture(image, uv).rgb;
    color = vec4(displayColor(source, hdr, hdrWindow), 1.0);
}
