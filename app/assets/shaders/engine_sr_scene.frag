#version 300 es
precision highp float;
precision highp int;
uniform highp sampler2D previousImage,currentImage;
out vec4 color;
/* COLOR_FUNCTIONS */
void main(){
    ivec2 size=textureSize(currentImage,0);
    int changed=0;
    for(int y=0;y<4;y++)for(int x=0;x<8;x++){
        ivec2 p=clamp(ivec2((vec2(x,y)+0.5)*vec2(size)/vec2(8.0,4.0)),ivec2(0),size-1);
        vec3 a=toLinearSrgb(texelFetch(previousImage,p,0).rgb);
        vec3 b=toLinearSrgb(texelFetch(currentImage,p,0).rgb);
        vec3 delta=abs(a-b);
        if(max(delta.r,max(delta.g,delta.b))>0.25)changed++;
    }
    // A conservative sparse cut candidate, not an authoritative scene classifier.
    color=vec4(changed>=12?1.0:0.0,0.0,0.0,1.0);
}
