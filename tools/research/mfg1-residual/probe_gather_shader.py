#!/usr/bin/env python3
"""Execute generated gather shaders on offscreen GLES, with matched input fields.

Requires system Mesa EGL/GLES. Readback is evidence only, not part of the
candidate's reconstruction. No Android/device latency or model admission claim.
"""
import argparse
from array import array
import ctypes as C
import hashlib
import json
import math
import struct
import os
from pathlib import Path

os.environ["EGL_PLATFORM"] = "surfaceless"
os.environ["LIBGL_ALWAYS_SOFTWARE"] = "1"
from export_gather_shader import build, pull, ROOT, COLOR, COLOR_BLOB, read_pinned, replace_once
from motionfg_neural_fg import code, forward, LINEAR, init_model

I,U,V,F,S=C.c_int,C.c_uint,C.c_void_p,C.c_float,C.c_char_p
egl=C.CDLL("libEGL.so.1")
def bind(name,ret,*args):
    f=getattr(egl,name);f.restype=ret;f.argtypes=args;return f

def run(raw, digest, training_out=None):
    display=bind("eglGetDisplay",V,V)(None)
    major,minor=I(),I()
    assert bind("eglInitialize",I,V,C.POINTER(I),C.POINTER(I))(display,C.byref(major),C.byref(minor))
    assert bind("eglBindAPI",I,U)(0x30a0)
    config,count=V(),I()
    assert bind("eglChooseConfig",I,V,C.POINTER(I),C.POINTER(V),I,C.POINTER(I))(
        display,(I*5)(0x3040,0x40,0x3033,1,0x3038),C.byref(config),1,C.byref(count)) and count.value
    context=bind("eglCreateContext",V,V,V,V,C.POINTER(I))(
        display,config,None,(I*3)(0x3098,3,0x3038))
    make=bind("eglMakeCurrent",I,V,V,V,V)
    assert context and make(display,None,None,context)
    proc=bind("eglGetProcAddress",V,S)
    def g(name,ret,*args):
        p=proc(name.encode())
        if not p: raise RuntimeError("Missing GLES function "+name)
        return C.CFUNCTYPE(ret,*args)(p)
    error=g("glGetError",U)
    def check(stage):
        value=error()
        if value: raise RuntimeError(f"{stage}: GL {value:#x}")
    def shader(kind,src):
        s=g("glCreateShader",U,U)(kind)
        g("glShaderSource",None,U,I,C.POINTER(S),C.POINTER(I))(s,1,C.byref(S(src)),None)
        g("glCompileShader",None,U)(s)
        ok=I();g("glGetShaderiv",None,U,U,C.POINTER(I))(s,0x8b81,C.byref(ok))
        if not ok.value:
            buf=C.create_string_buffer(32768)
            g("glGetShaderInfoLog",None,U,I,C.POINTER(I),V)(s,len(buf),None,buf)
            raise RuntimeError(buf.value.decode())
        return s
    def program(src,vertex=None):
        v=shader(0x8b31,b"#version 300 es\nvoid main(){vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));gl_Position=vec4(p*2.0-1.0,0,1);}")
        if vertex is not None:
            g("glDeleteShader",None,U)(v)
            v=shader(0x8b31,vertex.encode())
        f=shader(0x8b30,src.encode())
        p=g("glCreateProgram",U)()
        for s in (v,f):g("glAttachShader",None,U,U)(p,s)
        g("glLinkProgram",None,U)(p)
        ok=I();g("glGetProgramiv",None,U,U,C.POINTER(I))(p,0x8b82,C.byref(ok))
        if not ok.value:
            buf=C.create_string_buffer(32768)
            g("glGetProgramInfoLog",None,U,I,C.POINTER(I),V)(p,len(buf),None,buf)
            raise RuntimeError(buf.value.decode())
        for s in (v,f):g("glDeleteShader",None,U)(s)
        return p
    def tex(unit,w,h,data,fp=False):
        name=U();g("glGenTextures",None,I,C.POINTER(U))(1,C.byref(name))
        g("glActiveTexture",None,U)(0x84c0+unit)
        g("glBindTexture",None,U,U)(0x0de1,name)
        for key in (0x2801,0x2800):g("glTexParameteri",None,U,U,I)(0x0de1,key,0x2600)
        data_ptr=None if data is None else C.cast(
            (C.c_char*len(data)).from_buffer_copy(data),V)
        g("glTexImage2D",None,U,I,I,I,I,I,U,U,V)(0x0de1,0,0x8814 if fp else 0x8058,
                w,h,0,0x1908,0x1406 if fp else 0x1401,data_ptr)
        check("texture")
        return name
    def rgba(gray):
        return bytes((c for v in gray for c in (v,v,v,255)))
    def draw(p,w,h,a,b,field,reverse,ma,mb,phase=.5,tile=8,hdr=0,observation_plane=None):
        gw,gh=(w+7)//8,(h+7)//8
        textures=[]
        fbo=U()
        try:
            textures.append(tex(0,w,h,a))
            textures.append(tex(1,w,h,b))
            for unit,values in ((2,field),(3,reverse)):
                data=array("f",(v for row in values for v in (*row,1.0))).tobytes()
                textures.append(tex(unit,gw,gh,data,True))
            for unit,values in ((4,ma),(5,mb)):
                textures.append(tex(unit,gw,gh,rgba(round(255*v) for v in values)))
            output=tex(6,w,h,None,observation_plane is not None)
            textures.append(output)
            g("glGenFramebuffers",None,I,C.POINTER(U))(1,C.byref(fbo))
            g("glBindFramebuffer",None,U,U)(0x8d40,fbo)
            g("glFramebufferTexture2D",None,U,U,U,U,I)(0x8d40,0x8ce0,0x0de1,output,0)
            assert g("glCheckFramebufferStatus",U,U)(0x8d40)==0x8cd5
            g("glUseProgram",None,U)(p)
            loc=g("glGetUniformLocation",I,U,S)
            for name,value in zip(("frameA","frameB","forwardFlow","backwardFlow","consistencyA","consistencyB"),range(6)):
                g("glUniform1i",None,I,I)(loc(p,name.encode()),value)
            for name,value in (("tileSize",tile),("forwardEncoding",0),("backwardEncoding",0),("hdr",hdr)):
                g("glUniform1i",None,I,I)(loc(p,name.encode()),value)
            for name,value in (("forwardRange",4.),("backwardRange",4.),("phase",phase)):
                g("glUniform1f",None,I,F)(loc(p,name.encode()),value)
            g("glUniform2f",None,I,F,F)(loc(p,b"imageSize"),w,h)
            if observation_plane is not None:
                plane_loc=loc(p,b"gatherObservationPlane")
                if plane_loc<0:raise RuntimeError("Observation plane uniform absent")
                g("glUniform1i",None,I,I)(plane_loc,observation_plane)
            g("glViewport",None,I,I,I,I)(0,0,w,h)
            g("glDisable",None,U)(0x0bd0)
            g("glDrawArrays",None,U,I,I)(4,0,3)
            check("draw")
            if observation_plane is not None:
                pixels=(F*(w*h*4))()
                g("glReadPixels",None,I,I,I,I,U,U,V)(0,0,w,h,0x1908,0x1406,C.cast(pixels,V))
                check("observation readback")
                return list(pixels)
            pixels=(C.c_ubyte*(w*h*4))()
            g("glReadPixels",None,I,I,I,I,U,U,V)(0,0,w,h,0x1908,0x1401,C.cast(pixels,V))
            check("diagnostic readback")
            return bytes(pixels)
        finally:
            g("glBindFramebuffer",None,U,U)(0x8d40,0)
            if fbo.value:g("glDeleteFramebuffers",None,I,C.POINTER(U))(1,C.byref(fbo))
            for t in textures:g("glDeleteTextures",None,I,C.POINTER(U))(1,C.byref(t))
    def renderer_fields(a,b,w,h,rgb=False,learned_motion=False,rgb_photometric=False):
        # Exact repository shader sources; single-level diagnostic settings.
        # The textures are read back only for offline training and re-upload.
        nonlocal field_programs, learned_field_program, learned_field_weights, rgb_field_program
        if (learned_motion or rgb_photometric) and not rgb:
            raise ValueError("RGB motion requires RGB endpoints")
        if learned_motion and rgb_photometric:
            raise ValueError("Choose exactly one RGB motion rank")
        if field_programs is None:
            base=ROOT/"app/assets/shaders"
            vertex=read_pinned(base/"triangle.vert","3659123ffa20d3d9f63ffffa4de43f883a3d329c")
            luma=read_pinned(base/"luma.frag","ca113fae402c5892d629ee43e2b08e620daeea9c")
            luma=replace_once(luma,"/* COLOR_FUNCTIONS */",read_pinned(COLOR,COLOR_BLOB))
            flow=read_pinned(base/"engine_flow.frag","0d4287d3c4d486f7d494653ac0531407e8238c83")
            mask=read_pinned(base/"engine_consistency.frag","35472dc88aeb94b9245506cdc9ec184e38a8bcd9")
            field_programs=[program(s,vertex) for s in (luma,flow,mask)]
        lp,fp,mp=field_programs
        if learned_motion:
            if learned_field_program is None:
                base=ROOT/"app/assets/shaders"
                vertex=read_pinned(base/"triangle.vert","3659123ffa20d3d9f63ffffa4de43f883a3d329c")
                flow=read_pinned(base/"engine_flow.frag","0d4287d3c4d486f7d494653ac0531407e8238c83")
                asset=ROOT/"app/src/learnedPreview/assets/research/learned_motion.mfm.hex"
                raw=bytes.fromhex(read_pinned(asset,"18fe256c7941b02f6c249387888509b69d6540be"))
                if (len(raw)!=780 or raw[:4]!=b"MFM1" or hashlib.sha256(raw).hexdigest()
                        !="c5335b73e36abe085eaf481b6b6f9c001578e2d901da4b6a2d2289acfeadf62f"):
                    raise ValueError("Unmatched learned motion asset")
                weights=struct.unpack(">97d",raw[4:])
                if any(not math.isfinite(v) or abs(v)>100 for v in weights):
                    raise ValueError("Invalid learned motion coefficient")
                learned_field_weights=(F*97)(*weights)
                # Same single-level learned variant as the Android shader.
                # Android parent-geometry adjustment is inactive here:
                # hasPrior=0; there is no coarse pyramid level.
                flow=replace_once(flow,"#version 300 es\n",
                    "#version 300 es\n#define MOTIONFG_LEARNED_RESEARCH 1\n")
                learned_field_program=program(flow,vertex)
            fp=learned_field_program
        if rgb_photometric:
            if rgb_field_program is None:
                from rgb_photometric_flow import build as build_rgb_flow
                base=ROOT/"app/assets/shaders"
                vertex=read_pinned(base/"triangle.vert","3659123ffa20d3d9f63ffffa4de43f883a3d329c")
                flow=read_pinned(base/"engine_flow.frag","0d4287d3c4d486f7d494653ac0531407e8238c83")
                rgb_field_program=program(build_rgb_flow(flow),vertex)
            fp=rgb_field_program
        gw,gh=(w+7)//8,(h+7)//8
        textures=[]
        fbo=U()
        def allocate(width,height,fmt):
            t=U()
            g("glGenTextures",None,I,C.POINTER(U))(1,C.byref(t))
            textures.append(t)
            g("glActiveTexture",None,U)(0x84c6)
            g("glBindTexture",None,U,U)(0x0de1,t)
            g("glTexStorage2D",None,U,I,U,I,I)(0x0de1,1,fmt,width,height)
            for key in (0x2801,0x2800):g("glTexParameteri",None,U,U,I)(0x0de1,key,0x2600)
            for key in (0x2802,0x2803):g("glTexParameteri",None,U,U,I)(0x0de1,key,0x812f)
            check("field target")
            return t
        def stage(p,target,width,height,samplers,ints,scalars,vectors):
            g("glBindFramebuffer",None,U,U)(0x8d40,fbo)
            g("glFramebufferTexture2D",None,U,U,U,U,I)(0x8d40,0x8ce0,0x0de1,target,0)
            if g("glCheckFramebufferStatus",U,U)(0x8d40)!=0x8cd5:
                raise RuntimeError("Renderer field attachment incomplete")
            g("glUseProgram",None,U)(p)
            loc=g("glGetUniformLocation",I,U,S)
            for unit,(name,t) in enumerate(samplers):
                if t.value==target.value:raise ValueError("Field feedback")
                g("glActiveTexture",None,U)(0x84c0+unit)
                g("glBindTexture",None,U,U)(0x0de1,t)
                g("glUniform1i",None,I,I)(loc(p,name.encode()),unit)
            for name,value in ints.items():g("glUniform1i",None,I,I)(loc(p,name.encode()),value)
            for name,value in scalars.items():g("glUniform1f",None,I,F)(loc(p,name.encode()),value)
            for name,(x,y) in vectors.items():g("glUniform2f",None,I,F,F)(loc(p,name.encode()),x,y)
            if learned_motion and p==learned_field_program:
                location=loc(p,b"motionWeights[0]")
                if location<0:raise ValueError("Missing learned motion uniforms")
                g("glUniform1fv",None,I,I,V)(location,97,C.cast(learned_field_weights,V))
            g("glViewport",None,I,I,I,I)(0,0,width,height)
            g("glDisable",None,U)(0x0bd0)
            g("glDrawArrays",None,U,I,I)(4,0,3)
            check("renderer field stage")
        try:
            for unit,pixels in enumerate((a,b)):
                if rgb:
                    if not isinstance(pixels,bytes) or len(pixels)!=4*w*h or any(v!=255 for v in pixels[3::4]):
                        raise ValueError("Invalid opaque RGB field source")
                    payload=pixels
                else:
                    payload=rgba(pixels)
                t=tex(unit,w,h,payload);textures.append(t)
                for key in (0x2802,0x2803):g("glTexParameteri",None,U,U,I)(0x0de1,key,0x812f)
                for key in (0x2801,0x2800):g("glTexParameteri",None,U,U,I)(0x0de1,key,0x2601)
            src_a,src_b=textures[:2]
            # R8 luma, signed RGBA16F flow, normalized RGBA8 consistency
            # match the preferred single-level runtime formats.
            la,lb=allocate(w,h,0x8229),allocate(w,h,0x8229)
            ff,rf=allocate(gw,gh,0x881a),allocate(gw,gh,0x881a)
            ma,mb=allocate(gw,gh,0x8058),allocate(gw,gh,0x8058)
            g("glGenFramebuffers",None,I,C.POINTER(U))(1,C.byref(fbo))
            for source,target in ((src_a,la),(src_b,lb)):
                stage(lp,target,w,h,[("source",source)],{"monochrome":0,"engineHdr":0},{},
                      {"tap":(.23/w,.23/h)})
            first,second=(src_a,src_b) if (learned_motion or rgb_photometric) else (la,lb)
            for source,other,target in ((first,second,ff),(second,first,rf)):
                stage(fp,target,gw,gh,[("previousLuma",source),("currentLuma",other),("coarseFlow",source)],
                      {"hasPrior":0,"flowEncoding":0,"tileSize":8,"searchRadius":4,
                       "patchRadius":1,"matchingMode":2 if (learned_motion or rgb_photometric) else 0,"levelScale":1,"maxBaseDisplacement":4},
                      {},{"flowGridSize":(gw,gh)})
            fields=[]
            for first,second,target in ((ff,rf,ma),(rf,ff,mb)):
                stage(mp,target,gw,gh,[("forwardFlow",first),("backwardFlow",second)],
                      {"tileSize":8,"forwardEncoding":0,"backwardEncoding":0},
                      {"forwardRange":4.,"backwardRange":4.,"alpha":1.5,"beta":.04,"minimumConfidence":.22},
                      {"gridSize":(gw,gh),"imageSize":(w,h)})
                pixels=(C.c_ubyte*(gw*gh*4))()
                g("glReadPixels",None,I,I,I,I,U,U,V)(0,0,gw,gh,0x1908,0x1401,C.cast(pixels,V))
                check("consistency diagnostic readback")
                fields.append([v/255. for v in pixels[0::4]])
            motions=[]
            for t in (ff,rf):
                g("glFramebufferTexture2D",None,U,U,U,U,I)(0x8d40,0x8ce0,0x0de1,t,0)
                if g("glCheckFramebufferStatus",U,U)(0x8d40)!=0x8cd5:
                    raise RuntimeError("Flow readback attachment incomplete")
                pixels=(F*(gw*gh*4))()
                g("glReadPixels",None,I,I,I,I,U,U,V)(0,0,gw,gh,0x1908,0x1406,C.cast(pixels,V))
                check("flow diagnostic readback")
                values=[tuple(pixels[4*i:4*i+3]) for i in range(gw*gh)]
                if any(not all(math.isfinite(x) for x in v) or abs(v[0])>4 or abs(v[1])>4
                       or not 0<=v[2]<=1 for v in values):
                    raise ValueError("Invalid renderer flow")
                motions.append(values)
            return (*motions,*fields)
        finally:
            g("glBindFramebuffer",None,U,U)(0x8d40,0)
            if fbo.value:g("glDeleteFramebuffers",None,I,C.POINTER(U))(1,C.byref(fbo))
            for t in textures:g("glDeleteTextures",None,I,C.POINTER(U))(1,C.byref(t))
    field_programs=None
    learned_field_program=None
    learned_field_weights=None
    rgb_field_program=None
    def model_bytes(model):
        return (json.dumps(model,sort_keys=True,allow_nan=False)+"\n").encode()
    def model_shader(model,rgb=False):
        data=model_bytes(model)
        return build(data,hashlib.sha256(data).hexdigest(),rgb)
    report={"scope":"software GLES offscreen matched fields; no realtime claim",
            "model_sha256":digest,"cases":[]}
    try:
        report["renderer"]=g("glGetString",S,U)(0x1f01).decode()
        report["version"]=g("glGetString",S,U)(0x1f02).decode()
        trained=json.loads(raw)
        zero=dict(init_model(),schema=pull.SCHEMA)
        fixture=dict(zero,offset=1.0)
        sources={"analytic":model_shader(zero),"fixture":model_shader(fixture),
                 "trained":build(raw,digest),"rgb_research":build(raw,digest,True)}
        programs={name:program(src) for name,src in sources.items()}
        for name,src in sources.items():
            report[name+"_shader_sha256"]=hashlib.sha256(src.encode()).hexdigest()
        # Real full-HD draw using exactly the same six-texture shader and
        # nonzero residual. Constant inputs isolate the neural operation.
        w,h=1920,1080;n=w*h;tiles=((w+7)//8)*((h+7)//8)
        a,b=bytes((128,128,128,255))*n,bytes((144,144,144,255))*n
        field=[(0.,0.,1.)]*tiles;mask=[1.]*tiles
        outputs={}
        la,lb=LINEAR[128],LINEAR[144]
        dis=pull.clamp(abs(la-lb)/max(la,lb,.02))
        agreement=1-pull.smoothstep(.08,.40,dis)
        # At phase .5 equal confidence chooses B, gating A.
        ca,cb=agreement,1.
        prior=cb/(ca+cb)
        x=(la,lb,abs(la-lb),ca,cb,1.,1.,.5,prior,0.,0.,dis)
        for name,model in (("analytic",None),("fixture",fixture),("trained",trained)):
            p=prior if model is None else forward(model,x,prior)[1]
            expected=code(la+(lb-la)*p)
            pixels=draw(programs[name],w,h,a,b,field,field,mask,mask)
            assert all(v==255 for v in pixels[3::4])
            error_max=max(abs(v-expected) for v in pixels[0::4])
            assert error_max<=1 and pixels[0::4]==pixels[1::4]==pixels[2::4],(name,error_max,expected)
            outputs[name]=pixels
            report["cases"].append({"name":name,"width":w,"height":h,"max_code_error":error_max,
                                     "output_sha256":hashlib.sha256(pixels).hexdigest()})
        assert outputs["fixture"]!=outputs["analytic"],"No neural effect at full HD"
        # Nonconstant matched fields and boundaries against independent CPU gather.
        w,h=128,72;gw,gh=(w+7)//8,(h+7)//8
        a=bytes(96+(x//3+y//2)%48 for y in range(h) for x in range(w))
        b=bytes(99+(max(0,x-2)//3+y//2)%48 for y in range(h) for x in range(w))
        field=[(2.,0.,.75)]*(gw*gh);reverse=[(-2.,0.,.75)]*(gw*gh)
        ma=[204/255]*(gw*gh);mb=[153/255]*(gw*gh)
        pair=(a,b,w,h,gw,gh,field,reverse,ma,mb)
        for phase in (.25,.5,.75):
            for name,model in (("analytic",None),("trained",trained)):
                expected=pull.render(pair,model,phase)
                pixels=draw(programs[name],w,h,rgba(a),rgba(b),field,reverse,ma,mb,phase)
                err=max(abs(v-e) for v,e in zip(pixels[0::4],expected))
                assert err<=2 and pixels[0::4]==pixels[1::4]==pixels[2::4],(name,phase,err)
                report["cases"].append({"name":name,"width":w,"height":h,"phase":phase,"max_code_error":err})
        # Domain guard: strict trained shader must be identical to baseline
        # for chromatic inputs, wrong tile size and HDR.
        ca=bytes((100,125,140,255))*(w*h);cb=bytes((105,130,145,255))*(w*h)
        for label,aa,bb,tile,hdr in (("rgb",ca,cb,8,0),("tile",rgba(a),rgba(b),16,0),
                                     ("hdr",rgba(a),rgba(b),8,1)):
            args=(w,h,aa,bb,field,reverse,ma,mb,.5,tile,hdr)
            assert draw(programs["trained"],*args)==draw(programs["analytic"],*args),label
            report["cases"].append({"name":"fallback-"+label,"exact":True})
        # RGB adaptation is an explicitly separate unqualified shader.
        rgb=draw(programs["rgb_research"],w,h,ca,cb,field,reverse,ma,mb)
        assert len(rgb)==w*h*4 and all(v==255 for v in rgb[3::4])
        report["cases"].append({"name":"rgb-research","width":w,"height":h,"output_sha256":hashlib.sha256(rgb).hexdigest()})
        if training_out is not None:
            from train_gather_observations import observation_shader, train
            if b"GL_EXT_color_buffer_float" not in g("glGetString",S,U)(0x1f03).split():
                raise RuntimeError("RGBA32F observation attachment unavailable")
            obs=observation_shader()
            op=program(obs)
            try:
                def planes(w,h,a,b,f,r,ma,mb,t):
                    aa,bb=rgba(a),rgba(b)
                    return [draw(op,w,h,aa,bb,f,r,ma,mb,t,observation_plane=i)
                            for i in range(3)]
                trained_observations=train(planes,obs,training_out)
                # Reuse the same observation contract, but replace surrogate
                # fields with the exact source GLES single-level field stages.
                cache={}
                def gpu_planes(w,h,a,b,f,r,ma,mb,t):
                    key=(w,h,a,b)
                    if key not in cache:
                        cache.clear()
                        cache[key]=renderer_fields(a,b,w,h)
                    return planes(w,h,a,b,*cache[key],t)
                gpu_training=train(gpu_planes,obs,training_out.parent/"renderer-field-training",
                    field_source="pinned GLES luma/flow/consistency; single-level SAD, tile8/range4/patch1; synthetic SDR grayscale")
                report["renderer_field_training"]={"model_sha256":gpu_training["model_sha256"],
                    "decision":gpu_training["decision"]}
                # Qualify the exact exported candidate on complete sequences,
                # not the sampled eligible feature rows used during training.
                from qualify_gather_frames import qualify
                def matched_render(programs,w,h,a,b,phase):
                    key=(w,h,a,b)
                    if key not in cache:
                        cache.clear()
                        cache[key]=renderer_fields(a,b,w,h)
                    aa,bb=rgba(a),rgba(b)
                    return {name:draw(p,w,h,aa,bb,*cache[key],phase)
                            for name,p in programs.items()}
                qualified=qualify(training_out.parent/"renderer-field-training",
                    sources["analytic"],program,
                    g("glDeleteProgram",None,U),matched_render)
                report["renderer_field_full_frame"]={
                    "decision":qualified["decision"],
                    "selected_shader_sha256":qualified["selected_shader_sha256"]}
                # Separate RGB-supervised candidate. The existing grayscale
                # checkpoint/qualification remains unchanged.
                import train_gather_rgb as rgb_training
                rgb_obs=rgb_training.observation_shader()
                rp=program(rgb_obs)
                try:
                    cache.clear()
                    def rgb_planes(w,h,a,b,t):
                        key=(w,h,a,b)
                        if key not in cache:
                            cache.clear()
                            cache[key]=renderer_fields(a,b,w,h,rgb=True)
                        return [draw(rp,w,h,a,b,*cache[key],t,observation_plane=i)
                                for i in range(5)]
                    rgb_out=training_out.parent/"rgb-renderer-field-training"
                    rgb_result=rgb_training.train(rgb_planes,rgb_obs,rgb_out)
                    # Verify the exact selected training checkpoint's GLSL
                    # compiles, even if validation chose the analytic control.
                    compiled=program((rgb_out/"candidate.frag").read_text(encoding="utf-8"))
                    g("glDeleteProgram",None,U)(compiled)
                    report["rgb_renderer_field_training"]={
                        "model_sha256":rgb_result["model_sha256"],
                        "decision":rgb_result["decision"]}
                    from qualify_gather_rgb import qualify as qualify_rgb
                    def matched_rgb_render(programs,w,h,a,b,phase):
                        key=(w,h,a,b)
                        if key not in cache:
                            cache.clear()
                            cache[key]=renderer_fields(a,b,w,h,rgb=True)
                        return {name:draw(p,w,h,a,b,*cache[key],phase)
                                for name,p in programs.items()}
                    rgb_qualified=qualify_rgb(rgb_out,sources["analytic"],program,
                        g("glDeleteProgram",None,U),matched_rgb_render)
                    report["rgb_renderer_field_full_frame"]={
                        "decision":rgb_qualified["decision"],
                        "selected_shader_sha256":rgb_qualified["selected_shader_sha256"]}
                    # Separate field-domain experiment: keep the successful
                    # SAD control and do not mix the learned-motion rows.
                    cache.clear()
                    def learned_rgb_fields(w,h,a,b):
                        key=(w,h,a,b)
                        if key not in cache:
                            cache.clear()
                            cache[key]=renderer_fields(a,b,w,h,rgb=True,learned_motion=True)
                        return cache[key]
                    def learned_rgb_planes(w,h,a,b,t):
                        fields=learned_rgb_fields(w,h,a,b)
                        return [draw(rp,w,h,a,b,*fields,t,observation_plane=i)
                                for i in range(5)]
                    learned_out=training_out.parent/"rgb-learned-motion-training"
                    provenance={"field_source":"pinned MFM1 RGB learned motion; single-level matchingMode2",
                        "motion_sha256":"c5335b73e36abe085eaf481b6b6f9c001578e2d901da4b6a2d2289acfeadf62f"}
                    learned_result=rgb_training.train(learned_rgb_planes,rgb_obs,learned_out,
                        field_provenance=provenance,allow_empty_research=True)
                    report["rgb_learned_motion_training"]={
                        "decision":learned_result["decision"],
                        "row_counts":learned_result["row_counts"]}
                    if learned_result["decision"]!="NO_ELIGIBLE_ROWS":
                        def matched_learned_rgb_render(programs,w,h,a,b,phase):
                            fields=learned_rgb_fields(w,h,a,b)
                            return {name:draw(pr,w,h,a,b,*fields,phase)
                                    for name,pr in programs.items()}
                        learned_qualified=qualify_rgb(learned_out,sources["analytic"],program,
                            g("glDeleteProgram",None,U),matched_learned_rgb_render,
                            field_provenance=provenance)
                        report["rgb_learned_motion_full_frame"]={
                            "decision":learned_qualified["decision"],
                            "selected_shader_sha256":learned_qualified["selected_shader_sha256"]}

                    # Pair-stable selection between the two field owners;
                    # never select via truth or switch across phases.
                    from adaptive_gather_fields import select, qualify as qualify_adaptive
                    def render_adaptive(w,h,a,b,phases):
                        sad=renderer_fields(a,b,w,h,rgb=True)
                        learned=renderer_fields(a,b,w,h,rgb=True,learned_motion=True)
                        fields,decision=select(a,b,w,h,sad,learned)
                        return decision,[draw(programs["analytic"],w,h,a,b,*fields,t)
                                         for t in phases]
                    adaptive=qualify_adaptive(training_out.parent/"rgb-adaptive-fields",
                        render_adaptive,rgb_qualified)
                    report["rgb_adaptive_fields"]={"decision":adaptive["decision"]}
                    # Independent single-search RGB photometric control:
                    # no learned weights and no second field solve.
                    def render_photometric(w,h,a,b,phases):
                        fields=renderer_fields(a,b,w,h,rgb=True,rgb_photometric=True)
                        return {"selected":"RGB_PHOTOMETRIC"},[
                            draw(programs["analytic"],w,h,a,b,*fields,t) for t in phases]
                    photometric=qualify_adaptive(training_out.parent/"rgb-photometric-fields",
                        render_photometric,rgb_qualified,
                        candidate_name="RGB_PHOTOMETRIC",
                        candidate_scope="single-search RGB photometric rank, pinned renderer geometry",
                        candidate_policy={"rank":"mean absolute RGB code difference",
                                          "field_source":"RGB mode2 geometry without learned rank",
                                          "source_blob":"0d4287d3c4d486f7d494653ac0531407e8238c83"})
                    report["rgb_photometric_fields"]={"decision":photometric["decision"]}
                finally:
                    g("glDeleteProgram",None,U)(rp)
                report["observation_training"]={
                    "model_sha256":trained_observations["model_sha256"],
                    "decision":trained_observations["decision"]}
            finally:
                g("glDeleteProgram",None,U)(op)
        for p in programs.values():g("glDeleteProgram",None,U)(p)
        if field_programs is not None:
            for p in field_programs:g("glDeleteProgram",None,U)(p)
        if learned_field_program is not None:g("glDeleteProgram",None,U)(learned_field_program)
        if rgb_field_program is not None:g("glDeleteProgram",None,U)(rgb_field_program)
        return report
    finally:
        make(display,None,None,None)
        bind("eglDestroyContext",I,V,V)(display,context)
        bind("eglTerminate",I,V)(display)

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model",required=True,type=Path)
    parser.add_argument("--sha256",required=True)
    parser.add_argument("--out",required=True,type=Path)
    parser.add_argument("--training-out",type=Path)
    args=parser.parse_args()
    raw=args.model.read_bytes()
    if hashlib.sha256(raw).hexdigest()!=args.sha256:raise ValueError("checkpoint digest mismatch")
    report=run(raw,args.sha256,args.training_out)
    args.out.parent.mkdir(parents=True,exist_ok=True)
    with args.out.open("x",encoding="utf-8") as f:json.dump(report,f,indent=2,allow_nan=False)
    print("GATHER_GLES_PASS",len(report["cases"]),report["renderer"])
