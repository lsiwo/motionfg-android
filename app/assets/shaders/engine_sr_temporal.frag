#version 300 es
precision highp float;
precision highp int;
uniform highp sampler2D lowImage,currentImage,historyImage,sceneGate;
uniform int scale;
uniform float weight;
out vec4 color;
/* COLOR_FUNCTIONS */
vec3 rgb(highp sampler2D image,ivec2 p){return toLinearSrgb(texelFetch(image,p,0).rgb);}
vec3 prior(vec2 p){
    ivec2 a=ivec2(floor(p)),b=min(a+1,textureSize(historyImage,0)-1);
    vec2 f=p-vec2(a);
    return mix(mix(rgb(historyImage,a),rgb(historyImage,ivec2(b.x,a.y)),f.x),
               mix(rgb(historyImage,ivec2(a.x,b.y)),rgb(historyImage,b),f.x),f.y);
}
uniform highp sampler2D reverseFlow,reverseMask;
uniform int tileSize,encoding;
uniform float flowRange;
vec3 motionAt(ivec2 p){
    ivec2 sourceSize=textureSize(lowImage,0);
    ivec2 tile=p/scale/tileSize;
    ivec2 grid=(sourceSize+tileSize-1)/tileSize;
    if(any(notEqual(grid,textureSize(reverseFlow,0)))||any(notEqual(grid,textureSize(reverseMask,0))))return vec3(0.0);
    if(any(greaterThanEqual(tile,grid)))return vec3(0.0);
    vec4 f=texelFetch(reverseFlow,tile,0),m=texelFetch(reverseMask,tile,0);
    vec2 v=encoding==0?f.rg:((f.rg*255.0-128.0)/127.0)*max(flowRange,1.0);
    float confidence=min(f.b,m.r);
    if(any(isnan(v))||any(isinf(v))||!(confidence>=0.75&&confidence<=1.0)
       ||!(f.a>=0.0&&f.a<=0.08)||!(m.g<0.5))return vec3(0.0);
    vec2 hr=v*float(scale),endpoint=vec2(p)+hr;
    if(length(hr)>32.0||any(lessThan(endpoint,vec2(0)))||any(greaterThan(endpoint,vec2(sourceSize*scale-1))))return vec3(0.0);
    return vec3(hr,confidence);
}
void main(){
    ivec2 p=ivec2(gl_FragCoord.xy),parent=p/scale;
    vec3 now=rgb(currentImage,p);
    color=vec4(texelFetch(currentImage,p,0).rgb,1.0);
    if(weight<=0.0||texelFetch(sceneGate,ivec2(0),0).r>0.5)return;
    vec3 candidate[16],mn=vec3(1e6),mx=vec3(-1e6);
    ivec2 limit=textureSize(currentImage,0)-1;
    for(int i=0;i<16;i++){
        if(i>=scale*scale)break;
        ivec2 q=parent*scale+ivec2(i%scale,i/scale);
        vec3 motion=motionAt(q);
        vec2 prev=vec2(q)+motion.xy;
        if(motion.z<0.75||length(motion.xy)>32.0||any(lessThan(prev,vec2(0)))||any(greaterThan(prev,vec2(limit))))return;
        vec3 v=rgb(currentImage,q),hist=prior(prev);
        if(any(greaterThan(abs(hist-v),vec3(0.08))))return;
        vec3 next=v+(hist-v)*weight*motion.z;
        candidate[i]=next;mn=min(mn,next);mx=max(mx,next);
    }
    vec3 target=rgb(lowImage,parent),lo=target,hi=target;
    for(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){
        vec3 v=rgb(lowImage,clamp(parent+ivec2(x,y),ivec2(0),textureSize(lowImage,0)-1));
        lo=min(lo,v);hi=max(hi,v);
    }
    vec3 left=lo-mx,right=hi-mn;
    for(int k=0;k<30;k++){
        vec3 mid=(left+right)*0.5,sum=vec3(0);
        for(int i=0;i<16;i++){
            if(i>=scale*scale)break;
            sum+=clamp(candidate[i]+mid,lo,hi);
        }
        bvec3 below=lessThan(sum,target*float(scale*scale));
        left=mix(left,mid,below);right=mix(mid,right,below);
    }
    ivec2 offset=p-parent*scale;
    vec3 projected=clamp(candidate[offset.y*scale+offset.x]+(left+right)*0.5,lo,hi);
    bvec3 extreme=bvec3(target.x==lo.x||target.x==hi.x,target.y==lo.y||target.y==hi.y,target.z==lo.z||target.z==hi.z);
    color=vec4(fromLinearSrgb(mix(projected,target,extreme)),1.0);
}
