#!/usr/bin/env python3
"""Offline Mesa/GLES parity for the MFG1 residual shader. Requires numpy, EGL and Java fixture classes."""
import ctypes as C
import hashlib
import json
import os
from pathlib import Path
import struct
import subprocess
import numpy as np

os.environ['EGL_PLATFORM'] = 'surfaceless'
root = Path(__file__).resolve().parent
I, U, V, F, S = C.c_int, C.c_uint, C.c_void_p, C.c_float, C.c_char_p
e = C.CDLL('libEGL.so.1')
for name, ret, args in [('eglGetDisplay', V, [V]), ('eglInitialize', I, [V,C.POINTER(I),C.POINTER(I)]), ('eglBindAPI', I,[U]), ('eglChooseConfig', I,[V,C.POINTER(I),C.POINTER(V),I,C.POINTER(I)]), ('eglCreateContext', V,[V,V,V,C.POINTER(I)]), ('eglMakeCurrent', I,[V,V,V,V]), ('eglGetProcAddress', V,[S])]:
    f = getattr(e,name); f.restype=ret; f.argtypes=args
d=e.eglGetDisplay(None); a=I(); b=I(); assert e.eglInitialize(d,C.byref(a),C.byref(b)); assert e.eglBindAPI(0x30a0)
config=V(); n=I(); assert e.eglChooseConfig(d,(I*5)(0x3040,0x40,0x3033,1,0x3038),C.byref(config),1,C.byref(n)) and n.value
ctx=e.eglCreateContext(d,config,None,(I*3)(0x3098,3,0x3038)); assert ctx and e.eglMakeCurrent(d,None,None,ctx)
def g(name,ret,*args):
    p=e.eglGetProcAddress(name.encode()); assert p,name
    return C.CFUNCTYPE(ret,*args)(p)
getstr=g('glGetString',S,U); renderer=getstr(0x1f01).decode(); version=getstr(0x1f02).decode()
assert b'GL_EXT_color_buffer_float' in getstr(0x1f03).split(), 'RGBA32F output unavailable'
print(version,renderer,flush=True)
create=g('glCreateShader',U,U); source=g('glShaderSource',None,U,I,C.POINTER(S),C.POINTER(I)); comp=g('glCompileShader',None,U); getiv=g('glGetShaderiv',None,U,U,C.POINTER(I)); log=g('glGetShaderInfoLog',None,U,I,C.POINTER(I),V)
def shader(kind,code):
    s=create(kind); source(s,1,C.byref(S(code)),None); comp(s); ok=I(); getiv(s,0x8b81,C.byref(ok)); buf=C.create_string_buffer(16384); log(s,len(buf),None,buf); assert ok.value,buf.value.decode(); return s
code=(root/'mfg1_residual.frag').read_bytes()
p=g('glCreateProgram',U)(); attach=g('glAttachShader',None,U,U)
attach(p,shader(0x8b31,b'#version 300 es\nvoid main(){vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));gl_Position=vec4(p*2.0-1.0,0,1);}'))
attach(p,shader(0x8b30,code)); g('glLinkProgram',None,U)(p); ok=I(); g('glGetProgramiv',None,U,U,C.POINTER(I))(p,0x8b82,C.byref(ok)); buf=C.create_string_buffer(16384); g('glGetProgramInfoLog',None,U,I,C.POINTER(I),V)(p,len(buf),None,buf); assert ok.value,buf.value.decode()
loc=g('glGetUniformLocation',I,U,S); assert loc(p,b'weights[0]')>=0 and loc(p,b'weights[56]')>=0
use=g('glUseProgram',None,U); use(p); g('glUniform1i',None,I,I)(loc(p,b'features'),0); upload=g('glUniform4fv',None,I,I,C.POINTER(F)); err=g('glGetError',U)
gen=g('glGenTextures',None,I,C.POINTER(U)); bind=g('glBindTexture',None,U,U); active=g('glActiveTexture',None,U); param=g('glTexParameteri',None,U,U,I); image=g('glTexImage2D',None,U,I,I,I,I,I,U,U,V)
def tex(unit,arr):
    t=U(); gen(1,C.byref(t)); active(0x84c0+unit); bind(0xde1,t); param(0xde1,0x2801,0x2600); param(0xde1,0x2800,0x2600); image(0xde1,0,0x8814,arr.shape[1],arr.shape[0],0,0x1908,0x1406,V(arr.ctypes.data)); assert not err(); return t
rows=4096
max_tex=I(); g('glGetIntegerv',None,U,C.POINTER(I))(0x0d33,C.byref(max_tex)); assert max_tex.value>=rows
out=tex(1,np.zeros((rows,1,4),np.float32)); fbo=U(); g('glGenFramebuffers',None,I,C.POINTER(U))(1,C.byref(fbo)); g('glBindFramebuffer',None,U,U)(0x8d40,fbo); g('glFramebufferTexture2D',None,U,U,U,U,I)(0x8d40,0x8ce0,0xde1,out,0); assert g('glCheckFramebufferStatus',U,U)(0x8d40)==0x8cd5
g('glViewport',None,I,I,I,I)(0,0,1,rows); draw=g('glDrawArrays',None,U,I,I); read=g('glReadPixels',None,I,I,I,I,U,U,V); delete=g('glDeleteTextures',None,I,C.POINTER(U))
report={'scope':'synthetic MFG1 residual parity, software GLES only','renderer':renderer,'version':version,'shader_sha256':hashlib.sha256(code).hexdigest(),'cases':[]}
for kind in (1,2):
    for scale in (1,100):
        seed=195531+100*kind+scale; rng=np.random.default_rng(seed)
        w=rng.uniform(-scale,scale,225); x=rng.random((rows,12)); priors=rng.uniform(1e-12,1-1e-12,rows); priors[:3]=[np.nextafter(0.,1.),np.nextafter(1.,0.),.5]
        raw=b'MFG1'+bytes([kind])+w.astype('>f8').tobytes(); fixture=struct.pack('>BI',kind,rows)+raw+np.column_stack((x,priors)).astype('>f8').tobytes()
        (root/'fixture.bin').write_bytes(fixture); subprocess.run(['java','-cp',str(root/'classes'),'dev.lsiwo.motionfg.Mfg1ResidualFixture',str(root/'fixture.bin'),str(root/'reference.bin')],check=True)
        reference=np.fromfile(root/'reference.bin',dtype='>f8').reshape(rows,2); packed=np.zeros(228,np.float32); packed[:225]=w
        upload(loc(p,b'weights[0]'),57,packed.ctypes.data_as(C.POINTER(F))); t=tex(0,np.ascontiguousarray(x.astype(np.float32).reshape(rows,3,4)))
        draw(4,0,3); result=np.empty((rows,1,4),np.float32); read(0,0,1,rows,0x1908,0x1406,V(result.ctypes.data)); assert not err(); assert np.isfinite(result).all() and np.all(result[:,:,1:]==[0,0,1]); delete(1,C.byref(t))
        z=np.clip(np.log(priors/(1-priors))+result[:,0,0].astype(np.float64)+float(packed[224]),-30,30); prediction=1/(1+np.exp(-z)); errors=np.abs(prediction[:,None]-reference)
        case={'kind':kind,'scale':scale,'seed':seed,'rows':rows,'fixture_sha256':hashlib.sha256(fixture).hexdigest(),'max_vs_java_fp32':float(errors[:,0].max()),'mean_vs_java_fp32':float(errors[:,0].mean()),'max_vs_java_fp64':float(errors[:,1].max()),'mean_vs_java_fp64':float(errors[:,1].mean())}
        report['cases'].append(case); print(json.dumps(case),flush=True); (root/'report.json').write_text(json.dumps(report,indent=2)+'\n'); assert errors[:,0].max() < (1e-5 if scale==1 else .01)
