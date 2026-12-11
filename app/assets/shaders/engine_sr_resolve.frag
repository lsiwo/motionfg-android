#version 300 es
precision highp float;
precision highp int;
uniform highp sampler2D image;
uniform int scale;
uniform highp usampler2D blockShift;
out vec4 color;
/* COLOR_FUNCTIONS */
float sinc(float x) { return abs(x)<1e-6 ? 1.0 : sin(3.141592653589793*x)/(3.141592653589793*x); }
float kernel(float x) { return abs(x)<3.0 ? sinc(x)*sinc(x/3.0) : 0.0; }
vec3 sampleAt(ivec2 p) { return toLinearSrgb(texelFetch(image,clamp(p,ivec2(0),textureSize(image,0)-1),0).rgb); }
vec3 initialAt(ivec2 p) {
    vec2 u=(vec2(p)+0.5)/float(scale)-0.5;
    ivec2 base=ivec2(floor(u));
    vec3 sum=vec3(0.0); float total=0.0;
    for(int y=-2;y<=3;y++) for(int x=-2;x<=3;x++) {
        ivec2 q=base+ivec2(x,y);
        float w=kernel(u.x-float(q.x))*kernel(u.y-float(q.y));
        sum+=sampleAt(q)*w; total+=w;
    }
    return sum/total;
}
void main() {
    ivec2 p=ivec2(gl_FragCoord.xy), parent=p/scale;
    vec3 target=sampleAt(parent), lo=target, hi=target;
    for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++) {
        vec3 v=sampleAt(parent+ivec2(x,y)); lo=min(lo,v); hi=max(hi,v);
    }
    vec3 shift=uintBitsToFloat(texelFetch(blockShift,parent,0).rgb);
    vec3 projected=clamp(initialAt(p)+shift,lo,hi);
    bvec3 extreme=equal(target,lo);
    extreme=bvec3(extreme.x||target.x==hi.x,extreme.y||target.y==hi.y,extreme.z||target.z==hi.z);
    color=vec4(fromLinearSrgb(mix(projected,target,extreme)),1.0);
}
