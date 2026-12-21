"""Render deterministic reconstruction fixtures with Mesa EGL/GLES on Linux.

Run: python3 tests/EngineWarpVisibilityGlesTest.py [alternate-shader.frag]
Requires Mesa libEGL/libGLESv2 with surfaceless ES 3 (llvmpipe is enough).
Uses synthetic visibility and flow textures, not an Android performance test.
"""
import os, sys, ctypes as C
from pathlib import Path
os.environ.setdefault('EGL_PLATFORM','surfaceless')
os.environ.setdefault('LIBGL_ALWAYS_SOFTWARE','1')
os.environ.setdefault('MESA_SHADER_CACHE_DISABLE','true')
E=C.CDLL('libEGL.so.1'); G=C.CDLL('libGLESv2.so.2')
I=C.c_int; P=C.c_void_p; S=C.c_char_p
def api(lib,name,restype,*argtypes):
 f=getattr(lib,name); f.restype=restype; f.argtypes=argtypes; return f
d=api(E,'eglGetDisplay',P,P)(None)
major=I(); minor=I()
assert api(E,'eglInitialize',I,P,P,P)(d,C.byref(major),C.byref(minor))
assert api(E,'eglBindAPI',I,I)(0x30a0)
attrs=(I*5)(0x3033,1,0x3040,0x40,0x3038)
cfg=P(); n=I()
assert api(E,'eglChooseConfig',I,P,P,P,I,P)(d,attrs,C.byref(cfg),1,C.byref(n)) and n.value
ca=(I*3)(0x3098,3,0x3038)
ctx=api(E,'eglCreateContext',P,P,P,P,P)(d,cfg,None,ca)
assert ctx and api(E,'eglMakeCurrent',I,P,P,P,P)(d,None,None,ctx)
print(api(G,'glGetString',S,I)(0x1f01).decode(),api(G,'glGetString',S,I)(0x1f02).decode())
root = Path(__file__).resolve().parents[1] / "app/assets/shaders"

def gl(name,ret,*args): return api(G,"gl"+name,ret,*args)
def compile_shader(kind,source):
    sid=gl("CreateShader",I,I)(kind)
    body=S(source)
    gl("ShaderSource",None,I,I,P,P)(sid,1,C.byref(body),None)
    gl("CompileShader",None,I)(sid)
    ok=I()
    gl("GetShaderiv",None,I,I,P)(sid,0x8b81,C.byref(ok))
    if not ok.value:
        log=C.create_string_buffer(10000)
        gl("GetShaderInfoLog",None,I,I,P,P)(sid,len(log),None,log)
        raise RuntimeError(log.value)
    return sid

def program(path):
    vs=compile_shader(0x8b31,(root/"triangle.vert").read_bytes())
    fs=compile_shader(0x8b30,Path(path).read_bytes().replace(b"/* COLOR_FUNCTIONS */",(root/"color.glsl").read_bytes()))
    pid=gl("CreateProgram",I)()
    for sid in (vs,fs): gl("AttachShader",None,I,I)(pid,sid)
    gl("LinkProgram",None,I)(pid)
    ok=I()
    gl("GetProgramiv",None,I,I,P)(pid,0x8b82,C.byref(ok))
    assert ok.value
    return pid

W,H=32,8
def tex(n,w,h,values=None,floating=False):
    out=I()
    gl("GenTextures",None,I,P)(1,C.byref(out))
    gl("ActiveTexture",None,I)(0x84c0+n)
    gl("BindTexture",None,I,I)(0x0de1,out)
    for k in (0x2800,0x2801): gl("TexParameteri",None,I,I,I)(0x0de1,k,0x2600)
    if values is not None:
        assert len(values)==w*h*4
        data=(C.c_float*len(values))(*values) if floating else (C.c_ubyte*len(values))(*values)
    else: data=None
    gl("TexImage2D",None,I,I,I,I,I,I,I,I,P)(0x0de1,0,0x881a if floating else 0x8058,w,h,0,0x1908,0x1406 if floating else 0x1401,data)
    return out.value

pid=program(Path(sys.argv[1]) if len(sys.argv) > 1 else root / "engine_reconstruct.frag")
gl("UseProgram",None,I)(pid)
def location(s): return gl("GetUniformLocation",I,I,S)(pid,s.encode())
def uni(s,v): gl("Uniform1i",None,I,I)(location(s),v)
for n,name in enumerate(("frameA","frameB","forwardFlow","backwardFlow","consistencyA","consistencyB")):
    uni(name,n)
uni("tileSize",8)
uni("hdr",0)
gl("Uniform2f",None,I,C.c_float,C.c_float)(location("imageSize"),W,H)
red=(255,0,0,255); green=(0,255,0,255)
out=tex(6,W,H)
fbo=I()
gl("GenFramebuffers",None,I,P)(1,C.byref(fbo))
gl("BindFramebuffer",None,I,I)(0x8d40,fbo)
gl("FramebufferTexture2D",None,I,I,I,I,I)(0x8d40,0x8ce0,0x0de1,out,0)
assert gl("CheckFramebufferStatus",I,I)(0x8d40)==0x8cd5
gl("Viewport",None,I,I,I,I)(0,0,W,H)
def rgba_mask(bits): return tuple(c for b in bits for c in (255*b,255*(1-b),0,255))
def run(name,phase,x,ma,mb,expect,encoding=0,colA=red,colB=green,direction=1,hdr=0):
    uni("hdr",hdr)
    tex(0,W,H,colA*(W*H))
    tex(1,W,H,colB*(W*H))
    for n,sign in ((2,direction),(3,-direction)):
        prefix="forward" if n==2 else "backward"
        uni(prefix+"Encoding",encoding)
        gl("Uniform1f",None,I,C.c_float)(location(prefix+"Range"),127.0)
        if encoding: tex(n,4,1,(128+sign*16,128,255,255)*4)
        else: tex(n,4,1,(float(sign*16),0.0,1.0,1.0)*4,True)
    tex(4,4,1,rgba_mask(ma))
    tex(5,4,1,rgba_mask(mb))
    gl("Uniform1f",None,I,C.c_float)(location("phase"),phase)
    gl("DrawArrays",None,I,I,I)(4,0,3)
    pixel=(C.c_ubyte*4)()
    gl("ReadPixels",None,I,I,I,I,I,I,P)(x,4,1,1,0x1908,0x1401,pixel)
    got=tuple(pixel)
    assert gl("GetError",I)()==0
    print(name,got,"expected",expect)
    return got==expect

results=[]
for enc in (0,1):
    results += [
        run(f"uncovered right e{enc}",.5,12,(1,0,0,0),(0,1,0,0),red,enc),
        run(f"uncovered left e{enc}",.5,20,(0,0,1,0),(0,0,0,1),green,enc),
        run(f"reverse motion e{enc}",.5,20,(0,0,0,1),(0,0,1,0),red,enc,direction=-1),
        run(f"no coverage early e{enc}",.25,12,(0,0,0,0),(0,0,0,0),red,enc),
        run(f"no coverage late e{enc}",.75,12,(0,0,0,0),(0,0,0,0),green,enc),
        run(f"invalid source A e{enc}",.5,2,(1,1,1,1),(1,1,1,1),green,enc),
        run(f"constant color e{enc}",.5,12,(1,1,1,1),(1,1,1,1),red,enc,colB=red),
        run(f"HDR same codes e{enc}",.5,12,(1,1,1,1),(1,1,1,1),red,enc,colB=red,hdr=1),
    ]
def golden_rgba(offset_x, offset_y):
    # Constant backdrop and independently placed thin details. This creates
    # A, B and the expected intermediate without using the shader output.
    return tuple(code for y in range(H) for x in range(W) for code in (
        (207, 183, 53, 255) if (x-offset_x, y-offset_y) in {(9,2), (9,3), (10,3), (15,4), (17,5)}
        else (21, 36, 64, 255)))


def render_golden(phase, dx, dy, encoding, *, source_a=None, source_b=None, coverage=1, hdr=0):
    uni("hdr", hdr)
    if source_b is None:
        source_b = golden_rgba(12,0)
    if source_a is None:
        source_a = golden_rgba(0,0)
    sources = [tex(0,W,H,source_a), tex(1,W,H,source_b)]
    for n,sign in ((2,1),(3,-1)):
        prefix = "forward" if n == 2 else "backward"
        uni(prefix+"Encoding",encoding)
        gl("Uniform1f",None,I,C.c_float)(location(prefix+"Range"),127.0)
        if encoding:
            sources.append(tex(n,4,1,(128+sign*dx,128+sign*dy,255,255)*4))
        else:
            sources.append(tex(n,4,1,(float(sign*dx),float(sign*dy),1.0,1.0)*4,True))
    for n in (4,5):
        sources.append(tex(n,4,1,rgba_mask((coverage,)*4)))
    gl("Uniform1f",None,I,C.c_float)(location("phase"),phase)
    gl("DrawArrays",None,I,I,I)(4,0,3)
    frame=(C.c_ubyte*(W*H*4))()
    gl("ReadPixels",None,I,I,I,I,I,I,P)(0,0,W,H,0x1908,0x1401,frame)
    gl("DeleteTextures",None,I,P)(len(sources),(I*len(sources))(*sources))
    assert gl("GetError",I)()==0
    return tuple(frame)


# Integer intermediate positions are intentional: the direct full-frame
# comparison needs no fitted loss threshold and catches faint extra edges.
for encoding in (0,1):
    for multiplier in (2,3,4):
        for t in range(1,multiplier):
            phase=t/multiplier
            expected=golden_rgba(12*t//multiplier,0)
            actual=render_golden(phase,12,0,encoding)
            mismatched=sum(actual[i:i+4]!=expected[i:i+4] for i in range(0,len(actual),4))
            print(f"golden {multiplier}x phase {t} e{encoding}: {mismatched}/{W*H} pixels differ")
            if mismatched: print([(i//4, actual[i:i+4], expected[i:i+4]) for i in range(0,len(actual),4) if actual[i:i+4]!=expected[i:i+4]][:4])
            results.append(mismatched==0)
    broken=render_golden(0.5,0,0,encoding)
    results.append(broken!=golden_rgba(6,0))
    print(f"golden negative control e{encoding}: {'rejected' if results[-1] else 'accepted'}")

# Exercise a negative x vector and both y directions. The previous
# fixture only translated to the right and never used y motion.
for encoding in (0,1):
    for dx,dy in ((-4,2),(4,-2)):
        source_b=golden_rgba(dx,dy)
        expected=golden_rgba(dx//2,dy//2)
        actual=render_golden(0.5,dx,dy,encoding,source_b=source_b)
        results.append(actual==expected)
        print(f"golden diagonal ({dx},{dy}) e{encoding}: {results[-1]}")
    static=golden_rgba(0,0)
    actual=render_golden(0.5,0,0,encoding,source_b=static)
    results.append(actual==static)
    print(f"golden static thin details e{encoding}: {results[-1]}")
    # Force missing visibility explicitly. These cases prove the shader's
    # fallback copies one complete source; they do not test cut detection.
    source_b=golden_rgba(12,0)
    for hdr in (0,1):
        for phase in (0.25,0.5,0.75):
            actual=render_golden(phase,12,0,encoding,source_b=source_b,coverage=0,hdr=hdr)
            results.append(actual==(static if phase<0.5 else source_b))
            print(f"golden missing coverage phase {phase} hdr{hdr} e{encoding}: {results[-1]}")

def stripe_codes(position, left_code=255, right_code=0):
    return tuple(code for y in range(H) for x in range(W) for code in (
        (left_code,)*3+(255,) if x==position else
        (right_code,)*3+(255,) if x==position+1 else (0,0,0,255)))


def encode_unit_luminance(value, hdr):
    # Independent scalar reference for black/white normalized light (sRGB /
    # SMPTE ST 2084). The source stripe moves one pixel, so phase is directly
    # the coverage of the new pixel; no reference warp implementation needed.
    if hdr:
        m1, m2 = 2610/16384, 2523/32
        c1, c2, c3 = 3424/4096, 2413/128, 2392/128
        p = value**m1
        encoded = ((c1+c2*p)/(1+c3*p))**m2
    else:
        encoded = 12.92*value if value <= 0.0031308 else 1.055*value**(1/2.4)-0.055
    return round(255*encoded)


# Exercise fractional (rather than integer) positions, where averaging encoded
# codes would darken a thin moving line. One code of tolerance is only permitted
# on the two illuminated columns, for GLES conversion/rounding.
for encoding in (0,1):
    for hdr in (0,1):
        for multiplier in (2,3,4):
            for t in range(1,multiplier):
                phase=t/multiplier
                expected=stripe_codes(12,encode_unit_luminance(1-phase,hdr),
                                      encode_unit_luminance(phase,hdr))
                actual=render_golden(phase,1,0,encoding,source_a=stripe_codes(12),
                                     source_b=stripe_codes(13),hdr=hdr)
                bad=[i//4 for i,(a,b) in enumerate(zip(actual,expected))
                     if abs(a-b) > int(i%4 != 3 and (i//4)%W in (12,13))]
                results.append(not bad)
                samples=(actual[4*12],actual[4*13])
                print(f"golden fractional {multiplier}x phase {t} hdr{hdr} e{encoding}: "
                      f"stripe={samples}, failing indices={bad[:4]}")

print(f"Passed {sum(results)}/{len(results)}")
sys.exit(not all(results))

