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
import os
from pathlib import Path

os.environ["EGL_PLATFORM"] = "surfaceless"
os.environ["LIBGL_ALWAYS_SOFTWARE"] = "1"
from export_gather_shader import build, pull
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
    def program(src):
        v=shader(0x8b31,b"#version 300 es\nvoid main(){vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));gl_Position=vec4(p*2.0-1.0,0,1);}")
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
                report["observation_training"]={
                    "model_sha256":trained_observations["model_sha256"],
                    "decision":trained_observations["decision"]}
            finally:
                g("glDeleteProgram",None,U)(op)
        for p in programs.values():g("glDeleteProgram",None,U)(p)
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
