"""Independent RGB photometric flow shader, isolated offline candidate.

Reuse the pinned renderer's bounded search, best-two confidence, valid
footprints, RGB variance, fractional refinement and flow output contract.
Only the learned ranking term is removed. No runtime asset is overwritten.
"""
from export_gather_shader import replace_once


def build(source):
    source=replace_once(source,"#version 300 es\n",
                        "#version 300 es\n#define MOTIONFG_LEARNED_RESEARCH 1\n")
    # Replace the entire learned rank body, not the source geometry,
    # confidence thresholds, displacement range or consistency pass.
    start=source.index("float patchLearned(")
    end=source.index("// The learned rank is not a continuous photometric objective.",start)
    body="""float patchLearned(ivec2 center, ivec2 offset, ivec2 size) {
    ivec2 lo=max(ivec2(-1),-center);
    ivec2 hi=min(ivec2(1),size-ivec2(1)-center);
    ivec2 target=center+offset;
    if(any(lessThan(target+lo,ivec2(0)))||any(greaterThanEqual(target+hi,size)))return 1.0e6;
    vec3 error=vec3(0.0);
    int count=0;
    for(int y=-1;y<=1;++y)for(int x=-1;x<=1;++x){
        if(x<lo.x||x>hi.x||y<lo.y||y>hi.y)continue;
        ivec2 d=ivec2(x,y);
        error+=abs(texelFetch(previousLuma,center+d,0).rgb
                  -texelFetch(currentLuma,target+d,0).rgb);
        ++count;
    }
    return count>0?dot(error,vec3(1.0/3.0))/float(count):1.0e6;
}

"""
    return source[:start]+body+source[end:]
