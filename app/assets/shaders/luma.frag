#version 300 es
precision highp float;
in vec2 uv;
uniform sampler2D source;
uniform vec2 tap;
uniform int monochrome;
uniform int engineHdr;
out vec4 color;
/* COLOR_FUNCTIONS */
void main() {
    vec3 a = texture(source, uv + vec2( tap.x,  tap.y)).rgb;
    vec3 b = texture(source, uv + vec2(-tap.x,  tap.y)).rgb;
    vec3 c = texture(source, uv + vec2( tap.x, -tap.y)).rgb;
    vec3 d = texture(source, uv + vec2(-tap.x, -tap.y)).rgb;
    // The 1.4 flow solver operates on linear-light Rec.2020 luminance for PQ
    // captures. The 1.3.0 legacy path explicitly sets engineHdr=0 and retains
    // its original signal-domain conversion.
    if (engineHdr == 1) {
        a = pqLinear(a);
        b = pqLinear(b);
        c = pqLinear(c);
        d = pqLinear(d);
    }
    vec3 average = (a + b + c + d) * 0.25;
    float luminance = monochrome == 1 ? average.r
            : engineHdr == 1 ? luminance2020(average)
            : dot(average, vec3(0.299, 0.587, 0.114));
    color = vec4(luminance, 0.0, 0.0, 1.0);
}
